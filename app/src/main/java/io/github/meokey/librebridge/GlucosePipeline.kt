package io.github.meokey.librebridge

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

/**
 * The single data pipeline: LibreLinkUp-shaped JSON payload -> parsed
 * readings -> Health Connect-ready points. Real polling (future) and the
 * developer-menu mock import both go through here; there is no separate
 * back-door write path for mock data. Pure JVM (org.json only) so unit
 * tests run without Android.
 */
object GlucosePipeline {

    /**
     * Where a payload came from. Origin decides the clientRecordId prefix
     * and the device attribution, so mock records are always distinguishable
     * from real ones and can be deleted precisely without ever touching
     * real user data.
     */
    enum class Origin(
        val idPrefix: String,
        val deviceManufacturer: String,
        val deviceModel: String,
        val recordingMethod: RecordingMethod = RecordingMethod.AUTO,
    ) {
        LIBRE("libre3", "Abbott", "FreeStyle Libre 3"),

        // LibreView CSV import: same libre3: id scheme as the
        // LibreLinkUp path, so a CSV backfill and a collection round
        // covering the same timestamp upsert one record, never two.
        LIBRE_CSV("libre3", "Abbott", "FreeStyle Libre 3"),
        MOCK("mock", "LibreBridge", "mock"),
    }

    /** Native unit a point is written in (mock follows locale). */
    enum class NativeUnit { MG_PER_DL, MMOL_PER_L }

    /**
     * Health Connect recording method. AUTO = a device/sensor
     * recorded the data. Both real sources are AUTO: the sensor
     * recorded the readings whether they arrive via LibreLinkUp
     * collection or a LibreView CSV file the user imports — the
     * import is transport, not hand entry, so MANUAL would falsely
     * claim the user typed the values (and manualEntry makes device
     * attribution optional, weakening the Abbott source marking).
     */
    enum class RecordingMethod { AUTO, MANUAL }

    /** One glucose point ready to become a Health Connect record. */
    data class MappedPoint(
        val time: Instant,
        val zoneOffset: ZoneOffset,
        val mgPerDl: Double,
        // Value as written to Health Connect, in nativeUnit. Real
        // LibreLinkUp data is mg/dL-native; mock data is native to
        // the user's locale unit so Health Connect displays the
        // exact obviously-fake pattern (49.9, not 49.935).
        val nativeValue: Double = mgPerDl,
        val nativeUnit: NativeUnit = NativeUnit.MG_PER_DL,
        val clientRecordId: String,
        val deviceManufacturer: String,
        val deviceModel: String,
        val recordingMethod: RecordingMethod = RecordingMethod.AUTO,
    )

    const val MIN_MG_PER_DL = 0.0
    const val MAX_MG_PER_DL = 900.0 // Health Connect valid range is 0-50 mmol/L.
    const val MAX_BATCH = 1000 // Health Connect insertRecords cap per call.

    // LibreLinkUp timestamps look like "12/19/2026 1:15:00 PM".
    // FactoryTimestamp is the UTC wall time; Timestamp is the wearer's
    // local wall time. Regional formats vary, so parsing stays strict:
    // an unparseable entry is dropped, never guessed.
    val LLU_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("M/d/yyyy h:mm:ss a", Locale.US)

    /**
     * Parses a LibreLinkUp graph payload (the subset of fields this app
     * uses: data.graphData[] plus data.connection.glucoseMeasurement, each
     * with FactoryTimestamp / Timestamp / ValueInMgPerDl) and maps it to
     * points. Invalid entries (future, out of range, unparseable) are
     * dropped before any insert: one bad record poisons a whole
     * transactional Health Connect batch.
     */
    fun parseAndMap(json: String, origin: Origin, now: Instant): List<MappedPoint> {
        val data = JSONObject(json).optJSONObject("data") ?: return emptyList()
        val raw = mutableListOf<MappedPoint>()

        val graph = data.optJSONArray("graphData")
        if (graph != null) {
            for (i in 0 until graph.length()) {
                graph.optJSONObject(i)?.let { entry ->
                    mapEntry(entry, origin)?.let(raw::add)
                }
            }
        }
        data.optJSONObject("connection")
            ?.optJSONObject("glucoseMeasurement")
            ?.let { entry -> mapEntry(entry, origin)?.let(raw::add) }

        // Dedup by deterministic id (graph and current measurement often
        // overlap); last occurrence wins. Sorted oldest first.
        return raw
            .filter { it.time <= now && it.mgPerDl > MIN_MG_PER_DL && it.mgPerDl <= MAX_MG_PER_DL }
            .associateBy { it.clientRecordId }
            .values
            .sortedBy { it.time }
    }

    private fun mapEntry(entry: JSONObject, origin: Origin): MappedPoint? {
        val factory = entry.optString("FactoryTimestamp").takeIf { it.isNotEmpty() } ?: return null
        val local = entry.optString("Timestamp").takeIf { it.isNotEmpty() } ?: return null
        if (!entry.has("ValueInMgPerDl")) return null
        val value = entry.optDouble("ValueInMgPerDl", Double.NaN)
        if (value.isNaN()) return null
        // Mock payloads in mmol/L locales carry the exact fake value
        // in ValueInMmolPerL; real LibreLinkUp payloads never do.
        val mmol = entry.optDouble("ValueInMmolPerL", Double.NaN)
        val nativeValue = if (mmol.isNaN()) value else mmol
        val nativeUnit =
            if (mmol.isNaN()) NativeUnit.MG_PER_DL else NativeUnit.MMOL_PER_L

        val factoryWall = runCatching { LocalDateTime.parse(factory, LLU_FORMAT) }.getOrNull()
            ?: return null
        val localWall = runCatching { LocalDateTime.parse(local, LLU_FORMAT) }.getOrNull()
            ?: return null

        val time = factoryWall.toInstant(ZoneOffset.UTC)
        // Offset at measurement time = local wall - UTC wall. Using the
        // write-time offset instead would misplace backfilled records.
        val offsetSeconds = Duration.between(factoryWall, localWall).seconds
        val zoneOffset = runCatching { ZoneOffset.ofTotalSeconds(offsetSeconds.toInt()) }
            .getOrNull() ?: return null

        return MappedPoint(
            time = time,
            zoneOffset = zoneOffset,
            mgPerDl = value,
            nativeValue = nativeValue,
            nativeUnit = nativeUnit,
            // Deterministic id: re-writing the same point upserts, never
            // duplicates. Prefix separates origins (see Origin).
            clientRecordId = "${origin.idPrefix}:${time.epochSecond}",
            deviceManufacturer = origin.deviceManufacturer,
            deviceModel = origin.deviceModel,
        )
    }

    /**
     * Client record ids for every 15-minute slot in the last [hours],
     * for one origin prefix only. Deleting ids that do not exist is a
     * no-op in Health Connect, so cleanup is one call — and because the
     * prefix is part of the id, mock cleanup can never match a real
     * record.
     */
    fun deleteIds(idPrefix: String, nowEpochSecond: Long, hours: Int = 48): List<String> {
        val quarterSec = 15L * 60
        val endEpoch = nowEpochSecond / quarterSec * quarterSec
        return (0 until hours * 4).map { i -> "$idPrefix:${endEpoch - i * quarterSec}" }
    }

    /** Splits into insert-sized chunks, preserving order. */
    fun <T> batches(items: List<T>): List<List<T>> = items.chunked(MAX_BATCH)
}
