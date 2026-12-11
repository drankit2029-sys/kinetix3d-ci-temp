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
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    private var rimEntity: Int = 0
    private var indirectLight: IndirectLight? = null
    private var skybox: Skybox? = null
    private var studioCubemap: Texture? = null
    private val autoIblProbe = AutoIblProbe()

    private var lastKey: Float = Float.NaN
    private var lastFill: Float = Float.NaN
    private var lastRim: Float = Float.NaN

    /** IBL intensity multiplier; getter returns the raw multiplier. */
    var iblIntensity: Float = AutoIblProbe.DEFAULT_IBL_INTENSITY
        set(value) {
            field = value.coerceAtLeast(0f)
            indirectLight?.intensity = field * IBL_LUX_SCALE
        }

    /** Build 3-point studio lights + IBL softbox cubemap + Skybox. */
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
        val entities = IntArray(3)
        EntityManager.get().create(entities)
        sunEntity = entities[0]
        ambientEntity = entities[1]
        rimEntity = entities[2]

        // Key light: warm 5500K, front-top-right.
        LightManager
            .Builder(LightManager.Type.SUN)
            .color(1.0f, 0.955f, 0.887f)
            .intensity(sunIntensity.coerceAtLeast(0f))
            .direction(sunDirectionX, sunDirectionY, sunDirectionZ)
            .castShadows(true)
            .build(engine, sunEntity)
        scene.addEntity(sunEntity)

        // Fill light: cool 6800K, front-left.
        LightManager
            .Builder(LightManager.Type.SUN)
            .color(0.918f, 0.965f, 1.0f)
            .intensity(ambientIntensity.coerceAtLeast(0f))
            .direction(0.6f, -0.7f, -0.4f)
            .castShadows(false)
            .build(engine, ambientEntity)
        scene.addEntity(ambientEntity)

        // Rim light: crisp 7200K, rear-top-left.
        LightManager
            .Builder(LightManager.Type.SUN)
            .color(0.90f, 0.95f, 1.0f)
            .intensity(65_000f)
            .direction(-0.4f, -0.8f, 0.6f)
            .castShadows(false)
            .build(engine, rimEntity)
        scene.addEntity(rimEntity)
        lastKey = 1f
        lastFill = ambientIntensity / 45_000f
        lastRim = 1f

        // Image-based lighting: procedural studio softbox cubemap + 3-band SH.
        studioCubemap = buildStudioCubemap()
        indirectLight =
            IndirectLight
                .Builder()
                .irradiance(3, STUDIO_SH_IRRADIANCE.copyOf())
                .apply { studioCubemap?.let { reflections(it) } }
                .intensity(this.iblIntensity * IBL_LUX_SCALE)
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

    /** Live 3-point + IBL update without reallocating entities (rebuilds components on change). */
    fun updateLighting(
        keyLight: Float,
        fillLight: Float,
        rimLight: Float,
        iblMultiplier: Float,
    ) {
        val key = keyLight.coerceIn(0f, 4f)
        val fill = fillLight.coerceIn(0f, 4f)
        val rim = rimLight.coerceIn(0f, 4f)
        if (key != lastKey && sunEntity != 0) {
            LightManager
                .Builder(LightManager.Type.SUN)
                .color(1.0f, 0.955f, 0.887f)
                .intensity(110_000f * key)
                .direction(-0.5f, -1.0f, -0.5f)
                .castShadows(true)
                .build(engine, sunEntity)
            lastKey = key
        }
        if (fill != lastFill && ambientEntity != 0) {
            LightManager
                .Builder(LightManager.Type.SUN)
                .color(0.918f, 0.965f, 1.0f)
                .intensity(45_000f * fill)
                .direction(0.6f, -0.7f, -0.4f)
                .castShadows(false)
                .build(engine, ambientEntity)
            lastFill = fill
        }
        if (rim != lastRim && rimEntity != 0) {
            LightManager
                .Builder(LightManager.Type.SUN)
                .color(0.90f, 0.95f, 1.0f)
                .intensity(65_000f * rim)
                .direction(-0.4f, -0.8f, 0.6f)
                .castShadows(false)
                .build(engine, rimEntity)
            lastRim = rim
        }
        iblIntensity = iblMultiplier.coerceIn(0f, 4f)
    }

    private fun buildStudioCubemap(): Texture? =
        runCatching {
            val tex =
                Texture
                    .Builder()
                    .width(CUBEMAP_SIZE)
                    .height(CUBEMAP_SIZE)
                    .levels(CUBEMAP_LEVELS)
                    .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                    .format(Texture.InternalFormat.RGBA8)
                    .usage(Texture.Usage.DEFAULT)
                    .build(engine)
            for (level in 0 until CUBEMAP_LEVELS) {
                val size = maxOf(1, CUBEMAP_SIZE shr level)
                for (face in 0 until 6) {
                    val pixels = studioFacePixels(face, size)
                    val buffer = ByteBuffer.allocateDirect(pixels.size * 4).order(ByteOrder.nativeOrder())
                    pixels.forEach { buffer.putInt(it) }
                    buffer.position(0)
                    val descriptor =
                        Texture.PixelBufferDescriptor(
                            buffer,
                            Texture.Format.RGBA,
                            Texture.Type.UBYTE,
                            size,
                            size,
                            0,
                        )
                    val (xOffset, yOffset, zOffset) = cubemapFaceOffset(face)
                    tex.setImage(engine, level, xOffset, yOffset, zOffset, size, size, 1, descriptor)
                }
            }
            tex
        }.getOrNull()

    private fun studioFacePixels(
        face: Int,
        size: Int,
    ): IntArray {
        // Faces: 0 +X, 1 -X, 2 +Y (overhead key), 3 -Y (dark floor), 4 +Z, 5 -Z.
        val (r, g, b) =
            when (face) {
                2 -> Triple(1.0f, 0.97f, 0.90f)
                3 -> Triple(0.08f, 0.07f, 0.06f)
                0 -> Triple(0.55f, 0.60f, 0.68f)
                1 -> Triple(0.85f, 0.90f, 1.0f)
                4 -> Triple(0.70f, 0.70f, 0.72f)
                else -> Triple(0.38f, 0.40f, 0.46f)
            }
        val out = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                // Cosine softbox falloff toward face edges (blurred by mip levels).
                val u = (x + 0.5f) / size * 2f - 1f
                val v = (y + 0.5f) / size * 2f - 1f
                val falloff = 0.55f + 0.45f * maxOf(0f, 1f - ((u * u + v * v) / 2f).coerceAtMost(1f))
                val rr = (r * falloff).coerceIn(0f, 1f)
                val gg = (g * falloff).coerceIn(0f, 1f)
                val bb = (b * falloff).coerceIn(0f, 1f)
                out[y * size + x] =
                    0xFF000000.toInt() or
                    ((rr * 255f).toInt() shl 16) or
                    ((gg * 255f).toInt() shl 8) or
                    (bb * 255f).toInt()
            }
        }
        return out
    }

    /** Apply auto IBL intensity from environment samples. */
    fun applyAutoIbl(samples: FloatArray) {
        iblIntensity = autoIblProbe.probeLuminance(samples)
        indirectLight?.intensity = max(0f, iblIntensity) * IBL_LUX_SCALE
    }

    val probe: AutoIblProbe get() = autoIblProbe

    fun release() {
        scene.remove(sunEntity)
        scene.remove(ambientEntity)
        scene.remove(rimEntity)
        if (sunEntity != 0) engine.destroy(sunEntity)
        if (ambientEntity != 0) engine.destroy(ambientEntity)
        if (rimEntity != 0) engine.destroy(rimEntity)
        indirectLight?.let { engine.destroy(it) }
        studioCubemap?.let { engine.destroy(it) }
        skybox?.let { engine.destroy(it) }
        indirectLight = null
        studioCubemap = null
        skybox = null
        sunEntity = 0
        ambientEntity = 0
        rimEntity = 0
    }

    companion object {
        internal fun cubemapFaceOffset(face: Int): Triple<Int, Int, Int> = Triple(0, 0, face)

        /** Lux scale applied to the unit IBL multiplier (matches build()). */
        const val IBL_LUX_SCALE: Float = 30_000f

        const val CUBEMAP_SIZE: Int = 64
        const val CUBEMAP_LEVELS: Int = 7

        /**
         * Studio SH irradiance (3 bands, 27 floats): warm overhead key lobe,
         * cool side fill, dark floor bounce. Coefficient order per Filament:
         * L0(1), L1(3: Y, Z, X), L2 Y0, Y1m, Y1p, Y2m, Y2p, Z2... stored as
         * the standard 27-float SH set used by IndirectLight.irradiance(3, ...).
         */
        val STUDIO_SH_IRRADIANCE: FloatArray =
            floatArrayOf(
                0.90f,
                0.86f,
                0.80f,
                0.55f,
                0.52f,
                0.47f,
                0.05f,
                0.05f,
                0.05f,
                0.12f,
                0.12f,
                0.12f,
                0.20f,
                0.19f,
                0.17f,
                0.02f,
                0.02f,
                0.02f,
                0.02f,
                0.02f,
                0.02f,
                0.10f,
                0.11f,
                0.13f,
                0.06f,
                0.06f,
                0.06f,
            )
    }
}
