package io.github.meokey.librebridge

import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

/**
 * Minimal LibreLinkUp follower client (Canada endpoint): login, list
 * connections, fetch the glucose graph. Method follows the well-known
 * follower-access pattern used by community uploaders (e.g.
 * nightscout-librelink-up); no code is copied.
 *
 * Session discipline: the login token is cached (CredentialStore) and
 * reused until the server rejects it, because repeated logins can trigger
 * rate-limit lockouts. One follower account = one consumer: do not also
 * use the same account in the LibreLinkUp app.
 */
class LibreLinkUpClient(private val store: CredentialStore) {

    class AuthException(message: String) : Exception(message)
    class ApiException(val httpCode: Int, message: String) : Exception(message)

    /**
     * Returns the raw graph payload JSON for the (single) shared patient.
     * Logs in only when there is no cached session or it was rejected.
     */
    fun fetchGraph(transientEmail: String? = null, transientPassword: String? = null): String {
        val cached = store.session()
        if (cached != null) {
            try {
                return graph(cached)
            } catch (e: ApiException) {
                if (e.httpCode != 401 && e.httpCode != 403) throw e
                store.clearSession() // stale token: fall through to one login
            }
        }
        // Token rejected/expired: re-login only if the user chose to
        // save the password; otherwise surface auth so the UI can ask
        // for the password again (default token-only storage).
        val credentials = store.credentials()
        val email = transientEmail ?: credentials?.email
        val password = transientPassword ?: credentials?.password
        if (email == null || password == null) {
            throw AuthException("session expired, password needed")
        }
        val session = login(email, password)
        store.saveSession(session)
        return graph(session)
    }

    private fun login(email: String, password: String): CredentialStore.Session {
        val body = JSONObject()
            .put("email", email)
            .put("password", password)
            .toString()
        val response = request("POST", "$BASE/llu/auth/login", body, session = null)
        val parsed = parseLogin(response)
            ?: throw AuthException("login response not recognised (terms action may be required in the official app)")
        val connections = request("GET", "$BASE/llu/connections", null, parsed)
        val patientId = parsePatientId(connections)
            ?: throw AuthException("no shared patient on this follower account")
        return parsed.copy(patientId = patientId)
    }

    private fun graph(session: CredentialStore.Session): String =
        request("GET", "$BASE/llu/connections/${session.patientId}/graph", null, session)

    private fun request(
        method: String,
        url: String,
        body: String?,
        session: CredentialStore.Session?,
    ): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("product", PRODUCT)
            connection.setRequestProperty("version", VERSION)
            if (session != null) {
                connection.setRequestProperty("Authorization", "Bearer ${session.token}")
                connection.setRequestProperty("account-id", session.accountId)
            }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                // Never echo response bodies into errors/logs: they can
                // carry account details. Status code is enough to act on.
                throw ApiException(code, "LibreLinkUp HTTP $code")
            }
            return text
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val BASE = "https://api-ca.libreview.io"
        const val PRODUCT = "llu.android"
        const val VERSION = "4.16.0"
        private const val TIMEOUT_MS = 30_000

        /** SHA-256 hex of the user id, sent as the account-id header. */
        fun accountIdFor(userId: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(userId.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        /**
         * Parses a login response into a session (patientId filled later).
         * Pure function for unit tests with sanitised samples.
         */
        fun parseLogin(json: String): CredentialStore.Session? {
            val data = runCatching { JSONObject(json).optJSONObject("data") }.getOrNull()
                ?: return null
            // Region redirect / terms step: data carries no authTicket.
            val token = data.optJSONObject("authTicket")?.optString("token").orEmpty()
            val userId = data.optJSONObject("user")?.optString("id").orEmpty()
            if (token.isEmpty() || userId.isEmpty()) return null
            return CredentialStore.Session(token, accountIdFor(userId), patientId = "")
        }

        /** First connection's patientId, or null when none is shared. */
        fun parsePatientId(json: String): String? {
            val data = runCatching { JSONObject(json).optJSONArray("data") }.getOrNull()
                ?: return null
            if (data.length() == 0) return null
            return data.optJSONObject(0)?.optString("patientId")?.takeIf { it.isNotEmpty() }
        }
    }
}
