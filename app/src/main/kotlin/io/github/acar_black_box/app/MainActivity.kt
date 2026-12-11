package io.github.acar_black_box.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import io.github.acar_black_box.app.capture.rememberSystemPermissionSource
import io.github.acar_black_box.app.pairing.AppPairing
import io.github.acar_black_box.app.pairing.CameraQrScanner
import io.github.acar_black_box.app.pairing.IncomingLinks
import io.github.acar_black_box.app.recorder.ServiceViewfinder
import io.github.acar_black_box.app.recorder.rememberRecordingConnection

class MainActivity : ComponentActivity() {
    private val links = IncomingLinks()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The screen is always dark (viewfinder or black), whatever the system theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        // Recreated, the activity gets its first intent again: its link was already handled.
        if (savedInstanceState == null) receive(intent)
        val pairing = AppPairing.of(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val recording = rememberRecordingConnection(bound = pairing.pairing != null)
                RootScreen(
                    pairing = pairing,
                    permissions = rememberSystemPermissionSource(),
                    recording = recording,
                    links = links,
                    viewfinder = { modifier -> ServiceViewfinder(recording, modifier) },
                    qrScanner = { modifier, onRead -> CameraQrScanner(modifier, onRead) },
                )
            }
        }
    }

    /** A Pairing link opened while the app was already running: see the launch mode in the manifest. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        // Reopened from recent apps, the activity gets the intent that first launched it, link included.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let(links::receive)
    }
}
