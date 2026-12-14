package com.FreeRave.remindme.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material.icons.outlined.Timelapse
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.FreeRave.remindme.R
import com.FreeRave.remindme.model.QuickFilter
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.screens.home.NextUpReminder
import com.FreeRave.remindme.screens.home.computeHomeStats
import com.FreeRave.remindme.screens.home.findNextUpReminder
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun WelcomeSection(
    reminders: List<Reminder>,
    currentTime: Long,
    userName: String? = null,
    modifier: Modifier = Modifier,
    snoozedUntilById: Map<String, Long> = emptyMap(),
    selectedQuickFilter: QuickFilter? = null,
    onStatClick: ((QuickFilter) -> Unit)? = null,
    onNextUpClick: ((Reminder) -> Unit)? = null
) {
    val locale = Locale.getDefault()
    val dateFormat = remember(locale) { SimpleDateFormat("EEEE, MMMM d", locale) }
    val hour = remember(currentTime) {
        Calendar.getInstance().apply { timeInMillis = currentTime }.get(Calendar.HOUR_OF_DAY)
    }
    val greeting = stringResource(
        when {
            hour < 12 -> R.string.home_greeting_morning
            hour < 17 -> R.string.home_greeting_afternoon
            else -> R.string.home_greeting_evening
        }
    )
    val displayName = userName?.trim()?.takeIf { it.isNotEmpty() }
        ?: stringResource(R.string.home_greeting_default_name)

    val homeStats = remember(reminders, currentTime, snoozedUntilById) {
        computeHomeStats(reminders, currentTime, snoozedUntilById)
    }
    val nextUp = remember(reminders, currentTime, snoozedUntilById) {
        findNextUpReminder(reminders, currentTime, snoozedUntilById)
    }

    Column(modifier.fillMaxWidth()) {
        Text(
            dateFormat.format(Date(currentTime)),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.home_greeting_name, greeting, displayName),
            style = MaterialTheme.typography.headlineMedium.copy(
                fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp
            ),
            color = MaterialTheme.colorScheme.onSurface
        )
        if (nextUp != null) {
            Spacer(Modifier.height(14.dp))
            NextUpSpotlightCard(
                nextUp = nextUp,
                currentTime = currentTime,
                onClick = onNextUpClick?.let { click -> { click(nextUp.reminder) } }
            )
        } else {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.home_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(16.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stats = listOf(
                ReminderStat(
                    title = stringResource(R.string.home_total),
                    value = homeStats.total,
                    icon = Icons.Outlined.Layers,
                    color = MaterialTheme.colorScheme.primary,
                    filter = QuickFilter.ALL
                ),
                ReminderStat(
                    title = stringResource(R.string.home_upcoming),
                    value = homeStats.upcoming,
                    icon = Icons.Outlined.Schedule,
                    color = MaterialTheme.colorScheme.primary,
                    filter = QuickFilter.TODAY
                ),
                ReminderStat(
                    title = stringResource(R.string.home_overdue),
                    value = homeStats.overdue,
                    icon = Icons.Outlined.Timelapse,
                    color = if (homeStats.overdue > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    filter = QuickFilter.OVERDUE
                )
            )
            if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.3f) {
                GlassSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        stats.forEach { stat ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (onStatClick != null) Modifier.clickable { onStatClick(stat.filter) }
                                        else Modifier
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(stat.icon, null, tint = stat.color, modifier = Modifier.size(20.dp))
                                Text(
                                    stat.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(stat.value.toString(), style = MaterialTheme.typography.titleLarge)
                            }
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    stats.forEach { stat ->
                        StatCard(
                            title = stat.title,
                            value = stat.value,
                            icon = stat.icon,
                            color = stat.color,
                            selected = selectedQuickFilter == stat.filter && stat.filter != QuickFilter.ALL,
                            onClick = onStatClick?.let { click -> { click(stat.filter) } },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NextUpSpotlightCard(
    nextUp: NextUpReminder,
    currentTime: Long,
    onClick: (() -> Unit)?
) {
    val accent = if (nextUp.isSnoozed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    val timeLabel = formatRelativeReminderTime(nextUp.triggerAtMillis, currentTime)
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        tint = if (nextUp.isSnoozed) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                if (nextUp.isSnoozed) Icons.Outlined.Snooze else Icons.Outlined.Schedule,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .background(accent.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .padding(9.dp)
                    .size(18.dp)
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${stringResource(R.string.home_next_up)} · $timeLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    nextUp.reminder.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

private data class ReminderStat(
    val title: String,
    val value: Int,
    val icon: ImageVector,
    val color: Color,
    val filter: QuickFilter
)

@Composable
private fun StatCard(
    title: String,
    value: Int,
    icon: ImageVector,
    color: Color,
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier
) {
    val numberFormat = remember(Locale.getDefault()) { NumberFormat.getIntegerInstance() }
    GlassSurface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        tint = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        onClick = onClick
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                icon,
                null,
                tint = color,
                modifier = Modifier
                    .background(color.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
                    .padding(7.dp)
                    .size(18.dp)
            )
            Text(
                numberFormat.format(value),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
