package io.github.alexbarcelo.openmobilealerts.ui.status

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.alexbarcelo.openmobilealerts.AppContainer
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileWithState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

/** Shared by the status, profiles and onboarding screens. */
class StatusViewModel(private val container: AppContainer) : ViewModel() {
    val profiles: StateFlow<List<ProfileWithState>> = container.profiles.observeWithState()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)

    /** Last action error, shown once by the UI. */
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _distributors = MutableStateFlow(DistributorState())
    val distributors: StateFlow<DistributorState> = _distributors.asStateFlow()

    init {
        refreshDistributors()
    }

    fun refreshDistributors() {
        _distributors.value = DistributorState(
            installed = container.registration.installedDistributors(),
            current = container.registration.currentDistributor(),
        )
    }

    fun selectDistributor(packageName: String) {
        container.registration.selectDistributor(packageName)
        refreshDistributors()
        sync()
    }

    fun sync() {
        viewModelScope.launch {
            _busy.value = true
            try {
                container.syncEngine.syncAll()
            } finally {
                _busy.value = false
            }
        }
    }

    fun sendTest(profile: ProfileEntity) {
        viewModelScope.launch {
            _busy.value = true
            try {
                container.registration.sendTestPush(profile)
            } catch (e: IOException) {
                _message.value = e.message ?: e.javaClass.simpleName
            } finally {
                _busy.value = false
            }
        }
    }

    /** Runs the bridge check now; its heartbeat arrives (or not) in the background. */
    fun checkNow(profile: ProfileEntity) {
        viewModelScope.launch {
            _busy.value = true
            try {
                container.syncEngine.checkNow(profile.id)
            } finally {
                _busy.value = false
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

data class DistributorState(val installed: List<String> = emptyList(), val current: String? = null)
