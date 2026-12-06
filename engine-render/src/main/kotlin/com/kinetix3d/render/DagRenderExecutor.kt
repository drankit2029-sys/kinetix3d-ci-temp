/*
 * Kinetix3D Studio — engine-render
 * Phase 2 DAG executor: walks the planner order, runs the ColorSuite/Blur
 * kernels through the FBO pool, and blits each tile to the window.
 */

package com.kinetix3d.render

import android.opengl.GLES20
import android.opengl.GLES30
import android.util.Log
import com.kinetix3d.evaluator.FollowPathEvaluator
import com.kinetix3d.evaluator.PolygonEvaluator
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.render.glsl.GlslError
import com.kinetix3d.render.glsl.LiveGlslSandboxKernel
import com.kinetix3d.render.kernels.BlurAndGlowKernels
import com.kinetix3d.render.kernels.ColorAndTimeKernels
import com.kinetix3d.render.kernels.DistortAndStyleKernels
import com.kinetix3d.render.kernels.Particles2DKernel
import com.kinetix3d.render.plan.RenderPlan
import com.kinetix3d.render.plan.TilePlan
import com.kinetix3d.render.sim.Particles3DConfig
import com.kinetix3d.render.sim.Particles3DKernel
import com.kinetix3d.render.sim.Particles3DSolver
import com.kinetix3d.render.stage3d.Camera3DController
import com.kinetix3d.render.stage3d.CompositeQuad
import com.kinetix3d.render.stage3d.Stage3DEngine
import com.kinetix3d.render.stage3d.Stage3DTransparencyMode
import com.kinetix3d.render.stage3d.WboitPass
import com.kinetix3d.render.text.Text2DKernel

class DagRenderExecutor(
    private val pool: ReferenceCountedFboPool,
    private val source: SourceTexture,
    private val overlaySource: SourceTexture? = null,
    private val eglCore: EglCore? = null,
    private val profile: DeviceCapabilityProfile = DeviceCapabilityProfile.tier2Default(),
    private val onGlslErrors: (List<GlslError>) -> Unit = {},
) : AutoCloseable {
    private val passThrough = PassThroughKernel()
    private val externalPassThrough = ExternalPassThroughKernel()
    private val colorSuite = ColorSuiteKernel()
    private val blur = BlurKernel()
    private val tiles = TilesKernel()
    private val glow = GlowKernel()
    private val warp = WarpKernel()
    private val glitch = GlitchKernel()
    private val vectorify = VectorifyKernel()
    private val keyer = KeyerKernel()
    private val oscillate = OscillateKernel()
    private val optics = OpticsKernel()
    private val layerStyle = LayerStyleKernel()
    private val cornerPin = CornerPinKernel()
    private val composite = CompositeKernel()
    private val polygonSdf = PolygonSdfKernel()
    private val curveDeform = CurveDeformKernel()

    // ---- Phase 5B kernels ----
    private val blurAndGlow = BlurAndGlowKernels()
    private val distortAndStyle = DistortAndStyleKernels()
    private val colorAndTime = ColorAndTimeKernels()
    private val particles2D = Particles2DKernel()
    private val text2D = Text2DKernel()
    val onionSkinPass = OnionSkinPass()
    val loupeOverlayPass = LoupeOverlayPass()
    private val phase4Quad = FullscreenQuadEs3()

    // ---- Phase 6 integration: Filament 3D stage, 3D particles, live GLSL ----
    private val stage3dEngine: Stage3DEngine? = eglCore?.let { Stage3DEngine(it, profile) }
    private val particles3D = Particles3DKernel()
    private val liveGlsl = LiveGlslSandboxKernel()
    private val wboitPass: WboitPass? = eglCore?.let { WboitPass(it, profile) }
    private val wboitQuad = CompositeQuad()
    private val particles3DEntries = mutableMapOf<String, Particles3DEntry>()
    private val fallbackCamera = Camera3DController()
    private var lastGlslSource: String? = null

    private class Particles3DEntry(
        var config: Particles3DConfig,
        var solver: Particles3DSolver,
        var lastTimeSeconds: Float,
    )

    @Volatile private var lastPtsUs: Long = 0L

    @Volatile private var lastOverrides: TransientOverrideMap = TransientOverrideMap.EMPTY

    @Volatile private var lastPolygons: Map<String, PolygonShape> = emptyMap()

    private val kernelInit = OptionalKernelInitTracker()

    /**
     * Read-only snapshot of optional FX kernels whose shader/program init failed.
     * A failure here never aborts core initialization: [render] bypasses the
     * matching passes and keeps the required input/pass-through output intact.
     */
    val failedKernels: Set<String> get() = kernelInit.failedKernels

    /**
     * Runs one optional kernel initializer in isolation. Returns the kernel's
     * result (false when it throws) and records the name on failure.
     */
    internal fun initOptional(
        name: String,
        block: () -> Boolean,
    ): Boolean {
        val ok = kernelInit.initOptional(name, block)
        if (!ok) Log.e(TAG, "optional kernel init failed: $name")
        return ok
    }

    fun initialize(): Boolean {
        val required =
            source.initialize() &&
                (overlaySource?.initialize() ?: true) &&
                passThrough.initialize() &&
                externalPassThrough.initialize()
        if (!required) return false
        initOptional("colorSuite") { colorSuite.initialize() }
        initOptional("blur") { blur.initialize() }
        initOptional("tiles") { tiles.initialize() }
        initOptional("glow") { glow.initialize() }
        initOptional("warp") { warp.initialize() }
        initOptional("glitch") { glitch.initialize() }
        initOptional("vectorify") { vectorify.initialize() }
        initOptional("keyer") { keyer.initialize() }
        initOptional("oscillate") { oscillate.initialize() }
        initOptional("optics") { optics.initialize() }
        initOptional("layerStyle") { layerStyle.initialize() }
        initOptional("cornerPin") { cornerPin.initialize() }
        initOptional("composite") { composite.initialize() }
        // ---- Phase 5B ----
        initOptional("blurAndGlow") { blurAndGlow.initialize() }
        initOptional("distortAndStyle") { distortAndStyle.initialize() }
        initOptional("colorAndTime") { colorAndTime.initialize() }
        initOptional("particles2D") { particles2D.initialize() }
        initOptional("text2D") { text2D.initialize() }
        initOptional("particles3D") { particles3D.initialize() }
        initOptional("wboitQuad") { initWboitQuad() }
        initOptional("abQuad") { initAbQuad() }
        return true
    }

    fun render(
        plan: RenderPlan,
        graph: NodeGraph,
        windowWidth: Int,
        windowHeight: Int,
        ptsUs: Long,
        playing: Boolean = false,
        overlayPtsUs: Long = ptsUs,
        targetFboId: Int = 0,
        polygons: Map<String, PolygonShape> = emptyMap(),
        overrides: TransientOverrideMap = TransientOverrideMap.EMPTY,
        // ---- Phase 5B backward-compatible defaulted parameters ----
        underlyingCompositeTextureId: Int = 0,
        compareNodeId: String? = null,
        splitFraction: Float = 1f,
        profile: DeviceCapabilityProfile = DeviceCapabilityProfile.tier2Default(),
        export: Boolean = false,
    ): Boolean {
        lastPtsUs = ptsUs
        lastOverrides = overrides
        lastPolygons = polygons
        source.setPlaying(playing)
        source.update(ptsUs)
        overlaySource?.setPlaying(playing)
        overlaySource?.update(overlayPtsUs)
        val viewportWidth =
            plan.tiles
                .maxOf { it.output.right }
                .toInt()
                .coerceAtLeast(1)
        val viewportHeight =
            plan.tiles
                .maxOf { it.output.bottom }
                .toInt()
                .coerceAtLeast(1)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFboId)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glViewport(0, 0, windowWidth, windowHeight)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        // A/B split capture target (never FBO 0)
        val abCompare = compareNodeId
        var compareKeep: ReferenceCountedFboPool.Handle? = null
        // Phase 5B hardening: compareKeep is ALWAYS released exactly once in finally,
        // even on early pool.acquire(...) == null / early-return paths (no leak, no double-release).
        try {
            for (tile in plan.tiles) {
                val roi = tile.requiredRoI
                val roiWidth =
                    roi.width
                        .toInt()
                        .coerceAtLeast(1)
                val roiHeight =
                    roi.height
                        .toInt()
                        .coerceAtLeast(1)
                val offsetX = roi.left / viewportWidth
                val offsetY = roi.top / viewportHeight
                val scaleX = roiWidth.toFloat() / viewportWidth
                val scaleY = roiHeight.toFloat() / viewportHeight
                var currentFramebuffer = 0
                var currentTexture = source.textureId
                var currentHandle: ReferenceCountedFboPool.Handle? = null

                for (pass in plan.passes) {
                    when (pass.schemaId) {
                        NodeSchemaIds.GROUP_INPUT -> {
                            if (pass.nodeId == OVERLAY_INPUT_ID) {
                                // The composite node samples the overlay source directly.
                                Unit
                            } else {
                                val out = pool.acquire(roiWidth, roiHeight) ?: return false
                                val sourceReady = !source.isExternal || source.isFrameReady
                                if (source.isExternal && !sourceReady) {
                                    // never sample an unlatched OES texture: clear output FBO to opaque black
                                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, out.framebufferId)
                                    GLES20.glViewport(0, 0, roiWidth, roiHeight)
                                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                                } else if (source.isExternal) {
                                    externalPassThrough.render(
                                        inputTexture = source.textureId,
                                        outputFramebuffer = out.framebufferId,
                                        width = roiWidth,
                                        height = roiHeight,
                                        tileOffsetX = offsetX,
                                        tileOffsetY = offsetY,
                                        tileScaleX = scaleX,
                                        tileScaleY = scaleY,
                                        textureMatrix = source.textureMatrix(),
                                    )
                                } else {
                                    passThrough.render(
                                        inputTexture = source.textureId,
                                        outputFramebuffer = out.framebufferId,
                                        width = roiWidth,
                                        height = roiHeight,
                                        tileOffsetX = offsetX,
                                        tileOffsetY = offsetY,
                                        tileScaleX = scaleX,
                                        tileScaleY = scaleY,
                                    )
                                }
                                currentHandle?.let { pool.release(it) }
                                currentHandle = out
                                currentFramebuffer = out.framebufferId
                                currentTexture = out.textureId
                                checkGl(if (sourceReady) "group-input" else "group-input-not-ready")
                            }
                        }

                        NodeSchemaIds.GROUP_OUTPUT -> {
                            if (currentFramebuffer != 0) {
                                blitToWindow(
                                    framebuffer = currentFramebuffer,
                                    tile = tile,
                                    viewportWidth = viewportWidth,
                                    viewportHeight = viewportHeight,
                                    windowWidth = windowWidth,
                                    windowHeight = windowHeight,
                                    targetFboId = targetFboId,
                                )
                                checkGl("group-output")
                            }
                        }

                        "kinetix.color-suite" -> {
                            if (kernelInit.isFailed("colorSuite")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            colorAndTime.renderColorSuite(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                contrast = param(graph, pass.nodeId, "contrast", 1f),
                                saturation = param(graph, pass.nodeId, "saturation", 1f),
                                temperature = param(graph, pass.nodeId, "temperature", 0f),
                                exposure = param(graph, pass.nodeId, "exposure", 0f),
                                mode = colorSuiteMode(pass.modeId),
                                shadowColorR = param(graph, pass.nodeId, "shadowColor.r", 0f),
                                shadowColorG = param(graph, pass.nodeId, "shadowColor.g", 0f),
                                shadowColorB = param(graph, pass.nodeId, "shadowColor.b", 0f),
                                shadowColorA = param(graph, pass.nodeId, "shadowColor.a", 1f),
                                highlightColorR = param(graph, pass.nodeId, "highlightColor.r", 1f),
                                highlightColorG = param(graph, pass.nodeId, "highlightColor.g", 1f),
                                highlightColorB = param(graph, pass.nodeId, "highlightColor.b", 1f),
                                highlightColorA = param(graph, pass.nodeId, "highlightColor.a", 1f),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("color-suite")
                        }

                        "kinetix.tiles" -> {
                            if (kernelInit.isFailed("tiles")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            distortAndStyle.renderTiles(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                gridX = param(graph, pass.nodeId, "gridX", 3f),
                                gridY = param(graph, pass.nodeId, "gridY", 3f),
                                angleDegrees = param(graph, pass.nodeId, "angle", 0f),
                                offsetVertically = param(graph, pass.nodeId, "offsetVertically", 0f) >= 0.5f,
                                phase = param(graph, pass.nodeId, "phase", 0f),
                                mode = tileMode(pass.modeId),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("tiles")
                        }

                        "kinetix.blur" -> {
                            if (kernelInit.isFailed("blur")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val radiusPx = param(graph, pass.nodeId, "radius", 0.02f) * viewportHeight
                            val quality = param(graph, pass.nodeId, "quality", 2f).toInt().coerceIn(1, 4)
                            val ok =
                                when (pass.modeId ?: "gaussian") {
                                    "kawase" -> {
                                        blurAndGlow.renderKawase(
                                            inputTexture = currentTexture,
                                            outputFramebuffer = out.framebufferId,
                                            pool = pool,
                                            width = roiWidth,
                                            height = roiHeight,
                                            radiusPx = radiusPx,
                                            mipLevels =
                                                param(
                                                    graph,
                                                    pass.nodeId,
                                                    "mipLevels",
                                                    4f,
                                                ).toInt().coerceIn(1, 6),
                                        )
                                    }

                                    "bokeh_dof" -> {
                                        blurAndGlow.renderBokeh(
                                            inputTexture = currentTexture,
                                            outputFramebuffer = out.framebufferId,
                                            width = roiWidth,
                                            height = roiHeight,
                                            radiusPx = radiusPx,
                                            apertureBlades =
                                                param(
                                                    graph,
                                                    pass.nodeId,
                                                    "apertureBlades",
                                                    6f,
                                                ).toInt().coerceIn(5, 8),
                                            export = export,
                                        )
                                        true
                                    }

                                    "directional_motion" -> {
                                        blurAndGlow.renderDirectional(
                                            inputTexture = currentTexture,
                                            outputFramebuffer = out.framebufferId,
                                            width = roiWidth,
                                            height = roiHeight,
                                            radiusPx = radiusPx,
                                            angleDegrees = param(graph, pass.nodeId, "angle", 0f),
                                            mode = BlurAndGlowKernels.BlurMode.DIRECTIONAL,
                                            quality = quality,
                                        )
                                        true
                                    }

                                    "radial_zoom" -> {
                                        blurAndGlow.renderRadial(
                                            inputTexture = currentTexture,
                                            outputFramebuffer = out.framebufferId,
                                            width = roiWidth,
                                            height = roiHeight,
                                            radiusPx = radiusPx,
                                            mode = BlurAndGlowKernels.BlurMode.ZOOM,
                                            quality = quality,
                                        )
                                        true
                                    }

                                    "radial_spin" -> {
                                        blurAndGlow.renderRadial(
                                            inputTexture = currentTexture,
                                            outputFramebuffer = out.framebufferId,
                                            width = roiWidth,
                                            height = roiHeight,
                                            radiusPx = radiusPx,
                                            mode = BlurAndGlowKernels.BlurMode.RADIAL,
                                            quality = quality,
                                        )
                                        true
                                    }

                                    "surface_bilateral" -> {
                                        blurAndGlow.renderSurface(
                                            inputTexture = currentTexture,
                                            outputFramebuffer = out.framebufferId,
                                            width = roiWidth,
                                            height = roiHeight,
                                            radiusPx = radiusPx,
                                            edgeThreshold = 0.1f,
                                            quality = quality,
                                        )
                                        true
                                    }

                                    "box" -> {
                                        blurAndGlow.renderDirectional(
                                            inputTexture = currentTexture,
                                            outputFramebuffer = out.framebufferId,
                                            width = roiWidth,
                                            height = roiHeight,
                                            radiusPx = radiusPx,
                                            angleDegrees = 0f,
                                            mode = BlurAndGlowKernels.BlurMode.BOX,
                                            quality = quality,
                                        )
                                        true
                                    }

                                    else -> {
                                        // gaussian -> legacy separable blur semantics via directional kernel
                                        blurAndGlow.renderDirectional(
                                            inputTexture = currentTexture,
                                            outputFramebuffer = out.framebufferId,
                                            width = roiWidth,
                                            height = roiHeight,
                                            radiusPx = radiusPx,
                                            angleDegrees = 0f,
                                            mode = BlurAndGlowKernels.BlurMode.DIRECTIONAL,
                                            quality = quality,
                                        )
                                        true
                                    }
                                }
                            if (!ok) {
                                pool.release(out)
                                currentHandle?.let { pool.release(it) }
                                return false
                            }
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("blur")
                        }

                        "kinetix.glow" -> {
                            if (kernelInit.isFailed("glow")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val glowMode = pass.modeId ?: "optical_mip"
                            val ok =
                                blurAndGlow.renderGlow(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    pool = pool,
                                    width = roiWidth,
                                    height = roiHeight,
                                    threshold = param(graph, pass.nodeId, "threshold", 0.8f),
                                    intensity = param(graph, pass.nodeId, "intensity", 1f),
                                    radiusPx = param(graph, pass.nodeId, "radius", 0.03f) * viewportHeight,
                                    mipLevels = param(graph, pass.nodeId, "mipLevels", 6f).toInt().coerceIn(1, 6),
                                    tintR = param(graph, pass.nodeId, "tint.r", 1f),
                                    tintG = param(graph, pass.nodeId, "tint.g", 1f),
                                    tintB = param(graph, pass.nodeId, "tint.b", 1f),
                                    tintA = param(graph, pass.nodeId, "tint.a", 1f),
                                    saber = glowMode == "saber",
                                )
                            if (!ok) {
                                pool.release(out)
                                currentHandle?.let { pool.release(it) }
                                return false
                            }
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("glow")
                        }

                        "kinetix.warp" -> {
                            if (kernelInit.isFailed("warp")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            warp.render(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                amplitude = param(graph, pass.nodeId, "amplitude", 0.02f),
                                frequency = param(graph, pass.nodeId, "frequency", 4f),
                                seed = param(graph, pass.nodeId, "seed", 0f),
                                timeSeconds = ptsUs / 1_000_000f,
                                mode =
                                    modeIndex(
                                        pass.modeId,
                                        "turbulent",
                                        "displace_map",
                                        "wave",
                                        "swirl",
                                        "bulge",
                                        "bezier_mesh",
                                        "liquify",
                                    ),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("warp")
                        }

                        "kinetix.glitch" -> {
                            if (kernelInit.isFailed("glitch")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            if (pass.modeId == "datamosh") {
                                // Phase 5B datamosh backed by ColorAndTimeKernels
                                colorAndTime.renderDatamosh(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    intensity = param(graph, pass.nodeId, "intensity", 0.5f),
                                    seed = param(graph, pass.nodeId, "seed", 0f),
                                )
                            } else {
                                glitch.render(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    intensity = param(graph, pass.nodeId, "intensity", 0.5f),
                                    seed = param(graph, pass.nodeId, "seed", 0f),
                                    blockSize = param(graph, pass.nodeId, "blockSize", 0.015f),
                                    timeSeconds = ptsUs / 1_000_000f,
                                    mode =
                                        modeIndex(
                                            pass.modeId,
                                            "rgb_split",
                                            "block",
                                            "scanline",
                                            "datamosh",
                                            "pixel_sort",
                                            "vhs_crt",
                                            "wave_slice_tear",
                                        ),
                                )
                            }
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("glitch")
                        }

                        "kinetix.vectorify" -> {
                            if (kernelInit.isFailed("vectorify")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            distortAndStyle.renderVectorify(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                levels = param(graph, pass.nodeId, "levels", 6f).toInt().coerceIn(2, 32),
                                mode = vectorifyMode(pass.modeId),
                                edgeThreshold = param(graph, pass.nodeId, "edgeThreshold", 0.2f),
                                dotScale = param(graph, pass.nodeId, "dotScale", 0.01f),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("vectorify")
                        }

                        "kinetix.keyer" -> {
                            if (kernelInit.isFailed("keyer")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            colorAndTime.renderKeyer(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                keyColorR = param(graph, pass.nodeId, "keyColor.r", 0f),
                                keyColorG = param(graph, pass.nodeId, "keyColor.g", 1f),
                                keyColorB = param(graph, pass.nodeId, "keyColor.b", 0f),
                                keyColorA = param(graph, pass.nodeId, "keyColor.a", 1f),
                                tolerance = param(graph, pass.nodeId, "tolerance", 0.1f),
                                softness = param(graph, pass.nodeId, "softness", 0.05f),
                                despill = param(graph, pass.nodeId, "despill", 0.5f),
                                choke = param(graph, pass.nodeId, "choke", 0f),
                                mode = keyerMode(pass.modeId),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("keyer")
                        }

                        "kinetix.oscillate" -> {
                            if (kernelInit.isFailed("oscillate")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            distortAndStyle.renderOscillate(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                amplitude = param(graph, pass.nodeId, "amplitude", 0.01f),
                                frequency = param(graph, pass.nodeId, "frequency", 2f),
                                seed = param(graph, pass.nodeId, "seed", 0f),
                                timeSeconds = ptsUs / 1_000_000f,
                                mode = oscillateMode(pass.modeId),
                                axisLock = param(graph, pass.nodeId, "axisLock", 0f).toInt().coerceIn(0, 3),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("oscillate")
                        }

                        "kinetix.optics" -> {
                            if (kernelInit.isFailed("optics")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            distortAndStyle.renderOptics(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                strength = param(graph, pass.nodeId, "strength", 0.25f),
                                length = param(graph, pass.nodeId, "length", 0.06f),
                                threshold = param(graph, pass.nodeId, "threshold", 0.9f),
                                tintR = param(graph, pass.nodeId, "tint.r", 1f),
                                tintG = param(graph, pass.nodeId, "tint.g", 0.9f),
                                tintB = param(graph, pass.nodeId, "tint.b", 0.7f),
                                lightOriginX = param(graph, pass.nodeId, "lightOrigin", 0.5f),
                                lightOriginY = paramY(graph, pass.nodeId, "lightOrigin", 0.5f),
                                mode = opticsMode(pass.modeId),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("optics")
                        }

                        "kinetix.layer-style" -> {
                            if (kernelInit.isFailed("layerStyle")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            distortAndStyle.renderLayerStyle(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                widthPx = param(graph, pass.nodeId, "width", 0.004f) * viewportHeight,
                                softness = param(graph, pass.nodeId, "softness", 0.002f) * viewportHeight,
                                colorR = param(graph, pass.nodeId, "color.r", 0f),
                                colorG = param(graph, pass.nodeId, "color.g", 0f),
                                colorB = param(graph, pass.nodeId, "color.b", 0f),
                                colorA = param(graph, pass.nodeId, "color.a", 1f),
                                dashOffset = param(graph, pass.nodeId, "dashOffset", 0f),
                                angleDegrees = param(graph, pass.nodeId, "angle", 45f),
                                mode = layerStyleMode(pass.modeId),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("layer-style")
                        }

                        "kinetix.corner-pin" -> {
                            if (kernelInit.isFailed("cornerPin")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val aspect = viewportHeight.toFloat() / viewportWidth
                            val corners =
                                floatArrayOf(
                                    0f + param(graph, pass.nodeId, "topLeft", 0f) * aspect,
                                    0f + paramY(graph, pass.nodeId, "topLeft", 0f),
                                    1f + param(graph, pass.nodeId, "topRight", 0f) * aspect,
                                    0f + paramY(graph, pass.nodeId, "topRight", 0f),
                                    1f + param(graph, pass.nodeId, "bottomRight", 0f) * aspect,
                                    1f + paramY(graph, pass.nodeId, "bottomRight", 0f),
                                    0f + param(graph, pass.nodeId, "bottomLeft", 0f) * aspect,
                                    1f + paramY(graph, pass.nodeId, "bottomLeft", 0f),
                                )
                            val cornerMode = cornerPinMode(pass.modeId)
                            val inverse =
                                when (cornerMode) {
                                    DistortAndStyleKernels.CornerPinMode.PAGE_PEEL,
                                    DistortAndStyleKernels.CornerPinMode.ISOMETRIC,
                                    -> IDENTITY_MAT3

                                    else -> Homography.inverseFromUnitSquare(corners) ?: IDENTITY_MAT3
                                }
                            distortAndStyle.renderCornerPin(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                inverseMatrix3x3 = inverse,
                                mode = cornerMode,
                                perspective = param(graph, pass.nodeId, "perspective", 0f),
                                foldAngleDegrees = param(graph, pass.nodeId, "foldAngle", 0f),
                                foldProgress = param(graph, pass.nodeId, "foldProgress", 0f),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("corner-pin")
                        }

                        "kinetix.copy-background" -> {
                            if (kernelInit.isFailed("distortAndStyle")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            distortAndStyle.renderCopyBackground(
                                currentTexture = currentTexture,
                                underlyingCompositeTextureId = underlyingCompositeTextureId,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                blurRadius = param(graph, pass.nodeId, "blurRadius", 0.015f),
                                tint = param(graph, pass.nodeId, "tint", 0f),
                                liquid = (pass.modeId ?: "copy_background") == "liquid",
                                ior = param(graph, pass.nodeId, "ior", 1.15f),
                                fresnel = param(graph, pass.nodeId, "fresnel", 0.35f),
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("copy-background")
                        }

                        "kinetix.time-fx" -> {
                            if (kernelInit.isFailed("colorAndTime")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val tfMode = pass.modeId ?: "echo"
                            if (tfMode == "datamosh") {
                                colorAndTime.renderDatamosh(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    intensity = param(graph, pass.nodeId, "intensity", 0.5f),
                                    seed = param(graph, pass.nodeId, "seed", 0f),
                                )
                            } else {
                                colorAndTime.renderTimeFx(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    mode = timeFxMode(tfMode),
                                    shutterAngle = param(graph, pass.nodeId, "shutterAngle", 180f),
                                    stepSeconds = param(graph, pass.nodeId, "stepSeconds", 0.1f),
                                    echoCount = param(graph, pass.nodeId, "echoCount", 3f).toInt().coerceIn(1, 32),
                                    timeSeconds = ptsUs / 1_000_000f,
                                    tier = profile.tier,
                                )
                            }
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("time-fx")
                        }

                        "kinetix.particles2d" -> {
                            if (kernelInit.isFailed("particles2D")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            particles2D.render(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                count = param(graph, pass.nodeId, "count", 2000f).toInt().coerceAtLeast(0),
                                timeSeconds = ptsUs / 1_000_000f,
                                seed = param(graph, pass.nodeId, "seed", 0f).toInt(),
                                birthRate = param(graph, pass.nodeId, "birthRate", 100f),
                                lifetime = param(graph, pass.nodeId, "lifetime", 2f),
                                gravity = param(graph, pass.nodeId, "gravity", 9.8f),
                                drag = param(graph, pass.nodeId, "drag", 0.1f),
                                turbulence = param(graph, pass.nodeId, "turbulence", 0f),
                                floorY = param(graph, pass.nodeId, "floorY", 0.85f),
                                restitution = param(graph, pass.nodeId, "restitution", 0.5f),
                                export = export,
                                tier = profile.tier,
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("particles2d")
                        }

                        "kinetix.text2d" -> {
                            if (kernelInit.isFailed("text2D")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            text2D.render(
                                graph = graph,
                                nodeId = pass.nodeId,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                ptsUs = ptsUs,
                                overrides = lastOverrides,
                                timeSeconds = ptsUs / 1_000_000f,
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("text2d")
                        }

                        // ---- Phase 6 integration: Filament 3D stage ----
                        "kinetix.stage3d" -> {
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val stage = stage3dEngine
                            val transparency =
                                Stage3DTransparencyMode.fromSchemaInt(
                                    param(graph, pass.nodeId, "transparencyMode", 0f).toInt(),
                                )
                            val produced =
                                if (stage != null &&
                                    stage.ensureCreated(roiWidth, roiHeight, transparency)
                                ) {
                                    stage.cameraController
                                        .setFov(param(graph, pass.nodeId, "fov", 60f))
                                        .setOrbit(
                                            param(graph, pass.nodeId, "orbitYaw", 0f),
                                            param(graph, pass.nodeId, "orbitPitch", 0f),
                                        ).dollyTo(param(graph, pass.nodeId, "dolly", 0f))
                                    stage.lightRig?.iblIntensity =
                                        param(graph, pass.nodeId, "iblIntensity", 1f)
                                    if (transparency == Stage3DTransparencyMode.WBOIT) {
                                        wboitPass?.begin()
                                    }
                                    val texture = stage.renderStandaloneView(transparency)
                                    if (transparency == Stage3DTransparencyMode.WBOIT) {
                                        wboitPass?.end()
                                    }
                                    texture
                                } else {
                                    0
                                }
                            passThrough.render(
                                inputTexture = if (produced != 0) produced else currentTexture,
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                tileOffsetX = 0f,
                                tileOffsetY = 0f,
                                tileScaleX = 1f,
                                tileScaleY = 1f,
                            )
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("stage3d")
                        }

                        // ---- Phase 6 integration: deterministic 3D particles ----
                        "kinetix.particles3d" -> {
                            if (kernelInit.isFailed("particles3D")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val config =
                                Particles3DConfig(
                                    count = param(graph, pass.nodeId, "count", 1_000f).toInt(),
                                    gravityY = -param(graph, pass.nodeId, "gravity", 9.8f),
                                    turbulence = param(graph, pass.nodeId, "turbulence", 0f),
                                    restitution = param(graph, pass.nodeId, "restitution", 0.5f),
                                    floorY = (0.5f - param(graph, pass.nodeId, "floorY", 0.85f)) * 4f,
                                    seed = param(graph, pass.nodeId, "seed", 0f).toInt(),
                                    initialRadius = 1f,
                                )
                            val timeSeconds = ptsUs / 1_000_000f
                            val solver =
                                particles3DSolverFor(pass.nodeId, config, timeSeconds, export)
                            val positions = solver.positions()
                            val instanceData =
                                FloatArray(solver.count * Particles3DKernel.INSTANCE_FLOATS)
                            for (i in 0 until solver.count) {
                                val base = i * Particles3DKernel.INSTANCE_FLOATS
                                instanceData[base] = positions[i * 3]
                                instanceData[base + 1] = positions[i * 3 + 1]
                                instanceData[base + 2] = positions[i * 3 + 2]
                                instanceData[base + 3] = PARTICLE_POINT_SIZE
                                val hue = (i * 0.6180339f) % 1f
                                instanceData[base + 4] = 0.5f + 0.5f * kotlin.math.cos(hue * 6.2831855f)
                                instanceData[base + 5] = 0.5f + 0.5f * kotlin.math.cos(hue * 6.2831855f + 2.0943952f)
                                instanceData[base + 6] = 0.5f + 0.5f * kotlin.math.cos(hue * 6.2831855f + 4.1887903f)
                                instanceData[base + 7] = 0.85f
                            }
                            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, out.framebufferId)
                            GLES20.glViewport(0, 0, roiWidth, roiHeight)
                            GLES20.glClearColor(0f, 0f, 0f, 0f)
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                            val camera = stage3dEngine?.cameraController ?: fallbackCamera
                            particles3D.render(
                                outputFramebuffer = out.framebufferId,
                                width = roiWidth,
                                height = roiHeight,
                                instanceData = instanceData,
                                count = solver.count,
                                viewMatrix = camera.viewMatrix(),
                                projectionMatrix =
                                    camera.projectionMatrix(roiWidth.toFloat() / roiHeight.coerceAtLeast(1)),
                            )
                            GLES20.glDisable(GLES20.GL_BLEND)
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("particles3d")
                        }

                        // ---- Phase 6 integration: live GLSL sandbox ----
                        "kinetix.glsl-sandbox" -> {
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val node = graph.nodes[pass.nodeId]
                            val glslSource =
                                (node?.inputs?.get(Stage3DAndSimSchemas.GLSL_SOURCE_INPUT) as? NodeInput.Literal)
                                    ?.value
                                    .orEmpty()
                            if (glslSource != lastGlslSource) {
                                lastGlslSource = glslSource
                                if (glslSource.isBlank()) {
                                    onGlslErrors(emptyList())
                                } else {
                                    val compiled = liveGlsl.compile(glslSource)
                                    onGlslErrors(if (compiled) emptyList() else liveGlsl.lastErrors)
                                }
                            }
                            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, out.framebufferId)
                            GLES20.glViewport(0, 0, roiWidth, roiHeight)
                            GLES20.glClearColor(0f, 0f, 0f, 1f)
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, currentTexture)
                            liveGlsl.draw()
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("glsl-sandbox")
                        }

                        "kinetix.composite" -> {
                            if (kernelInit.isFailed("composite")) continue
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val overlay = overlaySource
                            if (overlay == null) {
                                passThrough.render(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    tileOffsetX = 0f,
                                    tileOffsetY = 0f,
                                    tileScaleX = 1f,
                                    tileScaleY = 1f,
                                )
                            } else {
                                composite.render(
                                    baseTexture = currentTexture,
                                    overlayTexture = overlay.textureId,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    opacity = param(graph, pass.nodeId, "opacity", 1f),
                                    overlayExternal = overlay.isExternal,
                                    overlayMatrix = overlay.textureMatrix(),
                                    blendMode = param(graph, pass.nodeId, "blendMode", 0f).toInt(),
                                )
                            }
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("composite")
                        }

                        "kinetix.polygon" -> {
                            val node = graph.nodes[pass.nodeId]
                            val target = DagParamResolver.resolveTargetPolygon(node, lastPolygons)
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            // clear output then draw SDF
                            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, out.framebufferId)
                            GLES20.glViewport(0, 0, roiWidth, roiHeight)
                            GLES20.glClearColor(0f, 0f, 0f, 0f)
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                            if (target != null) {
                                val secondId = (node?.inputs?.get("booleanOtherPolygonId") as? NodeInput.Literal)?.value
                                val second = secondId?.let { lastPolygons[it] }
                                polygonSdf.draw(
                                    shape = target,
                                    second = second,
                                    width = roiWidth,
                                    height = roiHeight,
                                    outputFramebuffer = out.framebufferId,
                                )
                            } else {
                                // no polygon: pass through input
                                passThrough.render(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    tileOffsetX = 0f,
                                    tileOffsetY = 0f,
                                    tileScaleX = 1f,
                                    tileScaleY = 1f,
                                )
                            }
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("polygon")
                        }

                        "kinetix.follow-path" -> {
                            val node = graph.nodes[pass.nodeId]
                            val target = DagParamResolver.resolveTargetPolygon(node, lastPolygons)
                            val out = pool.acquire(roiWidth, roiHeight) ?: return false
                            val mode = node?.modeId ?: "transform"
                            if (target != null && mode == "curve_deform") {
                                val points = PolygonEvaluator.flatten(target)
                                val table = PolygonEvaluator.toArcLengthTable(points)
                                val strength = param(graph, pass.nodeId, "deformStrength", 1f)
                                val version =
                                    (target.polygonId.hashCode().toLong() shl 32) xor target.vertices.size.toLong()
                                curveDeform.render(
                                    table = table,
                                    polygonVersion = version,
                                    deformStrength = strength,
                                    width = roiWidth,
                                    height = roiHeight,
                                    sourceTextureId = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                )
                            } else if (target != null) {
                                // Transform mode: evaluate FollowPathEvaluator (per spec) then pass through.
                                val points = PolygonEvaluator.flatten(target)
                                val table = PolygonEvaluator.toArcLengthTable(points)
                                val progress = param(graph, pass.nodeId, "progress", 0f)
                                val orient = param(graph, pass.nodeId, "orientToPath", 0f) >= 0.5f
                                val rotOffset = param(graph, pass.nodeId, "rotationOffset", 0f)
                                val loopMode = param(graph, pass.nodeId, "loopMode", 0f).toInt()
                                FollowPathEvaluator.evaluate(
                                    table = table,
                                    progress = progress,
                                    orientToPath = orient,
                                    rotationOffsetDegrees = rotOffset,
                                    loopMode = loopMode,
                                )
                                passThrough.render(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    tileOffsetX = 0f,
                                    tileOffsetY = 0f,
                                    tileScaleX = 1f,
                                    tileScaleY = 1f,
                                )
                            } else {
                                passThrough.render(
                                    inputTexture = currentTexture,
                                    outputFramebuffer = out.framebufferId,
                                    width = roiWidth,
                                    height = roiHeight,
                                    tileOffsetX = 0f,
                                    tileOffsetY = 0f,
                                    tileScaleX = 1f,
                                    tileScaleY = 1f,
                                )
                            }
                            currentHandle?.let { pool.release(it) }
                            currentHandle = out
                            currentFramebuffer = out.framebufferId
                            currentTexture = out.textureId
                            checkGl("follow-path")
                        }

                        else -> {
                            Unit
                        }
                    }
                    // A/B split: capture compareNodeId output into a stable FBO (not released per-pass)
                    if (!export && abCompare != null && pass.nodeId == abCompare && currentTexture != 0) {
                        if (compareKeep == null) {
                            compareKeep = pool.acquire(viewportWidth, viewportHeight)
                        }
                        compareKeep?.let { keep ->
                            passThrough.render(
                                inputTexture = currentTexture,
                                outputFramebuffer = keep.framebufferId,
                                width = keep.width,
                                height = keep.height,
                                tileOffsetX = 0f,
                                tileOffsetY = 0f,
                                tileScaleX = 1f,
                                tileScaleY = 1f,
                            )
                        }
                    }
                }
                currentHandle?.let { pool.release(it) }
            }

            // ---- Phase 5B A/B split blit (scissor split into targetFboId; never FBO 0) ----
            if (!export && abCompare != null) {
                val keep = compareKeep
                if (keep != null) {
                    blitAbSplit(
                        targetFboId = targetFboId,
                        compareTextureId = keep.textureId,
                        windowWidth = windowWidth,
                        windowHeight = windowHeight,
                        splitFraction = splitFraction.coerceIn(0f, 1f),
                    )
                }
            }
            return true
        } finally {
            // single release point; removes duplicate manual pool.release(keep)
            compareKeep?.let { pool.release(it) }
            compareKeep = null
        }
    }

    /**
     * A/B split blit: left [splitFraction] keeps main output in [targetFboId];
     * right side scissor-blits compare output. Never hardcodes FBO 0.
     */
    private fun blitAbSplit(
        targetFboId: Int,
        compareTextureId: Int,
        windowWidth: Int,
        windowHeight: Int,
        splitFraction: Float,
    ) {
        if (compareTextureId == 0 || windowWidth <= 0 || windowHeight <= 0) return
        val splitX = (windowWidth * splitFraction).toInt().coerceIn(0, windowWidth)
        if (splitX >= windowWidth) return // nothing on the right
        val quad = abQuad ?: return
        // scissor region = right of splitX; draw compare fullscreen scissored
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFboId)
        GLES20.glViewport(0, 0, windowWidth, windowHeight)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        GLES20.glScissor(splitX, 0, windowWidth - splitX, windowHeight)
        val p = quad.programId
        GLES20.glUseProgram(p)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, compareTextureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uTexture"), 0)
        quad.draw()
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private var abQuad: FullscreenQuadEs3? = null

    private fun initAbQuad(): Boolean {
        val q = FullscreenQuadEs3()
        val ok = q.create(AB_FRAG)
        abQuad = q
        return ok
    }

    private fun initWboitQuad(): Boolean = wboitPass == null || wboitQuad.create()

    /**
     * Deterministic per-node particle solver: rebuilt on config change, stepped
     * by the wall-clock delta between frames (clamped so a seek never explodes).
     */
    private fun particles3DSolverFor(
        nodeId: String,
        config: Particles3DConfig,
        timeSeconds: Float,
        export: Boolean,
    ): Particles3DSolver {
        val existing = particles3DEntries[nodeId]
        if (existing == null || existing.config != config) {
            val solver = Particles3DSolver(config, profile.tier, export)
            particles3DEntries[nodeId] = Particles3DEntry(config, solver, timeSeconds)
            return solver
        }
        val dt = (timeSeconds - existing.lastTimeSeconds).coerceIn(0f, MAX_PARTICLE_STEP_SECONDS)
        if (dt > 0f) existing.solver.step(dt)
        existing.lastTimeSeconds = timeSeconds
        return existing.solver
    }

    /** Destroy the Filament stage (callable before `eglCore.destroy()`; idempotent). */
    fun destroyStage3D() {
        stage3dEngine?.destroy()
    }

    private fun modeIndex(
        modeId: String?,
        vararg modes: String,
    ): Int = modes.indexOf(modeId).coerceAtLeast(0)

    private fun param(
        graph: NodeGraph,
        nodeId: String,
        key: String,
        default: Float,
    ): Float = DagParamResolver.resolve(graph, nodeId, key, default, lastPtsUs, lastOverrides)

    private fun paramY(
        graph: NodeGraph,
        nodeId: String,
        key: String,
        default: Float,
    ): Float = DagParamResolver.resolveY(graph, nodeId, key, default, lastPtsUs, lastOverrides)

    private fun colorSuiteMode(modeId: String?): ColorAndTimeKernels.ColorSuiteMode =
        when (modeId) {
            "cdl" -> ColorAndTimeKernels.ColorSuiteMode.CDL
            "curves" -> ColorAndTimeKernels.ColorSuiteMode.CURVES
            "lut" -> ColorAndTimeKernels.ColorSuiteMode.LUT
            "hsl" -> ColorAndTimeKernels.ColorSuiteMode.HSL
            "duotone" -> ColorAndTimeKernels.ColorSuiteMode.DUOTONE
            else -> ColorAndTimeKernels.ColorSuiteMode.CDL
        }

    private fun keyerMode(modeId: String?): ColorAndTimeKernels.KeyerMode =
        when (modeId) {
            "chroma" -> ColorAndTimeKernels.KeyerMode.CHROMA
            "polyhedral" -> ColorAndTimeKernels.KeyerMode.POLYHEDRAL
            "luma" -> ColorAndTimeKernels.KeyerMode.LUMA
            "difference" -> ColorAndTimeKernels.KeyerMode.DIFFERENCE
            "color_range" -> ColorAndTimeKernels.KeyerMode.COLOR_RANGE
            else -> ColorAndTimeKernels.KeyerMode.CHROMA
        }

    private fun timeFxMode(modeId: String?): ColorAndTimeKernels.TimeFxMode =
        when (modeId) {
            "echo" -> ColorAndTimeKernels.TimeFxMode.ECHO
            "freeze" -> ColorAndTimeKernels.TimeFxMode.FREEZE
            "motion_blur" -> ColorAndTimeKernels.TimeFxMode.MOTION_BLUR
            "strobe" -> ColorAndTimeKernels.TimeFxMode.STROBE
            "slit_scan" -> ColorAndTimeKernels.TimeFxMode.SLIT_SCAN
            else -> ColorAndTimeKernels.TimeFxMode.ECHO
        }

    private fun tileMode(modeId: String?): DistortAndStyleKernels.TileMode =
        when (modeId) {
            "mirror" -> DistortAndStyleKernels.TileMode.MIRROR
            "repeat" -> DistortAndStyleKernels.TileMode.REPEAT
            "kaleidoscope" -> DistortAndStyleKernels.TileMode.KALEIDOSCOPE
            "brick" -> DistortAndStyleKernels.TileMode.BRICK
            "hex" -> DistortAndStyleKernels.TileMode.HEX
            "repeater" -> DistortAndStyleKernels.TileMode.REPEATER
            else -> DistortAndStyleKernels.TileMode.MIRROR
        }

    private fun oscillateMode(modeId: String?): DistortAndStyleKernels.OscillateMode =
        when (modeId) {
            "oscillate" -> DistortAndStyleKernels.OscillateMode.OSCILLATE
            "wave" -> DistortAndStyleKernels.OscillateMode.WAVE
            "pendulum" -> DistortAndStyleKernels.OscillateMode.PENDULUM
            "perlin" -> DistortAndStyleKernels.OscillateMode.PERLIN
            "beat" -> DistortAndStyleKernels.OscillateMode.BEAT
            "z_bounce" -> DistortAndStyleKernels.OscillateMode.Z_BOUNCE
            "auto_shake" -> DistortAndStyleKernels.OscillateMode.AUTO_SHAKE
            else -> DistortAndStyleKernels.OscillateMode.OSCILLATE
        }

    private fun vectorifyMode(modeId: String?): DistortAndStyleKernels.VectorifyMode =
        when (modeId) {
            "cel" -> DistortAndStyleKernels.VectorifyMode.CEL
            "halftone" -> DistortAndStyleKernels.VectorifyMode.HALFTONE
            "sobel" -> DistortAndStyleKernels.VectorifyMode.SOBEL
            "mosaic" -> DistortAndStyleKernels.VectorifyMode.MOSAIC
            "posterize" -> DistortAndStyleKernels.VectorifyMode.POSTERIZE
            "stylize" -> DistortAndStyleKernels.VectorifyMode.STYLIZE
            else -> DistortAndStyleKernels.VectorifyMode.STYLIZE
        }

    private fun layerStyleMode(modeId: String?): DistortAndStyleKernels.LayerStyleMode =
        when (modeId) {
            "stroke", "outline" -> DistortAndStyleKernels.LayerStyleMode.STROKE
            "bevel", "emboss" -> DistortAndStyleKernels.LayerStyleMode.BEVEL
            "shadow", "drop_shadow" -> DistortAndStyleKernels.LayerStyleMode.SHADOW
            "trim" -> DistortAndStyleKernels.LayerStyleMode.TRIM
            "long_shadow" -> DistortAndStyleKernels.LayerStyleMode.LONG_SHADOW
            else -> DistortAndStyleKernels.LayerStyleMode.SHADOW
        }

    private fun cornerPinMode(modeId: String?): DistortAndStyleKernels.CornerPinMode =
        when (modeId) {
            "corner_pin" -> DistortAndStyleKernels.CornerPinMode.CORNER_PIN
            "card3d" -> DistortAndStyleKernels.CornerPinMode.CARD3D
            "page_peel" -> DistortAndStyleKernels.CornerPinMode.PAGE_PEEL
            "isometric" -> DistortAndStyleKernels.CornerPinMode.ISOMETRIC
            else -> DistortAndStyleKernels.CornerPinMode.CORNER_PIN
        }

    private fun opticsMode(modeId: String?): DistortAndStyleKernels.OpticsMode =
        when (modeId) {
            "god_rays" -> DistortAndStyleKernels.OpticsMode.GOD_RAYS
            "anamorphic" -> DistortAndStyleKernels.OpticsMode.ANAMORPHIC
            "chromatic_aberration" -> DistortAndStyleKernels.OpticsMode.CHROMATIC_ABERRATION
            "barrel" -> DistortAndStyleKernels.OpticsMode.BARREL
            "fisheye" -> DistortAndStyleKernels.OpticsMode.FISHEYE
            "sweep" -> DistortAndStyleKernels.OpticsMode.SWEEP
            else -> DistortAndStyleKernels.OpticsMode.GOD_RAYS
        }

    private fun checkGl(stage: String) {
        val error = GLES20.glGetError()
        if (error != GLES20.GL_NO_ERROR) {
            Log.w(TAG, "$stage GL error 0x${Integer.toHexString(error)}")
        }
    }

    private fun blitToWindow(
        framebuffer: Int,
        tile: TilePlan,
        viewportWidth: Int,
        viewportHeight: Int,
        windowWidth: Int,
        windowHeight: Int,
        targetFboId: Int = 0,
    ) {
        // uniform aspect-preserving fit; letterbox/pillarbox centered with opaque black bars
        val fitRect = computeLetterboxViewport(viewportWidth, viewportHeight, windowWidth, windowHeight)
        val scale = fitRect.fit
        val padX = fitRect.padX
        val padY = fitRect.padY
        val dstX0 = (tile.output.left * scale + padX).toInt()
        val dstY0 = (tile.output.top * scale + padY).toInt()
        val dstX1 = (tile.output.right * scale + padX).toInt()
        val dstY1 = (tile.output.bottom * scale + padY).toInt()
        val roi = tile.requiredRoI
        val sourceX0 = (tile.output.left - roi.left).toInt().coerceAtLeast(0)
        val sourceY0 = (tile.output.top - roi.top).toInt().coerceAtLeast(0)
        val sourceX1 = (sourceX0 + tile.output.width.toInt()).coerceAtMost(roi.width.toInt())
        val sourceY1 = (sourceY0 + tile.output.height.toInt()).coerceAtMost(roi.height.toInt())
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glViewport(0, 0, windowWidth, windowHeight)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, framebuffer)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, targetFboId)
        // Per-tile clear removed: render() already cleared targetFboId once before the tile loop;
        // clearing here would wipe previously-blitted tiles on multi-tile 4K/Tier-3 plans while
        // the initial single clear keeps black letterbox/pillarbox bars intact.
        GLES30.glBlitFramebuffer(
            sourceX0,
            sourceY0,
            sourceX1,
            sourceY1,
            dstX0,
            dstY0,
            dstX1,
            dstY1,
            GLES20.GL_COLOR_BUFFER_BIT,
            GLES20.GL_LINEAR,
        )
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 0)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
    }

    override fun close() {
        passThrough.release()
        externalPassThrough.release()
        colorSuite.release()
        blur.release()
        tiles.release()
        glow.release()
        warp.release()
        glitch.release()
        vectorify.release()
        keyer.release()
        oscillate.release()
        optics.release()
        layerStyle.release()
        cornerPin.release()
        composite.release()
        polygonSdf.release()
        curveDeform.release()
        onionSkinPass.release()
        loupeOverlayPass.release()
        phase4Quad.release()
        // ---- Phase 5B release EVERY new kernel ----
        blurAndGlow.release()
        distortAndStyle.release()
        colorAndTime.release()
        particles2D.release()
        text2D.release()
        // ---- Phase 6: 3D stage (Filament + GL), particles, live GLSL, WBOIT ----
        stage3dEngine?.destroy()
        particles3D.release()
        particles3DEntries.clear()
        liveGlsl.release()
        wboitQuad.release()
        abQuad?.release()
        abQuad = null
        overlaySource?.release()
        source.release()
    }

    /** Flush transient Phase 5B caches (TimeFX ring + datamosh + glyph atlas) and Phase 6 3D caches. */
    fun trimCaches() {
        colorAndTime.trimCaches()
        text2D.trimCaches()
        particles3D.trimCaches()
        particles3DEntries.clear()
        stage3dEngine?.trimCaches()
    }

    companion object {
        private const val TAG = "KinetixDagExecutor"
        private val IDENTITY_MAT3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        private const val AB_FRAG = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uTexture;
void main(){ fragColor = texture(uTexture, vUv); }
"""
        private const val OVERLAY_INPUT_ID = "overlay-input"
        private const val MAX_PARTICLE_STEP_SECONDS = 0.1f
        private const val PARTICLE_POINT_SIZE = 0.02f
    }
}

/** Centered letterbox/pillarbox destination rect with uniform aspect-preserving fit. */
data class LetterboxViewport(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val padX: Int,
    val padY: Int,
    val fit: Float,
)

/**
 * Compute a uniform aspect-preserving fit scale
 * `fit = minOf(windowWidth / viewportWidth, windowHeight / viewportHeight)`
 * with centered [LetterboxViewport.padX]/[LetterboxViewport.padY]; bars are opaque black.
 * Pure helper (no GL calls).
 */
fun computeLetterboxViewport(
    viewportWidth: Int,
    viewportHeight: Int,
    windowWidth: Int,
    windowHeight: Int,
): LetterboxViewport {
    val vw = viewportWidth.coerceAtLeast(1)
    val vh = viewportHeight.coerceAtLeast(1)
    val ww = windowWidth.coerceAtLeast(0)
    val wh = windowHeight.coerceAtLeast(0)
    val fit = minOf(ww.toFloat() / vw, wh.toFloat() / vh).coerceAtLeast(0f)
    val drawnWidth = (vw * fit).toInt()
    val drawnHeight = (vh * fit).toInt()
    val padX = ((ww - drawnWidth) / 2).coerceAtLeast(0)
    val padY = ((wh - drawnHeight) / 2).coerceAtLeast(0)
    return LetterboxViewport(
        x = padX,
        y = padY,
        width = drawnWidth,
        height = drawnHeight,
        padX = padX,
        padY = padY,
        fit = fit,
    )
}

/**
 * Pure-Kotlin tracker for optional kernel initialization (JVM-unit-testable).
 * A failed or throwing initializer is recorded by name and never aborts core
 * initialization; required kernels stay outside this tracker on purpose.
 */
class OptionalKernelInitTracker {
    private val failed = linkedSetOf<String>()

    /** Read-only snapshot: later failures never mutate an already-returned set. */
    val failedKernels: Set<String> get() = failed.toSet()

    fun isFailed(name: String): Boolean = name in failed

    fun initOptional(
        name: String,
        block: () -> Boolean,
    ): Boolean {
        val ok = runCatching(block).getOrDefault(false)
        if (!ok) failed += name
        return ok
    }
}
