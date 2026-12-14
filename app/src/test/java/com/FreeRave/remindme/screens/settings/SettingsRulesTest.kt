package com.FreeRave.remindme.screens.settings

import com.FreeRave.remindme.data.ThemeSetting
import com.FreeRave.remindme.pro.isProOnlyTheme
import org.junit.Assert.*
import org.junit.Test

class SettingsRulesTest {
    @Test fun `standard themes are always free`() {
        listOf(ThemeSetting.LIGHT, ThemeSetting.DARK, ThemeSetting.SYSTEM).forEach {
            assertFalse(it.isProOnlyTheme)
        }
    }

    @Test fun `custom accent themes are Pro only`() {
        listOf(
            ThemeSetting.OCEAN_BLUE,
            ThemeSetting.FOREST_GREEN,
            ThemeSetting.SUNSET_ORANGE,
            ThemeSetting.MIDNIGHT_PURPLE,
            ThemeSetting.CANDY
        ).forEach {
            assertTrue(it.isProOnlyTheme)
        }
    }

    @Test fun `midnight and end of day are valid default times`() {
        assertTrue(hasDefaultReminderTime(0, 0))
        assertTrue(hasDefaultReminderTime(23, 59))
    }

    @Test fun `an absent or partially set default time stays unset`() {
        listOf(-1 to -1, -1 to 30, 8 to -1).forEach { (hour, minute) ->
            assertFalse(hasDefaultReminderTime(hour, minute))
        }
    }

    @Test fun `corrupt time preferences cannot reach the picker`() {
        listOf(24 to 0, 8 to 60, -2 to 0, 1 to -2, Int.MAX_VALUE to 30).forEach { (hour, minute) ->
            assertFalse(hasDefaultReminderTime(hour, minute))
        }
    }
}
