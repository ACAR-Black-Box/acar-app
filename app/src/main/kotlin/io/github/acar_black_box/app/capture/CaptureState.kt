package io.github.acar_black_box.app.capture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.acar_black_box.app.recording.CaptureMode
import io.github.acar_black_box.app.recording.StopReason
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.TimeMark

/** State of the capture screen: what the user sees and may do next. */
@Stable
class CaptureState(
    private val permissions: PermissionSource,
    private val recording: RecordingControl,
) {
    val permissionStatus: PermissionStatus get() = permissions.status

    private var selectedMode by mutableStateOf(CaptureMode.Video)

    /** The running Recording's mode, or the one chosen for the next. */
    val mode: CaptureMode get() = (recording.state as? RecordingState.Recording)?.mode ?: selectedMode

    val isRecording: Boolean get() = recording.state is RecordingState.Recording

    /** When the running Recording started; null when not recording. */
    val startedAt: TimeMark? get() = (recording.state as? RecordingState.Recording)?.startedAt

    /** Time since the Recording started; zero when not recording. */
    var elapsed by mutableStateOf(Duration.ZERO)
        private set

    /** Switching mode during a recording would cut what is being captured. */
    val canChangeMode: Boolean get() = !isRecording

    /** Whether there is a key to seal Segments with; without one the app does not record, and says so. */
    val hasKey: Boolean get() = recording.hasKey

    /** Sound-only recording does not exist yet (#11), nor recording without a key: never pretend to record. */
    val canRecord: Boolean get() = isRecording || (mode == CaptureMode.Video && hasKey)

    /** Why the last Recording stopped, when the user did not stop it. */
    val stopMessage: StopReason?
        get() = (recording.state as? RecordingState.Stopped)?.reason?.takeIf { it != StopReason.User }

    /**
     * The user chose Audio without notifications: the screen explains why they are needed. In Audio,
     * black screen and phone in a pocket, the notification is the only sign that it records.
     */
    var isExplainingAudio by mutableStateOf(false)
        private set

    /** Android will no longer ask for notifications: only its settings can grant them. */
    val notificationsDeniedForGood: Boolean get() = permissions.notifications == NotificationStatus.DeniedForGood

    fun selectMode(mode: CaptureMode) {
        if (!canChangeMode) return
        if (mode == CaptureMode.Audio && permissions.notifications != NotificationStatus.Granted) {
            isExplainingAudio = true
        } else {
            selectedMode = mode
        }
    }

    /** From the Audio explanation: asks Android again, or opens its settings once it no longer asks. */
    fun allowNotifications() {
        if (notificationsDeniedForGood) permissions.openSettings() else permissions.requestNotifications()
    }

    fun cancelAudio() {
        isExplainingAudio = false
    }

    /** Switches to Audio once the notifications the user was asked for are granted. */
    fun onNotificationsChanged() {
        if (isExplainingAudio && permissions.notifications == NotificationStatus.Granted) {
            isExplainingAudio = false
            selectedMode = CaptureMode.Audio
        }
    }

    fun toggleRecording() {
        when {
            isRecording -> recording.stop()
            canRecord -> recording.start(mode)
        }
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
fun rememberCaptureState(permissions: PermissionSource, recording: RecordingControl): CaptureState =
    remember(permissions, recording) { CaptureState(permissions, recording) }

/** Chronometer text: `mm:ss`, then `h:mm:ss` past one hour. */
internal fun formatElapsed(elapsed: Duration): String = elapsed.toComponents { hours, minutes, seconds, _ ->
    if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
}
