package com.FreeRave.remindme.screens.home

import com.FreeRave.remindme.model.QuickFilter
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.model.hasScheduledTime
import com.FreeRave.remindme.reminders.upcomingTime
import java.util.Calendar

internal enum class HomeSortOrder { NEWEST, SOONEST }

internal data class HomeReminderStats(
    val total: Int,
    val upcoming: Int,
    val overdue: Int
)

internal data class NextUpReminder(
    val reminder: Reminder,
    val triggerAtMillis: Long,
    val isSnoozed: Boolean
)

internal fun computeHomeStats(
    reminders: List<Reminder>,
    currentTime: Long,
    snoozedUntilById: Map<String, Long> = emptyMap()
): HomeReminderStats {
    var upcoming = 0
    var overdue = 0
    reminders.forEach { reminder ->
        val snoozed = snoozedUntilById[reminder.id]?.takeIf { it > currentTime }
        if (snoozed != null) {
            upcoming++
        } else if (reminder.hasScheduledTime) {
            if (reminder.upcomingTime(currentTime) >= currentTime) upcoming++
            else overdue++
        }
    }
    return HomeReminderStats(total = reminders.size, upcoming = upcoming, overdue = overdue)
}

internal fun findNextUpReminder(
    reminders: List<Reminder>,
    currentTime: Long,
    snoozedUntilById: Map<String, Long> = emptyMap()
): NextUpReminder? = reminders.asSequence()
    .mapNotNull { reminder ->
        val scheduled = if (reminder.hasScheduledTime) {
            reminder.upcomingTime(currentTime).takeIf { it >= currentTime }
        } else null
        val snoozed = snoozedUntilById[reminder.id]?.takeIf { it > currentTime }
        when {
            snoozed != null && (scheduled == null || snoozed <= scheduled) ->
                NextUpReminder(reminder, snoozed, isSnoozed = true)
            scheduled != null ->
                NextUpReminder(reminder, scheduled, isSnoozed = false)
            else -> null
        }
    }
    .minByOrNull { it.triggerAtMillis }

/** Always filter the source list so changing a filter can restore previously hidden items. */
internal fun filterHomeReminders(
    reminders: List<Reminder>,
    query: String,
    category: String?,
    quickFilter: QuickFilter,
    currentTime: Long = System.currentTimeMillis(),
    sortOrder: HomeSortOrder = HomeSortOrder.NEWEST,
    snoozedUntilById: Map<String, Long> = emptyMap()
): List<Reminder> {
    val start = Calendar.getInstance().apply {
        timeInMillis = currentTime
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (quickFilter == QuickFilter.THIS_WEEK) set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
    }
    val end = (start.clone() as Calendar).apply {
        if (quickFilter == QuickFilter.THIS_WEEK) add(Calendar.WEEK_OF_YEAR, 1) else add(Calendar.DAY_OF_MONTH, 1)
    }
    val search = query.trim()
    val filtered = reminders.filter { reminder ->
        val snoozed = snoozedUntilById[reminder.id]?.takeIf { it > currentTime }
        val scheduledTime = snoozed ?: reminder.upcomingTime(currentTime)
        val hasEffectiveTime = snoozed != null || reminder.hasScheduledTime
        val matchesTime = when (quickFilter) {
            QuickFilter.ALL -> true
            QuickFilter.TODAY, QuickFilter.THIS_WEEK ->
                hasEffectiveTime && scheduledTime >= start.timeInMillis && scheduledTime < end.timeInMillis
            QuickFilter.OVERDUE ->
                snoozed == null && reminder.hasScheduledTime && reminder.upcomingTime(currentTime) < currentTime
            QuickFilter.COMPLETED ->
                reminder.locationCompleted || (snoozed == null && reminder.hasScheduledTime && reminder.upcomingTime(currentTime) < currentTime)
        }
        matchesTime && (category == null || reminder.category == category) &&
            (search.isEmpty() || reminder.title.contains(search, ignoreCase = true) ||
                reminder.description.contains(search, ignoreCase = true) || reminder.category.contains(search, ignoreCase = true))
    }
    return when {
        quickFilter == QuickFilter.ALL && sortOrder == HomeSortOrder.NEWEST ->
            filtered.sortedByDescending { it.time }
        quickFilter == QuickFilter.ALL && sortOrder == HomeSortOrder.SOONEST ->
            filtered.sortedWith(
                compareBy<Reminder>(
                    { reminder ->
                        val snoozed = snoozedUntilById[reminder.id]?.takeIf { it > currentTime }
                        val t = snoozed ?: if (reminder.hasScheduledTime) reminder.upcomingTime(currentTime) else Long.MAX_VALUE
                        if (t >= currentTime) 0 else 1
                    },
                    { reminder ->
                        val snoozed = snoozedUntilById[reminder.id]?.takeIf { it > currentTime }
                        snoozed ?: if (reminder.hasScheduledTime) reminder.upcomingTime(currentTime) else Long.MAX_VALUE
                    },
                    { -it.time }
                )
            )
        else -> filtered
    }
}
