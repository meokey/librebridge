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
            setPadding(48, 48, 48, 48)
        }
        val scroll = ScrollView(this).apply { addView(text) }
        setContentView(scroll)
        applySystemBarInsets(scroll)
    }
}
