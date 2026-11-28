package io.github.alexbarcelo.openmobilealerts.ui.alerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.alexbarcelo.openmobilealerts.AppContainer
import io.github.alexbarcelo.openmobilealerts.alerts.AlertEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.protocol.AlertStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AlertsUiState(
    val profiles: List<ProfileEntity> = emptyList(),
    val selectedProfileId: String? = null,
    val firing: List<AlertEntity> = emptyList(),
    val resolved: List<AlertEntity> = emptyList(),
    val refreshing: Boolean = false,
    val lastError: String? = null,
)

class AlertsViewModel(private val container: AppContainer) : ViewModel() {
    private val selected = MutableStateFlow<String?>(null)
    private val refreshing = MutableStateFlow(false)
    private val error = MutableStateFlow<String?>(null)

    val state: StateFlow<AlertsUiState> = combine(
        container.profiles.observeProfiles(),
        container.alerts.observeAll(),
        selected,
        refreshing,
        error,
    ) { profiles, alerts, selectedId, isRefreshing, lastError ->
        val validSelection = selectedId?.takeIf { id -> profiles.any { it.id == id } }
        val visible = alerts.filter { validSelection == null || it.profileId == validSelection }
        AlertsUiState(
            profiles = profiles,
            selectedProfileId = validSelection,
            firing = visible.filter { it.status == AlertStatus.FIRING }
                .sortedWith(compareBy<AlertEntity> { severityRank(it.severity) }.thenByDescending { it.startsAt }),
            resolved = visible.filter { it.status == AlertStatus.RESOLVED }.sortedByDescending { it.updatedAt },
            refreshing = isRefreshing,
            lastError = lastError,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AlertsUiState())

    fun select(profileId: String?) {
        selected.value = profileId
    }

    fun refresh() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            try {
                val outcomes = container.syncEngine.syncAll()
                error.value = outcomes.firstNotNullOfOrNull { it.error }
            } finally {
                refreshing.value = false
            }
        }
    }

    fun dismissError() {
        error.value = null
    }

    private fun severityRank(severity: String?): Int = when (severity?.lowercase()) {
        "critical" -> 0
        "warning" -> 1
        else -> 2
    }
}
