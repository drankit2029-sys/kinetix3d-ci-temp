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

/**
 * Optional offline-safe override hook (e.g., local test harness or signed
 * cached config). Overrides can only tighten quirks, never loosen them.
 */
fun interface GpuCodecQuirksOverrideProvider {
    fun overrideFor(
        glRenderer: String?,
        socModel: String?,
        deviceModel: String?,
        sdkInt: Int,
    ): GpuCodecQuirks?
}

object GpuCodecQuirksRegistry {
    /** Adreno 6xx is capped at 3 concurrent hardware decoders. */
    const val ADRENO_6XX_MAX_DECODERS = 3

    /** PowerVR / MediaTek entries fall back to 2 decoders. */
    const val CONSERVATIVE_MAX_DECODERS = 2

    /** Baseline SDK level assumed when [resolve] is called without one. */
    const val DEFAULT_SDK_INT: Int = 34

    /** Exynos 1380 / Mali-G68 hardware decoder ceiling. */
    const val EXYNOS_MALI_G68_MAX_DECODERS: Int = 3

    /**
     * Resolves the built-in rules for [glRenderer] / [socModel] / [deviceModel]
     * and merges [killSwitch], [overrideProvider] and [sdkInt] on top.
     *
     * Null or blank inputs simply match no rule; the kill switch is always
     * applied. All merges are tightening-only: booleans are OR-ed and the
     * decoder cap is the minimum of every non-null cap.
     */
    fun resolve(
        glRenderer: String?,
        socModel: String? = null,
        deviceModel: String? = null,
        killSwitch: RemoteKillSwitchConfig = RemoteKillSwitchConfig.DEFAULT,
        sdkInt: Int = DEFAULT_SDK_INT,
        overrideProvider: GpuCodecQuirksOverrideProvider? = null,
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
        // Exynos 1380 (Galaxy M36 5G / SM-M366B) ships a Mali-G68 MC4 whose
        // fragment path needs highp and whose decoder firmware is stable at 3.
        if (socOrDeviceHas("s5e8835", "exynos 1380", "exynos1380", "sm-m366b")) {
            forceHighpFragment = true
            maxHwDecodersOverride =
                minOf(maxHwDecodersOverride ?: Int.MAX_VALUE, EXYNOS_MALI_G68_MAX_DECODERS)
            matched += "exynos_mali_g68"
        }
        // OS-level KEY_COLOR_TRANSFER_REQUEST only exists on API 31+; on
        // API 26-30 the GLSL tone-mapper must own HDR->SDR unconditionally.
        if (sdkInt in 1..30) {
            forceSdrToneMap = true
            matched += "api_pre_31_hdr"
        }

        val override = overrideProvider?.overrideFor(glRenderer, socModel, deviceModel, sdkInt)
        if (override != null) matched += "override"

        val mergedMaxDecoders =
            listOfNotNull(
                maxHwDecodersOverride,
                override?.maxHwDecodersOverride,
                killSwitch.maxHwDecodersOverride,
            ).minOrNull()?.coerceAtLeast(1)

        return GpuCodecQuirks(
            forceSdrToneMap = forceSdrToneMap || override?.forceSdrToneMap == true || killSwitch.disableHdrToneMap,
            disableEgl15Sync = disableEgl15Sync || override?.disableEgl15Sync == true || killSwitch.disableEgl15Sync,
            maxHwDecodersOverride = mergedMaxDecoders,
            forceHighpFragment = forceHighpFragment || override?.forceHighpFragment == true,
            disableFilament3d = override?.disableFilament3d == true || killSwitch.disableFilament3d,
            disableGlslSandbox = override?.disableGlslSandbox == true || killSwitch.disableGlslSandbox,
            disableProxyWorker = override?.disableProxyWorker == true || killSwitch.disableProxyWorker,
            matchedRules = matched.toList(),
        )
    }
}
