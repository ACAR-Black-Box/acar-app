package io.github.acar_black_box.app.pairing

import org.junit.Assert.assertEquals
import org.junit.Test

class MaskedAddressTest {
    @Test
    fun `a domain name shows only the scheme and its top-level domain`() {
        assertEquals("https://*****.fr", maskAddress("https://acar.exemple.fr"))
        assertEquals("https://*****.fr", maskAddress("https://exemple.fr"))
    }

    @Test
    fun `subdomains, however many, leave only the top-level domain`() {
        assertEquals("https://*****.net", maskAddress("https://nas.tail1234.ts.net"))
    }

    @Test
    fun `the port never shows`() {
        assertEquals("https://*****.fr", maskAddress("https://acar.exemple.fr:8443"))
        assertEquals("http://*****", maskAddress("http://nas:8080"))
    }

    @Test
    fun `an IP address shows nothing but the scheme`() {
        assertEquals("http://*****", maskAddress("http://100.101.102.103:8080"))
        assertEquals("http://*****", maskAddress("http://100.101.102.103"))
        assertEquals("http://*****", maskAddress("http://[fd7a::1]:8080"))
        assertEquals("https://*****", maskAddress("https://[fd7a:115c:a1e0::1]"))
    }

    @Test
    fun `a short name shows nothing but the scheme`() {
        assertEquals("http://*****", maskAddress("http://nas"))
    }

    @Test
    fun `the length of the name does not show`() {
        assertEquals(maskAddress("https://a.fr"), maskAddress("https://un-nom-de-serveur-tres-long.exemple.fr"))
    }
}
