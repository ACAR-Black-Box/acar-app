import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AppVersionTest {

    @Test
    fun `a release tag gives its version name and a version code built from its parts`() {
        assertEquals(AppVersion(name = "1.2.3", code = 10203), AppVersion.fromTag("v1.2.3"))
    }

    @Test
    fun `a tag without the v prefix is rejected`() {
        val error = assertFailsWith<IllegalArgumentException> { AppVersion.fromTag("1.2.3") }
        assertContains(error.message.orEmpty(), "1.2.3")
    }

    @Test
    fun `a tag with a non-numeric part is rejected`() {
        for (tag in listOf("v1.2.x", "v1.b.3", "v1.2.3-rc1", "v1.2")) {
            assertFailsWith<IllegalArgumentException>(tag) { AppVersion.fromTag(tag) }
        }
    }

    @Test
    fun `a tag with leading zeros is rejected, so the release name matches the version name`() {
        for (tag in listOf("v01.2.3", "v1.02.3", "v1.2.03")) {
            assertFailsWith<IllegalArgumentException>(tag) { AppVersion.fromTag(tag) }
        }
    }

    @Test
    fun `a tag whose minor or patch part reaches 100 is rejected`() {
        for (tag in listOf("v1.100.0", "v1.0.100")) {
            assertFailsWith<IllegalArgumentException>(tag) { AppVersion.fromTag(tag) }
        }
    }

    @Test
    fun `a tag that would not give a valid Android version code is rejected`() {
        for (tag in listOf("v0.0.0", "v210000.0.1", "v99999999999.0.0")) {
            assertFailsWith<IllegalArgumentException>(tag) { AppVersion.fromTag(tag) }
        }
    }

    @Test
    fun `the largest major version still gives a valid Android version code`() {
        assertEquals(AppVersion(name = "210000.0.0", code = 2_100_000_000), AppVersion.fromTag("v210000.0.0"))
    }
}
