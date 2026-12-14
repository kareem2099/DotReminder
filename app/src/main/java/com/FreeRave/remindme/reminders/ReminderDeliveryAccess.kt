package com.FreeRave.remindme.reminders

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.FreeRave.remindme.R
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.service.LocationAccess
import com.FreeRave.remindme.utils.LocationBasedNotificationUtils
import com.FreeRave.remindme.utils.NotificationUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class DeliveryRequirement { NOTIFICATIONS, CHANNEL, EXACT_ALARM, PRECISE, BACKGROUND, LOCATION_OFF, READY }
internal fun deliveryRequirement(notifications: Boolean, channel: Boolean, precise: Boolean) = when {
    !notifications -> DeliveryRequirement.NOTIFICATIONS
    !channel -> DeliveryRequirement.CHANNEL
    !precise -> DeliveryRequirement.EXACT_ALARM
    else -> DeliveryRequirement.READY
}

/** Saves only after the owner has explicitly allowed the capabilities needed to deliver their reminder. */
@Composable
internal fun rememberReminderDeliveryAccess(needsLocation: Boolean, needsTimeAlert: Boolean, onReady: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val latestReady by rememberUpdatedState(onReady)
    var pending by rememberSaveable { mutableStateOf(false) }
    var waitingForSettings by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var askedPrecise by rememberSaveable { mutableStateOf(false) }
    var askedBackground by rememberSaveable { mutableStateOf(false) }
    var requirement by rememberSaveable { mutableStateOf<DeliveryRequirement?>(null) }
    var blockedChannel by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsError by remember { mutableStateOf(false) }

    fun check() {
        scope.launch {
            try {
                blockedChannel = null
                if (needsTimeAlert) {
                    val prefs = UserPreferencesRepository(context.applicationContext)
                    val sound = prefs.selectedNotificationSound.first() ?: UserPreferencesRepository.DEFAULT_SOUND_RESOURCE_NAME
                    val vibration = prefs.isVibrationEnabled.first()
                    NotificationUtils.createNotificationChannel(context, sound, vibration)
                    blockedChannel = NotificationUtils.blockedChannel(context, sound, vibration)
                }
                if (needsLocation && blockedChannel == null) {
                    LocationBasedNotificationUtils.ensureChannel(context)
                    if (LocationBasedNotificationUtils.isChannelBlocked(context)) {
                        blockedChannel = LocationBasedNotificationUtils.CHANNEL_ID
                    }
                }
                val delivery = deliveryRequirement(NotificationUtils.notificationsAllowed(context), blockedChannel == null,
                    !needsTimeAlert || NotificationUtils.canSchedulePrecisely(context))
                val next = if (delivery == DeliveryRequirement.READY && needsLocation) {
                    when (LocationAccess.current(context)) {
                        LocationAccess.PRECISE -> DeliveryRequirement.PRECISE
                        LocationAccess.BACKGROUND -> DeliveryRequirement.BACKGROUND
                        LocationAccess.LOCATION_OFF -> DeliveryRequirement.LOCATION_OFF
                        LocationAccess.READY -> DeliveryRequirement.READY
                    }
                } else delivery
                if (!pending) return@launch
                if (next == DeliveryRequirement.READY) {
                    pending = false; requirement = null
                    latestReady()
                } else requirement = next
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { settingsError = true; requirement = DeliveryRequirement.NOTIFICATIONS }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) check() else requirement = DeliveryRequirement.NOTIFICATIONS
    }
    val precisePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { check() }
    val backgroundPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { check() }
    val latestCheck by rememberUpdatedState(::check)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pending && waitingForSettings) {
                waitingForSettings = false; latestCheck()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    requirement?.let { current ->
        val canRequest = current == DeliveryRequirement.NOTIFICATIONS && Build.VERSION.SDK_INT >= 33 && !asked &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        val canRequestPrecise = current == DeliveryRequirement.PRECISE && !askedPrecise
        val canRequestBackground = current == DeliveryRequirement.BACKGROUND && Build.VERSION.SDK_INT == 29 && !askedBackground
        val requestsPermission = canRequest || canRequestPrecise || canRequestBackground
        val cancel = { pending = false; waitingForSettings = false; requirement = null; settingsError = false }
        AlertDialog(onDismissRequest = cancel,
            title = { Text(stringResource(when (current) {
                DeliveryRequirement.EXACT_ALARM -> R.string.reminder_alert_exact_title
                DeliveryRequirement.PRECISE, DeliveryRequirement.BACKGROUND, DeliveryRequirement.LOCATION_OFF -> R.string.location_alert_access_title
                else -> R.string.reminder_alert_access_title
            })) },
            text = {
                val message = stringResource(when {
                settingsError -> R.string.reminder_alert_settings_error
                current == DeliveryRequirement.EXACT_ALARM -> R.string.reminder_alert_exact_intro
                current == DeliveryRequirement.CHANNEL -> R.string.reminder_alert_channel_intro
                current == DeliveryRequirement.PRECISE -> R.string.location_alert_precise
                current == DeliveryRequirement.BACKGROUND -> R.string.location_alert_background
                current == DeliveryRequirement.LOCATION_OFF -> R.string.location_alert_enable
                else -> R.string.reminder_alert_access_intro
                })
                val instructions = if (current == DeliveryRequirement.BACKGROUND && Build.VERSION.SDK_INT >= 30 && !settingsError) {
                    val label = context.packageManager.backgroundPermissionOptionLabel.toString()
                    "\n\n" + stringResource(R.string.location_alert_settings_option, label)
                } else ""
                Text(message + instructions)
            },
            confirmButton = {
                TextButton(onClick = {
                    settingsError = false
                    if (canRequest) { asked = true; permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    else if (canRequestPrecise) {
                        askedPrecise = true
                        precisePermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    } else if (canRequestBackground) {
                        askedBackground = true
                        backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                    else {
                        val intent = when (current) {
                            DeliveryRequirement.EXACT_ALARM -> Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                            DeliveryRequirement.CHANNEL -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, blockedChannel)
                            DeliveryRequirement.PRECISE, DeliveryRequirement.BACKGROUND ->
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            DeliveryRequirement.LOCATION_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                            else -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        try { waitingForSettings = true; context.startActivity(intent) }
                        catch (_: RuntimeException) { waitingForSettings = false; settingsError = true }
                    }
                }) { Text(stringResource(if (requestsPermission) R.string.reminder_alert_allow else R.string.reminder_alert_settings)) }
            },
            dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.reminder_alert_cancel)) } })
    }
    return { if (!pending) { pending = true; check() } }
}
