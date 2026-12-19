package io.github.meokey.librebridge

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.BloodGlucose

/**
 * Thin wrapper over HealthConnectClient: availability, permission state,
 * synthetic write, and one-tap delete of everything this app wrote.
 */
class HealthConnectWriter(context: Context) {

    private val client: HealthConnectClient? =
        if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
            HealthConnectClient.getOrCreate(context)
        } else {
            null
        }

    val isAvailable: Boolean get() = client != null

    suspend fun hasWritePermission(): Boolean {
        val c = client ?: return false
        return c.permissionController.getGrantedPermissions().contains(WRITE_PERMISSION)
    }

    /** Writes points in batches of at most 1000; returns records written. */
    suspend fun write(points: List<SyntheticData.Point>): Int {
        val c = checkNotNull(client) { "Health Connect is not available" }
        var written = 0
        for (batch in SyntheticData.batches(points)) {
            val records = batch.map { it.toRecord() }
            c.insertRecords(records)
            written += records.size
        }
        return written
    }

    /**
     * Deletes every record this app could have written, in one call:
     * synthetic ids for the last 48 hours of 15-minute slots. Deleting ids
     * that do not exist is a no-op, so cleanup is always one tap.
     */
    suspend fun deleteAllSynthetic(nowEpochSecond: Long): Int {
        val c = checkNotNull(client) { "Health Connect is not available" }
        val quarterSec = 15L * 60
        val endEpoch = nowEpochSecond / quarterSec * quarterSec
        val ids = (0 until 48 * 4).map { i -> "synthetic:${endEpoch - i * quarterSec}" }
        c.deleteRecords(BloodGlucoseRecord::class, emptyList(), ids)
        return ids.size
    }

    private fun SyntheticData.Point.toRecord(): BloodGlucoseRecord =
        BloodGlucoseRecord(
            time = time,
            zoneOffset = zoneOffset,
            level = BloodGlucose.milligramsPerDeciliter(mgPerDl),
            specimenSource = BloodGlucoseRecord.SPECIMEN_SOURCE_INTERSTITIAL_FLUID,
            mealType = MealType.MEAL_TYPE_UNKNOWN,
            relationToMeal = BloodGlucoseRecord.RELATION_TO_MEAL_UNKNOWN,
            metadata = Metadata.autoRecorded(
                // Honest attribution for v0.1 synthetic data. Real Libre data
                // will switch to manufacturer="Abbott", model="FreeStyle Libre 3".
                device = Device(
                    type = Device.TYPE_UNKNOWN,
                    manufacturer = "LibreBridge prototype",
                    model = "synthetic",
                ),
                clientRecordId = clientRecordId,
                clientRecordVersion = 0,
            ),
        )

    companion object {
        val WRITE_PERMISSION: String =
            HealthPermission.getWritePermission(BloodGlucoseRecord::class)
    }
}
