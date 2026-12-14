package com.FreeRave.remindme.screens.auth

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.FreeRave.remindme.navigation.Screen
import com.FreeRave.remindme.ui.components.SecureWindowEffect
import com.FreeRave.remindme.ui.theme.GlassTheme

@Composable
fun SignUpScreen(navController: NavController, viewModel: SignUpViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SecureWindowEffect(state.password.isNotEmpty() || state.confirmation.isNotEmpty())
    val backToLogin = {
        if (!navController.popBackStack(Screen.Login.route, false)) {
            navController.navigate(Screen.Login.route) {
                popUpTo(Screen.SignUp.route) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
    BackHandler(enabled = state.busy || state.step != SignUpStep.DETAILS) { /* Keep busy/post-creation steps intact. */ }
    GlassTheme {
        SignUpScreenContent(
            state = state,
            onEdit = viewModel::edit,
            onCreate = viewModel::createAccount,
            onRetry = viewModel::retryProfile,
            onLogin = backToLogin,
            onContinue = {
                navController.navigate(Screen.VerifyEmail.route) {
                    popUpTo(Screen.Login.route) { inclusive = true }
                    launchSingleTop = true
                }
            }
        )
    }
}
