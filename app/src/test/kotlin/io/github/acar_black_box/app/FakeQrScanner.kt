package io.github.acar_black_box.app

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/** Stands in for the camera and the QR code reader: the test decides what it reads. */
class FakeQrScanner {
    private var onRead: ((String) -> Unit)? = null

    val slot: @Composable (Modifier, (String) -> Unit) -> Unit = { modifier, onRead ->
        DisposableEffect(onRead) {
            this@FakeQrScanner.onRead = onRead
            onDispose { this@FakeQrScanner.onRead = null }
        }
        Box(modifier.testTag(TAG))
    }

    /** The camera sees a QR code holding [text]; the scanner must be on screen. */
    fun reads(text: String) {
        checkNotNull(onRead) { "The QR code scanner is not on screen" }(text)
    }

    companion object {
        const val TAG = "qr-scanner"
    }
}
