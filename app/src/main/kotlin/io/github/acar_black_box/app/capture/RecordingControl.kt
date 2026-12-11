package io.github.acar_black_box.app.capture

import io.github.acar_black_box.app.recording.CaptureMode
import io.github.acar_black_box.app.recording.StopReason
import kotlin.time.TimeMark

/** What the screen knows of the Recording, as the recorder reports it. */
sealed interface RecordingState {
    /** No Recording since the recorder started. */
    data object Idle : RecordingState

    /** A Recording is running; [startedAt] drives the chronometer. */
    data class Recording(val mode: CaptureMode, val startedAt: TimeMark) : RecordingState

    /** The last Recording ended, for [reason]. */
    data class Stopped(val reason: StopReason) : RecordingState
}

/**
 * How the screen drives the Recording; the recording service implements it. [state] is
 * observable: Compose recomposes when it changes.
 */
interface RecordingControl {
    val state: RecordingState

    /** Whether there is a key to seal Segments with. Without one the app does not record (#9). */
    val hasKey: Boolean

    fun start(mode: CaptureMode)

    fun stop()
}
