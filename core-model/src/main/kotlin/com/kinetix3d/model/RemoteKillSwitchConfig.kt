/*
 * Kinetix3D Studio — core-model
 * Signed remote kill-switch configuration (Phase 7A ops contract).
 *
 * This is the pure-Kotlin payload decoded from a verified
 * `remote_config.json` envelope by :core-platform-api. Every field is
 * defaulted so an older or partial payload still yields a safe, fully
 * usable config, and [DEFAULT] is the fail-open value used whenever the
 * signature, TTL or anti-rollback check rejects a payload.
 */

package com.kinetix3d.model

data class RemoteKillSwitchConfig(
    val configVersion: Int = 0,
    val expiresAtEpochSec: Long = Long.MAX_VALUE,
    val disableFilament3d: Boolean = false,
    val disableGlslSandbox: Boolean = false,
    val disableProxyWorker: Boolean = false,
    val disableHdrToneMap: Boolean = false,
    val disableEgl15Sync: Boolean = false,
    val maxHwDecodersOverride: Int? = null,
    val minSupportedVersionCode: Int = 1,
) {
    companion object {
        val DEFAULT = RemoteKillSwitchConfig()
    }
}
