package io.github.meokey.librebridge

import android.content.Context
import java.io.File
import java.time.Instant

/**
 * Event log: user actions and their consequences, for
 * troubleshooting reports — button taps, screen/tab entries, and
 * each collection round's outcome (counts and error codes only).
 *
 * Storage (v0.4.14): append-only segment files under
 * filesDir/logs/, one file per 7-day bucket
 * (log-<bucketStartEpochDay>.txt, one "epoch|category|detail"
 * line per entry). Rotation is structural: a new week starts a
 * new file, appends never rewrite old data (the pre-v0.4.14
 * SharedPreferences string rewrote the whole log on every entry,
 * O(n) per round). Segments older than the retention period
 * (Optional tab, default 365 days) are pruned on append.
 * Pre-v0.4.14 prefs entries migrate into segments on first use.
 *
 * Anonymisation unchanged: details pass through Anonymize.redact
 * and a character whitelist — no names, patient ids, emails,
 * credentials, tokens, or glucose values.
 */
object EventLog {
    private const val PREFS = "librebridge"
    private const val KEY_EVENTS = "event_log" // pre-v0.4.14, migrated
    private const val KEY_RETENTION_DAYS = "log_retention_days"
    private const val KEY_LAST_PRUNE_DAY = "log_last_prune_day"

    /** One segment file per 7 days. */
    const val SEGMENT_DAYS = 7L
    const val DEFAULT_RETENTION_DAYS = 365
    val RETENTION_OPTIONS_DAYS = listOf(90, 365, 730)

    data class Event(val epochSecond: Long, val category: String, val detail: String)

    fun retentionDays(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_RETENTION_DAYS, DEFAULT_RETENTION_DAYS)
            .takeIf { it in RETENTION_OPTIONS_DAYS } ?: DEFAULT_RETENTION_DAYS

    fun setRetentionDays(context: Context, days: Int) {
        require(days in RETENTION_OPTIONS_DAYS)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_RETENTION_DAYS, days).apply()
        prune(context)
    }

    // Synchronized: UI + PollWorker append concurrently; appends
    // to the same segment file must not interleave partial lines.
    @Synchronized
    fun record(context: Context, category: String, detail: String) {
        migrateLegacy(context)
        val event = Event(
            Instant.now().epochSecond,
            sanitize(category).ifEmpty { "event" },
            sanitize(detail),
        )
        runCatching {
            segmentFile(context, event.epochSecond)
                .appendText(encode(listOf(event)) + "\n")
        }
        pruneIfDue(context)
    }

    /** Newest first, optionally only entries at/after [sinceEpochSecond]. */
    @Synchronized
    fun events(context: Context, sinceEpochSecond: Long = 0): List<Event> {
        migrateLegacy(context)
        return segmentFiles(context)
            .flatMap { file ->
                runCatching { decode(file.readText()) }.getOrDefault(emptyList())
            }
            .filter { it.epochSecond >= sinceEpochSecond }
            .sortedByDescending { it.epochSecond }
    }

    /** Segment files on disk, oldest first. */
    fun segmentFiles(context: Context): List<File> =
        logDir(context).listFiles { f ->
            f.name.startsWith("log-") && f.name.endsWith(".txt")
        }?.sortedBy { it.name } ?: emptyList()

    @Synchronized
    fun clear(context: Context) {
        segmentFiles(context).forEach { runCatching { it.delete() } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_EVENTS).apply()
    }

    /** Deletes segments whose whole 7-day bucket is past retention. */
    @Synchronized
    fun prune(context: Context) {
        val today = epochDay(Instant.now().epochSecond)
        val retention = retentionDays(context)
        segmentFiles(context).forEach { file ->
            val start = bucketStartOf(file.name) ?: return@forEach
            if (segmentExpired(start, today, retention)) {
                runCatching { file.delete() }
            }
        }
    }

    private fun pruneIfDue(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = epochDay(Instant.now().epochSecond)
        if (prefs.getLong(KEY_LAST_PRUNE_DAY, 0) != today) {
            prefs.edit().putLong(KEY_LAST_PRUNE_DAY, today).apply()
            prune(context)
        }
    }

    /** One-time move of the pre-v0.4.14 prefs log into segments. */
    private fun migrateLegacy(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val legacy = prefs.getString(KEY_EVENTS, null) ?: return
        decode(legacy).groupBy { bucketStartDay(it.epochSecond) }
            .forEach { (day, group) ->
                runCatching {
                    File(logDir(context), segmentName(day)).appendText(
                        group.sortedBy { it.epochSecond }
                            .joinToString("\n") { encode(listOf(it)) } + "\n",
                    )
                }
            }
        prefs.edit().remove(KEY_EVENTS).apply()
    }

    private fun logDir(context: Context): File =
        File(context.filesDir, "logs").apply { mkdirs() }

    private fun segmentFile(context: Context, epochSecond: Long): File =
        File(logDir(context), segmentName(bucketStartDay(epochSecond)))

    // Pure helpers (unit-tested): 7-day buckets aligned to epoch day.
    fun epochDay(epochSecond: Long): Long = Math.floorDiv(epochSecond, 86_400L)
    fun bucketStartDay(epochSecond: Long): Long =
        Math.floorDiv(epochDay(epochSecond), SEGMENT_DAYS) * SEGMENT_DAYS
    fun segmentName(bucketStartDay: Long): String = "log-$bucketStartDay.txt"
    fun bucketStartOf(fileName: String): Long? =
        fileName.removePrefix("log-").removeSuffix(".txt").toLongOrNull()

    /** True when a segment is fully past the retention period. */
    fun segmentExpired(
        bucketStartDay: Long,
        todayEpochDay: Long,
        retentionDays: Int,
    ): Boolean =
        bucketStartDay + SEGMENT_DAYS <= todayEpochDay - retentionDays

    /**
     * Redact first (emails/UUIDs/long tokens), then keep only safe
     * characters and cap length, so PII cannot enter by accident.
     */
    fun sanitize(text: String): String =
        Anonymize.redact(text)
            .filter { it.isLetterOrDigit() || it in " -_./:=+()#*@%" }
            .trim()
            .take(200)

    // One line per entry: epoch|category|detail (sanitised, so no
    // separators can appear). Pure functions for unit tests.
    fun encode(events: List<Event>): String =
        events.joinToString("\n") { "${it.epochSecond}|${it.category}|${it.detail}" }

    fun decode(text: String?): List<Event> {
        if (text.isNullOrEmpty()) return emptyList()
        return text.lines().mapNotNull { line ->
            val parts = line.split("|", limit = 3)
            if (parts.size != 3) return@mapNotNull null
            val epoch = parts[0].toLongOrNull() ?: return@mapNotNull null
            Event(epoch, parts[1], parts[2])
        }
    }
}
