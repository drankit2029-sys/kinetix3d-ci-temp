/*
 * Kinetix3D Studio — ui-studio
 * TASK-008C §1: pure-JVM permission state machine (zero android.* imports) so
 * rationale vs. permanently-denied decisions are unit-testable off-device.
 */

package com.kinetix3d.ui

enum class PermissionKind {
    EXPORT_NOTIFICATIONS,
    LEGACY_STORAGE,
}

enum class PermissionPromptStage {
    NONE,
    RATIONALE,
    PERMANENTLY_DENIED,
}

data class PermissionSnapshot(
    val notificationsGranted: Boolean,
    val notificationsApplicable: Boolean,
    val legacyStorageGranted: Boolean,
    val legacyStorageApplicable: Boolean,
) {
    fun isGranted(kind: PermissionKind): Boolean =
        when (kind) {
            PermissionKind.EXPORT_NOTIFICATIONS -> !notificationsApplicable || notificationsGranted
            PermissionKind.LEGACY_STORAGE -> !legacyStorageApplicable || legacyStorageGranted
        }

    companion object {
        fun allGranted(): PermissionSnapshot =
            PermissionSnapshot(
                notificationsGranted = true,
                notificationsApplicable = false,
                legacyStorageGranted = true,
                legacyStorageApplicable = false,
            )
    }
}

data class PermissionGuideState(
    val kind: PermissionKind? = null,
    val stage: PermissionPromptStage = PermissionPromptStage.NONE,
    val hasPendingExport: Boolean = false,
) {
    val isVisible: Boolean get() = kind != null && stage != PermissionPromptStage.NONE

    companion object {
        val Hidden = PermissionGuideState()
    }
}

object PermissionFlowController {
    /** API 33+ (Android 13 TIRAMISU) requires runtime POST_NOTIFICATIONS for export progress. */
    fun isNotificationsApplicable(sdkInt: Int): Boolean = sdkInt >= 33

    /** API 26–28 (Android 8–9) requires runtime WRITE_EXTERNAL_STORAGE to save MP4 to Gallery. */
    fun isLegacyStorageApplicable(sdkInt: Int): Boolean = sdkInt <= 28

    /** Pure deterministic state machine for rationale vs. permanent-denial settings recovery. */
    fun decide(
        granted: Boolean,
        hasRequestedBefore: Boolean,
        shouldShowRationale: Boolean,
    ): PermissionPromptStage =
        when {
            granted -> PermissionPromptStage.NONE
            !hasRequestedBefore || shouldShowRationale -> PermissionPromptStage.RATIONALE
            else -> PermissionPromptStage.PERMANENTLY_DENIED
        }

    /** Returns the first missing export permission for [sdkInt], or null if export can start immediately. */
    fun missingExportPermission(
        sdkInt: Int,
        snapshot: PermissionSnapshot,
    ): PermissionKind? =
        when {
            isNotificationsApplicable(sdkInt) && !snapshot.notificationsGranted -> PermissionKind.EXPORT_NOTIFICATIONS
            isLegacyStorageApplicable(sdkInt) && !snapshot.legacyStorageGranted -> PermissionKind.LEGACY_STORAGE
            else -> null
        }
}
