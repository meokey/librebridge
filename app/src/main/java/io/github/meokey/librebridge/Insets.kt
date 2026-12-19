package io.github.meokey.librebridge

import android.app.Activity
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Edge-to-edge for plain Views (targetSdk 37 draws behind the system
 * bars by default): opt out of decor fitting and pad the root view by
 * the system-bar insets on top of its designed padding, so content is
 * never under the status bar or the navigation buttons. This is the
 * Views equivalent of the Compose skill's safeDrawingPadding.
 */
fun Activity.applySystemBarInsets(root: View) {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val baseLeft = root.paddingLeft
    val baseTop = root.paddingTop
    val baseRight = root.paddingRight
    val baseBottom = root.paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
        // System bars plus keyboard, so form fields are never covered.
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime(),
        )
        view.setPadding(
            baseLeft + bars.left,
            baseTop + bars.top,
            baseRight + bars.right,
            baseBottom + bars.bottom,
        )
        insets
    }
    ViewCompat.requestApplyInsets(root)
}
