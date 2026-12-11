package io.github.acar_black_box.app.pairing

import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.util.Base64

/**
 * A Pairing link, as a server makes it for one Pairing (protocol of acar-server#9):
 * `acar://pair?v=1&u=<address>&t=<pairing token>&k=<server public key, base64url>`.
 *
 * The server's public key comes from the link, never from the network: on a plain HTTP link nobody
 * in between can swap it for theirs (ADR 0003).
 *
 * @property address the server's root, `http(s)://host[:port]`, as the server wrote it.
 * @property serverPublicKey the server's 32-byte X25519 public key, for HPKE.
 */
class PairingLink(val address: String, val pairingToken: String, val serverPublicKey: ByteArray)

/** What a scanned or opened text turned out to be. */
sealed interface PairingLinkReading {
    data class Valid(val link: PairingLink) : PairingLinkReading

    /** Anything but a Pairing link of a server: another QR code, a mangled link. */
    data object NotAcar : PairingLinkReading

    /** A Pairing link of a version this app does not know: the server is newer. */
    data object UnknownVersion : PairingLinkReading
}

/** Reads [text], as scanned from a QR code or received as a link. */
fun readPairingLink(text: String): PairingLinkReading {
    val uri = parseUri(text) ?: return PairingLinkReading.NotAcar
    if (uri.scheme != "acar" || uri.rawAuthority != "pair" || !uri.rawPath.isNullOrEmpty() || uri.rawFragment != null) {
        return PairingLinkReading.NotAcar
    }
    val fields = uri.rawQuery.orEmpty().split('&').filter(String::isNotEmpty).associate { field ->
        decode(field.substringBefore('=')) to decode(field.substringAfter('=', ""))
    }
    when (fields["v"]) {
        null -> return PairingLinkReading.NotAcar
        VERSION -> Unit
        else -> return PairingLinkReading.UnknownVersion
    }
    val address = fields["u"]?.takeIf(::isServerRoot) ?: return PairingLinkReading.NotAcar
    val pairingToken = fields["t"]?.takeIf(String::isNotEmpty) ?: return PairingLinkReading.NotAcar
    val key = fields["k"]?.let(::decodeKey) ?: return PairingLinkReading.NotAcar
    return PairingLinkReading.Valid(PairingLink(address, pairingToken, key))
}

private const val VERSION = "1"
private const val KEY_SIZE = 32

/** `http(s)://host[:port]` and nothing more: no credentials, path, query nor fragment. */
private fun isServerRoot(address: String): Boolean {
    val uri = parseUri(address) ?: return false
    return (uri.scheme == "http" || uri.scheme == "https") &&
        !uri.host.isNullOrEmpty() &&
        uri.rawUserInfo == null &&
        uri.rawPath.isNullOrEmpty() &&
        uri.rawQuery == null &&
        uri.rawFragment == null &&
        !address.endsWith(":")
}

private fun decodeKey(base64url: String): ByteArray? = try {
    Base64.getUrlDecoder().decode(base64url).takeIf { it.size == KEY_SIZE }
} catch (e: IllegalArgumentException) {
    null
}

private fun decode(text: String): String = try {
    URLDecoder.decode(text, "UTF-8")
} catch (e: IllegalArgumentException) {
    "" // Malformed escape: the field is as good as missing.
}

private fun parseUri(text: String): URI? = try {
    URI(text)
} catch (e: URISyntaxException) {
    null
}
