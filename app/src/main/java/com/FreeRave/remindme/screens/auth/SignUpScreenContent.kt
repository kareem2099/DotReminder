package com.FreeRave.remindme.screens.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.FreeRave.remindme.R
import com.FreeRave.remindme.ui.components.GlassSurface
import com.FreeRave.remindme.ui.components.SignUpBranding
import com.FreeRave.remindme.ui.components.SignUpForm
import com.FreeRave.remindme.ui.theme.GlassBackground

@Composable
internal fun SignUpScreenContent(
    state: SignUpUiState,
    onEdit: (SignUpField, String) -> Unit,
    onCreate: () -> Unit,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    onContinue: () -> Unit
) {
    val focus = LocalFocusManager.current
    val showSignIn = state.step == SignUpStep.DETAILS
    GlassBackground {
        Scaffold(containerColor = Color.Transparent, contentWindowInsets = WindowInsets.safeDrawing) { padding ->
            Box(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (showSignIn) {
                        TextButton(
                            onClick = onLogin,
                            enabled = !state.busy,
                            modifier = Modifier.align(Alignment.Start)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.signup_back))
                        }
                    }
                    SignUpBranding()
                    when (state.step) {
                        SignUpStep.DETAILS -> if (state.awaitingAccount) {
                            SignUpStatusCard(R.string.signup_creating, state.email)
                        } else {
                            SignUpForm(state, onEdit, onCreate)
                        }
                        SignUpStep.PROFILE -> SignUpStatusCard(R.string.signup_profile_title, R.string.signup_profile_intro)
                        SignUpStep.COMPLETE -> SignUpStatusCard(R.string.signup_complete, R.string.signup_complete_intro, complete = true)
                    }
                    state.error?.let {
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }
                    val action = when (state.step) {
                        SignUpStep.DETAILS -> onCreate
                        SignUpStep.PROFILE -> onRetry
                        SignUpStep.COMPLETE -> onContinue
                    }
                    val label = when (state.step) {
                        SignUpStep.DETAILS -> when {
                            state.busy -> R.string.signup_creating
                            state.awaitingAccount -> R.string.signup_retry_creation
                            else -> R.string.signup_create
                        }
                        SignUpStep.PROFILE -> if (state.busy) R.string.signup_saving else R.string.signup_profile_retry
                        SignUpStep.COMPLETE -> R.string.signup_continue
                    }
                    Button(
                        onClick = { focus.clearFocus(); action() },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        if (state.busy) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(stringResource(label), textAlign = TextAlign.Center)
                    }
                    if (showSignIn) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                stringResource(R.string.signup_have_account),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = onLogin, enabled = !state.busy) {
                                Text(stringResource(R.string.signup_sign_in))
                            }
                        }
                    }
                    com.FreeRave.remindme.ui.components.PrivacyPolicyLink()
                }
            }
        }
    }
}

@Composable
private fun SignUpStatusCard(title: Int, message: Int, complete: Boolean = false) =
    SignUpStatusCard(title, stringResource(message), complete)

@Composable
private fun SignUpStatusCard(title: Int, message: String, complete: Boolean = false) {
    GlassSurface(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (complete) Icon(Icons.Outlined.CheckCircle, null, Modifier.size(44.dp), MaterialTheme.colorScheme.primary)
            Text(stringResource(title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}
