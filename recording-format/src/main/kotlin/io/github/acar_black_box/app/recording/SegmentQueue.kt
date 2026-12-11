package io.github.acar_black_box.app.recording

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

/** What is known of a Recording when it starts. */
data class RecordingStart(val recordingId: UUID, val mode: CaptureMode, val startedAt: Instant)

/** How a Recording ended, and how many Segments it has, numbered from 0 without a gap. */
data class RecordingEnd(val status: Status, val segmentCount: Int) {
    enum class Status {
        /** Stopped by the user, or by the app itself: storage running out, camera or encoder failing. */
        Finished,

        /** Cut short (app killed, phone switched off), as found at the next launch. */
        Interrupted,
    }
}

/** A Segment file in its final place. [sha256] is the hash of the whole file, as it will be sent. */
data class StoredSegment(val index: Int, val sha256: String, val file: File)

/** A Recording as the folder tells it; [end] is null while it is still open. */
data class StoredRecording(val start: RecordingStart, val end: RecordingEnd?, val segments: List<StoredSegment>)

/**
 * The folder of Segments waiting to be sent, and the only source of truth about them: a Segment
 * exists as soon as its file is in its final place. Each Recording has its own sub-folder:
 *
 * - `start`, written when it starts;
 * - `NNNNNN-<sha256>.segment`, one per Segment;
 * - `end`, written when it ends, as finished or interrupted.
 *
 * Every file is written to a temporary name, synced to disk, then renamed, and its folder synced in
 * turn, so that a file under its final name is always complete and survives a sudden stop. Nothing
 * in this folder is ever readable without the server's key.
 */
class SegmentQueue(private val directory: File) {

    fun open(start: RecordingStart) {
        val folder = folderOf(start.recordingId)
        createDirectory(directory)
        createDirectory(folder)
        writeAtomically(
            File(folder, START),
            "recording=${start.recordingId}\nmode=${start.mode.name}\nstartedAt=${start.startedAt.toEpochMilli()}\n",
        )
    }

    /** Stores the sealed [segmentFile] of Segment [index] of a Recording that was [open]ed. */
    fun add(recordingId: UUID, index: Int, segmentFile: ByteArray): StoredSegment {
        val sha256 = MessageDigest.getInstance("SHA-256").digest(segmentFile).toHex()
        val file = File(folderOf(recordingId), "%06d-%s%s".format(index, sha256, SEGMENT_SUFFIX))
        writeAtomically(file, segmentFile)
        return StoredSegment(index, sha256, file)
    }

    fun close(recordingId: UUID, end: RecordingEnd) {
        writeAtomically(File(folderOf(recordingId), END), "status=${end.status.name}\nsegments=${end.segmentCount}\n")
    }

    /**
     * Run at launch, before any Recording starts: throws away the temporary files left by a sudden
     * stop and what is left of a Recording whose erasing was cut short, and closes every Recording
     * still open as [RecordingEnd.Status.Interrupted].
     */
    fun closeInterrupted() {
        val folders = directory.listFiles(File::isDirectory).orEmpty()
        folders.forEach { folder ->
            folder.listFiles { file -> file.name.endsWith(TEMPORARY_SUFFIX) }.orEmpty().forEach(File::delete)
            if (!File(folder, START).isFile) folder.deleteRecursively()
        }
        recordings().filter { it.end == null }.forEach { recording ->
            close(recording.start.recordingId, RecordingEnd(RecordingEnd.Status.Interrupted, recording.segments.size))
        }
    }

    /** Erases a Segment the server confirmed it keeps. */
    fun delete(segment: StoredSegment) {
        if (!segment.file.delete() && segment.file.exists()) throw IOException("Cannot delete ${segment.file}")
        syncDirectory(segment.file.parentFile)
    }

    /**
     * Erases the folder of a Recording the server knows all of. `start` goes first: should the phone
     * stop halfway, what is left is no longer a Recording, and [closeInterrupted] throws it away.
     */
    fun deleteRecording(recordingId: UUID) {
        val folder = folderOf(recordingId)
        val start = File(folder, START)
        if (start.exists()) {
            if (!start.delete()) throw IOException("Cannot delete $start")
            syncDirectory(folder)
        }
        if (!folder.deleteRecursively()) throw IOException("Cannot delete $folder")
        syncDirectory(directory)
    }

    /** Erases every Recording and its Segments, sent or not. Never while a Recording is being written. */
    fun deleteAll() {
        directory.listFiles().orEmpty().forEach { file ->
            if (!file.deleteRecursively()) throw IOException("Cannot delete $file")
        }
    }

    /** Every Recording in the folder, Segments in order. */
    fun recordings(): List<StoredRecording> =
        directory.listFiles(File::isDirectory).orEmpty().sortedBy { it.name }.mapNotNull(::readRecording)

    private fun readRecording(folder: File): StoredRecording? {
        val start = File(folder, START).takeIf(File::isFile)?.let(::readProperties) ?: return null
        val end = File(folder, END).takeIf(File::isFile)?.let(::readProperties)
        val segments = folder.listFiles { file -> file.name.endsWith(SEGMENT_SUFFIX) }.orEmpty()
            .map { file ->
                val (index, sha256) = file.name.removeSuffix(SEGMENT_SUFFIX).split('-', limit = 2)
                StoredSegment(index.toInt(), sha256, file)
            }
            .sortedBy { it.index }
        return StoredRecording(
            start = RecordingStart(
                recordingId = UUID.fromString(start.getValue("recording")),
                mode = CaptureMode.valueOf(start.getValue("mode")),
                startedAt = Instant.ofEpochMilli(start.getValue("startedAt").toLong()),
            ),
            end = end?.let {
                RecordingEnd(RecordingEnd.Status.valueOf(it.getValue("status")), it.getValue("segments").toInt())
            },
            segments = segments,
        )
    }

    private fun folderOf(recordingId: UUID) = File(directory, recordingId.toString())

    private companion object {
        const val START = "start"
        const val END = "end"
        const val SEGMENT_SUFFIX = ".segment"
        const val TEMPORARY_SUFFIX = ".tmp"

        fun writeAtomically(file: File, text: String) = writeAtomically(file, text.toByteArray(Charsets.UTF_8))

        fun writeAtomically(file: File, bytes: ByteArray) {
            val temporary = File(file.parentFile, file.name + TEMPORARY_SUFFIX)
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (!temporary.renameTo(file)) {
                temporary.delete()
                throw IOException("Cannot move $temporary to $file")
            }
            syncDirectory(file.parentFile)
        }

        /** Creates [folder] if it is missing, durably: see [syncDirectory]. Its parent must exist. */
        fun createDirectory(folder: File) {
            if (folder.isDirectory) return
            if (!folder.mkdir()) throw IOException("Cannot create $folder")
            syncDirectory(folder.parentFile)
        }

        /** Makes a rename or a creation in [folder] durable: until then, a power cut may undo it. */
        fun syncDirectory(folder: File) {
            val channel = try {
                FileChannel.open(folder.toPath(), StandardOpenOption.READ)
            } catch (e: IOException) {
                return // Some file systems cannot open a folder to sync it; the file itself is already synced.
            }
            channel.use { it.force(true) }
        }

        fun readProperties(file: File): Map<String, String> = file.readLines(Charsets.UTF_8)
            .filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
