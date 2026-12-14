package com.FreeRave.remindme.screens.badges

import com.FreeRave.remindme.R
import com.FreeRave.remindme.model.Reminder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BadgeCatalogTest {
    @Test fun aTipAwardsSupporterWithoutGrantingPro() {
        val badges = badgeCatalog(emptyList(), ownsPro = false, isSupporter = true)
        assertTrue(badges.single { it.title == R.string.badge_supporter_title }.earned)
        assertFalse(badges.single { it.title == R.string.badge_pro_title }.earned)
    }

    @Test fun arrivalAndReminderMilestonesUseActualReminderData() {
        val reminders = List(9) { Reminder(id = it.toString()) } +
            Reminder(id = "home", isLocationBased = true, locationCompleted = true)
        val badges = badgeCatalog(reminders, ownsPro = true, isSupporter = false).associateBy { it.title }
        assertEquals(1f, badges.getValue(R.string.badge_ten_title).fraction, 0f)
        assertTrue(badges.getValue(R.string.badge_place_title).earned)
        assertTrue(badges.getValue(R.string.badge_arrival_title).earned)
        assertTrue(badges.getValue(R.string.badge_pro_title).earned)
    }
}
