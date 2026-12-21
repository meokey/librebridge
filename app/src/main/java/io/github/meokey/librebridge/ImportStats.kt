package io.github.meokey.librebridge

import android.content.Context
import java.time.Instant

/**
 * Import coverage stats for the Health Connect tab (v0.4.5): for
 * each source (LibreLinkUp collection, LibreView CSV import) the
 * covered time range and record count, e.g. "2026-12-01 to
 * 2026-12-20, 1,234 records".
 *
 * Only metadata is stored — merged coverage intervals (start/end
 * epoch seconds) plus the last import time. No glucose values, no
 * per-record timestamps: overlapping collection rounds merge into
 * the same interval, so the count is distinct 15-minute slots
 * covered, not cumulative writes (re-writing the same point
 * upserts in Health Connect and must not inflate the count).
 */
object ImportStats {

    enum class Source(val key: String) {
        LIBRELINKUP("llu"),
        CSV("csv"),
    }

    /** One covered span [startEpoch, endEpoch] inclusive, 15-min slots. */
    data class Interval(val startEpoch: Long, val endEpoch: Long)

    data class Stats(
        val intervals: List<Interval> = emptyList(),
        val lastImportEpoch: Long = 0,
    ) {
        val isEmpty: Boolean get() = intervals.isEmpty()
        val firstEpoch: Long? get() = intervals.firstOrNull()?.startEpoch
        val lastEpoch: Long? get() = intervals.lastOrNull()?.endEpoch

        /** Distinct 15-minute slots covered across all intervals. */
        val recordCount: Long
            get() = intervals.sumOf { (it.endEpoch - it.startEpoch) / SLOT_SECONDS + 1 }

        /** Returns stats extended by [epochs] (record times). */
        fun mergedWith(epochs: Collection<Long>, importEpoch: Long): Stats {
            if (epochs.isEmpty()) return this
            val spans = (intervals + epochs.map { Interval(it, it) })
                .sortedBy { it.startEpoch }
            val merged = mutableListOf<Interval>()
            for (span in spans) {
                val last = merged.lastOrNull()
                // Adjacent slots (gap <= one slot) are one span: the
                // graph/CSV series is a 15-minute grid, so a point
                // 15 minutes after the span end continues it.
                if (last != null && span.startEpoch <= last.endEpoch + SLOT_SECONDS) {
                    merged[merged.lastIndex] = Interval(
                        last.startEpoch, maxOf(last.endEpoch, span.endEpoch),
                    )
                } else {
                    merged += span
                }
            }
            return Stats(merged, maxOf(lastImportEpoch, importEpoch))
        }
    }

    const val SLOT_SECONDS = 15L * 60

    private const val PREFS = "librebridge"

    fun read(context: Context, source: Source, patientKey: String = ""): Stats {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val suffix = if (patientKey.isEmpty()) "" else "_$patientKey"
        return decode(
            prefs.getString("stats_${source.key}${suffix}_intervals", null),
            prefs.getLong("stats_${source.key}${suffix}_last_import", 0),
        )
    }

    /** Records a batch of written points under [source]. */
    fun record(
        context: Context,
        source: Source,
        points: List<GlucosePipeline.MappedPoint>,
        // Per-patient stats bucket (v0.4.8): short name-hash tag so
        // multiple shared patients never merge into one coverage.
        patientKey: String = "",
    ) {
        if (points.isEmpty()) return
        val suffix = if (patientKey.isEmpty()) "" else "_$patientKey"
        val updated = read(context, source, patientKey).mergedWith(
            points.map { it.time.epochSecond },
            Instant.now().epochSecond,
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("stats_${source.key}${suffix}_intervals", encode(updated.intervals))
            .putLong("stats_${source.key}${suffix}_last_import", updated.lastImportEpoch)
            .apply()
    }

    // "start-end,start-end" epoch seconds; pure for unit tests.
    fun encode(intervals: List<Interval>): String =
        intervals.joinToString(",") { "${it.startEpoch}-${it.endEpoch}" }

    fun decode(text: String?, lastImportEpoch: Long): Stats {
        if (text.isNullOrEmpty()) return Stats(lastImportEpoch = lastImportEpoch)
        val intervals = text.split(",").mapNotNull { part ->
            val bounds = part.split("-")
            if (bounds.size != 2) return@mapNotNull null
            val start = bounds[0].toLongOrNull() ?: return@mapNotNull null
            val end = bounds[1].toLongOrNull() ?: return@mapNotNull null
            if (end < start) null else Interval(start, end)
        }.sortedBy { it.startEpoch }
        return Stats(intervals, lastImportEpoch)
    }
}
