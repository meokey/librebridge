package io.github.meokey.librebridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogExportTest {

    @Test
    fun `names keep first and last letters only`() {
        assertEquals("B***L C***N", Anonymize.maskName("Bill Chen"))
        assertEquals("W***I L***", Anonymize.maskName("Weiwei Li")) // 2-letter part: first only
        assertEquals("B***", Anonymize.maskName("Bo"))
        assertEquals("B***", Anonymize.maskName("B"))
        assertEquals("W***I", Anonymize.maskName("  Weiwei "))
        assertEquals("", Anonymize.maskName(""))
    }

    @Test
    fun `emails are masked`() {
        assertEquals("b***@e***.com", Anonymize.maskEmail("bill@example.com"))
        assertEquals("***", Anonymize.maskEmail("not-an-email"))
    }

    @Test
    fun `patient id becomes a stable hash tag`() {
        val tag = Anonymize.maskPatientId("patient-123")
        assertTrue(tag.matches(Regex("patient#[0-9a-f]{8}")))
        assertEquals(tag, Anonymize.maskPatientId("patient-123"))
        assertFalse(tag.contains("patient-123"))
        assertEquals("patient#none", Anonymize.maskPatientId(""))
    }

    @Test
    fun `redact scrubs emails uuids and long tokens`() {
        val dirty = "fail for bill@example.com id " +
            "00000000-0000-4000-8000-000000000001 token abcdefghijklmnopqrstuvwxyz012345"
        val clean = Anonymize.redact(dirty)
        assertFalse(clean.contains("bill@example.com"))
        assertFalse(clean.contains("00000000"))
        assertFalse(clean.contains("abcdefghijklmnopqrstuvwxyz"))
        assertTrue(clean.contains("b***@e***.com"))
    }

    @Test
    fun `export contains no raw identifiers or values`() {
        val export = LogExport.build(
            versionName = "0.4.4",
            exportedAt = "2026-12-20T22:30:00-05:00",
            maskedFollowerEmail = Anonymize.maskEmail("bill@example.com"),
            maskedPatientName = Anonymize.maskName("Bill Chen"),
            maskedPatientId = Anonymize.maskPatientId("patient-123"),
            connectionCount = 1,
            roundLines = listOf("12/20/26, 10:15 PM  ok  n=12 conn=1"),
        )
        assertTrue(export.contains("B***L C***N"))
        assertTrue(export.contains(
            "only masked names/emails and hashed identifiers; " +
                "never credentials or glucose values"))
        assertFalse(export.contains("no names, ids"))
        assertTrue(export.contains("b***@e***.com"))
        assertFalse(export.contains("Bill"))
        assertFalse(export.contains("patient-123"))
        assertFalse(export.contains("example.com"))
    }

    @Test
    fun `connections parse anonymises the name at parse time`() {
        val json = """{"status":0,"data":[{"patientId":"p1",""" +
            """"firstName":"Bill","lastName":"Chen"}]}"""
        val info = LibreLinkUpClient.parseConnectionInfo(json)
        assertEquals(1, info.count)
        assertEquals("p1", info.patientId)
        assertEquals("B***L C***N", info.maskedName)
    }

    @Test
    fun `event log round-trips and sanitises pii`() {
        val events = listOf(
            EventLog.Event(200, "ui", "tap connect endpoint=api-ca"),
            EventLog.Event(100, "screen", "tab librelinkup"),
        )
        assertEquals(events, EventLog.decode(EventLog.encode(events)))
        assertEquals(emptyList<EventLog.Event>(), EventLog.decode(null))
        val dirty = EventLog.sanitize("tap connect bill@example.com " +
            "00000000-0000-4000-8000-000000000001 |newline\n")
        assertFalse(dirty.contains("bill@example.com"))
        assertFalse(dirty.contains("00000000"))
        assertFalse(dirty.contains("|"))
    }

    @Test
    fun `export env header is redacted too`() {
        val export = LogExport.build(
            versionName = "0.4.4", exportedAt = "t",
            maskedFollowerEmail = null, maskedPatientName = null,
            maskedPatientId = null, connectionCount = 0,
            roundLines = emptyList(),
            envLines = listOf("device: Pixel", "contact bill@example.com"),
        )
        assertTrue(export.contains("device: Pixel"))
        assertFalse(export.contains("bill@example.com"))
    }

    @Test
    fun `log retention is full with disclosed safety cap`() {
        // No 10-round truncation: kept until manual clear.
        assertEquals(100_000, PollStatus.HISTORY_LIMIT)
        val many = (1..500).map {
            PollStatus.Status(it.toLong(), ok = true, count = 1, error = null, connections = 1)
        }
        assertEquals(many, PollStatus.decodeHistory(PollStatus.encodeHistory(many)))
    }

    @Test
    fun `history error field keeps only short internal codes`() {
        assertEquals("no-follower", PollStatus.sanitizeError("no-follower"))
        assertEquals("HTTP 401", PollStatus.sanitizeError("HTTP 401"))
        assertNull(PollStatus.sanitizeError("user bill@example.com failed"))
        assertNull(PollStatus.sanitizeError("x".repeat(41)))
        assertNull(PollStatus.sanitizeError(null))
    }

    @Test
    fun `redact keeps hyphenated field names but scrubs real tokens`() {
        // v0.4.4 bug: the env-header field name itself was scrubbed.
        assertEquals(
            "background-data-restricted: true",
            Anonymize.redact("background-data-restricted: true"),
        )
        assertEquals(
            "token [redacted]",
            Anonymize.redact("token abcdefghijklmnopqrstuvwxyz012345"),
        )
    }

    @Test
    fun `api status distinguishes login rejection from success`() {
        assertEquals(0, LibreLinkUpClient.apiStatus("{\"status\":0,\"data\":{}}"))
        assertEquals(2, LibreLinkUpClient.apiStatus("{\"status\":2}"))
        assertEquals(null, LibreLinkUpClient.apiStatus("{\"data\":{}}"))
        assertEquals(null, LibreLinkUpClient.apiStatus("not json"))
    }
}
