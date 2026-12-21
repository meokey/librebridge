package io.github.meokey.librebridge

import android.content.Context
import java.time.Instant

/**
 * Event log (v0.4.4): user actions and their consequences, for
 * troubleshooting reports — button taps (Connect/Disconnect/Grant/
 * settings jumps/frequency/dev actions), screen/tab entries, and
 * each action's outcome (success/failure/state change/counts).
 * Merged with the collection-round history in the developer menu
 * and in the one-tap copy export.
 *
 * Same rules as the round log: fully anonymised (details pass
 * through Anonymize.redact and a character whitelist — no names,
 * patient ids, emails, credentials, tokens, or glucose values),
 * kept in full until the user manually clears it, with the same
 * disclosed safety cap as PollStatus.HISTORY_LIMIT.
 */
object EventLog {
    private const val PREFS = "librebridge"
    private const val KEY_EVENTS = "event_log"

    data class Event(val epochSecond: Long, val category: String, val detail: String)

    // Synchronized (v0.4.9): UI + PollWorker read-modify-write the
    // same prefs string; without the lock concurrent appends lose
    // records. Full-until-manual-clear + disclosed cap unchanged.
    @Synchronized
    fun record(context: Context, category: String, detail: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val event = Event(
            Instant.now().epochSecond,
            sanitize(category).ifEmpty { "event" },
            sanitize(detail),
        )
        val events = (listOf(event) + decode(prefs.getString(KEY_EVENTS, null)))
            .take(PollStatus.HISTORY_LIMIT)
        prefs.edit().putString(KEY_EVENTS, encode(events)).apply()
    }

    /** Newest first; full log until manually cleared (see cap). */
    fun events(context: Context): List<Event> =
        decode(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_EVENTS, null),
        )

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_EVENTS)
            .apply()
    }

    /**
     * Redact first (emails/UUIDs/long tokens), then keep only safe
     * characters and cap length, so PII cannot enter by accident.
     */
    fun sanitize(text: String): String =
        Anonymize.redact(text)
            .filter { it.isLetterOrDigit() || it in " -_./:=+()#*@" }
            .trim()
            .take(160)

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
