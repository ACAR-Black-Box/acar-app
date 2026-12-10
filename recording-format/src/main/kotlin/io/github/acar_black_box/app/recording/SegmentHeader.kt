package io.github.acar_black_box.app.recording

import java.nio.ByteBuffer
import java.time.Instant
import java.util.UUID

/**
 * The clear part of a Segment file: enough for the server to file a Segment without decrypting it.
 * It is authenticated together with the content, so changing a single bit makes the Segment
 * impossible to open. Layout and versioning are described in `docs/segment-format.md`.
 *
 * @param capturedAt when the capture of this Segment started, by the phone's clock.
 */
data class SegmentHeader(
    val recordingId: UUID,
    val index: Int,
    val capturedAt: Instant,
    val mode: CaptureMode,
) {
    init {
        require(index >= 0) { "Segments are numbered from 0, got $index" }
    }

    fun encode(): ByteArray = ByteBuffer.allocate(SIZE)
        .put(MAGIC)
        .put(FORMAT_VERSION.toByte())
        .putLong(recordingId.mostSignificantBits)
        .putLong(recordingId.leastSignificantBits)
        .putInt(index)
        .putLong(capturedAt.toEpochMilli())
        .put(mode.code)
        .array()

    companion object {
        /** Bumped whenever the layout of a Segment file changes. */
        const val FORMAT_VERSION = 1

        /** Size of the header in bytes, for [FORMAT_VERSION]. */
        const val SIZE = 34

        private val MAGIC = "ACAR".toByteArray(Charsets.US_ASCII)

        /** Reads the header at the start of [segmentFile]. */
        fun decode(segmentFile: ByteArray): SegmentHeader {
            require(segmentFile.size >= SIZE) { "Too short for a Segment header: ${segmentFile.size} bytes" }
            val buffer = ByteBuffer.wrap(segmentFile, 0, SIZE)
            val magic = ByteArray(MAGIC.size).also(buffer::get)
            require(magic.contentEquals(MAGIC)) { "Not a Segment file" }
            val version = buffer.get().toInt()
            require(version == FORMAT_VERSION) { "Unsupported Segment format version $version" }
            return SegmentHeader(
                recordingId = UUID(buffer.getLong(), buffer.getLong()),
                index = buffer.getInt(),
                capturedAt = Instant.ofEpochMilli(buffer.getLong()),
                mode = modeOf(buffer.get()),
            )
        }

        private fun modeOf(code: Byte): CaptureMode =
            CaptureMode.entries.firstOrNull { it.code == code } ?: throw IllegalArgumentException("Unknown mode $code")
    }
}

/** How a [CaptureMode] is written in a header; never reuse a code. */
private val CaptureMode.code: Byte
    get() = when (this) {
        CaptureMode.Video -> 0
        CaptureMode.Audio -> 1
    }
