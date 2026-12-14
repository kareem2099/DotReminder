package com.FreeRave.remindme.ui.components

import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.FreeRave.remindme.model.Reminder

/** Part of the page's list so headers and reminders scroll together. */
fun LazyListScope.reminderItems(
    reminders: List<Reminder>,
    currentTime: Long,
    onReminderClick: (Reminder) -> Unit,
    onDelete: (String) -> Unit,
    snoozedUntilById: Map<String, Long> = emptyMap(),
    onCancelSnooze: ((String) -> Unit)? = null,
    onQuickSnooze: ((Reminder) -> Unit)? = null,
    categoryColors: Map<String, Color> = emptyMap()
) {
    items(items = reminders, key = { "reminder:${it.id}" }, contentType = { "reminder" }) { reminder ->
        val snoozedUntil = snoozedUntilById[reminder.id]?.takeIf { it > currentTime }
        PremiumReminderCard(
            reminder = reminder,
            currentTime = currentTime,
            onReminderClick = { onReminderClick(reminder) },
            onDelete = { onDelete(reminder.id) },
            snoozedUntil = snoozedUntil,
            onCancelSnooze = if (snoozedUntil != null && onCancelSnooze != null) {
                { onCancelSnooze(reminder.id) }
            } else null,
            onQuickSnooze = if (snoozedUntil == null && onQuickSnooze != null) {
                { onQuickSnooze(reminder) }
            } else null,
            categoryColor = categoryColors[reminder.category],
            modifier = Modifier.animateItem(
                fadeInSpec = tween(220),
                fadeOutSpec = tween(160),
                placementSpec = tween(240)
            )
        )
    }
}
