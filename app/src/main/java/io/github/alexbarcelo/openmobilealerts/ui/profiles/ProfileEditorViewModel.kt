package io.github.alexbarcelo.openmobilealerts.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.alexbarcelo.openmobilealerts.AppContainer
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ProfileEditorViewModel(
    private val container: AppContainer,
    profileId: String?,
) : ViewModel() {
    private val _draft = MutableStateFlow<ProfileEntity?>(if (profileId == null) ProfileEntity() else null)
    val draft: StateFlow<ProfileEntity?> = _draft.asStateFlow()

    val isNew: Boolean = profileId == null

    init {
        if (profileId != null) {
            viewModelScope.launch { _draft.value = container.profiles.get(profileId) ?: ProfileEntity() }
        }
    }

    fun update(transform: (ProfileEntity) -> ProfileEntity) {
        _draft.value = _draft.value?.let(transform)
    }

    fun canSave(profile: ProfileEntity): Boolean = profile.name.isNotBlank() && (profile.hasAlertmanager || profile.hasBridge)

    fun save(onDone: () -> Unit) {
        val profile = _draft.value ?: return
        if (!canSave(profile)) return
        container.appScope.launch { container.saveProfile(profile.normalized()) }
        onDone()
    }

    fun delete(onDone: () -> Unit) {
        val profile = _draft.value ?: return
        container.appScope.launch { container.deleteProfile(profile) }
        onDone()
    }

    private fun ProfileEntity.normalized() = copy(
        name = name.trim(),
        alertmanagerInternalUrl = alertmanagerInternalUrl.trim(),
        alertmanagerExternalUrl = alertmanagerExternalUrl.trim(),
        bridgeInternalUrl = bridgeInternalUrl.trim(),
        bridgeExternalUrl = bridgeExternalUrl.trim(),
        bridgeApiToken = bridgeApiToken.trim(),
        alertmanagerToken = alertmanagerToken.trim(),
    )
}
