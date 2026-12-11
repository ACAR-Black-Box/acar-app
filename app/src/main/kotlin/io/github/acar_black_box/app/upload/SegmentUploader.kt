package io.github.acar_black_box.app.upload

import android.content.Context
import android.util.Log
import io.github.acar_black_box.app.pairing.AppPairing
import io.github.acar_black_box.app.pairing.Pairing
import io.github.acar_black_box.app.pairing.newHttpClient
import io.github.acar_black_box.app.recording.RecordingEnd
import io.github.acar_black_box.app.recording.SegmentQueue
import io.github.acar_black_box.app.recording.StoredRecording
import io.github.acar_black_box.app.recording.StoredSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Sends what waits in the folder of Recordings to the paired server, one request at a time: the
 * ends of Recordings, then the Segments, most recent first. The folder stays the only source of
 * truth: a Segment leaves it only once the server's Receipt returns its hash, and the folder of a
 * Recording goes once its end is confirmed and none of its Segments is left.
 *
 * One instance per process, shared by the recording service during a Recording and by the
 * background work otherwise; only one of them sends at a time. What it learns (confirmed ends,
 * refused Segments, how long the server asked to wait) lasts as long as the process.
 *
 * @param clock times the waits the server asks for.
 */
class SegmentUploader(
    private val queue: SegmentQueue,
    private val pairing: AppPairing,
    private val http: OkHttpClient,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val mutex = Mutex()

    private val _status = MutableStateFlow(UploadStatus())

    /** What waits and why, for the screens and the sending notification. */
    val status: StateFlow<UploadStatus> = _status.asStateFlow()

    /**
     * Stops the Recording in progress, if any, and returns once it is closed: run before the app
     * unpairs on the server's word, which erases the folder the Recording writes into.
     */
    @Volatile
    var beforeRevocation: (suspend () -> Unit)? = null

    /** Whether [SegmentQueue.closeInterrupted] already ran in this process. */
    private var interruptedClosed = false

    /** Recordings whose end the server confirmed in this process; not written down, sent again next time. */
    private val confirmedEnds: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    /** Ends the server refused: skipped for the rest of the process, tried once more by the next one. */
    private val refusedEnds: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    /** Refused Segments, by file: skipped for the rest of the process, tried once more by the next one. */
    private val refusedSegments: MutableSet<File> = ConcurrentHashMap.newKeySet()

    /** The Pairing the waits below were learnt with: a new one starts afresh. */
    private var pairedWith: Pairing? = null

    /** How long the server asked to wait last time; null when it last kept a Segment. */
    private var serverDelay: Duration? = null

    /** Nothing is sent before this instant, unless null. */
    private var retryAt: Instant? = null

    @Volatile
    private var cause: WaitCause? = null

    /**
     * Sends what waits until nothing is left that the server could take, or something stops it.
     *
     * @param keepGoing asked before each request; sending stops with [UploadOutcome.Paused] once it says no.
     */
    suspend fun send(keepGoing: () -> Boolean = { true }): UploadOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeInterruptedOnce()
            val outcome = drain(keepGoing)
            cause = when (outcome) {
                UploadOutcome.Done, UploadOutcome.Revoked -> null
                UploadOutcome.Offline -> WaitCause.NoNetwork
                UploadOutcome.Paused, is UploadOutcome.ServerWaiting -> cause
            }
            publish()
            outcome
        }
    }

    /** Reads again how many Segments wait: at launch, before anything is sent. */
    suspend fun refresh() = withContext(Dispatchers.IO) { publish() }

    /**
     * Once per process, before any Recording starts in it: see [SegmentQueue.closeInterrupted].
     * Whoever needs it first runs it, the recording service or the background work.
     */
    fun closeInterruptedOnce() = synchronized(this) {
        if (!interruptedClosed) {
            queue.closeInterrupted()
            interruptedClosed = true
        }
    }

    private suspend fun drain(keepGoing: () -> Boolean): UploadOutcome {
        val paired = pairing.pairing ?: return UploadOutcome.Done
        if (paired !== pairedWith) {
            pairedWith = paired
            serverDelay = null
            retryAt = null
            cause = null
        }
        retryAt?.let { if (clock.instant() < it) return UploadOutcome.ServerWaiting(it) }
        while (keepGoing()) {
            val reply = when (val item = next() ?: return UploadOutcome.Done) {
                is Item.End -> sendEnd(paired, item)
                is Item.Segment -> sendSegment(paired, item)
            }
            when (reply) {
                Reply.Accepted -> {
                    serverDelay = null
                    retryAt = null
                    cause = null
                    // A line already on screen counts down; otherwise it would flash at every Segment.
                    if (!_status.value.isEmpty) publish()
                }
                Reply.Refused, Reply.Gone -> Unit
                Reply.Offline -> return UploadOutcome.Offline
                Reply.Revoked -> {
                    withContext(NonCancellable) {
                        Log.w(TAG, "This phone was revoked by the server: unpairing")
                        beforeRevocation?.invoke()
                        pairing.unpair(byServer = true)
                        // Now, as whoever called may have been cancelled meanwhile: stopping the Recording stops its sending.
                        cause = null
                        publish()
                    }
                    return UploadOutcome.Revoked
                }
                // Damaged again and again: something on the way keeps altering it, wait as for the server.
                is Reply.ServerWait, Reply.Damaged -> {
                    val delay = serverDelay?.multipliedBy(2)?.coerceAtMost(MAX_SERVER_DELAY) ?: FIRST_SERVER_DELAY
                    serverDelay = delay
                    val at = clock.instant() + delay
                    retryAt = at
                    cause = (reply as? Reply.ServerWait)?.cause
                    Log.i(TAG, "The server cannot keep anything for now ($cause); next try in $delay")
                    return UploadOutcome.ServerWaiting(at)
                }
            }
        }
        return UploadOutcome.Paused
    }

    /**
     * What to send next. Every end the server does not know yet comes first, as it tells the server
     * which Segments to wait for; then the most recent Segment: the latest Recording, its highest number.
     */
    private fun next(): Item? {
        val recordings = queue.recordings().sortedByDescending { it.start.startedAt }
        recordings.firstOrNull { recording ->
            val id = recording.start.recordingId
            recording.end != null && id !in confirmedEnds && id !in refusedEnds
        }?.let { return Item.End(it, it.end!!) }
        return recordings.firstNotNullOfOrNull { recording ->
            recording.segments.filter { it.file !in refusedSegments }.maxByOrNull { it.index }?.let { Item.Segment(recording, it) }
        }
    }

    private suspend fun sendEnd(paired: Pairing, item: Item.End): Reply {
        val id = item.recording.start.recordingId
        val body = JSONObject()
            .put("status", if (item.end.status == RecordingEnd.Status.Finished) "finished" else "interrupted")
            .put("segments", item.end.segmentCount)
            .toString()
            .toRequestBody(JSON)
        val reply = call(paired, "/api/v1/recordings/$id/end", REFUSED_END, confirms = { true }) { put(body) }
        when (reply) {
            Reply.Accepted -> {
                confirmedEnds += id
                eraseIfComplete(item.recording, segmentsLeft = item.recording.segments.size)
            }
            Reply.Refused -> refusedEnds += id
            else -> Unit
        }
        return reply
    }

    private suspend fun sendSegment(paired: Pairing, item: Item.Segment): Reply {
        val segment = item.segment
        val digest = Base64.getEncoder().encodeToString(segment.sha256.hexToByteArray())
        var reply: Reply
        var attempts = 0
        do {
            // Erased meanwhile, by an unpairing: the folder tells what is left.
            if (!segment.file.isFile) return Reply.Gone
            reply = call(paired, SEGMENTS, REFUSED_SEGMENT, confirms = { it?.optString("sha256") == segment.sha256 }) {
                header("Content-Digest", "sha-256=:$digest:")
                post(segment.file.asRequestBody(OCTET_STREAM))
            }
            attempts++
        } while (reply == Reply.Damaged && attempts <= MAX_RESENDS)
        when (reply) {
            Reply.Accepted -> {
                queue.delete(segment)
                eraseIfComplete(item.recording, segmentsLeft = item.recording.segments.size - 1)
            }
            Reply.Refused -> refusedSegments += segment.file
            else -> Unit
        }
        return reply
    }

    /** Erases the folder of [recording] once the server knows its end and none of its Segments is left. */
    private fun eraseIfComplete(recording: StoredRecording, segmentsLeft: Int) {
        val id = recording.start.recordingId
        if (id in confirmedEnds && segmentsLeft == 0) queue.deleteRecording(id)
    }

    /**
     * Cancelling the caller cancels the request: a background work stopped by Android, or a Recording
     * ending, does not leave a request running on.
     *
     * @param refused the error codes that resending will not change.
     * @param confirms whether a success answer is the one expected.
     */
    private suspend fun call(
        paired: Pairing,
        path: String,
        refused: Set<String>,
        confirms: (JSONObject?) -> Boolean,
        build: Request.Builder.() -> Unit,
    ): Reply {
        val request = Request.Builder()
            .url(paired.address + path)
            .header("Authorization", "Bearer ${paired.uploadToken}")
            .apply(build)
            .build()
        val (code, json) = try {
            http.newCall(request).answer()
        } catch (e: IOException) {
            // Not logged in full: the exception's message may hold the server's address.
            Log.i(TAG, "The server cannot be reached (${e.javaClass.simpleName})")
            return Reply.Offline
        }
        val error = json?.optString("error")?.takeIf(String::isNotEmpty)
        return when {
            code in 200..299 -> if (confirms(json)) Reply.Accepted else Reply.ServerWait(null)
            code == 401 && error == "device_revoked" -> Reply.Revoked
            code == 401 -> Reply.ServerWait(WaitCause.PhoneUnknown)
            error in refused -> Reply.Refused
            error == "digest_mismatch" -> Reply.Damaged
            error == "storage_full" -> Reply.ServerWait(WaitCause.ServerFull)
            error == "unsupported_format" -> Reply.ServerWait(WaitCause.ServerOutdated)
            else -> Reply.ServerWait(null)
        }
    }

    /** The status and the JSON body of the answer; the body is null when it is not JSON. */
    private suspend fun Call.answer(): Pair<Int, JSONObject?> = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                val answer = try {
                    response.use { it.code to it.body.string() }
                } catch (e: IOException) {
                    return continuation.resumeWithException(e)
                }
                val json = try {
                    JSONObject(answer.second)
                } catch (e: JSONException) {
                    null
                }
                continuation.resume(answer.first to json)
            }
        })
    }

    /** Counts what waits, from the folder. */
    private fun publish() {
        val segments = queue.recordings().flatMap { it.segments }
        val refused = segments.count { it.file in refusedSegments }
        val waiting = segments.size - refused
        _status.value = UploadStatus(waiting, refused, cause.takeIf { waiting > 0 })
    }

    private sealed interface Item {
        class End(val recording: StoredRecording, val end: RecordingEnd) : Item
        class Segment(val recording: StoredRecording, val segment: StoredSegment) : Item
    }

    /** How the server answered one request. */
    private sealed interface Reply {
        /** It keeps the Segment, or knows the end. */
        data object Accepted : Reply

        /** For a reason that resending will not change. */
        data object Refused : Reply

        /** The Segment arrived damaged: `digest_mismatch`. */
        data object Damaged : Reply

        /** It cannot keep anything for now, for [cause] when it is one the user is told. */
        data class ServerWait(val cause: WaitCause?) : Reply

        /** Not sent: the Segment was erased meanwhile, by an unpairing. */
        data object Gone : Reply

        /** No answer at all. */
        data object Offline : Reply

        /** `device_revoked`: the Admin revoked this phone. */
        data object Revoked : Reply
    }

    companion object {
        private const val TAG = "SegmentUploader"
        private const val SEGMENTS = "/api/v1/segments"
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
        private val JSON = "application/json".toMediaType()

        /** A Segment damaged on the way is sent again at once, this many times at most. */
        private const val MAX_RESENDS = 3
        private val FIRST_SERVER_DELAY: Duration = Duration.ofMinutes(1)
        private val MAX_SERVER_DELAY: Duration = Duration.ofMinutes(30)

        private val REFUSED_SEGMENT = setOf(
            "segment_invalid", "segment_undecryptable", "segment_conflict", "segment_beyond_end",
            "recording_conflict", "segment_too_large",
        )
        private val REFUSED_END = setOf("end_conflict", "recording_conflict")

        @Volatile
        private var instance: SegmentUploader? = null

        /** The one instance of the app's process. */
        fun of(context: Context): SegmentUploader = instance ?: synchronized(this) {
            instance ?: SegmentUploader(
                queue = SegmentQueue(AppPairing.segmentFolder(context)),
                pairing = AppPairing.of(context),
                http = newUploadHttpClient(),
            ).also { instance = it }
        }

        /**
         * The pairing client, without its limit on a whole call: a Segment of a few megabytes may take
         * minutes on a slow link. A connection that stalls still fails after its read or write timeout.
         */
        private fun newUploadHttpClient(): OkHttpClient = newHttpClient().newBuilder()
            .callTimeout(Duration.ZERO)
            .writeTimeout(Duration.ofSeconds(30))
            .build()
    }
}
