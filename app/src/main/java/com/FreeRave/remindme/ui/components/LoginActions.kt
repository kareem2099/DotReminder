package com.FreeRave.remindme.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.FreeRave.remindme.screens.auth.LoginMethod
import com.FreeRave.remindme.screens.auth.LoginUiState

@Composable
internal fun LoginActions(state: LoginUiState, onGoogle: () -> Unit, onFacebook: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GoogleSignInButton(onGoogle, Modifier.fillMaxWidth(), enabled = !state.busy,
            loading = state.busy && state.method == LoginMethod.GOOGLE)
        FacebookSignInButton(onFacebook, enabled = !state.busy,
            loading = state.busy && state.method == LoginMethod.FACEBOOK)
    }
}
