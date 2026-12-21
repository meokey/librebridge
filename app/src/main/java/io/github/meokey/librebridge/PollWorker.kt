package io.github.meokey.librebridge

import android.content.Context
import android.os.SystemClock
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Periodic collection: fetch the follower graph, map through the single
 * GlucosePipeline, write to Health Connect. Deterministic clientRecordIds
 * make overlapping windows idempotent upserts, so a missed run self-heals
 * on the next one (the graph window covers ~12 hours).
 *
 * Usage: one connections request + one graph per shared patient per
 * run (login only when the cached token is rejected). Single patient
 * at 15 min = 192 requests/day; 30 min = 96; 60 min = 48.
 */
class PollWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val startedMs = SystemClock.elapsedRealtime()
        fun elapsed() = SystemClock.elapsedRealtime() - startedMs
        val store = CredentialStore(applicationContext)
        if (store.credentials() == null) return Result.success() // not connected
        val writer = HealthConnectWriter(applicationContext)
        return try {
            // Fetch first, write second: the recorded status then
            // proves the LibreLinkUp connection even when Health
            // Connect permission is still missing. Every shared
            // patient is gated separately (v0.4.8): only the one
            // whose name hash matches the confirmed owner writes;
            // others are statistics-only, values discarded.
            val paused = PatientGate.pausedHashes(applicationContext)
            val graphs = LibreLinkUpClient(store).fetchAll(pausedHashes = paused)
            // conn= in every round line is the total shared-connection
            // count (v0.4.13), matching the summary line; graphs.size
            // shrinks when patients are paused and read as a mismatch.
            val totalConnections =
                store.session()?.connectionCount ?: graphs.size
            // Paused patients: listed, graph not fetched (v0.4.12).
            for (patient in store.session()?.patients.orEmpty()) {
                if (patient.nameHash in paused) {
                    EventLog.record(
                        applicationContext, "round",
                        "paused patient=${patient.maskedName}#${patient.nameHash.take(8)} " +
                            "skipped conn=$totalConnections " +
                            "endpoint=api-ca attempt=$runAttemptCount",
                    )
                }
            }
            val now = Instant.now()
            val mockHeld = DevMode.realWritesHeld(applicationContext)
            var writtenTotal = 0
            var fetchedTotal = 0
            var anyWritten = false
            var anyHeld = false
            var hcBlocked = false
            for (graph in graphs) {
                val points = GlucosePipeline.parseAndMap(
                    graph.payload, GlucosePipeline.Origin.LIBRE, now,
                )
                fetchedTotal += points.size
                val tag = graph.patient.nameHash.take(8)
                ImportStats.record(
                    applicationContext, ImportStats.Source.LIBRELINKUP,
                    points, patientKey = tag,
                )
                val confirmed = PatientGate.isConfirmed(
                    applicationContext, graph.patient.nameHash,
                )
                when {
                    mockHeld || !confirmed -> {
                        anyHeld = true
                        EventLog.record(
                            applicationContext, "round",
                            "${if (mockHeld) "mock-mode" else "patient-unconfirmed"} " +
                                "stats-only patient=${graph.patient.maskedName}#$tag " +
                                "points=${points.size} written=0 conn=$totalConnections " +
                                "endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()}",
                        )
                    }
                    !writer.isAvailable || !writer.hasWritePermission() -> {
                        hcBlocked = true
                        EventLog.record(
                            applicationContext, "round",
                            "fetched patient=${graph.patient.maskedName}#$tag " +
                                "points=${points.size} written=0 conn=$totalConnections no-hc-permission " +
                                "endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()}",
                        )
                    }
                    else -> {
                        val written = writer.write(points)
                        writtenTotal += written
                        anyWritten = true
                        EventLog.record(
                            applicationContext, "round",
                            "ok patient=${graph.patient.maskedName}#$tag " +
                                "points=${points.size} written=$written conn=$totalConnections " +
                                "endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()} " +
                                "uptimeMin=${SystemClock.elapsedRealtime() / 60_000}",
                        )
                    }
                }
            }
            PollStatus.record(
                applicationContext,
                ok = anyWritten && !hcBlocked,
                count = if (anyWritten) writtenTotal else fetchedTotal,
                error = when {
                    hcBlocked -> "health-connect"
                    anyWritten -> null
                    mockHeld -> "mock-mode"
                    anyHeld -> "patient-unconfirmed"
                    else -> null
                },
                connections = totalConnections,
            )
            Result.success()
        } catch (e: LibreLinkUpClient.NoConnectionsException) {
            EventLog.record(
                applicationContext, "round",
                "no-follower conn=0 endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()}",
            )
            // Signed in, nobody sharing yet: not a failure. Next
            // scheduled run re-checks connections with the token.
            PollStatus.record(
                applicationContext, ok = false, count = 0,
                error = "no-follower", connections = 0,
            )
            Result.success()
        } catch (e: SecurityException) {
            EventLog.record(
                applicationContext, "round",
                "hc-refused SecurityException ms=${elapsed()}",
            )
            // Platform refused despite the granted list (post-revoke
            // zombie state). Do not retry and do not persist a
            // marker: a full app restart is the cure, and the UI
            // marker is process-level by design (v0.3.4).
            PollStatus.record(applicationContext, ok = false, count = 0, error = "health-connect")
            Result.success()
        } catch (e: LibreLinkUpClient.AuthException) {
            EventLog.record(
                applicationContext, "round",
                "auth-failed ${e.code} endpoint=api-ca " +
                    "attempt=$runAttemptCount ms=${elapsed()}",
            )
            PollStatus.record(applicationContext, ok = false, count = 0, error = "auth")
            Result.success() // bad sign-in: wait for the user, do not hammer login
        } catch (e: Exception) {
            EventLog.record(
                applicationContext, "round",
                "error ${(e as? LibreLinkUpClient.ApiException)?.let { "http-${it.httpCode}" } ?: e.javaClass.simpleName} " +
                    "endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()} retrying",
            )
            PollStatus.record(
                applicationContext, ok = false, count = 0,
                error = (e as? LibreLinkUpClient.ApiException)?.let { "http-${it.httpCode}" }
                    ?: "network",
            )
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "librebridge-poll"
        val FREQUENCIES_MINUTES = listOf(15, 30, 60)

        /** (Re)schedules periodic collection; 15 min is WorkManager's floor. */
        fun schedule(context: Context, frequencyMinutes: Int) {
            require(frequencyMinutes in FREQUENCIES_MINUTES)
            val request = PeriodicWorkRequestBuilder<PollWorker>(
                frequencyMinutes.toLong(), TimeUnit.MINUTES,
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request,
            )
            EventLog.record(context, "schedule", "poll scheduled every ${frequencyMinutes}min")
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            EventLog.record(context, "schedule", "poll cancelled")
        }
    }
}

/**
 * Collection outcomes shown on the main screen and (as a short local
 * history) in the developer menu. Counts and error codes only — never
 * credentials, tokens, or glucose values.
 */
object PollStatus {
    private const val PREFS = "librebridge"
    private const val KEY_TIME = "last_poll_epoch"
    private const val KEY_OK = "last_poll_ok"
    private const val KEY_COUNT = "last_poll_count"
    private const val KEY_ERROR = "last_poll_error"
    private const val KEY_CONNECTIONS = "last_poll_connections"
    private const val KEY_HISTORY = "poll_history"
    const val KEY_FREQUENCY = "poll_frequency_minutes"

    /**
     * Full log retention (v0.4.4, Bill 2026-12-20): rounds are kept
     * until the user manually clears them in the developer menu —
     * no 10-round truncation. One short line per round at up to
     * 96 rounds/day is tiny; this cap (~2.8 years at 96/day) only
     * guards against unbounded growth and is disclosed in the UI.
     */
    const val HISTORY_LIMIT = 100_000

    data class Status(
        val epochSecond: Long,
        val ok: Boolean,
        val count: Int,
        val error: String?,
        val connections: Int = -1,
    )

    @Synchronized // v0.4.9: same read-modify-write race as EventLog
    fun record(
        context: Context,
        ok: Boolean,
        count: Int,
        error: String?,
        connections: Int = -1,
    ) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val status = Status(
            Instant.now().epochSecond, ok, count, sanitizeError(error), connections,
        )
        val history = (listOf(status) + decodeHistory(prefs.getString(KEY_HISTORY, null)))
            .take(HISTORY_LIMIT)
        prefs.edit()
            .putLong(KEY_TIME, status.epochSecond)
            .putBoolean(KEY_OK, ok)
            .putInt(KEY_COUNT, count)
            .putString(KEY_ERROR, status.error)
            .putInt(KEY_CONNECTIONS, connections)
            .putString(KEY_HISTORY, encodeHistory(history))
            .apply()
    }

    fun read(context: Context): Status? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val time = prefs.getLong(KEY_TIME, 0L)
        if (time == 0L) return null
        return Status(
            time,
            prefs.getBoolean(KEY_OK, false),
            prefs.getInt(KEY_COUNT, 0),
            prefs.getString(KEY_ERROR, null),
            prefs.getInt(KEY_CONNECTIONS, -1),
        )
    }

    /** Newest first; full log until manually cleared (see cap). */
    fun history(context: Context): List<Status> =
        decodeHistory(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_HISTORY, null),
        )

    /**
     * History stores error codes only. Anything that is not a short
     * internal token ("no-follower", "HTTP 401", an exception class
     * name) is dropped, so free text carrying PII can never enter
     * the log by accident (v0.4.4).
     */
    fun sanitizeError(error: String?): String? =
        error?.takeIf { it.length <= 40 && it.all { c -> c.isLetterOrDigit() || c in " -_." } }

    // One line per entry: epoch|ok|count|error|connections.
    // Error codes are internal tokens (no separators), so this stays
    // parseable without JSON. Pure functions for unit tests.
    fun encodeHistory(entries: List<Status>): String =
        entries.joinToString("\n") { entry ->
            listOf(
                entry.epochSecond.toString(),
                if (entry.ok) "1" else "0",
                entry.count.toString(),
                entry.error.orEmpty(),
                entry.connections.toString(),
            ).joinToString("|")
        }

    fun decodeHistory(text: String?): List<Status> {
        if (text.isNullOrEmpty()) return emptyList()
        return text.lines().mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size != 5) return@mapNotNull null
            val epoch = parts[0].toLongOrNull() ?: return@mapNotNull null
            Status(
                epochSecond = epoch,
                ok = parts[1] == "1",
                count = parts[2].toIntOrNull() ?: 0,
                error = parts[3].takeIf { it.isNotEmpty() },
                connections = parts[4].toIntOrNull() ?: -1,
            )
        }
    }

    /**
     * On disconnect: forget the last-outcome line, keep the
     * frequency choice — and keep the log. The full log is deleted
     * only by the user's manual clear in the developer menu, never
     * automatically (v0.4.4), so a log the user means to copy for a
     * report cannot vanish under them.
     */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_TIME).remove(KEY_OK).remove(KEY_COUNT)
            .remove(KEY_ERROR).remove(KEY_CONNECTIONS)
            .apply()
    }

    /** Manual log deletion (developer menu): history + last line. */
    fun clearLog(context: Context) {
        clear(context)
        EventLog.clear(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_HISTORY)
            .apply()
    }

    fun frequency(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_FREQUENCY, 15)

    fun setFrequency(context: Context, minutes: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_FREQUENCY, minutes).apply()
    }
}
