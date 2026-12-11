package io.github.acar_black_box.tools

import io.github.acar_black_box.app.recording.HpkeSegmentOpener
import io.github.acar_black_box.app.recording.RecordingEnd
import io.github.acar_black_box.app.recording.SegmentQueue
import io.github.acar_black_box.app.recording.StoredRecording
import java.io.File
import java.security.GeneralSecurityException
import java.security.MessageDigest
import kotlin.system.exitProcess

/**
 * Checks a Segment folder pulled from a debug build, then writes every Segment in clear and the
 * Recording joined into one MP4 next to it, in `<folder>-verified/`.
 *
 * Arguments: the pulled folder (the app's `recordings` folder), and a file holding the private key
 * of the server the app was paired with, 32 bytes in hexadecimal.
 */
fun main(args: Array<String>) {
    require(args.size == 2) { "Usage: <segment folder> <private key file>" }
    val input = File(args[0])
    require(input.isDirectory) { "Not a folder: $input" }
    val opener = HpkeSegmentOpener(File(args[1]).readText().trim().hexToByteArray())
    val output = File(input.parentFile, input.name + "-verified")

    val recordings = SegmentQueue(input).recordings()
    if (recordings.isEmpty()) fail("No Recording in $input: give the app's recordings folder.")
    val problems = recordings.flatMap { verify(it, opener, File(output, it.start.recordingId.toString())) }
    if (problems.isNotEmpty()) fail(problems.joinToString("\n", prefix = "Problems found:\n") { "  - $it" })
    println("All ${recordings.size} Recording(s) verified, written to $output")
}

/** Returns what is wrong with [recording]; writes what could be opened to [output]. */
private fun verify(recording: StoredRecording, opener: HpkeSegmentOpener, output: File): List<String> {
    val id = recording.start.recordingId
    val problems = mutableListOf<String>()
    val end = recording.end
    println("Recording $id (${recording.start.mode}, started ${recording.start.startedAt}): " +
        "${recording.segments.size} Segment(s), ${end?.status ?: "still open"}")

    when {
        end == null -> problems += "$id has no end: the app has not been relaunched since it was cut."
        end.segmentCount != recording.segments.size ->
            problems += "$id ends with ${end.segmentCount} Segments but has ${recording.segments.size}."
        end.status == RecordingEnd.Status.Interrupted -> println("  interrupted: cut short, found at the next launch")
        else -> Unit
    }
    val indexes = recording.segments.map { it.index }
    if (indexes != indexes.indices.toList()) problems += "$id is not numbered 0..${indexes.size - 1}: $indexes"

    output.mkdirs()
    val clearFiles = recording.segments.mapNotNull { segment ->
        val bytes = segment.file.readBytes()
        if (sha256(bytes) != segment.sha256) {
            problems += "${segment.file.name}: the file does not match its SHA-256."
        }
        val opened = try {
            opener.open(bytes)
        } catch (e: GeneralSecurityException) {
            problems += "${segment.file.name}: cannot be opened with this key ($e): was the app paired with this server?"
            return@mapNotNull null
        }
        val header = opened.header
        if (header.recordingId != id || header.index != segment.index || header.mode != recording.start.mode) {
            problems += "${segment.file.name}: its header says $header."
        }
        File(output, "%06d.mp4".format(segment.index)).apply { writeBytes(opened.content) }
    }
    if (clearFiles.isNotEmpty()) join(clearFiles, File(output.parentFile, "$id.mp4"))?.let { problems += it }
    return problems
}

/** Joins the Segments without re-encoding, as the server will; returns a problem, if any. */
private fun join(segments: List<File>, joined: File): String? {
    val list = File(segments.first().parentFile, "segments.txt")
    list.writeText(segments.joinToString("") { "file '${it.name}'\n" })
    val command = listOf("ffmpeg", "-loglevel", "error", "-y", "-f", "concat", "-safe", "0",
        "-i", list.absolutePath, "-c", "copy", joined.absolutePath)
    val exitCode = try {
        ProcessBuilder(command).inheritIO().start().waitFor()
    } catch (e: java.io.IOException) {
        return "ffmpeg is needed to join the Segments ($e); the clear Segments are in ${list.parentFile}."
    }
    if (exitCode != 0) return "ffmpeg could not join the Segments into $joined."
    println("  joined into $joined")
    return null
}

private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun fail(message: String): Nothing {
    System.err.println(message)
    exitProcess(1)
}
