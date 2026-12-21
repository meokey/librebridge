package io.github.meokey.librebridge

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

/** Privacy policy / permissions rationale shown by Health Connect. */
class PermissionsRationaleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this).apply {
            text = getString(R.string.privacy_title) + "\n\n" + getString(R.string.privacy_body)
            textSize = 16f
            // Explicit colours, never inherited (v0.4.7 audit).
            setTextColor(getColor(R.color.text_primary))
            setPadding(48, 48, 48, 48)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            addView(text)
        }
        setContentView(scroll)
        applySystemBarInsets(scroll)
    }
}
