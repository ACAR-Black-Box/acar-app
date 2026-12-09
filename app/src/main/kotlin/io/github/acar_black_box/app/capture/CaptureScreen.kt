package io.github.acar_black_box.app.capture

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.acar_black_box.app.R
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * The only screen of the app: a camera viewfinder, like any camera app.
 *
 * @param permissions tells whether the camera and the microphone may be used, and asks for them.
 * @param clock measures the time elapsed while recording.
 * @param viewfinder draws the camera preview; it leaves the composition in [CaptureMode.Audio],
 *   which must release the camera.
 */
@Composable
fun CaptureScreen(
    permissions: PermissionSource,
    clock: TimeSource,
    viewfinder: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberCaptureState(permissions, clock)
    val status = state.permissionStatus
    LaunchedEffect(status) {
        if (status == PermissionStatus.Pending) permissions.requestCameraAndMicrophone()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { permissions.refresh() }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        when (status) {
            PermissionStatus.Pending -> Unit
            PermissionStatus.Denied -> PermissionsRationale(onOpenSettings = permissions::openSettings)
            PermissionStatus.Granted -> CaptureContent(state, viewfinder)
        }
    }
}

/** Viewfinder or black audio screen, with the camera controls laid over it. */
@Composable
private fun CaptureContent(state: CaptureState, viewfinder: @Composable (Modifier) -> Unit) {
    Box(Modifier.fillMaxSize()) {
        when (state.mode) {
            CaptureMode.Video -> viewfinder(Modifier.fillMaxSize())
            CaptureMode.Audio -> Icon(
                painter = painterResource(R.drawable.ic_mic),
                contentDescription = stringResource(R.string.audio_mode_indicator),
                tint = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.align(Alignment.Center).size(32.dp),
            )
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            if (state.isRecording) {
                LaunchedEffect(state) { state.runChronometer() }
                Chronometer(state.elapsed, Modifier.align(Alignment.TopCenter).padding(top = 16.dp))
            }
            // Entry point for the settings to come (#9); it opens nothing yet.
            IconButton(onClick = {}, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_settings),
                    contentDescription = stringResource(R.string.settings),
                    tint = Color.White,
                )
            }
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ModeSelector(selected = state.mode, enabled = state.canChangeMode, onSelect = state::selectMode)
                Spacer(Modifier.height(16.dp))
                RecordButton(isRecording = state.isRecording, onClick = state::toggleRecording)
            }
        }
    }
}

@Composable
private fun Chronometer(elapsed: Duration, modifier: Modifier = Modifier) {
    Text(
        text = formatElapsed(elapsed),
        color = Color.White,
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier
            .background(RecordRed, RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Red circle when idle, red square while recording, inside a white ring. */
@Composable
private fun RecordButton(isRecording: Boolean, onClick: () -> Unit) {
    val description = stringResource(if (isRecording) R.string.record_stop else R.string.record_start)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(76.dp)
            .border(4.dp, Color.White, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        val innerSize by animateDpAsState(if (isRecording) 30.dp else 60.dp, label = "record button size")
        val corner by animateDpAsState(if (isRecording) 6.dp else 30.dp, label = "record button corner")
        Box(Modifier.size(innerSize).background(RecordRed, RoundedCornerShape(corner)))
    }
}

private val RecordRed = Color(0xFFE53935)
private val SelectedModeYellow = Color(0xFFFFD54F)

@Composable
private fun ModeSelector(selected: CaptureMode, enabled: Boolean, onSelect: (CaptureMode) -> Unit) {
    Row(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CaptureMode.entries.forEach { mode ->
            val isSelected = mode == selected
            Text(
                text = stringResource(mode.labelRes),
                color = (if (isSelected) SelectedModeYellow else Color.White).copy(alpha = if (enabled) 1f else 0.4f),
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .selectable(selected = isSelected, enabled = enabled, role = Role.Tab, onClick = { onSelect(mode) })
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

private val CaptureMode.labelRes: Int
    get() = when (this) {
        CaptureMode.Video -> R.string.mode_video
        CaptureMode.Audio -> R.string.mode_audio
    }

@Composable
private fun PermissionsRationale(onOpenSettings: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.permissions_title),
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.permissions_rationale),
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onOpenSettings) {
            Text(stringResource(R.string.permissions_open_settings))
        }
    }
}
