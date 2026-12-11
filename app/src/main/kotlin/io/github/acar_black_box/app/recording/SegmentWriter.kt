package io.github.acar_black_box.app.recording

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4OrientationData
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import java.util.UUID

/**
 * Writes Recordings as they are captured, in Segments of about 2 seconds: each one a complete MP4,
 * with an H.264 track and an AAC one in Video, a single AAC track in Audio,
 * built in memory, sealed with [sealer] and stored in [directory], the queue of Segments to send.
 * Only the Segment being captured lives in memory; a sudden stop loses at most that one.
 *
 * Not thread-safe: one thread feeds a Recording from start to finish.
 *
 * @param freeSpace bytes left on the storage holding [directory]; read after each Segment.
 * @param onStored called on the writing thread once a Segment, or the end of a Recording, is in its
 *   final place, ready to be sent.
 */
class SegmentWriter(
    directory: File,
    private val sealer: SegmentSealer,
    private val freeSpace: () -> Long,
    private val onStored: () -> Unit = {},
) {
    private val queue = SegmentQueue(directory)

    /**
     * Run at launch, before any Recording starts: closes as interrupted every Recording left open by
     * a sudden stop, and throws away the files it was writing.
     */
    fun closeInterrupted() = queue.closeInterrupted()

    /**
     * @param rotationDegrees how to turn the images to show them upright, fixed for the whole
     *   Recording; unused in Audio.
     * @param startedAt when the capture started, by the phone's clock.
     */
    fun start(mode: CaptureMode, rotationDegrees: Int, startedAt: Instant): RecordingWriter {
        val recordingId = UUID.randomUUID()
        queue.open(RecordingStart(recordingId, mode, startedAt))
        return RecordingWriter(recordingId, mode, rotationDegrees, startedAt)
    }

    /** One Recording being written. */
    inner class RecordingWriter internal constructor(
        private val recordingId: UUID,
        private val mode: CaptureMode,
        private val rotationDegrees: Int,
        private val startedAt: Instant,
    ) {
        private var firstTimeUs = 0L
        private var segmentCount = 0
        private var finished = false
        private var lowStorage = false
        private var videoFormat: TrackFormat.Video? = null
        private var audioFormat: TrackFormat.Audio? = null

        /** The Segment being captured; null until the first video key frame, or the first AAC frame in Audio. */
        private var current: PendingSegment? = null

        /** The next Segment, once a key frame decided where [current] ends; it waits for audio to get there. */
        private var next: PendingSegment? = null

        /**
         * Adds a sample. In Video, a new Segment starts on the first video key frame once
         * [SEGMENT_DURATION_US] is reached; audio is cut exactly at that key frame's timestamp. In
         * Audio, where every AAC frame reads alone, it starts on the first AAC frame once
         * [SEGMENT_DURATION_US] is reached.
         *
         * @return why the Recording stopped by itself, if it just did; null while it goes on.
         */
        fun write(sample: EncodedSample): StopReason? {
            check(!finished) { "The Recording is finished" }
            when (val format = sample.format) {
                is TrackFormat.Video -> if (mode == CaptureMode.Video) {
                    videoFormat = format
                    writeVideo(sample)
                }
                is TrackFormat.Audio -> {
                    audioFormat = format
                    if (mode == CaptureMode.Audio) writeSoundOnly(sample) else writeSoundWithVideo(sample)
                }
            }
            return if (lowStorage) {
                finish()
                StopReason.LowStorage
            } else {
                null
            }
        }

        /**
         * Stores what is still in memory as the last Segment(s) and closes the Recording as finished.
         * The end is written even if storing fails, so that a Recording stopped by a failure is never
         * mistaken for one cut short; the failure is then rethrown.
         */
        fun finish() {
            if (finished) return
            finished = true
            try {
                next?.let { closeCurrent(endTimeUs = it.startTimeUs) }
                current?.let { store(it, endTimeUs = null) }
            } finally {
                current = null
                next = null
                queue.close(recordingId, RecordingEnd(RecordingEnd.Status.Finished, segmentCount))
                onStored()
            }
        }

        private fun writeVideo(sample: EncodedSample) {
            val time = sample.presentationTimeUs
            val current = current
            val next = next
            when {
                current == null -> {
                    if (!sample.isKeyFrame) return // Nothing is readable before the first key frame.
                    firstTimeUs = time
                    this.current = PendingSegment(time)
                }
                next == null && sample.isKeyFrame && time - current.startTimeUs >= SEGMENT_DURATION_US ->
                    if (audioFormat == null) {
                        // No sound so far: nothing to wait for, store the Segment now.
                        store(current, endTimeUs = time)
                        this.current = PendingSegment(time)
                    } else {
                        this.next = PendingSegment(time)
                    }
                // Audio is a whole Segment late: it stalled, do not hold the video any longer.
                next != null && sample.isKeyFrame && time - next.startTimeUs >= SEGMENT_DURATION_US -> {
                    closeCurrent(endTimeUs = next.startTimeUs)
                    this.next = PendingSegment(time)
                }
            }
            (this.next ?: this.current!!).video += sample
        }

        private fun writeSoundOnly(sample: EncodedSample) {
            val time = sample.presentationTimeUs
            val current = current
            when {
                current == null -> {
                    firstTimeUs = time
                    this.current = PendingSegment(time)
                }
                time - current.startTimeUs >= SEGMENT_DURATION_US -> {
                    store(current, endTimeUs = time)
                    this.current = PendingSegment(time)
                }
            }
            this.current!!.audio += sample
        }

        private fun writeSoundWithVideo(sample: EncodedSample) {
            val current = current ?: return
            val time = sample.presentationTimeUs
            if (time < current.startTimeUs) return // Before the first image, or too late for its Segment.
            val next = next
            if (next != null && time >= next.startTimeUs) {
                closeCurrent(endTimeUs = next.startTimeUs)
                next.audio += sample
            } else {
                current.audio += sample
            }
        }

        /** Stores [current], which ends where [next] starts, and moves on to [next]. */
        private fun closeCurrent(endTimeUs: Long) {
            store(current!!, endTimeUs)
            current = next
            next = null
        }

        private fun store(segment: PendingSegment, endTimeUs: Long?) {
            val header = SegmentHeader(
                recordingId = recordingId,
                index = segmentCount,
                capturedAt = startedAt.plusMillis((segment.startTimeUs - firstTimeUs) / 1_000),
                mode = mode,
            )
            queue.add(recordingId, segmentCount, sealer.seal(header, mux(segment, endTimeUs)))
            segmentCount++
            onStored()
            if (freeSpace() < MIN_FREE_SPACE) lowStorage = true
        }

        @OptIn(UnstableApi::class)
        private fun mux(segment: PendingSegment, endTimeUs: Long?): ByteArray {
            val output = InMemoryMuxerOutput()
            val muxer = Mp4Muxer.Builder(output)
                // The last image lasts until the next Segment starts, so that Segments join without a gap.
                .setLastSampleDurationBehavior(
                    Mp4Muxer.LAST_SAMPLE_DURATION_BEHAVIOR_SET_FROM_END_OF_STREAM_BUFFER_OR_DUPLICATE_PREVIOUS,
                )
                .build()
            val videoTrack = if (mode == CaptureMode.Video) {
                muxer.addMetadataEntry(Mp4OrientationData(rotationDegrees))
                muxer.addTrack(videoFormat!!.toMedia3())
            } else {
                null
            }
            val audioTrack = audioFormat?.takeIf { segment.audio.isNotEmpty() }?.let { muxer.addTrack(it.toMedia3()) }
            interleave(segment.video, segment.audio).forEach { sample ->
                val track = if (sample.format is TrackFormat.Video) videoTrack!! else audioTrack!!
                val flags = if (sample.isKeyFrame) C.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(
                    track,
                    ByteBuffer.wrap(sample.data),
                    BufferInfo(sample.presentationTimeUs, sample.data.size, flags),
                )
            }
            if (endTimeUs != null) {
                // The last image, or in Audio the last AAC frame, lasts until the next Segment starts.
                val track = videoTrack ?: audioTrack!!
                muxer.writeSampleData(track, ByteBuffer.allocate(0), BufferInfo(endTimeUs, 0, C.BUFFER_FLAG_END_OF_STREAM))
            }
            muxer.close()
            return output.toByteArray()
        }
    }

    /** Both tracks by time, each kept in the order its encoder handed it out (decoding order). */
    private fun interleave(video: List<EncodedSample>, audio: List<EncodedSample>): List<EncodedSample> {
        val merged = ArrayList<EncodedSample>(video.size + audio.size)
        var v = 0
        var a = 0
        while (v < video.size || a < audio.size) {
            val takeVideo = a == audio.size || (v < video.size && video[v].presentationTimeUs <= audio[a].presentationTimeUs)
            merged += if (takeVideo) video[v++] else audio[a++]
        }
        return merged
    }

    private class PendingSegment(val startTimeUs: Long) {
        val video = mutableListOf<EncodedSample>()
        val audio = mutableListOf<EncodedSample>()
    }

    companion object {
        /** A Segment lasts at least this long, up to the next video key frame, or AAC frame in Audio. */
        const val SEGMENT_DURATION_US = 2_000_000L

        /** Under this much free space, the Recording stops cleanly. */
        const val MIN_FREE_SPACE = 200L * 1024 * 1024
    }
}

typealias RecordingWriter = SegmentWriter.RecordingWriter

@OptIn(UnstableApi::class)
private fun TrackFormat.Video.toMedia3(): Format = Format.Builder()
    .setSampleMimeType(MimeTypes.VIDEO_H264)
    .setWidth(width)
    .setHeight(height)
    .setInitializationData(codecConfig)
    .build()

@OptIn(UnstableApi::class)
private fun TrackFormat.Audio.toMedia3(): Format = Format.Builder()
    .setSampleMimeType(MimeTypes.AUDIO_AAC)
    .setSampleRate(sampleRate)
    .setChannelCount(channelCount)
    .setInitializationData(codecConfig)
    .build()
