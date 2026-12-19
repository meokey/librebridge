package io.github.meokey.librebridge

import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionButtonsTest {
    @Test fun grantedGreysGrantAndLightsRemove() {
        assertEquals(
            MainActivity.PermissionButtons(grantEnabled = false, revokeEnabled = true),
            MainActivity.permissionButtons(granted = true, available = true),
        )
    }
    @Test fun notGrantedLightsGrantAndGreysRemove() {
        assertEquals(
            MainActivity.PermissionButtons(grantEnabled = true, revokeEnabled = false),
            MainActivity.permissionButtons(granted = false, available = true),
        )
    }
    @Test fun unavailableGreysBoth() {
        assertEquals(
            MainActivity.PermissionButtons(grantEnabled = false, revokeEnabled = false),
            MainActivity.permissionButtons(granted = false, available = false),
        )
    }
}
