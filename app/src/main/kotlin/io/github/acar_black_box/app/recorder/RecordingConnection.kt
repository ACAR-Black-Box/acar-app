package io.github.acar_black_box.app.recorder

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.acar_black_box.app.capture.RecordingControl
import io.github.acar_black_box.app.capture.RecordingState
import io.github.acar_black_box.app.recording.CaptureMode

/**
 * The visible activity's link to the [RecordingService]: bound while the activity is started, so
 * that the service opens the camera for the viewfinder, in Video, and reports the Recording in
 * progress.
 */
class RecordingConnection internal constructor(private val context: Context) : RecordingControl {
    var service: RecordingService? by mutableStateOf(null)
        private set

    override val state: RecordingState get() = service?.state ?: RecordingState.Idle

    private val selected = SelectedMode.of(context)

    override val selectedMode: CaptureMode get() = selected.mode

    /** Through the service once bound, so that it opens or closes the camera. Not during a Recording. */
    override fun selectMode(mode: CaptureMode) {
        val service = service
        when {
            service != null -> service.selectMode(mode)
            !RecordingService.isRecording -> selected.select(mode)
        }
    }

    override fun start(mode: CaptureMode) {
        service?.start(mode)
    }

    override fun stop() {
        service?.stop()
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as RecordingService.LocalBinder).service
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    internal fun bind() {
        context.bindService(Intent(context, RecordingService::class.java), connection, Context.BIND_AUTO_CREATE)
    }

    internal fun unbind() {
        context.unbindService(connection)
        service = null
    }
}

/**
 * @param bound whether to bind the service at all. Not before the Pairing: the service would take
 *   the camera that the QR code scan needs.
 */
@Composable
fun rememberRecordingConnection(bound: Boolean): RecordingConnection {
    val context = LocalContext.current
    val connection = remember(context) { RecordingConnection(context) }
    LifecycleStartEffect(connection, bound) {
        if (bound) connection.bind()
        onStopOrDispose { if (bound) connection.unbind() }
    }
    return connection
}

/** Full-screen preview of the back camera, drawn by the service into a surface of this screen. */
@Composable
fun ServiceViewfinder(connection: RecordingConnection, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val viewfinder = remember(context) { ViewfinderSurface(context) }
    AndroidView(factory = { viewfinder.view }, modifier = modifier)
    val service = connection.service
    val surface = viewfinder.surface
    DisposableEffect(service, surface) {
        viewfinder.service = service
        if (service != null && surface != null) service.attachViewfinder(surface.holder.surface, surface.width, surface.height)
        onDispose { service?.detachViewfinder() }
    }
}

private class ViewfinderSurface(context: Context) : SurfaceHolder.Callback {
    class Ready(val holder: SurfaceHolder, val width: Int, val height: Int)

    val view = SurfaceView(context).also { it.holder.addCallback(this) }
    var surface: Ready? by mutableStateOf(null)
        private set

    /** Whoever draws into the surface, told to stop before it goes away. */
    var service: RecordingService? = null

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surface = Ready(holder, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        service?.detachViewfinder()
        surface = null
    }
}
