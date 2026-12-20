package io.github.meokey.librebridge

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlucoseUnitsTest {
    @Test fun canadaUsesMmol() {
        assertEquals(
            GlucoseUnits.Unit.MMOL_PER_L,
            GlucoseUnits.forLocale(Locale.CANADA),
        )
        assertTrue(GlucoseUnits.format(899.0, Locale.CANADA).startsWith("49.9 mmol/L"))
    }

    @Test fun usUsesMgPerDl() {
        assertEquals(
            GlucoseUnits.Unit.MG_PER_DL,
            GlucoseUnits.forLocale(Locale.US),
        )
        assertTrue(GlucoseUnits.format(888.0, Locale.US).startsWith("888 mg/dL"))
    }

    @Test fun mockValuesAreObviouslyFakeAndLegalInBothUnits() {
        // mmol/L pattern 49.9/44.4/39.9 (99 would exceed the Health
        // Connect 50 mmol/L cap); mg/dL pattern 888/777/666.
        val mmolValues = MockData.valuesMgPerDl(Locale.CANADA).map { it / 18.016 }
        assertEquals(listOf(49.9, 44.4, 39.9), mmolValues.map { Math.round(it * 10) / 10.0 })
        assertEquals(
            listOf(888.0, 777.0, 666.0), MockData.valuesMgPerDl(Locale.US),
        )
        assertTrue(MockData.valuesMgPerDl(Locale.CANADA).all { it in 1.0..900.0 })
    }

    @Test fun mockPointsAreNativeExactInBothUnits() {
        // mmol/L locale: points carry exact 49.9/44.4/39.9 native
        // values (written via millimolesPerLiter), not mg/dL
        // conversions that display as 49.935 in Health Connect.
        val now = Instant.parse("2026-12-19T22:00:00Z")
        val ca = GlucosePipeline.parseAndMap(
            MockData.buildPayload(now, ZoneId.of("America/Toronto"), Locale.CANADA),
            GlucosePipeline.Origin.MOCK, now,
        )
        assertEquals(12, ca.size)
        assertTrue(ca.all { it.nativeUnit == GlucosePipeline.NativeUnit.MMOL_PER_L })
        assertEquals(
            setOf(49.9, 44.4, 39.9), ca.map { it.nativeValue }.toSet(),
        )
        val us = GlucosePipeline.parseAndMap(
            MockData.buildPayload(now, ZoneId.of("America/New_York"), Locale.US),
            GlucosePipeline.Origin.MOCK, now,
        )
        assertTrue(us.all { it.nativeUnit == GlucosePipeline.NativeUnit.MG_PER_DL })
        assertEquals(
            setOf(888.0, 777.0, 666.0), us.map { it.nativeValue }.toSet(),
        )
    }
}
