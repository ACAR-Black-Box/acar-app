package io.github.acar_black_box.app.upload

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.PredefinedAeadParameters
import io.github.acar_black_box.app.pairing.AppPairing
import io.github.acar_black_box.app.pairing.Pairing
import io.github.acar_black_box.app.pairing.PairingClient
import io.github.acar_black_box.app.pairing.PairingStore
import io.github.acar_black_box.app.pairing.newHttpClient
import io.github.acar_black_box.app.recording.CaptureMode
import io.github.acar_black_box.app.recording.DevelopmentKeys
import io.github.acar_black_box.app.recording.HpkeSegmentSealer
import io.github.acar_black_box.app.recording.RecordingEnd
import io.github.acar_black_box.app.recording.RecordingStart
import io.github.acar_black_box.app.recording.SegmentHeader
import io.github.acar_black_box.app.recording.SegmentQueue
import io.github.acar_black_box.app.recording.StoredSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

@RunWith(AndroidJUnit4::class)
class SegmentUploaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val keys = DevelopmentKeys()
    private val clock = TestClock()

    /** Stands in for the Keystore, which Robolectric does not have. */
    private val aead: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM).getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    private val segmentFolder by lazy { folder.newFolder("recordings") }
    private val queue by lazy { SegmentQueue(segmentFolder) }
    private val pairingFile by lazy { File(folder.root, "pairing") }

    @Before
    fun startServer() {
        server.start()
    }

    @After
    fun stopServer() {
        server.close()
    }

    @Test
    fun `a Segment is sent with the Upload token and its digest, then erased once the server returns its hash`() {
        val uploader = pairedUploader()
        val recording = recording()
        val segment = segment(recording, 0)
        val bytes = segment.file.readBytes()
        server.enqueue(receipt(segment, code = 201))

        runBlocking { uploader.send() }

        val request = requests().single()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/segments", request.target)
        assertEquals("Bearer $UPLOAD_TOKEN", request.headers["Authorization"])
        assertEquals("application/octet-stream", request.headers["Content-Type"])
        assertEquals("sha-256=:${base64(segment.sha256)}:", request.headers["Content-Digest"])
        assertArrayEquals(bytes, request.body!!.toByteArray())
        assertEquals(emptyList<StoredSegment>(), queue.recordings().single().segments)
    }

    @Test
    fun `the most recent Segment goes first, from the latest Recording and its highest number down`() {
        val uploader = pairedUploader()
        val older = recording(minutesAgo = 10)
        val olderSegments = (0..1).map { segment(older, it) }
        val latest = recording(minutesAgo = 1)
        val latestSegments = (0..2).map { segment(latest, it) }
        server.dispatcher = AcceptingServer()

        runBlocking { uploader.send() }

        assertEquals(
            (latestSegments.reversed() + olderSegments.reversed()).map { it.sha256 },
            requests().filter { it.isSegment() }.map { it.digest() },
        )
        assertEquals(0, queue.recordings().sumOf { it.segments.size })
    }

    @Test
    fun `a server that already kept the Segment answers 200, which erases it as well`() {
        val uploader = pairedUploader()
        val segment = segment(recording(), 0)
        server.enqueue(receipt(segment, code = 200))

        runBlocking { uploader.send() }

        assertEquals(0, queue.recordings().single().segments.size)
    }

    @Test
    fun `a Receipt with another hash erases nothing and stops sending`() {
        val uploader = pairedUploader()
        val recording = recording()
        segment(recording, 0)
        segment(recording, 1)
        server.enqueue(MockResponse.Builder().code(201).body("""{"sha256":"${"0".repeat(64)}"}""").build())

        runBlocking { uploader.send() }

        assertEquals(1, server.requestCount)
        assertEquals(2, queue.recordings().single().segments.size)
    }

    @Test
    fun `the end of a Recording goes before the rest of its Segments, then its folder is erased`() {
        val uploader = pairedUploader()
        val recording = recording()
        val segments = (0..1).map { segment(recording, it) }
        end(recording, RecordingEnd.Status.Finished, segments = 2)
        server.dispatcher = AcceptingServer()

        runBlocking { uploader.send() }

        val requests = requests()
        assertEquals("PUT", requests[0].method)
        assertEquals("/api/v1/recordings/$recording/end", requests[0].target)
        assertEquals("Bearer $UPLOAD_TOKEN", requests[0].headers["Authorization"])
        assertEquals("finished" to 2, requests[0].end())
        assertEquals(segments.reversed().map { it.sha256 }, requests.drop(1).map { it.digest() })
        assertEquals(emptyList<File>(), segmentFolder.listFiles()!!.toList())
    }

    @Test
    fun `the ends of all Recordings go before any Segment, the latest first`() {
        val uploader = pairedUploader()
        val older = recording(minutesAgo = 10)
        segment(older, 0)
        end(older, RecordingEnd.Status.Finished, segments = 1)
        val latest = recording(minutesAgo = 1)
        segment(latest, 0)
        end(latest, RecordingEnd.Status.Finished, segments = 1)
        server.dispatcher = AcceptingServer()

        runBlocking { uploader.send() }

        assertEquals(
            listOf("/api/v1/recordings/$latest/end", "/api/v1/recordings/$older/end", SEGMENTS, SEGMENTS),
            requests().map { it.target },
        )
    }

    @Test
    fun `a Recording cut short is told to the server as interrupted, even with no Segment`() {
        val recording = recording() // Never closed: the phone was switched off.
        val uploader = pairedUploader()
        server.dispatcher = AcceptingServer()

        runBlocking { uploader.send() }

        val request = requests().single()
        assertEquals("/api/v1/recordings/$recording/end", request.target)
        assertEquals("interrupted" to 0, request.end())
        assertEquals(emptyList<File>(), segmentFolder.listFiles()!!.toList())
    }

    @Test
    fun `a refused Segment is kept and skipped, its folder stays, and the next process tries it once more`() {
        var uploader = pairedUploader()
        val recording = recording()
        val segments = (0..1).map { segment(recording, it) }
        end(recording, RecordingEnd.Status.Finished, segments = 2)
        server.enqueue(MockResponse.Builder().code(201).build())
        server.enqueue(error(422, "segment_undecryptable"))
        server.enqueue(receipt(segments[0]))

        runBlocking { uploader.send() }
        runBlocking { uploader.send() }

        assertEquals(3, requests().size)
        assertEquals(listOf(segments[1].file), queue.recordings().single().segments.map { it.file })

        uploader = pairedUploader()
        server.enqueue(MockResponse.Builder().code(200).build())
        server.enqueue(error(422, "segment_undecryptable"))
        runBlocking { uploader.send() }
        runBlocking { uploader.send() }

        assertEquals(listOf("/api/v1/recordings/$recording/end", SEGMENTS), requests().map { it.target })
        assertEquals(segments[1].sha256, queue.recordings().single().segments.single().sha256)
    }

    @Test
    fun `every answer that resending will not change makes a refused Segment`() {
        val codes = listOf(
            400 to "segment_invalid", 422 to "segment_undecryptable", 409 to "segment_conflict",
            409 to "segment_beyond_end", 409 to "recording_conflict", 413 to "segment_too_large",
        )
        val uploader = pairedUploader()
        val recording = recording()
        val segments = codes.indices.map { segment(recording, it) }
        codes.forEach { (code, error) -> server.enqueue(error(code, error)) }

        runBlocking { uploader.send() }

        assertEquals(codes.size, server.requestCount)
        assertEquals(segments.map { it.file }, queue.recordings().single().segments.map { it.file })
    }

    @Test
    fun `a refused end keeps the folder of its Recording, while its Segments still go`() {
        val uploader = pairedUploader()
        val recording = recording()
        val segment = segment(recording, 0)
        end(recording, RecordingEnd.Status.Finished, segments = 1)
        server.enqueue(error(409, "end_conflict"))
        server.enqueue(receipt(segment))

        runBlocking { uploader.send() }
        runBlocking { uploader.send() }

        assertEquals(2, requests().size)
        val left = queue.recordings().single()
        assertEquals(RecordingEnd(RecordingEnd.Status.Finished, 1), left.end)
        assertEquals(emptyList<StoredSegment>(), left.segments)
    }

    @Test
    fun `a Segment damaged on the way is sent again at once`() {
        val uploader = pairedUploader()
        val segment = segment(recording(), 0)
        server.enqueue(error(400, "digest_mismatch"))
        server.enqueue(error(400, "digest_mismatch"))
        server.enqueue(receipt(segment))

        runBlocking { uploader.send() }

        assertEquals(3, requests().size)
        assertEquals(0, queue.recordings().single().segments.size)
    }

    @Test
    fun `a Segment damaged on the way is sent again at most 3 times, then sending waits`() {
        val uploader = pairedUploader()
        val recording = recording()
        segment(recording, 0)
        segment(recording, 1)
        repeat(4) { server.enqueue(error(400, "digest_mismatch")) }

        runBlocking { uploader.send() }

        val requests = requests()
        assertEquals(4, requests.size)
        assertEquals(1, requests.map { it.digest() }.distinct().size)
        assertEquals(2, queue.recordings().single().segments.size)
        runBlocking { uploader.send() }
        assertEquals(0, requests().size)
    }

    @Test
    fun `while the server cannot keep anything, it gets a single Segment after 1 minute, then twice as long up to 30 minutes`() {
        val uploader = pairedUploader()
        val recording = recording()
        (0..2).map { segment(recording, it) }
        server.enqueue(error(507, "storage_full"))

        runBlocking { uploader.send() }
        assertEquals(1, requests().size)

        for (minutes in listOf(1L, 2, 4, 8, 16, 30, 30)) {
            clock += Duration.ofMinutes(minutes).minusSeconds(1)
            runBlocking { uploader.send() }
            assertEquals("before $minutes min", 0, requests().size)

            clock += Duration.ofSeconds(1)
            server.enqueue(error(507, "storage_full"))
            runBlocking { uploader.send() }
            assertEquals("after $minutes min", 1, requests().size)
        }

        clock += Duration.ofMinutes(30)
        server.dispatcher = AcceptingServer()
        runBlocking { uploader.send() }
        assertEquals(3, requests().size)
        assertEquals(0, queue.recordings().single().segments.size)
    }

    @Test
    fun `once the server keeps a Segment again, the next wait starts over at 1 minute`() {
        val uploader = pairedUploader()
        val recording = recording()
        val segments = (0..1).map { segment(recording, it) }
        server.enqueue(error(507, "storage_full"))
        runBlocking { uploader.send() }
        clock += Duration.ofMinutes(1)
        server.enqueue(error(507, "storage_full"))
        runBlocking { uploader.send() }
        clock += Duration.ofMinutes(2)
        server.enqueue(receipt(segments[1]))
        server.enqueue(error(507, "storage_full"))
        runBlocking { uploader.send() }
        requests()

        clock += Duration.ofMinutes(1)
        server.enqueue(receipt(segments[0]))
        runBlocking { uploader.send() }

        assertEquals(1, requests().size)
        assertEquals(0, queue.recordings().single().segments.size)
    }

    @Test
    fun `every answer that says the server cannot keep anything for now stops sending and keeps everything`() {
        val answers = listOf(
            error(507, "storage_full"),
            error(400, "unsupported_format"),
            error(401, "unauthorized"),
            error(500, "internal"),
            MockResponse.Builder().code(502).body("<html>Bad gateway</html>").build(),
            MockResponse.Builder().code(201).body("""{"sha256":"${"0".repeat(64)}"}""").build(),
            MockResponse.Builder().code(201).body("not json").build(),
        )
        val uploader = pairedUploader()
        val recording = recording()
        (0..1).map { segment(recording, it) }

        answers.forEach { answer ->
            server.enqueue(answer)
            runBlocking { uploader.send() }

            assertEquals(answer.toString(), 1, requests().size)
            assertEquals(2, queue.recordings().single().segments.size)
            clock += Duration.ofMinutes(30)
        }
    }

    @Test
    fun `a revoked phone stops its Recording, then erases its Segments and forgets its Pairing, for good`() {
        val uploader = pairedUploader()
        val older = recording(minutesAgo = 10)
        segment(older, 0)
        end(older, RecordingEnd.Status.Finished, segments = 1)
        val inProgress = recording()
        segment(inProgress, 0)
        var segmentsWhenStopped: Int? = null
        uploader.beforeRevocation = {
            segmentsWhenStopped = queue.recordings().sumOf { it.segments.size }
            end(inProgress, RecordingEnd.Status.Finished, segments = 1)
        }
        server.enqueue(error(401, "device_revoked"))

        val outcome = runBlocking { uploader.send() }

        assertEquals(UploadOutcome.Revoked, outcome)
        assertEquals(1, requests().size)
        assertEquals(2, segmentsWhenStopped)
        assertEquals(emptyList<File>(), segmentFolder.listFiles().orEmpty().toList())
        assertNull(appPairing.pairing)
        assertTrue(appPairing.unpairedByServer)
        assertEquals(UploadStatus(), uploader.status.value)

        val nextLaunch = PairingStore(pairingFile, aead)
        assertNull(nextLaunch.pairing)
        assertTrue(nextLaunch.unpairedByServer)
    }

    @Test
    fun `without an answer from the server everything is kept, and the screens say there is no network`() {
        val uploader = pairedUploader()
        val recording = recording()
        (0..1).map { segment(recording, it) }
        server.close()

        val outcome = runBlocking { uploader.send() }

        assertEquals(UploadOutcome.Offline, outcome)
        assertEquals(2, queue.recordings().single().segments.size)
        assertEquals(UploadStatus(waiting = 2, cause = WaitCause.NoNetwork), uploader.status.value)
    }

    @Test
    fun `the screens tell how many Segments wait and why the server keeps none`() {
        val causes = listOf(
            error(507, "storage_full") to WaitCause.ServerFull,
            error(400, "unsupported_format") to WaitCause.ServerOutdated,
            error(401, "unauthorized") to WaitCause.PhoneUnknown,
            error(500, "internal") to null,
        )
        val uploader = pairedUploader()
        val recording = recording()
        (0..2).map { segment(recording, it) }

        causes.forEach { (answer, cause) ->
            server.enqueue(answer)
            runBlocking { uploader.send() }

            assertEquals(UploadStatus(waiting = 3, cause = cause), uploader.status.value)
            clock += Duration.ofMinutes(30)
        }
    }

    @Test
    fun `the screens count refused Segments apart, and say nothing once everything is sent`() {
        val uploader = pairedUploader()
        val recording = recording()
        val segments = (0..2).map { segment(recording, it) }
        end(recording, RecordingEnd.Status.Finished, segments = 3)
        server.enqueue(MockResponse.Builder().code(201).build())
        server.enqueue(receipt(segments[2]))
        server.enqueue(error(422, "segment_undecryptable"))
        server.enqueue(receipt(segments[0]))

        runBlocking { uploader.send() }

        assertEquals(UploadStatus(refused = 1), uploader.status.value)

        val nextProcess = pairedUploader()
        runBlocking { nextProcess.refresh() }
        assertEquals(UploadStatus(waiting = 1), nextProcess.status.value)
        server.dispatcher = AcceptingServer()
        runBlocking { nextProcess.send() }
        assertTrue(nextProcess.status.value.isEmpty)
        assertEquals(emptyList<File>(), segmentFolder.listFiles().orEmpty().toList())
    }

    @Test
    fun `at launch the screens count what waits, before anything is sent`() {
        val recording = recording(minutesAgo = 5)
        (0..3).map { segment(recording, it) }
        val uploader = pairedUploader()

        runBlocking { uploader.refresh() }

        assertEquals(UploadStatus(waiting = 4), uploader.status.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `cancelling the sending stops the request under way, keeps the Segment, and lets the next one send it`() {
        val uploader = pairedUploader()
        val segment = segment(recording(), 0)
        server.enqueue(receipt(segment).newBuilder().headersDelay(30, TimeUnit.SECONDS).build())

        runBlocking {
            val sending = launch(Dispatchers.Default) { uploader.send() }
            server.takeRequest()
            taken++
            val cancelledAt = TimeSource.Monotonic.markNow()
            sending.cancelAndJoin()
            assertTrue(cancelledAt.elapsedNow() < 5.seconds)
        }
        assertEquals(1, queue.recordings().single().segments.size)

        server.enqueue(receipt(segment))
        runBlocking { uploader.send() }
        assertEquals(0, queue.recordings().single().segments.size)
    }

    // --- The app as the tests see it ---

    /**
     * A new process of the app, paired with [server]. Like the recording service, it closes what an
     * earlier process left open before it records: Recordings opened afterwards are in progress.
     */
    private fun pairedUploader(): SegmentUploader {
        val store = PairingStore(pairingFile, aead)
        if (store.pairing == null) {
            store.save(Pairing(address, UPLOAD_TOKEN, keys.publicKey, "Pixel de Camille", PAIRED_AT))
        }
        appPairing = AppPairing(store, PairingClient(newHttpClient(), "Google Pixel 9", "1.2.3"), SegmentQueue(segmentFolder))
        return SegmentUploader(SegmentQueue(segmentFolder), appPairing, newHttpClient(), clock)
            .also { it.closeInterruptedOnce() }
    }

    private lateinit var appPairing: AppPairing

    /** Opens a Recording that started [minutesAgo]. */
    private fun recording(minutesAgo: Long = 0): UUID {
        val id = UUID.randomUUID()
        queue.open(RecordingStart(id, CaptureMode.Video, NOW.minusSeconds(minutesAgo * 60)))
        return id
    }

    /** Writes Segment [index] of [recording], sealed with the development key. */
    private fun segment(recording: UUID, index: Int): StoredSegment {
        val header = SegmentHeader(recording, index, NOW, CaptureMode.Video)
        val sealed = HpkeSegmentSealer(keys.publicKey).seal(header, "segment $index of $recording".toByteArray())
        return queue.add(recording, index, sealed)
    }

    private fun end(recording: UUID, status: RecordingEnd.Status, segments: Int) =
        queue.close(recording, RecordingEnd(status, segments))

    private fun receipt(segment: StoredSegment, code: Int = 201) =
        MockResponse.Builder().code(code).body("""{"sha256":"${segment.sha256}"}""").build()

    private fun error(code: Int, error: String) =
        MockResponse.Builder().code(code).body("""{"error":"$error"}""").build()

    private fun RecordedRequest.isSegment() = target == SEGMENTS

    /** The SHA-256 of a Segment request, in hex, as its Content-Digest gives it. */
    private fun RecordedRequest.digest(): String =
        Base64.getDecoder().decode(headers["Content-Digest"]!!.removePrefix("sha-256=:").removeSuffix(":")).toHexString()

    /** The status and the number of Segments an end request tells. */
    private fun RecordedRequest.end(): Pair<String, Int> =
        JSONObject(body!!.utf8()).let { it.getString("status") to it.getInt("segments") }

    /** Every request the server received since the last call, in order. */
    private fun requests(): List<RecordedRequest> = List(server.requestCount - taken) { server.takeRequest() }
        .also { taken += it.size }

    private var taken = 0

    /** A server that keeps everything: a Receipt for each Segment, 201 for each end. */
    private inner class AcceptingServer : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
            if (request.isSegment()) {
                MockResponse.Builder().code(201).body("""{"sha256":"${request.digest()}"}""").build()
            } else {
                MockResponse.Builder().code(201).body("""{"status":"finished"}""").build()
            }
    }

    /** The server's address as it writes it in its Pairing links: no trailing slash. */
    private val address: String get() = server.url("/").toString().removeSuffix("/")

    private fun base64(hex: String): String = Base64.getEncoder().encodeToString(hex.hexToByteArray())

    /** A clock the test moves by hand. */
    private class TestClock(var now: Instant = NOW) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this

        operator fun plusAssign(duration: Duration) {
            now += duration
        }
    }

    private companion object {
        const val UPLOAD_TOKEN = "jeton-d-envoi-de-test"
        const val SEGMENTS = "/api/v1/segments"
        val NOW: Instant = Instant.parse("2026-12-11T12:00:00Z")
        val PAIRED_AT: Instant = Instant.parse("2026-12-01T12:00:00Z")
    }
}
