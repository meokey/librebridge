package io.github.meokey.librebridge

import android.content.Context

/**
 * Patient-identity gate (v0.4.5, reworked v0.4.6 Bill 2026-12-21):
 * Health Connect has no patient-name check and no multi-account
 * concept — it is a device-level store following the Android user
 * profile, with no API for the owner's name. Records belong to the
 * app/device, so a family member's LibreLinkUp share connected on
 * the wrong phone would write their readings into this owner's
 * Health Connect.
 *
 * The gate therefore compares names by hash: the phone owner
 * confirms their first+last name once (Health Connect tab, or the
 * first popup after consent when unset); only the hash of
 * "<first name> <last name>" plus the masked name are stored —
 * never the real name. A LibreLinkUp connection or LibreView CSV
 * whose name hash matches writes normally; a different hash pauses
 * writing (statistics only, values discarded) until the user
 * re-confirms the masked name. No patient id is shown anywhere in
 * this flow.
 */
object PatientGate {

    private const val PREFS = "librebridge"
    private const val KEY_OWNER_NAME_HASH = "owner_name_hash"
    private const val KEY_OWNER_MASKED_NAME = "owner_masked_name"
    // v0.4.5 keys (patient-id hash); dropped on first v0.4.6 read so
    // the owner-name confirmation starts from a clean, explicit state.
    private const val KEY_LEGACY_HASH = "confirmed_patient_hash"
    private const val KEY_LEGACY_MASKED = "confirmed_patient_masked_name"
    private const val KEY_PAUSED_HASHES = "paused_patient_hashes"

    fun ownerNameHash(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_LEGACY_HASH) || prefs.contains(KEY_LEGACY_MASKED)) {
            prefs.edit().remove(KEY_LEGACY_HASH).remove(KEY_LEGACY_MASKED).apply()
        }
        return prefs.getString(KEY_OWNER_NAME_HASH, null)?.takeIf { it.isNotEmpty() }
    }

    fun ownerMaskedName(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_OWNER_MASKED_NAME, null)?.takeIf { it.isNotEmpty() }

    /** Stores only the name hash + masked name, never the real name. */
    fun setOwnerName(context: Context, firstName: String, lastName: String) {
        val hash = Anonymize.nameHash(firstName, lastName) ?: return
        setOwnerNameHash(
            context, hash,
            Anonymize.maskName("$firstName $lastName"),
        )
    }

    /** Locks in a re-confirmed connection/CSV name (hash + masked). */
    fun setOwnerNameHash(context: Context, nameHash: String, maskedName: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_OWNER_NAME_HASH, nameHash)
            .putString(KEY_OWNER_MASKED_NAME, maskedName)
            .apply()
    }

    /**
     * True only when [patientNameHash] exactly matches the confirmed
     * owner name hash. Unset owner name or unknown patient name is
     * not writable.
     */
    fun isConfirmed(context: Context, patientNameHash: String?): Boolean =
        decide(ownerNameHash(context), patientNameHash)

    // Per-patient polling toggle (v0.4.12, Bill 2026-12-21):
    // default on; paused patients are still listed each round
    // (connections re-listed) but their graph is not fetched,
    // written, or counted in statistics. Persisted by name hash
    // only — no patientId field is stored for this.
    fun pausedHashes(context: Context): Set<String> =
        decodePaused(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PAUSED_HASHES, null),
        )

    fun isPollingEnabled(context: Context, patientNameHash: String?): Boolean =
        patientNameHash.isNullOrEmpty() || patientNameHash !in pausedHashes(context)

    fun setPollingEnabled(context: Context, patientNameHash: String, enabled: Boolean) {
        if (patientNameHash.isEmpty()) return
        val next = pausedHashes(context).toMutableSet()
        if (enabled) next.remove(patientNameHash) else next.add(patientNameHash)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PAUSED_HASHES, encodePaused(next)).apply()
    }

    /** Pure encode/decode for tests: comma-joined hashes. */
    fun encodePaused(hashes: Set<String>): String =
        hashes.filter { it.isNotEmpty() }.sorted().joinToString(",")

    fun decodePaused(text: String?): Set<String> =
        text?.split(",")?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    /** Pure decision for tests: write only on exact hash match. */
    fun decide(ownerNameHash: String?, patientNameHash: String?): Boolean =
        !ownerNameHash.isNullOrEmpty() && patientNameHash == ownerNameHash
}
