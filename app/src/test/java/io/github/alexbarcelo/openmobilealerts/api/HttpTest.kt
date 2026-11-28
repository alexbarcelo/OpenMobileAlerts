package io.github.alexbarcelo.openmobilealerts.api

import io.github.alexbarcelo.openmobilealerts.api.Http.auth
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.time.Instant

class HttpTest {
    @Test
    fun `non-JSON body is a malformed response`() {
        assertThrows(MalformedResponseException::class.java) {
            Http.decode(BridgeClient.VapidResponse.serializer(), "<html>login</html>")
        }
    }

    @Test
    fun `JSON of the wrong shape is a malformed response`() {
        assertThrows(MalformedResponseException::class.java) {
            Http.decode(BridgeClient.VapidResponse.serializer(), """{"other":1}""")
        }
    }

    @Test
    fun `alert with bad startsAt is a malformed response`() {
        val body = """[{"fingerprint":"a","startsAt":"yesterday"}]"""
        assertThrows(MalformedResponseException::class.java) {
            Http.decode(ListSerializer(AlertmanagerClient.GettableAlert.serializer()), body).map { it.toRemote() }
        }
    }

    @Test
    fun `device registration response with and without a lease`() {
        assertEquals(
            BridgeClient.DeviceId("x", 259200),
            Http.decode(BridgeClient.DeviceId.serializer(), """{"id":"x","ttl":259200}"""),
        )
        assertEquals(BridgeClient.DeviceId("x"), Http.decode(BridgeClient.DeviceId.serializer(), """{"id":"x"}"""))
        assertEquals(
            BridgeClient.DeviceId("x", 60),
            Http.decode(BridgeClient.DeviceId.serializer(), """{"id":"x","ttl":60,"extra":{"a":1}}"""),
        )
    }

    @Test
    fun `timestamps in UTC and with an offset parse`() {
        assertEquals(Instant.parse("2026-11-27T10:00:00.123Z"), Http.timestamp("2026-11-27T10:00:00.123Z"))
        assertEquals(Instant.parse("2026-11-27T08:00:00Z"), Http.timestamp("2026-11-27T10:00:00+02:00"))
    }

    @Test
    fun `invalid bearer token is an IOException, not a crash`() {
        assertThrows(IOException::class.java) {
            Request.Builder().url("http://example.invalid/").auth(HttpAuth.Bearer("abc\ndef"))
        }
    }
}
