package io.github.meokey.librebridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PatientGateTest {

    @Test
    fun pausedEncodeDecodeRoundTrip() {
        val hashes = setOf("bbb", "aaa")
        assertEquals("aaa,bbb", PatientGate.encodePaused(hashes))
        assertEquals(hashes, PatientGate.decodePaused("aaa,bbb"))
    }

    @Test
    fun pausedDecodeEmptyIsDefaultOn() {
        assertTrue(PatientGate.decodePaused(null).isEmpty())
        assertTrue(PatientGate.decodePaused("").isEmpty())
        assertEquals("", PatientGate.encodePaused(emptySet()))
    }
}
