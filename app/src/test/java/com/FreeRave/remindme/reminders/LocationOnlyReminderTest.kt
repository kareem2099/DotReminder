package com.FreeRave.remindme.reminders

import com.FreeRave.remindme.model.QuickFilter
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.model.hasScheduledTime
import com.FreeRave.remindme.screens.calendar.firstOccurrenceInRange
import com.FreeRave.remindme.screens.home.filterHomeReminders
import com.FreeRave.remindme.ui.reminder.ReminderDraft
import com.FreeRave.remindme.ui.reminder.ReminderFormError
import com.FreeRave.remindme.ui.reminder.ReminderFormEvent
import com.FreeRave.remindme.ui.reminder.applyTo
import com.FreeRave.remindme.ui.reminder.toDraft
import com.FreeRave.remindme.ui.reminder.update
import com.FreeRave.remindme.ui.reminder.validate
import org.junit.Assert.*
import org.junit.Test

class LocationOnlyReminderTest {
    private val now = 1_800_000_000_000L
    private val draft = ReminderDraft(
        title = "Bring the keys", isLocationBased = true, timeAlertEnabled = false,
        latitude = 30.0, longitude = 31.0, geofenceTransitionType = 1
    )

    @Test fun locationOnlyCanBeSavedWithoutATimeOrRecurrence() {
        val locationOnly = draft.copy(isRecurring = true, recurrenceIntervalMillis = 60_000)
        assertTrue(locationOnly.validate(now).isEmpty())
        val saved = locationOnly.applyTo(Reminder(userId = "user"), now)
        val loaded = Reminder.fromMap(saved.toMap())
        assertFalse(loaded.hasScheduledTime)
        assertFalse(loaded.isRecurring)
        assertNull(loaded.recurrenceIntervalMillis)
        assertNull(loaded.toDraft().reminderTimeMillis)
        assertNotNull(loaded.locationTrigger())
        assertTrue(ReminderFormError.LOCATION in draft.copy(latitude = null).validate(now))
    }

    @Test fun oldLocationRemindersRetainTheirTimeAndTimeIsRequiredWhenEnabled() {
        val legacy = Reminder.fromMap(mapOf("title" to "Bring the keys", "isLocationBased" to true,
            "reminderTime" to now + 60_000, "latitude" to 30.0, "longitude" to 31.0))
        assertTrue(legacy.toDraft().timeAlertEnabled)
        assertEquals(legacy.reminderTime, legacy.toDraft().applyTo(legacy, now).reminderTime)
        assertTrue(ReminderFormError.TIME in draft.update(ReminderFormEvent.TimeAlert(true)).validate(now))
        assertTrue(ReminderFormError.TIME in draft.update(ReminderFormEvent.LocationEnabled(false)).validate(now))
    }

    @Test fun locationOnlyRemindersStayInAllWithoutTakingACalendarSlotOrBecomingOverdue() {
        val reminder = draft.applyTo(Reminder(id = "location"), now)
        assertEquals(listOf(reminder), filterHomeReminders(listOf(reminder), "", null, QuickFilter.ALL, now))
        assertTrue(filterHomeReminders(listOf(reminder), "", null, QuickFilter.OVERDUE, now).isEmpty())
        assertNull(firstOccurrenceInRange(reminder, 0, now + 1))
    }

    @Test fun completedLocationReminderStaysVisibleWithoutAnActiveGeofence() {
        val reminder = draft.applyTo(Reminder(id = "location"), now)
        assertFalse(Reminder.fromMap(reminder.toMap() - "locationCompleted").locationCompleted)
        val completed = Reminder.fromMap(reminder.copy(locationCompleted = true).toMap(), reminder.id)
        assertTrue(completed.locationCompleted)
        assertNull(completed.locationTrigger())
        assertEquals(listOf(completed), filterHomeReminders(listOf(completed), "", null, QuickFilter.COMPLETED, now))
        assertTrue(filterHomeReminders(listOf(completed), "", null, QuickFilter.OVERDUE, now).isEmpty())
        assertTrue(completed.copy(reminderTime = now + 60_000).hasScheduledTime)
    }
}
