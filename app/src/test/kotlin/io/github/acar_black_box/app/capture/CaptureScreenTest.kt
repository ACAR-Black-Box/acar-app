package io.github.acar_black_box.app.capture

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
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

    private fun showCaptureScreen() {
        compose.setContent {
            CaptureScreen(
                permissions = permissions,
                clock = clock,
                viewfinder = { modifier -> Box(modifier.testTag(VIEWFINDER)) },
            )
        }
    }

    @Test
    fun `on first launch it asks for the camera and the microphone`() {
        showCaptureScreen()

        compose.waitForIdle()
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
    fun `the record button starts a chronometer that follows the clock, and a second press stops it`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithContentDescription("Start recording").performClick()

        compose.onNodeWithContentDescription("Stop recording").assertIsDisplayed()
        compose.onNodeWithText("00:00").assertIsDisplayed()

        timePasses(3.seconds)
        compose.onNodeWithText("00:03").assertIsDisplayed()

        timePasses(62.seconds)
        compose.onNodeWithText("01:05").assertIsDisplayed()

        compose.onNodeWithContentDescription("Stop recording").performClick()

        compose.onNodeWithContentDescription("Start recording").assertIsDisplayed()
        compose.onNodeWithText("01:05").assertDoesNotExist()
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
    fun `a settings gear is on the viewfinder screen, like in any camera app`() {
        showCaptureScreenWithPermissions()

        compose.onNodeWithContentDescription("Settings").assertIsDisplayed().assertHasClickAction()
    }

    @Test
    fun `nothing on the viewfinder screen mentions a server, sending or pairing`() {
        showCaptureScreenWithPermissions()
        val seen = mutableSetOf<String>()

        seen += everythingOnScreen()
        compose.onNodeWithContentDescription("Start recording").performClick()
        seen += everythingOnScreen()
        compose.onNodeWithContentDescription("Stop recording").performClick()
        compose.onNodeWithText("Audio").performClick()
        seen += everythingOnScreen()
        compose.onNodeWithContentDescription("Start recording").performClick()
        seen += everythingOnScreen()

        assertTrue("the screen shows nothing to check", seen.isNotEmpty())
        val revealing = seen.filter { text -> REVEALING_WORDS.any { text.contains(it, ignoreCase = true) } }
        assertTrue("revealing texts: $revealing", revealing.isEmpty())
    }

    @Test
    @Config(qualifiers = "fr")
    fun `on a phone in French, the screen speaks French`() {
        showCaptureScreenWithPermissions()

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

    private fun showCaptureScreenWithPermissions() {
        permissions.answer(granted = true)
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
