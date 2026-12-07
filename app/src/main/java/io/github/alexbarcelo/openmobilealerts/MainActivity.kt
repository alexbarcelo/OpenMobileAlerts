package io.github.alexbarcelo.openmobilealerts

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import io.github.alexbarcelo.openmobilealerts.setup.SetupLink
import io.github.alexbarcelo.openmobilealerts.ui.AlertDetailRoute
import io.github.alexbarcelo.openmobilealerts.ui.OmaApp
import io.github.alexbarcelo.openmobilealerts.ui.theme.OmaTheme

class MainActivity : ComponentActivity() {
    /** Alert to open, set from a notification tap. */
    private val pendingAlert = mutableStateOf<AlertDetailRoute?>(null)

    /** `openmobilealerts://setup?...` link to open in a new profile, set from a deep link. */
    private val pendingSetupLink = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            OmaTheme {
                OmaApp(
                    pendingAlert = pendingAlert.value,
                    onPendingAlertHandled = { pendingAlert.value = null },
                    pendingSetupLink = pendingSetupLink.value,
                    onPendingSetupLinkHandled = { pendingSetupLink.value = null },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as OmaApplication).container.syncScheduler.syncNow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data
        if (intent?.action == Intent.ACTION_VIEW && data?.scheme == SetupLink.SCHEME) {
            // Only pre-fills the editor; nothing is saved without the user.
            pendingSetupLink.value = data.toString()
            return
        }
        val profileId = intent?.getStringExtra(EXTRA_PROFILE_ID) ?: return
        val fingerprint = intent.getStringExtra(EXTRA_FINGERPRINT) ?: return
        pendingAlert.value = AlertDetailRoute(profileId, fingerprint)
    }

    companion object {
        const val EXTRA_PROFILE_ID = "profileId"
        const val EXTRA_FINGERPRINT = "fingerprint"
    }
}
