package io.github.acar_black_box.app.upload

import java.time.Instant

/**
 * What the user is told about the Segments still on the phone.
 *
 * @property waiting Segments waiting to be sent, refused ones aside.
 * @property refused Segments the server refused for good in this process: kept, no longer sent.
 * @property cause why the [waiting] ones are not sent, when it is known.
 */
data class UploadStatus(val waiting: Int = 0, val refused: Int = 0, val cause: WaitCause? = null) {
    /** Nothing left on the phone: the screens say nothing. */
    val isEmpty: Boolean get() = waiting == 0 && refused == 0
}

/** Why Segments wait, as far as the app knows. */
enum class WaitCause {
    /** The server cannot be reached: no network, timeout, connection refused. */
    NoNetwork,

    /** `storage_full`: the server has no room left. */
    ServerFull,

    /** `unsupported_format`: the server is older than this app. */
    ServerOutdated,

    /** `unauthorized`: the server no longer knows this phone's Upload token, after losing its data for instance. */
    PhoneUnknown,
}

/** How a round of sending ended. */
sealed interface UploadOutcome {
    /** Nothing more the server could take now: everything sent, or refused. Also when not paired. */
    data object Done : UploadOutcome

    /** Stopped because the caller asked to, with more to send. */
    data object Paused : UploadOutcome

    /** The server could not be reached: to try again once the network is back. */
    data object Offline : UploadOutcome

    /** The server cannot keep anything for now; nothing is sent before [retryAt]. */
    data class ServerWaiting(val retryAt: Instant) : UploadOutcome

    /** The server revoked this phone: the app is no longer paired, its Segments are gone. */
    data object Revoked : UploadOutcome
}
