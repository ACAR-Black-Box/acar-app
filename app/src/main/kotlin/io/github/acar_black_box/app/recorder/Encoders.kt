package io.github.acar_black_box.app.recorder

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.view.Surface
import io.github.acar_black_box.app.recording.EncodedSample
import io.github.acar_black_box.app.recording.SegmentWriter.Companion.SEGMENT_DURATION_US
import io.github.acar_black_box.app.recording.TrackFormat

/** Where encoded samples go, and where a failing encoder says so. Both are called from encoder threads. */
internal interface EncoderListener {
    fun onSample(sample: EncodedSample)

    fun onFailure(error: Exception)
}

/**
 * H.264 encoder fed through a surface: 720p, 30 images per second, about 2 Mb/s, a key frame
 * every 2 seconds.
 *
 * The key frames come from [onFrame], on the camera's timestamps. The encoder's own interval would
 * count frames instead, and its schedule does not restart on a requested key frame: it would add
 * a second key frame out of step with the first. It is kept long, only in case an encoder
 * ignores the requests.
 */
internal class VideoEncoder(val size: Size, private val listener: EncoderListener) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    val inputSurface: Surface

    /**
     * Timestamp, in µs, of the last key frame where a Segment starts: the first one, then the first
     * one at least 2 seconds later, and so on, as the Segment writer cuts. Set on the drain thread.
     */
    @Volatile
    private var lastCutUs: Long? = null
    private var lastRequestNs: Long? = null
    private val drain: Thread

    init {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, FALLBACK_KEY_FRAME_INTERVAL_S)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = codec.createInputSurface()
        codec.start()
        val keyFrames = object : EncoderListener by listener {
            override fun onSample(sample: EncodedSample) {
                val lastCut = lastCutUs
                if (sample.isKeyFrame && (lastCut == null || sample.presentationTimeUs - lastCut >= SEGMENT_DURATION_US)) {
                    lastCutUs = sample.presentationTimeUs
                }
                listener.onSample(sample)
            }
        }
        drain = drainThread("VideoEncoder", codec, keyFrames) { output ->
            TrackFormat.Video(size.width, size.height, output.codecConfig())
        }
    }

    /**
     * Called before each frame reaches [inputSurface], with the timestamp the frame will carry. Asks
     * for a key frame once 2 seconds have passed since the last Segment start, counted on the key
     * frames the encoder produced, not on the requests: a key frame lands a few frames after its
     * request, by a varying delay, and one that came a little under 2 seconds after the last cut
     * would not start a Segment, making a 4-second one.
     */
    fun onFrame(timestampNs: Long) {
        val lastCutNs = lastCutUs?.times(1_000) ?: return // The first frame is a key frame.
        if (timestampNs - lastCutNs < SEGMENT_DURATION_US * 1_000) return
        // Asked again if the last request went unanswered: an encoder may refuse one that comes
        // just after a key frame of its own.
        val lastRequest = lastRequestNs
        if (lastRequest != null && lastRequest > lastCutNs && timestampNs - lastRequest < REQUEST_RETRY_NS) return
        lastRequestNs = timestampNs
        codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
    }

    /** Ends the stream, waits until every sample was handed out, and frees the encoder. */
    fun stop() {
        runCatching { codec.signalEndOfInputStream() }.onFailure { drain.interrupt() }
        drain.join()
        codec.release()
        inputSurface.release()
    }

    companion object {
        const val BIT_RATE = 2_000_000
        const val FRAME_RATE = 30
        private const val FALLBACK_KEY_FRAME_INTERVAL_S = 10
        private const val REQUEST_RETRY_NS = 250_000_000L

        /** The encoded size for camera images of [camera]: at most 1280x720, same proportions. */
        fun sizeFor(camera: Size): Size {
            val scale = minOf(1f, 1280f / maxOf(camera.width, camera.height), 720f / minOf(camera.width, camera.height))
            fun even(value: Float) = (value / 2).toInt() * 2
            return Size(even(camera.width * scale), even(camera.height * scale))
        }
    }
}

/** AAC-LC mono encoder at 64 kb/s, reading the microphone itself. */
internal class AudioEncoder private constructor(
    private val record: AudioRecord,
    private val sampleRate: Int,
    private val listener: EncoderListener,
) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)

    @Volatile
    private var stopping = false
    private val drain: Thread
    private val reader: Thread

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_BYTES)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        drain = drainThread("AudioEncoder", codec, listener) { output ->
            TrackFormat.Audio(sampleRate, 1, output.codecConfig())
        }
        reader = Thread(::readMicrophone, "Microphone").apply { start() }
    }

    /**
     * Feeds the encoder from the microphone. When Android silences the microphone (a phone call),
     * it still hands out silence: the timeline goes on and the video with it.
     */
    private fun readMicrophone() {
        val chunk = ByteArray(CHUNK_BYTES)
        var framesRead = 0L
        var startNs: Long? = null
        val timestamp = AudioTimestamp()
        try {
            record.startRecording()
            while (!stopping) {
                val read = record.read(chunk, 0, chunk.size)
                if (read < 0) throw IllegalStateException("AudioRecord.read failed: $read")
                if (startNs == null) {
                    startNs = if (record.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                        timestamp.nanoTime - timestamp.framePosition * 1_000_000_000L / sampleRate
                    } else {
                        System.nanoTime() - read / BYTES_PER_FRAME * 1_000_000_000L / sampleRate
                    }
                }
                val presentationTimeUs = (startNs + framesRead * 1_000_000_000L / sampleRate) / 1_000
                queue(chunk, read, presentationTimeUs, flags = 0)
                framesRead += read / BYTES_PER_FRAME
            }
            val endUs = ((startNs ?: System.nanoTime()) + framesRead * 1_000_000_000L / sampleRate) / 1_000
            queue(chunk, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        } catch (e: Exception) {
            if (!stopping) listener.onFailure(e)
            drain.interrupt()
        } finally {
            runCatching { record.stop() }
        }
    }

    private fun queue(data: ByteArray, length: Int, presentationTimeUs: Long, flags: Int) {
        var index: Int
        do {
            index = codec.dequeueInputBuffer(TIMEOUT_US)
        } while (index < 0 && !Thread.currentThread().isInterrupted)
        if (index < 0) return
        codec.getInputBuffer(index)!!.apply {
            clear()
            put(data, 0, length)
        }
        codec.queueInputBuffer(index, 0, length, presentationTimeUs, flags)
    }

    fun stop() {
        stopping = true
        reader.join()
        drain.join()
        codec.release()
        record.release()
    }

    companion object {
        private const val BIT_RATE = 64_000
        private const val BYTES_PER_FRAME = 2
        private const val CHUNK_BYTES = 2048 * BYTES_PER_FRAME
        private const val TAG = "AudioEncoder"

        /**
         * Opens the microphone, or returns null if it cannot be opened.
         *
         * @param source which microphone: [MediaRecorder.AudioSource.CAMCORDER], facing like the
         *   camera, in Video; [MediaRecorder.AudioSource.MIC], the main one, in Audio.
         */
        @SuppressLint("MissingPermission") // The screen only records once the microphone is granted.
        fun open(listener: EncoderListener, source: Int): AudioEncoder? {
            for (sampleRate in listOf(48_000, 44_100)) {
                val minBuffer = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minBuffer <= 0) continue
                val record = try {
                    AudioRecord(
                        source, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, CHUNK_BYTES) * 4,
                    )
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "No microphone at $sampleRate Hz", e)
                    continue
                }
                if (record.state == AudioRecord.STATE_INITIALIZED) return AudioEncoder(record, sampleRate, listener)
                record.release()
            }
            Log.w(TAG, "The microphone cannot be opened")
            return null
        }
    }
}

private const val TIMEOUT_US = 10_000L

/** Hands out every encoded sample of [codec] until the end of the stream, on its own thread. */
private fun drainThread(
    name: String,
    codec: MediaCodec,
    listener: EncoderListener,
    trackFormat: (MediaFormat) -> TrackFormat,
): Thread = Thread({
    val info = MediaCodec.BufferInfo()
    var format: TrackFormat? = null
    try {
        while (!Thread.currentThread().isInterrupted) {
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> format = trackFormat(codec.outputFormat)
                index < 0 -> Unit
                else -> {
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && info.size > 0) {
                        val buffer = codec.getOutputBuffer(index)!!
                        val data = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.get(data)
                        val isKeyFrame = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        listener.onSample(EncodedSample(checkNotNull(format), info.presentationTimeUs, isKeyFrame, data))
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
    } catch (e: Exception) {
        listener.onFailure(e)
    }
}, name).apply { start() }

/** The codec-specific data of an encoder's output format, `csd-0`, `csd-1`… in order. */
private fun MediaFormat.codecConfig(): List<ByteArray> =
    generateSequence(0) { it + 1 }
        .map { "csd-$it" }
        .takeWhile(::containsKey)
        .map { key -> getByteBuffer(key)!!.let { buffer -> ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) } } }
        .toList()
