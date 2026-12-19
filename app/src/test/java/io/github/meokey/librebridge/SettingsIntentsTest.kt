package io.github.meokey.librebridge

import android.provider.Settings
import io.github.meokey.librebridge.SettingsIntents.OptionalSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsIntentsTest {
    private val pkg = "io.github.meokey.librebridge"

    @Test fun batteryUsesPolicySafeListNotRestrictedDialog() {
        val spec = SettingsIntents.spec(OptionalSetting.BATTERY, pkg)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, spec.action)
        assertNull(spec.dataUri)
    }

    @Test fun backgroundDataOpensAppDataPageDirectly() {
        val spec = SettingsIntents.spec(OptionalSetting.BACKGROUND_DATA, pkg)
        assertEquals(
            Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, spec.action,
        )
        assertEquals("package:$pkg", spec.dataUri)
    }

    @Test fun mobileDataOpensSameAppDataPageDirectly() {
        val spec = SettingsIntents.spec(OptionalSetting.MOBILE_DATA, pkg)
        assertEquals(
            Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, spec.action,
        )
        assertEquals("package:$pkg", spec.dataUri)
    }
}
