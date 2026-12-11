package io.github.acar_black_box.app.pairing

import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The back camera, full screen, reading QR codes with ZXing: no Google Play Services nor ML Kit,
 * so that the app stays publishable on F-Droid. Bound to the screen's lifecycle; the recording
 * service does not hold the camera meanwhile, since it only runs once the app is paired.
 *
 * @param onRead called on the main thread with the text of each QR code read.
 */
@Composable
fun CameraQrScanner(modifier: Modifier, onRead: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnRead by rememberUpdatedState(onRead)
    val previewView = remember(context) { PreviewView(context) }
    AndroidView(factory = { previewView }, modifier = modifier)

    DisposableEffect(lifecycleOwner, previewView) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val analysisExecutor = Executors.newSingleThreadExecutor { Thread(it, "QrScanner") }
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        val reader = QrReader()
        val delivered = AtomicBoolean(false) // The screen moves on after the first QR code read.
        analysis.setAnalyzer(analysisExecutor) { image ->
            val text = image.use(reader::read)
            if (text != null && delivered.compareAndSet(false, true)) mainExecutor.execute { currentOnRead(text) }
        }
        val future = ProcessCameraProvider.getInstance(context)
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            try {
                future.get().bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                Log.w(TAG, "Cannot open the camera to scan", e)
            }
        }, mainExecutor)
        onDispose {
            disposed = true
            if (future.isDone) runCatching { future.get().unbind(preview, analysis) }
            analysis.clearAnalyzer()
            analysisExecutor.shutdown()
        }
    }
}

private const val TAG = "CameraQrScanner"

/** Reads a QR code from the brightness plane of a camera image. */
private class QrReader {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    }

    fun read(image: ImageProxy): String? {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        // The last row may stop short of the row stride: the missing bytes are never read.
        val luminance = ByteArray(rowStride * image.height)
        buffer.get(luminance, 0, minOf(buffer.remaining(), luminance.size))
        val source = PlanarYUVLuminanceSource(
            luminance, rowStride, image.height, 0, 0, image.width, image.height, false,
        )
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (e: NotFoundException) {
            null
        } catch (e: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }
}
