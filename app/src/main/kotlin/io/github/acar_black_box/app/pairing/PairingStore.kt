package io.github.acar_black_box.app.pairing

import android.util.Base64
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.crypto.tink.Aead
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.time.Instant

/**
 * The app's Pairing with its server.
 *
 * @property address the server's root, never shown in full once paired: see [maskAddress].
 * @property uploadToken drawn by the phone, it lets it send its Segments to this server only.
 * @property serverPublicKey what Segments are sealed with, read from the Pairing link.
 * @property deviceName the name the Admin gave this phone on the server.
 */
class Pairing(
    val address: String,
    val uploadToken: String,
    val serverPublicKey: ByteArray,
    val deviceName: String,
    val pairedAt: Instant,
) {
    /** Never the address nor the token: a Pairing may end up in a log or a crash report. */
    override fun toString() = "Pairing(deviceName=$deviceName, pairedAt=$pairedAt)"
}

/**
 * Keeps the Pairing in [file], encrypted as a whole with [aead]: in the app, a key of the Android
 * Keystore (see [KeystoreAead]). A copy of the app's files gives away neither the address nor the
 * Upload token.
 *
 * [pairing] is observable: Compose recomposes when it appears or goes.
 */
class PairingStore(private val file: File, private val aead: Aead) {

    var pairing: Pairing? by mutableStateOf(load())
        private set

    /** Marks that the server ended the last Pairing, until the next one: see [forget]. */
    private val revokedMarker = File(file.parentFile, file.name + "-revoked")

    /** Whether the server ended the last Pairing, by revoking this phone; false once paired again. */
    var unpairedByServer: Boolean by mutableStateOf(revokedMarker.exists())
        private set

    fun save(pairing: Pairing) {
        val json = JSONObject()
            .put(ADDRESS, pairing.address)
            .put(UPLOAD_TOKEN, pairing.uploadToken)
            .put(SERVER_PUBLIC_KEY, Base64.encodeToString(pairing.serverPublicKey, Base64.NO_WRAP))
            .put(DEVICE_NAME, pairing.deviceName)
            .put(PAIRED_AT, pairing.pairedAt.toEpochMilli())
        writeAtomically(aead.encrypt(json.toString().toByteArray(Charsets.UTF_8), ASSOCIATED_DATA))
        revokedMarker.delete()
        unpairedByServer = false
        this.pairing = pairing
    }

    /** @param byServer the server revoked this phone: the app says so until it is paired again. */
    fun forget(byServer: Boolean = false) {
        if (byServer) revokedMarker.createNewFile()
        if (file.exists() && !file.delete()) throw IOException("Cannot delete the Pairing")
        unpairedByServer = byServer
        pairing = null
    }

    private fun load(): Pairing? {
        if (!file.exists()) return null
        return try {
            val json = JSONObject(String(aead.decrypt(file.readBytes(), ASSOCIATED_DATA), Charsets.UTF_8))
            Pairing(
                address = json.getString(ADDRESS),
                uploadToken = json.getString(UPLOAD_TOKEN),
                serverPublicKey = Base64.decode(json.getString(SERVER_PUBLIC_KEY), Base64.NO_WRAP),
                deviceName = json.getString(DEVICE_NAME),
                pairedAt = Instant.ofEpochMilli(json.getLong(PAIRED_AT)),
            )
        } catch (e: GeneralSecurityException) {
            // The Keystore key is gone (app data restored elsewhere, Keystore reset): the Pairing is lost.
            Log.w(TAG, "The Pairing cannot be decrypted; the app is no longer paired")
            null
        } catch (e: Exception) {
            // Unreadable file, or a Keystore failing with a runtime error: never crash every launch for it.
            // Only the class is logged: a message could hold part of the Pairing.
            Log.w(TAG, "The Pairing is unreadable (${e.javaClass.simpleName}); the app is no longer paired")
            null
        }
    }

    private fun writeAtomically(bytes: ByteArray) {
        val temporary = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temporary).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw IOException("Cannot store the Pairing")
        }
    }

    private companion object {
        const val TAG = "PairingStore"
        val ASSOCIATED_DATA = "acar pairing v1".toByteArray(Charsets.UTF_8)
        const val ADDRESS = "address"
        const val UPLOAD_TOKEN = "uploadToken"
        const val SERVER_PUBLIC_KEY = "serverPublicKey"
        const val DEVICE_NAME = "deviceName"
        const val PAIRED_AT = "pairedAt"
    }
}
