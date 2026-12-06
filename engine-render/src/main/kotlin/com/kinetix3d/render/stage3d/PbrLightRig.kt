/*
 * Kinetix3D Studio — engine-render
 * Phase 6B Filament PBR light rig: directional sun + ambient + image-based
 * lighting (IndirectLight) + Skybox, with adjustable IBL intensity and an
 * [AutoIblProbe]. Filament-backed; constructed lazily on the GL thread.
 */

package com.kinetix3d.render.stage3d

import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import kotlin.math.max

/** Pure-Kotlin luminance probe used to auto-set IBL intensity. */
class AutoIblProbe {
    /**
     * Average linear luminance of [rgbSamples] (interleaved r,g,b in 0..1).
     * Returns a recommended IBL intensity multiplier in [0, [MAX_IBL]].
     */
    fun probeLuminance(rgbSamples: FloatArray): Float {
        if (rgbSamples.isEmpty()) return DEFAULT_IBL_INTENSITY
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 2 < rgbSamples.size) {
            val r = rgbSamples[i].coerceIn(0f, 1f)
            val g = rgbSamples[i + 1].coerceIn(0f, 1f)
            val b = rgbSamples[i + 2].coerceIn(0f, 1f)
            // Rec.709 luma on linear values.
            sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
            count++
            i += 3
        }
        if (count == 0) return DEFAULT_IBL_INTENSITY
        val avg = (sum / count).toFloat().coerceAtLeast(1e-4f)
        // Brighter environments need less IBL boost; keep a sane band.
        return (1.0f / avg).coerceIn(MIN_IBL, MAX_IBL)
    }

    /** Fill [out] with a neutral 6-face gray cube sample for a flat environment. */
    fun neutralCubeSamples(
        level: Float = 0.5f,
        faces: Int = 6,
        out: FloatArray = FloatArray(faces * 3),
    ): FloatArray {
        val l = level.coerceIn(0f, 1f)
        var i = 0
        while (i + 2 < out.size) {
            out[i] = l
            out[i + 1] = l
            out[i + 2] = l
            i += 3
        }
        return out
    }

    companion object {
        const val DEFAULT_IBL_INTENSITY: Float = 1.0f
        const val MIN_IBL: Float = 0.05f
        const val MAX_IBL: Float = 4.0f
    }
}

/** Builds + owns Filament lighting entities. */
class PbrLightRig(
    private val engine: Engine,
    private val scene: Scene,
) {
    private var sunEntity: Int = 0
    private var ambientEntity: Int = 0
    private var indirectLight: IndirectLight? = null
    private var skybox: Skybox? = null
    private val autoIblProbe = AutoIblProbe()

    /** IBL intensity (Filament `IndirectLight.intensity`). */
    var iblIntensity: Float = AutoIblProbe.DEFAULT_IBL_INTENSITY
        set(value) {
            field = value.coerceAtLeast(0f)
            indirectLight?.intensity = field
        }

    /** Build sun + ambient + IBL + Skybox. */
    fun build(
        iblIntensity: Float = AutoIblProbe.DEFAULT_IBL_INTENSITY,
        sunDirectionX: Float = -0.5f,
        sunDirectionY: Float = -1.0f,
        sunDirectionZ: Float = -0.5f,
        sunIntensity: Float = 100_000f,
        ambientIntensity: Float = 30_000f,
        showSkybox: Boolean = false,
        skyboxColorR: Float = 0.05f,
        skyboxColorG: Float = 0.05f,
        skyboxColorB: Float = 0.06f,
    ) {
        this.iblIntensity = iblIntensity
        val entities = IntArray(2)
        EntityManager.get().create(entities)
        sunEntity = entities[0]
        ambientEntity = entities[1]

        LightManager
            .Builder(LightManager.Type.SUN)
            .color(1.0f, 0.98f, 0.95f)
            .intensity(sunIntensity)
            .direction(sunDirectionX, sunDirectionY, sunDirectionZ)
            .castShadows(true)
            .build(engine, sunEntity)
        scene.addEntity(sunEntity)

        LightManager
            .Builder(LightManager.Type.POINT)
            .color(1.0f, 1.0f, 1.0f)
            .intensity(ambientIntensity)
            .position(0.0f, 5.0f, 0.0f)
            .build(engine, ambientEntity)
        scene.addEntity(ambientEntity)

        // Image-based lighting (3rd-order SH irradiance, neutral env).
        val sh = FloatArray(27) { 1.0f }
        indirectLight =
            IndirectLight
                .Builder()
                .irradiance(3, sh)
                .intensity(this.iblIntensity * 30_000f)
                .build(engine)
        scene.indirectLight = indirectLight

        if (showSkybox) {
            skybox =
                Skybox
                    .Builder()
                    .color(skyboxColorR, skyboxColorG, skyboxColorB, 1.0f)
                    .build(engine)
            scene.skybox = skybox
        }
    }

    /** Apply auto IBL intensity from environment samples. */
    fun applyAutoIbl(samples: FloatArray) {
        iblIntensity = autoIblProbe.probeLuminance(samples)
        indirectLight?.intensity = max(0f, iblIntensity) * 30_000f
    }

    val probe: AutoIblProbe get() = autoIblProbe

    fun release() {
        scene.remove(sunEntity)
        scene.remove(ambientEntity)
        if (sunEntity != 0) engine.destroy(sunEntity)
        if (ambientEntity != 0) engine.destroy(ambientEntity)
        indirectLight?.let { engine.destroy(it) }
        skybox?.let { engine.destroy(it) }
        indirectLight = null
        skybox = null
        sunEntity = 0
        ambientEntity = 0
    }
}
