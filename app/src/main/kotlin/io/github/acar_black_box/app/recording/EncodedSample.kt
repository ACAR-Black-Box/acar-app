package io.github.acar_black_box.app.recording

/** The format of an encoded track: H.264 video or AAC audio, with the encoder's codec config. */
sealed interface TrackFormat {
    /** The encoder's codec-specific data, `csd-0`, `csd-1`… in order. */
    val codecConfig: List<ByteArray>

    class Video(val width: Int, val height: Int, override val codecConfig: List<ByteArray>) : TrackFormat

    class Audio(val sampleRate: Int, val channelCount: Int, override val codecConfig: List<ByteArray>) : TrackFormat
}

/**
 * One encoded frame, as an encoder hands it out. Timestamps of both tracks share one clock.
 *
 * @param data the encoded bytes; H.264 in Annex B form. The writer keeps them: pass a copy.
 */
class EncodedSample(
    val format: TrackFormat,
    val presentationTimeUs: Long,
    val isKeyFrame: Boolean,
    val data: ByteArray,
)

/** Why a Recording stopped. All of them end it as finished. */
enum class StopReason {
    /** From the app's button or from the notification. */
    User,

    /** Free space fell under [SegmentWriter.MIN_FREE_SPACE]; no Segment is ever deleted to make room. */
    LowStorage,

    /** The camera was lost or an encoder failed. */
    Failure,
}
