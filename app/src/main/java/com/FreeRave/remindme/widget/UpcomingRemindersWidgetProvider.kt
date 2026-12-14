package com.FreeRave.remindme.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.FreeRave.remindme.MainActivity
import com.FreeRave.remindme.R
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.model.hasScheduledTime
import com.FreeRave.remindme.reminders.ReminderAlarmStore
import com.FreeRave.remindme.reminders.upcomingTime
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.ReminderService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

internal data class UpcomingWidgetItem(
    val reminder: Reminder,
    val triggerAtMillis: Long,
    val isSnoozed: Boolean = false
)

internal fun selectUpcomingWidgetReminders(
    reminders: List<Reminder>,
    now: Long,
    limit: Int = 3,
    snoozedById: Map<String, Long> = emptyMap()
): List<UpcomingWidgetItem> = reminders.asSequence()
    .mapNotNull { reminder ->
        val scheduled = if (reminder.hasScheduledTime) {
            reminder.upcomingTime(now).takeIf { it > now }
        } else null
        val snoozed = snoozedById[reminder.id]?.takeIf { it > now }
        when {
            snoozed != null && (scheduled == null || snoozed <= scheduled) ->
                UpcomingWidgetItem(reminder, snoozed, isSnoozed = true)
            scheduled != null ->
                UpcomingWidgetItem(reminder, scheduled, isSnoozed = false)
            else -> null
        }
    }
    .sortedBy { it.triggerAtMillis }
    .take(limit)
    .toList()

@AndroidEntryPoint
class UpcomingRemindersWidgetProvider : AppWidgetProvider() {

    @Inject
    lateinit var reminderService: ReminderService

    @Inject
    lateinit var authService: FirebaseAuthServiceInterface

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val userId = authService.getCurrentUserId()
                    val locked = userId.isNotBlank() && try {
                        userPreferencesRepository.biometricLockPreference.first().protects(userId)
                    } catch (_: Exception) {
                        true // Fail closed if lock preference cannot be read.
                    }
                    val needsVerification = userId.isNotBlank() && authService.requiresEmailVerification()
                    val upcoming = if (userId.isNotBlank() && !locked && !needsVerification) {
                        val now = System.currentTimeMillis()
                        val reminders = reminderService.getRemindersOnce(userId)
                        val snoozes = ReminderAlarmStore(appContext).activeSnoozesForUser(userId, now)
                        selectUpcomingWidgetReminders(reminders, now, snoozedById = snoozes)
                    } else null
                    withContext(Dispatchers.Main) {
                        for (appWidgetId in appWidgetIds) {
                            renderWidget(appContext, appWidgetManager, appWidgetId, userId, locked, needsVerification, upcoming)
                        }
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    for (appWidgetId in appWidgetIds) {
                        val views = baseViews(appContext)
                        views.setTextViewText(R.id.widget_title, "Error loading reminders")
                        appWidgetManager.updateAppWidget(appWidgetId, views)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        fun refreshAll(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val ids = appWidgetManager.getAppWidgetIds(
                ComponentName(context, UpcomingRemindersWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            val updateIntent = Intent(context, UpcomingRemindersWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(updateIntent)
        }
    }

    private fun baseViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_upcoming_reminders)
        val headerIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val headerPendingIntent = PendingIntent.getActivity(
            context,
            0,
            headerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_header, headerPendingIntent)
        return views
    }

    private fun renderWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        userId: String,
        locked: Boolean,
        needsVerification: Boolean,
        reminders: List<UpcomingWidgetItem>?
    ) {
        val views = baseViews(context)
        if (userId.isBlank() || locked || needsVerification || reminders == null) {
            views.setTextViewText(
                R.id.widget_title,
                when {
                    userId.isBlank() -> "Please log in"
                    locked -> "App locked"
                    needsVerification -> "Verify your email"
                    else -> "Please log in"
                }
            )
            views.setTextViewText(
                R.id.reminder_1_title,
                when {
                    locked -> "Open DotReminder to unlock"
                    needsVerification -> "Open DotReminder to verify email"
                    else -> ""
                }
            )
            views.setTextViewText(R.id.reminder_1_time, "")
            views.setTextViewText(R.id.reminder_2_title, "")
            views.setTextViewText(R.id.reminder_2_time, "")
            views.setTextViewText(R.id.reminder_3_title, "")
            views.setTextViewText(R.id.reminder_3_time, "")
            appWidgetManager.updateAppWidget(appWidgetId, views)
            return
        }

        views.setTextViewText(R.id.widget_title, "Upcoming Reminders")
        val dateFormat = SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault())
        val slots = listOf(
            Triple(R.id.reminder_1_container, R.id.reminder_1_title, R.id.reminder_1_time),
            Triple(R.id.reminder_2_container, R.id.reminder_2_title, R.id.reminder_2_time),
            Triple(R.id.reminder_3_container, R.id.reminder_3_title, R.id.reminder_3_time)
        )

        slots.forEachIndexed { index, (containerId, titleId, timeId) ->
            val item = reminders.getOrNull(index)
            if (item != null) {
                views.setTextViewText(titleId, item.reminder.title)
                val formatted = dateFormat.format(Date(item.triggerAtMillis))
                views.setTextViewText(
                    timeId,
                    if (item.isSnoozed) context.getString(R.string.reminder_widget_snoozed_time, formatted) else formatted
                )
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = Uri.Builder().scheme("dotreminder").authority("widget-reminder")
                        .appendPath(item.reminder.id).build()
                    putExtra("navigate_to", "edit_reminder")
                    putExtra("reminder_id", item.reminder.id)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    0,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(containerId, pendingIntent)
            } else {
                views.setTextViewText(titleId, if (index == 0) "No upcoming reminders" else "")
                views.setTextViewText(timeId, "")
            }
        }

        appWidgetManager.updateAppWidget(appWidgetId, views)
    }
}
