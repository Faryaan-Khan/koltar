package mu.koltar.permission

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PermissionRulesTest {
    @Test
    fun `location flow explains first, then offers settings once the system stops asking`() {
        assertEquals(LocationStep.EXPLAIN, PermissionRules.locationStep(granted = false, askedBefore = false, showRationale = false))
        assertEquals(LocationStep.EXPLAIN, PermissionRules.locationStep(granted = false, askedBefore = true, showRationale = true))
        assertEquals(LocationStep.OPEN_SETTINGS, PermissionRules.locationStep(granted = false, askedBefore = true, showRationale = false))
        assertEquals(LocationStep.DONE, PermissionRules.locationStep(granted = true, askedBefore = true, showRationale = false))
    }

    @Test
    fun `notifications are asked once, on Android 13 and later`() {
        assertTrue(PermissionRules.shouldAskNotifications(sdkInt = 33, granted = false, askedBefore = false))
        assertFalse(PermissionRules.shouldAskNotifications(sdkInt = 32, granted = false, askedBefore = false))
        assertFalse(PermissionRules.shouldAskNotifications(sdkInt = 35, granted = true, askedBefore = false))
        assertFalse(PermissionRules.shouldAskNotifications(sdkInt = 35, granted = false, askedBefore = true))
    }
}
