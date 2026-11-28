package io.github.alexbarcelo.openmobilealerts.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.alexbarcelo.openmobilealerts.BuildConfigInfo
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.settings.SettingsRepository
import io.github.alexbarcelo.openmobilealerts.ui.containerViewModel
import io.github.alexbarcelo.openmobilealerts.ui.status.DISTRIBUTORS_URL
import io.github.alexbarcelo.openmobilealerts.ui.status.StatusViewModel
import io.github.alexbarcelo.openmobilealerts.ui.status.appLabel
import me.zhanghai.compose.preference.ListPreference
import me.zhanghai.compose.preference.Preference
import me.zhanghai.compose.preference.PreferenceCategory
import me.zhanghai.compose.preference.ProvidePreferenceTheme
import me.zhanghai.compose.preference.TextFieldPreference

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val vm = containerViewModel { SettingsViewModel(it) }
    val statusVm = containerViewModel { StatusViewModel(it) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val distributors by statusVm.distributors.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    LifecycleResumeEffect(Unit) {
        statusVm.refreshDistributors()
        onPauseOrDispose {}
    }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_settings)) }) }) { padding ->
        ProvidePreferenceTheme {
            LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
                item { PreferenceCategory(title = { Text(stringResource(R.string.category_device)) }) }
                item {
                    TextFieldPreference(
                        value = settings.deviceName,
                        onValueChange = vm::setDeviceName,
                        title = { Text(stringResource(R.string.device_name)) },
                        textToValue = { it.trim().takeIf(String::isNotEmpty) },
                        summary = { Text(settings.deviceName) },
                    )
                }
                item {
                    if (distributors.installed.isEmpty()) {
                        Preference(
                            title = { Text(stringResource(R.string.distributor)) },
                            summary = { Text(stringResource(R.string.no_distributor_installed)) },
                            onClick = { uriHandler.openUri(DISTRIBUTORS_URL) },
                        )
                    } else {
                        val current = distributors.current
                        ListPreference(
                            value = current ?: "",
                            onValueChange = statusVm::selectDistributor,
                            values = distributors.installed,
                            title = { Text(stringResource(R.string.distributor)) },
                            summary = {
                                Text(current?.let { appLabel(context, it) } ?: stringResource(R.string.not_set))
                            },
                            valueToText = { AnnotatedString(appLabel(context, it)) },
                        )
                    }
                }

                item { PreferenceCategory(title = { Text(stringResource(R.string.category_notifications)) }) }
                item {
                    Preference(
                        title = { Text(stringResource(R.string.notification_settings)) },
                        summary = { Text(stringResource(R.string.notification_settings_summary)) },
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                            )
                        },
                    )
                }
                item {
                    ListPreference(
                        value = settings.historyRetentionDays,
                        onValueChange = vm::setRetention,
                        values = (SettingsRepository.RETENTION_CHOICES + settings.historyRetentionDays).distinct().sorted(),
                        title = { Text(stringResource(R.string.history_retention)) },
                        summary = {
                            Text(pluralStringResource(R.plurals.duration_days, settings.historyRetentionDays, settings.historyRetentionDays))
                        },
                        valueToText = { AnnotatedString(pluralStringResource(R.plurals.duration_days, it, it)) },
                    )
                }
                item {
                    Preference(
                        title = { Text(stringResource(R.string.run_setup_again)) },
                        onClick = vm::restartOnboarding,
                    )
                }

                item { PreferenceCategory(title = { Text(stringResource(R.string.category_about)) }) }
                item {
                    Preference(
                        title = { Text(stringResource(R.string.app_name)) },
                        summary = { Text(stringResource(R.string.version_value, BuildConfigInfo.versionName(context))) },
                    )
                }
                item {
                    Preference(
                        title = { Text(stringResource(R.string.source_code)) },
                        summary = { Text(stringResource(R.string.license_summary)) },
                        onClick = { uriHandler.openUri(SOURCE_URL) },
                    )
                }
            }
        }
    }
}

private const val SOURCE_URL = "https://github.com/alexbarcelo/openmobilealerts"
