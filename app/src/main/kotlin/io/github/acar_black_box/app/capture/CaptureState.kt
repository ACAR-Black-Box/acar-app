package io.github.acar_black_box.app.capture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** State of the capture screen: what the user sees and may do next. */
@Stable
class CaptureState(
    private val permissions: PermissionSource,
    private val clock: TimeSource,
) {
    val permissionStatus: PermissionStatus get() = permissions.status

    var mode by mutableStateOf(CaptureMode.Video)
        private set

    var isRecording by mutableStateOf(false)
        private set

    /** Time since recording started; zero when not recording. */
    var elapsed by mutableStateOf(Duration.ZERO)
        private set

    private var startedAt: TimeMark? = null

    /** Switching mode during a recording would cut what is being captured. */
    val canChangeMode: Boolean get() = !isRecording

    fun selectMode(mode: CaptureMode) {
        if (canChangeMode) this.mode = mode
    }

    /** Nothing is written yet: recording only switches the display and runs the chronometer. */
    fun toggleRecording() {
        startedAt = if (isRecording) null else clock.markNow()
        elapsed = Duration.ZERO
        isRecording = !isRecording
    }

    /** Keeps [elapsed] up to date while recording, waking once per displayed second. */
    suspend fun runChronometer() {
        while (true) {
            elapsed = startedAt?.elapsedNow() ?: Duration.ZERO
            delay(1_000 - elapsed.inWholeMilliseconds % 1_000)
        }
    }
}

@Composable
fun rememberCaptureState(permissions: PermissionSource, clock: TimeSource): CaptureState =
    remember(permissions, clock) { CaptureState(permissions, clock) }

/** Chronometer text: `mm:ss`, then `h:mm:ss` past one hour. */
internal fun formatElapsed(elapsed: Duration): String = elapsed.toComponents { hours, minutes, seconds, _ ->
    if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
}
