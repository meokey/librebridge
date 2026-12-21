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

    /**
     * Auth failure with a short loggable [code] distinguishing the
     * causes (v0.4.5): "login-status-<n>" = server rejected the
     * sign-in (wrong password etc., HTTP 200 with a non-zero API
     * status), "session-expired" = cached token gone and no saved
     * password. Codes carry no credentials or response bodies.
     */
    class AuthException(message: String, val code: String = "auth") : Exception(message)
    class ApiException(val httpCode: Int, message: String) : Exception(message)

    /**
     * Sign-in succeeded but nobody shares readings with this follower
     * account yet (0 connections). Distinct from an auth failure: the
     * session is already cached, so later polls re-check connections
     * with the token and pick the invite up once accepted.
     */
    class NoConnectionsException : Exception("signed in, 0 shared connections")


    /**
     * Returns the raw graph payload JSON for the (single) shared patient.
     * Logs in only when there is no cached session or it was rejected.
     * Throws NoConnectionsException when signed in with 0 connections.
     */
    fun fetchGraph(transientEmail: String? = null, transientPassword: String? = null): String {
        val cached = store.session()
        if (cached != null) {
            try {
                return graphFor(cached)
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
            throw AuthException("session expired, password needed", "session-expired")
        }
        val session = login(email, password)
        store.saveSession(session)
        if (session.connectionCount == 0) throw NoConnectionsException()
        return graph(session)
    }

    /**
     * Graph for a cached session. A waiting session (no patient yet)
     * re-checks the connections list with the cached token first, so
     * an accepted invite is picked up without a new password entry.
     */
    private fun graphFor(session: CredentialStore.Session): String {
        // Refresh connections when waiting for an invite, and once
        // for pre-v0.4.6 sessions that lack the patient name hash.
        if (session.patientId.isNotEmpty() && session.patientNameHash.isNotEmpty()) {
            return graph(session)
        }
        val connections = request("GET", "$BASE/llu/connections", null, session)
        val info = parseConnectionInfo(connections)
        if (info.count == 0 || info.patientId == null) throw NoConnectionsException()
        val updated = session.copy(
            patientId = info.patientId,
            connectionCount = info.count,
            patientMaskedName = info.maskedName,
            patientNameHash = info.nameHash,
        )
        store.saveSession(updated)
        return graph(updated)
    }

    private fun login(email: String, password: String): CredentialStore.Session {
        val body = JSONObject()
            .put("email", email)
            .put("password", password)
            .toString()
        val response = request("POST", "$BASE/llu/auth/login", body, session = null)
        val parsed = parseLogin(response) ?: throw AuthException(
            "login rejected (status=${apiStatus(response)}; wrong password, " +
                "or a terms action may be required in the official app)",
            "login-status-${apiStatus(response)}",
        )
        val connections = request("GET", "$BASE/llu/connections", null, parsed)
        val info = parseConnectionInfo(connections)
        return parsed.copy(
            patientId = info.patientId.orEmpty(),
            connectionCount = info.count,
            patientMaskedName = info.maskedName,
            patientNameHash = info.nameHash,
        )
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
            // Abbott also signals rejection as HTTP 200 with a
            // non-zero API status (wrong password is the known case);
            // surface it instead of letting parsers read it as
            // "empty". Login handles its own status in login().
            val status = apiStatus(text)
            if (status != null && status != 0 && !url.endsWith("/llu/auth/login")) {
                throw ApiException(code, "LibreLinkUp API status $status (HTTP $code)")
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

        /** Root "status" field of an API response, or null. Pure. */
        fun apiStatus(json: String): Int? =
            runCatching {
                val root = JSONObject(json)
                if (root.has("status")) root.optInt("status", -1) else null
            }.getOrNull()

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
            val ticket = data.optJSONObject("authTicket")
            val token = ticket?.optString("token").orEmpty()
            val expiresAt = ticket?.optLong("expires", 0) ?: 0
            val userId = data.optJSONObject("user")?.optString("id").orEmpty()
            if (token.isEmpty() || userId.isEmpty()) return null
            return CredentialStore.Session(
                token, accountIdFor(userId), patientId = "", tokenExpiresAt = expiresAt,
            )
        }

        /** First connection's patientId, or null when none is shared. */
        fun parsePatientId(json: String): String? = parseConnections(json).second

        /**
         * (connection count, first patientId) from a connections
         * response. Count is what the UI reports as "shared
         * connections"; 0 with a null patientId is the signed-in
         * waiting state, not an error.
         */
        fun parseConnections(json: String): Pair<Int, String?> =
            parseConnectionInfo(json).let { it.count to it.patientId }

        /** First shared connection, with the name already anonymised. */
        data class ConnectionInfo(
            val count: Int,
            val patientId: String?,
            val maskedName: String,
            val nameHash: String = "",
        )

        fun parseConnectionInfo(json: String): ConnectionInfo {
            val data = runCatching { JSONObject(json).optJSONArray("data") }.getOrNull()
                ?: return ConnectionInfo(0, null, "")
            var count = 0
            var firstPatientId: String? = null
            var maskedName = ""
            var nameHash = ""
            for (i in 0 until data.length()) {
                val entry = data.optJSONObject(i) ?: continue
                val patientId = entry.optString("patientId")
                    .takeIf { it.isNotEmpty() } ?: continue
                count++
                if (firstPatientId == null) {
                    firstPatientId = patientId
                    // Anonymise at parse time: the real name is
                    // never stored, shown, or logged (v0.4.4).
                    maskedName = Anonymize.maskName(
                        listOf(entry.optString("firstName"), entry.optString("lastName"))
                            .filter { it.isNotBlank() }.joinToString(" "),
                    )
                    // Name hash only; the real name is discarded here.
                    nameHash = Anonymize.nameHash(
                        entry.optString("firstName"), entry.optString("lastName"),
                    ).orEmpty()
                }
            }
            return ConnectionInfo(count, firstPatientId, maskedName, nameHash)
        }
    }
}
