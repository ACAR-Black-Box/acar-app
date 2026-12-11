package io.github.acar_black_box.app.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.acar_black_box.app.R
import io.github.acar_black_box.app.capture.PermissionSource
import kotlinx.coroutines.launch

/** Where to learn how to install a server, for whoever has none yet. */
const val SERVER_TUTORIAL_URL = "https://github.com/ACAR-Black-Box/acar-server"

/**
 * Shown as long as the app is not paired: scan the server's QR code, or open its Pairing link,
 * then confirm. Unlike the viewfinder, this screen names the server openly (ADR 0001).
 *
 * @param qrScanner shows the camera and reports the text of each QR code it reads.
 * @param unpairedByServer the server ended the last Pairing by revoking this phone (ADR 0004).
 */
@Composable
fun PairingScreen(
    flow: PairingFlow,
    permissions: PermissionSource,
    qrScanner: @Composable (Modifier, onRead: (String) -> Unit) -> Unit,
    unpairedByServer: Boolean,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(permissions.camera) { flow.onCameraChanged() }
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxSize().background(Color.Black)) {
        when (val step = flow.step) {
            is PairingStep.Start -> Start(flow, step.problem, unpairedByServer)
            PairingStep.Scanning -> Scanning(qrScanner, onRead = flow::read, onCancel = flow::cancel)
            is PairingStep.Confirming -> Confirming(
                address = step.link.address,
                onConfirm = { scope.launch { flow.confirm() } },
                onCancel = flow::cancel,
            )
            is PairingStep.Sending -> Sending()
            is PairingStep.Failed -> Failed(
                address = step.attempt.link.address,
                result = step.result,
                onRetry = { scope.launch { flow.retry() } },
                onScanAgain = flow::scan,
                onCancel = flow::cancel,
            )
        }
    }
}

@Composable
private fun Start(flow: PairingFlow, problem: ScanProblem?, unpairedByServer: Boolean) {
    val uriHandler = LocalUriHandler.current
    Page {
        if (unpairedByServer) Body(stringResource(R.string.pairing_unpaired_by_server))
        Title(stringResource(R.string.pairing_title))
        Body(stringResource(R.string.pairing_explanation))
        val message = when {
            problem == ScanProblem.NotAcar -> R.string.pairing_error_not_acar
            problem == ScanProblem.UnknownVersion -> R.string.pairing_error_unknown_version
            flow.cameraRefused -> R.string.pairing_camera_refused
            else -> null
        }
        message?.let { Body(stringResource(it)) }
        Button(onClick = flow::scan) {
            Text(stringResource(if (flow.cameraRefusedForGood) R.string.permissions_open_settings else R.string.pairing_scan))
        }
        TextButton(onClick = { uriHandler.openUri(SERVER_TUTORIAL_URL) }) {
            Text(stringResource(R.string.pairing_tutorial))
        }
    }
}

@Composable
private fun Scanning(
    qrScanner: @Composable (Modifier, onRead: (String) -> Unit) -> Unit,
    onRead: (String) -> Unit,
    onCancel: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        qrScanner(Modifier.fillMaxSize(), onRead)
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.pairing_scan_hint),
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.background(Color.Black.copy(alpha = 0.7f)).padding(8.dp),
            )
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.cancel), color = Color.White)
            }
        }
    }
}

@Composable
private fun Confirming(address: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Page {
        Title(stringResource(R.string.pairing_confirm_title))
        Address(address)
        Body(stringResource(R.string.pairing_confirm_explanation))
        Button(onClick = onConfirm) { Text(stringResource(R.string.pairing_confirm)) }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel), color = Color.White) }
    }
}

@Composable
private fun Sending() {
    Page {
        CircularProgressIndicator()
        Body(stringResource(R.string.pairing_in_progress))
    }
}

@Composable
private fun Failed(
    address: String,
    result: PairingResult,
    onRetry: () -> Unit,
    onScanAgain: () -> Unit,
    onCancel: () -> Unit,
) {
    Page {
        when (result) {
            PairingResult.Invalid -> {
                Body(stringResource(R.string.pairing_error_invalid))
                Button(onClick = onScanAgain) { Text(stringResource(R.string.pairing_scan_again)) }
            }
            PairingResult.Unreachable -> {
                // Not paired yet: the full address helps spot a wrong one (localhost, a home network IP on 4G).
                Body(stringResource(R.string.pairing_error_unreachable, address))
                Button(onClick = onRetry) { Text(stringResource(R.string.pairing_retry)) }
            }
            is PairingResult.Refused -> {
                Body(stringResource(R.string.pairing_error_refused, result.code))
                Button(onClick = onRetry) { Text(stringResource(R.string.pairing_retry)) }
            }
            is PairingResult.Paired -> Unit
        }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel), color = Color.White) }
    }
}

/** Centred on the screen, scrolling when the text is too long for it. */
@Composable
internal fun Page(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).fillMaxWidth().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            content()
        }
    }
}

@Composable
internal fun Title(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center)
}

@Composable
internal fun Body(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Address(address: String) {
    Text(
        text = address,
        style = MaterialTheme.typography.titleMedium,
        fontFamily = FontFamily.Monospace,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}
