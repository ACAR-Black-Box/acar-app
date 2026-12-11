package io.github.acar_black_box.app.pairing

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * One try at pairing with the server of [link]. It lives in memory only: "Retry" sends exactly the
 * same request, so that a phone whose answer got lost does not find its Pairing link "already used".
 *
 * @property uploadToken drawn by the phone: 32 random bytes, base64url without padding.
 */
class PairingAttempt(val link: PairingLink, val uploadToken: String = newUploadToken()) {
    override fun toString() = "PairingAttempt" // Neither the address nor the tokens.
}

/** How the server answered a [PairingAttempt]. */
sealed interface PairingResult {
    /** The phone is now a Device on the server, called [deviceName]. */
    data class Paired(val deviceName: String) : PairingResult

    /** The Pairing link expired, was already used, or is unknown: the server does not say which. */
    data object Invalid : PairingResult

    /** No answer: unknown name, connection refused, timeout, TLS failure. */
    data object Unreachable : PairingResult

    /** Any other answer; [code] is the server's error code, or else the HTTP status. */
    data class Refused(val code: String) : PairingResult
}

/**
 * Talks to a server's pairing API: `POST <address>/api/v1/pairing`.
 *
 * @param model the phone's maker and model, for the Admin's list of Devices.
 * @param appVersion this app's version name.
 */
class PairingClient(
    private val http: OkHttpClient,
    private val model: String,
    private val appVersion: String,
) {
    /** Blocks until the server answers or cannot be reached: not on the main thread. */
    fun pair(attempt: PairingAttempt): PairingResult {
        val body = JSONObject()
            .put("pairing_token", attempt.link.pairingToken)
            .put("upload_token", attempt.uploadToken)
            .put("model", model)
            .put("app_version", appVersion)
            .toString()
            .toRequestBody(JSON)
        val request = Request.Builder().url(attempt.link.address + PATH).post(body).build()
        return try {
            http.newCall(request).execute().use { response ->
                val json = try {
                    JSONObject(response.body.string())
                } catch (e: JSONException) {
                    null
                }
                val error = json?.optString("error")?.takeIf(String::isNotEmpty)
                val name = json?.optString("name")?.takeIf(String::isNotEmpty)
                when {
                    (response.code == 200 || response.code == 201) && name != null -> PairingResult.Paired(name)
                    response.code == 400 && error == "pairing_invalid" -> PairingResult.Invalid
                    else -> PairingResult.Refused(error ?: response.code.toString())
                }
            }
        } catch (e: IOException) {
            // Not logged: the exception's message may hold the server's address.
            PairingResult.Unreachable
        }
    }

    private companion object {
        const val PATH = "/api/v1/pairing"
        val JSON = "application/json".toMediaType()
    }
}

/**
 * The app's HTTP client, for the paired server only. It does not retry by itself: pairing must be
 * replayed by the user, with the same request.
 */
fun newHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(60, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .build()

private val random = SecureRandom()

private fun newUploadToken(): String {
    val bytes = ByteArray(32)
    random.nextBytes(bytes)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
