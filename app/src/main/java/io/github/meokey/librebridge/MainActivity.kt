package io.github.meokey.librebridge

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.health.connect.client.PermissionController
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Single-activity plain-Views UI. First run shows the plain-language
 * pathway explanation and requires explicit agreement. Main screen is
 * 3 tabs (v0.4.0 Stitch layout, v0.4.1 polish): LibreLinkUp
 * (follower sign-in + collection frequency), Health Connect
 * (grant/remove write permission), Optional (battery / background
 * data / mobile data / internet explanations with jumps to system
 * settings). The version label lives in the Optional tab; tapping
 * it 7 times opens the developer menu (mock collection for
 * review/testing).
 */
class MainActivity : ComponentActivity() {

    /** Event log: user actions + outcomes, anonymised (v0.4.4). */
    private fun event(category: String, detail: String) =
        EventLog.record(this, category, detail)

    private lateinit var writer: HealthConnectWriter
    private lateinit var store: CredentialStore
    private var versionTaps = 0

    private val requestPermission =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            // A fresh grant through the system screen clears any
            // stale-revoke marker (see effectiveWritePermission).
            val writeGranted = HealthConnectWriter.WRITE_PERMISSION in granted
            if (writeGranted) setRevokePending(false)
            event("permission", "grant result write=${if (writeGranted) "granted" else "denied"}")
            refreshStatus()
        }

    // LibreView CSV import via the system file picker (SAF): no
    // storage permission, the user picks exactly one file.
    private val pickCsv =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) {
                event("ui", "csv import picker cancelled")
            } else {
                event("ui", "csv import file picked")
                previewCsvImport(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        writer = HealthConnectWriter(this)
        store = CredentialStore(this)
        event("app", "started version=${BuildConfig.VERSION_NAME}")
        if (hasAgreed()) showMain() else showConsent(firstRun = true)
    }

    override fun onResume() {
        super.onResume()
        event("app", "foreground")
        refreshStatus()
    }

    override fun onPause() {
        event("app", "background")
        super.onPause()
    }

    // --- consent gate ---------------------------------------------------

    private fun hasAgreed(): Boolean =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AGREED, false)

    /**
     * Post-revoke zombie state (observed 2026-12-19, v0.3.3/v0.3.4):
     * after an earlier revokeAllPermissions(), even a fresh grant
     * through the system screen left insertRecords throwing
     * SecurityException in the same process, while
     * getGrantedPermissions() and the Health Connect UI said
     * granted. Google documents programmatic revocation as taking
     * effect only on app restart (Android 14+); the running
     * process keeps the revoked view. Cure is a full app restart,
     * so: Remove no longer calls revokeAllPermissions() (it opens
     * Health Connect settings), and a write/delete
     * SecurityException sets a process-level marker (Grant lit,
     * dev Write/Delete grey, restart hint shown) that a restart
     * clears by construction.
     */
    // Process-level only (v0.3.4): never persisted, so a full app
    // restart — the documented cure for the post-revoke zombie
    // state — always starts clean instead of staying greyed.
    private fun revokePending(): Boolean = revokePendingProcess

    private fun setRevokePending(pending: Boolean) {
        revokePendingProcess = pending
        // Drop any persisted marker from v0.3.3.
        getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_REVOKE_PENDING).apply()
    }

    private suspend fun effectiveWritePermission(): Boolean {
        if (!writer.isAvailable) return false
        val granted = writer.hasWritePermission()
        if (!granted) setRevokePending(false) // platform state caught up
        return effectiveGranted(granted, revokePending())
    }

    private fun showConsent(firstRun: Boolean) {
        event("screen", if (firstRun) "consent shown first-run" else "how-it-works opened")
        setContentView(R.layout.view_consent)
        applySystemBarInsets(findViewById(R.id.root))
        findViewById<TextView>(R.id.consent_body).text = getString(R.string.consent_body)
        findViewById<TextView>(R.id.consent_link).setOnClickListener {
            event("ui", "tap official link what-is-librelinkup")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_LINK)))
        }
        findViewById<TextView>(R.id.consent_link2).setOnClickListener {
            event("ui", "tap official link how-librelinkup-works")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_LINK_2)))
        }
        findViewById<TextView>(R.id.consent_link_privacy).setOnClickListener {
            event("ui", "tap privacy policy link")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_LINK)))
        }
        val agree = findViewById<Button>(R.id.btn_agree)
        val decline = findViewById<Button>(R.id.btn_decline)
        if (firstRun) {
            agree.setOnClickListener {
                event("ui", "tap agree consent accepted")
                getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_AGREED, true).apply()
                showMain()
            }
            decline.setOnClickListener {
                event("ui", "tap decline consent refused app closed")
                finish()
            }
        } else {
            agree.text = getString(R.string.btn_back)
            agree.setOnClickListener { showMain() }
            decline.visibility = View.GONE
        }
    }

    // --- main screen ----------------------------------------------------

    private fun showMain() {
        versionTaps = 0
        setContentView(R.layout.activity_main)
        applySystemBarInsets(findViewById(R.id.root))

        val email = findViewById<EditText>(R.id.input_email)
        val password = findViewById<EditText>(R.id.input_password)
        store.credentials()?.let { email.setText(it.email) } // never prefill password

        val frequency = findViewById<RadioGroup>(R.id.frequency_group)
        frequency.check(
            when (PollStatus.frequency(this)) {
                30 -> R.id.freq_30
                60 -> R.id.freq_60
                else -> R.id.freq_15
            },
        )
        frequency.setOnCheckedChangeListener { _, checkedId ->
            val minutes = when (checkedId) {
                R.id.freq_30 -> 30
                R.id.freq_60 -> 60
                else -> 15
            }
            event("ui", "frequency changed to ${minutes}min")
            PollStatus.setFrequency(this, minutes)
            if (store.credentials() != null) PollWorker.schedule(this, minutes)
            refreshStatus()
        }

        val connectButton = findViewById<Button>(R.id.btn_connect)
        // Connect greyed while the password is empty (v0.4.6): with a
        // valid saved connection there is nothing to redo, and a
        // fresh sign-in always needs the password (never saved).
        fun refreshConnectEnabled() {
            connectButton.isEnabled = connectEnabled(
                password.text.toString(),
                PatientGate.ownerNameHash(this) != null,
            )
        }
        password.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = refreshConnectEnabled()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        refreshConnectEnabled()
        connectButton.setOnClickListener {
            val session = store.session()
            val tokenValid = session != null &&
                (session.tokenExpiresAt == 0L ||
                    session.tokenExpiresAt > Instant.now().epochSecond)
            if (tokenValid) {
                // Re-connecting replaces the saved token / resets the
                // follower connection: confirm first (v0.4.6).
                event("ui", "tap connect with valid token reset warned")
                AlertDialog.Builder(this, R.style.Theme_LibreBridge_Dialog)
                    .setTitle(R.string.connect_reset_title)
                    .setMessage(R.string.connect_reset_body)
                    .setPositiveButton(R.string.btn_connect_reset) { _, _ ->
                        event("ui", "tap connect reset confirmed")
                        connect(email.text.toString().trim(), password.text.toString())
                    }
                    .setNegativeButton(R.string.btn_cancel) { _, _ ->
                        event("ui", "tap connect reset cancelled")
                    }
                    .show()
            } else {
                connect(email.text.toString().trim(), password.text.toString())
            }
        }
        findViewById<Button>(R.id.btn_disconnect).setOnClickListener {
            // Confirm before deleting the token (v0.4.6).
            event("ui", "tap disconnect confirm shown")
            AlertDialog.Builder(this, R.style.Theme_LibreBridge_Dialog)
                .setTitle(R.string.disconnect_title)
                .setMessage(R.string.disconnect_body)
                .setPositiveButton(R.string.btn_disconnect) { _, _ ->
                    event("ui", "tap disconnect confirmed credentials cleared log kept")
                    store.clearCredentials()
                    PollStatus.clear(this)
                    findViewById<TextView>(R.id.poll_status)?.text = ""
                    PollWorker.cancel(this)
                    password.text.clear()
                    refreshStatus()
                }
                .setNegativeButton(R.string.btn_cancel) { _, _ ->
                    event("ui", "tap disconnect cancelled")
                }
                .show()
        }
        findViewById<Button>(R.id.btn_grant).setOnClickListener {
            event("ui", "tap grant write permission")
            requestPermission.launch(setOf(HealthConnectWriter.WRITE_PERMISSION))
        }
        findViewById<Button>(R.id.btn_revoke).setOnClickListener {
            // Do NOT call revokeAllPermissions(): on Android 14+ it
            // only takes effect on app restart and left this app in
            // a zombie state (fresh grant, writes still refused).
            // Google's own guidance: send users to Health Connect
            // settings to revoke there.
            event("ui", "tap remove permission opens hc settings")
            findViewById<TextView>(R.id.revoke_note)?.visibility = View.VISIBLE
            openHealthConnectSettings()
        }
        findViewById<Button>(R.id.btn_hc_settings).setOnClickListener {
            event("ui", "tap open hc settings")
            openHealthConnectSettings()
        }
        // Each optional permission opens its own most-direct system
        // entry (see SettingsIntents); App info is only the fallback
        // for devices without the direct activity.
        fun openOptional(setting: SettingsIntents.OptionalSetting) {
            event("ui", "tap optional setting ${setting.name.lowercase()}")
            runCatching { startActivity(SettingsIntents.intent(setting, packageName)) }
                .onFailure {
                    event("ui", "optional setting ${setting.name.lowercase()} fallback app-info")
                    startActivity(SettingsIntents.appInfoIntent(packageName))
                }
        }
        findViewById<Button>(R.id.btn_opt_battery).setOnClickListener {
            openOptional(SettingsIntents.OptionalSetting.BATTERY)
        }
        findViewById<Button>(R.id.btn_opt_background).setOnClickListener {
            openOptional(SettingsIntents.OptionalSetting.BACKGROUND_DATA)
        }
        findViewById<Button>(R.id.btn_opt_mobile).setOnClickListener {
            openOptional(SettingsIntents.OptionalSetting.MOBILE_DATA)
        }
        // Log rotation/retention + export (v0.4.14, user-visible in
        // Optional): 7-day segment files, retention period setting,
        // copy last 48 hours, share the full log as a file. Full/7d
        // copy and clear stay in the developer menu.
        val retention = findViewById<RadioGroup>(R.id.log_retention_group)
        retention.check(
            when (EventLog.retentionDays(this)) {
                90 -> R.id.retention_90
                730 -> R.id.retention_730
                else -> R.id.retention_365
            },
        )
        retention.setOnCheckedChangeListener { _, checkedId ->
            val days = when (checkedId) {
                R.id.retention_90 -> 90
                R.id.retention_730 -> 730
                else -> 365
            }
            event("ui", "log retention changed to ${days}d")
            EventLog.setRetentionDays(this, days)
        }
        val logStatus = findViewById<TextView>(R.id.log_status)
        findViewById<Button>(R.id.btn_copy_log_48h).setOnClickListener {
            event("ui", "tap copy log 48h")
            lifecycleScope.launch {
                logStatus.text = copyLogToClipboard(sinceHours = 48)
            }
        }
        findViewById<Button>(R.id.btn_share_log).setOnClickListener {
            event("ui", "tap share log file")
            lifecycleScope.launch {
                logStatus.text = shareLogFile()
            }
        }
        findViewById<Button>(R.id.btn_confirm_patient).setOnClickListener {
            event("ui", "tap review patient identity")
            showPatientGateDialog(null)
        }
        findViewById<Button>(R.id.btn_name_confirm).setOnClickListener {
            event("ui", "tap owner name confirm")
            showOwnerNameDialog()
        }
        findViewById<Button>(R.id.btn_import_csv).setOnClickListener {
            event("ui", "tap import csv opens file picker")
            pickCsv.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
        }
        findViewById<Button>(R.id.btn_about).setOnClickListener {
            event("ui", "tap how-it-works")
            showConsent(firstRun = false)
        }
        setupTabs()
        val version = findViewById<TextView>(R.id.version)
        version.text = getString(R.string.version_format, BuildConfig.VERSION_NAME)
        version.setOnClickListener {
            if (++versionTaps >= DEV_MENU_TAPS) {
                versionTaps = 0
                showDevMenu()
            }
        }
        refreshStatus()
        // Owner name unset: first thing after consent (v0.4.6).
        if (PatientGate.ownerNameHash(this) == null && !namePromptShownProcess) {
            namePromptShownProcess = true
            showOwnerNameDialog()
        }
    }

    /**
     * Owner first+last name confirmation (v0.4.6). Manual entry:
     * the Android user profile name (UserManager.getUserName)
     * requires a privileged permission (MANAGE_USERS etc., lint
     * verified 2026-12-21) and the contacts "me" card needs
     * READ_CONTACTS — neither is worth it for a prefill, so no
     * prefill. Only the name hash + masked name are stored.
     */
    private fun showOwnerNameDialog() {
        val parts = emptyList<String>()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
        }
        // Explicit label above each field + explicit colours on
        // every view (v0.4.7): programmatic EditTexts inherit
        // nothing reliable inside a dialog — on device the hint/
        // text rendered same-colour-as-background (invisible,
        // yellow autofill highlight), and a hint alone does not
        // say which box is first vs last once typing starts.
        // Same lesson as the v0.3.1 white-on-white inputs: never
        // inherit text/hint/background colours, specify all.
        fun label(labelRes: Int) = TextView(this).apply {
            text = getString(labelRes)
            textSize = 14f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, 24, 0, 6)
        }
        fun field(hintRes: Int, value: String, autofillHint: String) =
            EditText(this).apply {
                hint = getString(hintRes)
                setText(value)
                minHeight = 140
                textSize = 16f
                setTextColor(getColor(R.color.text_primary))
                setHintTextColor(getColor(R.color.text_secondary))
                setBackgroundResource(R.drawable.input_bg)
                setPadding(36, 0, 36, 0)
                setAutofillHints(autofillHint)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            }
        val first = field(
            R.string.hint_first_name, parts.firstOrNull().orEmpty(),
            "givenName",
        )
        val last = field(
            R.string.hint_last_name, parts.drop(1).joinToString(" "),
            "familyName",
        )
        container.addView(label(R.string.label_first_name))
        container.addView(first)
        container.addView(label(R.string.label_last_name))
        container.addView(last)
        event("screen", "owner name dialog shown")
        val dialog = AlertDialog.Builder(this, R.style.Theme_LibreBridge_Dialog)
            .setTitle(R.string.name_dialog_title)
            .setMessage(R.string.name_dialog_body)
            .setView(container)
            .setPositiveButton(R.string.btn_name_save, null)
            .setNegativeButton(R.string.btn_cancel) { _, _ ->
                event("ui", "tap owner name cancel nothing stored")
            }
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val firstName = first.text.toString().trim()
            val lastName = last.text.toString().trim()
            if (firstName.isEmpty() || lastName.isEmpty()) {
                event("ui", "owner name save blocked empty part")
                return@setOnClickListener // keep dialog open
            }
            PatientGate.setOwnerName(this, firstName, lastName)
            event(
                "ui",
                "owner name saved hash-only masked=" +
                    Anonymize.maskName("$firstName $lastName"),
            )
            dialog.dismiss()
            refreshStatus()
        }
    }

    /** Bottom tab bar: exactly one tab container visible at a time. */
    private fun setupTabs() {
        // Tab order (Bill 2026-12-20): Health Connect first
        // (default), LibreLinkUp second, Optional third.
        val tabs = listOf(
            R.id.tab_btn_health to R.id.tab_health,
            R.id.tab_btn_connect to R.id.tab_connect,
            R.id.tab_btn_optional to R.id.tab_optional,
        )
        fun select(selectedButton: Int) {
            for ((buttonId, containerId) in tabs) {
                val button = findViewById<Button>(buttonId)
                val selected = buttonId == selectedButton
                findViewById<View>(containerId).visibility =
                    if (selected) View.VISIBLE else View.GONE
                button.setBackgroundResource(
                    if (selected) R.drawable.tab_selected else R.drawable.tab_unselected,
                )
                button.setTextColor(
                    getColor(if (selected) R.color.card else R.color.text_secondary),
                )
            }
        }
        val tabNames = mapOf(
            R.id.tab_btn_connect to "librelinkup",
            R.id.tab_btn_health to "health-connect",
            R.id.tab_btn_optional to "optional",
        )
        for ((buttonId, _) in tabs) {
            findViewById<Button>(buttonId).setOnClickListener {
                event("screen", "tab ${tabNames[buttonId]}")
                select(buttonId)
                // Numbers must be current on tab return (v0.4.12):
                // onResume already refreshed, tab switch did not.
                refreshStatus()
            }
        }
        select(R.id.tab_btn_health)
    }

    private data class ConnectOutcome(
        val count: Int, val connections: Int, val state: String,
        val lines: List<String>,
    )

    private fun connect(email: String, password: String) {
        val status = findViewById<TextView>(R.id.connect_status) ?: return
        event("ui", "tap connect endpoint=api-ca")
        if (email.isEmpty() || password.isEmpty()) {
            event("connect", "failed empty email or password")
            status.text = getString(R.string.connect_failed, "empty")
            return
        }
        status.text = getString(R.string.connect_working)
        lifecycleScope.launch {
            // Credentials are saved only after sign-in is verified
            // (including the 0-connections waiting state), so the
            // status line never claims a connection that failed.
            // The password itself is never saved.
            val result = runCatching {
                store.clearSession()
                withContext(Dispatchers.IO) {
                    // Every shared patient gated separately (v0.4.8):
                    // only the owner-name match writes, others are
                    // statistics-only with values discarded.
                    val graphs = LibreLinkUpClient(store).fetchAll(
                        email, password,
                        pausedHashes = PatientGate.pausedHashes(this@MainActivity),
                    )
                    var written = 0
                    var fetched = 0
                    var anyWritten = false
                    var anyHeld = false
                    var hcBlocked = false
                    val lines = mutableListOf<String>()
                    for (graph in graphs) {
                        val points = GlucosePipeline.parseAndMap(
                            graph.payload, GlucosePipeline.Origin.LIBRE, Instant.now(),
                        )
                        fetched += points.size
                        ImportStats.record(
                            this@MainActivity, ImportStats.Source.LIBRELINKUP,
                            points, patientKey = graph.patient.nameHash.take(8),
                        )
                        val confirmed = PatientGate.isConfirmed(
                            this@MainActivity, graph.patient.nameHash,
                        )
                        when {
                            DevMode.realWritesHeld(this@MainActivity) || !confirmed -> {
                                anyHeld = true
                                lines += getString(
                                    R.string.patient_line_stats_only,
                                    graph.patient.maskedName, points.size,
                                )
                            }
                            effectiveWritePermission() -> {
                                val n = writer.write(points)
                                written += n
                                anyWritten = true
                                lines += getString(
                                    R.string.patient_line_written,
                                    graph.patient.maskedName, n,
                                )
                            }
                            else -> {
                                hcBlocked = true
                                lines += getString(
                                    R.string.patient_line_stats_only,
                                    graph.patient.maskedName, points.size,
                                )
                            }
                        }
                    }
                    val state = when {
                        hcBlocked && !anyWritten -> "health-connect"
                        anyWritten -> "written"
                        DevMode.realWritesHeld(this@MainActivity) -> "mock-mode"
                        anyHeld -> "patient-unconfirmed"
                        else -> "written"
                    }
                    ConnectOutcome(
                        if (anyWritten) written else fetched,
                        store.session()?.connectionCount ?: graphs.size,
                        state, lines,
                    )
                }
            }
            result.onSuccess { outcome ->
                val (count, connections, state, lines) = outcome
                event(
                    "connect",
                    "ok conn=$connections records=$count state=$state endpoint=api-ca",
                )
                store.saveCredentials(email, null)
                PollWorker.schedule(this@MainActivity, PollStatus.frequency(this@MainActivity))
                PollStatus.record(
                    this@MainActivity, ok = state == "written", count = count,
                    error = if (state == "written") null else state,
                    connections = connections,
                )
                status.text = when (state) {
                    "written" -> getString(R.string.connect_ok, count, connections)
                    "patient-unconfirmed" -> patientPausedText()
                    "mock-mode" -> getString(R.string.mock_mode_paused, count)
                    else -> getString(R.string.connect_ok_no_hc, count, connections)
                } + if (connections > 1) "\n" + lines.joinToString("\n") else ""
                if (state == "patient-unconfirmed") showPatientGateDialog(null)
            }.onFailure { e ->
                if (e is LibreLinkUpClient.NoConnectionsException) {
                    event("connect", "signed-in no-follower conn=0 endpoint=api-ca")
                    // Login verified, nobody sharing yet: a waiting
                    // state, not a failure. Scheduled polls re-check
                    // connections with the cached token.
                    store.saveCredentials(email, null)
                    PollWorker.schedule(
                        this@MainActivity, PollStatus.frequency(this@MainActivity),
                    )
                    PollStatus.record(
                        this@MainActivity, ok = false, count = 0,
                        error = "no-follower", connections = 0,
                    )
                    status.text = getString(
                        R.string.connect_no_follower,
                        PollStatus.frequency(this@MainActivity),
                    )
                } else {
                    // Error text carries no credentials or response bodies.
                    val code = when (e) {
                        is LibreLinkUpClient.ApiException -> "HTTP ${e.httpCode}"
                        is LibreLinkUpClient.AuthException -> e.code
                        else -> e.javaClass.simpleName
                    }
                    event("connect", "failed $code endpoint=api-ca")
                    PollStatus.record(
                        this@MainActivity, ok = false, count = 0, error = code,
                    )
                    status.text = getString(R.string.connect_failed, code)
                }
            }
            refreshStatus(keepConnectText = true)
        }
    }



    // --- patient-identity gate (v0.4.5) ---------------------------------

    /** Shared patients whose name hash is not the confirmed owner. */
    private fun unmatchedPatients(): List<CredentialStore.PatientRef> {
        val session = store.session() ?: return emptyList()
        val patients = session.patients.ifEmpty {
            if (session.patientMaskedName.isEmpty()) {
                emptyList()
            } else {
                listOf(
                    CredentialStore.PatientRef(
                        session.patientMaskedName, session.patientNameHash,
                    ),
                )
            }
        }
        return patients.filter { !PatientGate.isConfirmed(this, it.nameHash) }
    }

    private fun patientPausedText(): String = getString(
        R.string.patient_paused,
        unmatchedPatients().joinToString(", ") { it.maskedName.ifEmpty { "?" } }
            .ifEmpty { "?" },
    )

    /**
     * Asks the user to confirm a shared connection is this phone
     * owner's own data, showing only the masked name. Shown only
     * when NO shared patient matches the owner name (v0.4.8): if
     * one matches, the others stay statistics-only without a
     * prompt to switch owner. Declining keeps everything paused.
     */
    private fun showPatientGateDialog(points: List<GlucosePipeline.MappedPoint>?) {
        val patient = unmatchedPatients().firstOrNull() ?: return
        val nameHash = patient.nameHash.takeIf { it.isNotEmpty() } ?: return
        val masked = patient.maskedName.ifEmpty { "?" }
        event("screen", "patient gate shown $masked")
        AlertDialog.Builder(this, R.style.Theme_LibreBridge_Dialog)
            .setTitle(R.string.patient_gate_title)
            .setMessage(getString(R.string.patient_gate_body, masked))
            .setPositiveButton(R.string.btn_patient_confirm) { _, _ ->
                event("ui", "tap patient confirm $masked")
                PatientGate.setOwnerNameHash(this, nameHash, masked)
                lifecycleScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val graphs = LibreLinkUpClient(store).fetchAll(
                                pausedHashes = PatientGate.pausedHashes(this@MainActivity),
                            )
                            var written = 0
                            for (graph in graphs) {
                                val pts = GlucosePipeline.parseAndMap(
                                    graph.payload, GlucosePipeline.Origin.LIBRE,
                                    Instant.now(),
                                )
                                ImportStats.record(
                                    this@MainActivity,
                                    ImportStats.Source.LIBRELINKUP, pts,
                                    patientKey = graph.patient.nameHash.take(8),
                                )
                                if (graph.patient.nameHash == nameHash &&
                                    effectiveWritePermission()
                                ) {
                                    written += writer.write(pts)
                                }
                            }
                            written
                        }
                    }.onSuccess { written ->
                        event("connect", "patient confirmed written=$written")
                        PollStatus.record(
                            this@MainActivity, ok = true, count = written,
                            error = null,
                            connections = store.session()?.connectionCount ?: -1,
                        )
                        refreshStatus()
                    }.onFailure { e ->
                        event("connect", "patient confirm write failed ${e.javaClass.simpleName}")
                        refreshStatus()
                    }
                }
            }
            .setNegativeButton(R.string.btn_patient_decline) { _, _ ->
                event("ui", "tap patient decline $masked not-confirmed nothing-written stats-only")
                refreshStatus()
            }
            .show()
    }

    // --- LibreView CSV import (v0.4.5) ----------------------------------

    private fun csvDate(epochSecond: Long): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(Locale.getDefault())
            .format(Instant.ofEpochSecond(epochSecond).atZone(ZoneId.systemDefault()))

    /** Coverage stats lines for the Health Connect tab sections. */
    private fun refreshImportStats() {
        val csvView = findViewById<TextView>(R.id.csv_stats) ?: return
        val lluBox = findViewById<LinearLayout>(R.id.llu_patients) ?: return
        fun line(stats: ImportStats.Stats, noneRes: Int, res: Int): String =
            if (stats.isEmpty) {
                getString(noneRes)
            } else {
                getString(
                    res,
                    csvDate(stats.firstEpoch!!), csvDate(stats.lastEpoch!!),
                    stats.recordCount.toInt(), csvDate(stats.lastImportEpoch),
                )
            }
        csvView.text = line(
            ImportStats.read(this, ImportStats.Source.CSV),
            R.string.csv_stats_none, R.string.csv_stats,
        )
        // Per-patient rows with polling toggle (v0.4.12): each
        // shared patient shows coverage + state and a switch;
        // off = paused (listed, graph not fetched). Rebuilt on
        // every refreshStatus (onResume + tab return).
        lluBox.removeAllViews()
        val patients = store.session()?.patients.orEmpty()
        if (patients.isEmpty()) {
            lluBox.addView(TextView(this).apply {
                text = line(
                    ImportStats.read(this@MainActivity, ImportStats.Source.LIBRELINKUP),
                    R.string.llu_stats_none, R.string.llu_stats,
                )
                setTextAppearance(R.style.Body)
                setTextColor(getColor(R.color.text_primary))
            })
            return
        }
        for (patient in patients) {
            val enabled = PatientGate.isPollingEnabled(this, patient.nameHash)
            val stats = ImportStats.read(
                this, ImportStats.Source.LIBRELINKUP, patient.nameHash.take(8),
            )
            val state = getString(
                when {
                    !enabled -> R.string.patient_state_paused
                    PatientGate.isConfirmed(this, patient.nameHash) ->
                        R.string.patient_state_written
                    else -> R.string.patient_state_stats_only
                },
            )
            lluBox.addView(TextView(this).apply {
                text = patient.maskedName + " (" + state + "): " +
                    line(stats, R.string.llu_stats_none, R.string.llu_stats)
                setTextAppearance(R.style.Body)
                setTextColor(getColor(R.color.text_primary))
            })
            lluBox.addView(Switch(this).apply {
                text = getString(R.string.patient_poll_toggle)
                setTextColor(getColor(R.color.text_primary))
                isChecked = enabled
                setOnCheckedChangeListener { _, checked ->
                    PatientGate.setPollingEnabled(
                        this@MainActivity, patient.nameHash, checked,
                    )
                    event(
                        "ui",
                        "patient polling ${if (checked) "on" else "off"} " +
                            "${patient.maskedName}#${patient.nameHash.take(8)}",
                    )
                    refreshStatus()
                }
            })
        }
    }

    /**
     * Reads the picked file (size-capped, memory only — never kept),
     * parses it, and shows a preview before anything is written.
     * The export's name/serial fields are never read (see
     * LibreViewCsv); log events carry counts and dates only.
     */
    private fun previewCsvImport(uri: Uri) {
        val status = findViewById<TextView>(R.id.csv_status)
        lifecycleScope.launch {
            val parsed = runCatching {
                withContext(Dispatchers.IO) {
                    val text = contentResolver.openInputStream(uri)?.use { input ->
                        // Stream with a hard cap (v0.4.9): never read
                        // an unbounded file into memory before the
                        // size check (OOM on a huge pick).
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            require(out.size() + n <= CSV_MAX_BYTES) {
                                "file too large"
                            }
                            out.write(buf, 0, n)
                        }
                        out.toString(Charsets.UTF_8.name())
                    } ?: error("cannot open file")
                    LibreViewCsv.parse(text, ZoneId.systemDefault(), Instant.now())
                }
            }
            parsed.onFailure { e ->
                event("csv", "import read failed ${e.javaClass.simpleName}")
                showCsvBlockedDialog(getString(R.string.csv_corrupted))
            }.onSuccess { result ->
                event(
                    "csv",
                    "preview rows=${result.totalRows} importable=${result.importable} " +
                        "no-value=${result.skippedNoValue} invalid=${result.skippedInvalid} " +
                        "corrupted=${result.corrupted}",
                )
                if (result.corrupted) {
                    showCsvBlockedDialog(getString(R.string.csv_corrupted))
                    return@onSuccess
                }
                if (result.importable == 0) {
                    // 0 records: Import greyed, Cancel only (v0.4.6).
                    showCsvBlockedDialog(
                        getString(
                            R.string.csv_preview_none,
                            result.totalRows, result.skippedNoValue,
                            result.skippedInvalid,
                        ),
                    )
                    return@onSuccess
                }
                // Name-hash check: write only on exact owner match.
                // Mismatch (v0.4.8, Bill 2026-12-21) cannot be
                // re-confirmed into writing — statistics only /
                // cancel, Import greyed. Changing the owner name is
                // done deliberately in the name section, not here.
                val nameMatches = PatientGate.decide(
                    PatientGate.ownerNameHash(this@MainActivity),
                    result.generatedByNameHash.takeIf { it.isNotEmpty() },
                )
                val identity = when {
                    result.maskedGeneratedBy.isEmpty() -> ""
                    nameMatches ->
                        getString(R.string.csv_generated_by, result.maskedGeneratedBy) + "\n\n"
                    else ->
                        getString(R.string.csv_name_mismatch, result.maskedGeneratedBy) + "\n\n"
                }
                val message = identity + getString(
                    R.string.csv_preview,
                    result.importable,
                    csvDate(result.firstTime!!.epochSecond),
                    csvDate(result.lastTime!!.epochSecond),
                    result.skippedNoValue, result.skippedInvalid,
                )
                if (!nameMatches) {
                    ImportStats.record(
                        this@MainActivity, ImportStats.Source.CSV, result.points,
                        patientKey = result.generatedByNameHash.take(8),
                    )
                    event(
                        "csv",
                        "name-mismatch stats-only generated-by=" +
                            "${result.maskedGeneratedBy} n=${result.importable} written=0",
                    )
                }
                val dialog = AlertDialog.Builder(
                    this@MainActivity, R.style.Theme_LibreBridge_Dialog,
                )
                    .setTitle(R.string.csv_preview_title)
                    .setMessage(message)
                    .setPositiveButton(R.string.btn_csv_confirm) { _, _ ->
                        event(
                            "ui",
                            "tap csv import confirm name-match=$nameMatches " +
                                "generated-by=${result.maskedGeneratedBy} n=${result.importable}",
                        )
                        confirmCsvImport(result)
                    }
                    .setNegativeButton(R.string.btn_csv_cancel) { _, _ ->
                        event(
                            "ui",
                            "tap csv import cancel nothing-written " +
                                "would-import=${result.importable}",
                        )
                        status?.text = getString(
                            R.string.csv_cancelled_stats,
                            result.importable,
                            csvDate(result.firstTime!!.epochSecond),
                            csvDate(result.lastTime!!.epochSecond),
                            result.skippedNoValue, result.skippedInvalid,
                        )
                    }
                    .show()
                if (!nameMatches) {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                }
            }
        }
    }

    /** Corrupted / 0-record CSV: Import greyed, Cancel only. */
    private fun showCsvBlockedDialog(message: String) {
        val dialog = AlertDialog.Builder(this, R.style.Theme_LibreBridge_Dialog)
            .setTitle(R.string.csv_preview_title)
            .setMessage(message)
            .setPositiveButton(R.string.btn_csv_confirm, null)
            .setNegativeButton(R.string.btn_csv_cancel) { _, _ ->
                event("ui", "tap csv blocked cancel nothing-written")
            }
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
    }

    private fun confirmCsvImport(result: LibreViewCsv.Result) {
        // Defence in depth: never write a name-mismatched CSV even
        // if a future UI path reaches here (v0.4.8).
        if (!PatientGate.decide(
                PatientGate.ownerNameHash(this),
                result.generatedByNameHash.takeIf { it.isNotEmpty() },
            )
        ) {
            event("csv", "import refused name-mismatch written=0")
            return
        }
        val status = findViewById<TextView>(R.id.csv_status)
        lifecycleScope.launch {
            if (!effectiveWritePermission()) {
                event("csv", "import blocked no-hc-permission")
                status?.text = getString(R.string.csv_no_permission)
                return@launch
            }
            runCatching { writer.write(result.points) }
                .onSuccess { written ->
                    ImportStats.record(this@MainActivity, ImportStats.Source.CSV, result.points)
                    event("csv", "imported written=$written")
                    status?.text = getString(R.string.csv_imported, written)
                    refreshStatus()
                }
                .onFailure { e ->
                    if (e is SecurityException) setRevokePending(true)
                    event("csv", "import failed ${e.javaClass.simpleName}")
                    status?.text = getString(R.string.csv_failed, e.javaClass.simpleName)
                    refreshStatus()
                }
        }
    }

    private fun openHealthConnectSettings() {
        runCatching {
            startActivity(Intent("android.health.connect.action.HEALTH_HOME_SETTINGS"))
        }.onFailure {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null),
                ),
            )
        }
    }

    private fun refreshStatus(keepConnectText: Boolean = false) {
        val status = findViewById<TextView>(R.id.status) ?: return
        val grant = findViewById<Button>(R.id.btn_grant)
        val revoke = findViewById<Button>(R.id.btn_revoke)
        val connectStatus = findViewById<TextView>(R.id.connect_status)
        val pollStatus = findViewById<TextView>(R.id.poll_status)
        val disconnect = findViewById<Button>(R.id.btn_disconnect)

        val connected = store.credentials() != null
        disconnect?.visibility = if (connected) View.VISIBLE else View.GONE
        val sessionNow = store.session()
        val gatePendingNow = connected && sessionNow != null &&
            sessionNow.connectionCount > 0 &&
            unmatchedPatients().size == sessionNow.connectionCount
        findViewById<Button>(R.id.btn_confirm_patient)?.visibility =
            if (gatePendingNow) View.VISIBLE else View.GONE
        if (connectStatus != null && !keepConnectText) {
            // Four distinguishable states: not connected / signed in
            // waiting for an invite (0 connections) / connected to N
            // shared connection(s) / saved sign-in not yet verified.
            val session = store.session()
            connectStatus.text = when {
                gatePendingNow -> patientPausedText()
                !connected -> getString(R.string.connect_status_none)
                session == null -> getString(R.string.connect_status_unverified)
                session.connectionCount == 0 -> getString(
                    R.string.connect_no_follower, PollStatus.frequency(this),
                )
                session.connectionCount > 0 -> getString(
                    R.string.connect_status_saved,
                    session.connectionCount, PollStatus.frequency(this),
                )
                else -> getString(
                    R.string.connect_status_saved_unknown, PollStatus.frequency(this),
                )
            }
        }
        PollStatus.read(this)?.let { last ->
            val time = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .withLocale(Locale.getDefault())
                .format(Instant.ofEpochSecond(last.epochSecond).atZone(ZoneId.systemDefault()))
            pollStatus?.text = when {
                last.ok -> getString(R.string.poll_status_ok, time, last.count)
                last.error == "auth" -> getString(R.string.poll_status_auth)
                last.error == "no-follower" -> getString(
                    R.string.poll_status_no_follower, time,
                )
                last.error == "patient-unconfirmed" -> getString(
                    R.string.poll_status_patient, time,
                )
                last.error == "mock-mode" -> getString(
                    R.string.poll_status_mock, time, last.count,
                )
                last.error == "health-connect" -> getString(
                    R.string.poll_status_no_hc, time, last.count,
                )
                else -> getString(R.string.poll_status_error, time, last.error ?: "?")
            }
        }

        // Owner-name section + mock highlight (v0.4.6).
        findViewById<TextView>(R.id.name_status)?.text =
            PatientGate.ownerMaskedName(this)?.let {
                getString(R.string.name_status_set, it)
            } ?: getString(R.string.name_status_none)
        findViewById<Button>(R.id.btn_name_confirm)?.text = getString(
            if (PatientGate.ownerNameHash(this) == null) {
                R.string.btn_name_set
            } else {
                R.string.btn_name_change
            },
        )
        // Both imports greyed until owner name confirmed, with the
        // reason shown at each import (v0.4.7).
        val ownerConfirmed = PatientGate.ownerNameHash(this) != null
        findViewById<Button>(R.id.btn_import_csv)?.isEnabled =
            csvImportEnabled(ownerConfirmed)
        for (id in listOf(R.id.import_blocked_name, R.id.csv_blocked_name)) {
            findViewById<TextView>(id)?.visibility =
                if (ownerConfirmed) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.mock_banner)?.visibility =
            if (DevMode.realWritesHeld(this)) View.VISIBLE else View.GONE
        findViewById<EditText>(R.id.input_password)?.let { password ->
            findViewById<Button>(R.id.btn_connect)?.isEnabled =
                connectEnabled(
                    password.text.toString(),
                    PatientGate.ownerNameHash(this) != null,
                )
        }
        refreshImportStats()
        lifecycleScope.launch {
            val granted = effectiveWritePermission()
            val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastKnown = prefs.getString(KEY_LAST_HC_GRANTED, null)
            if (lastKnown != granted.toString()) {
                prefs.edit().putString(KEY_LAST_HC_GRANTED, granted.toString()).apply()
                if (lastKnown != null) {
                    event(
                        "permission",
                        "hc write ${if (granted) "granted" else "revoked"} detected",
                    )
                }
            }
            status.text = when {
                !writer.isAvailable -> getString(R.string.status_unavailable)
                granted -> getString(R.string.status_granted)
                else -> getString(R.string.status_not_granted)
            }
            val buttons = permissionButtons(granted, writer.isAvailable)
            grant?.isEnabled = buttons.grantEnabled
            revoke?.isEnabled = buttons.revokeEnabled
        }
    }

    // --- developer menu -------------------------------------------------

    private fun showDevMenu() {
        DevMode.markMenuOpened(this)
        event("screen", "dev menu opened mock-mode=${DevMode.mockMode(this)}")
        val view = layoutInflater.inflate(R.layout.dialog_dev, null)
        val devStatus = view.findViewById<TextView>(R.id.dev_status)
        val openHealth = view.findViewById<Button>(R.id.btn_open_health_connect)
        openHealth.setOnClickListener {
            event("ui", "dev tap open health connect")
            // One-tap verification: Health Connect data management,
            // falling back to its home screen. The status text keeps
            // the manual path (Blood glucose -> LibreBridge).
            runCatching { startActivity(writer.manageDataIntent(this)) }
                .onFailure {
                    runCatching {
                        startActivity(
                            Intent("android.health.connect.action.HEALTH_HOME_SETTINGS"),
                        )
                    }
                }
        }
        fun report(message: String, verifyInHealthConnect: Boolean = false) {
            devStatus.text = message
            openHealth.visibility =
                if (verifyInHealthConnect) View.VISIBLE else View.GONE
            log(message)
        }
        // List exactly what will be written (latest few of the 12),
        // in both units, so the mmol/L display in Health Connect is
        // recognisable as the same obviously-fake values.
        val now = Instant.now()
        val points = MockData.points(now, ZoneId.systemDefault(), Locale.getDefault())
        val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
        val preview = points.joinToString("\n") { point ->
            val time = point.time.atZone(ZoneId.systemDefault()).format(timeFormat)
            "%s  %s".format(Locale.US, time, GlucoseUnits.format(point.mgPerDl, Locale.getDefault()))
        }
        view.findViewById<TextView>(R.id.dev_mock_list).text =
            getString(R.string.dev_mock_list_title, points.size) + "\n" + preview

        val writeButton = view.findViewById<Button>(R.id.btn_import_mock)
        val deleteButton = view.findViewById<Button>(R.id.btn_delete_mock)
        // No write permission -> Write/Delete greyed, no long
        // technical explanation. Rechecked on open and after ops.
        fun refreshDevGate() {
            lifecycleScope.launch {
                val enabled = effectiveWritePermission()
                writeButton.isEnabled = enabled
                deleteButton.isEnabled = enabled
            }
        }
        fun devFailure(e: Throwable) {
            event("dev", "failed ${e.javaClass.simpleName}")
            // One line: reason + error code (exception type).
            if (e is SecurityException) setRevokePending(true)
            val hint = if (e is SecurityException) " " + getString(R.string.dev_restart_hint) else ""
            report(getString(R.string.dev_failed, "${e.javaClass.simpleName}: ${e.message}") + hint)
            refreshDevGate()
            refreshStatus()
        }
        // Toggle (v0.4.5): write mock data, or run one real
        // LibreLinkUp collection round. Persisted; mock is the
        // default so a reviewer never triggers a real sign-in.
        val mockToggle = view.findViewById<Switch>(R.id.dev_mock_toggle)
        mockToggle.isChecked = DevMode.mockMode(this)
        fun applyToggle() {
            writeButton.text = getString(
                if (mockToggle.isChecked) R.string.btn_import_mock
                else R.string.btn_write_real,
            )
        }
        applyToggle()
        mockToggle.setOnCheckedChangeListener { _, checked ->
            event("ui", "dev toggle mock-mode=$checked")
            DevMode.setMockMode(this, checked)
            applyToggle()
            refreshStatus()
        }
        writeButton.setOnClickListener {
            if (mockToggle.isChecked) {
                event("ui", "dev tap write mock")
                lifecycleScope.launch {
                    runCatching {
                        val at = Instant.now()
                        writer.write(
                            MockData.points(at, ZoneId.systemDefault(), Locale.getDefault()),
                        )
                    }.onSuccess {
                        event("dev", "mock written n=$it")
                        report(getString(R.string.dev_imported, it), verifyInHealthConnect = true)
                    }.onFailure { devFailure(it) }
                }
            } else {
                event("ui", "dev tap collect real")
                lifecycleScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val graphs = LibreLinkUpClient(store).fetchAll(
                                pausedHashes = PatientGate.pausedHashes(this@MainActivity),
                            )
                            var written = 0
                            var anyConfirmed = false
                            for (graph in graphs) {
                                val pts = GlucosePipeline.parseAndMap(
                                    graph.payload, GlucosePipeline.Origin.LIBRE,
                                    Instant.now(),
                                )
                                ImportStats.record(
                                    this@MainActivity,
                                    ImportStats.Source.LIBRELINKUP, pts,
                                    patientKey = graph.patient.nameHash.take(8),
                                )
                                if (PatientGate.isConfirmed(
                                        this@MainActivity, graph.patient.nameHash,
                                    )
                                ) {
                                    anyConfirmed = true
                                    written += writer.write(pts)
                                }
                            }
                            if (anyConfirmed) written else -2
                        }
                    }.onSuccess {
                        if (it == -2) {
                            event("dev", "real collect patient-unconfirmed stats-only written=0")
                            report(patientPausedText())
                        } else {
                            event("dev", "real collected written n=$it")
                            report(
                                getString(R.string.dev_real_written, it),
                                verifyInHealthConnect = true,
                            )
                        }
                        refreshStatus()
                    }.onFailure { e ->
                        if (e is LibreLinkUpClient.NoConnectionsException) {
                            event("dev", "real collect no-follower conn=0")
                            report(getString(R.string.dev_real_no_follower))
                        } else {
                            devFailure(e)
                        }
                    }
                }
            }
        }
        deleteButton.setOnClickListener {
            event("ui", "dev tap delete mock")
            deleteByPrefix(GlucosePipeline.Origin.MOCK.idPrefix, ::devFailure) {
                event("dev", "mock deleted")
                report(getString(R.string.dev_deleted_mock), verifyInHealthConnect = true)
            }
        }
        // Full collection log (local only; counts and error codes,
        // never credentials, tokens, or glucose values), kept until
        // manually cleared below. Bug fixed in v0.4.4: the log used
        // to be a static snapshot taken when the menu opened, so
        // rounds recorded while it was open never appeared and Copy
        // exported the stale snapshot. Now every read is fresh:
        // on open, on Refresh, every few seconds while open, and
        // again at copy time (full log, not just what is shown).
        fun eventLines(sinceEpochSecond: Long = 0): List<String> =
            logLines(EventLog.events(this, sinceEpochSecond))
        val logView = view.findViewById<TextView>(R.id.dev_log)
        fun refreshLog() {
            val lines = eventLines()
            logView.text = getString(
                R.string.dev_log_title, lines.size, minOf(lines.size, DEV_LOG_SHOWN),
            ) + "\n" + if (lines.isEmpty()) {
                getString(R.string.dev_log_empty)
            } else {
                lines.take(DEV_LOG_SHOWN).joinToString("\n")
            }
        }
        refreshLog()
        view.findViewById<Button>(R.id.btn_refresh_log).setOnClickListener {
            event("ui", "dev tap refresh log")
            refreshLog()
        }
        view.findViewById<Button>(R.id.btn_clear_log).setOnClickListener {
            PollStatus.clearLog(this)
            event("ui", "dev tap clear log cleared")
            refreshLog()
            report(getString(R.string.dev_log_cleared))
        }
        // Developer copy scopes (v0.4.14): last 7 days, or the full
        // log with a clipboard size pre-check (Binder limit ~500k
        // chars; full copy past ~1 month used to risk a
        // TransactionTooLargeException crash). Oversize points to
        // the file share in Optional instead.
        view.findViewById<Button>(R.id.btn_copy_log_7d).setOnClickListener {
            event("ui", "dev tap copy log 7d")
            lifecycleScope.launch {
                refreshLog()
                report(copyLogToClipboard(sinceHours = 24 * 7))
            }
        }
        view.findViewById<Button>(R.id.btn_copy_log).setOnClickListener {
            event("ui", "dev tap copy full log")
            lifecycleScope.launch {
                refreshLog()
                report(copyLogToClipboard(sinceHours = null))
            }
        }
        refreshDevGate()
        val dialog = AlertDialog.Builder(this, R.style.Theme_LibreBridge_Dialog)
            .setView(view).show()
        // Keep the open menu's log current as new rounds land.
        lifecycleScope.launch {
            while (dialog.isShowing) {
                kotlinx.coroutines.delay(DEV_LOG_REFRESH_MS)
                if (dialog.isShowing) refreshLog()
            }
        }
        log("developer menu opened")
    }

    /** ISO-8601 with seconds + offset (v0.4.14; was locale SHORT). */
    private fun logLines(events: List<EventLog.Event>): List<String> {
        val format = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        return events.map { entry ->
            val time = format.format(
                Instant.ofEpochSecond(entry.epochSecond)
                    .atZone(ZoneId.systemDefault()),
            )
            "$time  [${entry.category}] ${entry.detail}"
        }
    }

    private suspend fun buildLogExport(sinceHours: Int?): String {
        val session = store.session()
        val since = sinceHours?.let {
            Instant.now().epochSecond - it * 3600L
        } ?: 0L
        return LogExport.build(
            versionName = BuildConfig.VERSION_NAME,
            exportedAt = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                Instant.now().atZone(ZoneId.systemDefault()),
            ),
            maskedFollowerEmail = store.credentials()?.email
                ?.let { Anonymize.maskEmail(it) },
            maskedPatientName = session?.patients
                ?.takeIf { it.isNotEmpty() }
                ?.joinToString(", ") { it.maskedName + "#" + it.nameHash.take(8) }
                ?: session?.patientMaskedName,
            maskedPatientId = session?.patientId
                ?.takeIf { it.isNotEmpty() }
                ?.let { Anonymize.maskPatientId(it) },
            connectionCount = session?.connectionCount ?: -1,
            roundLines = logLines(EventLog.events(this, since)),
            envLines = envHeader(session) + listOf(
                "log-scope: " + (sinceHours?.let { "last ${it}h" } ?: "full"),
                "log-retention-days: ${EventLog.retentionDays(this)}",
                "log-segments: ${EventLog.segmentFiles(this).size} x 7d",
            ),
        )
    }

    /**
     * Copy with size pre-check + try/catch (v0.4.14): clipboard
     * Binder transactions fail around 500k chars; refuse oversize
     * with a pointer to file share instead of crashing.
     */
    private suspend fun copyLogToClipboard(sinceHours: Int?): String {
        val export = buildLogExport(sinceHours)
        if (export.length > CLIPBOARD_MAX_CHARS) {
            event("ui", "copy log refused oversize chars=${export.length}")
            return getString(R.string.dev_log_too_large, export.length / 1000)
        }
        return runCatching {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("LibreBridge log", export))
            getString(R.string.dev_log_copied)
        }.getOrElse { e ->
            event("ui", "copy log failed ${e.javaClass.simpleName}")
            getString(R.string.dev_log_copy_failed, e.javaClass.simpleName)
        }
    }

    /** Full log as a shareable .txt file (no clipboard limit). */
    private suspend fun shareLogFile(): String {
        val export = buildLogExport(sinceHours = null)
        return runCatching {
            val dir = File(cacheDir, "logs").apply { mkdirs() }
            val file = File(dir, "librebridge-log.txt")
            file.writeText(export)
            val uri = FileProvider.getUriForFile(
                this, "$packageName.fileprovider", file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.btn_share_log)))
            getString(R.string.log_shared)
        }.getOrElse { e ->
            event("ui", "share log failed ${e.javaClass.simpleName}")
            getString(R.string.dev_log_copy_failed, e.javaClass.simpleName)
        }
    }

    /**
     * Troubleshooting environment header for the log export
     * (v0.4.4): device/OS/locale/unit/timezone, permission and
     * restriction states, network type, frequency, consent, token
     * presence/expiry (never the token), endpoint region.
     */
    private suspend fun envHeader(session: CredentialStore.Session?): List<String> {
        val power = getSystemService(android.os.PowerManager::class.java)
        val connectivity =
            getSystemService(android.net.ConnectivityManager::class.java)
        val network = connectivity.activeNetwork
        val caps = network?.let { connectivity.getNetworkCapabilities(it) }
        val networkType = when {
            caps == null -> "none"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        val backgroundRestricted =
            connectivity.restrictBackgroundStatus ==
                android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        val locale = Locale.getDefault()
        val tokenExpiry = session?.tokenExpiresAt?.takeIf { it > 0 }?.let {
            DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()),
            )
        } ?: "unknown"
        return listOf(
            "android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
            "device: ${android.os.Build.MODEL}",
            "locale: ${locale.toLanguageTag()} unit=" +
                if (GlucoseUnits.forLocale(locale) == GlucoseUnits.Unit.MMOL_PER_L) {
                    "mmol/L"
                } else {
                    "mg/dL"
                },
            "timezone: ${ZoneId.systemDefault().id}",
            "hc-write-permission: " +
                if (effectiveWritePermission()) "granted" else "not-granted",
            "battery-unrestricted: " +
                power.isIgnoringBatteryOptimizations(packageName),
            "background-data-restricted: $backgroundRestricted",
            "network: $networkType",
            "frequency-min: ${PollStatus.frequency(this)}",
            "consent-agreed: ${hasAgreed()}",
            "endpoint: api-ca.libreview.io",
            "token: ${if (session != null) "present" else "absent"} expires=$tokenExpiry",
        )
    }

    private fun deleteByPrefix(prefix: String, onFailure: (Throwable) -> Unit, onDone: () -> Unit) {
        lifecycleScope.launch {
            runCatching {
                writer.deleteByClientIds(
                    GlucosePipeline.deleteIds(prefix, Instant.now().epochSecond),
                )
            }.onSuccess { onDone() }
                .onFailure { onFailure(it) }
        }
    }

    // Logcat gets the same anonymisation as the exported log.
    private fun log(message: String) = Log.i(TAG, Anonymize.redact(message))

    data class PermissionButtons(val grantEnabled: Boolean, val revokeEnabled: Boolean)

    companion object {
        /** Granted -> Grant greyed, Remove lit; and vice versa. */
        /** Stale-revoke marker overrides a stale granted list. */
        fun effectiveGranted(granted: Boolean, revokePending: Boolean): Boolean =
            granted && !revokePending

        /**
         * Connect needs a password (empty greys it, v0.4.6) and a
         * confirmed owner name (v0.4.7): until the owner name hash
         * is set, both imports (LibreLinkUp collection and CSV)
         * are greyed - nothing may be imported before the phone
         * owner is confirmed.
         */
        fun connectEnabled(password: String, ownerConfirmed: Boolean): Boolean =
            password.isNotEmpty() && ownerConfirmed

        /** CSV import greyed until owner name confirmed (v0.4.7). */
        fun csvImportEnabled(ownerConfirmed: Boolean): Boolean = ownerConfirmed

        fun permissionButtons(granted: Boolean, available: Boolean): PermissionButtons =
            PermissionButtons(
                grantEnabled = available && !granted,
                revokeEnabled = available && granted,
            )

        private const val TAG = "LibreBridge"
        private const val PREFS = "librebridge"
        private const val KEY_AGREED = "pathway_agreed"
        private const val KEY_REVOKE_PENDING = "hc_revoke_pending" // v0.3.3 legacy, cleared on use
        private const val KEY_LAST_HC_GRANTED = "last_hc_granted"
        @Volatile private var revokePendingProcess = false
        @Volatile private var namePromptShownProcess = false
        private const val DEV_MENU_TAPS = 7
        private const val DEV_LOG_SHOWN = 100 // display cap
        private const val CLIPBOARD_MAX_CHARS = 200_000 // Binder-safe pre-check
        private const val DEV_LOG_REFRESH_MS = 5_000L
        private const val CSV_MAX_BYTES = 20 * 1024 * 1024
        private const val OFFICIAL_LINK =
            "https://www.freestyle.abbott/en-ca/support/what-is-the-librelinkup-app.html"
        // GitHub Pages (docs/ on main). Repo name is lowercase
        // "librebridge"; Pages paths are case-sensitive, so the
        // lowercase URL is canonical (both cases 404 until Pages
        // is enabled — live-tested 2026-12-21).
        private const val PRIVACY_LINK =
            "https://meokey.github.io/librebridge/privacy-policy.html"
        private const val OFFICIAL_LINK_2 =
            "https://www.freestyle.abbott/en-ca/support/how-does-the-librelinkup-app-work.html"
    }
}
