package io.github.acar_black_box.app.capture

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.acar_black_box.app.recording.CaptureMode
import io.github.acar_black_box.app.recording.StopReason
import io.github.acar_black_box.app.upload.UploadStatus
import io.github.acar_black_box.app.upload.WaitCause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

@RunWith(AndroidJUnit4::class)
class CaptureScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val permissions = FakePermissionSource()
    private val clock = TestTimeSource()
    private var recording = FakeRecordingControl(clock)
    private var settingsOpened = 0
    private var uploads by mutableStateOf(UploadStatus())

    private fun showCaptureScreen() {
        compose.setContent {
            CaptureScreen(
                permissions = permissions,
                recording = recording,
                uploads = uploads,
                viewfinder = { modifier -> Box(modifier.testTag(VIEWFINDER)) },
                onOpenSettings = { settingsOpened++ },
            )
        }
    }

    @Test
    fun `on first launch it explains the camera, the microphone and the notifications before asking Android`() {
        showCaptureScreen()

        compose.onNodeWithText("Camera", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Microphone", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Notifications", substring = true).assertIsDisplayed()
        compose.waitForIdle()
        assertEquals(0, permissions.requests)

        compose.onNodeWithText("Continue").performClick()

        assertEquals(1, permissions.requests)
    }

    @Test
    fun `when the user refuses, it explains why and offers to open Android settings`() {
        showCaptureScreen()

        permissions.answer(granted = false)

        compose.onNodeWithText("ACAR needs the camera and the microphone", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Open settings").performClick()
        assertTrue(permissions.settingsOpened)
        compose.onNodeWithTag(VIEWFINDER).assertDoesNotExist()
    }

    @Test
    fun `after granting in Android settings, coming back shows the viewfinder`() {
        showCaptureScreen()
        permissions.answer(granted = false)

        permissions.grantInSettings()
        leaveAndComeBack()

        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
    }

    @Test
    fun `without notifications, the user can still film in Video`() {
        showCaptureScreenWithPermissions(notifications = NotificationStatus.Denied)

        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
        compose.onNodeWithContentDescription("Start recording").assertIsEnabled().performClick()

        assertEquals(listOf(CaptureMode.Video), recording.starts)
    }

    @Test
    fun `audio mode replaces the viewfinder with a black screen and a microphone icon`() {
        showCaptureScreenWithPermissions()
        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()

        compose.onNodeWithText("Audio").performClick()

        compose.onNodeWithTag(VIEWFINDER).assertDoesNotExist()
        compose.onNodeWithContentDescription("Audio mode").assertIsDisplayed()

        compose.onNodeWithText("Video").performClick()

        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
        compose.onNodeWithContentDescription("Audio mode").assertDoesNotExist()
    }

    @Test
    fun `without notifications, choosing Audio explains why they are needed and asks Android again`() {
        showCaptureScreenWithPermissions(notifications = NotificationStatus.Denied)

        compose.onNodeWithText("Audio").performClick()

        compose.onNodeWithText("the notification is the only sign", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
        compose.onNodeWithText("Allow notifications").performClick()
        assertEquals(1, permissions.notificationRequests)

        permissions.answerNotifications(granted = true)

        compose.onNodeWithContentDescription("Audio mode").assertIsDisplayed()
        compose.onNodeWithText("the notification is the only sign", substring = true).assertDoesNotExist()
    }

    @Test
    fun `without notifications, the user may give up on Audio and stay in Video`() {
        showCaptureScreenWithPermissions(notifications = NotificationStatus.Denied)
        compose.onNodeWithText("Audio").performClick()

        compose.onNodeWithText("Cancel").performClick()

        compose.onNodeWithText("the notification is the only sign", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
        assertEquals(0, permissions.notificationRequests)
    }

    @Test
    fun `once Android no longer asks, choosing Audio explains why then opens Android settings`() {
        showCaptureScreenWithPermissions(notifications = NotificationStatus.DeniedForGood)

        compose.onNodeWithText("Audio").performClick()

        compose.onNodeWithText("the notification is the only sign", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Open settings").performClick()
        assertTrue(permissions.settingsOpened)
        assertEquals(0, permissions.notificationRequests)
    }

    @Test
    fun `in Audio, the record button starts an Audio Recording`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithText("Audio").performClick()
        compose.onNodeWithContentDescription("Start recording").assertIsEnabled().performClick()

        assertEquals(listOf(CaptureMode.Audio), recording.starts)
        compose.onNodeWithContentDescription("Stop recording").assertIsDisplayed()
        compose.onNodeWithContentDescription("Audio mode").assertIsDisplayed()
    }

    @Test
    fun `choosing a mode hands it to the recorder, which opens or closes the camera`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithText("Audio").performClick()
        assertEquals(CaptureMode.Audio, recording.selectedMode)

        compose.onNodeWithText("Video").performClick()
        assertEquals(CaptureMode.Video, recording.selectedMode)
    }

    @Test
    fun `the screen opens on the mode the recorder remembers from the last launch`() {
        recording = FakeRecordingControl(clock, remembered = CaptureMode.Audio)

        showCaptureScreenWithPermissions()

        compose.onNodeWithContentDescription("Audio mode").assertIsDisplayed()
        compose.onNodeWithTag(VIEWFINDER).assertDoesNotExist()
        compose.onNodeWithText("the notification is the only sign", substring = true).assertDoesNotExist()
    }

    @Test
    fun `remembered in Audio but without notifications, the screen opens on why they are needed`() {
        recording = FakeRecordingControl(clock, remembered = CaptureMode.Audio)

        showCaptureScreenWithPermissions(notifications = NotificationStatus.Denied)

        compose.onNodeWithText("the notification is the only sign", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow notifications").performClick()
        permissions.answerNotifications(granted = true)

        compose.onNodeWithText("the notification is the only sign", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Audio mode").assertIsDisplayed()
        assertEquals(CaptureMode.Audio, recording.selectedMode)
    }

    @Test
    fun `remembered in Audio but without notifications, giving up on Audio switches to Video`() {
        recording = FakeRecordingControl(clock, remembered = CaptureMode.Audio)
        showCaptureScreenWithPermissions(notifications = NotificationStatus.Denied)

        compose.onNodeWithText("Cancel").performClick()

        compose.onNodeWithText("the notification is the only sign", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
        assertEquals(CaptureMode.Video, recording.selectedMode)
    }

    @Test
    fun `the record button starts a Recording, and a second press stops it`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithContentDescription("Start recording").performClick()

        assertEquals(listOf(CaptureMode.Video), recording.starts)
        compose.onNodeWithContentDescription("Stop recording").assertIsDisplayed().performClick()
        assertEquals(1, recording.stops)
        compose.onNodeWithContentDescription("Start recording").assertIsDisplayed()
    }

    @Test
    fun `the chronometer follows the start of the Recording as the recorder reports it`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithContentDescription("Start recording").performClick()
        compose.onNodeWithText("00:00").assertIsDisplayed()

        timePasses(3.seconds)
        compose.onNodeWithText("00:03").assertIsDisplayed()

        timePasses(62.seconds)
        compose.onNodeWithText("01:05").assertIsDisplayed()

        compose.onNodeWithContentDescription("Stop recording").performClick()
        compose.onNodeWithText("01:05").assertDoesNotExist()
    }

    @Test
    fun `reopening the app during a Recording shows that Recording, chronometer up to date`() {
        permissions.answer(granted = true)
        recording.startedElsewhere(CaptureMode.Video, ago = 65.seconds)

        showCaptureScreen()

        compose.onNodeWithText("01:05").assertIsDisplayed()
        compose.onNodeWithContentDescription("Stop recording").assertIsDisplayed()
        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
    }

    @Test
    fun `the mode cannot be changed while recording`() {
        showCaptureScreenWithPermissions()
        compose.onNodeWithContentDescription("Start recording").performClick()

        compose.onNodeWithText("Audio").assertIsNotEnabled().performClick()

        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()

        compose.onNodeWithContentDescription("Stop recording").performClick()
        compose.onNodeWithText("Audio").assertIsEnabled()
    }

    @Test
    fun `when storage runs low, the screen says why the Recording stopped`() {
        showCaptureScreenWithPermissions()
        compose.onNodeWithContentDescription("Start recording").performClick()

        recording.stoppedBy(StopReason.LowStorage)

        compose.onNodeWithText("the phone is almost full", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Start recording").assertIsDisplayed()
    }

    @Test
    fun `when the camera or an encoder fails, the screen says why the Recording stopped`() {
        showCaptureScreenWithPermissions()
        compose.onNodeWithContentDescription("Start recording").performClick()

        recording.stoppedBy(StopReason.Failure)

        compose.onNodeWithText("the camera or the encoder failed", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Start recording").performClick()
        compose.onNodeWithText("the camera or the encoder failed", substring = true).assertDoesNotExist()
    }

    @Test
    fun `when the microphone or an encoder fails in Audio, the screen speaks of the microphone`() {
        showCaptureScreenWithPermissions()
        compose.onNodeWithText("Audio").performClick()
        compose.onNodeWithContentDescription("Start recording").performClick()

        recording.stoppedBy(StopReason.Failure)

        compose.onNodeWithText("the microphone or the encoder failed", substring = true).assertIsDisplayed()
        compose.onNodeWithText("camera", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "fr")
    fun `on a phone in French, a failure says what failed, in French`() {
        showCaptureScreenWithPermissions()
        compose.onNodeWithContentDescription("Démarrer l’enregistrement").performClick()
        recording.stoppedBy(StopReason.Failure)
        compose.onNodeWithText("la caméra ou l’encodage a lâché", substring = true).assertIsDisplayed()

        compose.onNodeWithText("Audio").performClick()
        compose.onNodeWithContentDescription("Démarrer l’enregistrement").performClick()
        recording.stoppedBy(StopReason.Failure)

        compose.onNodeWithText("le micro ou l’encodage a lâché", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a settings gear is on the viewfinder screen, like in any camera app`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithContentDescription("Settings").assertIsDisplayed().performClick()

        assertEquals(1, settingsOpened)
    }

    @Test
    fun `while nothing waits to be sent, nothing on the screen mentions a server, sending or pairing`() {
        showCaptureScreen()
        val seen = mutableSetOf<String>()

        seen += everythingOnScreen()
        permissions.answer(granted = true)
        permissions.answerNotifications(granted = false)
        seen += everythingOnScreen()
        compose.onNodeWithContentDescription("Start recording").performClick()
        seen += everythingOnScreen()
        recording.stoppedBy(StopReason.LowStorage)
        seen += everythingOnScreen()
        recording.stoppedBy(StopReason.Failure)
        seen += everythingOnScreen()
        compose.onNodeWithText("Audio").performClick()
        seen += everythingOnScreen()
        permissions.answerNotifications(granted = true)
        seen += everythingOnScreen()

        assertTrue("the screen shows nothing to check", seen.isNotEmpty())
        val revealing = seen.filter { text -> REVEALING_WORDS.any { text.contains(it, ignoreCase = true) } }
        assertTrue("revealing texts: $revealing", revealing.isEmpty())
    }

    @Test
    fun `when nothing waits to be sent, the viewfinder says nothing about it`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithText("Segment", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the viewfinder tells how many Segments wait, during a Recording or not`() {
        showCaptureScreenWithPermissions()

        uploads = UploadStatus(waiting = 1)
        compose.onNodeWithText("1 Segment waiting").assertIsDisplayed()

        compose.onNodeWithContentDescription("Start recording").performClick()
        uploads = UploadStatus(waiting = 12)
        compose.onNodeWithText("12 Segments waiting").assertIsDisplayed()

        uploads = UploadStatus()
        compose.onNodeWithText("Segment", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the viewfinder tells why Segments wait, when it is known`() {
        showCaptureScreenWithPermissions()
        val causes = mapOf(
            WaitCause.NoNetwork to "3 Segments waiting · no network",
            WaitCause.ServerFull to "3 Segments waiting · server full",
            WaitCause.ServerOutdated to "3 Segments waiting · server needs an update",
            WaitCause.PhoneUnknown to "3 Segments waiting · server no longer recognizes this phone",
        )

        causes.forEach { (cause, text) ->
            uploads = UploadStatus(waiting = 3, cause = cause)
            compose.onNodeWithText(text).assertIsDisplayed()
        }
    }

    @Test
    fun `the viewfinder counts refused Segments apart`() {
        showCaptureScreenWithPermissions()

        uploads = UploadStatus(waiting = 2, refused = 1)
        compose.onNodeWithText("2 Segments waiting · 1 Segment refused").assertIsDisplayed()

        uploads = UploadStatus(refused = 4)
        compose.onNodeWithText("4 Segments refused").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "fr")
    fun `on a phone in French, the line of Segments waiting speaks French`() {
        showCaptureScreenWithPermissions()

        uploads = UploadStatus(waiting = 3, refused = 2, cause = WaitCause.ServerFull)

        compose.onNodeWithText("3 Segments en attente · serveur plein · 2 Segments refusés").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "fr")
    fun `on a phone in French, the screen speaks French`() {
        showCaptureScreen()
        compose.onNodeWithText("Continuer").assertIsDisplayed()

        permissions.answer(granted = true)
        compose.onNodeWithText("Vidéo").assertIsDisplayed()
        compose.onNodeWithContentDescription("Démarrer l’enregistrement").assertIsDisplayed()
        compose.onNodeWithContentDescription("Réglages").assertIsDisplayed()

        permissions.answer(granted = false)
        compose.onNodeWithText("Ouvrir les réglages").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "de")
    fun `on a phone in another language, the screen speaks English`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithText("Video").assertIsDisplayed()
        compose.onNodeWithContentDescription("Start recording").assertIsDisplayed()

        permissions.answer(granted = false)
        compose.onNodeWithText("Open settings").assertIsDisplayed()
    }

    /** Every text and content description a person or a screen reader could perceive. */
    private fun everythingOnScreen(): List<String> =
        compose.onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { node ->
                node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } +
                    node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } +
                    listOfNotNull(node.config.getOrNull(SemanticsProperties.StateDescription))
            }

    private fun timePasses(duration: Duration) {
        clock += duration
        compose.mainClock.advanceTimeBy(duration.inWholeMilliseconds)
    }

    private fun showCaptureScreenWithPermissions(notifications: NotificationStatus = NotificationStatus.Granted) {
        permissions.answer(granted = true)
        permissions.answerNotifications(granted = notifications == NotificationStatus.Granted)
        if (notifications == NotificationStatus.DeniedForGood) permissions.answerNotifications(granted = false)
        showCaptureScreen()
    }

    private fun leaveAndComeBack() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    private companion object {
        const val VIEWFINDER = "viewfinder"
        val REVEALING_WORDS = listOf(
            "server", "serveur", "upload", "send", "envoi", "envoy", "pair", "appair", "sync", "cloud",
        )
    }
}
