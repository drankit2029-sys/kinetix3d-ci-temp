package com.kinetix3d.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TASK-008C §1.2: pure-JVM permission state machine coverage. */
class PermissionFlowControllerTest {
    // ---- decide() ----
    @Test
    fun decideGrantedIsNone() {
        assertEquals(
            PermissionPromptStage.NONE,
            PermissionFlowController.decide(granted = true, hasRequestedBefore = true, shouldShowRationale = false),
        )
        assertEquals(
            PermissionPromptStage.NONE,
            PermissionFlowController.decide(granted = true, hasRequestedBefore = false, shouldShowRationale = true),
        )
    }

    @Test
    fun decideFirstAskIsRationale() {
        assertEquals(
            PermissionPromptStage.RATIONALE,
            PermissionFlowController.decide(granted = false, hasRequestedBefore = false, shouldShowRationale = false),
        )
    }

    @Test
    fun decideDenyOnceIsRationale() {
        // Denied once: hasRequestedBefore=true and the OS still says rationale.
        assertEquals(
            PermissionPromptStage.RATIONALE,
            PermissionFlowController.decide(granted = false, hasRequestedBefore = true, shouldShowRationale = true),
        )
    }

    @Test
    fun decidePermanentlyDenied() {
        assertEquals(
            PermissionPromptStage.PERMANENTLY_DENIED,
            PermissionFlowController.decide(granted = false, hasRequestedBefore = true, shouldShowRationale = false),
        )
    }

    // ---- API applicability ----
    @Test
    fun apiApplicability() {
        // 26–28: legacy storage only.
        for (sdk in 26..28) {
            assertFalse(PermissionFlowController.isNotificationsApplicable(sdk))
            assertTrue(PermissionFlowController.isLegacyStorageApplicable(sdk))
        }
        // 29–32: neither runtime permission (SAF / MediaStore).
        for (sdk in 29..32) {
            assertFalse(PermissionFlowController.isNotificationsApplicable(sdk))
            assertFalse(PermissionFlowController.isLegacyStorageApplicable(sdk))
        }
        // 33–37: notifications only.
        for (sdk in 33..37) {
            assertTrue(PermissionFlowController.isNotificationsApplicable(sdk))
            assertFalse(PermissionFlowController.isLegacyStorageApplicable(sdk))
        }
    }

    // ---- missingExportPermission() ----
    @Test
    fun missingExportPermissionOn33PlusWithNotificationsDenied() {
        val snapshot =
            PermissionSnapshot(
                notificationsGranted = false,
                notificationsApplicable = true,
                legacyStorageGranted = true,
                legacyStorageApplicable = false,
            )
        assertEquals(
            PermissionKind.EXPORT_NOTIFICATIONS,
            PermissionFlowController.missingExportPermission(33, snapshot),
        )
        assertNull(PermissionFlowController.missingExportPermission(26, snapshot))
        assertNull(PermissionFlowController.missingExportPermission(30, snapshot))
    }

    @Test
    fun missingExportPermissionOnLegacyWithStorageDenied() {
        val snapshot =
            PermissionSnapshot(
                notificationsGranted = true,
                notificationsApplicable = false,
                legacyStorageGranted = false,
                legacyStorageApplicable = true,
            )
        assertEquals(
            PermissionKind.LEGACY_STORAGE,
            PermissionFlowController.missingExportPermission(26, snapshot),
        )
        assertEquals(
            PermissionKind.LEGACY_STORAGE,
            PermissionFlowController.missingExportPermission(28, snapshot),
        )
        assertNull(PermissionFlowController.missingExportPermission(29, snapshot))
        assertNull(PermissionFlowController.missingExportPermission(33, snapshot))
    }

    @Test
    fun missingExportPermissionNullWhenAllGranted() {
        assertNull(PermissionFlowController.missingExportPermission(33, PermissionSnapshot.allGranted()))
        assertNull(PermissionFlowController.missingExportPermission(26, PermissionSnapshot.allGranted()))
    }

    // ---- PermissionSnapshot.isGranted() ----
    @Test
    fun snapshotIsGrantedRespectsApplicability() {
        val snapshot =
            PermissionSnapshot(
                notificationsGranted = false,
                notificationsApplicable = false,
                legacyStorageGranted = false,
                legacyStorageApplicable = false,
            )
        // Not applicable -> treated as granted.
        assertTrue(snapshot.isGranted(PermissionKind.EXPORT_NOTIFICATIONS))
        assertTrue(snapshot.isGranted(PermissionKind.LEGACY_STORAGE))

        val applicable =
            PermissionSnapshot(
                notificationsGranted = false,
                notificationsApplicable = true,
                legacyStorageGranted = true,
                legacyStorageApplicable = true,
            )
        assertFalse(applicable.isGranted(PermissionKind.EXPORT_NOTIFICATIONS))
        assertTrue(applicable.isGranted(PermissionKind.LEGACY_STORAGE))
    }

    @Test
    fun guideStateVisibility() {
        assertFalse(PermissionGuideState.Hidden.isVisible)
        assertTrue(
            PermissionGuideState(
                kind = PermissionKind.EXPORT_NOTIFICATIONS,
                stage = PermissionPromptStage.RATIONALE,
            ).isVisible,
        )
        assertFalse(
            PermissionGuideState(
                kind = PermissionKind.EXPORT_NOTIFICATIONS,
                stage = PermissionPromptStage.NONE,
            ).isVisible,
        )
    }
}
