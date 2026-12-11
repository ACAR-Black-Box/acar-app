package io.github.acar_black_box.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import io.github.acar_black_box.app.capture.CameraStatus
import io.github.acar_black_box.app.recording.Hpke
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import java.net.URLEncoder
import java.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import io.github.acar_black_box.app.recording.CaptureMode
import io.github.acar_black_box.app.recording.RecordingStart
import io.github.acar_black_box.app.recording.StoredRecording
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.PredefinedAeadParameters
import io.github.acar_black_box.app.capture.FakePermissionSource
import io.github.acar_black_box.app.capture.FakeRecordingControl
import io.github.acar_black_box.app.pairing.AppPairing
import io.github.acar_black_box.app.pairing.IncomingLinks
import io.github.acar_black_box.app.pairing.PairingClient
import io.github.acar_black_box.app.pairing.PairingStore
import io.github.acar_black_box.app.pairing.newHttpClient
import io.github.acar_black_box.app.recording.SegmentQueue
import io.github.acar_black_box.app.upload.SegmentUploader
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.TestTimeSource

@RunWith(AndroidJUnit4::class)
class RootScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val permissions = FakePermissionSource()
    private val recording = FakeRecordingControl(TestTimeSource())
    private val links = IncomingLinks()
    private val scanner = FakeQrScanner()
    private val openedUris = mutableListOf<String>()

    /** Stands in for the Keystore, which Robolectric does not have. */
    private val aead: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM).getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    private val segmentFolder by lazy { folder.newFolder("recordings") }
    private val pairingFile by lazy { File(folder.root, "pairing") }

    @Before
    fun startServer() {
        server.start()
    }

    @After
    fun stopServer() {
        server.close()
    }

    private var app: AppPairing? by mutableStateOf(null)
    private lateinit var uploader: SegmentUploader

    /** A new launch of the app: everything is read again from storage. */
    private fun launchApp() {
        app = AppPairing(
            store = PairingStore(pairingFile, aead),
            client = PairingClient(newHttpClient(), model = "Google Pixel 9", appVersion = "1.2.3"),
            segments = SegmentQueue(segmentFolder),
            clock = Clock.fixed(PAIRED_AT, ZoneOffset.UTC),
        )
        uploader = SegmentUploader(SegmentQueue(segmentFolder), app!!, newHttpClient())
        if (contentSet) return
        contentSet = true
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides RecordingUriHandler()) {
                val pairing = app ?: return@CompositionLocalProvider
                key(pairing) {
                    RootScreen(
                        pairing = pairing,
                        permissions = permissions,
                        recording = recording,
                        uploads = uploader.status,
                        links = links,
                        viewfinder = { modifier -> Box(modifier.testTag(VIEWFINDER)) },
                        qrScanner = scanner.slot,
                    )
                }
            }
        }
    }

    private var contentSet = false

    @Test
    fun `on first launch the app asks to pair with a server, and shows no viewfinder`() {
        launchApp()

        compose.onNodeWithText("Pair with your server").assertIsDisplayed()
        compose.onNodeWithText("Scan the QR code").assertIsDisplayed()
        compose.onNodeWithTag(VIEWFINDER).assertDoesNotExist()
    }

    @Test
    fun `the pairing screen links to the server installation tutorial`() {
        launchApp()

        compose.onNodeWithText("How to install the server").performClick()

        assertEquals(listOf(SERVER_TUTORIAL), openedUris)
    }

    @Test
    fun `scanning asks Android for the camera alone, then shows the scanner once granted`() {
        launchApp()

        compose.onNodeWithText("Scan the QR code").performClick()

        assertEquals(1, permissions.cameraRequests)
        assertEquals(0, permissions.requests)
        compose.onNodeWithTag(FakeQrScanner.TAG).assertDoesNotExist()

        permissions.answerCamera(granted = true)

        compose.onNodeWithTag(FakeQrScanner.TAG).assertIsDisplayed()
    }

    @Test
    fun `when the camera is refused, the screen says so and points to the Pairing link`() {
        launchApp()

        compose.onNodeWithText("Scan the QR code").performClick()
        permissions.answerCamera(granted = false)

        compose.onNodeWithText("Without the camera", substring = true).assertIsDisplayed()
        compose.onNodeWithText("open the pairing link directly on this phone", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(FakeQrScanner.TAG).assertDoesNotExist()
    }

    @Test
    fun `once Android no longer asks for the camera, the button opens Android settings`() {
        launchApp()
        compose.onNodeWithText("Scan the QR code").performClick()
        permissions.answerCamera(granted = false)
        compose.onNodeWithText("Scan the QR code").performClick()
        permissions.answerCamera(granted = false)

        compose.onNodeWithText("Open settings").performClick()

        assertTrue(permissions.settingsOpened)
        assertEquals(2, permissions.cameraRequests)
    }

    @Test
    fun `a scanned QR code shows the full address of the server, and nothing is sent before confirming`() {
        launchApp()

        scan(pairingLink())

        compose.onNodeWithText("Pair with this server?").assertIsDisplayed()
        compose.onNodeWithText(address).assertIsDisplayed()
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `cancelling the confirmation sends nothing and goes back to the pairing screen`() {
        launchApp()
        scan(pairingLink())

        compose.onNodeWithText("Cancel").performClick()

        compose.onNodeWithText("Pair with your server").assertIsDisplayed()
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `confirming pairs the phone, then explains only the missing permissions, then shows the viewfinder`() {
        server.enqueue(MockResponse.Builder().code(201).body("""{"name":"Pixel de Camille"}""").build())
        launchApp()
        scan(pairingLink(token = "jeton-du-qr"))

        compose.onNodeWithText("Pair").performClick()

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/pairing", request.url.encodedPath)
        val json = JSONObject(request.body!!.utf8())
        assertEquals("jeton-du-qr", json.getString("pairing_token"))
        assertEquals("Google Pixel 9", json.getString("model"))
        assertEquals("1.2.3", json.getString("app_version"))
        assertEquals(32, Base64.getUrlDecoder().decode(json.getString("upload_token")).size)
        assertFalse("base64url without padding", json.getString("upload_token").contains('='))

        waitForText("Before you start")
        compose.onNodeWithText("Microphone", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Camera", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Continue").performClick()
        assertEquals(1, permissions.requests)

        permissions.answer(granted = true)

        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
    }

    @Test
    fun `each attempt draws a new Upload token`() {
        server.enqueue(MockResponse.Builder().code(400).body("""{"error":"pairing_invalid"}""").build())
        server.enqueue(MockResponse.Builder().code(400).body("""{"error":"pairing_invalid"}""").build())
        launchApp()

        scan(pairingLink())
        compose.onNodeWithText("Pair").performClick()
        waitForText("has expired", substring = true)
        compose.onNodeWithText("Scan a new QR code").performClick()
        compose.waitForIdle()
        scanner.reads(pairingLink())
        compose.onNodeWithText("Pair").performClick()

        val first = JSONObject(server.takeRequest().body!!.utf8()).getString("upload_token")
        val second = JSONObject(server.takeRequest().body!!.utf8()).getString("upload_token")
        assertNotEquals(first, second)
    }

    @Test
    fun `a server answering that the request was already made also pairs the phone`() {
        server.enqueue(MockResponse.Builder().code(200).body("""{"name":"Pixel de Camille"}""").build())
        permissions.answer(granted = true)
        launchApp()

        scan(pairingLink())
        compose.onNodeWithText("Pair").performClick()

        waitForTag(VIEWFINDER)
    }

    @Test
    fun `a QR code that expired or was already used asks for a new one`() {
        server.enqueue(MockResponse.Builder().code(400).body("""{"error":"pairing_invalid"}""").build())
        launchApp()
        scan(pairingLink())

        compose.onNodeWithText("Pair").performClick()

        waitForText("This QR code has expired or was already used: show a new one on the server.")
        compose.onNodeWithText("Scan a new QR code").performClick()
        compose.onNodeWithTag(FakeQrScanner.TAG).assertIsDisplayed()
    }

    @Test
    fun `a QR code that is not an ACAR server's says so`() {
        launchApp()

        scan("https://exemple.fr/menu")

        compose.onNodeWithText("This QR code is not one of an ACAR server.").assertIsDisplayed()
        compose.onNodeWithText("Scan the QR code").assertIsDisplayed()
    }

    @Test
    fun `a QR code from a newer server asks to update ACAR`() {
        launchApp()

        scan("acar://pair?v=2&u=https%3A%2F%2Facar.exemple.fr")

        compose.onNodeWithText("This QR code comes from a newer server: update ACAR.").assertIsDisplayed()
    }

    @Test
    fun `an unreachable server shows the full address tried, with advice on the network`() {
        launchApp()
        val unreachable = address
        server.close()
        scan(pairingLink())

        compose.onNodeWithText("Pair").performClick()

        waitForText("Cannot reach $unreachable from this phone", substring = true)
        compose.onNodeWithText("same network or the same tailnet", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Retry").assertIsDisplayed()
    }

    @Test
    fun `any other answer shows the server's error code, or else the HTTP status`() {
        server.enqueue(MockResponse.Builder().code(500).body("""{"error":"internal_error"}""").build())
        server.enqueue(MockResponse.Builder().code(502).body("<html>Bad Gateway</html>").build())
        launchApp()
        scan(pairingLink())

        compose.onNodeWithText("Pair").performClick()
        waitForText("The server refused the pairing (error internal_error).")

        compose.onNodeWithText("Retry").performClick()
        waitForText("The server refused the pairing (error 502).")
    }

    @Test
    fun `when the answer gets lost, Retry sends exactly the same request and pairs the phone`() {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        server.enqueue(MockResponse.Builder().code(200).body("""{"name":"Pixel de Camille"}""").build())
        permissions.answer(granted = true)
        launchApp()
        scan(pairingLink())

        compose.onNodeWithText("Pair").performClick()
        waitForText("Retry")
        compose.onNodeWithText("Retry").performClick()

        waitForTag(VIEWFINDER)
        assertEquals(server.takeRequest().body!!.utf8(), server.takeRequest().body!!.utf8())
    }

    @Test
    fun `a Pairing link opened on the phone also asks for confirmation, without the camera`() {
        launchApp()

        links.receive(pairingLink())

        compose.onNodeWithText("Pair with this server?").assertIsDisplayed()
        compose.onNodeWithText(address).assertIsDisplayed()
        assertEquals(0, permissions.cameraRequests)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `once paired, a Pairing link changes nothing and says ACAR is already paired`() {
        launchPaired()

        links.receive(pairingLink(token = "un-autre-jeton"))

        compose.onNodeWithText("ACAR is already paired. Unpair it in the settings to change.").assertIsDisplayed()
        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
        compose.onNodeWithText("Pair with this server?").assertDoesNotExist()
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a Pairing link during a Recording does not interrupt it`() {
        launchPaired()
        compose.onNodeWithContentDescription("Start recording").performClick()

        links.receive(pairingLink(token = "un-autre-jeton"))

        compose.onNodeWithText("ACAR is already paired", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Stop recording").assertIsDisplayed()
        assertEquals(0, recording.stops)
    }

    @Test
    fun `the Pairing survives a new launch of the app`() {
        launchPaired()

        launchApp()

        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
        compose.onNodeWithText("Pair with your server").assertDoesNotExist()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Pixel de Camille", substring = true).assertIsDisplayed()
    }

    @Test
    fun `the gear opens the settings, and Back returns to the viewfinder`() {
        launchPaired()

        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithTag(VIEWFINDER).assertDoesNotExist()
        compose.onNodeWithText("Unpair").assertIsDisplayed()

        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithTag(VIEWFINDER).assertIsDisplayed()
    }

    @Test
    fun `the settings show the masked address, the device's name and since when, never the full address`() {
        launchPaired()

        compose.onNodeWithContentDescription("Settings").performClick()

        compose.onNodeWithText("Paired with http://***** as “Pixel de Camille” since Dec 11, 2026.").assertIsDisplayed()
        val revealing = everythingOnScreen().filter { it.contains("localhost") || it.contains(server.port.toString()) }
        assertTrue("the address shows in: $revealing", revealing.isEmpty())
    }

    @Test
    @Config(qualifiers = "fr")
    fun `on a phone in French, the settings speak French`() {
        launchPaired(pairButton = "Appairer", scanButton = "Scanner le QR code")

        compose.onNodeWithContentDescription("Réglages").performClick()

        compose.onNodeWithText("Appairé avec http://***** en tant que « Pixel de Camille » depuis le 11 déc. 2026.").assertIsDisplayed()
        compose.onNodeWithText("Se désappairer").assertIsDisplayed()
    }

    @Test
    fun `unpairing is disabled during a Recording, with the reason`() {
        launchPaired()
        compose.onNodeWithContentDescription("Start recording").performClick()

        compose.onNodeWithContentDescription("Settings").performClick()

        compose.onNodeWithText("Unpair").assertIsNotEnabled()
        compose.onNodeWithText("Stop the recording to unpair.").assertIsDisplayed()
    }

    @Test
    fun `unpairing warns how many Segments would be lost, then erases them and goes back to the pairing screen`() {
        launchPaired()
        segmentsWaiting(3)
        compose.onNodeWithContentDescription("Settings").performClick()

        compose.onNodeWithText("Unpair").performClick()

        waitForText("3 Segments not yet sent will be lost.", substring = true)
        compose.onNodeWithText("revoke this device", substring = true).assertIsDisplayed()
        compose.onNode(hasText("Unpair") and hasAnyAncestor(isDialog())).performClick()

        waitForText("Pair with your server")
        assertEquals(emptyList<StoredRecording>(), SegmentQueue(segmentFolder).recordings())
        compose.onNodeWithTag(VIEWFINDER).assertDoesNotExist()

        launchApp()
        compose.onNodeWithText("Pair with your server").assertIsDisplayed()
    }

    @Test
    fun `without Segments waiting, unpairing reminds that the phone will not record until paired again`() {
        launchPaired()
        compose.onNodeWithContentDescription("Settings").performClick()

        compose.onNodeWithText("Unpair").performClick()

        waitForText("This phone will not be able to record until it is paired again.", substring = true)
        compose.onNodeWithText("revoke this device", substring = true).assertIsDisplayed()
    }

    @Test
    fun `cancelling the unpairing keeps the Pairing and the Segments`() {
        launchPaired()
        segmentsWaiting(2)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Unpair").performClick()
        waitForText("2 Segments not yet sent will be lost.", substring = true)

        compose.onNodeWithText("Cancel").performClick()

        compose.onNodeWithText("Paired with", substring = true).assertIsDisplayed()
        assertEquals(2, SegmentQueue(segmentFolder).recordings().single().segments.size)
    }

    @Test
    fun `after unpairing, the app pairs again from the start`() {
        launchPaired()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Unpair").performClick()
        waitForText("This phone will not be able to record", substring = true)
        compose.onNode(hasText("Unpair") and hasAnyAncestor(isDialog())).performClick()
        waitForText("Pair with your server")
        server.enqueue(MockResponse.Builder().code(201).body("""{"name":"Pixel de Dominique"}""").build())

        scan(pairingLink(token = "nouveau-jeton"))
        compose.onNodeWithText("Pair").performClick()

        waitForTag(VIEWFINDER)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Pixel de Dominique", substring = true).assertIsDisplayed()
    }

    @Test
    fun `the viewfinder and the settings tell how many Segments wait and why`() {
        launchPaired()
        segmentsWaiting(2)
        server.enqueue(MockResponse.Builder().code(507).body("""{"error":"storage_full"}""").build())

        runBlocking { uploader.send() }

        waitForText("2 Segments waiting · server full")
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("2 Segments waiting · server full").assertIsDisplayed()
    }

    @Test
    fun `when the server says this phone was revoked, the app goes back to the pairing screen and says so`() {
        launchPaired()
        segmentsWaiting(3)
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"device_revoked"}""").build())

        runBlocking { uploader.send() }

        waitForText("This phone was unpaired by the server.")
        compose.onNodeWithText("Pair with your server").assertIsDisplayed()
        compose.onNodeWithTag(VIEWFINDER).assertDoesNotExist()
        assertEquals(emptyList<StoredRecording>(), SegmentQueue(segmentFolder).recordings())

        launchApp()
        waitForText("This phone was unpaired by the server.")
    }

    @Test
    fun `once paired again, the app no longer says the server unpaired it`() {
        launchPaired()
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"device_revoked"}""").build())
        segmentsWaiting(1)
        runBlocking { uploader.send() }
        waitForText("This phone was unpaired by the server.")
        server.enqueue(MockResponse.Builder().code(201).body("""{"name":"Pixel de Dominique"}""").build())

        scan(pairingLink(token = "nouveau-jeton"))
        compose.onNodeWithText("Pair").performClick()
        waitForTag(VIEWFINDER)

        compose.onNodeWithText("unpaired by the server", substring = true).assertDoesNotExist()
        launchApp()
        compose.onNodeWithText("unpaired by the server", substring = true).assertDoesNotExist()
    }

    /** Launches the app and pairs it with [server], which calls this phone "Pixel de Camille". */
    private fun launchPaired(pairButton: String = "Pair", scanButton: String = "Scan the QR code") {
        server.enqueue(MockResponse.Builder().code(201).body("""{"name":"Pixel de Camille"}""").build())
        permissions.answer(granted = true)
        permissions.answerNotifications(granted = true)
        launchApp()
        scan(pairingLink(), scanButton)
        compose.onNodeWithText(pairButton).performClick()
        waitForTag(VIEWFINDER)
    }

    /** A Recording with [count] Segments, waiting to be sent. */
    private fun segmentsWaiting(count: Int) {
        val queue = SegmentQueue(segmentFolder)
        val id = UUID.randomUUID()
        queue.open(RecordingStart(id, CaptureMode.Video, PAIRED_AT))
        repeat(count) { index -> queue.add(id, index, byteArrayOf(index.toByte())) }
    }

    /** Every text and content description a person or a screen reader could perceive. */
    private fun everythingOnScreen(): List<String> =
        compose.onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { node ->
                node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } +
                    node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
            }

    /** The server's address as it writes it in its Pairing links: no trailing slash. */
    private val address: String get() = server.url("/").toString().removeSuffix("/")

    private fun pairingLink(token: String = PAIRING_TOKEN, address: String = this.address): String =
        "acar://pair?v=1&u=${URLEncoder.encode(address, "UTF-8")}&t=$token&k=$SERVER_KEY"

    /** Presses "Scan", grants the camera if needed, and shows the scanner a QR code holding [text]. */
    private fun scan(text: String, scanButton: String = "Scan the QR code") {
        compose.onNodeWithText(scanButton).performClick()
        if (permissions.camera != CameraStatus.Granted) permissions.answerCamera(granted = true)
        compose.waitForIdle()
        scanner.reads(text)
        compose.waitForIdle()
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private inner class RecordingUriHandler : UriHandler {
        override fun openUri(uri: String) {
            openedUris += uri
        }
    }

    private companion object {
        const val VIEWFINDER = "viewfinder"
        const val SERVER_TUTORIAL = "https://github.com/ACAR-Black-Box/acar-server"
        const val PAIRING_TOKEN = "q3bS0x1Yc2Fy-c2VjcmV0X3Rva2VuX2Zvcl90ZXN0cw"
        const val TIMEOUT_MILLIS = 5_000L
        val PAIRED_AT: Instant = Instant.parse("2026-12-11T12:00:00Z")

        /** A server public key, in base64url as in a Pairing link. */
        val SERVER_KEY: String = Base64.getUrlEncoder().withoutPadding().encodeToString(Hpke.generateKeyPair().publicKey)
    }
}
