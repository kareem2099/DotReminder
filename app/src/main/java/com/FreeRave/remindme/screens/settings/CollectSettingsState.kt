package com.FreeRave.remindme.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun SettingsViewModel.collectSettingsState(): SettingsUiState {
    val theme by selectedTheme.collectAsStateWithLifecycle()
    val sound by selectedSoundResourceName.collectAsStateWithLifecycle()
    val snooze by selectedSnoozeMinutes.collectAsStateWithLifecycle()
    val vibration by isVibrationEnabled.collectAsStateWithLifecycle()
    val hour by defaultReminderHour.collectAsStateWithLifecycle()
    val minute by defaultReminderMinute.collectAsStateWithLifecycle()
    val deleting by isDeleting.collectAsStateWithLifecycle()
    return SettingsUiState(theme, sound, snooze, vibration, hour, minute, deleting)
}
