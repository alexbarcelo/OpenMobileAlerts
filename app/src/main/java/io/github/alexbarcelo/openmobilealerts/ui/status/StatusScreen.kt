package io.github.alexbarcelo.openmobilealerts.ui.status

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.alexbarcelo.openmobilealerts.OmaApplication
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.ui.containerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusScreen(onAddProfile: () -> Unit) {
    val vm = containerViewModel { StatusViewModel(it) }
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val distributors by vm.distributors.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notifier = (context.applicationContext as OmaApplication).container.notifier
    var canNotify by remember { mutableStateOf(notifier.canNotify()) }
    var batteryOptimized by remember { mutableStateOf(isBatteryOptimized(context)) }
    val snackbar = remember { SnackbarHostState() }

    LifecycleResumeEffect(Unit) {
        canNotify = notifier.canNotify()
        batteryOptimized = isBatteryOptimized(context)
        vm.refreshDistributors()
        onPauseOrDispose {}
    }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canNotify = notifier.canNotify()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_status)) },
                actions = {
                    IconButton(onClick = vm::sync, enabled = !busy) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.sync_now))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (busy) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            if (!canNotify) {
                item {
                    WarningCard(
                        title = stringResource(R.string.notifications_disabled_title),
                        text = stringResource(R.string.notifications_disabled_text),
                        action = stringResource(R.string.grant),
                    ) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                            )
                        }
                    }
                }
            }
            if (batteryOptimized) {
                item {
                    WarningCard(
                        title = stringResource(R.string.battery_optimized_title),
                        text = stringResource(R.string.battery_optimized_text),
                        action = stringResource(R.string.open_settings),
                        onAction = { openBatteryOptimizationSettings(context) },
                    )
                }
            }
            if (distributors.current == null) {
                item {
                    WarningCard(
                        title = stringResource(R.string.no_distributor_title),
                        text = stringResource(R.string.no_distributor_text),
                        action = null,
                        onAction = {},
                    )
                }
                item { DistributorPicker(distributors, vm::selectDistributor) }
            }
            if (profiles.isEmpty()) {
                item {
                    WarningCard(
                        title = stringResource(R.string.no_profiles),
                        text = stringResource(R.string.no_profiles_hint),
                        action = stringResource(R.string.add_profile),
                        onAction = onAddProfile,
                    )
                }
            }
            items(profiles, key = { it.profile.id }) { item ->
                ProfileStatusCard(
                    item,
                    busy,
                    onSendTest = { vm.sendTest(item.profile) },
                    onCheckNow = { vm.checkNow(item.profile) },
                )
            }
        }
    }
}

private fun isBatteryOptimized(context: Context): Boolean =
    !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

/**
 * Opens the system list of battery optimisation exemptions. Uses the list rather than the direct
 * request dialog, which would need the REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission.
 * Some vendor builds lack the screen; fall back to the app's details page.
 */
private fun openBatteryOptimizationSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    }
}
