package io.github.meokey.librebridge

import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Most-direct system settings entry per optional permission.
 *
 * Battery: ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS (one-tap dialog)
 * needs the REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission, which
 * Google Play restricts to apps whose core function breaks under Doze.
 * LibreBridge collection is delayed by Doze, not broken, so we do not
 * declare it; ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS (the list,
 * no permission needed) is the policy-safe entry.
 *
 * Background data / unrestricted mobile data: the official
 * ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS with a package
 * URI opens this app's data-usage page directly, where both toggles
 * live.
 */
object SettingsIntents {

    enum class OptionalSetting { BATTERY, BACKGROUND_DATA, MOBILE_DATA }

    /** Pure spec so intent construction is unit-testable off-device. */
    data class Spec(val action: String, val dataUri: String?)

    fun spec(setting: OptionalSetting, packageName: String): Spec = when (setting) {
        OptionalSetting.BATTERY ->
            Spec(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, null)
        OptionalSetting.BACKGROUND_DATA, OptionalSetting.MOBILE_DATA ->
            Spec(
                Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS,
                "package:$packageName",
            )
    }

    fun intent(setting: OptionalSetting, packageName: String): Intent {
        val spec = spec(setting, packageName)
        return Intent(spec.action).apply {
            spec.dataUri?.let { data = Uri.parse(it) }
        }
    }

    /** Fallback when a device has no activity for the direct entry. */
    fun appInfoIntent(packageName: String): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", packageName, null),
    )
}
