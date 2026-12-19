package io.github.meokey.librebridge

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
}
