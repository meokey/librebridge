package io.github.meokey.librebridge

import android.content.Context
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
 * Usage: one graph request per run (login only when the cached token is
 * rejected). At 15 min that is 96 requests/day; 30 min = 48; 60 min = 24.
 */
class PollWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = CredentialStore(applicationContext)
        if (store.credentials() == null) return Result.success() // not connected
        val writer = HealthConnectWriter(applicationContext)
        if (!writer.isAvailable || !writer.hasWritePermission()) {
            PollStatus.record(applicationContext, ok = false, count = 0, error = "health-connect")
            return Result.success() // user action needed; retrying will not help
        }
        return try {
            val payload = LibreLinkUpClient(store).fetchGraph()
            val now = Instant.now()
            val points = GlucosePipeline.parseAndMap(payload, GlucosePipeline.Origin.LIBRE, now)
            val written = writer.write(points)
            PollStatus.record(applicationContext, ok = true, count = written, error = null)
            Result.success()
        } catch (e: SecurityException) {
            // Granted list was stale (post-revoke); platform says no.
            // Mark it so the UI stops claiming granted, and do not
            // retry: only a fresh user grant fixes this.
            applicationContext.getSharedPreferences("librebridge", Context.MODE_PRIVATE)
                .edit().putBoolean("hc_revoke_pending", true).apply()
            PollStatus.record(applicationContext, ok = false, count = 0, error = "health-connect")
            Result.success()
        } catch (e: LibreLinkUpClient.AuthException) {
            PollStatus.record(applicationContext, ok = false, count = 0, error = "auth")
            Result.success() // bad sign-in: wait for the user, do not hammer login
        } catch (e: Exception) {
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
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}

/** Last collection outcome, shown on the main screen. No health values. */
object PollStatus {
    private const val PREFS = "librebridge"
    private const val KEY_TIME = "last_poll_epoch"
    private const val KEY_OK = "last_poll_ok"
    private const val KEY_COUNT = "last_poll_count"
    private const val KEY_ERROR = "last_poll_error"
    const val KEY_FREQUENCY = "poll_frequency_minutes"

    data class Status(val epochSecond: Long, val ok: Boolean, val count: Int, val error: String?)

    fun record(context: Context, ok: Boolean, count: Int, error: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_TIME, Instant.now().epochSecond)
            .putBoolean(KEY_OK, ok)
            .putInt(KEY_COUNT, count)
            .putString(KEY_ERROR, error)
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
        )
    }

    fun frequency(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_FREQUENCY, 15)

    fun setFrequency(context: Context, minutes: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_FREQUENCY, minutes).apply()
    }
}
