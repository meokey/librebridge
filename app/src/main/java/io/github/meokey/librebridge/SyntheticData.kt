package io.github.meokey.librebridge

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure logic for synthetic glucose points and record validation.
 * No Android or Health Connect types here, so unit tests stay plain JVM.
 */
object SyntheticData {

    /** One glucose point before it becomes a Health Connect record. */
    data class Point(
        val time: Instant,
        val zoneOffset: ZoneOffset,
        val mgPerDl: Double,
    ) {
        /** Deterministic id: re-writing the same point upserts, never duplicates. */
        val clientRecordId: String get() = "synthetic:${time.epochSecond}"
    }

    const val MIN_MG_PER_DL = 0.0
    const val MAX_MG_PER_DL = 900.0 // Health Connect valid range is 0-50 mmol/L.
    const val MAX_BATCH = 1000 // Health Connect insertRecords cap per call.

    /**
     * Deterministic plausible curve for the last ~3 hours: 15-minute points
     * ending about 15 minutes ago (12 points), values within 90-180 mg/dL.
     * The end time is aligned down to a 15-minute boundary so repeated taps
     * produce identical timestamps and therefore identical clientRecordIds.
     */
    fun syntheticLast3Hours(now: Instant, zone: ZoneId): List<Point> {
        val quarterSec = 15L * 60
        val endEpoch = (now.epochSecond - quarterSec) / quarterSec * quarterSec
        val points = (11 downTo 0).map { i ->
            val epoch = endEpoch - i * quarterSec
            val time = Instant.ofEpochSecond(epoch)
            // Smooth deterministic wave, 90-180 mg/dL, no randomness.
            val phase = (epoch % (6 * 3600)).toDouble() / (6 * 3600) * 2 * Math.PI
            val value = (135 + 45 * sin(phase)).roundToInt().toDouble()
            Point(time, zone.rules.getOffset(time), value)
        }
        return filterValid(points, now)
    }

    /**
     * Drops points Health Connect would reject (future timestamps,
     * out-of-range values). One bad record poisons a whole transactional
     * batch, so filtering happens before any insert call.
     */
    fun filterValid(points: List<Point>, now: Instant): List<Point> =
        points.filter { it.time <= now && it.mgPerDl > MIN_MG_PER_DL && it.mgPerDl <= MAX_MG_PER_DL }

    /** Splits into insert-sized chunks, preserving order. */
    fun <T> batches(items: List<T>): List<List<T>> = items.chunked(MAX_BATCH)
}
