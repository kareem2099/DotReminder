package com.FreeRave.remindme.screens.settings

import com.FreeRave.remindme.data.ThemeSetting
import com.FreeRave.remindme.data.UserPreferencesRepository

internal data class SettingsUiState(
    val theme: ThemeSetting = ThemeSetting.SYSTEM,
    val soundResource: String = UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME,
    val snoozeMinutes: Int = UserPreferencesRepository.DEFAULT_SNOOZE_MINUTES_VALUE,
    val vibrationEnabled: Boolean = UserPreferencesRepository.DEFAULT_VIBRATION_ENABLED,
    val defaultHour: Int = UserPreferencesRepository.NO_DEFAULT_TIME_SET,
    val defaultMinute: Int = UserPreferencesRepository.NO_DEFAULT_TIME_SET,
    val isDeleting: Boolean = false
)

internal enum class SettingsPanel { THEME, SOUND, SNOOZE, DEFAULT_TIME, CLEAR_REMINDERS }

internal fun hasDefaultReminderTime(hour: Int, minute: Int): Boolean = hour in 0..23 && minute in 0..59
