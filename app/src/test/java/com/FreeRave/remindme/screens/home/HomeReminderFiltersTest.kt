package com.FreeRave.remindme.screens.home

import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.model.QuickFilter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class HomeReminderFiltersTest {
    private val noon = Calendar.getInstance().apply {
        set(2026, Calendar.OCTOBER, 29, 12, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val reminders = listOf(
        Reminder(id = "work", title = "Project catch-up", category = "Work", time = 300L, reminderTime = noon + 3_600_000),
        Reminder(id = "personal", title = "Call home", description = "Ask about the project", category = "Personal", time = 200L, reminderTime = noon + 7_200_000),
        Reminder(id = "late", title = "Send notes", category = "Work", time = 100L, reminderTime = noon - 3_600_000)
    )

    @Test
    fun changingCategoryDuringSearchRestoresMatchingItems() {
        assertEquals(listOf("work"), filter("project", "Work").map { it.id })
        assertEquals(listOf("personal"), filter("project", "Personal").map { it.id })
        assertEquals(listOf("work", "personal"), filter("project").map { it.id })
    }

    @Test
    fun searchMatchesDescriptionsAndCategoriesIgnoringCaseAndOuterSpaces() {
        assertEquals(listOf("work", "personal"), filter(" PROJECT ").map { it.id })
        assertEquals(listOf("personal"), filter("PERSONAL").map { it.id })
    }

    @Test
    fun clearingSearchAndQuickFilterRestoresTheSourceList() {
        assertEquals(emptyList<Reminder>(), filter("missing"))
        assertEquals(listOf("late"), filter(quickFilter = QuickFilter.OVERDUE).map { it.id })
        assertEquals(reminders, filter())
    }

    @Test
    fun todayIncludesMidnightAndExcludesTheNextMidnight() {
        val midnight = Calendar.getInstance().apply {
            timeInMillis = noon
            set(Calendar.HOUR_OF_DAY, 0)
        }
        val tomorrow = (midnight.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 1) }
        val boundaries = listOf(
            Reminder(id = "before", reminderTime = midnight.timeInMillis - 1),
            Reminder(id = "start", reminderTime = midnight.timeInMillis),
            Reminder(id = "end", reminderTime = tomorrow.timeInMillis - 1),
            Reminder(id = "tomorrow", reminderTime = tomorrow.timeInMillis)
        )
        assertEquals(listOf("start", "end"),
            filterHomeReminders(boundaries, "", null, QuickFilter.TODAY, noon).map { it.id })
    }

    @Test
    fun thisWeekUsesLocalWeekBoundaries() {
        val weekStart = Calendar.getInstance().apply {
            timeInMillis = noon
            set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
            set(Calendar.HOUR_OF_DAY, 0)
        }
        val nextWeek = (weekStart.clone() as Calendar).apply { add(Calendar.WEEK_OF_YEAR, 1) }
        val boundaries = listOf(
            Reminder(id = "before", reminderTime = weekStart.timeInMillis - 1),
            Reminder(id = "start", reminderTime = weekStart.timeInMillis),
            Reminder(id = "end", reminderTime = nextWeek.timeInMillis - 1),
            Reminder(id = "next", reminderTime = nextWeek.timeInMillis)
        )
        assertEquals(listOf("start", "end"),
            filterHomeReminders(boundaries, "", null, QuickFilter.THIS_WEEK, noon).map { it.id })
    }

    @Test
    fun categoryAndOverdueFiltersApplyTogether() {
        assertEquals(listOf("late"), filter(category = "Work", quickFilter = QuickFilter.OVERDUE).map { it.id })
        assertEquals(emptyList<Reminder>(), filter(category = "Personal", quickFilter = QuickFilter.OVERDUE))
    }

    @Test
    fun allFilterShowsNewestCreatedRemindersAtTheTop() {
        val oldest = Reminder(id = "old", title = "Old", time = 1_000L, reminderTime = noon + 1_000L)
        val middle = Reminder(id = "mid", title = "Mid", time = 2_000L, reminderTime = noon + 2_000L)
        val newest = Reminder(id = "new", title = "New", time = 3_000L, reminderTime = noon + 3_000L)
        val ordered = filterHomeReminders(listOf(oldest, middle, newest), "", null, QuickFilter.ALL, noon)
        assertEquals(listOf("new", "mid", "old"), ordered.map { it.id })
    }

    @Test
    fun soonestSortPutsEarliestUpcomingFirstAndOverdueAfter() {
        val later = Reminder(id = "later", title = "Later", time = 3_000L, reminderTime = noon + 7_200_000L)
        val sooner = Reminder(id = "sooner", title = "Sooner", time = 1_000L, reminderTime = noon + 1_800_000L)
        val overdue = Reminder(id = "overdue", title = "Overdue", time = 4_000L, reminderTime = noon - 600_000L)
        val ordered = filterHomeReminders(
            reminders = listOf(later, overdue, sooner),
            query = "",
            category = null,
            quickFilter = QuickFilter.ALL,
            currentTime = noon,
            sortOrder = HomeSortOrder.SOONEST
        )
        assertEquals(listOf("sooner", "later", "overdue"), ordered.map { it.id })
    }

    @Test
    fun statsAndOverdueFilterTreatActiveSnoozeAsUpcoming() {
        val snoozedLate = Reminder(id = "snoozed", title = "Snoozed", reminderTime = noon - 1_800_000L)
        val overdue = Reminder(id = "overdue", title = "Overdue", reminderTime = noon - 3_600_000L)
        val upcoming = Reminder(id = "upcoming", title = "Upcoming", reminderTime = noon + 3_600_000L)
        val locationOnly = Reminder(id = "loc", title = "At store", isLocationBased = true, reminderTime = Reminder.NO_SCHEDULED_TIME)
        val snoozes = mapOf("snoozed" to noon + 600_000L)

        val stats = computeHomeStats(listOf(snoozedLate, overdue, upcoming, locationOnly), noon, snoozes)
        assertEquals(HomeReminderStats(total = 4, upcoming = 2, overdue = 1), stats)

        val overdueOnly = filterHomeReminders(
            reminders = listOf(snoozedLate, overdue, upcoming),
            query = "",
            category = null,
            quickFilter = QuickFilter.OVERDUE,
            currentTime = noon,
            snoozedUntilById = snoozes
        )
        assertEquals(listOf("overdue"), overdueOnly.map { it.id })
    }

    @Test
    fun findNextUpPicksEarliestOfScheduledAndActiveSnooze() {
        val scheduledLater = Reminder(id = "sched", title = "Meeting", reminderTime = noon + 3_600_000L)
        val locationSnoozed = Reminder(id = "loc", title = "Buy milk", isLocationBased = true, reminderTime = Reminder.NO_SCHEDULED_TIME)
        val overdue = Reminder(id = "late", title = "Old task", reminderTime = noon - 600_000L)
        val snoozes = mapOf("loc" to noon + 900_000L)

        val nextUp = findNextUpReminder(listOf(scheduledLater, locationSnoozed, overdue), noon, snoozes)
        assertEquals("loc", nextUp?.reminder?.id)
        assertEquals(noon + 900_000L, nextUp?.triggerAtMillis)
        assertEquals(true, nextUp?.isSnoozed)
    }

    private fun filter(query: String = "", category: String? = null, quickFilter: QuickFilter = QuickFilter.ALL) =
        filterHomeReminders(reminders, query, category, quickFilter, noon)
}
