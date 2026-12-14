package com.FreeRave.remindme.screens.home

import android.app.Application
import android.content.SharedPreferences
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.model.QuickFilter
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.reminders.ReminderAlarmStore
import com.FreeRave.remindme.reminders.locationTrigger
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.GeofenceService
import com.FreeRave.remindme.service.LocationAccess
import com.FreeRave.remindme.service.ReminderService
import com.FreeRave.remindme.utils.NotificationUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal sealed interface HomeEffect {
    data class ReminderDeleted(val reminderId: String, val title: String) : HomeEffect
    data class ReminderSnoozed(val minutes: Int) : HomeEffect
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val application: Application,
    private val reminderService: ReminderService,
    private val geofenceService: GeofenceService,
    private val authService: FirebaseAuthServiceInterface,
    private val userPreferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val _unfilteredReminders = MutableStateFlow<List<Reminder>>(emptyList())
    private val _visibleAllReminders = MutableStateFlow<List<Reminder>>(emptyList())
    val allReminders: StateFlow<List<Reminder>> = _visibleAllReminders.asStateFlow()
    private val _reminders = MutableStateFlow<List<Reminder>>(emptyList())
    val reminders: StateFlow<List<Reminder>> = _reminders

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _selectedCategory = MutableStateFlow<String?>(null)
    val selectedCategory: StateFlow<String?> = _selectedCategory

    private val _selectedQuickFilter = MutableStateFlow(QuickFilter.ALL)
    val selectedQuickFilter: StateFlow<QuickFilter> = _selectedQuickFilter

    private val _sortOrder = MutableStateFlow(HomeSortOrder.NEWEST)
    internal val sortOrder: StateFlow<HomeSortOrder> = _sortOrder.asStateFlow()

    private val _isRefreshing = MutableStateFlow(true)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()
    private val _hasError = MutableStateFlow(false)
    val hasError = _hasError.asStateFlow()
    private var remindersJob: Job? = null

    private val _showGpsEnableDialog = MutableStateFlow(false)
    val showGpsEnableDialog: StateFlow<Boolean> = _showGpsEnableDialog

    private val _userName = MutableStateFlow<String?>(null)
    val userName: StateFlow<String?> = _userName.asStateFlow()

    private val _snoozedUntilById = MutableStateFlow<Map<String, Long>>(emptyMap())
    val snoozedUntilById: StateFlow<Map<String, Long>> = _snoozedUntilById.asStateFlow()

    private val _effects = Channel<HomeEffect>(Channel.BUFFERED)
    internal val effects = _effects.receiveAsFlow()

    private val pendingDeleteIds = mutableSetOf<String>()
    private val pendingDeleteJobs = mutableMapOf<String, Job>()
    private val deletionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val alarmStore = ReminderAlarmStore(application.applicationContext)
    private val alarmStoreListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshSnoozes()
    }

    private var locationAccess = LocationAccess.current(application)

    init {
        alarmStore.registerChangeListener(alarmStoreListener)
        viewModelScope.launch {
            authService.currentUserIdFlow().distinctUntilChanged().collectLatest { userId ->
                remindersJob?.cancel()
                commitAllPendingDeletes()
                _unfilteredReminders.value = emptyList()
                _visibleAllReminders.value = emptyList()
                _reminders.value = emptyList()
                _snoozedUntilById.value = emptyMap()
                _hasError.value = false
                _showGpsEnableDialog.value = false
                if (userId.isNotBlank()) {
                    _isRefreshing.value = true
                    try {
                        authService.refreshCurrentUser()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Ignore reload error if offline
                    }
                    _userName.value = authService.getUserDisplayName()
                    refreshSnoozes(userId)
                    loadRemindersForUser(userId)
                } else {
                    geofenceService.reconcile(userId, emptyList(), authoritative = true)
                    _userName.value = null
                    _isRefreshing.value = false
                }
            }
        }
    }

    private fun loadRemindersForUser(userId: String) {
        remindersJob?.cancel()
        remindersJob = viewModelScope.launch {
            _isRefreshing.value = true
            _hasError.value = false
            try {
                reminderService.observeReminders(userId).collectLatest { snapshot ->
                    val newReminders = snapshot.reminders
                    if (authService.getCurrentUserId() != userId) return@collectLatest
                    _unfilteredReminders.value = newReminders
                    recomputeVisibleReminders()
                    _isRefreshing.value = false
                    try {
                        withContext(Dispatchers.IO) {
                            NotificationUtils.reconcileNotifications(application.applicationContext, newReminders, userId)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        /* The list remains usable when local notification storage is unavailable. */
                    }

                    if (!snapshot.hasPendingWrites) {
                        geofenceService.reconcile(userId, newReminders, snapshot.authoritative)
                        if (newReminders.any { it.locationTrigger() != null } &&
                            LocationAccess.current(application) == LocationAccess.LOCATION_OFF
                        ) _showGpsEnableDialog.value = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("HomeViewModel", "Error collecting reminders for user: $userId", e)
                _isRefreshing.value = false
                _hasError.value = true
            }
        }
    }

    fun refreshReminders() {
        val userId = authService.getCurrentUserId()
        if (userId.isNotBlank()) {
            loadRemindersForUser(userId)
        }
    }

    fun onResume() {
        refreshSnoozes()
        val access = LocationAccess.current(application)
        if (access != locationAccess) {
            locationAccess = access
            viewModelScope.launch {
                geofenceService.invalidateRegistrations()
                if (access == LocationAccess.READY) refreshReminders()
            }
        }
    }

    fun quickSnooze(reminder: Reminder) {
        viewModelScope.launch(Dispatchers.IO) {
            val minutes = try {
                userPreferencesRepository.defaultSnoozeMinutes.first()
            } catch (_: Exception) {
                UserPreferencesRepository.DEFAULT_SNOOZE_MINUTES_VALUE
            }
            val sound = try {
                userPreferencesRepository.selectedNotificationSound.first()
                    ?: UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME
            } catch (_: Exception) {
                UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME
            }
            val wakeAt = NotificationUtils.snoozeReminderNow(
                context = application.applicationContext,
                reminder = reminder,
                minutes = minutes,
                soundResourceName = sound
            )
            if (wakeAt != null) {
                refreshSnoozes()
                _effects.trySend(HomeEffect.ReminderSnoozed(minutes))
            }
        }
    }

    fun cancelSnooze(reminderId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            NotificationUtils.cancelSnooze(application.applicationContext, reminderId)
            refreshSnoozes()
        }
    }

    private fun refreshSnoozes(userId: String = authService.getCurrentUserId()) {
        _snoozedUntilById.value = if (userId.isBlank()) {
            emptyMap()
        } else {
            alarmStore.activeSnoozesForUser(userId, System.currentTimeMillis())
        }
        recomputeVisibleReminders()
    }

    fun searchReminders(query: String) {
        _searchQuery.value = query
        recomputeVisibleReminders()
    }

    fun selectCategory(category: String?) {
        _selectedCategory.value = category
        recomputeVisibleReminders()
    }

    fun selectQuickFilter(filter: QuickFilter) {
        _selectedQuickFilter.value = filter
        recomputeVisibleReminders()
    }

    fun toggleSortOrder() {
        _sortOrder.value = if (_sortOrder.value == HomeSortOrder.NEWEST) {
            HomeSortOrder.SOONEST
        } else {
            HomeSortOrder.NEWEST
        }
        recomputeVisibleReminders()
    }

    private fun recomputeVisibleReminders() {
        val visibleSource = _unfilteredReminders.value.filterNot { it.id in pendingDeleteIds }
        _visibleAllReminders.value = visibleSource
        _reminders.value = filterHomeReminders(
            reminders = visibleSource,
            query = _searchQuery.value,
            category = _selectedCategory.value,
            quickFilter = _selectedQuickFilter.value,
            sortOrder = _sortOrder.value,
            snoozedUntilById = _snoozedUntilById.value
        )
    }

    fun deleteReminder(reminderId: String) {
        if (reminderId in pendingDeleteIds) return
        val target = _unfilteredReminders.value.find { it.id == reminderId } ?: return
        pendingDeleteIds.add(reminderId)
        recomputeVisibleReminders()
        _effects.trySend(HomeEffect.ReminderDeleted(reminderId, target.title))

        val job = viewModelScope.launch {
            delay(UNDO_DELETE_DELAY_MS)
            commitDelete(reminderId)
        }
        pendingDeleteJobs[reminderId] = job
    }

    fun undoDelete(reminderId: String) {
        pendingDeleteJobs.remove(reminderId)?.cancel()
        if (pendingDeleteIds.remove(reminderId)) {
            recomputeVisibleReminders()
        }
    }

    private fun commitDelete(reminderId: String) {
        pendingDeleteJobs.remove(reminderId)
        if (!pendingDeleteIds.remove(reminderId)) return
        deletionScope.launch {
            withContext(NonCancellable) {
                try {
                    reminderService.deleteReminder(reminderId)
                    NotificationUtils.cancelNotification(application.applicationContext, reminderId)
                } catch (e: Exception) {
                    Log.e("HomeViewModel", "Error deleting reminder $reminderId", e)
                }
            }
        }
    }

    private fun commitAllPendingDeletes() {
        val ids = pendingDeleteIds.toList()
        ids.forEach { id ->
            pendingDeleteJobs.remove(id)?.cancel()
            commitDelete(id)
        }
    }

    fun dismissGpsDialog() {
        _showGpsEnableDialog.value = false
    }

    fun enableGps() {
        com.FreeRave.remindme.utils.LocationUtils.openLocationSettings(application.applicationContext)
        _showGpsEnableDialog.value = false
    }

    override fun onCleared() {
        alarmStore.unregisterChangeListener(alarmStoreListener)
        commitAllPendingDeletes()
        super.onCleared()
    }

    companion object {
        private const val UNDO_DELETE_DELAY_MS = 4_500L
    }
}
