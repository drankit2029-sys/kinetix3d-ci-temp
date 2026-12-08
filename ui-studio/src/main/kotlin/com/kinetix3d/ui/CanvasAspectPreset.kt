/*
 * Kinetix3D Studio — :ui-studio
 * Pure-Kotlin canvas aspect-ratio presets (TASK-008B §3).
 */

package com.kinetix3d.ui

enum class CanvasAspectPreset(
    val width: Int,
    val height: Int,
    val label: String,
) {
    RATIO_16_9(1920, 1080, "16:9"),
    RATIO_9_16(1080, 1920, "9:16"),
    RATIO_1_1(1080, 1080, "1:1"),
    RATIO_4_5(1080, 1350, "4:5"),
    ;

    companion object {
        fun fromDimensions(
            width: Int,
            height: Int,
        ): CanvasAspectPreset {
            if (width <= 0 || height <= 0) return RATIO_16_9
            val target = width.toFloat() / height.toFloat()
            return entries.minByOrNull { preset ->
                kotlin.math.abs((preset.width.toFloat() / preset.height.toFloat()) - target)
            } ?: RATIO_16_9
        }

        fun nextPreset(current: CanvasAspectPreset): CanvasAspectPreset = entries[(current.ordinal + 1) % entries.size]
    }
}
