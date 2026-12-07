package io.github.alexbarcelo.openmobilealerts.setup

import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupLinkTest {
    private fun ok(text: String) = (SetupLink.parse(text) as SetupLink.Result.Ok).link

    private fun error(text: String) = (SetupLink.parse(text) as SetupLink.Result.Invalid).error

    @Test
    fun `full link with both urls, percent-encoded`() {
        val link = ok(
            "openmobilealerts://setup?v=1&token=s3cr%2Bt%2Fx%3D%3D" +
                "&external=https%3A%2F%2Fomabridge.example.org%2Fbase&internal=http%3A%2F%2F10.0.0.5%3A8787",
        )
        assertEquals("s3cr+t/x==", link.token)
        assertEquals("https://omabridge.example.org/base", link.externalUrl)
        assertEquals("http://10.0.0.5:8787", link.internalUrl)
        assertTrue(link.hasUrl)
    }

    @Test
    fun `token only, plus as space and unknown params ignored`() {
        val link = ok("  openmobilealerts://setup?token=a+b&v=1&future=x  ")
        assertEquals("a b", link.token)
        assertNull(link.externalUrl)
        assertNull(link.internalUrl)
        assertFalse(link.hasUrl)
    }

    @Test
    fun `errors`() {
        assertEquals(SetupLink.Error.NOT_A_SETUP_LINK, error("https://example.org/?v=1&token=x"))
        assertEquals(SetupLink.Error.NOT_A_SETUP_LINK, error("openmobilealerts://other?v=1&token=x"))
        assertEquals(SetupLink.Error.NOT_A_SETUP_LINK, error("not a link at all"))
        assertEquals(SetupLink.Error.UNSUPPORTED_VERSION, error("openmobilealerts://setup?v=2&token=x"))
        assertEquals(SetupLink.Error.UNSUPPORTED_VERSION, error("openmobilealerts://setup?token=x"))
        assertEquals(SetupLink.Error.MISSING_TOKEN, error("openmobilealerts://setup?v=1&token="))
        assertEquals(SetupLink.Error.BAD_URL, error("openmobilealerts://setup?v=1&token=x&external=ftp%3A%2F%2Fh"))
        assertEquals(SetupLink.Error.BAD_URL, error("openmobilealerts://setup?v=1&token=x&internal=nohost"))
    }

    @Test
    fun `applying keeps urls the link does not carry`() {
        val profile = ProfileEntity(name = "home", bridgeInternalUrl = "http://old.lan", bridgeApiToken = "old")
        val applied = ok("openmobilealerts://setup?v=1&token=new&external=https%3A%2F%2Fb.example.org").applyTo(profile)
        assertEquals("new", applied.bridgeApiToken)
        assertEquals("https://b.example.org", applied.bridgeExternalUrl)
        assertEquals("http://old.lan", applied.bridgeInternalUrl)
        assertEquals("home", applied.name)
    }
}
