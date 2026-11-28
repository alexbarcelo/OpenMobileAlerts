package io.github.alexbarcelo.openmobilealerts.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.alexbarcelo.openmobilealerts.AppContainer
import io.github.alexbarcelo.openmobilealerts.settings.AppSettings
import io.github.alexbarcelo.openmobilealerts.settings.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val settings: StateFlow<AppSettings> = container.settings.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(SettingsRepository.defaultDeviceName(), true, SettingsRepository.DEFAULT_RETENTION_DAYS),
    )

    fun setDeviceName(value: String) {
        viewModelScope.launch {
            container.settings.setDeviceName(value)
            // The bridge stores the device name; push it with the next registration.
            container.syncScheduler.syncNow()
        }
    }

    fun setRetention(days: Int) {
        viewModelScope.launch { container.settings.setHistoryRetentionDays(days) }
    }

    fun restartOnboarding() {
        viewModelScope.launch { container.settings.setOnboardingCompleted(false) }
    }
}
