package io.github.meokey.librebridge

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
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
        // Round-start line (v0.4.14): a missing start line means
        // WorkManager never ran (Doze/standby/no-network constraint/
        // force-stop); start without outcome means killed mid-round.
        EventLog.record(
            applicationContext, "round",
            "round-start attempt=$runAttemptCount " +
                "uptimeMin=${SystemClock.elapsedRealtime() / 60_000}",
        )
        val store = CredentialStore(applicationContext)
        if (store.credentials() == null) {
            EventLog.record(
                applicationContext, "round",
                "skipped not-connected attempt=$runAttemptCount ms=${elapsed()}",
            )
            return Result.success()
        }
        // Recovery detection: first ok round after a non-ok outcome
        // carries the device-state suffix, like failure rounds do.
        val recovering = PollStatus.read(applicationContext)?.let { !it.ok } == true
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
                // Newest point age (v0.4.14): distinguishes upstream
                // lag (graph full but stale) from a local pause.
                val newestAgeMin = points.maxOfOrNull { it.time }
                    ?.let { (now.epochSecond - it.epochSecond) / 60 } ?: -1
                when {
                    mockHeld || !confirmed -> {
                        anyHeld = true
                        EventLog.record(
                            applicationContext, "round",
                            "${if (mockHeld) "mock-mode" else "patient-unconfirmed"} " +
                                "stats-only patient=${graph.patient.maskedName}#$tag " +
                                "points=${points.size} written=0 newestAgeMin=$newestAgeMin conn=$totalConnections " +
                                "endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()}",
                        )
                    }
                    !writer.isAvailable || !writer.hasWritePermission() -> {
                        hcBlocked = true
                        EventLog.record(
                            applicationContext, "round",
                            "fetched patient=${graph.patient.maskedName}#$tag " +
                                "points=${points.size} written=0 newestAgeMin=$newestAgeMin conn=$totalConnections no-hc-permission " +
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
                                "points=${points.size} written=$written newestAgeMin=$newestAgeMin conn=$totalConnections " +
                                "endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()} " +
                                "uptimeMin=${SystemClock.elapsedRealtime() / 60_000}" +
                                if (recovering) " recovered ${deviceState(applicationContext)}" else "",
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
                "no-follower conn=0 endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()} ${deviceState(applicationContext)}",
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
                "hc-refused SecurityException ms=${elapsed()} ${deviceState(applicationContext)}",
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
                    "attempt=$runAttemptCount ms=${elapsed()} ${deviceState(applicationContext)}",
            )
            PollStatus.record(applicationContext, ok = false, count = 0, error = "auth")
            Result.success() // bad sign-in: wait for the user, do not hammer login
        } catch (e: Exception) {
            EventLog.record(
                applicationContext, "round",
                "error ${(e as? LibreLinkUpClient.ApiException)?.let { "http-${it.httpCode}" } ?: e.javaClass.simpleName} " +
                    "endpoint=api-ca attempt=$runAttemptCount ms=${elapsed()} retrying ${deviceState(applicationContext)}",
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
 * Device state suffix for failure/recovery round lines (v0.4.14):
 * battery/charging/network/standby-bucket/doze, so a delayed or
 * failed round can be told apart from an Abbott-side refusal.
 * Counts and states only — no identifiers, no glucose values.
 */
internal fun deviceState(context: Context): String {
    val battery = context.registerReceiver(
        null, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
    )
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
    val charging = (battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        ?: -1) == BatteryManager.BATTERY_STATUS_CHARGING ||
        (battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            ?: -1) == BatteryManager.BATTERY_STATUS_FULL
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val caps = connectivity.activeNetwork
        ?.let { connectivity.getNetworkCapabilities(it) }
    val network = when {
        caps == null -> "none"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }
    val standby = if (Build.VERSION.SDK_INT >= 28) {
        context.getSystemService(UsageStatsManager::class.java)
            ?.appStandbyBucket ?: -1
    } else {
        -1
    }
    val doze = context.getSystemService(PowerManager::class.java)
        ?.isDeviceIdleMode ?: false
    return "battery=$pct% charging=$charging network=$network " +
        "standbyBucket=$standby doze=$doze"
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
    private const val KEY_HISTORY = "poll_history" // pre-v0.4.14, removed on record
    const val KEY_FREQUENCY = "poll_frequency_minutes"

    data class Status(
        val epochSecond: Long,
        val ok: Boolean,
        val count: Int,
        val error: String?,
        val connections: Int = -1,
    )

    // v0.4.14: last outcome only. The per-round history list is
    // gone — it duplicated the EventLog round line in every export
    // (2 lines per round) and rewrote a growing prefs string.
    @Synchronized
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
        prefs.edit().remove(KEY_HISTORY)
            .putLong(KEY_TIME, status.epochSecond)
            .putBoolean(KEY_OK, ok)
            .putInt(KEY_COUNT, count)
            .putString(KEY_ERROR, status.error)
            .putInt(KEY_CONNECTIONS, connections)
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

    /**
     * History stores error codes only. Anything that is not a short
     * internal token ("no-follower", "HTTP 401", an exception class
     * name) is dropped, so free text carrying PII can never enter
     * the log by accident (v0.4.4).
     */
    fun sanitizeError(error: String?): String? =
        error?.takeIf { it.length <= 40 && it.all { c -> c.isLetterOrDigit() || c in " -_." } }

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
