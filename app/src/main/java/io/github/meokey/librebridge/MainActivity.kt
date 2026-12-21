package io.github.meokey.librebridge

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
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

        findViewById<Button>(R.id.btn_connect).setOnClickListener {
connect(email.text.toString().trim(), password.text.toString())
        }
        findViewById<Button>(R.id.btn_disconnect).setOnClickListener {
            event("ui", "tap disconnect credentials cleared log kept")
            store.clearCredentials()
            PollStatus.clear(this)
            findViewById<TextView>(R.id.poll_status)?.text = ""
            PollWorker.cancel(this)
            password.text.clear()
            refreshStatus()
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
            }
        }
        select(R.id.tab_btn_health)
    }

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
                    val payload = LibreLinkUpClient(store).fetchGraph(email, password)
                    val points = GlucosePipeline.parseAndMap(
                        payload, GlucosePipeline.Origin.LIBRE, Instant.now(),
                    )
                    val connections = store.session()?.connectionCount ?: -1
                    if (effectiveWritePermission()) {
                        Triple(writer.write(points), connections, true)
                    } else {
                        Triple(points.size, connections, false)
                    }
                }
            }
            result.onSuccess { (count, connections, written) ->
                event(
                    "connect",
                    "ok conn=$connections records=$count written=$written endpoint=api-ca",
                )
                store.saveCredentials(email, null)
                PollWorker.schedule(this@MainActivity, PollStatus.frequency(this@MainActivity))
                PollStatus.record(
                    this@MainActivity, ok = written, count = count,
                    error = if (written) null else "health-connect",
                    connections = connections,
                )
                status.text = if (written) {
                    getString(R.string.connect_ok, count, connections)
                } else {
                    getString(R.string.connect_ok_no_hc, count, connections)
                }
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
                    val code = (e as? LibreLinkUpClient.ApiException)
                        ?.let { "HTTP ${it.httpCode}" } ?: e.javaClass.simpleName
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
        if (connectStatus != null && !keepConnectText) {
            // Four distinguishable states: not connected / signed in
            // waiting for an invite (0 connections) / connected to N
            // shared connection(s) / saved sign-in not yet verified.
            val session = store.session()
            connectStatus.text = when {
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
                last.error == "health-connect" -> getString(
                    R.string.poll_status_no_hc, time, last.count,
                )
                else -> getString(R.string.poll_status_error, time, last.error ?: "?")
            }
        }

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
        event("screen", "dev menu opened")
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
        val points = GlucosePipeline.parseAndMap(
            MockData.buildPayload(now, ZoneId.systemDefault(), Locale.getDefault()),
            GlucosePipeline.Origin.MOCK, now,
        )
        val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
        val preview = points.takeLast(DEV_PREVIEW_COUNT).joinToString("\n") { point ->
            val time = point.time.atZone(ZoneId.systemDefault()).format(timeFormat)
            "%s  %s".format(Locale.US, time, GlucoseUnits.format(point.mgPerDl, Locale.getDefault()))
        }
        view.findViewById<TextView>(R.id.dev_mock_list).text =
            getString(R.string.dev_mock_list_title, DEV_PREVIEW_COUNT) + "\n" + preview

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
        writeButton.setOnClickListener {
            event("ui", "dev tap write mock")
            lifecycleScope.launch {
                runCatching {
                    val at = Instant.now()
                    val payload = MockData.buildPayload(at, ZoneId.systemDefault(), Locale.getDefault())
                    val mockPoints = GlucosePipeline.parseAndMap(
                        payload, GlucosePipeline.Origin.MOCK, at,
                    )
                    writer.write(mockPoints)
                }.onSuccess {
                    event("dev", "mock written n=$it")
                    report(getString(R.string.dev_imported, it), verifyInHealthConnect = true)
                }
                    .onFailure { devFailure(it) }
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
        val logFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withLocale(Locale.getDefault())
        fun roundLines(): List<String> {
            val rounds = PollStatus.history(this).map { entry ->
            val time = logFormat.format(
                Instant.ofEpochSecond(entry.epochSecond)
                    .atZone(ZoneId.systemDefault()),
            )
            val outcome = if (entry.ok) "ok" else (entry.error ?: "error")
            val connections = if (entry.connections >= 0) {
                " conn=${entry.connections}"
            } else {
                ""
            }
                entry.epochSecond to "$time  [round] $outcome  n=${entry.count}$connections"
            }
            val events = EventLog.events(this).map { entry ->
                val time = logFormat.format(
                    Instant.ofEpochSecond(entry.epochSecond)
                        .atZone(ZoneId.systemDefault()),
                )
                entry.epochSecond to "$time  [${entry.category}] ${entry.detail}"
            }
            return (rounds + events).sortedByDescending { it.first }.map { it.second }
        }
        val logView = view.findViewById<TextView>(R.id.dev_log)
        fun refreshLog() {
            val lines = roundLines()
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
        // One-tap copy of the FULL log for bug reports, read fresh at
        // copy time. Identifiers are anonymised (name B*** C***,
        // patient id hash tag, masked email); glucose values are
        // never in the log (counts only).
        view.findViewById<Button>(R.id.btn_copy_log).setOnClickListener {
            event("ui", "dev tap copy full log")
            lifecycleScope.launch {
                refreshLog()
                val session = store.session()
                val export = LogExport.build(
                    versionName = BuildConfig.VERSION_NAME,
                    exportedAt = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
                        Instant.now().atZone(ZoneId.systemDefault()),
                    ),
                    maskedFollowerEmail = store.credentials()?.email
                        ?.let { Anonymize.maskEmail(it) },
                    maskedPatientName = session?.patientMaskedName,
                    maskedPatientId = session?.patientId
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { Anonymize.maskPatientId(it) },
                    connectionCount = session?.connectionCount ?: -1,
                    roundLines = roundLines(),
                    envLines = envHeader(session),
                )
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("LibreBridge log", export))
                report(getString(R.string.dev_log_copied))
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
        private const val DEV_MENU_TAPS = 7
        private const val DEV_PREVIEW_COUNT = 4
        private const val DEV_LOG_SHOWN = 100 // display cap; copy is full
        private const val DEV_LOG_REFRESH_MS = 5_000L
        private const val OFFICIAL_LINK =
            "https://www.freestyle.abbott/en-ca/support/what-is-the-librelinkup-app.html"
        private const val OFFICIAL_LINK_2 =
            "https://www.freestyle.abbott/en-ca/support/how-does-the-librelinkup-app-work.html"
    }
}
