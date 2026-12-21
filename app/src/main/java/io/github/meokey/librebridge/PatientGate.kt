package io.github.meokey.librebridge

import android.content.Context

/**
 * Patient-identity gate (v0.4.5, Bill 2026-12-21): Health Connect
 * has no patient-name check — records belong to the app/device, so
 * if a family member's LibreLinkUp share were connected on the
 * wrong phone, their readings would land in this phone owner's
 * Health Connect. LibreBridge therefore pauses writing whenever a
 * new shared connection appears (patient hash changed or first
 * seen) until the user confirms, seeing the masked name
 * (B***L C***N style) and patient hash tag, that this is the phone
 * owner's own data. A confirmed hash is locked in; a different
 * patient re-triggers confirmation. Only the hash tag and masked
 * name are stored — never the real name or patient id.
 */
object PatientGate {

    private const val PREFS = "librebridge"
    private const val KEY_HASH = "confirmed_patient_hash"
    private const val KEY_MASKED_NAME = "confirmed_patient_masked_name"

    /** Hash tag for a patient id, or null when there is no patient. */
    fun hashTag(patientId: String?): String? =
        patientId?.takeIf { it.isNotEmpty() }?.let { Anonymize.maskPatientId(it) }

    fun confirmedHash(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_HASH, null)

    fun confirmedMaskedName(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MASKED_NAME, null)

    /**
     * True only when [patientId] is exactly the patient the user
     * confirmed as this phone's owner. No patient (0 connections)
     * is not writable either — there is nothing to write.
     */
    fun isConfirmed(context: Context, patientId: String?): Boolean {
        val tag = hashTag(patientId) ?: return false
        return tag == confirmedHash(context)
    }

    /** Locks in the confirmed patient (hash + masked name only). */
    fun confirm(context: Context, patientId: String, maskedName: String) {
        val tag = hashTag(patientId) ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_HASH, tag)
            .putString(KEY_MASKED_NAME, maskedName)
            .apply()
    }

    /** Pure decision for tests: write only on exact hash match. */
    fun decide(confirmedHash: String?, patientHash: String?): Boolean =
        patientHash != null && patientHash == confirmedHash
}
