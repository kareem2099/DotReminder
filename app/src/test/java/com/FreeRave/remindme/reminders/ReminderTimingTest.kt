package com.FreeRave.remindme.reminders

import org.junit.Assert.*
import org.junit.Test
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.navigation.Screen
import com.FreeRave.remindme.resolveNotificationDeepLink
import com.FreeRave.remindme.widget.selectUpcomingWidgetReminders

class ReminderTimingTest {
    @Test fun aNewReminderThatBecomesDueDuringItsSaveStillGetsAnAlert() {
        assertEquals(2_000L, initialReminderTrigger(1_000, null, null, 1_500, true))
        assertEquals(2_000L, initialReminderTrigger(1_000, 500, null, 1_500, true))
        assertNull(initialReminderTrigger(1_000, null, null, 1_500, false))
        assertNull(initialReminderTrigger(1_000, 500, 1_400, 1_500, true))
    }
    @Test fun activeRepeatsDisplayTheirUpcomingOccurrenceInsteadOfStayingOverdue() {
        val reminder = Reminder(reminderTime = 1_000, isRecurring = true, recurrenceIntervalMillis = 500)
        assertEquals(2_000L, reminder.upcomingTime(1_700))
        assertEquals(1_000L, reminder.copy(recurrenceEndTime = 1_500).upcomingTime(1_700))
    }
    @Test fun aOneTimeReminderIsScheduledOnlyInTheFuture() {
        assertEquals(1_000L, nextReminderOccurrence(1_000, null, null, 900))
        assertNull(nextReminderOccurrence(1_000, null, null, 1_000))
        assertNull(nextReminderOccurrence(1_000, null, null, 1_500))
    }
    @Test fun repeatingRemindersAdvanceFromTheirAnchorAfterDelivery() {
        assertEquals(1_500L, nextReminderOccurrence(1_000, 500, null, 1_000))
        assertEquals(2_000L, nextReminderOccurrence(1_000, 500, null, 1_700))
    }
    @Test fun rebootSkipsMissedRepeatsWithoutDriftingTheSchedule() {
        assertEquals(6_000L, nextReminderOccurrence(1_000, 500, null, 5_900))
    }
    @Test fun recurrenceStopsAtItsEndAndAllowsTheFinalOccurrence() {
        assertEquals(2_000L, nextReminderOccurrence(1_000, 500, 2_000, 1_500))
        assertNull(nextReminderOccurrence(1_000, 500, 2_000, 2_000))
        assertNull(nextReminderOccurrence(1_000, 500, 900, 0))
    }
    @Test fun invalidIntervalsAndTimestampsNeverCreateAlarmLoops() {
        assertNull(nextReminderOccurrence(0, 500, null, 0))
        assertNull(nextReminderOccurrence(1_000, 0, null, 1_000))
        assertNull(nextReminderOccurrence(1_000, -5, null, 1_000))
    }
    @Test fun overflowingDatesNeverWrapAroundIntoAnImmediateAlarm() {
        assertNull(nextReminderOccurrence(Long.MAX_VALUE - 2, 10, null, Long.MAX_VALUE - 1))
        assertNull(nextReminderOccurrence(1, 1, null, Long.MAX_VALUE))
    }
    @Test fun deliveryPrerequisitesAreCheckedInOrder() {
        assertEquals(DeliveryRequirement.NOTIFICATIONS, deliveryRequirement(false, false, false))
        assertEquals(DeliveryRequirement.CHANNEL, deliveryRequirement(true, false, false))
        assertEquals(DeliveryRequirement.EXACT_ALARM, deliveryRequirement(true, true, false))
        assertEquals(DeliveryRequirement.READY, deliveryRequirement(true, true, true))
    }
    @Test fun channelIdsAreStableAndChangeOnlyForExplicitSoundOrVibrationChoices() {
        assertEquals(reminderChannelId("alarm_sound_1", true), reminderChannelId("alarm_sound_1", true))
        assertNotEquals(reminderChannelId("alarm_sound_1", true), reminderChannelId("alarm_sound_1", false))
        assertNotEquals(reminderChannelId("alarm_sound_1", true), reminderChannelId("", true))
        assertEquals(reminderChannelId("", true), reminderChannelId("invalid/sound", true))
    }

    @Test fun earlyAlarmWithinToleranceDeliversAndFarEarlyRearmsInsteadOfDropping() {
        val trigger = 100_000L
        assertEquals(AlarmDeliveryDecision.DELIVER, evaluateAlarmDelivery(trigger, false, trigger, trigger))
        assertEquals(AlarmDeliveryDecision.DELIVER, evaluateAlarmDelivery(trigger, false, trigger, trigger - 3_000L))
        assertEquals(AlarmDeliveryDecision.REARM, evaluateAlarmDelivery(trigger, false, trigger, trigger - 10_000L))
        assertEquals(AlarmDeliveryDecision.IGNORE, evaluateAlarmDelivery(trigger, true, trigger, trigger))
        assertEquals(AlarmDeliveryDecision.IGNORE, evaluateAlarmDelivery(trigger, false, trigger - 1, trigger))
    }

    @Test fun missedOneTimeAlarmsCatchUpAfterRebootWhileRecurringUsesShortWindow() {
        val trigger = 1_000_000L
        val tenMinutesLater = trigger + 10 * 60_000L
        val twoDaysLater = trigger + 2 * MISSED_ALARM_CATCHUP_WINDOW_MILLIS
        assertTrue(shouldCatchUpMissedAlarm(trigger, delivered = false, isRecurring = false, now = tenMinutesLater))
        assertFalse(shouldCatchUpMissedAlarm(trigger, delivered = true, isRecurring = false, now = tenMinutesLater))
        assertFalse(shouldCatchUpMissedAlarm(trigger, delivered = false, isRecurring = false, now = twoDaysLater))
        assertTrue(shouldCatchUpMissedAlarm(trigger, delivered = false, isRecurring = true, now = trigger + 30_000L))
        assertFalse(shouldCatchUpMissedAlarm(trigger, delivered = false, isRecurring = true, now = tenMinutesLater))
    }

    @Test fun notificationDeepLinksResolveToEditRouteAndRejectUnknownTargets() {
        assertEquals(Screen.Edit.createRoute("r-1"), resolveNotificationDeepLink("dotreminder", "reminder-alert", "r-1"))
        assertEquals(Screen.Edit.createRoute("r-2"), resolveNotificationDeepLink("dotreminder", "location-alert", "r-2"))
        assertEquals(Screen.Edit.createRoute("r-3"), resolveNotificationDeepLink("dotreminder", "upcoming-alarm", "r-3"))
        assertEquals(Screen.Edit.createRoute("r-4"), resolveNotificationDeepLink("dotreminder", "widget-reminder", "r-4"))
        assertNull(resolveNotificationDeepLink("https", "reminder-alert", "r-1"))
        assertNull(resolveNotificationDeepLink("dotreminder", "unknown", "r-1"))
        assertNull(resolveNotificationDeepLink("dotreminder", "reminder-alert", ""))
    }

    @Test fun upcomingWidgetIncludesRecurringNextOccurrenceAndExcludesLocationOnly() {
        val now = 10_000L
        val recurringFromPast = Reminder(
            id = "rec", title = "Daily meds", reminderTime = 1_000L,
            isRecurring = true, recurrenceIntervalMillis = 5_000L
        )
        val locationOnly = Reminder(
            id = "loc", title = "Buy milk", isLocationBased = true,
            reminderTime = Reminder.NO_SCHEDULED_TIME
        )
        val soonOneTime = Reminder(id = "soon", title = "Call", reminderTime = 10_500L)
        val pastOneTime = Reminder(id = "past", title = "Old", reminderTime = 5_000L)

        val selected = selectUpcomingWidgetReminders(
            listOf(pastOneTime, locationOnly, recurringFromPast, soonOneTime),
            now = now
        )
        assertEquals(listOf("soon", "rec"), selected.map { it.reminder.id })
        assertEquals(10_500L, selected[0].triggerAtMillis)
        assertEquals(11_000L, selected[1].triggerAtMillis)
    }

    @Test fun wakeDeliveryDistinguishesScheduledSnoozeAndSimultaneousTriggers() {
        val scheduled = 200_000L
        val snoozed = 150_000L

        val snoozeEval = evaluateWakeDelivery(scheduled, delivered = false, snoozedUntil = snoozed, intentTriggerAt = snoozed, now = snoozed)
        assertEquals(AlarmDeliveryDecision.DELIVER, snoozeEval.decision)
        assertEquals(WakeKind.SNOOZE, snoozeEval.kind)

        val scheduledEval = evaluateWakeDelivery(scheduled, delivered = false, snoozedUntil = snoozed, intentTriggerAt = scheduled, now = scheduled)
        assertEquals(AlarmDeliveryDecision.DELIVER, scheduledEval.decision)
        assertEquals(WakeKind.SCHEDULED, scheduledEval.kind)

        val bothEval = evaluateWakeDelivery(scheduled, delivered = false, snoozedUntil = scheduled, intentTriggerAt = scheduled, now = scheduled)
        assertEquals(AlarmDeliveryDecision.DELIVER, bothEval.decision)
        assertEquals(WakeKind.BOTH, bothEval.kind)

        val earlySnooze = evaluateWakeDelivery(scheduled, delivered = true, snoozedUntil = snoozed, intentTriggerAt = snoozed, now = snoozed - 20_000L)
        assertEquals(AlarmDeliveryDecision.REARM, earlySnooze.decision)
        assertEquals(WakeKind.SNOOZE, earlySnooze.kind)

        val stale = evaluateWakeDelivery(scheduled, delivered = true, snoozedUntil = null, intentTriggerAt = scheduled, now = scheduled)
        assertEquals(AlarmDeliveryDecision.IGNORE, stale.decision)
    }

    @Test fun missedSnoozeUsesFullCatchUpWindowEvenForRecurringReminders() {
        val snoozedUntil = 1_000_000L
        val tenMinutesLate = snoozedUntil + 10 * 60_000L
        assertTrue(shouldCatchUpMissedSnooze(snoozedUntil, tenMinutesLate))
        assertFalse(shouldCatchUpMissedSnooze(snoozedUntil, snoozedUntil - 1))
        assertFalse(shouldCatchUpMissedSnooze(snoozedUntil, snoozedUntil + MISSED_ALARM_CATCHUP_WINDOW_MILLIS + 1))
        assertFalse(shouldCatchUpMissedSnooze(null, tenMinutesLate))

        val recurring = Reminder(id = "r1", userId = "u1", reminderTime = 500_000L, isRecurring = true, recurrenceIntervalMillis = 3_600_000L)
        val alarm = ReminderAlarm(recurring, triggerAt = 4_100_000L, snoozeMinutes = 5, sound = "", delivered = false, snoozedUntil = snoozedUntil, snoozeCount = 1)
        assertEquals(snoozedUntil, alarm.nextWakeAt(tenMinutesLate))
    }

    @Test fun snoozeOnRecurringAndLocationOnlyRemindersPreservesEarliestWake() {
        val now = 100_000L
        val recurring = Reminder(id = "rec", userId = "u1", reminderTime = 50_000L, isRecurring = true, recurrenceIntervalMillis = 10_000L)
        // Snooze is later than next scheduled repeat (110k < 115k) -> next repeat still fires first!
        val laterSnooze = ReminderAlarm(recurring, triggerAt = 110_000L, snoozeMinutes = 15, sound = "", delivered = false, snoozedUntil = 115_000L, snoozeCount = 1)
        assertEquals(110_000L, laterSnooze.nextWakeAt(now))

        // Snooze is earlier than next scheduled repeat (105k < 110k) -> snooze fires first!
        val earlierSnooze = laterSnooze.copy(snoozedUntil = 105_000L)
        assertEquals(105_000L, earlierSnooze.nextWakeAt(now))

        // Location-only reminder with active snooze wakes at snoozedUntil.
        val locationOnly = Reminder(id = "loc", userId = "u1", reminderTime = Reminder.NO_SCHEDULED_TIME, isLocationBased = true)
        val locSnooze = ReminderAlarm(locationOnly, triggerAt = Reminder.NO_SCHEDULED_TIME, snoozeMinutes = 10, sound = "", delivered = true, snoozedUntil = 120_000L, snoozeCount = 1)
        assertTrue(locSnooze.hasPendingSnooze(now))
        assertEquals(120_000L, locSnooze.nextWakeAt(now))
    }

    @Test fun snoozeWakeComputationClampsAndOffersSmartAlternateDuration() {
        assertEquals(1_000L + 60_000L, computeSnoozeWakeTime(1_000L, 0))
        assertEquals(1_000L + MAX_SNOOZE_MINUTES * 60_000L, computeSnoozeWakeTime(1_000L, 9_999))
        assertEquals(Long.MAX_VALUE, computeSnoozeWakeTime(Long.MAX_VALUE - 1_000L, 10))
        assertEquals(60, alternateSnoozeMinutes(5))
        assertEquals(60, alternateSnoozeMinutes(30))
        assertEquals(15, alternateSnoozeMinutes(60))
    }

    @Test fun upcomingWidgetIncludesSnoozedOneTimeAndLocationOnlyReminders() {
        val now = 10_000L
        val pastOneTime = Reminder(id = "past", title = "Call mom", reminderTime = 5_000L)
        val locationOnly = Reminder(id = "loc", title = "Pick up groceries", isLocationBased = true, reminderTime = Reminder.NO_SCHEDULED_TIME)
        val futureOneTime = Reminder(id = "future", title = "Meeting", reminderTime = 20_000L)

        val selected = selectUpcomingWidgetReminders(
            reminders = listOf(pastOneTime, locationOnly, futureOneTime),
            now = now,
            snoozedById = mapOf("past" to 12_000L, "loc" to 15_000L)
        )
        assertEquals(listOf("past", "loc", "future"), selected.map { it.reminder.id })
        assertEquals(listOf(true, true, false), selected.map { it.isSnoozed })
        assertEquals(listOf(12_000L, 15_000L, 20_000L), selected.map { it.triggerAtMillis })
    }
}
