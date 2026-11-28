package io.github.alexbarcelo.openmobilealerts.ui.profiles

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.alerts.AuthType
import io.github.alexbarcelo.openmobilealerts.alerts.ConnectionMode
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.ui.containerViewModel
import me.zhanghai.compose.preference.FooterPreference
import me.zhanghai.compose.preference.ListPreference
import me.zhanghai.compose.preference.PreferenceCategory
import me.zhanghai.compose.preference.ProvidePreferenceTheme
import me.zhanghai.compose.preference.TextFieldPreference

private val GraceChoices = listOf(2, 3, 4, 6, 8, 12)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileEditorScreen(profileId: String?, onDone: () -> Unit) {
    val vm = containerViewModel(key = "editor/${profileId ?: "new"}") { ProfileEditorViewModel(it, profileId) }
    val draft by vm.draft.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(if (vm.isNew) R.string.new_profile else R.string.edit_profile))
                },
                navigationIcon = {
                    IconButton(onClick = onDone) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (!vm.isNew) {
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete_profile))
                        }
                    }
                    IconButton(
                        onClick = { vm.save(onDone) },
                        enabled = draft?.let(vm::canSave) == true,
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.save))
                    }
                },
            )
        },
    ) { padding ->
        val profile = draft ?: return@Scaffold
        ProvidePreferenceTheme {
            LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
                item { ProfileFields(profile, vm::update) }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_profile_title)) },
            text = { Text(stringResource(R.string.delete_profile_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.delete(onDone)
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ProfileFields(profile: ProfileEntity, update: ((ProfileEntity) -> ProfileEntity) -> Unit) {
    val notSet = stringResource(R.string.not_set)

    PreferenceCategory(title = { Text(stringResource(R.string.category_general)) })
    TextPref(R.string.profile_name, profile.name, notSet) { v -> update { it.copy(name = v) } }

    PreferenceCategory(title = { Text(stringResource(R.string.category_alertmanager)) })
    UrlPref(R.string.internal_url, profile.alertmanagerInternalUrl, notSet) { v ->
        update { it.copy(alertmanagerInternalUrl = v) }
    }
    UrlPref(R.string.external_url, profile.alertmanagerExternalUrl, notSet) { v ->
        update { it.copy(alertmanagerExternalUrl = v) }
    }
    ListPreference(
        value = profile.alertmanagerAuth,
        onValueChange = { v -> update { it.copy(alertmanagerAuth = v) } },
        values = AuthType.entries,
        title = { Text(stringResource(R.string.auth_type)) },
        summary = { Text(authTypeLabel(profile.alertmanagerAuth)) },
        valueToText = { AnnotatedString(authTypeLabel(it)) },
    )
    when (profile.alertmanagerAuth) {
        AuthType.NONE -> Unit
        AuthType.BASIC -> {
            TextPref(R.string.username, profile.alertmanagerUsername, notSet) { v ->
                update { it.copy(alertmanagerUsername = v) }
            }
            SecretPref(R.string.password, profile.alertmanagerPassword, notSet) { v ->
                update { it.copy(alertmanagerPassword = v) }
            }
        }
        AuthType.BEARER -> SecretPref(R.string.bearer_token, profile.alertmanagerToken, notSet) { v ->
            update { it.copy(alertmanagerToken = v) }
        }
    }

    PreferenceCategory(title = { Text(stringResource(R.string.category_bridge)) })
    UrlPref(R.string.internal_url, profile.bridgeInternalUrl, notSet) { v -> update { it.copy(bridgeInternalUrl = v) } }
    UrlPref(R.string.external_url, profile.bridgeExternalUrl, notSet) { v -> update { it.copy(bridgeExternalUrl = v) } }
    SecretPref(R.string.bridge_api_token, profile.bridgeApiToken, notSet) { v -> update { it.copy(bridgeApiToken = v) } }
    if (profile.hasBridge && !profile.hasAlertmanager) {
        FooterPreference(summary = { Text(stringResource(R.string.bridge_only_footer)) })
    }

    PreferenceCategory(title = { Text(stringResource(R.string.category_connection)) })
    ListPreference(
        value = profile.connectionMode,
        onValueChange = { v -> update { it.copy(connectionMode = v) } },
        values = ConnectionMode.entries,
        title = { Text(stringResource(R.string.connection_mode)) },
        summary = { Text(connectionModeDescription(profile.connectionMode)) },
        valueToText = { AnnotatedString(connectionModeLabel(it)) },
    )

    PreferenceCategory(title = { Text(stringResource(R.string.category_heartbeat)) })
    ListPreference(
        value = profile.heartbeatGrace,
        onValueChange = { v -> update { it.copy(heartbeatGrace = v) } },
        values = (GraceChoices + profile.heartbeatGrace).distinct().sorted(),
        title = { Text(stringResource(R.string.heartbeat_grace)) },
        summary = { Text(pluralStringResource(R.plurals.heartbeat_grace_summary, profile.heartbeatGrace, profile.heartbeatGrace)) },
        valueToText = { AnnotatedString("× $it") },
    )
    FooterPreference(summary = { Text(stringResource(R.string.device_id_footer, profile.deviceId)) })
}

@Composable
private fun TextPref(title: Int, value: String, notSet: String, onChange: (String) -> Unit) {
    TextFieldPreference(
        value = value,
        onValueChange = onChange,
        title = { Text(stringResource(title)) },
        textToValue = { it },
        summary = { Text(value.ifBlank { notSet }) },
    )
}

@Composable
private fun UrlPref(title: Int, value: String, notSet: String, onChange: (String) -> Unit) {
    TextFieldPreference(
        value = value,
        onValueChange = onChange,
        title = { Text(stringResource(title)) },
        textToValue = { it.trim() },
        summary = { Text(value.ifBlank { notSet }) },
        textField = { v, onValueChange, onOk ->
            OutlinedTextField(
                value = v,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.url_placeholder)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                keyboardActions = KeyboardActions { onOk() },
            )
        },
    )
}

// The preference dialog hands over a TextFieldValue, which only the VisualTransformation-based
// text fields accept.
@Suppress("DEPRECATION")
@Composable
private fun SecretPref(title: Int, value: String, notSet: String, onChange: (String) -> Unit) {
    val setText = stringResource(R.string.secret_set)
    TextFieldPreference(
        value = value,
        onValueChange = onChange,
        title = { Text(stringResource(title)) },
        textToValue = { it },
        summary = { Text(if (value.isBlank()) notSet else setText) },
        textField = { v: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, onOk: () -> Unit ->
            OutlinedTextField(
                value = v,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                keyboardActions = KeyboardActions { onOk() },
            )
        },
    )
}

@Composable
fun connectionModeLabel(mode: ConnectionMode): String = stringResource(
    when (mode) {
        ConnectionMode.AUTO -> R.string.mode_auto
        ConnectionMode.WIFI_ONLY -> R.string.mode_wifi_only
        ConnectionMode.VPN_ONLY -> R.string.mode_vpn_only
        ConnectionMode.ALWAYS -> R.string.mode_always
    },
)

@Composable
private fun connectionModeDescription(mode: ConnectionMode): String = stringResource(
    when (mode) {
        ConnectionMode.AUTO -> R.string.mode_auto_summary
        ConnectionMode.WIFI_ONLY -> R.string.mode_wifi_only_summary
        ConnectionMode.VPN_ONLY -> R.string.mode_vpn_only_summary
        ConnectionMode.ALWAYS -> R.string.mode_always_summary
    },
)

@Composable
private fun authTypeLabel(type: AuthType): String = stringResource(
    when (type) {
        AuthType.NONE -> R.string.auth_none
        AuthType.BASIC -> R.string.auth_basic
        AuthType.BEARER -> R.string.auth_bearer
    },
)
