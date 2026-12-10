package io.github.acar_black_box.app.recording

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.Mp4Extractor
import java.io.ByteArrayOutputStream

/** Reads an MP4 file back with media3's extractor, as a player would. */
object Mp4 {
    class Sample(val timeUs: Long, val isKeyFrame: Boolean, val data: ByteArray) {
        /** The id a synthetic sample carries after its marker, past the NAL length and header for video. */
        val id: String get() = String(data, Charsets.ISO_8859_1).substringAfter(SAMPLE_MARKER)
    }

    private const val SAMPLE_MARKER = "SAMPLE:"

    class Track(val format: Format, val samples: List<Sample>)

    class File(val tracks: List<Track>) {
        val video: List<Sample> get() = track("video/").samples
        val audio: List<Sample> get() = track("audio/").samples
        val videoFormat: Format get() = track("video/").format

        private fun track(prefix: String) = tracks.single { it.format.sampleMimeType!!.startsWith(prefix) }
    }

    fun read(bytes: ByteArray): File {
        val output = Output()
        val extractor = Mp4Extractor()
        extractor.init(output)
        val position = PositionHolder()
        var input = inputAt(bytes, 0)
        while (true) {
            when (extractor.read(input, position)) {
                Extractor.RESULT_END_OF_INPUT -> break
                Extractor.RESULT_SEEK -> input = inputAt(bytes, position.position)
            }
        }
        return File(output.tracks.map { Track(it.format!!, it.samples) })
    }

    private fun inputAt(bytes: ByteArray, position: Long): DefaultExtractorInput {
        var offset = position.toInt()
        val reader = DataReader { buffer, bufferOffset, length ->
            if (offset >= bytes.size) {
                C.RESULT_END_OF_INPUT
            } else {
                val read = minOf(length, bytes.size - offset)
                System.arraycopy(bytes, offset, buffer, bufferOffset, read)
                offset += read
                read
            }
        }
        return DefaultExtractorInput(reader, position, bytes.size.toLong())
    }

    private class Output : ExtractorOutput {
        val tracks = mutableListOf<CollectingTrack>()

        override fun track(id: Int, type: Int): TrackOutput = CollectingTrack().also { tracks += it }

        override fun endTracks() = Unit

        override fun seekMap(seekMap: SeekMap) = Unit
    }

    private class CollectingTrack : TrackOutput {
        var format: Format? = null
        val samples = mutableListOf<Sample>()
        private val data = ByteArrayOutputStream()

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buffer = ByteArray(length)
            val read = input.read(buffer, 0, length)
            if (read == C.RESULT_END_OF_INPUT) return read
            data.write(buffer, 0, read)
            return read
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val buffer = ByteArray(length)
            data.readBytes(buffer, 0, length)
            this.data.write(buffer)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val all = data.toByteArray()
            val end = all.size - offset
            samples += Sample(timeUs, flags and C.BUFFER_FLAG_KEY_FRAME != 0, all.copyOfRange(end - size, end))
        }
    }
}
