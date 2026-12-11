package io.github.acar_black_box.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.acar_black_box.app.capture.CaptureScreen
import io.github.acar_black_box.app.capture.PermissionSource
import io.github.acar_black_box.app.capture.RecordingControl
import io.github.acar_black_box.app.capture.RecordingState
import io.github.acar_black_box.app.pairing.AppPairing
import io.github.acar_black_box.app.pairing.IncomingLinks
import io.github.acar_black_box.app.pairing.PairingFlow
import io.github.acar_black_box.app.pairing.PairingScreen
import io.github.acar_black_box.app.settings.SettingsScreen
import io.github.acar_black_box.app.upload.UploadStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Decides what the app shows: the pairing screen as long as it is not paired, then the permissions
 * explanation and the viewfinder, and the settings when the viewfinder's gear opens them.
 *
 * @param uploads what waits to be sent, and why: on the viewfinder and in the settings.
 * @param links Pairing links opened on the phone; one arriving once paired changes nothing.
 * @param viewfinder draws the camera preview: see [CaptureScreen].
 * @param qrScanner shows the camera and reports the text of each QR code it reads.
 */
@Composable
fun RootScreen(
    pairing: AppPairing,
    permissions: PermissionSource,
    recording: RecordingControl,
    uploads: StateFlow<UploadStatus>,
    links: IncomingLinks,
    viewfinder: @Composable (Modifier) -> Unit,
    qrScanner: @Composable (Modifier, onRead: (String) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val paired = pairing.pairing
    val uploadStatus by uploads.collectAsState()
    val isRecording = recording.state is RecordingState.Recording
    // A fresh flow each time the app becomes unpaired: it starts again from the pairing screen.
    val flow = remember(pairing, permissions, paired == null) { PairingFlow(pairing, permissions) }
    var showingSettings by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(paired == null) { if (paired == null) showingSettings = false }
    val snackbar = remember { SnackbarHostState() }
    val alreadyPaired = stringResource(R.string.pairing_already_paired)

    val currentlyPaired by rememberUpdatedState(paired != null)
    val currentlyRecording by rememberUpdatedState(isRecording)
    val currentFlow by rememberUpdatedState(flow)
    LaunchedEffect(links) {
        snapshotFlow { links.pending }.filterNotNull().collect {
            val link = links.take() ?: return@collect
            if (!currentlyPaired && !currentlyRecording) {
                currentFlow.read(link)
            } else {
                // Neither the Pairing nor the Recording changes; the link is not kept.
                launch { snackbar.showSnackbar(alreadyPaired) }
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        when {
            paired == null -> PairingScreen(flow, permissions, qrScanner, unpairedByServer = pairing.unpairedByServer)
            showingSettings -> SettingsScreen(
                pairing = paired,
                appPairing = pairing,
                isRecording = isRecording,
                uploads = uploadStatus,
                onBack = { showingSettings = false },
            )
            else -> CaptureScreen(
                permissions = permissions,
                recording = recording,
                uploads = uploadStatus,
                viewfinder = viewfinder,
                onOpenSettings = { showingSettings = true },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp))
    }
}
