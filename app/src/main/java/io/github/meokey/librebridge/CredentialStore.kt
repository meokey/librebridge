package io.github.meokey.librebridge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * Follower sign-in + cached session token, encrypted with an AES-GCM key
 * that never leaves the Android Keystore. Only ciphertext (Base64) touches
 * SharedPreferences; plaintext credentials are never written to disk or logs.
 */
class CredentialStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class Credentials(val email: String, val password: String?)

    /**
     * Saves the follower email and, only if the user opted in, the
     * password (for automatic re-login when the cached token expires).
     * Default is password = null: token-only storage.
     */
    fun saveCredentials(email: String, password: String?) {
        val json = JSONObject().put("email", email)
        if (password != null) json.put("password", password)
        val text = json.toString()
        prefs.edit().putString(KEY_CREDENTIALS, encrypt(text)).apply()
    }

    fun credentials(): Credentials? {
        val blob = prefs.getString(KEY_CREDENTIALS, null) ?: return null
        val json = runCatching { JSONObject(decrypt(blob)) }.getOrNull() ?: return null
        val email = json.optString("email")
        if (email.isEmpty()) return null
        return Credentials(email, json.optString("password").takeIf { it.isNotEmpty() })
    }

    fun clearCredentials() {
        prefs.edit().remove(KEY_CREDENTIALS).remove(KEY_SESSION).apply()
    }

    /**
     * Cached LibreLinkUp session: token + account-id hash + patient id.
     * patientId is empty (connectionCount 0) when sign-in succeeded but
     * nobody shares readings with this follower account yet — a valid
     * waiting state, kept so polls can detect the invite being accepted
     * without asking for the password again. connectionCount -1 means
     * unknown (session saved by an older version).
     */
    data class Session(
        val token: String,
        val accountId: String,
        val patientId: String,
        val connectionCount: Int = -1,
        // Already anonymised ("B***L C***N") at parse time; the real
        // name is never stored, shown, or logged (v0.4.4).
        val patientMaskedName: String = "",
        // Hash of the patient's "<first> <last>" name (v0.4.6 gate);
        // compared with the confirmed owner name hash. Empty for
        // sessions saved by older versions (refreshed on next fetch).
        val patientNameHash: String = "",
        // Token expiry (epoch seconds, 0 = unknown) for diagnostics;
        // the token itself is never logged.
        val tokenExpiresAt: Long = 0,
        // Every shared patient (masked name + name hash only,
        // v0.4.8 multi-patient); patientId/masked/hash above mirror
        // the first for older readers and the log header.
        val patients: List<PatientRef> = emptyList(),
        // LibreLinkUp region code (v0.4.9): endpoint is
        // api-<region>.libreview.io; learned from the login
        // redirect and cached with the session. Default Canada.
        val region: String = "ca",
    )

    data class PatientRef(val maskedName: String, val nameHash: String)

    fun saveSession(session: Session) {
        val json = JSONObject()
            .put("token", session.token)
            .put("accountId", session.accountId)
            .put("patientId", session.patientId)
            .put("connectionCount", session.connectionCount)
            .put("patientMaskedName", session.patientMaskedName)
            .put("patientNameHash", session.patientNameHash)
            .put("tokenExpiresAt", session.tokenExpiresAt)
            .put("region", session.region)
            .put(
                "patients",
                JSONArray().apply {
                    session.patients.forEach {
                        put(JSONObject().put("m", it.maskedName).put("h", it.nameHash))
                    }
                },
            )
            .toString()
        prefs.edit().putString(KEY_SESSION, encrypt(json)).apply()
    }

    fun session(): Session? {
        val blob = prefs.getString(KEY_SESSION, null) ?: return null
        val json = runCatching { JSONObject(decrypt(blob)) }.getOrNull() ?: return null
        val token = json.optString("token")
        val accountId = json.optString("accountId")
        val patientId = json.optString("patientId")
        val connectionCount = json.optInt("connectionCount", -1)
        val patientMaskedName = json.optString("patientMaskedName")
        val patientNameHash = json.optString("patientNameHash")
        val tokenExpiresAt = json.optLong("tokenExpiresAt", 0)
        val region = json.optString("region").ifEmpty { "ca" }
        val patientsJson = json.optJSONArray("patients")
        val patients = if (patientsJson == null) {
            emptyList()
        } else {
            (0 until patientsJson.length()).mapNotNull { i ->
                patientsJson.optJSONObject(i)?.let {
                    PatientRef(it.optString("m"), it.optString("h"))
                }
            }
        }
        return if (token.isEmpty() || accountId.isEmpty()) {
            null
        } else {
            Session(
                token, accountId, patientId, connectionCount,
                patientMaskedName, patientNameHash, tokenExpiresAt, patients,
                region,
            )
        }
    }

    fun clearSession() = prefs.edit().remove(KEY_SESSION).apply()

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                // 256-bit so the privacy copy's AES-256 is code-true
                // (v0.4.9). Existing keys keep their size; only newly
                // generated keys are affected.
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + ciphertext, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String {
        val raw = Base64.decode(blob, Base64.NO_WRAP)
        val iv = raw.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = raw.copyOfRange(GCM_IV_BYTES, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    companion object {
        private const val PREFS = "librebridge-secrets"
        private const val KEY_CREDENTIALS = "credentials"
        private const val KEY_SESSION = "session"
        private const val KEY_ALIAS = "librebridge-credentials"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
