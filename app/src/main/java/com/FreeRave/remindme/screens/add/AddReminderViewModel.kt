package com.FreeRave.remindme.screens.add

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.model.AiReminderDraft
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.model.ReminderTemplate
import com.FreeRave.remindme.security.AuthRateLimiter
import com.FreeRave.remindme.security.RateLimitAction
import com.FreeRave.remindme.service.AiRateLimitException
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.GeminiService
import com.FreeRave.remindme.service.ReminderSaveResult
import com.FreeRave.remindme.service.ReminderService
import com.FreeRave.remindme.ui.reminder.DAY_MILLIS
import com.FreeRave.remindme.ui.reminder.MAX_REMINDER_CATEGORY_LENGTH
import com.FreeRave.remindme.ui.reminder.MAX_REMINDER_CUSTOM_ID_LENGTH
import com.FreeRave.remindme.ui.reminder.MAX_REMINDER_TITLE_LENGTH
import com.FreeRave.remindme.ui.reminder.ReminderDraft
import com.FreeRave.remindme.ui.reminder.ReminderFormEvent
import com.FreeRave.remindme.ui.reminder.applyTo
import com.FreeRave.remindme.ui.reminder.initialReminderTime
import com.FreeRave.remindme.ui.reminder.needsTimeAlert
import com.FreeRave.remindme.ui.reminder.update
import com.FreeRave.remindme.ui.reminder.validate
import com.FreeRave.remindme.utils.LocationHistoryEntry
import com.FreeRave.remindme.utils.NLPUtils
import com.FreeRave.remindme.utils.NotificationUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal sealed interface AddParseFeedback {
    data class RateLimited(val waitMillis: Long) : AddParseFeedback
    data object OfflineFallback : AddParseFeedback
}

@HiltViewModel
class AddReminderViewModel @Inject constructor(
    private val application: Application,
    private val reminderService: ReminderService,
    private val authService: FirebaseAuthServiceInterface,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val geminiService: GeminiService,
    private val authRateLimiter: AuthRateLimiter
) : ViewModel() {

    private val _isParsing = MutableStateFlow(false)
    val isParsing: StateFlow<Boolean> = _isParsing.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _draft = MutableStateFlow(ReminderDraft())
    internal val draft: StateFlow<ReminderDraft> = _draft.asStateFlow()

    private val _parseFeedback = Channel<AddParseFeedback>(Channel.BUFFERED)
    internal val parseFeedback = _parseFeedback.receiveAsFlow()

    @Volatile private var defaultHour: Int = UserPreferencesRepository.NO_DEFAULT_TIME_SET
    @Volatile private var defaultMinute: Int = UserPreferencesRepository.NO_DEFAULT_TIME_SET

    init {
        viewModelScope.launch {
            userPreferencesRepository.defaultReminderHour.collect { defaultHour = it }
        }
        viewModelScope.launch {
            userPreferencesRepository.defaultReminderMinute.collect { defaultMinute = it }
        }
    }

    internal fun ensureInitialTime(hour: Int, minute: Int) {
        defaultHour = hour
        defaultMinute = minute
        _draft.update { current ->
            if (current.reminderTimeMillis == null) {
                current.copy(reminderTimeMillis = initialReminderTime(System.currentTimeMillis(), hour, minute))
            } else {
                current
            }
        }
    }

    internal fun onFormEvent(event: ReminderFormEvent) {
        _draft.update { current ->
            val updated = when (event) {
                is ReminderFormEvent.LocationEnabled -> {
                    val next = current.update(event)
                    if (event.enabled) next.copy(timeAlertEnabled = false) else next
                }
                else -> current.update(event)
            }
            if (updated.needsTimeAlert && updated.reminderTimeMillis == null) {
                updated.copy(reminderTimeMillis = initialReminderTime(System.currentTimeMillis(), defaultHour, defaultMinute))
            } else {
                updated
            }
        }
    }

    internal fun applyAiDraft(aiDraft: AiReminderDraft) {
        _draft.update { current ->
            current.copy(
                prompt = aiDraft.sourceText,
                title = aiDraft.title.take(MAX_REMINDER_TITLE_LENGTH),
                description = "",
                category = aiDraft.category.take(MAX_REMINDER_CATEGORY_LENGTH),
                reminderTimeMillis = aiDraft.reminderTime,
                timeAlertEnabled = true,
                isRecurring = aiDraft.isRecurring,
                recurrenceIntervalMillis = if (aiDraft.isRecurring) aiDraft.recurrenceIntervalMillis else null,
                recurrenceEndTime = if (aiDraft.isRecurring) aiDraft.recurrenceEndTime else null,
                isLocationBased = false,
                latitude = null,
                longitude = null,
                geofenceRadius = 200f,
                geofenceTransitionType = 0,
                geofenceDwellTimeMillis = null,
                geofencePriority = 1
            )
        }
    }

    internal fun applyTemplate(template: ReminderTemplate) {
        _draft.update { current ->
            val withLocation = current.update(ReminderFormEvent.LocationEnabled(template.isLocationBased))
            val timeEnabled = !template.isLocationBased || template.isRecurring
            val base = withLocation.copy(
                title = template.title.take(MAX_REMINDER_TITLE_LENGTH),
                description = template.description,
                category = template.category.take(MAX_REMINDER_CATEGORY_LENGTH),
                isRecurring = template.isRecurring,
                recurrenceIntervalMillis = if (template.isRecurring) template.recurrenceIntervalMillis ?: DAY_MILLIS else null,
                recurrenceEndTime = null,
                timeAlertEnabled = timeEnabled
            )
            if (base.needsTimeAlert && base.reminderTimeMillis == null) {
                base.copy(reminderTimeMillis = initialReminderTime(System.currentTimeMillis(), defaultHour, defaultMinute))
            } else {
                base
            }
        }
    }

    suspend fun getLocationHistory(): List<LocationHistoryEntry> {
        return try {
            val locationUtils = com.FreeRave.remindme.utils.LocationUtils(application.applicationContext)
            locationUtils.getLocationHistory()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun addCurrentLocationToHistory() {
        val current = _draft.value
        val lat = current.latitude
        val lng = current.longitude
        if (lat != null && lng != null) {
            try {
                val locationUtils = com.FreeRave.remindme.utils.LocationUtils(application.applicationContext)
                locationUtils.addLocationToHistory(lat, lng, null, current.title.takeIf { it.isNotBlank() })
            } catch (_: Exception) {
                // Silently fail for location history
            }
        }
    }

    fun parseNaturalLanguageInput() {
        val inputText = _draft.value.prompt
        if (inputText.isBlank() || _isParsing.value) {
            return
        }
        val waitMillis = authRateLimiter.tryConsume(RateLimitAction.AI_REQUEST)
        if (waitMillis > 0L) {
            _parseFeedback.trySend(AddParseFeedback.RateLimited(waitMillis))
            return
        }

        _isParsing.value = true
        viewModelScope.launch {
            var usedFallback = false
            try {
                val jsonResponse = geminiService.parseReminderToJSON(inputText)
                if (jsonResponse != null) {
                    val cleanJson = jsonResponse
                        .replace("```json", "")
                        .replace("```", "")
                        .trim()
                    val jsonObject = JSONObject(cleanJson)
                    val parsedTitle = jsonObject.optString("title", inputText)
                        .ifBlank { inputText }
                        .take(MAX_REMINDER_TITLE_LENGTH)
                    val parsedTime = if (jsonObject.has("reminderTime") && !jsonObject.isNull("reminderTime")) {
                        jsonObject.getLong("reminderTime")
                    } else null
                    val recurring = jsonObject.optBoolean("isRecurring", false)
                    val interval = if (recurring) {
                        jsonObject.optLong("recurrenceIntervalMillis", DAY_MILLIS).takeIf { it > 0 } ?: DAY_MILLIS
                    } else null
                    val detectedCategory = jsonObject.optString("category", "")
                        .takeIf { it.isNotBlank() && it != "null" }
                        ?.take(MAX_REMINDER_CATEGORY_LENGTH)

                    _draft.update { current ->
                        val effectiveTime = parsedTime ?: if (recurring && current.reminderTimeMillis == null) {
                            System.currentTimeMillis() + (interval ?: 60_000L)
                        } else current.reminderTimeMillis
                        current.copy(
                            title = parsedTitle,
                            reminderTimeMillis = effectiveTime,
                            timeAlertEnabled = if (parsedTime != null || recurring) true else current.timeAlertEnabled,
                            isRecurring = recurring,
                            recurrenceIntervalMillis = interval,
                            recurrenceEndTime = null,
                            category = detectedCategory ?: current.category
                        )
                    }
                } else {
                    usedFallback = true
                    fallbackToOfflineNLP(inputText)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: AiRateLimitException) {
                val backoff = authRateLimiter.recordServerRateLimit(RateLimitAction.AI_REQUEST)
                _parseFeedback.trySend(AddParseFeedback.RateLimited(backoff))
            } catch (e: Exception) {
                Log.e("AddReminderViewModel", "AI Parsing failed, falling back to NLPUtils", e)
                usedFallback = true
                fallbackToOfflineNLP(inputText)
            } finally {
                _isParsing.value = false
            }

            if (usedFallback) {
                _parseFeedback.trySend(AddParseFeedback.OfflineFallback)
            }
        }
    }

    private fun fallbackToOfflineNLP(inputText: String) {
        val parsedInfo = NLPUtils.parseReminderText(inputText)
        _draft.update { current ->
            val effectiveTime = parsedInfo.reminderTime ?: if (parsedInfo.isRecurring) {
                System.currentTimeMillis() + (parsedInfo.recurrenceIntervalMillis ?: 60_000L)
            } else current.reminderTimeMillis
            current.copy(
                title = parsedInfo.title.take(MAX_REMINDER_TITLE_LENGTH),
                reminderTimeMillis = effectiveTime,
                timeAlertEnabled = if (parsedInfo.reminderTime != null || parsedInfo.isRecurring) true else current.timeAlertEnabled,
                isRecurring = parsedInfo.isRecurring,
                recurrenceIntervalMillis = parsedInfo.recurrenceIntervalMillis,
                recurrenceEndTime = parsedInfo.recurrenceEndTime
            )
        }
    }

    internal fun addReminder(
        draft: ReminderDraft,
        customId: String,
        onComplete: (ReminderSaveResult?) -> Unit
    ) {
        if (_isSaving.value) return
        val now = System.currentTimeMillis()
        val userId = authService.getCurrentUserId()
        if (userId.isBlank() || draft.validate(now).isNotEmpty()) {
            onComplete(null)
            return
        }
        val safeCustomId = customId.trim().take(MAX_REMINDER_CUSTOM_ID_LENGTH)
        val reminder = draft.applyTo(Reminder(customId = safeCustomId, userId = userId), now)
        _isSaving.value = true
        viewModelScope.launch {
            try {
                val result = reminderService.addReminder(reminder)
                if (result.reminder.id.isNotBlank()) {
                    withContext(NonCancellable) {
                        val snoozeMinutes = userPreferencesRepository.defaultSnoozeMinutes.first()
                        val soundResourceName = userPreferencesRepository.selectedNotificationSound.first()
                            ?: UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME

                        NotificationUtils.scheduleNotification(
                            context = application.applicationContext,
                            reminder = result.reminder,
                            snoozeMinutes = snoozeMinutes,
                            soundResourceName = soundResourceName,
                            allowDueNow = true
                        )
                    }
                    onComplete(result)
                } else {
                    onComplete(null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onComplete(null)
            } finally {
                _isSaving.value = false
            }
        }
    }
}
