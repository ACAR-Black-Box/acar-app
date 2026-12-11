package io.github.acar_black_box.app.pairing

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PairingLinkTest {
    @Test
    fun `a link made by the server gives its address, its pairing token and its public key`() {
        val reading = readPairingLink(
            "acar://pair?v=1&u=https%3A%2F%2Facar.exemple.fr&t=$TOKEN&k=$KEY_BASE64URL",
        )

        val link = (reading as PairingLinkReading.Valid).link
        assertEquals("https://acar.exemple.fr", link.address)
        assertEquals(TOKEN, link.pairingToken)
        assertArrayEquals(KEY, link.serverPublicKey)
    }

    @Test
    fun `every kind of address the server makes is accepted`() {
        listOf(
            "https://acar.exemple.fr",
            "https://acar.exemple.fr:8443",
            "http://100.101.102.103:8080",
            "http://[fd7a:115c:a1e0::1]:8080",
            "http://nas:8080",
            "http://nas",
        ).forEach { address ->
            val reading = readPairingLink(link(u = address))
            assertEquals(address, (reading as? PairingLinkReading.Valid)?.link?.address)
        }
    }

    @Test
    fun `text that is not an ACAR Pairing link is told apart`() {
        listOf(
            "Bonjour",
            "",
            "https://acar.exemple.fr",
            "acar://other?v=1&u=https%3A%2F%2Facar.exemple.fr&t=$TOKEN&k=$KEY_BASE64URL",
            "other://pair?v=1&u=https%3A%2F%2Facar.exemple.fr&t=$TOKEN&k=$KEY_BASE64URL",
        ).forEach { text -> assertEquals(text, PairingLinkReading.NotAcar, readPairingLink(text)) }
    }

    @Test
    fun `a link missing a field is not an ACAR Pairing link`() {
        listOf(
            "acar://pair?u=https%3A%2F%2Facar.exemple.fr&t=$TOKEN&k=$KEY_BASE64URL",
            "acar://pair?v=1&t=$TOKEN&k=$KEY_BASE64URL",
            "acar://pair?v=1&u=https%3A%2F%2Facar.exemple.fr&k=$KEY_BASE64URL",
            "acar://pair?v=1&u=https%3A%2F%2Facar.exemple.fr&t=$TOKEN",
            "acar://pair?v=1&u=&t=$TOKEN&k=$KEY_BASE64URL",
            "acar://pair?v=1&u=https%3A%2F%2Facar.exemple.fr&t=&k=$KEY_BASE64URL",
        ).forEach { text -> assertEquals(text, PairingLinkReading.NotAcar, readPairingLink(text)) }
    }

    @Test
    fun `an address that is not the root of an http or https server is refused`() {
        listOf(
            "ftp://acar.exemple.fr",
            "acar.exemple.fr",
            "https://acar.exemple.fr/chemin",
            "https://acar.exemple.fr/",
            "https://acar.exemple.fr?q=1",
            "https://acar.exemple.fr#ancre",
            "https://camille:secret@acar.exemple.fr",
            "https://",
        ).forEach { address -> assertEquals(address, PairingLinkReading.NotAcar, readPairingLink(link(u = address))) }
    }

    @Test
    fun `a key that is not 32 bytes of base64url is refused`() {
        listOf(
            KEY_BASE64URL.dropLast(4),
            KEY_BASE64URL + "AAAA",
            "pas*du*base64",
        ).forEach { key -> assertEquals(key, PairingLinkReading.NotAcar, readPairingLink(link(k = key))) }
    }

    @Test
    fun `a link of another version asks for an update`() {
        assertEquals(PairingLinkReading.UnknownVersion, readPairingLink(link(v = "2")))
        assertEquals(PairingLinkReading.UnknownVersion, readPairingLink("acar://pair?v=2&nouveau=champ"))
    }

    private fun link(v: String = "1", u: String = "https://acar.exemple.fr", t: String = TOKEN, k: String = KEY_BASE64URL) =
        "acar://pair?v=$v&u=${java.net.URLEncoder.encode(u, Charsets.UTF_8)}&t=$t&k=$k"

    private companion object {
        const val TOKEN = "q3bS0x1Yc2Fy-c2VjcmV0X3Rva2VuX2Zvcl90ZXN0cw"
        val KEY = ByteArray(32) { (it * 7).toByte() }

        /** [KEY] written by hand in base64url without padding: an independent source. */
        const val KEY_BASE64URL = "AAcOFRwjKjE4P0ZNVFtiaXB3foWMk5qhqK-2vcTL0tk"
    }
}
