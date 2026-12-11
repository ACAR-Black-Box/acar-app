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

/**
 * State of the capture screen: what the user sees and may do next. The mode chosen is the
 * recorder's, which remembers it from one launch to the next.
 */
@Stable
class CaptureState(
    private val permissions: PermissionSource,
    private val recording: RecordingControl,
) {
    val permissionStatus: PermissionStatus get() = permissions.status

    /** The running Recording's mode, or the one chosen for the next. */
    val mode: CaptureMode get() = (recording.state as? RecordingState.Recording)?.mode ?: recording.selectedMode

    val isRecording: Boolean get() = recording.state is RecordingState.Recording

    /** When the running Recording started; null when not recording. */
    val startedAt: TimeMark? get() = (recording.state as? RecordingState.Recording)?.startedAt

    /** Time since the Recording started; zero when not recording. */
    var elapsed by mutableStateOf(Duration.ZERO)
        private set

    /** Switching mode during a recording would cut what is being captured. */
    val canChangeMode: Boolean get() = !isRecording

    /** Why the last Recording stopped, when the user did not stop it. */
    val stopMessage: StopReason?
        get() = (recording.state as? RecordingState.Stopped)?.reason?.takeIf { it != StopReason.User }

    /**
     * The user chose Audio without notifications, or the app opens in Audio since they were turned
     * off: the screen explains why they are needed. In Audio, black screen and phone in a pocket,
     * the notification is the only sign that it records.
     */
    val isExplainingAudio: Boolean get() = explainingAudio && !isRecording

    private var explainingAudio by mutableStateOf(
        recording.selectedMode == CaptureMode.Audio && permissions.notifications != NotificationStatus.Granted,
    )

    /** Android will no longer ask for notifications: only its settings can grant them. */
    val notificationsDeniedForGood: Boolean get() = permissions.notifications == NotificationStatus.DeniedForGood

    fun selectMode(mode: CaptureMode) {
        if (!canChangeMode) return
        if (mode == CaptureMode.Audio && permissions.notifications != NotificationStatus.Granted) {
            explainingAudio = true
        } else {
            recording.selectMode(mode)
        }
    }

    /** From the Audio explanation: asks Android again, or opens its settings once it no longer asks. */
    fun allowNotifications() {
        if (notificationsDeniedForGood) permissions.openSettings() else permissions.requestNotifications()
    }

    /** Gives up on Audio: the app opened in it goes back to Video. */
    fun cancelAudio() {
        explainingAudio = false
        if (recording.selectedMode == CaptureMode.Audio) recording.selectMode(CaptureMode.Video)
    }

    /** Switches to Audio once the notifications the user was asked for are granted. */
    fun onNotificationsChanged() {
        if (explainingAudio && permissions.notifications == NotificationStatus.Granted) {
            explainingAudio = false
            recording.selectMode(CaptureMode.Audio)
        }
    }

    fun toggleRecording() {
        if (isRecording) recording.stop() else recording.start(mode)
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
