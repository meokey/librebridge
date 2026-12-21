package io.github.meokey.librebridge

import java.security.MessageDigest

/**
 * Anonymisation for anything that can leave the phone as text: the
 * developer-menu log export (copy/paste for bug reports) and logcat.
 *
 * Rules (v0.4.4): names keep only the first letter of each part
 * ("Bill Chen" -> "B*** C***"), emails keep the first letter of the
 * local part and domain, patient ids become a short hash tag, and
 * glucose values never enter a log at all (counts only). The main UI
 * on the owner's own phone may show real values; exported text may not.
 */
object Anonymize {

    /** "Bill Chen" -> "B*** C***"; blank -> "". */
    fun maskName(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            .joinToString(" ") { part -> "${part.first()}***" }

    /** "bill@example.com" -> "b***@e***.com"; malformed -> "***". */
    fun maskEmail(email: String): String {
        val at = email.indexOf('@')
        if (at <= 0 || at == email.lastIndex) return "***"
        val domain = email.substring(at + 1)
        val dot = domain.lastIndexOf('.')
        val maskedDomain = if (dot > 0) {
            "${domain.first()}***${domain.substring(dot)}"
        } else {
            "${domain.first()}***"
        }
        return "${email.first()}***@$maskedDomain"
    }

    /**
     * Stable short tag for a patient id: first 8 hex chars of its
     * SHA-256, so two exports can be matched without revealing the id.
     */
    fun maskPatientId(patientId: String): String {
        if (patientId.isEmpty()) return "patient#none"
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(patientId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "patient#${hash.take(8)}"
    }

    private val EMAIL = Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+""")
    private val UUID = Regex(
        """[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""",
    )
    // Long opaque tokens (session tokens, hashes, base64 blobs).
    private val LONG_TOKEN = Regex("""[A-Za-z0-9_+/=-]{24,}""")

    /**
     * Scrubs free text (exception messages, status lines) before it is
     * logged or exported: emails masked, UUIDs and long tokens removed.
     */
    fun redact(text: String): String = text
        .replace(EMAIL) { maskEmail(it.value) }
        .replace(UUID, "****")
        .replace(LONG_TOKEN, "[redacted]")
}

/**
 * Builds the copyable developer log. Pure function: callers pass only
 * already-anonymised identifiers and pre-formatted round lines (counts
 * and error codes), so no credential, token, name, patient id, or
 * glucose value can appear in the output by construction.
 */
object LogExport {

    fun build(
        versionName: String,
        exportedAt: String,
        maskedFollowerEmail: String?,
        maskedPatientName: String?,
        maskedPatientId: String?,
        connectionCount: Int,
        roundLines: List<String>,
        envLines: List<String> = emptyList(),
    ): String = buildString {
        appendLine("LibreBridge log (anonymized: no names, ids, credentials, or glucose values)")
        appendLine("version: $versionName")
        appendLine("exported: $exportedAt")
        envLines.forEach { appendLine(Anonymize.redact(it)) }
        appendLine("follower: ${maskedFollowerEmail ?: "(not connected)"}")
        val patient = listOfNotNull(
            maskedPatientName?.takeIf { it.isNotEmpty() },
            maskedPatientId,
        ).joinToString(" ")
        appendLine(
            "connection: ${patient.ifEmpty { "(none)" }} count=$connectionCount",
        )
        appendLine("events + rounds (newest first):")
        if (roundLines.isEmpty()) {
            appendLine("(no collection rounds recorded yet)")
        } else {
            roundLines.forEach { appendLine(Anonymize.redact(it)) }
        }
    }.trimEnd()
}
