package io.github.meokey.librebridge

import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

/**
 * Minimal LibreLinkUp follower client (regional endpoint, Canada
 * by default, login redirect followed once and cached): login, list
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


    /** One shared patient, name already anonymised at parse time. */
    data class Patient(val patientId: String, val maskedName: String, val nameHash: String)

    data class PatientGraph(val patient: Patient, val payload: String)

    /**
     * Graphs for EVERY patient sharing with this follower (v0.4.8).
     * Before, only the first connection was fetched and the rest
     * silently ignored, and a cached session never refreshed the
     * list — so which patient got processed depended on server
     * order, and a newly added share was invisible. Now each round
     * re-lists connections (one extra request) and fetches each
     * graph; callers gate per patient by name hash.
     * Throws NoConnectionsException when signed in with 0 connections.
     */
    fun fetchAll(
        transientEmail: String? = null,
        transientPassword: String? = null,
    ): List<PatientGraph> {
        var session = store.session()
        if (session == null) {
            val credentials = store.credentials()
            val email = transientEmail ?: credentials?.email
            val password = transientPassword ?: credentials?.password
            if (email == null || password == null) {
                throw AuthException("session expired, password needed", "session-expired")
            }
            session = login(email, password)
            store.saveSession(session)
        }
        return try {
            graphsFor(session)
        } catch (e: ApiException) {
            if (e.httpCode != 401 && e.httpCode != 403) throw e
            store.clearSession() // stale token: one re-login if possible
            val credentials = store.credentials()
            val email = transientEmail ?: credentials?.email
            val password = transientPassword ?: credentials?.password
            if (email == null || password == null) {
                throw AuthException("session expired, password needed", "session-expired")
            }
            val fresh = login(email, password)
            store.saveSession(fresh)
            graphsFor(fresh)
        }
    }

    private fun graphsFor(session: CredentialStore.Session): List<PatientGraph> {
        val connections = request("GET", "${base(session.region)}/llu/connections", null, session)
        val patients = parsePatients(connections)
        val first = patients.firstOrNull()
        store.saveSession(
            session.copy(
                patientId = first?.patientId.orEmpty(),
                connectionCount = patients.size,
                patientMaskedName = first?.maskedName.orEmpty(),
                patientNameHash = first?.nameHash.orEmpty(),
                patients = patients.map {
                    CredentialStore.PatientRef(it.maskedName, it.nameHash)
                },
            ),
        )
        if (patients.isEmpty()) throw NoConnectionsException()
        return patients.map { patient ->
            PatientGraph(
                patient,
                request(
                    "GET",
                    "${base(session.region)}/llu/connections/${patient.patientId}/graph",
                    null, session,
                ),
            )
        }
    }

    private fun login(email: String, password: String): CredentialStore.Session {
        val body = JSONObject()
            .put("email", email)
            .put("password", password)
            .toString()
        // Start at the cached region (Canada default); Abbott answers
        // a wrong-region login with {redirect:true, region:"xx"} and
        // no ticket — follow it exactly once and cache the region in
        // the session so later rounds go straight there (v0.4.9).
        var region = store.session()?.region ?: DEFAULT_REGION
        var response = request("POST", "${base(region)}/llu/auth/login", body, session = null)
        val redirect = parseRedirectRegion(response)
        if (redirect != null && redirect != region) {
            region = redirect
            response = request("POST", "${base(region)}/llu/auth/login", body, session = null)
        }
        return parseLogin(response)?.copy(region = region) ?: throw AuthException(
            "login rejected (status=${apiStatus(response)}; wrong password, " +
                "or a terms action may be required in the official app)",
            "login-status-${apiStatus(response)}",
        )
    }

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
        const val DEFAULT_REGION = "ca"

        /** Regional endpoint; region is a validated 2-letter code. */
        fun base(region: String): String =
            "https://api-${region.lowercase()}.libreview.io"

        /**
         * Region code from a login redirect response
         * ({data:{redirect:true, region:"eu"}}), or null. Only a
         * bare 2-letter code is accepted, so a hostile/buggy payload
         * cannot steer requests to an arbitrary host. Pure.
         */
        fun parseRedirectRegion(json: String): String? {
            val data = runCatching { JSONObject(json).optJSONObject("data") }
                .getOrNull() ?: return null
            if (!data.optBoolean("redirect")) return null
            return data.optString("region").lowercase()
                .takeIf { it.matches(Regex("[a-z]{2}")) }
        }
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
            val patients = parsePatients(json)
            val first = patients.firstOrNull()
            return ConnectionInfo(
                patients.size, first?.patientId,
                first?.maskedName.orEmpty(), first?.nameHash.orEmpty(),
            )
        }

        /** Every shared patient in a connections response. Pure. */
        fun parsePatients(json: String): List<Patient> {
            val data = runCatching { JSONObject(json).optJSONArray("data") }.getOrNull()
                ?: return emptyList()
            val patients = mutableListOf<Patient>()
            for (i in 0 until data.length()) {
                val entry = data.optJSONObject(i) ?: continue
                val patientId = entry.optString("patientId")
                    .takeIf { it.isNotEmpty() } ?: continue
                // Anonymise at parse time: the real name is never
                // stored, shown, or logged (v0.4.4); hash only.
                patients += Patient(
                    patientId,
                    Anonymize.maskName(
                        listOf(entry.optString("firstName"), entry.optString("lastName"))
                            .filter { it.isNotBlank() }.joinToString(" "),
                    ),
                    Anonymize.nameHash(
                        entry.optString("firstName"), entry.optString("lastName"),
                    ).orEmpty(),
                )
            }
            return patients
        }
    }
}
