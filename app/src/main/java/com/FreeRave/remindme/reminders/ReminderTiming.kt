package com.FreeRave.remindme.reminders

import com.FreeRave.remindme.model.Reminder

internal fun Reminder.upcomingTime(now: Long): Long = if (isRecurring)
    nextReminderOccurrence(reminderTime, recurrenceIntervalMillis, recurrenceEndTime, now) ?: reminderTime
    else reminderTime

/** Return the first occurrence strictly after [after], preserving the original repetition anchor. */
internal fun nextReminderOccurrence(start: Long, interval: Long?, end: Long?, after: Long): Long? {
    if (start <= 0 || end != null && start > end) return null
    if (start > after) return start
    if (interval == null || interval <= 0) return null
    return try {
        val steps = Math.addExact(Math.subtractExact(after, start) / interval, 1)
        Math.addExact(start, Math.multiplyExact(steps, interval)).takeIf { end == null || it <= end }
    } catch (_: ArithmeticException) { null }
}

/** A valid new reminder can become due while its server write is completing. */
internal fun initialReminderTrigger(start: Long, interval: Long?, end: Long?, now: Long, allowDueNow: Boolean): Long? {
    if (allowDueNow && start > 0 && start <= now && (end == null || now <= end)) {
        return try { Math.addExact(now, 500) } catch (_: ArithmeticException) { null }
    }
    return nextReminderOccurrence(start, interval, end, now)
}

internal const val ALARM_EARLY_TOLERANCE_MILLIS = 5_000L
internal const val RECENT_UNDELIVERED_WINDOW_MILLIS = 60_000L
internal const val MISSED_ALARM_CATCHUP_WINDOW_MILLIS = 24L * 60L * 60L * 1_000L
internal const val MAX_SNOOZE_MINUTES = 1_440
internal const val MAX_SNOOZE_COUNT = 99

internal enum class AlarmDeliveryDecision { DELIVER, REARM, IGNORE }
internal enum class WakeKind { SCHEDULED, SNOOZE, BOTH }
internal data class WakeEvaluation(
    val decision: AlarmDeliveryDecision,
    val kind: WakeKind = WakeKind.SCHEDULED,
    val expectedWakeAt: Long = -1L
)

internal fun evaluateAlarmDelivery(
    triggerAt: Long,
    delivered: Boolean,
    intentTriggerAt: Long,
    now: Long
): AlarmDeliveryDecision = when {
    delivered || intentTriggerAt != triggerAt -> AlarmDeliveryDecision.IGNORE
    triggerAt > now + ALARM_EARLY_TOLERANCE_MILLIS -> AlarmDeliveryDecision.REARM
    else -> AlarmDeliveryDecision.DELIVER
}

/**
 * Evaluates a fired alarm broadcast against both the scheduled occurrence ([triggerAt]) and any
 * independent active snooze ([snoozedUntil]), preventing snoozes from erasing recurring slots.
 */
internal fun evaluateWakeDelivery(
    triggerAt: Long,
    delivered: Boolean,
    snoozedUntil: Long?,
    intentTriggerAt: Long,
    now: Long
): WakeEvaluation {
    if (intentTriggerAt <= 0L) return WakeEvaluation(AlarmDeliveryDecision.IGNORE)
    val matchesScheduled = !delivered && triggerAt > 0L && intentTriggerAt == triggerAt
    val matchesSnooze = snoozedUntil != null && snoozedUntil > 0L && intentTriggerAt == snoozedUntil
    val kind = when {
        matchesScheduled && matchesSnooze -> WakeKind.BOTH
        matchesSnooze -> WakeKind.SNOOZE
        matchesScheduled -> WakeKind.SCHEDULED
        else -> return WakeEvaluation(AlarmDeliveryDecision.IGNORE)
    }
    val decision = if (intentTriggerAt > now + ALARM_EARLY_TOLERANCE_MILLIS) {
        AlarmDeliveryDecision.REARM
    } else {
        AlarmDeliveryDecision.DELIVER
    }
    return WakeEvaluation(decision = decision, kind = kind, expectedWakeAt = intentTriggerAt)
}

internal fun shouldCatchUpMissedAlarm(
    triggerAt: Long,
    delivered: Boolean,
    isRecurring: Boolean,
    now: Long
): Boolean {
    if (delivered || triggerAt <= 0L || triggerAt > now) return false
    val window = if (isRecurring) RECENT_UNDELIVERED_WINDOW_MILLIS else MISSED_ALARM_CATCHUP_WINDOW_MILLIS
    return (now - triggerAt) in 0..window
}

/** Missed snoozes always use the full catch-up window, even on recurring reminders. */
internal fun shouldCatchUpMissedSnooze(snoozedUntil: Long?, now: Long): Boolean {
    if (snoozedUntil == null || snoozedUntil <= 0L || snoozedUntil > now) return false
    return (now - snoozedUntil) in 0..MISSED_ALARM_CATCHUP_WINDOW_MILLIS
}

internal fun computeSnoozeWakeTime(now: Long, minutes: Int): Long {
    val clamped = minutes.coerceIn(1, MAX_SNOOZE_MINUTES)
    return try {
        Math.addExact(now, clamped * 60_000L)
    } catch (_: ArithmeticException) {
        Long.MAX_VALUE
    }
}

/** Offers a secondary quick-snooze duration distinct from the user's configured default. */
internal fun alternateSnoozeMinutes(defaultMinutes: Int): Int =
    if (defaultMinutes >= 60) 15 else 60

internal fun reminderChannelId(sound: String, vibration: Boolean): String {
    val name = sound.takeIf { it.matches(Regex("[a-z][a-z0-9_]{0,60}")) } ?: "default"
    return "reminder_alarm_v2_${name}_${if (vibration) "vibrate" else "quiet"}"
}
