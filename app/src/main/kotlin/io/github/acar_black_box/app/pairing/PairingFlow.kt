package io.github.acar_black_box.app.pairing

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.acar_black_box.app.capture.CameraStatus
import io.github.acar_black_box.app.capture.PermissionSource

/** Where the user is on the way to a Pairing. */
sealed interface PairingStep {
    /** The pairing screen, with what went wrong last, if anything. */
    data class Start(val problem: ScanProblem? = null) : PairingStep

    /** The camera looks for a QR code. */
    data object Scanning : PairingStep

    /** The user reads the server's full address before anything is sent. */
    data class Confirming(val link: PairingLink) : PairingStep

    /** The request is on its way to the server. */
    data class Sending(val attempt: PairingAttempt) : PairingStep

    /** The server said no, or could not be reached; [attempt] can be sent again as it is. */
    data class Failed(val attempt: PairingAttempt, val result: PairingResult) : PairingStep
}

/** Why a scanned or opened text leads nowhere. */
enum class ScanProblem { NotAcar, UnknownVersion }

/**
 * The pairing screen's state: scan or link, confirmation, request, errors. Once the server agrees,
 * [pairing] holds the Pairing and the root screen moves on.
 */
@Stable
class PairingFlow(
    private val pairing: AppPairing,
    private val permissions: PermissionSource,
) {
    var step: PairingStep by mutableStateOf(PairingStep.Start())
        private set

    /** The user pressed "Scan" and waits for Android's answer about the camera. */
    private var waitingForCamera = false

    val cameraRefused: Boolean
        get() = permissions.camera == CameraStatus.Refused || permissions.camera == CameraStatus.RefusedForGood

    /** Android no longer asks for the camera: only its settings can grant it. */
    val cameraRefusedForGood: Boolean get() = permissions.camera == CameraStatus.RefusedForGood

    /** Whether a request to the server is on its way; nothing else may start meanwhile. */
    val isSending: Boolean get() = step is PairingStep.Sending

    fun scan() {
        when (permissions.camera) {
            CameraStatus.Granted -> step = PairingStep.Scanning
            CameraStatus.RefusedForGood -> permissions.openSettings()
            CameraStatus.NotAsked, CameraStatus.Refused -> {
                waitingForCamera = true
                permissions.requestCamera()
            }
        }
    }

    /** Called when Android's answer about the camera may have arrived. */
    fun onCameraChanged() {
        if (waitingForCamera && permissions.camera == CameraStatus.Granted) {
            waitingForCamera = false
            step = PairingStep.Scanning
        }
    }

    /** A QR code was read, or a link opened: in both cases, the user confirms first. */
    fun read(text: String) {
        if (isSending) return
        step = when (val reading = readPairingLink(text)) {
            is PairingLinkReading.Valid -> PairingStep.Confirming(reading.link)
            PairingLinkReading.NotAcar -> PairingStep.Start(ScanProblem.NotAcar)
            PairingLinkReading.UnknownVersion -> PairingStep.Start(ScanProblem.UnknownVersion)
        }
    }

    fun cancel() {
        if (isSending) return
        step = PairingStep.Start()
    }

    /** From the confirmation: draws the Upload token and sends the request. */
    suspend fun confirm() {
        val confirming = step as? PairingStep.Confirming ?: return
        send(PairingAttempt(confirming.link))
    }

    /** Sends exactly the same request again. */
    suspend fun retry() {
        val failed = step as? PairingStep.Failed ?: return
        send(failed.attempt)
    }

    private suspend fun send(attempt: PairingAttempt) {
        step = PairingStep.Sending(attempt)
        val result = pairing.pair(attempt)
        // Once paired, the root screen leaves this one: nothing more to show.
        if (result !is PairingResult.Paired) step = PairingStep.Failed(attempt, result)
    }
}
