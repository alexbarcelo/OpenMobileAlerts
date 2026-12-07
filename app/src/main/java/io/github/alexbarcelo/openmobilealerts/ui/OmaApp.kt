package io.github.alexbarcelo.openmobilealerts.ui

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.github.alexbarcelo.openmobilealerts.OmaApplication
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.ui.alerts.AlertDetailScreen
import io.github.alexbarcelo.openmobilealerts.ui.alerts.AlertsScreen
import io.github.alexbarcelo.openmobilealerts.ui.onboarding.OnboardingScreen
import io.github.alexbarcelo.openmobilealerts.ui.profiles.ProfileEditorScreen
import io.github.alexbarcelo.openmobilealerts.ui.profiles.ProfilesScreen
import io.github.alexbarcelo.openmobilealerts.ui.settings.SettingsScreen
import io.github.alexbarcelo.openmobilealerts.ui.status.StatusScreen
import kotlin.reflect.KClass

private enum class TopLevel(val route: Any, val routeClass: KClass<*>, @StringRes val label: Int, val icon: ImageVector) {
    ALERTS(AlertsRoute, AlertsRoute::class, R.string.nav_alerts, Icons.Filled.Notifications),
    STATUS(StatusRoute, StatusRoute::class, R.string.nav_status, Icons.Filled.Favorite),
    PROFILES(ProfilesRoute, ProfilesRoute::class, R.string.nav_profiles, Icons.AutoMirrored.Filled.List),
    SETTINGS(SettingsRoute, SettingsRoute::class, R.string.nav_settings, Icons.Filled.Settings),
}

@Composable
fun OmaApp(
    pendingAlert: AlertDetailRoute?,
    onPendingAlertHandled: () -> Unit,
    pendingSetupLink: String?,
    onPendingSetupLinkHandled: () -> Unit,
) {
    val container = (LocalContext.current.applicationContext as OmaApplication).container
    val settings by container.settings.settings.collectAsState(initial = null)
    val current = settings ?: return

    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val topLevel = TopLevel.entries.firstOrNull { tl -> destination?.hierarchy?.any { it.hasRoute(tl.routeClass) } == true }

    LaunchedEffect(pendingAlert) {
        if (pendingAlert != null) {
            navController.navigate(pendingAlert)
            onPendingAlertHandled()
        }
    }
    LaunchedEffect(pendingSetupLink) {
        if (pendingSetupLink != null) {
            navController.navigate(ProfileEditorRoute(setupLink = pendingSetupLink))
            onPendingSetupLinkHandled()
        }
    }
    LaunchedEffect(current.onboardingCompleted) {
        if (!current.onboardingCompleted && destination?.hasRoute(OnboardingRoute::class) != true) {
            navController.navigate(OnboardingRoute)
        }
    }

    val defaultLayout = NavigationSuiteScaffoldDefaults.navigationSuiteType(
        androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2(),
    )
    NavigationSuiteScaffold(
        layoutType = if (topLevel == null) NavigationSuiteType.None else defaultLayout,
        navigationSuiteItems = {
            TopLevel.entries.forEach { tl ->
                item(
                    selected = tl == topLevel,
                    onClick = {
                        // Alerts is the start destination: pop back to it. Navigating to it with
                        // restoreState would restore whatever was saved above it (e.g. Status after
                        // onboarding), so the tab would never show the alert list.
                        if (tl == TopLevel.ALERTS) {
                            navController.popBackStack(AlertsRoute, inclusive = false)
                        } else {
                            navController.navigate(tl.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    icon = { Icon(tl.icon, contentDescription = null) },
                    label = { Text(stringResource(tl.label)) },
                )
            }
        },
    ) {
        NavHost(navController = navController, startDestination = AlertsRoute) {
            composable<AlertsRoute> {
                AlertsScreen(onOpenAlert = { navController.navigate(AlertDetailRoute(it.profileId, it.fingerprint)) })
            }
            composable<StatusRoute> {
                StatusScreen(onAddProfile = { navController.navigate(ProfileEditorRoute()) })
            }
            composable<ProfilesRoute> {
                ProfilesScreen(onEdit = { navController.navigate(ProfileEditorRoute(it?.id)) })
            }
            composable<SettingsRoute> { SettingsScreen() }
            composable<AlertDetailRoute> { entry ->
                val route = entry.toRoute<AlertDetailRoute>()
                AlertDetailScreen(route.profileId, route.fingerprint, onBack = { navController.popBackStack() })
            }
            composable<ProfileEditorRoute> { entry ->
                val route = entry.toRoute<ProfileEditorRoute>()
                ProfileEditorScreen(route.profileId, route.setupLink, onDone = { navController.popBackStack() })
            }
            composable<OnboardingRoute> {
                OnboardingScreen(
                    onAddProfile = { navController.navigate(ProfileEditorRoute()) },
                    onFinished = {
                        navController.navigate(StatusRoute) {
                            popUpTo(navController.graph.findStartDestination().id)
                            launchSingleTop = true
                        }
                    },
                )
            }
        }
    }
}
