package com.FreeRave.remindme.screens.edit

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavBackStackEntry
import com.FreeRave.remindme.R
import com.FreeRave.remindme.navigation.Screen
import com.FreeRave.remindme.screens.category.CategoryViewModel
import com.FreeRave.remindme.screens.places.ObserveSelectedPlace
import com.FreeRave.remindme.ui.reminder.ReminderFormContent
import com.FreeRave.remindme.ui.reminder.ReminderFormEvent
import com.FreeRave.remindme.ui.reminder.ReminderFormMode
import com.FreeRave.remindme.ui.reminder.components.DiscardReminderChangesDialog
import com.FreeRave.remindme.ui.reminder.needsTimeAlert
import com.FreeRave.remindme.ui.reminder.validate
import com.FreeRave.remindme.ui.theme.GlassTheme
import com.FreeRave.remindme.reminders.rememberReminderDeliveryAccess
import kotlinx.coroutines.launch

@Composable
fun EditReminderScreen(
    navController: NavController,
    reminderId: String,
    viewModel: EditReminderViewModel = hiltViewModel(),
    categoryViewModel: CategoryViewModel = hiltViewModel(),
    backStackEntry: NavBackStackEntry? = null
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val categories by categoryViewModel.allCategories.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    val saveWithDeliveryAccess = rememberReminderDeliveryAccess(state.draft.isLocationBased, state.draft.needsTimeAlert, viewModel::saveReminder)
    val requestBack = {
        when {
            state.isSaving -> Unit
            state.hasChanges -> showDiscardDialog = true
            else -> navController.popBackStack()
        }
    }

    BackHandler(enabled = state.isSaving || state.hasChanges) {
        requestBack()
    }

    LaunchedEffect(reminderId) { viewModel.loadReminder(reminderId) }
    LaunchedEffect(viewModel, reminderId) {
        viewModel.effects.collect { effect ->
            when (effect) {
                EditReminderEffect.SAVED, EditReminderEffect.SAVED_WITHOUT_LOCATION_ALERT -> {
                    if (effect == EditReminderEffect.SAVED_WITHOUT_LOCATION_ALERT) {
                        Toast.makeText(context, R.string.location_alert_saved_without_registration, Toast.LENGTH_LONG).show()
                    }
                    val current = navController.currentBackStackEntry
                    if (current?.destination?.route == Screen.Edit.route && current.arguments?.getString("reminderId") == reminderId) {
                        navController.popBackStack()
                    }
                }
                else -> scope.launch {
                    val message = if (effect == EditReminderEffect.VALIDATION_FAILED) R.string.reminder_error_fields
                        else R.string.reminder_update_error
                    snackbar.showSnackbar(resources.getString(message))
                }
            }
        }
    }

    GlassTheme {
        if (state.isLoading || state.original == null) {
            EditReminderLoadingContent(state.isLoading, snackbar,
                onBack = { navController.popBackStack() }, onRetry = { viewModel.loadReminder(reminderId) })
        } else {
            backStackEntry?.let {
                ObserveSelectedPlace(it.savedStateHandle) { place ->
                    viewModel.updateDraft(ReminderFormEvent.Location(place.latitude, place.longitude, place.radius))
                }
            }
            val errors = if (state.validationRequest > 0) {
                state.draft.validate(System.currentTimeMillis(), state.original?.reminderTime)
            } else emptySet()
            ReminderFormContent(
                draft = state.draft, categories = categories, errors = errors,
                validationRequest = state.validationRequest, isSaving = state.isSaving, isParsing = false,
                snackbar = snackbar, mode = ReminderFormMode.EDIT,
                referenceId = state.original?.customId, saveEnabled = state.hasChanges,
                onSavedPlaces = { navController.navigate(Screen.PickSavedPlace.route) { launchSingleTop = true } },
                onEvent = { event ->
                    when (event) {
                        ReminderFormEvent.Back -> requestBack()
                        is ReminderFormEvent.Save -> saveWithDeliveryAccess()
                        else -> viewModel.updateDraft(event)
                    }
                }
            )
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
}
