package com.FreeRave.remindme.navigation

import androidx.activity.compose.LocalActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import com.FreeRave.remindme.security.lock.AppLockGate
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.FreeRave.remindme.screens.auth.LoginScreen
import com.FreeRave.remindme.screens.auth.SignUpScreen
import com.FreeRave.remindme.screens.auth.SignOutScreen
import com.FreeRave.remindme.screens.auth.VerifyEmailScreen
import com.FreeRave.remindme.screens.home.HomeScreen
import com.FreeRave.remindme.screens.settings.SettingsScreen
import com.FreeRave.remindme.screens.settings.AccountSecurityScreen
import com.FreeRave.remindme.screens.settings.ActiveSessionsScreen
import com.FreeRave.remindme.screens.add.AddReminderScreen
import com.FreeRave.remindme.screens.edit.EditReminderScreen
import com.FreeRave.remindme.screens.ai.AiChatScreen
import com.FreeRave.remindme.screens.support.SupportScreen
import com.FreeRave.remindme.screens.pro.ProScreen
import com.FreeRave.remindme.screens.pro.StoreFeedback
import com.FreeRave.remindme.screens.badges.BadgeViewModel
import com.FreeRave.remindme.screens.badges.BadgesScreen
import com.FreeRave.remindme.screens.badges.badgeCatalog
import com.FreeRave.remindme.screens.places.SAVED_PLACE_RESULT
import com.FreeRave.remindme.screens.places.SavedPlacesScreen
import com.FreeRave.remindme.pro.PlayProduct
import com.FreeRave.remindme.pro.PlayStore
import com.FreeRave.remindme.pro.ProEntitlement
import com.FreeRave.remindme.pro.ProRewardedAdManager
import com.FreeRave.remindme.R
import com.FreeRave.remindme.ui.theme.GlassTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.delay
import com.FreeRave.remindme.screens.calendar.CalendarScreen
import com.FreeRave.remindme.screens.category.CategoriesScreen
import com.FreeRave.remindme.screens.templates.TemplatesScreen

private val PUBLIC_AUTH_ROUTES = setOf(
    Screen.Login.route,
    Screen.SignUp.route,
    Screen.SignOut.route,
    Screen.VerifyEmail.route,
    Screen.Splash.route
)

@Composable
fun AppNavGraph(
    store: PlayStore,
    pro: ProEntitlement,
    rewardedAds: ProRewardedAdManager,
    authState: com.FreeRave.remindme.service.AuthSessionState,
    startDestination: String = Screen.Splash.route,
    pendingIntentRoute: String? = null,
    onPendingIntentConsumed: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val navController = rememberNavController()
    val billing by store.state.collectAsStateWithLifecycle()

    val isAuthenticated = authState.isAuthenticated
    val requiresEmailVerification = authState.requiresEmailVerification
    var redirectToLogin by rememberSaveable { mutableStateOf(false) }

    // Keep the NavHost startDestination stable while unlocked so AppLockGate preserves
    // the back stack and entry ViewModels; runtime auth changes are handled by navigation effects.
    var graphStartDestination by rememberSaveable {
        mutableStateOf(
            when {
                !isAuthenticated -> Screen.Login.route
                requiresEmailVerification -> Screen.VerifyEmail.route
                startDestination != Screen.Splash.route -> startDestination
                else -> Screen.Home.route
            }
        )
    }

    AppLockGate(onRequireLogin = { graphStartDestination = Screen.Login.route; redirectToLogin = true }) {
    NavHost(
        navController = navController,
        startDestination = graphStartDestination,
        modifier = modifier
    ) {
        composable(Screen.Login.route) {
            LoginScreen(navController)
        }

        composable(Screen.Splash.route) { /* Handled by MainActivity */ }

        composable(Screen.SignUp.route) {
            SignUpScreen(navController)
        }

        composable(Screen.Home.route) {
            HomeScreen(navController)
        }

        composable(Screen.Calendar.route) {
            CalendarScreen(navController)
        }

        composable(Screen.Add.route) { entry ->
            AddReminderScreen(navController, entry)
        }

        composable(Screen.Edit.route) { backStackEntry ->
            val reminderId = backStackEntry.arguments?.getString("reminderId") ?: ""
            EditReminderScreen(navController, reminderId, backStackEntry = backStackEntry)
        }

        composable(Screen.Settings.route) {
            SettingsScreen(navController, hasPro = pro.hasPro)
        }

        composable(Screen.AccountSecurity.route) {
            AccountSecurityScreen(navController)
        }

        composable(Screen.ActiveSessions.route) {
            ActiveSessionsScreen(navController)
        }

        composable(Screen.SignOut.route) {
            SignOutScreen(navController)
        }

        composable(Screen.VerifyEmail.route) {
            VerifyEmailScreen(navController)
        }

        composable(Screen.AiChat.route) { entry ->
            AiChatScreen(navController, entry)
        }

        composable(Screen.Categories.route) {
            CategoriesScreen(navController)
        }

        composable(Screen.Templates.route) {
            TemplatesScreen(navController)
        }

        composable(Screen.Support.route) {
            LaunchedEffect(Unit) { store.refresh() }
            SupportScreen(navController, store)
        }

        composable(Screen.Pro.route) {
            val activity = LocalActivity.current
            val context = LocalContext.current
            val resources = LocalResources.current
            val adLoadState by rewardedAds.loadState.collectAsStateWithLifecycle()
            var verifyingReward by rememberSaveable { mutableStateOf(false) }
            var baselineUntilMillis by rememberSaveable { mutableStateOf(0L) }
            var adErrorMessage by rememberSaveable { mutableStateOf<String?>(null) }

            LaunchedEffect(Unit) {
                store.refresh()
                if (!pro.ownsLifetime) rewardedAds.preload(context)
            }
            LaunchedEffect(pro.adBank.untilMillis, verifyingReward) {
                if (verifyingReward && pro.adBank.untilMillis > baselineUntilMillis) {
                    verifyingReward = false
                    adErrorMessage = null
                }
            }
            LaunchedEffect(verifyingReward) {
                if (verifyingReward) {
                    delay(20_000L)
                    verifyingReward = false
                }
            }

            GlassTheme {
                ProScreen(
                    store = billing,
                    pro = pro,
                    isSignedIn = authState.userId.isNotBlank(),
                    adLoadState = adLoadState,
                    verifyingReward = verifyingReward,
                    adErrorMessage = adErrorMessage,
                    onBack = { navController.popBackStack() },
                    onBuy = { if (activity != null) store.buy(activity, PlayProduct.PRO) },
                    onRestore = { store.refresh(restore = true) },
                    onWatchAd = {
                        adErrorMessage = null
                        val host = activity
                        val uid = authState.userId
                        if (host != null && uid.isNotBlank()) {
                            val beforeUntil = pro.adBank.untilMillis
                            rewardedAds.show(
                                activity = host,
                                userId = uid,
                                onRewarded = {
                                    baselineUntilMillis = beforeUntil
                                    verifyingReward = true
                                },
                                onClosed = {},
                                onShowFailed = {
                                    adErrorMessage = resources.getString(R.string.pro_ad_pass_unavailable)
                                }
                            )
                        }
                    },
                    onRetryAd = {
                        adErrorMessage = null
                        rewardedAds.preload(context)
                    },
                    onSupport = { navController.navigate(Screen.Support.route) { launchSingleTop = true } },
                    onSavedPlaces = { navController.navigate(Screen.SavedPlaces.route) }
                )
                StoreFeedback(billing, store::clearMessage)
            }
        }

        composable(Screen.SavedPlaces.route) {
            SavedPlacesScreen(pro.hasPro, { navController.popBackStack() },
                { if (!navController.popBackStack(Screen.Pro.route, false)) navController.navigate(Screen.Pro.route) },
                onSelect = null)
        }

        composable(Screen.PickSavedPlace.route) {
            SavedPlacesScreen(pro.hasPro, { navController.popBackStack() },
                { navController.navigate(Screen.Pro.route) },
                onSelect = { place ->
                    navController.previousBackStackEntry?.savedStateHandle?.set(SAVED_PLACE_RESULT, place)
                    navController.popBackStack()
                })
        }

        composable(Screen.Badges.route) {
            val viewModel: BadgeViewModel = hiltViewModel()
            val reminders by viewModel.reminders.collectAsStateWithLifecycle()
            GlassTheme {
                BadgesScreen(badgeCatalog(reminders, pro.ownsLifetime, pro.isSupporter)) { navController.popBackStack() }
            }
        }
    }
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route
    LaunchedEffect(isAuthenticated, requiresEmailVerification, currentRoute) {
        if (!isAuthenticated && currentRoute != null && currentRoute !in PUBLIC_AUTH_ROUTES) {
            navController.navigate(Screen.Login.route) {
                popUpTo(navController.graph.id) { inclusive = false }
                launchSingleTop = true
            }
        } else if (isAuthenticated && requiresEmailVerification && currentRoute != null && currentRoute !in PUBLIC_AUTH_ROUTES) {
            navController.navigate(Screen.VerifyEmail.route) {
                popUpTo(navController.graph.id) { inclusive = false }
                launchSingleTop = true
            }
        }
    }
    LaunchedEffect(pendingIntentRoute, isAuthenticated, requiresEmailVerification, currentRoute) {
        val target = pendingIntentRoute ?: return@LaunchedEffect
        if (isAuthenticated && !requiresEmailVerification && currentRoute != null && currentRoute !in PUBLIC_AUTH_ROUTES) {
            navController.navigate(target) { launchSingleTop = true }
            onPendingIntentConsumed()
        }
    }
    LaunchedEffect(redirectToLogin) {
        if (redirectToLogin) {
            navController.navigate(Screen.Login.route) { popUpTo(navController.graph.id) { inclusive = true }; launchSingleTop = true }
            redirectToLogin = false
        }
    }
    }
}
