package com.FreeRave.remindme.screens.badges

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.ReminderService
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
internal class BadgeViewModel @Inject constructor(auth: FirebaseAuthServiceInterface, reminders: ReminderService) : ViewModel() {
    @OptIn(ExperimentalCoroutinesApi::class)
    val reminders = auth.currentUserIdFlow().distinctUntilChanged().flatMapLatest { userId ->
        if (userId.isBlank()) flowOf(emptyList<Reminder>())
        else reminders.getReminders(userId).onStart { emit(emptyList()) }.catch { emit(emptyList()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), emptyList())
}
