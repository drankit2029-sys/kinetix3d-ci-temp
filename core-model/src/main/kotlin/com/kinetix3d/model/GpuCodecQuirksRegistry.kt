/*
 * Kinetix3D Studio — core-model
 * Deterministic GPU/SoC/device quirk resolution (Phase 7A ops contract).
 *
 * Pure Kotlin on purpose: :core-platform-api, :engine-render, :ui-studio and
 * :app all consume the same resolved [GpuCodecQuirks] without a circular
 * module dependency. Matching is case-insensitive substring matching so the
 * rules stay stable across GL_RENDERER string variants
 * ("Adreno (TM) 640", "Mali-G68 MC4", ...).
 *
 * The signed kill switch ([RemoteKillSwitchConfig]) is merged on top of the
 * built-in rules; kill-switch switches can only tighten behavior, never
 * loosen a device quirk.
 */

package com.kinetix3d.model

/**
 * Effective render/codec quirks for this device + remote config.
 *
 * [matchedRules] lists the built-in device rules that fired, in evaluation
 * order (e.g. `mali`, `adreno6xx`), for diagnostics.
 */
data class GpuCodecQuirks(
    val forceSdrToneMap: Boolean = false,
    val disableEgl15Sync: Boolean = false,
    val maxHwDecodersOverride: Int? = null,
    val forceHighpFragment: Boolean = false,
    val disableFilament3d: Boolean = false,
    val disableGlslSandbox: Boolean = false,
    val disableProxyWorker: Boolean = false,
    val matchedRules: List<String> = emptyList(),
)

object GpuCodecQuirksRegistry {
    /** Adreno 6xx is capped at 3 concurrent hardware decoders. */
    const val ADRENO_6XX_MAX_DECODERS = 3

    /** PowerVR / MediaTek entries fall back to 2 decoders. */
    const val CONSERVATIVE_MAX_DECODERS = 2

    /**
     * Resolves the built-in rules for [glRenderer] / [socModel] / [deviceModel]
     * and merges [killSwitch] on top.
     *
     * Null or blank inputs simply match no rule; the kill switch is always
     * applied.
     */
    fun resolve(
        glRenderer: String?,
        socModel: String? = null,
        deviceModel: String? = null,
        killSwitch: RemoteKillSwitchConfig = RemoteKillSwitchConfig.DEFAULT,
    ): GpuCodecQuirks {
        val renderer = glRenderer.orEmpty().lowercase()
        val soc = socModel.orEmpty().lowercase()
        val device = deviceModel.orEmpty().lowercase()
        val matched = mutableListOf<String>()

        var forceSdrToneMap = false
        var disableEgl15Sync = false
        var maxHwDecodersOverride: Int? = null
        var forceHighpFragment = false

        fun rendererHas(vararg needles: String): Boolean = needles.any { renderer.contains(it) }

        fun socOrDeviceHas(vararg needles: String): Boolean = needles.any { soc.contains(it) || device.contains(it) }

        // Order is the documented precedence: later rules override earlier
        // decoder caps, so the result is deterministic for every input.
        if (rendererHas("mali")) {
            forceHighpFragment = true
            matched += "mali"
        }
        if (rendererHas("adreno (tm) 6", "adreno 6")) {
            maxHwDecodersOverride = ADRENO_6XX_MAX_DECODERS
            matched += "adreno6xx"
        }
        if (rendererHas("adreno (tm) 7", "adreno 7")) {
            // Adreno 7xx is baseline clean; the tag is kept for diagnostics.
            matched += "adreno7xx"
        }
        if (rendererHas("powervr", "rogue")) {
            disableEgl15Sync = true
            forceHighpFragment = true
            maxHwDecodersOverride = CONSERVATIVE_MAX_DECODERS
            matched += "powervr"
        }
        if (socOrDeviceHas("helio", "mt67", "mt68", "dimensity")) {
            forceSdrToneMap = true
            maxHwDecodersOverride = CONSERVATIVE_MAX_DECODERS
            matched += "mediatek"
        }

        val mergedMaxDecoders =
            (killSwitch.maxHwDecodersOverride ?: maxHwDecodersOverride)?.coerceAtLeast(1)

        return GpuCodecQuirks(
            forceSdrToneMap = forceSdrToneMap || killSwitch.disableHdrToneMap,
            disableEgl15Sync = disableEgl15Sync || killSwitch.disableEgl15Sync,
            maxHwDecodersOverride = mergedMaxDecoders,
            forceHighpFragment = forceHighpFragment,
            disableFilament3d = killSwitch.disableFilament3d,
            disableGlslSandbox = killSwitch.disableGlslSandbox,
            disableProxyWorker = killSwitch.disableProxyWorker,
            matchedRules = matched.toList(),
        )
    }
}
