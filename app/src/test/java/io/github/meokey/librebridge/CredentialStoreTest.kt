package io.github.meokey.librebridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CredentialStoreTest {

    @Test
    fun `session saved by older version with region field still loads`() {
        // v0.4.9/v0.4.10 session JSON carried a "region" field that was
        // never used (endpoint hard-coded api-ca); v0.4.11 removed it.
        // Overlay upgrade must not lose the cached login.
        val json = JSONObject(
            """{"token":"tok","accountId":"acc","patientId":"pat",
               "connectionCount":1,"patientMaskedName":"B***O C***N",
               "patientNameHash":"abc","tokenExpiresAt":123,
               "region":"ca",
               "patients":[{"m":"B***O C***N","h":"abc"}]}""",
        )
        val session = CredentialStore.parseSession(json)
        assertEquals("tok", session?.token)
        assertEquals("acc", session?.accountId)
        assertEquals("pat", session?.patientId)
        assertEquals(1, session?.connectionCount)
        assertEquals(123L, session?.tokenExpiresAt)
        assertEquals(1, session?.patients?.size)
        assertEquals("abc", session?.patients?.first()?.nameHash)
    }

    @Test
    fun `session without token or account id is rejected`() {
        assertNull(CredentialStore.parseSession(JSONObject("""{"accountId":"a"}""")))
        assertNull(CredentialStore.parseSession(JSONObject("""{"token":"t"}""")))
    }
}
