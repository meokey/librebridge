package io.github.meokey.librebridge

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Developer-menu mock payload: a LibreLinkUp-shaped JSON packet built
 * locally, so the full parse -> map -> write pipeline can be exercised
 * (e.g. by a Play reviewer) without a LibreLinkUp account or sensor.
 *
 * Values are obviously fake in the user's own unit: 888 / 777 / 666
 * mg/dL, or 49.9 / 44.4 / 39.9 mmol/L where mmol/L is the local unit
 * (Canada etc.). Not 999 / 99: Health Connect accepts at most
 * 50 mmol/L (~900 mg/dL), and one out-of-range record poisons the
 * whole transactional insert batch.
 */
object MockData {

    val MOCK_VALUES_MG_PER_DL = listOf(888.0, 777.0, 666.0)
    val MOCK_VALUES_MMOL_PER_L = listOf(49.9, 44.4, 39.9)

    /** Fake values in mg/dL, patterned for the locale's display unit. */
    fun valuesMgPerDl(locale: Locale): List<Double> =
        when (GlucoseUnits.forLocale(locale)) {
            GlucoseUnits.Unit.MMOL_PER_L -> MOCK_VALUES_MMOL_PER_L.map { it * 18.016 }
            GlucoseUnits.Unit.MG_PER_DL -> MOCK_VALUES_MG_PER_DL
        }

    /** Exact fake value in the locale's native unit, by pattern index. */
    fun nativeValue(locale: Locale, index: Int): Double =
        when (GlucoseUnits.forLocale(locale)) {
            GlucoseUnits.Unit.MMOL_PER_L ->
                MOCK_VALUES_MMOL_PER_L[index % MOCK_VALUES_MMOL_PER_L.size]
            GlucoseUnits.Unit.MG_PER_DL ->
                MOCK_VALUES_MG_PER_DL[index % MOCK_VALUES_MG_PER_DL.size]
        }

    /**
     * ~3 hours of 15-minute points ending about 15 minutes ago (12 graph
     * points plus the current measurement duplicating the last one, as
     * real payloads do). End time aligned down to a 15-minute boundary so
     * repeated imports produce identical timestamps and ids (upsert, not
     * duplicate), and delete-by-id always covers them.
     */
    fun buildPayload(now: Instant, zone: ZoneId, locale: Locale = Locale.US): String {
        val quarterSec = 15L * 60
        val endEpoch = (now.epochSecond - quarterSec) / quarterSec * quarterSec
        val graph = JSONArray()
        var lastEntry: JSONObject? = null
        for (i in 11 downTo 0) {
            val epoch = endEpoch - i * quarterSec
            val values = valuesMgPerDl(locale)
            val value = values[(11 - i) % values.size]
            val entry = entry(epoch, value, zone, locale, 11 - i)
            graph.put(entry)
            lastEntry = entry
        }
        val payload = JSONObject().put(
            "data",
            JSONObject()
                .put(
                    "connection",
                    JSONObject()
                        .put("patientId", "mock-patient")
                        .put("glucoseMeasurement", lastEntry),
                )
                .put("graphData", graph),
        )
        return payload.toString()
    }

    private fun entry(epochSecond: Long, valueMgPerDl: Double, zone: ZoneId, locale: Locale, index: Int): JSONObject {
        val instant = Instant.ofEpochSecond(epochSecond)
        val factoryWall = LocalDateTime.ofInstant(instant, ZoneOffset.UTC)
        val localWall = LocalDateTime.ofInstant(instant, zone)
        return JSONObject()
            .put("FactoryTimestamp", factoryWall.format(GlucosePipeline.LLU_FORMAT))
            .put("Timestamp", localWall.format(GlucosePipeline.LLU_FORMAT))
            .put("ValueInMgPerDl", valueMgPerDl)
            .put("Value", valueMgPerDl / 18.016)
            // Exact native fake value for mmol/L locales; the pipeline
            // writes it via BloodGlucose.millimolesPerLiter so Health
            // Connect shows 49.9/44.4/39.9, not converted 49.935.
            .apply {
                if (GlucoseUnits.forLocale(locale) == GlucoseUnits.Unit.MMOL_PER_L) {
                    put("ValueInMmolPerL", nativeValue(locale, index))
                }
            }
            .put("TrendArrow", 3)
            .put("isHigh", false)
            .put("isLow", false)
    }
}
