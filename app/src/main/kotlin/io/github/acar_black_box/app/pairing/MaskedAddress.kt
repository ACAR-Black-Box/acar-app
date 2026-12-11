package io.github.acar_black_box.app.pairing

/** Shown in place of the hidden part of a server's address, whatever its length. */
private const val MASK = "*****"

/**
 * The only form in which a paired server's address is ever shown: the scheme, then [MASK], then the
 * top-level domain when the host is a domain name of several labels. Neither an IP address, nor the
 * port, nor the length of the name shows.
 *
 * For instance `acar.exemple.fr` in https shows as `https:` then `//`, [MASK] and `.fr`; an IP address
 * with a port shows as the scheme and [MASK] only. See MaskedAddressTest.
 *
 * @param address an address as a Pairing link carries it: see [readPairingLink].
 */
fun maskAddress(address: String): String {
    val scheme = address.substringBefore("://")
    val host = address.substringAfter("://")
    if (host.startsWith("[")) return "$scheme://$MASK" // IPv6
    val name = host.substringBefore(':')
    val labels = name.split('.')
    val isIpv4 = labels.all { label -> label.isNotEmpty() && label.all(Char::isDigit) }
    return if (labels.size < 2 || isIpv4) "$scheme://$MASK" else "$scheme://$MASK.${labels.last()}"
}
