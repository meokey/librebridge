package io.github.meokey.librebridge

import android.content.Context

/**
 * Developer mock mode (v0.4.5, Bill 2026-12-21): while the dev
 * toggle is on mock, real readings are never written to Health
 * Connect — even for a confirmed patient. They may be pulled for
 * statistics only, then discarded (same semantics as declining
 * the patient confirmation). Only mock data is written, and UI/log
 * say so, so a test session cannot be misread as real collection.
 *
 * Mock mode only takes effect once the developer menu has been
 * opened: a normal user who never opens it collects real data as
 * usual. The toggle defaults to mock inside the menu.
 */
object DevMode {

    private const val PREFS = "librebridge"
    private const val KEY_MENU_OPENED = "dev_menu_opened"
    private const val KEY_MOCK_MODE = "dev_mock_mode"

    fun markMenuOpened(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_MENU_OPENED, true).apply()
    }

    fun mockMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_MOCK_MODE, true)

    fun setMockMode(context: Context, mock: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_MOCK_MODE, mock).apply()
    }

    /** True when real writes must be held to stats-only. */
    fun realWritesHeld(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_MENU_OPENED, false) &&
            prefs.getBoolean(KEY_MOCK_MODE, true)
    }
}
