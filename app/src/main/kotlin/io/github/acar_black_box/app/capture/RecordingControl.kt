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
 * How the screen drives the Recording; the recording service implements it. [state] and
 * [selectedMode] are observable: Compose recomposes when they change.
 */
interface RecordingControl {
    val state: RecordingState

    /**
     * The mode chosen for the next Recording, remembered from one launch to the next. The camera is
     * open in Video, closed in Audio.
     */
    val selectedMode: CaptureMode

    fun selectMode(mode: CaptureMode)

    fun start(mode: CaptureMode)

    fun stop()
}
