package com.kinetix3d.render

/**
 * Pure-JVM HDR10/HLG tone-mapping policy preventing double tone-mapping across
 * Android API 26–37 and OEM decoder quirks.
 */
object HdrToneMapPolicy {
    const val HDR_MODE_SDR: Int = 0
    const val HDR_MODE_HLG: Int = 1
    const val HDR_MODE_PQ: Int = 2

    // Mirror android.media.MediaFormat.COLOR_TRANSFER_* constants for pure-JVM tests.
    const val TRANSFER_SDR_VIDEO: Int = 3
    const val TRANSFER_ST2084: Int = 6
    const val TRANSFER_HLG: Int = 7

    const val OS_SDR_TRANSFER_MIN_SDK: Int = 31

    /**
     * Whether decoder configuration should request OS-level SDR tone-mapping via
     * `KEY_COLOR_TRANSFER_REQUEST = COLOR_TRANSFER_SDR_VIDEO`.
     *
     * Returns false on API < 31 (key unsupported) or when [forceSdrToneMapQuirk]
     * is active (OEM hardware tone-mapper is unreliable; GLSL shader owns mapping).
     */
    fun shouldRequestSdrTransfer(
        sdkInt: Int,
        forceSdrToneMapQuirk: Boolean,
    ): Boolean = sdkInt >= OS_SDR_TRANSFER_MIN_SDK && !forceSdrToneMapQuirk

    /**
     * Resolves the GLSL `uHdrMode` uniform (`0 = SDR`, `1 = HLG`, `2 = PQ`)
     * with a strict zero-double-tone-mapping guarantee:
     *
     * 1. If [forceSdrToneMapQuirk] is true, OS SDR transfer was skipped; map
     *    directly from `outputColorTransfer ?: inputColorTransfer`.
     * 2. If [sdkInt] >= 31 and [requestedSdrTransfer] is true:
     *    - When [outputColorTransfer] == [TRANSFER_SDR_VIDEO] or null, OS/decoder
     *      already tone-mapped to SDR -> return [HDR_MODE_SDR] (0).
     *    - When [outputColorTransfer] is explicitly [TRANSFER_HLG] or
     *      [TRANSFER_ST2084], OEM decoder ignored the request -> activate GLSL
     *      tone-mapping (1 or 2).
     * 3. Otherwise (API 26–30 or fallback to HARDWARE_PLAIN / SOFTWARE):
     *    - Map from `outputColorTransfer ?: inputColorTransfer`.
     */
    fun resolveHdrMode(
        sdkInt: Int,
        requestedSdrTransfer: Boolean,
        outputColorTransfer: Int?,
        inputColorTransfer: Int?,
        forceSdrToneMapQuirk: Boolean = false,
    ): Int {
        if (!forceSdrToneMapQuirk && sdkInt >= OS_SDR_TRANSFER_MIN_SDK && requestedSdrTransfer) {
            return when (outputColorTransfer) {
                TRANSFER_HLG -> HDR_MODE_HLG
                TRANSFER_ST2084 -> HDR_MODE_PQ
                TRANSFER_SDR_VIDEO, null -> HDR_MODE_SDR
                else -> HDR_MODE_SDR
            }
        }
        val effectiveTransfer = outputColorTransfer ?: inputColorTransfer
        return transferToHdrMode(effectiveTransfer)
    }

    fun transferToHdrMode(colorTransfer: Int?): Int =
        when (colorTransfer) {
            TRANSFER_HLG -> HDR_MODE_HLG
            TRANSFER_ST2084 -> HDR_MODE_PQ
            else -> HDR_MODE_SDR
        }
}
