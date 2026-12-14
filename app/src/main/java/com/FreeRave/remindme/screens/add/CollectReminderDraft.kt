package com.FreeRave.remindme.screens.add

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.FreeRave.remindme.ui.reminder.ReminderDraft

@Composable
internal fun AddReminderViewModel.collectReminderDraft(): ReminderDraft {
    val draft by draft.collectAsStateWithLifecycle()
    return draft
}
