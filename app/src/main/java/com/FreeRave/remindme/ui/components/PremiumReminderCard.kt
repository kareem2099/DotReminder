package com.FreeRave.remindme.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.FreeRave.remindme.R
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.model.hasScheduledTime
import com.FreeRave.remindme.reminders.upcomingTime
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun PremiumReminderCard(
    reminder: Reminder,
    onReminderClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    currentTime: Long = System.currentTimeMillis(),
    snoozedUntil: Long? = null,
    onCancelSnooze: (() -> Unit)? = null,
    onQuickSnooze: (() -> Unit)? = null,
    categoryColor: Color? = null
) {
    SwipeToDelete(onDelete = onDelete, modifier = modifier, shape = RoundedCornerShape(24.dp)) {
        ReminderCard(
            reminder = reminder,
            onReminderClick = onReminderClick,
            currentTime = currentTime,
            snoozedUntil = snoozedUntil,
            onCancelSnooze = onCancelSnooze,
            onQuickSnooze = onQuickSnooze,
            categoryColor = categoryColor
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderCard(
    reminder: Reminder,
    onReminderClick: () -> Unit,
    modifier: Modifier = Modifier,
    currentTime: Long = System.currentTimeMillis(),
    timeLabel: String? = null,
    showStatus: Boolean = true,
    snoozedUntil: Long? = null,
    onCancelSnooze: (() -> Unit)? = null,
    onQuickSnooze: (() -> Unit)? = null,
    categoryColor: Color? = null
) {
    val displayTime = reminder.upcomingTime(currentTime)
    val activeSnooze = snoozedUntil?.takeIf { it > currentTime }
    val locale = Locale.getDefault()
    val relativeTime = if (timeLabel == null && reminder.hasScheduledTime) {
        formatRelativeReminderTime(displayTime, currentTime)
    } else null
    val snoozeLabel = remember(activeSnooze, locale) {
        activeSnooze?.let { SimpleDateFormat("h:mm a", locale).format(Date(it)) }
    }
    val overdue = showStatus && activeSnooze == null && reminder.hasScheduledTime && displayTime < currentTime
    val accent = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary

    GlassSurface(modifier = modifier.fillMaxWidth(), onClick = onReminderClick) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    if (reminder.isLocationBased) Icons.Outlined.LocationOn else Icons.Outlined.NotificationsNone,
                    contentDescription = stringResource(
                        if (reminder.isLocationBased) R.string.home_location else R.string.home_scheduled
                    ),
                    tint = accent,
                    modifier = Modifier.background(accent.copy(alpha = 0.09f), RoundedCornerShape(14.dp))
                        .padding(11.dp).size(20.dp)
                )
                Text(
                    reminder.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(18.dp)
                )
            }
            if (reminder.description.isNotBlank()) {
                Text(
                    reminder.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(
                        if (timeLabel == null && !reminder.hasScheduledTime) Icons.Outlined.LocationOn else Icons.Outlined.Schedule,
                        null,
                        tint = accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        timeLabel ?: relativeTime ?: stringResource(
                            when (reminder.geofenceTransitionType) {
                                2 -> R.string.reminder_leave
                                3 -> R.string.reminder_both
                                else -> R.string.reminder_arrive
                            }
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = accent
                    )
                }
                if (reminder.category.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (categoryColor != null) {
                            Box(Modifier.size(7.dp).background(categoryColor, CircleShape))
                        }
                        Text(
                            reminder.category,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (reminder.isRecurring) {
                    Icon(
                        Icons.Outlined.Repeat,
                        stringResource(R.string.home_recurring),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            if (reminder.isLocationBased && reminder.locationCompleted) {
                Text(
                    stringResource(R.string.location_alert_completed),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (snoozeLabel != null) {
                SnoozedStatusChip(
                    label = stringResource(R.string.reminder_snoozed_until_chip, snoozeLabel),
                    color = MaterialTheme.colorScheme.tertiary,
                    onCancel = onCancelSnooze
                )
            } else if (showStatus && reminder.hasScheduledTime) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusLabel(overdue, accent)
                    if (overdue && onQuickSnooze != null) {
                        QuickSnoozeChip(onClick = onQuickSnooze)
                    }
                }
            }
        }
    }
}

@Composable
internal fun formatRelativeReminderTime(targetMillis: Long, currentTime: Long): String {
    val locale = Locale.getDefault()
    val diff = targetMillis - currentTime
    if (diff < 0L) {
        val lateMinutes = (-diff / 60_000L).coerceAtLeast(1L)
        return when {
            lateMinutes < 60L -> stringResource(R.string.home_time_overdue_minutes, lateMinutes.toInt())
            lateMinutes < 24L * 60L -> stringResource(R.string.home_time_overdue_hours, (lateMinutes / 60L).toInt())
            else -> stringResource(R.string.home_time_overdue_days, (lateMinutes / (24L * 60L)).toInt())
        }
    }
    if (diff < 60_000L) return stringResource(R.string.home_time_soon)
    val minutes = diff / 60_000L
    if (minutes < 60L) return stringResource(R.string.home_time_in_minutes, minutes.toInt())
    if (minutes < 6L * 60L) {
        val hours = (minutes / 60L).toInt()
        val remMin = (minutes % 60L).toInt()
        return if (remMin == 0) stringResource(R.string.home_time_in_hours_exact, hours)
        else stringResource(R.string.home_time_in_hours, hours, remMin)
    }
    val timeOnly = remember(targetMillis, locale) {
        SimpleDateFormat("h:mm a", locale).format(Date(targetMillis))
    }
    val nowCal = Calendar.getInstance().apply { timeInMillis = currentTime }
    val targetCal = Calendar.getInstance().apply { timeInMillis = targetMillis }
    val sameDay = nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
        nowCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return stringResource(R.string.home_time_today, timeOnly)
    val tomorrowCal = (nowCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
    val isTomorrow = tomorrowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
        tomorrowCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR)
    if (isTomorrow) return stringResource(R.string.home_time_tomorrow, timeOnly)
    return remember(targetMillis, locale) {
        SimpleDateFormat("MMM d · h:mm a", locale).format(Date(targetMillis))
    }
}

@Composable
private fun QuickSnoozeChip(onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(Icons.Outlined.Snooze, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(stringResource(R.string.home_quick_snooze), style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun SnoozedStatusChip(label: String, color: Color, onCancel: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .then(if (onCancel != null) Modifier.clickable(onClick = onCancel) else Modifier)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(Icons.Outlined.Snooze, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
        if (onCancel != null) {
            Icon(
                Icons.Outlined.Close,
                contentDescription = stringResource(R.string.reminder_snooze_cancel),
                tint = color,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun StatusLabel(overdue: Boolean, color: Color) {
    Row(
        modifier = Modifier.background(color.copy(alpha = 0.08f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.size(5.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(if (overdue) R.string.home_overdue else R.string.home_upcoming),
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}
