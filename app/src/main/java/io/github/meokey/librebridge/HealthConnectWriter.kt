package io.github.meokey.librebridge

import android.content.Context
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.BloodGlucose

/**
 * Thin wrapper over HealthConnectClient: availability, permission state,
 * writing mapped points, and deleting records by exact clientRecordId.
 * Write-only: this app never reads Health Connect.
 */
class HealthConnectWriter(context: Context) {

    private val client: HealthConnectClient? =
        if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
            HealthConnectClient.getOrCreate(context)
        } else {
            null
        }

    val isAvailable: Boolean get() = client != null

    /**
     * Official intent to Health Connect's data-management screen, so
     * the user can verify written/deleted records by eye (this app
     * cannot read them back). No public deep link reaches the
     * Blood glucose / LibreBridge entries page directly.
     */
    fun manageDataIntent(context: Context): Intent =
        HealthConnectClient.getHealthConnectManageDataIntent(
            context, "com.google.android.apps.healthdata",
        )

    suspend fun hasWritePermission(): Boolean {
        val c = client ?: return false
        return c.permissionController.getGrantedPermissions().contains(WRITE_PERMISSION)
    }

    // No programmatic revoke: revokeAllPermissions() only takes
    // effect on app restart (Android 14+) and left the app in a
    // zombie state where a fresh grant still could not write
    // (observed 2026-12-19). Removal goes through Health Connect
    // settings, per Google's guidance.

    /** Writes points in batches of at most 1000; returns records written. */
    suspend fun write(points: List<GlucosePipeline.MappedPoint>): Int {
        val c = checkNotNull(client) { "Health Connect is not available" }
        var written = 0
        for (batch in GlucosePipeline.batches(points)) {
            val records = batch.map { it.toRecord() }
            c.insertRecords(records)
            written += records.size
        }
        return written
    }

    /**
     * Deletes exactly the given clientRecordIds. Callers build the list
     * from a single origin prefix (see GlucosePipeline.deleteIds), so
     * mock cleanup can never match real records.
     */
    suspend fun deleteByClientIds(ids: List<String>) {
        val c = checkNotNull(client) { "Health Connect is not available" }
        c.deleteRecords(BloodGlucoseRecord::class, emptyList(), ids)
    }

    private fun GlucosePipeline.MappedPoint.toRecord(): BloodGlucoseRecord =
        BloodGlucoseRecord(
            time = time,
            zoneOffset = zoneOffset,
            level = when (nativeUnit) {
                GlucosePipeline.NativeUnit.MMOL_PER_L ->
                    BloodGlucose.millimolesPerLiter(nativeValue)
                GlucosePipeline.NativeUnit.MG_PER_DL ->
                    BloodGlucose.milligramsPerDeciliter(nativeValue)
            },
            specimenSource = BloodGlucoseRecord.SPECIMEN_SOURCE_INTERSTITIAL_FLUID,
            mealType = MealType.MEAL_TYPE_UNKNOWN,
            relationToMeal = BloodGlucoseRecord.RELATION_TO_MEAL_UNKNOWN,
            // Honest attribution comes from the pipeline origin: real
            // data (LibreLinkUp or LibreView CSV) is Abbott /
            // FreeStyle Libre 3, mock data is labelled mock, never
            // attributed to a real sensor. No UDI/serial number is
            // ever written (the CSV serial is an unstable
            // placeholder; the follower graph carries none).
            metadata = when (recordingMethod) {
                GlucosePipeline.RecordingMethod.AUTO -> Metadata.autoRecorded(
                    device = Device(
                        type = Device.TYPE_UNKNOWN,
                        manufacturer = deviceManufacturer,
                        model = deviceModel,
                    ),
                    clientRecordId = clientRecordId,
                    clientRecordVersion = 0,
                )
                GlucosePipeline.RecordingMethod.MANUAL -> Metadata.manualEntry(
                    clientRecordId = clientRecordId,
                    clientRecordVersion = 0,
                    device = Device(
                        type = Device.TYPE_UNKNOWN,
                        manufacturer = deviceManufacturer,
                        model = deviceModel,
                    ),
                )
            },
        )

    companion object {
        val WRITE_PERMISSION: String =
            HealthPermission.getWritePermission(BloodGlucoseRecord::class)
    }
}
