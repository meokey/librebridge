package io.github.meokey.librebridge

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

/**
 * Single-activity plain-Views UI (no Compose: a status card, two buttons
 * and an explanation screen do not justify a UI framework).
 *
 * First run shows the data-pathway explanation and requires explicit
 * agreement before any function is reachable; the agreement is persisted
 * and the explanation stays re-readable from the main screen. Tapping
 * the version label 7 times opens the developer menu (mock import for
 * review/testing without a LibreLinkUp account).
 */
class MainActivity : ComponentActivity() {

    private lateinit var writer: HealthConnectWriter
    private var versionTaps = 0

    private val requestPermission =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            log("permission result: $granted")
            refreshStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        writer = HealthConnectWriter(this)
        if (hasAgreed()) showMain() else showConsent(firstRun = true)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    // --- consent gate ---------------------------------------------------

    private fun hasAgreed(): Boolean =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AGREED, false)

    private fun showConsent(firstRun: Boolean) {
        setContentView(R.layout.view_consent)
        applySystemBarInsets(findViewById(R.id.root))
        findViewById<TextView>(R.id.consent_body).text = getString(R.string.consent_body)
        // External browser via Intent; needs no INTERNET permission.
        findViewById<TextView>(R.id.consent_link).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_LINK)))
        }
        findViewById<TextView>(R.id.consent_link2).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_LINK_2)))
        }
        val agree = findViewById<Button>(R.id.btn_agree)
        val decline = findViewById<Button>(R.id.btn_decline)
        if (firstRun) {
            agree.setOnClickListener {
                getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_AGREED, true).apply()
                log("pathway explanation agreed")
                showMain()
            }
            decline.setOnClickListener { finish() }
        } else {
            // Re-reading from the main screen: both buttons just go back.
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
        findViewById<Button>(R.id.btn_grant).setOnClickListener {
            requestPermission.launch(setOf(HealthConnectWriter.WRITE_PERMISSION))
        }
        findViewById<Button>(R.id.btn_about).setOnClickListener { showConsent(firstRun = false) }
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

    private fun refreshStatus() {
        val status = findViewById<TextView>(R.id.status) ?: return
        lifecycleScope.launch {
            status.text = when {
                !writer.isAvailable -> getString(R.string.status_unavailable)
                writer.hasWritePermission() -> getString(R.string.status_granted)
                else -> getString(R.string.status_not_granted)
            }
        }
    }

    // --- developer menu -------------------------------------------------

    private fun showDevMenu() {
        val view = layoutInflater.inflate(R.layout.dialog_dev, null)
        val devStatus = view.findViewById<TextView>(R.id.dev_status)
        fun report(message: String) {
            devStatus.text = message
            log(message)
        }
        view.findViewById<Button>(R.id.btn_import_mock).setOnClickListener {
            lifecycleScope.launch {
                if (!writer.hasWritePermission()) {
                    report(getString(R.string.dev_need_permission))
                    return@launch
                }
                runCatching {
                    val now = Instant.now()
                    val payload = MockData.buildPayload(now, ZoneId.systemDefault())
                    val points = GlucosePipeline.parseAndMap(
                        payload, GlucosePipeline.Origin.MOCK, now,
                    )
                    writer.write(points)
                }.onSuccess { report(getString(R.string.dev_imported, it)) }
                    .onFailure { report(getString(R.string.dev_failed, it.message)) }
            }
        }
        view.findViewById<Button>(R.id.btn_delete_mock).setOnClickListener {
            deleteByPrefix(GlucosePipeline.Origin.MOCK.idPrefix) {
                report(getString(R.string.dev_deleted_mock))
            }
        }
        view.findViewById<Button>(R.id.btn_delete_legacy).setOnClickListener {
            // v0.1 synthetic records used the "synthetic" prefix.
            deleteByPrefix(LEGACY_SYNTHETIC_PREFIX) {
                report(getString(R.string.dev_deleted_legacy))
            }
        }
        AlertDialog.Builder(this).setView(view).show()
        log("developer menu opened")
    }

    private fun deleteByPrefix(prefix: String, onDone: () -> Unit) {
        lifecycleScope.launch {
            runCatching {
                writer.deleteByClientIds(
                    GlucosePipeline.deleteIds(prefix, Instant.now().epochSecond),
                )
            }.onSuccess { onDone() }
                .onFailure { log("delete $prefix failed: ${it.message}") }
        }
    }

    private fun log(message: String) = Log.i(TAG, message)

    companion object {
        private const val TAG = "LibreBridge"
        private const val PREFS = "librebridge"
        private const val KEY_AGREED = "pathway_agreed"
        private const val DEV_MENU_TAPS = 7
        private const val LEGACY_SYNTHETIC_PREFIX = "synthetic"
        private const val OFFICIAL_LINK =
            "https://www.freestyle.abbott/en-ca/support/what-is-the-librelinkup-app.html"
        private const val OFFICIAL_LINK_2 =
            "https://www.freestyle.abbott/en-ca/support/how-does-the-librelinkup-app-work.html"
    }
}
