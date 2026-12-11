package io.github.acar_black_box.app.pairing

import android.content.Context
import android.os.Build
import io.github.acar_black_box.app.recording.SegmentQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock
import java.time.Instant

/**
 * The app's Pairing, from the request to the server until the app forgets it. [pairing] is
 * observable: Compose recomposes when it appears or goes.
 *
 * @param segments the Segments waiting to be sent, sealed for the paired server.
 */
class AppPairing(
    private val store: PairingStore,
    private val client: PairingClient,
    private val segments: SegmentQueue,
    private val clock: Clock = Clock.systemUTC(),
) {
    val pairing: Pairing? get() = store.pairing

    /** Whether the server ended the last Pairing by revoking this phone; observable, like [pairing]. */
    val unpairedByServer: Boolean get() = store.unpairedByServer

    /**
     * Sends [attempt] to its server; once the server agrees, the app is paired. Not cancellable:
     * should the screen go away meanwhile (activity recreated), a Device the server created is
     * still kept, instead of being left orphaned with its Pairing link used up.
     */
    suspend fun pair(attempt: PairingAttempt): PairingResult = withContext(NonCancellable + Dispatchers.IO) {
        val result = client.pair(attempt)
        if (result is PairingResult.Paired) {
            val link = attempt.link
            store.save(Pairing(link.address, attempt.uploadToken, link.serverPublicKey, result.deviceName, Instant.now(clock)))
        }
        result
    }

    /** How many Segments unpairing would lose. */
    suspend fun pendingSegmentCount(): Int = withContext(Dispatchers.IO) {
        segments.recordings().sumOf { it.segments.size }
    }

    /**
     * Forgets the Pairing and erases the Segments waiting to be sent: sealed for this server and
     * without an Upload token, nobody could ever send them. Local only, the server is not told.
     * Never while a Recording is being written.
     *
     * @param byServer the server answered that this phone was revoked (ADR 0004).
     */
    suspend fun unpair(byServer: Boolean = false) = withContext(Dispatchers.IO) {
        segments.deleteAll()
        store.forget(byServer)
    }

    companion object {
        @Volatile
        private var instance: AppPairing? = null

        /** The one instance of the app's process, shared by the screens and the recording service. */
        fun of(context: Context): AppPairing = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(context: Context): AppPairing {
            val versionName = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
            return AppPairing(
                store = PairingStore(File(context.noBackupFilesDir, "pairing"), KeystoreAead.get()),
                client = PairingClient(newHttpClient(), "${Build.MANUFACTURER} ${Build.MODEL}", versionName),
                segments = SegmentQueue(segmentFolder(context)),
            )
        }

        /** Where the Segments wait to be sent. */
        fun segmentFolder(context: Context) = File(context.filesDir, "recordings")
    }
}
