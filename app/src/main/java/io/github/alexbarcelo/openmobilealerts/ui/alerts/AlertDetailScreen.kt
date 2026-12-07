package io.github.alexbarcelo.openmobilealerts.ui.alerts

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.alerts.AlertLinks
import io.github.alexbarcelo.openmobilealerts.protocol.AlertStatus
import io.github.alexbarcelo.openmobilealerts.ui.containerViewModel
import io.github.alexbarcelo.openmobilealerts.ui.relativeTime
import io.github.alexbarcelo.openmobilealerts.ui.theme.severityColor
import java.text.DateFormat
import java.time.Duration
import java.util.Date

private val SilenceDurations = listOf(
    Duration.ofHours(1),
    Duration.ofHours(4),
    Duration.ofHours(12),
    Duration.ofDays(1),
    Duration.ofDays(3),
    Duration.ofDays(7),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AlertDetailScreen(profileId: String, fingerprint: String, onBack: () -> Unit) {
    val vm = containerViewModel(key = "$profileId/$fingerprint") { AlertDetailViewModel(it, profileId, fingerprint) }
    val alert by vm.alert.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showSilence by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current

    val createdText = stringResource(R.string.silence_created)
    val failedText = stringResource(R.string.silence_failed)
    LaunchedEffect(result) {
        when (val r = result) {
            is SilenceResult.Created -> snackbar.showSnackbar("$createdText (${r.id})")
            is SilenceResult.Failed -> snackbar.showSnackbar("$failedText: ${r.reason}")
            null -> return@LaunchedEffect
        }
        vm.consumeResult()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(alert?.name ?: stringResource(R.string.alert_detail)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val a = alert
        if (a == null) {
            Text(
                stringResource(R.string.alert_not_found),
                modifier = Modifier.padding(padding).padding(16.dp),
            )
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    overlineContent = { Text(profile?.name.orEmpty()) },
                    supportingContent = a.summary?.let { { Text(it) } },
                ) {
                        Text(
                            stringResource(
                                if (a.status == AlertStatus.FIRING) R.string.status_firing else R.string.status_resolved,
                            ),
                            color = if (a.status == AlertStatus.FIRING) {
                                severityColor(a.severity)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                ListItem(
                    supportingContent = { Text(formatTime(a.startsAt)) },
                    // Past a week the "relative" span is just a date again, repeating the line above.
                    trailingContent = if (System.currentTimeMillis() - a.startsAt < DateUtils.WEEK_IN_MILLIS) {
                        { Text(relativeTime(a.startsAt)) }
                    } else {
                        null
                    },
                ) { Text(stringResource(R.string.started_at)) }
                if (a.status == AlertStatus.RESOLVED) {
                    ListItem(
                        supportingContent = { Text(formatTime(a.updatedAt)) },
                    ) { Text(stringResource(R.string.resolved_at)) }
                }
            }

            Text(stringResource(R.string.labels), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                a.labels.toSortedMap().forEach { (k, v) ->
                    AssistChip(onClick = {}, label = { Text("$k=$v") })
                }
            }
            if (!a.labelsComplete) {
                Text(
                    stringResource(R.string.labels_partial),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (a.annotations.isNotEmpty()) {
                Text(stringResource(R.string.annotations), style = MaterialTheme.typography.titleSmall)
                Card(modifier = Modifier.fillMaxWidth()) {
                    a.annotations.toSortedMap().forEach { (k, v) ->
                        if (AlertLinks.isWebUrl(v)) {
                            ListItem(
                                modifier = Modifier.clickable { openInBrowser(context, v.trim()) },
                                supportingContent = {
                                    Text(
                                        v,
                                        color = MaterialTheme.colorScheme.primary,
                                        textDecoration = TextDecoration.Underline,
                                    )
                                },
                            ) { Text(k) }
                        } else {
                            ListItem(supportingContent = { Text(v) }) { Text(k) }
                        }
                    }
                }
            }

            val amLink = profile?.let { vm.alertmanagerLink(a) }
            if (amLink != null || a.generatorUrl != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    amLink?.let { link ->
                        OutlinedButton(onClick = { openInBrowser(context, link) }) {
                            Text(stringResource(R.string.open_in_alertmanager))
                        }
                    }
                    a.generatorUrl?.let { link ->
                        OutlinedButton(onClick = { openInBrowser(context, link) }) {
                            Text(stringResource(R.string.open_source))
                        }
                    }
                }
            }

            Text(
                stringResource(R.string.fingerprint_value, a.fingerprint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (a.status == AlertStatus.FIRING && profile?.hasAlertmanager == true) {
                Button(onClick = { showSilence = true }, enabled = !busy) {
                    Text(stringResource(R.string.silence_action))
                }
            }
        }
    }

    if (showSilence) {
        SilenceDialog(
            onDismiss = { showSilence = false },
            onConfirm = { duration, comment ->
                showSilence = false
                vm.silence(duration, comment)
            },
        )
    }
}

@Composable
private fun SilenceDialog(onDismiss: () -> Unit, onConfirm: (Duration, String) -> Unit) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val defaultComment = stringResource(R.string.silence_default_comment)
    var comment by rememberSaveable { mutableStateOf(defaultComment) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.silence_title)) },
        text = {
            Column {
                SilenceDurations.forEachIndexed { index, duration ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = index == selected, onClick = { selected = index }, role = Role.RadioButton)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = index == selected, onClick = null)
                        Text(durationLabel(duration), modifier = Modifier.padding(start = 12.dp))
                    }
                }
                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it },
                    label = { Text(stringResource(R.string.silence_comment)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(SilenceDurations[selected], comment) }) {
                Text(stringResource(R.string.silence_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun durationLabel(duration: Duration): String {
    val days = duration.toDays().toInt()
    return if (days >= 1) {
        pluralStringResource(R.plurals.duration_days, days, days)
    } else {
        val hours = duration.toHours().toInt()
        pluralStringResource(R.plurals.duration_hours, hours, hours)
    }
}

/** Opens [url] in the external browser; ignored if no app can open it. */
private fun openInBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.no_browser, Toast.LENGTH_SHORT).show()
    }
}

private fun formatTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))
