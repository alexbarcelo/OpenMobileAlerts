package io.github.alexbarcelo.openmobilealerts.ui.profiles

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.ui.containerViewModel
import io.github.alexbarcelo.openmobilealerts.ui.status.StatusViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesScreen(onEdit: (ProfileEntity?) -> Unit) {
    val vm = containerViewModel { StatusViewModel(it) }
    val profiles by vm.profiles.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_profiles)) }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onEdit(null) },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.add_profile)) },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (profiles.isEmpty()) {
                item {
                    ListItem(
                        supportingContent = { Text(stringResource(R.string.no_profiles_hint)) },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text(stringResource(R.string.no_profiles)) }
                }
            }
            items(profiles, key = { it.profile.id }) { (profile, _) ->
                ListItem(
                    onClick = { onEdit(profile) },
                    supportingContent = {
                        Text(
                            listOf(profile.alertmanagerExternalUrl, profile.alertmanagerInternalUrl)
                                .firstOrNull { it.isNotBlank() }
                                ?: stringResource(R.string.no_alertmanager_url),
                        )
                    },
                    trailingContent = { Text(connectionModeLabel(profile.connectionMode)) },
                ) { Text(profile.name.ifBlank { stringResource(R.string.unnamed_profile) }) }
            }
        }
    }
}
