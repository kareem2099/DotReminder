package com.FreeRave.remindme.screens.add

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.FreeRave.remindme.R
import com.FreeRave.remindme.model.AiReminderDraft
import com.FreeRave.remindme.model.AiReminderSaveResult
import com.FreeRave.remindme.model.ReminderTemplate
import com.FreeRave.remindme.navigation.Screen
import com.FreeRave.remindme.reminders.rememberReminderDeliveryAccess
import com.FreeRave.remindme.screens.ai.AI_REMINDER_DRAFT_KEY
import com.FreeRave.remindme.screens.ai.AI_REMINDER_RESULT_KEY
import com.FreeRave.remindme.screens.ai.AI_SOURCE_DRAFT_KEY
import com.FreeRave.remindme.screens.category.CategoryViewModel
import com.FreeRave.remindme.screens.places.ObserveSelectedPlace
import com.FreeRave.remindme.screens.settings.SettingsViewModel
import com.FreeRave.remindme.ui.reminder.MAX_REMINDER_CUSTOM_ID_LENGTH
import com.FreeRave.remindme.ui.reminder.ReminderFormEvent
import com.FreeRave.remindme.ui.reminder.components.DiscardReminderChangesDialog
import com.FreeRave.remindme.ui.reminder.needsTimeAlert
import com.FreeRave.remindme.ui.reminder.validate
import com.FreeRave.remindme.ui.theme.GlassTheme
import java.util.UUID
import kotlin.math.ceil
import kotlinx.coroutines.launch

@Composable
fun AddReminderScreen(
    navController: NavController,
    backStackEntry: NavBackStackEntry,
    addViewModel: AddReminderViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel(),
    categoryViewModel: CategoryViewModel = hiltViewModel()
) {
    val draft = addViewModel.collectReminderDraft()
    val categories by categoryViewModel.allCategories.collectAsStateWithLifecycle()
    val defaultHour by settingsViewModel.defaultReminderHour.collectAsStateWithLifecycle()
    val defaultMinute by settingsViewModel.defaultReminderMinute.collectAsStateWithLifecycle()
    val isSaving by addViewModel.isSaving.collectAsStateWithLifecycle()
    val isParsing by addViewModel.isParsing.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var validationRequest by rememberSaveable { mutableIntStateOf(0) }
    var showTemplateDialog by rememberSaveable { mutableStateOf(false) }
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    val errors = if (validationRequest > 0) draft.validate(System.currentTimeMillis()) else emptySet()
    val hasUnsavedInput = draft.title.isNotBlank() ||
        draft.description.isNotBlank() ||
        draft.prompt.isNotBlank() ||
        draft.isLocationBased ||
        draft.category.isNotBlank() ||
        draft.isRecurring

    fun showMessage(@StringRes message: Int) {
        scope.launch { snackbar.showSnackbar(resources.getString(message)) }
    }

    val requestBack = {
        when {
            isSaving -> Unit
            hasUnsavedInput -> showDiscardDialog = true
            else -> navController.popBackStack()
        }
    }

    BackHandler(enabled = isSaving || hasUnsavedInput) {
        requestBack()
    }

    LaunchedEffect(defaultHour, defaultMinute) {
        addViewModel.ensureInitialTime(defaultHour, defaultMinute)
    }

    LaunchedEffect(addViewModel) {
        addViewModel.parseFeedback.collect { feedback ->
            val text = when (feedback) {
                is AddParseFeedback.RateLimited -> resources.getString(
                    R.string.reminder_ai_rate_limited,
                    formatRateLimitWait(feedback.waitMillis)
                )
                AddParseFeedback.OfflineFallback -> resources.getString(R.string.reminder_ai_offline_fallback)
            }
            snackbar.showSnackbar(text)
        }
    }

    val savedStateHandle = backStackEntry.savedStateHandle
    ObserveSelectedPlace(savedStateHandle) { place ->
        addViewModel.onFormEvent(ReminderFormEvent.Location(place.latitude, place.longitude, place.radius))
    }
    val selectedTemplateFlow = remember(savedStateHandle) {
        savedStateHandle.getStateFlow<ReminderTemplate?>("selected_template", null)
    }
    val selectedTemplate by selectedTemplateFlow.collectAsStateWithLifecycle()
    val aiDraftFlow = remember(savedStateHandle) { savedStateHandle.getStateFlow<AiReminderDraft?>(AI_REMINDER_DRAFT_KEY, null) }
    val aiDraft by aiDraftFlow.collectAsStateWithLifecycle()
    LaunchedEffect(aiDraft) {
        aiDraft?.let {
            addViewModel.applyAiDraft(it)
            savedStateHandle.set<AiReminderDraft?>(AI_REMINDER_DRAFT_KEY, null)
        }
    }
    LaunchedEffect(selectedTemplate) {
        selectedTemplate?.let { template ->
            addViewModel.applyTemplate(template)
            savedStateHandle.set<ReminderTemplate?>("selected_template", null)
        }
    }

    var pendingCustomId by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val saveWithDeliveryAccess = rememberReminderDeliveryAccess(draft.isLocationBased, draft.needsTimeAlert) {
        if (draft.validate(System.currentTimeMillis()).isNotEmpty()) showMessage(R.string.reminder_error_fields)
        else addViewModel.addReminder(draft, pendingCustomId) { result ->
            if (result != null) {
                val reminderId = result.reminder.id
                if (!result.locationAlertReady) {
                    Toast.makeText(context, R.string.location_alert_saved_without_registration, Toast.LENGTH_LONG).show()
                }
                if (navController.currentBackStackEntry?.destination?.route == Screen.Add.route) {
                    val draftId = savedStateHandle.get<String>(AI_SOURCE_DRAFT_KEY)
                    val previous = navController.previousBackStackEntry
                    if (draftId != null && previous?.destination?.route == Screen.AiChat.route)
                        previous.savedStateHandle[AI_REMINDER_RESULT_KEY] = AiReminderSaveResult(draftId, reminderId)
                    navController.popBackStack()
                }
            } else showMessage(R.string.reminder_error_save)
        }
    }
    val onEvent: (ReminderFormEvent) -> Unit = { event ->
        when (event) {
            is ReminderFormEvent.Save -> {
                validationRequest++
                if (draft.validate(System.currentTimeMillis()).isNotEmpty()) {
                    showMessage(R.string.reminder_error_fields)
                } else {
                    pendingCustomId = event.customId.trim()
                        .take(MAX_REMINDER_CUSTOM_ID_LENGTH)
                        .ifEmpty { UUID.randomUUID().toString().take(8) }
                    saveWithDeliveryAccess()
                }
            }
            ReminderFormEvent.Parse -> addViewModel.parseNaturalLanguageInput()
            ReminderFormEvent.Templates -> navController.navigate(Screen.Templates.route)
            ReminderFormEvent.Back -> requestBack()
            ReminderFormEvent.SaveTemplate -> {
                if (draft.title.isBlank()) showMessage(R.string.reminder_template_required)
                else showTemplateDialog = true
            }
            else -> addViewModel.onFormEvent(event)
        }
    }

    GlassTheme {
        AddReminderContent(draft, categories, errors, validationRequest, isSaving, isParsing, snackbar, onEvent,
            onSavedPlaces = { navController.navigate(Screen.PickSavedPlace.route) { launchSingleTop = true } })
        if (showTemplateDialog) {
            SaveReminderTemplateDialog(draft, onDismiss = { showTemplateDialog = false }) {
                showTemplateDialog = false
                showMessage(R.string.reminder_template_saved)
            }
        }
        if (showDiscardDialog) {
            DiscardReminderChangesDialog(
                onKeepEditing = { showDiscardDialog = false },
                onDiscard = {
                    showDiscardDialog = false
                    navController.popBackStack()
                }
            )
        }
    }
}

private fun formatRateLimitWait(waitMillis: Long): String {
    val totalSeconds = ceil(waitMillis / 1000.0).toLong().coerceAtLeast(1L)
    return if (totalSeconds >= 60L) {
        val minutes = ceil(totalSeconds / 60.0).toLong()
        "${minutes}m"
    } else {
        "${totalSeconds}s"
    }
}
