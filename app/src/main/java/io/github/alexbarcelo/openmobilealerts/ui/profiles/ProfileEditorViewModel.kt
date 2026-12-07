package io.github.alexbarcelo.openmobilealerts.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.alexbarcelo.openmobilealerts.AppContainer
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.setup.SetupLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Feedback after applying a setup link (QR code, pasted text or deep link). */
sealed interface SetupMessage {
    data object Applied : SetupMessage

    /** The link carried only the API token: the user must enter the bridge URL. */
    data object TokenOnly : SetupMessage

    data class Failed(val error: SetupLink.Error) : SetupMessage
}

/**
 * Edits one profile. A [setupLink] (from the `openmobilealerts://setup` deep link) pre-fills a new
 * profile; nothing is saved until the user saves.
 */
class ProfileEditorViewModel(
    private val container: AppContainer,
    profileId: String?,
    setupLink: String? = null,
) : ViewModel() {
    private val _draft = MutableStateFlow<ProfileEntity?>(if (profileId == null) ProfileEntity() else null)
    val draft: StateFlow<ProfileEntity?> = _draft.asStateFlow()

    private val _setupMessage = MutableStateFlow<SetupMessage?>(null)
    val setupMessage: StateFlow<SetupMessage?> = _setupMessage.asStateFlow()

    val isNew: Boolean = profileId == null

    init {
        if (profileId != null) {
            viewModelScope.launch { _draft.value = container.profiles.get(profileId) ?: ProfileEntity() }
        }
        setupLink?.let(::applySetupLink)
    }

    /** Fills the bridge fields from a setup link; reports the outcome through [setupMessage]. */
    fun applySetupLink(text: String) {
        _setupMessage.value = when (val result = SetupLink.parse(text)) {
            is SetupLink.Result.Invalid -> SetupMessage.Failed(result.error)
            is SetupLink.Result.Ok -> {
                update(result.link::applyTo)
                val hasBridgeUrl = _draft.value?.hasBridge ?: result.link.hasUrl
                if (hasBridgeUrl) SetupMessage.Applied else SetupMessage.TokenOnly
            }
        }
    }

    fun consumeSetupMessage() {
        _setupMessage.value = null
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
