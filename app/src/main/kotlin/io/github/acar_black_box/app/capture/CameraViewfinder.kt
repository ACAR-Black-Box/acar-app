package io.github.acar_black_box.app.capture

import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.awaitCancellation

/**
 * Full-screen preview of the back camera. The camera is bound while this composable is in the
 * composition and released as soon as it leaves it, as in [CaptureMode.Audio].
 */
@Composable
fun CameraViewfinder(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember(context) {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    AndroidView(factory = { previewView }, modifier = modifier)

    LaunchedEffect(lifecycleOwner, previewView) {
        val cameraProvider = ProcessCameraProvider.awaitInstance(context)
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        try {
            cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
            awaitCancellation()
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "No usable back camera", e)
        } catch (e: IllegalStateException) {
            // A black viewfinder beats a crash; the next composition tries again.
            Log.w(TAG, "Could not bind the camera", e)
        } finally {
            cameraProvider.unbind(preview)
        }
    }
}

private const val TAG = "CameraViewfinder"
