package io.github.alexbarcelo.openmobilealerts.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class OmaParserTest {

    private fun success(json: String): OmaMessage {
        val result = OmaParser.parse(json)
        assertTrue("expected success, got $result", result is ParseResult.Success)
        return (result as ParseResult.Success).message
    }

    @Test
    fun `parses alert message with all fields`() {
        val msg = success(
            """
            {
              "v": 1,
              "type": "alert",
              "sent": "2026-11-27T10:00:00.123Z",
              "part": [1, 2],
              "items": [
                {
                  "fp": "4e1a8f0c2b7d9e35",
                  "st": "firing",
                  "name": "HighCPU",
                  "sev": "critical",
                  "sum": "CPU above 95% on db-1 for 10m",
                  "lbl": { "instance": "db-1:9100", "job": "node" },
                  "start": "2026-11-27T09:50:00Z",
                  "end": "2026-11-27T10:05:00Z",
                  "gk": "9c1d2e3f4a5b6c7d"
                }
              ]
            }
            """.trimIndent(),
        )
        assertEquals(OmaType.ALERT, msg.type)
        assertEquals(Instant.parse("2026-11-27T10:00:00.123Z"), msg.sent)
        assertEquals(1, msg.partIndex)
        assertEquals(2, msg.partCount)
        assertNull(msg.heartbeat)
        val item = msg.items.single()
        assertEquals("4e1a8f0c2b7d9e35", item.fingerprint)
        assertEquals(AlertStatus.FIRING, item.status)
        assertEquals("HighCPU", item.name)
        assertEquals("critical", item.severity)
        assertEquals("CPU above 95% on db-1 for 10m", item.summary)
        assertEquals(mapOf("instance" to "db-1:9100", "job" to "node"), item.labels)
        assertEquals(Instant.parse("2026-11-27T09:50:00Z"), item.startsAt)
        assertEquals(Instant.parse("2026-11-27T10:05:00Z"), item.endsAt)
        assertEquals("9c1d2e3f4a5b6c7d", item.groupKey)
    }

    @Test
    fun `optional item fields may be omitted`() {
        val msg = success(
            """{"v":1,"type":"alert","sent":"2026-11-27T10:00:00Z","part":[1,1],
               "items":[{"fp":"0000000000000001","st":"resolved","name":"X","start":"2026-11-27T09:00:00Z"}]}""",
        )
        val item = msg.items.single()
        assertEquals(AlertStatus.RESOLVED, item.status)
        assertNull(item.severity)
        assertNull(item.summary)
        assertTrue(item.labels.isEmpty())
        assertNull(item.endsAt)
        assertNull(item.groupKey)
    }

    @Test
    fun `parses requested heartbeat with watchdog`() {
        val msg = success(
            """{"v":1,"type":"heartbeat","sent":"2026-11-27T10:00:00.000Z","part":[1,1],
               "hb":{"reason":"request","req":"3f6c0e2a",
                     "wd":{"st":"firing","age":42,"interval":360,"timeout":3600,"fps":["aaaaaaaaaaaaaaaa"]}},
               "items":[]}""",
        )
        assertEquals(OmaType.HEARTBEAT, msg.type)
        assertTrue(msg.items.isEmpty())
        val hb = msg.heartbeat!!
        assertEquals(HeartbeatReason.REQUEST, hb.reason)
        assertEquals("3f6c0e2a", hb.request)
        val wd = msg.watchdog!!
        assertEquals(WatchdogStatus.FIRING, wd.status)
        assertEquals(42L, wd.ageSeconds)
        assertEquals(360L, wd.intervalSeconds)
        assertEquals(3600L, wd.timeoutSeconds)
        assertEquals(listOf("aaaaaaaaaaaaaaaa"), wd.fingerprints)
    }

    @Test
    fun `parses silent watchdog from a change heartbeat`() {
        val msg = success(
            """{"v":1,"type":"heartbeat","sent":"2026-11-27T10:00:00Z","part":[1,1],
               "hb":{"reason":"change","wd":{"st":"silent","interval":900,"timeout":3600}},"items":[]}""",
        )
        assertEquals(HeartbeatReason.CHANGE, msg.heartbeat!!.reason)
        assertNull(msg.heartbeat!!.request)
        assertEquals(WatchdogStatus.SILENT, msg.watchdog!!.status)
        assertNull(msg.watchdog!!.ageSeconds)
    }

    @Test
    fun `heartbeat reasons, unknown ones count as change`() {
        for ((wire, reason) in listOf(
            "register" to HeartbeatReason.REGISTER,
            "request" to HeartbeatReason.REQUEST,
            "change" to HeartbeatReason.CHANGE,
            "something-new" to HeartbeatReason.CHANGE,
        )) {
            val msg = success(
                """{"v":1,"type":"heartbeat","sent":"2026-11-27T10:00:00Z","part":[1,1],
                   "hb":{"reason":"$wire","wd":{"st":"firing","interval":900}},"items":[]}""",
            )
            assertEquals(reason, msg.heartbeat!!.reason)
        }
    }

    @Test
    fun `a 0_2 heartbeat with hb interval still parses`() {
        val msg = success(
            """{"v":1,"type":"heartbeat","sent":"2026-11-27T10:00:00Z","part":[1,1],
               "hb":{"interval":900,"wd":{"st":"firing","age":1,"interval":900}},"items":[]}""",
        )
        assertEquals(HeartbeatReason.CHANGE, msg.heartbeat!!.reason)
        assertEquals(WatchdogStatus.FIRING, msg.watchdog!!.status)
    }

    @Test
    fun `unknown and unrecognised watchdog states parse as unknown`() {
        for (st in listOf("unknown", "something-new")) {
            val msg = success(
                """{"v":1,"type":"heartbeat","sent":"2026-11-27T10:00:00Z","part":[1,1],
                   "hb":{"reason":"change","wd":{"st":"$st","interval":360}},"items":[]}""",
            )
            val wd = msg.watchdog!!
            assertEquals(WatchdogStatus.UNKNOWN, wd.status)
            assertNull(wd.ageSeconds)
        }
    }

    @Test
    fun `heartbeat without wd has no watchdog`() {
        val msg = success(
            """{"v":1,"type":"heartbeat","sent":"2026-11-27T10:00:00Z","part":[1,1],"hb":{"reason":"request"},"items":[]}""",
        )
        assertNull(msg.watchdog)
    }

    @Test
    fun `heartbeat without hb still parses, as a change without watchdog`() {
        val msg = success("""{"v":1,"type":"heartbeat","sent":"2026-11-27T10:00:00Z","part":[1,1],"items":[]}""")
        assertEquals(HeartbeatReason.CHANGE, msg.heartbeat!!.reason)
        assertNull(msg.watchdog)
    }

    @Test
    fun `parses test message with no items`() {
        val msg = success("""{"v":1,"type":"test","sent":"2026-11-27T10:00:00Z","part":[1,1],"items":[]}""")
        assertEquals(OmaType.TEST, msg.type)
        assertTrue(msg.items.isEmpty())
    }

    @Test
    fun `unknown version is reported as unsupported, even if the shape differs`() {
        val result = OmaParser.parse("""{"v":2,"kind":"something-else","payload":[1,2,3]}""")
        assertEquals(ParseResult.UnsupportedVersion(2), result)
    }

    @Test
    fun `missing version is unsupported`() {
        assertEquals(ParseResult.UnsupportedVersion(null), OmaParser.parse("""{"type":"test"}"""))
    }

    @Test
    fun `unknown fields are ignored at every level`() {
        val msg = success(
            """{"v":1,"type":"alert","sent":"2026-11-27T10:00:00Z","part":[1,1],"future":{"x":1},"extra":"y",
               "items":[{"fp":"0000000000000002","st":"firing","name":"Y","start":"2026-11-27T09:00:00Z","newField":[1]}]}""",
        )
        assertEquals("0000000000000002", msg.items.single().fingerprint)
    }

    @Test
    fun `unknown type is invalid`() {
        val result = OmaParser.parse("""{"v":1,"type":"bogus","sent":"2026-11-27T10:00:00Z","part":[1,1],"items":[]}""")
        assertTrue(result is ParseResult.Invalid)
    }

    @Test
    fun `bad status, bad time, bad part and missing fields are invalid`() {
        val bad = listOf(
            """{"v":1,"type":"alert","sent":"2026-11-27T10:00:00Z","part":[1,1],
               "items":[{"fp":"1","st":"pending","name":"X","start":"2026-11-27T09:00:00Z"}]}""",
            """{"v":1,"type":"alert","sent":"yesterday","part":[1,1],"items":[]}""",
            """{"v":1,"type":"alert","sent":"2026-11-27T10:00:00Z","part":[3,2],"items":[]}""",
            """{"v":1,"type":"alert","sent":"2026-11-27T10:00:00Z","items":[]}""",
            """{"v":1,"type":"alert","sent":"2026-11-27T10:00:00Z","part":[1,1],
               "items":[{"st":"firing","name":"X","start":"2026-11-27T09:00:00Z"}]}""",
            "not json",
            "[1,2]",
        )
        bad.forEach { assertTrue("expected invalid: $it", OmaParser.parse(it) is ParseResult.Invalid) }
    }

    @Test
    fun `parses utf-8 bytes`() {
        val payload = """{"v":1,"type":"alert","sent":"2026-11-27T10:00:00Z","part":[1,1],
            "items":[{"fp":"0000000000000003","st":"firing","name":"Z","sum":"disk full…","start":"2026-11-27T09:00:00Z"}]}"""
        val result = OmaParser.parse(payload.toByteArray(Charsets.UTF_8)) as ParseResult.Success
        assertEquals("disk full…", result.message.items.single().summary)
    }
}
