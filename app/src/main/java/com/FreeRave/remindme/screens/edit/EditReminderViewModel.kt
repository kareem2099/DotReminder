package com.FreeRave.remindme.screens.edit

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.ReminderService
import com.FreeRave.remindme.ui.reminder.ReminderDraft
import com.FreeRave.remindme.ui.reminder.ReminderFormEvent
import com.FreeRave.remindme.ui.reminder.applyTo
import com.FreeRave.remindme.ui.reminder.initialReminderTime
import com.FreeRave.remindme.ui.reminder.needsTimeAlert
import com.FreeRave.remindme.ui.reminder.shouldResetLocationCompleted
import com.FreeRave.remindme.ui.reminder.toDraft
import com.FreeRave.remindme.ui.reminder.update
import com.FreeRave.remindme.ui.reminder.validate
import com.FreeRave.remindme.utils.NotificationUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class EditReminderViewModel @Inject constructor(
    private val application: Application,
    private val reminderService: ReminderService,
    private val authService: FirebaseAuthServiceInterface,
    private val userPreferencesRepository: UserPreferencesRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(EditReminderUiState())
    internal val uiState = _uiState.asStateFlow()
    private val _effects = Channel<EditReminderEffect>(Channel.BUFFERED)
    internal val effects = _effects.receiveAsFlow()
    private var loadJob: Job? = null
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

    fun loadReminder(id: String) {
        if (_uiState.value.original?.id == id) return
        loadJob?.cancel()
        _uiState.value = EditReminderUiState()
        val currentUserId = authService.getCurrentUserId()
        if (id.isBlank() || currentUserId.isBlank()) {
            _uiState.value = EditReminderUiState(isLoading = false)
            return
        }
        loadJob = viewModelScope.launch {
            try {
                val reminder = reminderService.getReminder(id)
                    ?.takeIf { it.userId == currentUserId }
                ensureActive()
                _uiState.value = EditReminderUiState(
                    original = reminder, draft = reminder?.toDraft() ?: ReminderDraft(),
                    isLoading = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.value = EditReminderUiState(isLoading = false)
            }
        }
    }

    internal fun updateDraft(event: ReminderFormEvent) {
        _uiState.update { state ->
            if (state.isLoading || state.isSaving || state.original == null) {
                state
            } else {
                val updatedDraft = state.draft.update(event).let { next ->
                    if (next.needsTimeAlert && next.reminderTimeMillis == null) {
                        next.copy(reminderTimeMillis = initialReminderTime(System.currentTimeMillis(), defaultHour, defaultMinute))
                    } else {
                        next
                    }
                }
                state.copy(draft = updatedDraft)
            }
        }
    }

    fun saveReminder() {
        val state = _uiState.value
        val original = state.original ?: return
        if (state.isSaving || state.isLoading || !state.hasChanges) return
        val currentUserId = authService.getCurrentUserId()
        if (currentUserId.isBlank() || original.userId != currentUserId) {
            _effects.trySend(EditReminderEffect.SAVE_FAILED)
            return
        }
        val now = System.currentTimeMillis()
        _uiState.update { it.copy(validationRequest = it.validationRequest + 1) }
        if (state.draft.validate(now, original.reminderTime).isNotEmpty()) {
            _effects.trySend(EditReminderEffect.VALIDATION_FAILED)
            return
        }
        val updated = state.draft.applyTo(original, now)
        val resetLocationCompleted = original.shouldResetLocationCompleted(updated)
        val timeChanged = original.reminderTime != updated.reminderTime
        _uiState.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            try {
                val result = reminderService.updateReminder(updated, resetLocationCompleted = resetLocationCompleted)
                withContext(NonCancellable) {
                    if (timeChanged) {
                        NotificationUtils.cancelNotification(application.applicationContext, original.id)
                    }
                    val snoozeMinutes = userPreferencesRepository.defaultSnoozeMinutes.first()
                    val sound = userPreferencesRepository.selectedNotificationSound.first()
                        ?: UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME
                    NotificationUtils.scheduleNotification(
                        context = application.applicationContext,
                        reminder = result.reminder,
                        snoozeMinutes = snoozeMinutes,
                        soundResourceName = sound,
                        allowDueNow = timeChanged
                    )
                }
                _uiState.update { it.copy(original = result.reminder, draft = result.reminder.toDraft()) }
                _effects.send(if (result.locationAlertReady) EditReminderEffect.SAVED else EditReminderEffect.SAVED_WITHOUT_LOCATION_ALERT)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _effects.send(EditReminderEffect.SAVE_FAILED)
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }
}
