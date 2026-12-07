package io.github.alexbarcelo.openmobilealerts.ui.profiles

import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.alexbarcelo.openmobilealerts.R
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.github.alexbarcelo.openmobilealerts.alerts.AuthType
import io.github.alexbarcelo.openmobilealerts.alerts.CheckInterval
import io.github.alexbarcelo.openmobilealerts.alerts.ConnectionMode
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.setup.SetupLink
import io.github.alexbarcelo.openmobilealerts.ui.checkIntervalLabel
import io.github.alexbarcelo.openmobilealerts.ui.containerViewModel
import me.zhanghai.compose.preference.FooterPreference
import me.zhanghai.compose.preference.ListPreference
import me.zhanghai.compose.preference.Preference
import me.zhanghai.compose.preference.PreferenceCategory
import me.zhanghai.compose.preference.ProvidePreferenceTheme
import me.zhanghai.compose.preference.TextFieldPreference

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileEditorScreen(profileId: String?, setupLink: String?, onDone: () -> Unit) {
    val vm = containerViewModel(key = "editor/${profileId ?: "new"}/${setupLink.orEmpty()}") {
        ProfileEditorViewModel(it, profileId, setupLink)
    }
    val draft by vm.draft.collectAsStateWithLifecycle()
    val setupMessage by vm.setupMessage.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var showPaste by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val messageText = setupMessage?.let { setupMessageText(it) }
    LaunchedEffect(setupMessage) {
        if (messageText != null) {
            snackbar.showSnackbar(messageText)
            vm.consumeSetupMessage()
        }
    }
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(vm::applySetupLink)
    }
    val scanPrompt = stringResource(R.string.scan_setup_prompt)
    val scan = {
        scanLauncher.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(scanPrompt)
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                // Terminals with a dark background show the QR inverted: try both.
                .addExtra(Intents.Scan.SCAN_TYPE, Intents.Scan.MIXED_SCAN),
        )
    }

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
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val profile = draft ?: return@Scaffold
        ProvidePreferenceTheme {
            LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
                item { ProfileFields(profile, vm::update, onScan = scan, onPaste = { showPaste = true }) }
            }
        }
    }

    if (showPaste) {
        PasteSetupLinkDialog(
            onDismiss = { showPaste = false },
            onConfirm = {
                showPaste = false
                vm.applySetupLink(it)
            },
        )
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
private fun ProfileFields(
    profile: ProfileEntity,
    update: ((ProfileEntity) -> ProfileEntity) -> Unit,
    onScan: () -> Unit,
    onPaste: () -> Unit,
) {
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
    Preference(
        title = { Text(stringResource(R.string.scan_setup_qr)) },
        summary = { Text(stringResource(R.string.scan_setup_qr_summary)) },
        onClick = onScan,
    )
    Preference(
        title = { Text(stringResource(R.string.paste_setup_link)) },
        onClick = onPaste,
    )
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
    FooterPreference(summary = { Text(stringResource(R.string.connection_mode_footer)) })

    PreferenceCategory(title = { Text(stringResource(R.string.category_monitoring)) })
    ListPreference(
        value = profile.bridgeCheckInterval,
        onValueChange = { v -> update { it.copy(bridgeCheckInterval = v) } },
        values = CheckInterval.entries,
        title = { Text(stringResource(R.string.check_interval)) },
        summary = { Text(stringResource(R.string.check_interval_summary, checkIntervalLabel(profile.bridgeCheckInterval))) },
        valueToText = { AnnotatedString(checkIntervalLabel(it)) },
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
private fun PasteSetupLinkDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.paste_setup_link)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.setup_link_placeholder)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun setupMessageText(message: SetupMessage): String = when (message) {
    SetupMessage.Applied -> stringResource(R.string.setup_applied)
    SetupMessage.TokenOnly -> stringResource(R.string.setup_token_only)
    is SetupMessage.Failed -> stringResource(
        when (message.error) {
            SetupLink.Error.NOT_A_SETUP_LINK -> R.string.setup_error_not_link
            SetupLink.Error.UNSUPPORTED_VERSION -> R.string.setup_error_version
            SetupLink.Error.MISSING_TOKEN -> R.string.setup_error_token
            SetupLink.Error.BAD_URL -> R.string.setup_error_url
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
