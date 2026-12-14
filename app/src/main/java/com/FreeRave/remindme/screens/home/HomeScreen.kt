package com.FreeRave.remindme.screens.home

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import com.FreeRave.remindme.R
import com.FreeRave.remindme.model.Category
import com.FreeRave.remindme.model.Reminder
import com.FreeRave.remindme.screens.category.CategoryViewModel
import com.FreeRave.remindme.model.QuickFilter
import com.FreeRave.remindme.ui.theme.GlassTheme
import com.FreeRave.remindme.utils.GpsEnableDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal data class HomeUiState(
    val reminders: List<Reminder> = emptyList(),
    val allReminders: List<Reminder> = emptyList(),
    val categories: List<Category> = emptyList(),
    val userName: String? = null,
    val searchQuery: String = "",
    val selectedCategory: String? = null,
    val selectedQuickFilter: QuickFilter = QuickFilter.ALL,
    val sortOrder: HomeSortOrder = HomeSortOrder.NEWEST,
    val isRefreshing: Boolean = false,
    val hasError: Boolean = false,
    val snoozedUntilById: Map<String, Long> = emptyMap()
) {
    val hasFilters: Boolean
        get() = searchQuery.isNotBlank() || selectedCategory != null || selectedQuickFilter != QuickFilter.ALL
}

/** Navigation and state collection live here; the content can render without services. */
@Composable
fun HomeScreen(navController: NavController) {
    val viewModel: HomeViewModel = hiltViewModel()
    val categoryViewModel: CategoryViewModel = hiltViewModel()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val allReminders by viewModel.allReminders.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val selectedQuickFilter by viewModel.selectedQuickFilter.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val hasError by viewModel.hasError.collectAsStateWithLifecycle()
    val userName by viewModel.userName.collectAsStateWithLifecycle()
    val snoozedUntilById by viewModel.snoozedUntilById.collectAsStateWithLifecycle()
    val categories by categoryViewModel.allCategories.collectAsStateWithLifecycle()
    val showGpsDialog by viewModel.showGpsEnableDialog.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.effects.collectLatest { effect ->
            snackbarHostState.currentSnackbarData?.dismiss()
            when (effect) {
                is HomeEffect.ReminderDeleted -> {
                    val result = snackbarHostState.showSnackbar(
                        message = resources.getString(R.string.home_reminder_deleted),
                        actionLabel = resources.getString(R.string.home_undo),
                        duration = SnackbarDuration.Short
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undoDelete(effect.reminderId)
                    }
                }
                is HomeEffect.ReminderSnoozed -> {
                    snackbarHostState.showSnackbar(
                        message = resources.getString(R.string.home_snoozed_feedback, effect.minutes),
                        duration = SnackbarDuration.Short
                    )
                }
            }
        }
    }
    val currentTime by produceState(System.currentTimeMillis(), lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(30_000L)
            }
        }
    }

    GlassTheme {
        HomeScreenContent(
            state = HomeUiState(
                reminders = reminders,
                allReminders = allReminders,
                categories = categories,
                userName = userName,
                searchQuery = searchQuery,
                selectedCategory = selectedCategory,
                selectedQuickFilter = selectedQuickFilter,
                sortOrder = sortOrder,
                isRefreshing = isRefreshing,
                hasError = hasError,
                snoozedUntilById = snoozedUntilById
            ),
            currentTime = currentTime,
            snackbarHostState = snackbarHostState,
            onNavigate = { navController.navigate(it) },
            onSearchChange = viewModel::searchReminders,
            onCategoryChange = viewModel::selectCategory,
            onQuickFilterChange = viewModel::selectQuickFilter,
            onRefresh = viewModel::refreshReminders,
            onDelete = viewModel::deleteReminder,
            onCancelSnooze = viewModel::cancelSnooze,
            onQuickSnooze = viewModel::quickSnooze,
            onToggleSortOrder = viewModel::toggleSortOrder,
            onResetFilters = {
                viewModel.selectCategory(null)
                viewModel.selectQuickFilter(QuickFilter.ALL)
                viewModel.searchReminders("")
            }
        )
        GpsEnableDialog(
            showDialog = showGpsDialog,
            onDismiss = viewModel::dismissGpsDialog,
            onConfirm = viewModel::enableGps
        )
    }
}
