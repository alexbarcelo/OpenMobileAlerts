package io.github.alexbarcelo.openmobilealerts.ui.alerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.alexbarcelo.openmobilealerts.AppContainer
import io.github.alexbarcelo.openmobilealerts.alerts.AlertEntity
import io.github.alexbarcelo.openmobilealerts.alerts.AlertLinks
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.api.AlertmanagerClient
import io.github.alexbarcelo.openmobilealerts.connection.Target
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Duration
import java.time.Instant

sealed interface SilenceResult {
    data class Created(val id: String) : SilenceResult

    data class Failed(val reason: String) : SilenceResult
}

class AlertDetailViewModel(
    private val container: AppContainer,
    private val profileId: String,
    private val fingerprint: String,
) : ViewModel() {
    val alert: StateFlow<AlertEntity?> = container.alerts.observe(profileId, fingerprint)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _profile = MutableStateFlow<ProfileEntity?>(null)
    val profile: StateFlow<ProfileEntity?> = _profile.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _result = MutableStateFlow<SilenceResult?>(null)
    val result: StateFlow<SilenceResult?> = _result.asStateFlow()

    init {
        viewModelScope.launch { _profile.value = container.profiles.get(profileId) }
    }

    /** Alertmanager UI link for [alert], or null without an Alertmanager URL. */
    fun alertmanagerLink(alert: AlertEntity): String? {
        val profile = _profile.value ?: return null
        val base = container.resolver.browserBaseUrl(profile, Target.ALERTMANAGER) ?: return null
        return AlertLinks.alertmanager(base, alert.labels)
    }

    fun consumeResult() {
        _result.value = null
    }

    /** Silences this alert with matchers equal to its labels. */
    fun silence(duration: Duration, comment: String) {
        val profile = _profile.value ?: return
        val local = alert.value ?: return
        viewModelScope.launch {
            _busy.value = true
            _result.value = try {
                val auth = AlertmanagerClient.authFor(profile)
                val id = container.resolver.withBaseUrl(profile, Target.ALERTMANAGER) { base ->
                    // Pushed labels may be partial; prefer the complete set from Alertmanager.
                    val labels = if (local.labelsComplete) {
                        local.labels
                    } else {
                        container.alertmanager.activeAlerts(base, auth)
                            .firstOrNull { it.fingerprint == fingerprint }?.labels ?: local.labels
                    }
                    val now = Instant.now()
                    container.alertmanager.createSilence(
                        base,
                        auth,
                        AlertmanagerClient.PostableSilence(
                            matchers = labels.map { (k, v) -> AlertmanagerClient.Matcher(k, v) },
                            startsAt = now.toString(),
                            endsAt = now.plus(duration).toString(),
                            createdBy = container.settings.current().deviceName,
                            comment = comment,
                        ),
                    )
                }
                SilenceResult.Created(id)
            } catch (e: IOException) {
                SilenceResult.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                _busy.value = false
            }
        }
    }
}
