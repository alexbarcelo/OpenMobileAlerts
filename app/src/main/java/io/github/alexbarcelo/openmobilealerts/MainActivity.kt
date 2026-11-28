package io.github.alexbarcelo.openmobilealerts

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import io.github.alexbarcelo.openmobilealerts.ui.AlertDetailRoute
import io.github.alexbarcelo.openmobilealerts.ui.OmaApp
import io.github.alexbarcelo.openmobilealerts.ui.theme.OmaTheme

class MainActivity : ComponentActivity() {
    /** Alert to open, set from a notification tap. */
    private val pendingAlert = mutableStateOf<AlertDetailRoute?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            OmaTheme {
                OmaApp(
                    pendingAlert = pendingAlert.value,
                    onPendingAlertHandled = { pendingAlert.value = null },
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
        val profileId = intent?.getStringExtra(EXTRA_PROFILE_ID) ?: return
        val fingerprint = intent.getStringExtra(EXTRA_FINGERPRINT) ?: return
        pendingAlert.value = AlertDetailRoute(profileId, fingerprint)
    }

    companion object {
        const val EXTRA_PROFILE_ID = "profileId"
        const val EXTRA_FINGERPRINT = "fingerprint"
    }
}
