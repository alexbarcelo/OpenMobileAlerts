package io.github.alexbarcelo.openmobilealerts.ui

import kotlinx.serialization.Serializable

@Serializable
data object AlertsRoute

@Serializable
data object StatusRoute

@Serializable
data object ProfilesRoute

@Serializable
data object SettingsRoute

@Serializable
data object OnboardingRoute

@Serializable
data class AlertDetailRoute(val profileId: String, val fingerprint: String)

/** [profileId] null creates a new profile, pre-filled from [setupLink] if given. */
@Serializable
data class ProfileEditorRoute(val profileId: String? = null, val setupLink: String? = null)
