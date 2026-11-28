package io.github.alexbarcelo.openmobilealerts.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.alerts.AlertEntity
import io.github.alexbarcelo.openmobilealerts.ui.containerViewModel
import io.github.alexbarcelo.openmobilealerts.ui.relativeTime
import io.github.alexbarcelo.openmobilealerts.ui.theme.severityColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(onOpenAlert: (AlertEntity) -> Unit) {
    val vm = containerViewModel { AlertsViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val syncFailed = stringResource(R.string.sync_failed)

    LaunchedEffect(state.lastError) {
        val err = state.lastError ?: return@LaunchedEffect
        snackbar.showSnackbar("$syncFailed: $err")
        vm.dismissError()
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_alerts)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            val profileNames = state.profiles.associate { it.id to it.name }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (state.profiles.size > 1) {
                    item(key = "filters") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item {
                                FilterChip(
                                    selected = state.selectedProfileId == null,
                                    onClick = { vm.select(null) },
                                    label = { Text(stringResource(R.string.filter_all)) },
                                )
                            }
                            items(state.profiles, key = { it.id }) { profile ->
                                FilterChip(
                                    selected = state.selectedProfileId == profile.id,
                                    onClick = { vm.select(profile.id) },
                                    label = { Text(profile.name) },
                                )
                            }
                        }
                    }
                }
                item(key = "firing-header") {
                    SectionHeader(stringResource(R.string.section_firing, state.firing.size))
                }
                if (state.firing.isEmpty()) {
                    item(key = "firing-empty") {
                        ListItem { Text(stringResource(R.string.no_firing_alerts)) }
                    }
                }
                items(state.firing, key = { "f:${it.profileId}:${it.fingerprint}" }) { alert ->
                    AlertRow(alert, profileNames[alert.profileId], onClick = { onOpenAlert(alert) })
                }
                if (state.resolved.isNotEmpty()) {
                    item(key = "resolved-header") {
                        SectionHeader(stringResource(R.string.section_resolved, state.resolved.size))
                    }
                    items(state.resolved, key = { "r:${it.profileId}:${it.fingerprint}" }) { alert ->
                        AlertRow(alert, profileNames[alert.profileId], onClick = { onOpenAlert(alert) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun AlertRow(alert: AlertEntity, profileName: String?, onClick: () -> Unit) {
    val color = severityColor(alert.severity)
    ListItem(
        onClick = onClick,
        leadingContent = {
            Box(
                modifier = Modifier.size(12.dp).clip(CircleShape).background(color),
                contentAlignment = Alignment.Center,
            ) {}
        },
        overlineContent = {
            Text(listOfNotNull(profileName, alert.severity).joinToString(" · "))
        },
        supportingContent = alert.summary?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        trailingContent = { Text(relativeTime(alert.startsAt), style = MaterialTheme.typography.labelSmall) },
    ) { Text(alert.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
