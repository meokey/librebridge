package io.github.meokey.librebridge

import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

/**
 * Minimal single-screen UI (plain Views, no Compose: three buttons and a
 * status line do not justify a UI framework). All strings that matter for
 * the test are shown on screen and mirrored to logcat under tag LibreBridge.
 */
class MainActivity : ComponentActivity() {

    private lateinit var writer: HealthConnectWriter
    private lateinit var statusView: TextView

    private val requestPermission =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            log("permission result: $granted")
            refreshStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        writer = HealthConnectWriter(this)

        statusView = TextView(this).apply {
            text = getString(R.string.status_checking)
            textSize = 16f
            setPadding(48, 48, 48, 48)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(statusView)
            addView(button(R.string.btn_grant) {
                requestPermission.launch(setOf(HealthConnectWriter.WRITE_PERMISSION))
            })
            addView(button(R.string.btn_write_synthetic) { writeSynthetic() })
            addView(button(R.string.btn_delete) { deleteMine() })
        }
        setContentView(ScrollView(this).apply { addView(layout) })
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun button(textRes: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = getString(textRes)
            setOnClickListener { onClick() }
        }

    private fun refreshStatus() {
        lifecycleScope.launch {
            val text = when {
                !writer.isAvailable -> "Health Connect: NOT available on this device"
                writer.hasWritePermission() ->
                    "Health Connect: available\nWrite permission: GRANTED"
                else -> "Health Connect: available\nWrite permission: not granted yet"
            }
            statusView.text = text
            log(text.replace("\n", " | "))
        }
    }

    private fun writeSynthetic() {
        lifecycleScope.launch {
            runCatching {
                val points = SyntheticData.syntheticLast3Hours(Instant.now(), ZoneId.systemDefault())
                val written = writer.write(points)
                "Wrote $written synthetic records " +
                    "(${points.first().time} .. ${points.last().time})"
            }.onSuccess { show(it) }.onFailure { show("Write failed: ${it.message}") }
        }
    }

    private fun deleteMine() {
        lifecycleScope.launch {
            runCatching {
                writer.deleteAllSynthetic(Instant.now().epochSecond)
                "Delete done: all synthetic records from this app removed"
            }.onSuccess { show(it) }.onFailure { show("Delete failed: ${it.message}") }
        }
    }

    private fun show(message: String) {
        statusView.text = message
        log(message)
    }

    private fun log(message: String) = Log.i(TAG, message)

    companion object {
        private const val TAG = "LibreBridge"
    }
}
