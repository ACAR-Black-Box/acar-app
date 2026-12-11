package io.github.acar_black_box.app.recorder

import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.storage.StorageManager
import android.util.Log
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import io.github.acar_black_box.app.capture.RecordingControl
import io.github.acar_black_box.app.capture.RecordingState
import io.github.acar_black_box.app.pairing.AppPairing
import io.github.acar_black_box.app.recording.CaptureMode
import io.github.acar_black_box.app.recording.EncodedSample
import io.github.acar_black_box.app.recording.HpkeSegmentSealer
import io.github.acar_black_box.app.recording.RecordingWriter
import io.github.acar_black_box.app.recording.SegmentQueue
import io.github.acar_black_box.app.recording.SegmentWriter
import io.github.acar_black_box.app.recording.StopReason
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.time.TimeSource

/**
 * Owns the camera and the whole capture pipeline. Bound by the visible activity, it feeds the
 * viewfinder; during a Recording it also runs in the foreground, so that recording goes on with
 * the screen off or the app closed from recent apps.
 *
 * Every camera use case is bound to this service's lifecycle, never to the activity's: CameraX only
 * keeps the camera for the last active lifecycle.
 */
class RecordingService : LifecycleService(), RecordingControl {

    inner class LocalBinder : Binder() {
        val service: RecordingService get() = this@RecordingService
    }

    private val binder = LocalBinder()
    private val main = Handler(Looper.getMainLooper())

    /** Main thread only. Starts from how the last Recording of this process stopped, if the app was away. */
    override var state: RecordingState by mutableStateOf(lastStop?.let(RecordingState::Stopped) ?: RecordingState.Idle)
        private set

    private lateinit var renderer: CameraRenderer
    private lateinit var pairing: AppPairing
    private lateinit var segmentFolder: File
    private lateinit var orientation: OrientationEventListener
    private lateinit var wakeLock: PowerManager.WakeLock

    /** Every Segment is written on this one thread, in order. */
    private val writerThread: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "SegmentWriter") }

    private var camera: Camera? = null
    private var cameraSize: Size? = null
    private var deviceOrientation = OrientationEventListener.ORIENTATION_UNKNOWN
    private var active: ActiveRecording? = null

    override fun onCreate() {
        super.onCreate()
        renderer = CameraRenderer()
        pairing = AppPairing.of(this)
        segmentFolder = AppPairing.segmentFolder(this)
        if (!interruptedRecordingsClosed) {
            interruptedRecordingsClosed = true
            // No Recording can be running yet in this process: whatever is open was cut short.
            writerThread.execute { SegmentQueue(segmentFolder).closeInterrupted() }
        }
        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                deviceOrientation = degrees
            }
        }
        orientation.enable()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "acar:recording")
        openCamera()
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) stop()
        // Not restarted after being killed: the next launch finds the Recording interrupted.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        active?.let { finish(it, StopReason.User).run() }
        orientation.disable()
        renderer.release()
        writerThread.shutdown()
        super.onDestroy()
    }

    /** Space the app could still use, counting cached data Android would clear for it. */
    private fun freeSpace(): Long {
        val storage = getSystemService(StorageManager::class.java)
        return try {
            storage.getAllocatableBytes(storage.getUuidForPath(filesDir))
        } catch (e: IOException) {
            filesDir.usableSpace
        }
    }

    private fun openCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = try {
                future.get()
            } catch (e: Exception) {
                Log.w(TAG, "No camera provider", e)
                return@addListener
            }
            val preview = Preview.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                        )
                        .build(),
                )
                .build()
            preview.setSurfaceProvider(ContextCompat.getMainExecutor(this)) { request ->
                val surface = renderer.cameraSurface(request.resolution)
                cameraSize = request.resolution
                request.provideSurface(surface, ContextCompat.getMainExecutor(this)) {}
            }
            try {
                val camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                this.camera = camera
                renderer.viewfinderRotationDegrees = camera.cameraInfo.getSensorRotationDegrees(Surface.ROTATION_0)
                camera.cameraInfo.cameraState.observe(this) { cameraState ->
                    // Taken by another app, disabled or failing: end the Recording, keep its Segments.
                    if (cameraState.error != null && active != null) {
                        Log.w(TAG, "Camera lost: ${cameraState.error}")
                        stop(StopReason.Failure)
                    }
                }
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "No usable back camera", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Could not bind the camera", e)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Shows the camera images in [surface] until [detachViewfinder]. */
    fun attachViewfinder(surface: Surface, width: Int, height: Int) = renderer.attachViewfinder(surface, width, height)

    /** Returns once the viewfinder's surface is no longer drawn into. */
    fun detachViewfinder() = renderer.detachViewfinder()

    override fun start(mode: CaptureMode) {
        if (active != null || mode != CaptureMode.Video) return // Sound-only recording comes with #11.
        val camera = camera
        val cameraSize = cameraSize
        // Without a Pairing there is nothing to seal Segments with; the viewfinder is not even shown.
        val serverKey = pairing.pairing?.serverPublicKey ?: return
        if (camera == null || cameraSize == null) {
            state = RecordingState.Stopped(StopReason.Failure)
            return
        }
        // The orientation is read once, at the press: the whole Recording keeps it.
        val rotationDegrees = camera.cameraInfo.getSensorRotationDegrees(surfaceRotation(deviceOrientation))
        val startedAt = Instant.now()
        val startedMark = TimeSource.Monotonic.markNow()

        try {
            startService(Intent(this, RecordingService::class.java))
            ServiceCompat.startForeground(
                this,
                RecordingNotification.ID,
                RecordingNotification.create(this, startedAt.toEpochMilli()),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                },
            )
        } catch (e: Exception) {
            Log.w(TAG, "Cannot run in the foreground", e)
            stopSelf()
            state = RecordingState.Stopped(StopReason.Failure)
            lastStop = StopReason.Failure
            return
        }
        wakeLock.acquire(MAX_RECORDING_MILLIS)

        val recording = ActiveRecording()
        active = recording
        state = RecordingState.Recording(mode, startedMark)
        // Creating the encoders and opening the microphone can take a while: not on the main thread.
        recording.onWriterThread {
            // Sealed for the server paired at the press, for the whole Recording.
            writer = SegmentWriter(segmentFolder, HpkeSegmentSealer(serverKey), freeSpace = ::freeSpace)
                .start(mode, rotationDegrees, startedAt)
            val encoder = VideoEncoder(VideoEncoder.sizeFor(cameraSize), this)
            video = encoder
            renderer.attachEncoder(encoder.inputSurface, encoder.size.width, encoder.size.height, encoder::onFrame)
            audio = AudioEncoder.open(this)
        }
    }

    override fun stop() = stop(StopReason.User)

    private fun stop(reason: StopReason) {
        val recording = active ?: return
        active = null
        state = RecordingState.Stopped(reason)
        lastStop = reason
        Thread(finish(recording, reason), "RecordingStop").start()
    }

    /**
     * Waits until the Recording's encoders are set up, detaches them from the camera, drains them,
     * writes the last Segment and the end, then leaves the foreground.
     */
    private fun finish(recording: ActiveRecording, reason: StopReason) = Runnable {
        writerThread.submit {}.get() // The encoders are created there: see start().
        recording.video?.let { renderer.detachEncoder(it.inputSurface) }
        runCatching { recording.video?.stop() }.onFailure { Log.w(TAG, "Video encoder did not stop cleanly", it) }
        runCatching { recording.audio?.stop() }.onFailure { Log.w(TAG, "Audio encoder did not stop cleanly", it) }
        writerThread.submit { recording.finishWriter() }.get()
        Log.i(TAG, "Recording ended: $reason")
        main.post {
            if (wakeLock.isHeld) wakeLock.release()
            if (active == null) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    /**
     * One Recording: its encoders feed its [writer]. The writer thread sets all three; [finish] reads
     * the encoders only after waiting for that thread.
     */
    private inner class ActiveRecording : EncoderListener {
        var video: VideoEncoder? = null
        var audio: AudioEncoder? = null
        var writer: RecordingWriter? = null

        override fun onSample(sample: EncodedSample) = onWriterThread {
            val stopped = writer?.write(sample) ?: return@onWriterThread
            writer = null // It finished itself.
            main.post { if (active === this) stop(stopped) }
        }

        override fun onFailure(error: Exception) {
            Log.w(TAG, "Encoder failed", error)
            main.post { if (active === this) stop(StopReason.Failure) }
        }

        /** Runs [block] on the writer thread; any failure there ends the Recording as finished. */
        fun onWriterThread(block: ActiveRecording.() -> Unit) = writerThread.execute {
            try {
                block()
            } catch (e: Exception) {
                Log.w(TAG, "Could not write the Recording", e)
                finishWriter()
                main.post { if (active === this) stop(StopReason.Failure) }
            }
        }

        /** Writer thread only. */
        fun finishWriter() {
            try {
                writer?.finish()
            } catch (e: Exception) {
                Log.w(TAG, "Could not write the end of the Recording", e)
            }
            writer = null
        }
    }

    companion object {
        const val ACTION_STOP = "io.github.acar_black_box.app.action.STOP_RECORDING"
        private const val TAG = "RecordingService"
        private const val MAX_RECORDING_MILLIS = 24L * 60 * 60 * 1000

        /** Once per process, before any Recording: see [SegmentWriter.closeInterrupted]. */
        private var interruptedRecordingsClosed = false

        /**
         * Why the last Recording stopped, kept for the process: when it stops by itself with the app
         * closed, the service is gone by the time the user comes back, and the screen must still say why.
         */
        private var lastStop: StopReason? = null

        /** The display rotation matching how the phone is held, from [OrientationEventListener] degrees. */
        private fun surfaceRotation(degrees: Int): Int = when (degrees) {
            OrientationEventListener.ORIENTATION_UNKNOWN -> Surface.ROTATION_0
            in 45 until 135 -> Surface.ROTATION_270
            in 135 until 225 -> Surface.ROTATION_180
            in 225 until 315 -> Surface.ROTATION_90
            else -> Surface.ROTATION_0
        }
    }
}
