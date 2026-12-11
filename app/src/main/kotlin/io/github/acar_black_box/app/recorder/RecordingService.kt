package io.github.acar_black_box.app.recorder

import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.Network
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
import androidx.lifecycle.lifecycleScope
import io.github.acar_black_box.app.capture.RecordingControl
import io.github.acar_black_box.app.capture.RecordingState
import io.github.acar_black_box.app.pairing.AppPairing
import io.github.acar_black_box.app.recording.CaptureMode
import io.github.acar_black_box.app.recording.EncodedSample
import io.github.acar_black_box.app.recording.HpkeSegmentSealer
import io.github.acar_black_box.app.recording.RecordingWriter
import io.github.acar_black_box.app.recording.SegmentWriter
import io.github.acar_black_box.app.recording.StopReason
import io.github.acar_black_box.app.upload.SegmentUploader
import io.github.acar_black_box.app.upload.UploadOutcome
import io.github.acar_black_box.app.upload.UploadWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.toKotlinDuration

/**
 * Owns the camera and the whole capture pipeline. Bound by the visible activity, it feeds the
 * viewfinder in Video; in Audio, the camera is closed. During a Recording it also runs in the
 * foreground, so that recording goes on with the screen off or the app closed from recent apps,
 * and sends each Segment as soon as it is written. Outside a Recording, [UploadWork] sends instead.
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
    private lateinit var uploader: SegmentUploader
    private lateinit var connectivity: ConnectivityManager
    private lateinit var segmentFolder: File
    private lateinit var orientation: OrientationEventListener
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var selected: SelectedMode

    /**
     * Turns the screen off while the proximity sensor is covered, during an Audio Recording: in a
     * pocket, no touch can stop it. Null on a phone without the sensor.
     */
    private var proximityLock: PowerManager.WakeLock? = null

    /** Every Segment is written on this one thread, in order. */
    private val writerThread: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "SegmentWriter") }

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var cameraSize: Size? = null
    private var deviceOrientation = OrientationEventListener.ORIENTATION_UNKNOWN
    private var active: ActiveRecording? = null

    /** Sends during a Recording; woken by [wakeUploads]. */
    private var uploading: Job? = null
    private var uploadWakeups = Channel<Unit>(Channel.CONFLATED)

    /** Whether a network is there, as the default network callback last said. */
    @Volatile
    private var online = true

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            online = true
            wakeUploads() // Back at once, without waiting for a delay.
        }

        override fun onLost(network: Network) {
            online = connectivity.activeNetwork != null
        }
    }

    /**
     * Before the app unpairs on the server's word. As stopped by the user: the pairing screen, with
     * its own message, replaces the viewfinder.
     */
    private val stopRecordingAndWait: suspend () -> Unit = {
        val finishing = withContext(Dispatchers.Main) { stop(StopReason.User) }
        finishing?.let { runInterruptible(Dispatchers.IO) { it.join() } }
    }

    override fun onCreate() {
        super.onCreate()
        renderer = CameraRenderer()
        pairing = AppPairing.of(this)
        uploader = SegmentUploader.of(this)
        connectivity = getSystemService(ConnectivityManager::class.java)
        segmentFolder = AppPairing.segmentFolder(this)
        // Before any Recording of this process, which the writer thread will write after it.
        writerThread.execute { uploader.closeInterruptedOnce() }
        uploader.beforeRevocation = stopRecordingAndWait
        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                deviceOrientation = degrees
            }
        }
        orientation.enable()
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "acar:recording")
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            proximityLock = power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "acar:pocket")
                .apply { setReferenceCounted(false) } // Held or not: two Audio Recordings in a row take it once.
        }
        selected = SelectedMode.of(this)
        loadCameraProvider()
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
        if (uploader.beforeRevocation === stopRecordingAndWait) uploader.beforeRevocation = null
        stopUploading()
        active?.let { recording ->
            finish(recording, StopReason.User).run()
            isRecording = false
            UploadWork.startNow(this)
        }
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

    override val selectedMode: CaptureMode get() = selected.mode

    /** Opens the camera for Video, closes it for Audio. Main thread only; not during a Recording. */
    override fun selectMode(mode: CaptureMode) {
        if (active != null) return
        selected.select(mode)
        when (mode) {
            CaptureMode.Video -> openCamera()
            CaptureMode.Audio -> closeCamera()
        }
    }

    private fun loadCameraProvider() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            cameraProvider = try {
                future.get()
            } catch (e: Exception) {
                Log.w(TAG, "No camera provider", e)
                return@addListener
            }
            if (selected.mode == CaptureMode.Video && active == null) openCamera()
        }, ContextCompat.getMainExecutor(this))
    }

    /** Main thread only. Does nothing until the camera provider is there, nor if the camera is open. */
    private fun openCamera() {
        val provider = cameraProvider ?: return
        if (camera != null) return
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
            this.preview = preview
            renderer.viewfinderRotationDegrees = camera.cameraInfo.getSensorRotationDegrees(Surface.ROTATION_0)
            camera.cameraInfo.cameraState.observe(this) { cameraState ->
                // Taken by another app, disabled or failing: end the Video Recording, keep its Segments.
                if (cameraState.error != null && active?.mode == CaptureMode.Video) {
                    Log.w(TAG, "Camera lost: ${cameraState.error}")
                    stop(StopReason.Failure)
                }
            }
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "No usable back camera", e)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not bind the camera", e)
        }
    }

    /** Main thread only. Frees the camera for other apps; only the microphone indicator stays, while recording. */
    private fun closeCamera() {
        camera?.cameraInfo?.cameraState?.removeObservers(this)
        preview?.let { cameraProvider?.unbind(it) }
        camera = null
        preview = null
        cameraSize = null
    }

    /** Shows the camera images in [surface] until [detachViewfinder]. */
    fun attachViewfinder(surface: Surface, width: Int, height: Int) = renderer.attachViewfinder(surface, width, height)

    /** Returns once the viewfinder's surface is no longer drawn into. */
    fun detachViewfinder() = renderer.detachViewfinder()

    override fun start(mode: CaptureMode) {
        if (active != null) return
        val camera = camera
        val cameraSize = cameraSize
        // Without a Pairing there is nothing to seal Segments with; the viewfinder is not even shown.
        val serverKey = pairing.pairing?.serverPublicKey ?: return
        if (mode == CaptureMode.Video && (camera == null || cameraSize == null)) {
            state = RecordingState.Stopped(StopReason.Failure)
            return
        }
        // The orientation is read once, at the press: the whole Recording keeps it.
        val rotationDegrees = camera?.cameraInfo?.getSensorRotationDegrees(surfaceRotation(deviceOrientation)) ?: 0
        val startedAt = Instant.now()
        val startedMark = TimeSource.Monotonic.markNow()

        try {
            startService(Intent(this, RecordingService::class.java))
            ServiceCompat.startForeground(
                this,
                RecordingNotification.ID,
                RecordingNotification.create(this, startedAt.toEpochMilli()),
                when {
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> 0
                    mode == CaptureMode.Audio -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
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
        if (mode == CaptureMode.Audio) proximityLock?.acquire(MAX_RECORDING_MILLIS)

        val recording = ActiveRecording(mode)
        active = recording
        isRecording = true
        state = RecordingState.Recording(mode, startedMark)
        startUploading()
        // Creating the encoders and opening the microphone can take a while: not on the main thread.
        // The samples it hands out wait on that same thread until the writer is there.
        recording.onWriterThread {
            when (mode) {
                CaptureMode.Video -> {
                    writer = newWriter(serverKey, mode, rotationDegrees, startedAt)
                    val encoder = VideoEncoder(VideoEncoder.sizeFor(cameraSize!!), this)
                    video = encoder
                    renderer.attachEncoder(encoder.inputSurface, encoder.size.width, encoder.size.height, encoder::onFrame)
                    // Without it, the Recording goes on with images only.
                    audio = AudioEncoder.open(this, MediaRecorder.AudioSource.CAMCORDER)
                }
                CaptureMode.Audio -> {
                    // Opened before the Recording is written: without it, there is no Recording at all.
                    audio = AudioEncoder.open(this, MediaRecorder.AudioSource.MIC)
                        ?: throw IOException("The microphone cannot be opened")
                    writer = newWriter(serverKey, mode, rotationDegrees, startedAt)
                }
            }
        }
    }

    /** Sealed for the server paired at the press, for the whole Recording. */
    private fun newWriter(serverKey: ByteArray, mode: CaptureMode, rotationDegrees: Int, startedAt: Instant) =
        SegmentWriter(segmentFolder, HpkeSegmentSealer(serverKey), freeSpace = ::freeSpace, onStored = ::onStored)
            .start(mode, rotationDegrees, startedAt)

    override fun stop() {
        stop(StopReason.User)
    }

    /** Main thread only. @return the thread closing the Recording, null if none was running. */
    private fun stop(reason: StopReason): Thread? {
        val recording = active ?: return null
        active = null
        isRecording = false
        state = RecordingState.Stopped(reason)
        lastStop = reason
        return Thread(finish(recording, reason), "RecordingStop").also(Thread::start)
    }

    /** A Segment or an end was written: send it now, and keep a background work planned should the process die. */
    private fun onStored() {
        wakeUploads()
        UploadWork.keepPlanned(this)
    }

    private fun wakeUploads() {
        uploadWakeups.trySend(Unit)
    }

    /**
     * Sends whenever woken: a Segment written, the network back. Failing to reach the server with a
     * network there, it tries again after a delay that doubles, up to [MAX_NETWORK_DELAY]; the server
     * itself says how long to wait (see [SegmentUploader]).
     */
    private fun startUploading() {
        // Started again before the last Recording finished closing: its sending simply goes on.
        if (uploading != null) return wakeUploads()
        val wakeups = Channel<Unit>(Channel.CONFLATED)
        uploadWakeups = wakeups
        try {
            connectivity.registerDefaultNetworkCallback(networkCallback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "No network callback", e)
        }
        uploading = lifecycleScope.launch(Dispatchers.IO) {
            var networkDelay = FIRST_NETWORK_DELAY
            var wait: Duration? = Duration.ZERO
            while (true) {
                if (wait == null) wakeups.receive() else withTimeoutOrNull(wait) { wakeups.receive() }
                val outcome = try {
                    uploader.send()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Only the class: a message may hold the server's address.
                    Log.w(TAG, "Sending failed: ${e.javaClass.simpleName}")
                    UploadOutcome.Offline
                }
                wait = when (outcome) {
                    UploadOutcome.Offline -> if (online) {
                        networkDelay.also { networkDelay = (networkDelay * 2).coerceAtMost(MAX_NETWORK_DELAY) }
                    } else {
                        null // The network callback wakes the loop.
                    }
                    is UploadOutcome.ServerWaiting ->
                        java.time.Duration.between(Instant.now(), outcome.retryAt).toKotlinDuration().coerceAtLeast(Duration.ZERO)
                    UploadOutcome.Done, UploadOutcome.Paused, UploadOutcome.Revoked -> {
                        networkDelay = FIRST_NETWORK_DELAY
                        null
                    }
                }
            }
        }
    }

    private fun stopUploading() {
        uploading?.cancel()
        uploading = null
        try {
            connectivity.unregisterNetworkCallback(networkCallback)
        } catch (e: IllegalArgumentException) {
            // Was not registered.
        }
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
            if (active == null) {
                // What is left goes on in the background, with the sending notification when Android allows it.
                stopUploading()
                UploadWork.startNow(this)
            }
            if (wakeLock.isHeld) wakeLock.release()
            // Should it end in a pocket, the screen comes back only once out of it.
            // Kept if an Audio Recording started meanwhile.
            if (active?.mode != CaptureMode.Audio) proximityLock?.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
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
    private inner class ActiveRecording(val mode: CaptureMode) : EncoderListener {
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

        /** Whether a Recording runs in this process: [UploadWork] leaves the sending to this service meanwhile. */
        @Volatile
        var isRecording = false
            private set

        private val FIRST_NETWORK_DELAY = 1.seconds
        private val MAX_NETWORK_DELAY = 30.seconds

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
