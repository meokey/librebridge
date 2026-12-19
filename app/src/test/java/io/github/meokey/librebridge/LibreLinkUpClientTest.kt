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
    fun `connections response yields first patient id`() {
        val json = """{"status":0,"data":[{"patientId":"patient-1"},{"patientId":"patient-2"}]}"""
        assertEquals("patient-1", LibreLinkUpClient.parsePatientId(json))
        assertNull(LibreLinkUpClient.parsePatientId("""{"status":0,"data":[]}"""))
        assertNull(LibreLinkUpClient.parsePatientId("{}"))
    }

    @Test
    fun `frequencies are the three user choices with 15 minute floor`() {
        assertEquals(listOf(15, 30, 60), PollWorker.FREQUENCIES_MINUTES)
    }
}
