package io.github.acar_black_box.app.capture

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.acar_black_box.app.recording.CaptureMode
import io.github.acar_black_box.app.recording.StopReason
import kotlin.time.Duration
import kotlin.time.TestTimeSource

/**
 * Stands in for the recording service: Recordings start and stop at once, on [clock].
 *
 * @param remembered the mode chosen at the last launch.
 */
class FakeRecordingControl(
    private val clock: TestTimeSource,
    remembered: CaptureMode = CaptureMode.Video,
) : RecordingControl {
    override var state: RecordingState by mutableStateOf(RecordingState.Idle)
        private set

    override var selectedMode: CaptureMode by mutableStateOf(remembered)
        private set

    override fun selectMode(mode: CaptureMode) {
        selectedMode = mode
    }

    val starts = mutableListOf<CaptureMode>()
    var stops = 0
        private set

    override fun start(mode: CaptureMode) {
        starts += mode
        state = RecordingState.Recording(mode, clock.markNow())
    }

    override fun stop() {
        stops++
        state = RecordingState.Stopped(StopReason.User)
    }

    /** A Recording started before the screen was shown, [ago]. */
    fun startedElsewhere(mode: CaptureMode, ago: Duration) {
        state = RecordingState.Recording(mode, clock.markNow() - ago)
    }

    /** The recorder ended the Recording by itself. */
    fun stoppedBy(reason: StopReason) {
        state = RecordingState.Stopped(reason)
    }
}
