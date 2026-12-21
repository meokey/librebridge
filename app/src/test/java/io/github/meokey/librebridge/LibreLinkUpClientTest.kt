package io.github.meokey.librebridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibreLinkUpClientTest {

    // Sanitised sample shapes only; no real tokens or account ids.
    private val loginJson = """
        {"status":0,"data":{
          "user":{"id":"00000000-0000-4000-8000-000000000001","country":"CA"},
          "authTicket":{"token":"sample-token","expires":1798761600,"duration":15552000000}
        }}
    """.trimIndent()

    @Test
    fun `login response parses token and hashed account id`() {
        val session = LibreLinkUpClient.parseLogin(loginJson)!!
        assertEquals("sample-token", session.token)
        assertEquals(
            LibreLinkUpClient.accountIdFor("00000000-0000-4000-8000-000000000001"),
            session.accountId,
        )
        assertTrue(session.accountId.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun `login response without ticket is rejected`() {
        // Region redirect / terms step shapes carry no authTicket.
        assertNull(LibreLinkUpClient.parseLogin("""{"status":0,"data":{"redirect":true,"region":"ca"}}"""))
        assertNull(LibreLinkUpClient.parseLogin("{}"))
        assertNull(LibreLinkUpClient.parseLogin("not json"))
    }

    @Test
    fun `login redirect region parses and validates`() {
        assertEquals(
            "eu",
            LibreLinkUpClient.parseRedirectRegion(
                """{"status":0,"data":{"redirect":true,"region":"EU"}}""",
            ),
        )
        assertEquals("https://api-eu.libreview.io", LibreLinkUpClient.base("eu"))
        // No redirect flag, or a non-code region: never steer hosts.
        assertNull(LibreLinkUpClient.parseRedirectRegion(loginJson))
        assertNull(
            LibreLinkUpClient.parseRedirectRegion(
                """{"data":{"redirect":true,"region":"evil.example.com"}}""",
            ),
        )
        assertNull(LibreLinkUpClient.parseRedirectRegion("not json"))
    }

    @Test
    fun `connections response yields first patient id`() {
        val json = """{"status":0,"data":[{"patientId":"patient-1"},{"patientId":"patient-2"}]}"""
        assertEquals("patient-1", LibreLinkUpClient.parsePatientId(json))
        assertNull(LibreLinkUpClient.parsePatientId("""{"status":0,"data":[]}"""))
        assertNull(LibreLinkUpClient.parsePatientId("{}"))
    }

    @Test
    fun `connections response yields count and first patient id`() {
        val two = """{"status":0,"data":[{"patientId":"patient-1"},{"patientId":"patient-2"}]}"""
        assertEquals(2 to "patient-1", LibreLinkUpClient.parseConnections(two))
        // Signed in with nobody sharing: 0 connections is a waiting
        // state the UI must distinguish from a login failure.
        assertEquals(
            0 to null,
            LibreLinkUpClient.parseConnections("""{"status":0,"data":[]}"""),
        )
        assertEquals(0 to null, LibreLinkUpClient.parseConnections("{}"))
        assertEquals(0 to null, LibreLinkUpClient.parseConnections("not json"))
        // Entries without a patientId do not count as connections.
        assertEquals(
            1 to "patient-1",
            LibreLinkUpClient.parseConnections(
                """{"status":0,"data":[{"patientId":""},{"patientId":"patient-1"}]}""",
            ),
        )
    }

    @Test
    fun `connections response yields every patient anonymised`() {
        val json = """{"status":0,"data":[
            {"patientId":"p1","firstName":"Biao","lastName":"Chen"},
            {"patientId":"p2","firstName":"Weiwei","lastName":"Li"},
            {"patientId":"","firstName":"Ghost","lastName":"Row"}]}"""
        val patients = LibreLinkUpClient.parsePatients(json)
        assertEquals(2, patients.size)
        assertEquals("B***O C***N", patients[0].maskedName)
        assertEquals("W***I L***", patients[1].maskedName)
        // Distinct name hashes: the per-patient gate can tell them apart.
        assertTrue(patients[0].nameHash.isNotEmpty())
        assertTrue(patients[0].nameHash != patients[1].nameHash)
        assertEquals(emptyList<LibreLinkUpClient.Patient>(),
            LibreLinkUpClient.parsePatients("{}"))
    }

    @Test
    fun `poll history round-trips counts and error codes only`() {
        val entries = listOf(
            PollStatus.Status(1_700_000_100, ok = false, count = 0, error = "no-follower", connections = 0),
            PollStatus.Status(1_700_000_000, ok = true, count = 48, error = null, connections = 1),
        )
        assertEquals(entries, PollStatus.decodeHistory(PollStatus.encodeHistory(entries)))
        assertEquals(emptyList<PollStatus.Status>(), PollStatus.decodeHistory(null))
        assertEquals(emptyList<PollStatus.Status>(), PollStatus.decodeHistory("garbage"))
    }

    @Test
    fun `frequencies are the three user choices with 15 minute floor`() {
        assertEquals(listOf(15, 30, 60), PollWorker.FREQUENCIES_MINUTES)
    }
}
