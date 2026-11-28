package io.github.alexbarcelo.openmobilealerts.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.alexbarcelo.openmobilealerts.OmaApplication
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.ui.containerViewModel
import io.github.alexbarcelo.openmobilealerts.ui.relativeTime
import io.github.alexbarcelo.openmobilealerts.ui.status.DistributorPicker
import io.github.alexbarcelo.openmobilealerts.ui.status.StatusViewModel
import kotlinx.coroutines.launch

/** First-run checklist: permission, distributor, first profile, test push. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(onAddProfile: () -> Unit, onFinished: () -> Unit) {
    val vm = containerViewModel { StatusViewModel(it) }
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val distributors by vm.distributors.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val container = (context.applicationContext as OmaApplication).container
    val scope = rememberCoroutineScope()
    var canNotify by remember { mutableStateOf(container.notifier.canNotify()) }

    LifecycleResumeEffect(Unit) {
        canNotify = container.notifier.canNotify()
        vm.refreshDistributors()
        onPauseOrDispose {}
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canNotify = container.notifier.canNotify()
    }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.onboarding_title)) }) }) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text(stringResource(R.string.onboarding_intro), style = MaterialTheme.typography.bodyLarge) }

            item {
                Step(1, stringResource(R.string.step_notifications), stringResource(R.string.step_notifications_text), canNotify) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                            Text(stringResource(R.string.grant))
                        }
                    }
                }
            }

            item {
                Step(
                    2,
                    stringResource(R.string.step_distributor),
                    stringResource(R.string.step_distributor_text),
                    distributors.current != null,
                ) {
                    DistributorPicker(distributors, vm::selectDistributor)
                }
            }

            item {
                val names = profiles.joinToString { it.profile.name }
                Step(
                    3,
                    stringResource(R.string.step_profile),
                    if (profiles.isEmpty()) stringResource(R.string.step_profile_text) else names,
                    profiles.isNotEmpty(),
                ) {
                    FilledTonalButton(onClick = onAddProfile) { Text(stringResource(R.string.add_profile)) }
                }
            }

            item {
                val testAt = profiles.mapNotNull { it.state.lastTestAt }.maxOrNull()
                val ready = profiles.firstOrNull { it.state.isBridgeRegistered }
                Step(
                    4,
                    stringResource(R.string.step_test),
                    when {
                        testAt != null -> stringResource(R.string.step_test_received, relativeTime(testAt))
                        ready == null -> stringResource(R.string.step_test_waiting)
                        else -> stringResource(R.string.step_test_text)
                    },
                    testAt != null,
                ) {
                    Button(onClick = { ready?.let { vm.sendTest(it.profile) } }, enabled = ready != null && !busy) {
                        Text(stringResource(R.string.send_test_push))
                    }
                }
            }

            item {
                Button(
                    onClick = {
                        scope.launch {
                            container.settings.setOnboardingCompleted(true)
                            onFinished()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.finish_setup))
                }
            }
        }
    }
}

@Composable
private fun Step(number: Int, title: String, text: String, done: Boolean, action: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            overlineContent = { Text(stringResource(R.string.step_number, number)) },
            supportingContent = { Text(text) },
            trailingContent = {
                if (done) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = stringResource(R.string.done),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        ) { Text(title) }
        if (!done) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { action() }
        }
    }
}
