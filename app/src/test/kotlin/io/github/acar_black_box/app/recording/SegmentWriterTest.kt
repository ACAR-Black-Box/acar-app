package io.github.acar_black_box.app.recording

import androidx.media3.common.MimeTypes
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class SegmentWriterTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val keys = DevelopmentKeys()
    private var freeSpace = 10_000_000_000L

    private fun writer() = SegmentWriter(
        directory = folder.root,
        sealer = HpkeSegmentSealer(keys.publicKey),
        freeSpace = { freeSpace },
    )

    @Test
    fun `a new Segment starts on the first key frame once 2 seconds are reached, numbered from 0`() {
        val startedAt = Instant.parse("2026-12-10T08:00:00Z")
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 0, startedAt = startedAt)

        // Key frames every 1.5 s: 0, 1.5, 3, 4.5, 6 and 7.5 s. Cuts land on 3 and 6 s.
        SampleFeed(keyFrameInterval = 1500.milliseconds).feed(recording, until = 8.seconds)
        recording.finish()

        val stored = SegmentQueue(folder.root).recordings().single()
        assertEquals(RecordingEnd(RecordingEnd.Status.Finished, 3), stored.end)
        val segments = stored.segments.map { keys.open(it.file) }
        assertEquals(listOf(0, 1, 2), segments.map { it.header.index })
        assertEquals(
            listOf(startedAt, startedAt.plusSeconds(3), startedAt.plusSeconds(6)),
            segments.map { it.header.capturedAt },
        )
        segments.forEach { segment ->
            assertEquals(stored.start.recordingId, segment.header.recordingId)
            assertEquals(CaptureMode.Video, segment.header.mode)
        }
        assertEquals(
            listOf(SampleFeed.videoIds(0.seconds, 3.seconds), SampleFeed.videoIds(3.seconds, 6.seconds), SampleFeed.videoIds(6.seconds, 8.seconds)),
            segments.map { Mp4.read(it.content).video.map(Mp4.Sample::id) },
        )
        segments.forEach { segment -> assertEquals(true, Mp4.read(segment.content).video.first().isKeyFrame) }
    }

    @Test
    fun `audio is cut exactly at the key frame that starts the next Segment, and keeps its place in time`() {
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 0, startedAt = Instant.now())

        SampleFeed(keyFrameInterval = 2.seconds, audioLag = 300.milliseconds).feed(recording, until = 6.seconds)
        recording.finish()

        val segments = SegmentQueue(folder.root).recordings().single().segments.map { Mp4.read(keys.open(it.file).content) }
        val cuts = listOf(0.seconds, 2.seconds, 4.seconds, 6.seconds)
        assertEquals(
            cuts.zipWithNext { from, until -> SampleFeed.audioIds(from, until) },
            segments.map { segment -> segment.audio.map(Mp4.Sample::id) },
        )
        segments.forEachIndexed { index, segment ->
            // Within its Segment, each audio frame plays at its capture time minus the Segment's start,
            // to the 100 µs an MP4 edit list can express.
            val start = cuts[index].inWholeMicroseconds
            segment.audio.forEach { sample ->
                val capturedAt = sample.id.removePrefix("a").toLong()
                assertEquals((capturedAt - start).toDouble(), sample.timeUs.toDouble(), 100.0)
            }
            assertEquals(0L, segment.video.first().timeUs)
        }
    }

    @Test
    fun `each Segment opens and plays alone, upright as the phone was held at the start`() {
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 90, startedAt = Instant.now())
        SampleFeed(keyFrameInterval = 2.seconds).feed(recording, until = 6.seconds)
        recording.finish()
        val middle = SegmentQueue(folder.root).recordings().single().segments[1].file
        val alone = folder.newFolder("alone").resolve("segment").apply { writeBytes(middle.readBytes()) }

        val opened = HpkeSegmentOpener(keys.privateKey).open(alone.readBytes())

        val mp4 = Mp4.read(opened.content)
        assertEquals(1, opened.header.index)
        assertTrue(mp4.video.first().isKeyFrame)
        assertEquals(SampleFeed.videoIds(2.seconds, 4.seconds), mp4.video.map(Mp4.Sample::id))
        assertEquals(SampleFeed.audioIds(2.seconds, 4.seconds), mp4.audio.map(Mp4.Sample::id))
        assertEquals(90, mp4.videoFormat.rotationDegrees)
    }

    @Test
    fun `a Segment whose clear header was altered cannot be opened`() {
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 0, startedAt = Instant.now())
        SampleFeed(keyFrameInterval = 2.seconds).feed(recording, until = 2.seconds)
        recording.finish()
        val file = SegmentQueue(folder.root).recordings().single().segments.single().file
        val bytes = file.readBytes()
        // Turn Segment 0 into Segment 1: the index is the big-endian int at offset 21.
        bytes[24] = 1

        assertThrows(GeneralSecurityException::class.java) { HpkeSegmentOpener(keys.privateKey).open(bytes) }
    }

    @Test
    fun `each Segment file is named after the SHA-256 of its whole content, as it will be sent`() {
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 0, startedAt = Instant.now())
        SampleFeed(keyFrameInterval = 2.seconds).feed(recording, until = 2.seconds)
        recording.finish()

        val segment = SegmentQueue(folder.root).recordings().single().segments.single()

        val expected = MessageDigest.getInstance("SHA-256").digest(segment.file.readBytes()).toHexString()
        assertEquals(expected, segment.sha256)
        assertTrue(segment.file.name.contains(expected))
    }

    @Test
    fun `nothing readable is ever written to the folder, even while recording`() {
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 0, startedAt = Instant.now())
        val seen = mutableSetOf<String>()
        val watching = { sample: EncodedSample ->
            recording.write(sample).also {
                folder.root.walk().filter { it.isFile }.forEach { file ->
                    seen += file.name
                    val text = String(file.readBytes(), Charsets.ISO_8859_1)
                    assertFalse("${file.name} holds an MP4", "ftypisom" in text)
                    assertFalse("${file.name} holds a frame", Regex("${SampleFeed.MARKER}[va][0-9]+").containsMatchIn(text))
                }
            }
        }

        SampleFeed(keyFrameInterval = 2.seconds).feed(watching, until = 5.seconds)
        recording.finish()

        assertTrue("no Segment was looked at: $seen", seen.any { it.endsWith(".segment") })
    }

    @Test
    fun `at the next launch, temporary files are thrown away and an open Recording is closed as interrupted`() {
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 0, startedAt = Instant.now())
        SampleFeed(keyFrameInterval = 2.seconds).feed(recording, until = 5.seconds)
        // The app is killed while writing the third Segment: no end, a temporary file left behind.
        val recordingFolder = folder.root.listFiles()!!.single()
        recordingFolder.resolve("000002-0000.segment.tmp").writeBytes(byteArrayOf(1, 2, 3))

        writer().closeInterrupted()

        val stored = SegmentQueue(folder.root).recordings().single()
        assertEquals(RecordingEnd(RecordingEnd.Status.Interrupted, 2), stored.end)
        assertEquals(listOf(0, 1), stored.segments.map { it.index })
        assertEquals(emptyList<String>(), recordingFolder.list()!!.filter { it.endsWith(".tmp") })
    }

    @Test
    fun `under 200 MB of free space, the Recording stops cleanly as finished, keeping every Segment`() {
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 0, startedAt = Instant.now())
        SampleFeed(keyFrameInterval = 2.seconds).feed(recording, until = 5.seconds)

        freeSpace = 199L * 1024 * 1024
        val stop = SampleFeed(keyFrameInterval = 2.seconds, from = 5.seconds).feed(recording, until = 9.seconds)

        assertEquals(StopReason.LowStorage, stop)
        val stored = SegmentQueue(folder.root).recordings().single()
        assertEquals(RecordingEnd.Status.Finished, stored.end?.status)
        assertEquals(stored.end?.segmentCount, stored.segments.size)
        assertEquals((0 until stored.segments.size).toList(), stored.segments.map { it.index })
        assertTrue(stored.segments.size >= 3)
    }

    @Test
    fun `when writing fails, the Recording still ends as finished with the Segments already written`() {
        var sealed = 0
        val failingAfterTwo = SegmentSealer { header, content ->
            if (++sealed > 2) throw IOException("No space left on device")
            HpkeSegmentSealer(keys.publicKey).seal(header, content)
        }
        val recording = SegmentWriter(folder.root, failingAfterTwo, freeSpace = { freeSpace })
            .start(CaptureMode.Video, rotationDegrees = 0, startedAt = Instant.now())

        assertThrows(IOException::class.java) { SampleFeed(keyFrameInterval = 2.seconds).feed(recording, until = 7.seconds) }
        assertThrows(IOException::class.java) { recording.finish() }

        val stored = SegmentQueue(folder.root).recordings().single()
        assertEquals(RecordingEnd(RecordingEnd.Status.Finished, 2), stored.end)
    }

    @Test
    fun `in Audio, a new Segment starts on the first AAC frame 2 seconds or more after the start of the current one`() {
        val startedAt = Instant.parse("2026-12-10T08:00:00Z")
        val recording = writer().start(CaptureMode.Audio, rotationDegrees = 0, startedAt = startedAt)

        // AAC frames last 1024/48000 s, about 21.3 ms: frame 94 starts at 2.005 s, frame 188 at 4.011 s.
        SampleFeed(keyFrameInterval = 2.seconds, withVideo = false).feed(recording, until = 5.seconds)
        recording.finish()

        val stored = SegmentQueue(folder.root).recordings().single()
        assertEquals(CaptureMode.Audio, stored.start.mode)
        // The last one, shorter, is counted too.
        assertEquals(RecordingEnd(RecordingEnd.Status.Finished, 3), stored.end)
        val segments = stored.segments.map { keys.open(it.file) }
        assertEquals(listOf(0, 1, 2), segments.map { it.header.index })
        assertEquals(List(3) { CaptureMode.Audio }, segments.map { it.header.mode })
        assertEquals(
            listOf(startedAt, startedAt.plusMillis(2005), startedAt.plusMillis(4010)),
            segments.map { it.header.capturedAt },
        )
        assertEquals(
            listOf(SampleFeed.audioFrameIds(0, 94), SampleFeed.audioFrameIds(94, 188), SampleFeed.audioFrameIds(188, 235)),
            segments.map { Mp4.read(it.content).audio.map(Mp4.Sample::id) },
        )
    }

    @Test
    fun `in Audio, each Segment opens alone with a single AAC track, its frames in place from its own start`() {
        val recording = writer().start(CaptureMode.Audio, rotationDegrees = 0, startedAt = Instant.now())
        SampleFeed(keyFrameInterval = 2.seconds, withVideo = false).feed(recording, until = 7.seconds)
        recording.finish()
        val files = SegmentQueue(folder.root).recordings().single().segments.map { it.file }

        val mp4s = files.map { file ->
            val alone = folder.newFolder().resolve("segment").apply { writeBytes(file.readBytes()) }
            Mp4.read(HpkeSegmentOpener(keys.privateKey).open(alone.readBytes()).content)
        }

        mp4s.forEach { mp4 -> assertEquals(listOf(MimeTypes.AUDIO_AAC), mp4.tracks.map { it.format.sampleMimeType }) }
        // Every frame is in exactly one Segment, in order: they join without a gap.
        assertEquals(SampleFeed.audioIds(0.seconds, 7.seconds), mp4s.flatMap { mp4 -> mp4.audio.map(Mp4.Sample::id) })
        mp4s.forEach { mp4 ->
            val start = mp4.audio.first().id.removePrefix("a").toLong()
            mp4.audio.forEach { sample ->
                val capturedAt = sample.id.removePrefix("a").toLong()
                assertEquals((capturedAt - start).toDouble(), sample.timeUs.toDouble(), 100.0)
            }
        }
    }

    @Test
    fun `in Audio, under 200 MB of free space, the Recording stops cleanly as finished, keeping every Segment`() {
        val recording = writer().start(CaptureMode.Audio, rotationDegrees = 0, startedAt = Instant.now())
        SampleFeed(keyFrameInterval = 2.seconds, withVideo = false).feed(recording, until = 5.seconds)

        freeSpace = 199L * 1024 * 1024
        val stop = SampleFeed(keyFrameInterval = 2.seconds, from = 5.seconds, withVideo = false).feed(recording, until = 9.seconds)

        assertEquals(StopReason.LowStorage, stop)
        val stored = SegmentQueue(folder.root).recordings().single()
        assertEquals(RecordingEnd.Status.Finished, stored.end?.status)
        assertEquals(stored.end?.segmentCount, stored.segments.size)
        assertEquals((0 until stored.segments.size).toList(), stored.segments.map { it.index })
        assertTrue(stored.segments.size >= 3)
    }

    @Test
    fun `without sound, each Segment is stored as soon as the next key frame arrives`() {
        val recording = writer().start(CaptureMode.Video, rotationDegrees = 0, startedAt = Instant.now())

        SampleFeed(keyFrameInterval = 2.seconds, withAudio = false).feed(recording, until = 2100.milliseconds)

        val stored = SegmentQueue(folder.root).recordings().single()
        assertEquals(listOf(0), stored.segments.map { it.index })
        assertEquals(SampleFeed.videoIds(0.seconds, 2.seconds), Mp4.read(keys.open(stored.segments.single().file).content).video.map(Mp4.Sample::id))
    }
}

/**
 * Synthetic encoder output: 30 frames per second, AAC frames of 1024 samples at 48 kHz. Every
 * sample carries its own id in its data, so the test can tell where each one ended up.
 */
private class SampleFeed(
    private val keyFrameInterval: Duration,
    private val audioLag: Duration = 100.milliseconds,
    private val from: Duration = Duration.ZERO,
    private val withAudio: Boolean = true,
    private val withVideo: Boolean = true,
) {

    /** Delivers every sample captured before [until], audio lagging behind video like a real encoder. */
    fun feed(recording: RecordingWriter, until: Duration): StopReason? = feed(recording::write, until)

    /** Same, through [write]. */
    fun feed(write: (EncodedSample) -> StopReason?, until: Duration): StopReason? {
        val framesPerKeyFrame = keyFrameInterval.inWholeMilliseconds * 30 / 1000
        val video = videoTimes(until).filter { withVideo }.mapIndexed { frame, pts ->
            val isKeyFrame = frame % framesPerKeyFrame == 0L
            pts to EncodedSample(VIDEO, pts, isKeyFrame, videoData(pts, isKeyFrame))
        }
        val audio = audioTimes(until).filter { withAudio }.map { pts ->
            pts + audioLag.inWholeMicroseconds to EncodedSample(AUDIO, pts, true, audioData(pts))
        }
        val captured = (video + audio).filter { it.second.presentationTimeUs >= from.inWholeMicroseconds }
        captured.sortedBy { it.first }.forEach { (_, sample) ->
            write(sample)?.let { return it }
        }
        return null
    }

    companion object {
        /** Precedes the id in every sample, so that a clear sample is easy to spot. */
        const val MARKER = "SAMPLE:"

        /** Timestamps of the frames captured before [until], at 30 frames per second. */
        fun videoTimes(until: Duration) = generateSequence(0L) { it + 1 }.map { it * 1_000_000 / 30 }
            .takeWhile { it < until.inWholeMicroseconds }

        /** Timestamps of the AAC frames captured before [until]. */
        fun audioTimes(until: Duration) = generateSequence(0L) { it + 1 }.map { it * 1024 * 1_000_000 / 48_000 }
            .takeWhile { it < until.inWholeMicroseconds }

        val VIDEO = TrackFormat.Video(
            width = 1280,
            height = 720,
            // A real SPS and PPS for 1280x720 baseline, as MediaCodec hands them out.
            codecConfig = listOf(
                hex("000000016742c01fd9005005bb0110000003001000000303c0f1832480"),
                hex("0000000168cb83cb20"),
            ),
        )
        val AUDIO = TrackFormat.Audio(
            sampleRate = 48_000,
            channelCount = 1,
            codecConfig = listOf(hex("1188")), // AAC-LC, 48 kHz, mono
        )

        fun videoIds(from: Duration, until: Duration): List<String> =
            videoTimes(until).filter { it >= from.inWholeMicroseconds }.map { "v$it" }.toList()

        fun audioIds(from: Duration, until: Duration): List<String> =
            audioTimes(until).filter { it >= from.inWholeMicroseconds }.map { "a$it" }.toList()

        /** Ids of the AAC frames numbered [from] (included) to [until] (excluded). */
        fun audioFrameIds(from: Int, until: Int): List<String> =
            (from until until).map { "a${it.toLong() * 1024 * 1_000_000 / 48_000}" }

        // An Annex B NAL unit: start code, IDR or non-IDR slice, then the id.
        private fun videoData(pts: Long, isKeyFrame: Boolean) =
            hex("00000001") + byteArrayOf(if (isKeyFrame) 0x65 else 0x41) + "${MARKER}v$pts".toByteArray()

        private fun audioData(pts: Long) = "${MARKER}a$pts".toByteArray()

        private fun hex(text: String) = text.hexToByteArray()
    }
}
