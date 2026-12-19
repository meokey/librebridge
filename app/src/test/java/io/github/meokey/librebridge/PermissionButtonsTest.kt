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
    @Test fun staleRevokeMarkerOverridesGrantedList() {
        // After in-app revoke, getGrantedPermissions can stay stale;
        // the marker must win so Grant lights and dev buttons grey.
        assertEquals(false, MainActivity.effectiveGranted(granted = true, revokePending = true))
        assertEquals(true, MainActivity.effectiveGranted(granted = true, revokePending = false))
        assertEquals(false, MainActivity.effectiveGranted(granted = false, revokePending = false))
    }
    @Test fun unavailableGreysBoth() {
        assertEquals(
            MainActivity.PermissionButtons(grantEnabled = false, revokeEnabled = false),
            MainActivity.permissionButtons(granted = false, available = false),
        )
    }
}
