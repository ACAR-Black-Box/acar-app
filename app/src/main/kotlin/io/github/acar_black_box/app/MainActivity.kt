package io.github.acar_black_box.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import io.github.acar_black_box.app.capture.CaptureScreen
import io.github.acar_black_box.app.capture.rememberSystemPermissionSource
import io.github.acar_black_box.app.recorder.ServiceViewfinder
import io.github.acar_black_box.app.recorder.rememberRecordingConnection

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The screen is always dark (viewfinder or black), whatever the system theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val recording = rememberRecordingConnection()
                CaptureScreen(
                    permissions = rememberSystemPermissionSource(),
                    recording = recording,
                    viewfinder = { modifier -> ServiceViewfinder(recording, modifier) },
                )
            }
        }
    }
}
