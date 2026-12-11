/*
 * Kinetix3D Studio — engine-render
 * Phase 2 DAG executor: walks the planner order, dispatches each pass through
 * [NodePassRegistry] to the ColorSuite/Blur/... kernels via the FBO pool, and
 * blits each tile to the window.
 */

package com.kinetix3d.render

import android.opengl.GLES20
import android.opengl.GLES30
import android.util.Log
import com.kinetix3d.evaluator.FollowPathEvaluator
import com.kinetix3d.evaluator.PolygonEvaluator
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.GpuCodecQuirks
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransformEdgeMode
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
import com.kinetix3d.render.stage3d.AlphaOverCompositePass
import com.kinetix3d.render.stage3d.Camera3DController
import com.kinetix3d.render.stage3d.CompositeQuad
import com.kinetix3d.render.stage3d.Stage3DEngine
import com.kinetix3d.render.stage3d.Stage3DTransparencyMode
import com.kinetix3d.render.stage3d.WboitPass
import com.kinetix3d.render.text.Text2DKernel
import kotlin.math.abs

class DagRenderExecutor(
    private val pool: ReferenceCountedFboPool,
    private val source: SourceTexture,
    private val overlaySource: SourceTexture? = null,
    private val eglCore: EglCore? = null,
    private val profile: DeviceCapabilityProfile = DeviceCapabilityProfile.tier2Default(),
    private val quirks: GpuCodecQuirks = GpuCodecQuirks(),
    private val onGlslErrors: (List<GlslError>) -> Unit = {},
    private val injectedStage3dEngine: Stage3DEngine? = null,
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
    private val clipTransformKernel = ClipTransformKernel()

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
    private val stage3dEngine: Stage3DEngine? =
        injectedStage3dEngine ?: eglCore?.let { Stage3DEngine(it, profile, quirks) }
    private val ownsStage3dEngine: Boolean = injectedStage3dEngine == null
    private var alphaOverPassInstance: AlphaOverCompositePass? = null
    private var stage3dFrameCounter: Int = 0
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

    private val kernelInit = OptionalKernelInitTracker()

    /** Single reusable pass context: updated per tile/pass, never reallocated. */
    private val passContext = NodePassContext()

    /**
     * Immutable schema dispatch table built once. Every schema the planner can emit is
     * registered; unknown IDs are no-ops.
     */
    private val nodePassRegistry: NodePassRegistry =
        NodePassRegistry(
            mapOf(
                NodePassSchemaIds.GROUP_INPUT to NodePassHandler { ctx -> execGroupInput(ctx) },
                NodePassSchemaIds.GROUP_OUTPUT to NodePassHandler { ctx -> execGroupOutput(ctx) },
                NodePassSchemaIds.COLOR_SUITE to NodePassHandler { ctx -> execColorSuite(ctx) },
                NodePassSchemaIds.TILES to NodePassHandler { ctx -> execTiles(ctx) },
                NodePassSchemaIds.BLUR to NodePassHandler { ctx -> execBlur(ctx) },
                NodePassSchemaIds.GLOW to NodePassHandler { ctx -> execGlow(ctx) },
                NodePassSchemaIds.WARP to NodePassHandler { ctx -> execWarp(ctx) },
                NodePassSchemaIds.GLITCH to NodePassHandler { ctx -> execGlitch(ctx) },
                NodePassSchemaIds.VECTORIFY to NodePassHandler { ctx -> execVectorify(ctx) },
                NodePassSchemaIds.KEYER to NodePassHandler { ctx -> execKeyer(ctx) },
                NodePassSchemaIds.OSCILLATE to NodePassHandler { ctx -> execOscillate(ctx) },
                NodePassSchemaIds.OPTICS to NodePassHandler { ctx -> execOptics(ctx) },
                NodePassSchemaIds.LAYER_STYLE to NodePassHandler { ctx -> execLayerStyle(ctx) },
                NodePassSchemaIds.CORNER_PIN to NodePassHandler { ctx -> execCornerPin(ctx) },
                NodePassSchemaIds.COPY_BACKGROUND to NodePassHandler { ctx -> execCopyBackground(ctx) },
                NodePassSchemaIds.TIME_FX to NodePassHandler { ctx -> execTimeFx(ctx) },
                NodePassSchemaIds.PARTICLES2D to NodePassHandler { ctx -> execParticles2D(ctx) },
                NodePassSchemaIds.TEXT2D to NodePassHandler { ctx -> execText2D(ctx) },
                NodePassSchemaIds.STAGE3D to NodePassHandler { ctx -> execStage3D(ctx) },
                NodePassSchemaIds.PARTICLES3D to NodePassHandler { ctx -> execParticles3D(ctx) },
                NodePassSchemaIds.GLSL_SANDBOX to NodePassHandler { ctx -> execGlslSandbox(ctx) },
                NodePassSchemaIds.COMPOSITE to NodePassHandler { ctx -> execComposite(ctx) },
                NodePassSchemaIds.POLYGON to NodePassHandler { ctx -> execPolygon(ctx) },
                NodePassSchemaIds.FOLLOW_PATH to NodePassHandler { ctx -> execFollowPath(ctx) },
            ),
        )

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
        initOptional("clipTransform") { clipTransformKernel.initialize() }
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
        clipTransform: TransformBlock = TransformBlock(),
        activeClipId: String = "",
        clipLocalPtsUs: Long = ptsUs,
        overlayClipTransform: TransformBlock = TransformBlock(),
        overlayClipId: String = "",
        overlayClipLocalPtsUs: Long = overlayPtsUs,
        transparentBackground: Boolean = false,
    ): Boolean {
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
        GLES20.glClearColor(0f, 0f, 0f, if (transparentBackground) 0f else 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        // A/B split capture target (never FBO 0)
        val abCompare = compareNodeId
        var compareKeep: ReferenceCountedFboPool.Handle? = null
        // Phase 5B hardening: compareKeep is ALWAYS released exactly once in finally,
        // even on early pool.acquire(...) == null / early-return paths (no leak, no double-release).
        try {
            val ctx = passContext
            val completed =
                runTilesGuarded(
                    tiles = plan.tiles,
                    ctx = ctx,
                    releaseHandle = { pool.release(it) },
                ) { tile ->
                    bindTile(
                        ctx = ctx,
                        plan = plan,
                        graph = graph,
                        tile = tile,
                        viewportWidth = viewportWidth,
                        viewportHeight = viewportHeight,
                        windowWidth = windowWidth,
                        windowHeight = windowHeight,
                        ptsUs = ptsUs,
                        overlayPtsUs = overlayPtsUs,
                        targetFboId = targetFboId,
                        underlyingCompositeTextureId = underlyingCompositeTextureId,
                        polygons = polygons,
                        overrides = overrides,
                        clipTransform = clipTransform,
                        activeClipId = activeClipId,
                        clipLocalPtsUs = clipLocalPtsUs,
                        overlayClipTransform = overlayClipTransform,
                        overlayClipId = overlayClipId,
                        overlayClipLocalPtsUs = overlayClipLocalPtsUs,
                        profile = profile,
                        export = export,
                    )
                    for (pass in plan.passes) {
                        ctx.pass = pass
                        ctx.skipped = false
                        if (!nodePassRegistry.execute(ctx)) return@runTilesGuarded false
                        // A/B split: capture compareNodeId output into a stable FBO (not released per-pass)
                        if (!ctx.skipped && !export && abCompare != null &&
                            pass.nodeId == abCompare && ctx.currentTexture != 0
                        ) {
                            if (compareKeep == null) {
                                compareKeep = pool.acquire(viewportWidth, viewportHeight)
                            }
                            compareKeep?.let { keep ->
                                passThrough.render(
                                    inputTexture = ctx.currentTexture,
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
                    true
                }
            if (!completed) return false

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

    /** Binds per-render + per-tile fields on the reusable context. */
    private fun bindTile(
        ctx: NodePassContext,
        plan: RenderPlan,
        graph: NodeGraph,
        tile: TilePlan,
        viewportWidth: Int,
        viewportHeight: Int,
        windowWidth: Int,
        windowHeight: Int,
        ptsUs: Long,
        overlayPtsUs: Long,
        targetFboId: Int,
        underlyingCompositeTextureId: Int,
        polygons: Map<String, PolygonShape>,
        overrides: TransientOverrideMap,
        clipTransform: TransformBlock,
        activeClipId: String,
        clipLocalPtsUs: Long = ptsUs,
        overlayClipTransform: TransformBlock = TransformBlock(),
        overlayClipId: String = "",
        overlayClipLocalPtsUs: Long = overlayPtsUs,
        profile: DeviceCapabilityProfile,
        export: Boolean,
    ) {
        val roi = tile.requiredRoI
        val roiWidth = roi.width.toInt().coerceAtLeast(1)
        val roiHeight = roi.height.toInt().coerceAtLeast(1)
        ctx.plan = plan
        ctx.graph = graph
        ctx.tile = tile
        ctx.roiWidth = roiWidth
        ctx.roiHeight = roiHeight
        ctx.offsetX = roi.left / viewportWidth
        ctx.offsetY = roi.top / viewportHeight
        ctx.scaleX = roiWidth.toFloat() / viewportWidth
        ctx.scaleY = roiHeight.toFloat() / viewportHeight
        ctx.viewportWidth = viewportWidth
        ctx.viewportHeight = viewportHeight
        ctx.windowWidth = windowWidth
        ctx.windowHeight = windowHeight
        ctx.ptsUs = ptsUs
        ctx.overlayPtsUs = overlayPtsUs
        ctx.targetFboId = targetFboId
        ctx.underlyingCompositeTextureId = underlyingCompositeTextureId
        ctx.polygons = polygons
        ctx.overrides = overrides
        ctx.clipTransform = clipTransform
        ctx.activeClipId = activeClipId
        ctx.clipLocalPtsUs = clipLocalPtsUs
        ctx.overlayClipTransform = overlayClipTransform
        ctx.overlayClipId = overlayClipId
        ctx.overlayClipLocalPtsUs = overlayClipLocalPtsUs
        ctx.profile = profile
        ctx.export = export
        ctx.currentFramebuffer = 0
        ctx.currentTexture = source.textureId
        ctx.currentHandle = null
    }

    /** Releases a previous pass output (if any) and adopts [out]. */
    private fun adoptOutput(
        ctx: NodePassContext,
        out: ReferenceCountedFboPool.Handle,
    ) {
        ctx.currentHandle?.let { pool.release(it) }
        ctx.currentHandle = out
        ctx.currentFramebuffer = out.framebufferId
        ctx.currentTexture = out.textureId
    }

    /** Marks a pass skipped (failed optional kernel) while keeping the frame alive. */
    private fun skip(ctx: NodePassContext): Boolean {
        ctx.skipped = true
        return true
    }

    // ---- Handlers ---------------------------------------------------------

    private fun execGroupInput(ctx: NodePassContext): Boolean {
        if (ctx.pass.nodeId == OVERLAY_INPUT_ID) return true
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        val sourceReady = !source.isExternal || source.isFrameReady
        // TASK-008A §1: Fit/Contain scaling so a source whose aspect differs
        // from the composition viewport renders UNSTRETCHED (black
        // pillarbox/letterbox outside [0,1]^2). Multi-tile-safe: the source
        // is first sampled UNCROPPED into [out], then the fit UV matrix is
        // applied per tile (tile coords folded into buildUvMatrix), so a
        // tiled frame is never double-cropped. Unknown source dims (0)
        // yield (1f, 1f) and take the legacy single-pass path unchanged.
        val (fitScaleX, fitScaleY) =
            AspectFitMath.computeAspectFitScale(
                srcW = source.sourceWidth,
                srcH = source.sourceHeight,
                compW = ctx.viewportWidth,
                compH = ctx.viewportHeight,
            )
        val needsAspectFit =
            sourceReady &&
                (abs(fitScaleX - 1f) > 0.005f || abs(fitScaleY - 1f) > 0.005f) &&
                !kernelInit.isFailed("clipTransform")
        if (!sourceReady) {
            // never sample an unlatched OES texture: clear output FBO to opaque black
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, out.framebufferId)
            GLES20.glViewport(0, 0, ctx.roiWidth, ctx.roiHeight)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            adoptOutput(ctx, out)
            checkGl("group-input-not-ready")
            return true
        }
        if (needsAspectFit) {
            // 1) Sample the FULL uncropped source into `out`.
            if (source.isExternal) {
                externalPassThrough.render(
                    inputTexture = source.textureId,
                    outputFramebuffer = out.framebufferId,
                    width = ctx.roiWidth,
                    height = ctx.roiHeight,
                    tileOffsetX = 0f,
                    tileOffsetY = 0f,
                    tileScaleX = 1f,
                    tileScaleY = 1f,
                    textureMatrix = source.textureMatrix(),
                    hdrMode = source.hdrMode,
                )
            } else {
                passThrough.render(
                    inputTexture = source.textureId,
                    outputFramebuffer = out.framebufferId,
                    width = ctx.roiWidth,
                    height = ctx.roiHeight,
                    tileOffsetX = 0f,
                    tileOffsetY = 0f,
                    tileScaleX = 1f,
                    tileScaleY = 1f,
                )
            }
            // 2) Fit pass into a second FBO; on pool exhaustion drop `out`.
            val fitted =
                pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: run {
                    pool.release(out)
                    return false
                }
            // 3) Fit/Contain UV matrix with this tile's coordinates folded in.
            val uvMatrix =
                ClipTransformMath.buildUvMatrix(
                    ResolvedClipTransform(scaleX = fitScaleX, scaleY = fitScaleY),
                    aspectRatio =
                        ctx.viewportWidth.toFloat() / ctx.viewportHeight.toFloat().coerceAtLeast(1f),
                    tileOffsetX = ctx.offsetX,
                    tileOffsetY = ctx.offsetY,
                    tileScaleX = if (ctx.scaleX > 0f) ctx.scaleX else 1f,
                    tileScaleY = if (ctx.scaleY > 0f) ctx.scaleY else 1f,
                )
            clipTransformKernel.draw(
                sourceTexture = out.textureId,
                outputFramebuffer = fitted.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                uvMatrix = uvMatrix,
                opacity = 1f,
                edgeMode = TransformEdgeMode.TRANSPARENT.ordinal,
            )
            // 4) Release the uncropped intermediate and adopt the fitted frame.
            pool.release(out)
            adoptOutput(ctx, fitted)
            checkGl("group-input")
            return true
        }
        if (source.isExternal) {
            externalPassThrough.render(
                inputTexture = source.textureId,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = ctx.offsetX,
                tileOffsetY = ctx.offsetY,
                tileScaleX = ctx.scaleX,
                tileScaleY = ctx.scaleY,
                textureMatrix = source.textureMatrix(),
                hdrMode = source.hdrMode,
            )
        } else {
            passThrough.render(
                inputTexture = source.textureId,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = ctx.offsetX,
                tileOffsetY = ctx.offsetY,
                tileScaleX = ctx.scaleX,
                tileScaleY = ctx.scaleY,
            )
        }
        adoptOutput(ctx, out)
        checkGl("group-input")
        return true
    }

    private fun execGroupOutput(ctx: NodePassContext): Boolean {
        if (ctx.currentFramebuffer != 0) {
            val resolved =
                ClipTransformMath.resolveTransform(
                    ctx.clipTransform,
                    ctx.overrides,
                    ctx.activeClipId,
                    ctx.clipLocalPtsUs,
                )
            if (!ClipTransformMath.isIdentity(resolved) && !kernelInit.isFailed("clipTransform")) {
                val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
                clipTransformKernel.draw(
                    ctx.currentTexture,
                    out.framebufferId,
                    ctx.roiWidth,
                    ctx.roiHeight,
                    ClipTransformMath.buildUvMatrix(
                        resolved,
                        aspectRatio = ctx.viewportWidth.toFloat() / ctx.viewportHeight.toFloat().coerceAtLeast(1f),
                        tileOffsetX = ctx.offsetX,
                        tileOffsetY = ctx.offsetY,
                        tileScaleX = if (ctx.scaleX > 0f) ctx.scaleX else 1f,
                        tileScaleY = if (ctx.scaleY > 0f) ctx.scaleY else 1f,
                    ),
                    opacity = resolved.opacity,
                    edgeMode = resolved.edgeMode,
                )
                adoptOutput(ctx, out)
                checkGl("clip-transform")
            }
            blitToWindow(
                framebuffer = ctx.currentFramebuffer,
                tile = ctx.tile,
                viewportWidth = ctx.viewportWidth,
                viewportHeight = ctx.viewportHeight,
                windowWidth = ctx.windowWidth,
                windowHeight = ctx.windowHeight,
                targetFboId = ctx.targetFboId,
            )
            checkGl("group-output")
        }
        return true
    }

    private fun execColorSuite(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("colorSuite")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        colorAndTime.renderColorSuite(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            contrast = ctx.param(ctx.pass.nodeId, "contrast", 1f),
            saturation = ctx.param(ctx.pass.nodeId, "saturation", 1f),
            temperature = ctx.param(ctx.pass.nodeId, "temperature", 0f),
            exposure = ctx.param(ctx.pass.nodeId, "exposure", 0f),
            mode = colorSuiteMode(ctx.pass.modeId),
            shadowColorR = ctx.param(ctx.pass.nodeId, "shadowColor.r", 0f),
            shadowColorG = ctx.param(ctx.pass.nodeId, "shadowColor.g", 0f),
            shadowColorB = ctx.param(ctx.pass.nodeId, "shadowColor.b", 0f),
            shadowColorA = ctx.param(ctx.pass.nodeId, "shadowColor.a", 1f),
            highlightColorR = ctx.param(ctx.pass.nodeId, "highlightColor.r", 1f),
            highlightColorG = ctx.param(ctx.pass.nodeId, "highlightColor.g", 1f),
            highlightColorB = ctx.param(ctx.pass.nodeId, "highlightColor.b", 1f),
            highlightColorA = ctx.param(ctx.pass.nodeId, "highlightColor.a", 1f),
            tint = ctx.param(ctx.pass.nodeId, "tint", 0f),
            liftR = ctx.param(ctx.pass.nodeId, "lift.r", 0f),
            liftG = ctx.param(ctx.pass.nodeId, "lift.g", 0f),
            liftB = ctx.param(ctx.pass.nodeId, "lift.b", 0f),
            liftA = ctx.param(ctx.pass.nodeId, "lift.a", 1f),
            gammaR = ctx.param(ctx.pass.nodeId, "gamma.r", 0.5f),
            gammaG = ctx.param(ctx.pass.nodeId, "gamma.g", 0.5f),
            gammaB = ctx.param(ctx.pass.nodeId, "gamma.b", 0.5f),
            gammaA = ctx.param(ctx.pass.nodeId, "gamma.a", 1f),
            gainR = ctx.param(ctx.pass.nodeId, "gain.r", 1f),
            gainG = ctx.param(ctx.pass.nodeId, "gain.g", 1f),
            gainB = ctx.param(ctx.pass.nodeId, "gain.b", 1f),
            gainA = ctx.param(ctx.pass.nodeId, "gain.a", 1f),
            offset = ctx.param(ctx.pass.nodeId, "offset", 0f),
            lutPreset = ctx.param(ctx.pass.nodeId, "lutPreset", 0f).toInt().coerceIn(0, 6),
            lutIntensity = ctx.param(ctx.pass.nodeId, "lutIntensity", 1f),
            curveShadows = ctx.param(ctx.pass.nodeId, "curveShadows", 0.25f),
            curveMidtones = ctx.param(ctx.pass.nodeId, "curveMidtones", 0.5f),
            curveHighlights = ctx.param(ctx.pass.nodeId, "curveHighlights", 0.75f),
            hueShift = ctx.param(ctx.pass.nodeId, "hueShift", 0f),
            lumaShift = ctx.param(ctx.pass.nodeId, "lumaShift", 0f),
            lutCubeText =
                (
                    ctx.graph.nodes[ctx.pass.nodeId]
                        ?.inputs
                        ?.get("lutCubeData") as? NodeInput.Literal
                )?.value,
        )
        adoptOutput(ctx, out)
        checkGl("color-suite")
        return true
    }

    private fun execTiles(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("tiles")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        distortAndStyle.renderTiles(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            gridX = ctx.param(ctx.pass.nodeId, "gridX", 3f),
            gridY = ctx.param(ctx.pass.nodeId, "gridY", 3f),
            angleDegrees = ctx.param(ctx.pass.nodeId, "angle", 0f),
            offsetVertically = ctx.param(ctx.pass.nodeId, "offsetVertically", 0f) >= 0.5f,
            phase = ctx.param(ctx.pass.nodeId, "phase", 0f),
            mode = tileMode(ctx.pass.modeId),
        )
        adoptOutput(ctx, out)
        checkGl("tiles")
        return true
    }

    private fun execBlur(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("blur")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        val radiusPx = ctx.param(ctx.pass.nodeId, "radius", 0.02f) * ctx.viewportHeight
        val quality = ctx.param(ctx.pass.nodeId, "quality", 2f).toInt().coerceIn(1, 4)
        val ok =
            when (ctx.pass.modeId ?: "gaussian") {
                "kawase" -> {
                    blurAndGlow.renderKawase(
                        inputTexture = ctx.currentTexture,
                        outputFramebuffer = out.framebufferId,
                        pool = pool,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        radiusPx = radiusPx,
                        mipLevels = ctx.param(ctx.pass.nodeId, "mipLevels", 4f).toInt().coerceIn(1, 6),
                    )
                }

                "bokeh_dof" -> {
                    blurAndGlow.renderBokeh(
                        inputTexture = ctx.currentTexture,
                        outputFramebuffer = out.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        radiusPx = radiusPx,
                        apertureBlades = ctx.param(ctx.pass.nodeId, "apertureBlades", 6f).toInt().coerceIn(5, 8),
                        export = ctx.export,
                    )
                    true
                }

                "directional_motion" -> {
                    blurAndGlow.renderDirectional(
                        inputTexture = ctx.currentTexture,
                        outputFramebuffer = out.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        radiusPx = radiusPx,
                        angleDegrees = ctx.param(ctx.pass.nodeId, "angle", 0f),
                        mode = BlurAndGlowKernels.BlurMode.DIRECTIONAL,
                        quality = quality,
                    )
                    true
                }

                "radial_zoom" -> {
                    blurAndGlow.renderRadial(
                        inputTexture = ctx.currentTexture,
                        outputFramebuffer = out.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        radiusPx = radiusPx,
                        mode = BlurAndGlowKernels.BlurMode.ZOOM,
                        quality = quality,
                    )
                    true
                }

                "radial_spin" -> {
                    blurAndGlow.renderRadial(
                        inputTexture = ctx.currentTexture,
                        outputFramebuffer = out.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        radiusPx = radiusPx,
                        mode = BlurAndGlowKernels.BlurMode.RADIAL,
                        quality = quality,
                    )
                    true
                }

                "surface_bilateral" -> {
                    blurAndGlow.renderSurface(
                        inputTexture = ctx.currentTexture,
                        outputFramebuffer = out.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        radiusPx = radiusPx,
                        edgeThreshold = 0.1f,
                        quality = quality,
                    )
                    true
                }

                "box" -> {
                    blurAndGlow.renderDirectional(
                        inputTexture = ctx.currentTexture,
                        outputFramebuffer = out.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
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
                        inputTexture = ctx.currentTexture,
                        outputFramebuffer = out.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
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
            return false
        }
        adoptOutput(ctx, out)
        checkGl("blur")
        return true
    }

    private fun execGlow(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("glow")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        val glowMode = ctx.pass.modeId ?: "optical_mip"
        val ok =
            blurAndGlow.renderGlow(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                pool = pool,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                threshold = ctx.param(ctx.pass.nodeId, "threshold", 0.8f),
                intensity = ctx.param(ctx.pass.nodeId, "intensity", 1f),
                radiusPx = ctx.param(ctx.pass.nodeId, "radius", 0.03f) * ctx.viewportHeight,
                mipLevels = ctx.param(ctx.pass.nodeId, "mipLevels", 6f).toInt().coerceIn(1, 6),
                tintR = ctx.param(ctx.pass.nodeId, "tint.r", 1f),
                tintG = ctx.param(ctx.pass.nodeId, "tint.g", 1f),
                tintB = ctx.param(ctx.pass.nodeId, "tint.b", 1f),
                tintA = ctx.param(ctx.pass.nodeId, "tint.a", 1f),
                saber = glowMode == "saber",
            )
        if (!ok) {
            pool.release(out)
            return false
        }
        adoptOutput(ctx, out)
        checkGl("glow")
        return true
    }

    private fun execWarp(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("warp")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        warp.render(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            amplitude = ctx.param(ctx.pass.nodeId, "amplitude", 0.02f),
            frequency = ctx.param(ctx.pass.nodeId, "frequency", 4f),
            seed = ctx.param(ctx.pass.nodeId, "seed", 0f),
            timeSeconds = ctx.ptsUs / 1_000_000f,
            mode =
                modeIndex(
                    ctx.pass.modeId,
                    "turbulent",
                    "displace_map",
                    "wave",
                    "swirl",
                    "bulge",
                    "bezier_mesh",
                    "liquify",
                ),
        )
        adoptOutput(ctx, out)
        checkGl("warp")
        return true
    }

    private fun execGlitch(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("glitch")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        if (ctx.pass.modeId == "datamosh") {
            // Phase 5B datamosh backed by ColorAndTimeKernels
            colorAndTime.renderDatamosh(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                intensity = ctx.param(ctx.pass.nodeId, "intensity", 0.5f),
                seed = ctx.param(ctx.pass.nodeId, "seed", 0f),
            )
        } else {
            glitch.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                intensity = ctx.param(ctx.pass.nodeId, "intensity", 0.5f),
                seed = ctx.param(ctx.pass.nodeId, "seed", 0f),
                blockSize = ctx.param(ctx.pass.nodeId, "blockSize", 0.015f),
                timeSeconds = ctx.ptsUs / 1_000_000f,
                mode =
                    modeIndex(
                        ctx.pass.modeId,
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
        adoptOutput(ctx, out)
        checkGl("glitch")
        return true
    }

    private fun execVectorify(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("vectorify")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        distortAndStyle.renderVectorify(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            levels = ctx.param(ctx.pass.nodeId, "levels", 6f).toInt().coerceIn(2, 32),
            mode = vectorifyMode(ctx.pass.modeId),
            edgeThreshold = ctx.param(ctx.pass.nodeId, "edgeThreshold", 0.2f),
            dotScale = ctx.param(ctx.pass.nodeId, "dotScale", 0.01f),
        )
        adoptOutput(ctx, out)
        checkGl("vectorify")
        return true
    }

    private fun execKeyer(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("keyer")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        colorAndTime.renderKeyer(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            keyColorR = ctx.param(ctx.pass.nodeId, "keyColor.r", 0f),
            keyColorG = ctx.param(ctx.pass.nodeId, "keyColor.g", 1f),
            keyColorB = ctx.param(ctx.pass.nodeId, "keyColor.b", 0f),
            keyColorA = ctx.param(ctx.pass.nodeId, "keyColor.a", 1f),
            tolerance = ctx.param(ctx.pass.nodeId, "tolerance", 0.1f),
            softness = ctx.param(ctx.pass.nodeId, "softness", 0.05f),
            despill = ctx.param(ctx.pass.nodeId, "despill", 0.5f),
            choke = ctx.param(ctx.pass.nodeId, "choke", 0f),
            mode = keyerMode(ctx.pass.modeId),
            matteView = ctx.param(ctx.pass.nodeId, "matteView", 0f).toInt().coerceIn(0, 2),
        )
        adoptOutput(ctx, out)
        checkGl("keyer")
        return true
    }

    private fun execOscillate(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("oscillate")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        distortAndStyle.renderOscillate(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            amplitude = ctx.param(ctx.pass.nodeId, "amplitude", 0.01f),
            frequency = ctx.param(ctx.pass.nodeId, "frequency", 2f),
            seed = ctx.param(ctx.pass.nodeId, "seed", 0f),
            timeSeconds = ctx.ptsUs / 1_000_000f,
            mode = oscillateMode(ctx.pass.modeId),
            axisLock = ctx.param(ctx.pass.nodeId, "axisLock", 0f).toInt().coerceIn(0, 3),
        )
        adoptOutput(ctx, out)
        checkGl("oscillate")
        return true
    }

    private fun execOptics(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("optics")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        distortAndStyle.renderOptics(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            strength = ctx.param(ctx.pass.nodeId, "strength", 0.25f),
            length = ctx.param(ctx.pass.nodeId, "length", 0.06f),
            threshold = ctx.param(ctx.pass.nodeId, "threshold", 0.9f),
            tintR = ctx.param(ctx.pass.nodeId, "tint.r", 1f),
            tintG = ctx.param(ctx.pass.nodeId, "tint.g", 0.9f),
            tintB = ctx.param(ctx.pass.nodeId, "tint.b", 0.7f),
            lightOriginX = ctx.param(ctx.pass.nodeId, "lightOrigin", 0.5f),
            lightOriginY = ctx.paramY(ctx.pass.nodeId, "lightOrigin", 0.5f),
            mode = opticsMode(ctx.pass.modeId),
        )
        adoptOutput(ctx, out)
        checkGl("optics")
        return true
    }

    private fun execLayerStyle(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("layerStyle")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        distortAndStyle.renderLayerStyle(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            widthPx = ctx.param(ctx.pass.nodeId, "width", 0.004f) * ctx.viewportHeight,
            softness = ctx.param(ctx.pass.nodeId, "softness", 0.002f) * ctx.viewportHeight,
            colorR = ctx.param(ctx.pass.nodeId, "color.r", 0f),
            colorG = ctx.param(ctx.pass.nodeId, "color.g", 0f),
            colorB = ctx.param(ctx.pass.nodeId, "color.b", 0f),
            colorA = ctx.param(ctx.pass.nodeId, "color.a", 1f),
            dashOffset = ctx.param(ctx.pass.nodeId, "dashOffset", 0f),
            angleDegrees = ctx.param(ctx.pass.nodeId, "angle", 45f),
            mode = layerStyleMode(ctx.pass.modeId),
        )
        adoptOutput(ctx, out)
        checkGl("layer-style")
        return true
    }

    private fun execCornerPin(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("cornerPin")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        val aspect = ctx.viewportHeight.toFloat() / ctx.viewportWidth
        val corners =
            floatArrayOf(
                0f + ctx.param(ctx.pass.nodeId, "topLeft", 0f) * aspect,
                0f + ctx.paramY(ctx.pass.nodeId, "topLeft", 0f),
                1f + ctx.param(ctx.pass.nodeId, "topRight", 0f) * aspect,
                0f + ctx.paramY(ctx.pass.nodeId, "topRight", 0f),
                1f + ctx.param(ctx.pass.nodeId, "bottomRight", 0f) * aspect,
                1f + ctx.paramY(ctx.pass.nodeId, "bottomRight", 0f),
                0f + ctx.param(ctx.pass.nodeId, "bottomLeft", 0f) * aspect,
                1f + ctx.paramY(ctx.pass.nodeId, "bottomLeft", 0f),
            )
        val cornerMode = cornerPinMode(ctx.pass.modeId)
        val inverse =
            when (cornerMode) {
                DistortAndStyleKernels.CornerPinMode.PAGE_PEEL,
                DistortAndStyleKernels.CornerPinMode.ISOMETRIC,
                -> IDENTITY_MAT3

                else -> Homography.inverseFromUnitSquare(corners) ?: IDENTITY_MAT3
            }
        distortAndStyle.renderCornerPin(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            inverseMatrix3x3 = inverse,
            mode = cornerMode,
            perspective = ctx.param(ctx.pass.nodeId, "perspective", 0f),
            foldAngleDegrees = ctx.param(ctx.pass.nodeId, "foldAngle", 0f),
            foldProgress = ctx.param(ctx.pass.nodeId, "foldProgress", 0f),
        )
        adoptOutput(ctx, out)
        checkGl("corner-pin")
        return true
    }

    private fun execCopyBackground(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("distortAndStyle")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        distortAndStyle.renderCopyBackground(
            currentTexture = ctx.currentTexture,
            underlyingCompositeTextureId = ctx.underlyingCompositeTextureId,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            blurRadius = ctx.param(ctx.pass.nodeId, "blurRadius", 0.015f),
            tint = ctx.param(ctx.pass.nodeId, "tint", 0f),
            liquid = (ctx.pass.modeId ?: "copy_background") == "liquid",
            ior = ctx.param(ctx.pass.nodeId, "ior", 1.15f),
            fresnel = ctx.param(ctx.pass.nodeId, "fresnel", 0.35f),
        )
        adoptOutput(ctx, out)
        checkGl("copy-background")
        return true
    }

    private fun execTimeFx(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("colorAndTime")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        val tfMode = ctx.pass.modeId ?: "echo"
        if (tfMode == "datamosh") {
            colorAndTime.renderDatamosh(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                intensity = ctx.param(ctx.pass.nodeId, "intensity", 0.5f),
                seed = ctx.param(ctx.pass.nodeId, "seed", 0f),
            )
        } else {
            colorAndTime.renderTimeFx(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                mode = timeFxMode(tfMode),
                shutterAngle = ctx.param(ctx.pass.nodeId, "shutterAngle", 180f),
                stepSeconds = ctx.param(ctx.pass.nodeId, "stepSeconds", 0.1f),
                echoCount = ctx.param(ctx.pass.nodeId, "echoCount", 3f).toInt().coerceIn(1, 32),
                timeSeconds = ctx.ptsUs / 1_000_000f,
                tier = ctx.profile.tier,
            )
        }
        adoptOutput(ctx, out)
        checkGl("time-fx")
        return true
    }

    private fun execParticles2D(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("particles2D")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        // Preserve the video/effect background first, then draw particles over it.
        passThrough.render(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            tileOffsetX = 0f,
            tileOffsetY = 0f,
            tileScaleX = 1f,
            tileScaleY = 1f,
        )
        particles2D.render(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            count = ctx.param(ctx.pass.nodeId, "count", 2000f).toInt().coerceAtLeast(0),
            timeSeconds = ctx.ptsUs / 1_000_000f,
            seed = ctx.param(ctx.pass.nodeId, "seed", 0f).toInt(),
            birthRate = ctx.param(ctx.pass.nodeId, "birthRate", 100f),
            lifetime = ctx.param(ctx.pass.nodeId, "lifetime", 2f),
            gravity = ctx.param(ctx.pass.nodeId, "gravity", 9.8f),
            drag = ctx.param(ctx.pass.nodeId, "drag", 0.1f),
            turbulence = ctx.param(ctx.pass.nodeId, "turbulence", 0f),
            floorY = ctx.param(ctx.pass.nodeId, "floorY", 0.85f),
            restitution = ctx.param(ctx.pass.nodeId, "restitution", 0.5f),
            export = ctx.export,
            tier = ctx.profile.tier,
        )
        adoptOutput(ctx, out)
        checkGl("particles2d")
        return true
    }

    private fun execText2D(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("text2D")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        text2D.render(
            graph = ctx.graph,
            nodeId = ctx.pass.nodeId,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            ptsUs = ctx.ptsUs,
            overrides = ctx.overrides,
            timeSeconds = ctx.ptsUs / 1_000_000f,
            nodeInputs =
                ctx.graph.nodes[ctx.pass.nodeId]
                    ?.inputs
                    .orEmpty(),
            inputTexture = ctx.currentTexture,
        )
        adoptOutput(ctx, out)
        checkGl("text2d")
        return true
    }

    private fun execStage3D(ctx: NodePassContext): Boolean {
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        if (quirks.disableFilament3d) {
            // Kill switch: pass the input through without touching Filament.
            passThrough.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = 0f,
                tileOffsetY = 0f,
                tileScaleX = 1f,
                tileScaleY = 1f,
            )
            adoptOutput(ctx, out)
            checkGl("stage3d-disabled")
            return true
        }
        val stage = stage3dEngine
        val nodeId = ctx.pass.nodeId
        val transparency =
            Stage3DTransparencyMode.fromSchemaInt(
                ctx.param(nodeId, "transparencyMode", 0f).toInt(),
            )
        val modelUri =
            (
                ctx.graph.nodes[nodeId]
                    ?.inputs
                    ?.get("modelUri") as? NodeInput.Literal
            )?.value
        val produced =
            if (stage != null && stage.ensureCreated(ctx.roiWidth, ctx.roiHeight, transparency)) {
                val camera = stage.cameraController
                camera
                    .setFov(ctx.param(nodeId, "fov", 60f))
                    .setOrbit(
                        ctx.param(nodeId, "orbitYaw", 0f),
                        ctx.param(nodeId, "orbitPitch", 0f),
                    )
                // Dolly is an additive user offset around the auto-framed 0f.
                val dolly = ctx.param(nodeId, "dolly", 0f)
                if (dolly != 0f) camera.dollyTo(dolly)
                // GLB lifecycle + auto-framing (frameBounds sets dolly = 0f).
                stage.ensureModelLoaded(modelUri)
                // Inspector clip-plane overrides apply to the procedural mesh;
                // with a GLB loaded, frameBounds defaults are preserved.
                if (modelUri.isNullOrBlank()) {
                    camera.setClipPlanes(
                        ctx.param(nodeId, "nearPlane", camera.state.near),
                        ctx.param(nodeId, "farPlane", camera.state.far),
                    )
                }
                val ibl = ctx.param(nodeId, "iblIntensity", 1f)
                val autoIbl = ctx.param(nodeId, "autoIbl", 0f) != 0f
                stage.lightRig?.let { rig ->
                    rig.updateLighting(
                        keyLight = ctx.param(nodeId, "keyLight", 1f),
                        fillLight = ctx.param(nodeId, "fillLight", 0.45f),
                        rimLight = ctx.param(nodeId, "rimLight", 0.7f),
                        iblMultiplier = ibl,
                    )
                    if (autoIbl) {
                        stage3dFrameCounter++
                        if (stage3dFrameCounter % 8 == 0) {
                            sampleBackgroundForAutoIbl(ctx, rig)
                        }
                    }
                }
                stage.renderStandaloneView(transparency)
            } else {
                0
            }
        if (produced != 0) {
            // Alpha-over the Filament render onto the preserved background.
            passThrough.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = 0f,
                tileOffsetY = 0f,
                tileScaleX = 1f,
                tileScaleY = 1f,
            )
            val pass =
                alphaOverPassInstance ?: AlphaOverCompositePass().also {
                    it.initialize()
                    alphaOverPassInstance = it
                }
            pass.render(
                bgTexture = ctx.currentTexture,
                fgTexture = produced,
                targetFbo = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
            )
        } else {
            passThrough.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = 0f,
                tileOffsetY = 0f,
                tileScaleX = 1f,
                tileScaleY = 1f,
            )
        }
        adoptOutput(ctx, out)
        checkGl("stage3d")
        return true
    }

    /** Throttled (every 8th frame) downsampled background probe for AutoIblProbe. */
    private fun sampleBackgroundForAutoIbl(
        ctx: NodePassContext,
        rig: com.kinetix3d.render.stage3d.PbrLightRig,
    ) {
        val probe = pool.acquire(8, 8) ?: return
        try {
            passThrough.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = probe.framebufferId,
                width = 8,
                height = 8,
                tileOffsetX = 0f,
                tileOffsetY = 0f,
                tileScaleX = 1f,
                tileScaleY = 1f,
            )
            val pixels = ByteArray(8 * 8 * 4)
            val buffer = java.nio.ByteBuffer.wrap(pixels)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, probe.framebufferId)
            GLES20.glReadPixels(0, 0, 8, 8, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            val samples = FloatArray(8 * 8 * 3)
            for (i in 0 until 64) {
                samples[i * 3] = (pixels[i * 4].toInt() and 0xFF) / 255f
                samples[i * 3 + 1] = (pixels[i * 4 + 1].toInt() and 0xFF) / 255f
                samples[i * 3 + 2] = (pixels[i * 4 + 2].toInt() and 0xFF) / 255f
            }
            rig.applyAutoIbl(samples)
        } finally {
            pool.release(probe)
        }
    }

    private fun execParticles3D(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("particles3D")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        // FIX-005: preview renders use the preview-capped "count"; exports read
        // the separately persisted "exportCount" (falls back to "count").
        val previewCount = ctx.param(ctx.pass.nodeId, "count", 1_000f)
        val particleCount =
            if (ctx.export) {
                ctx.param(ctx.pass.nodeId, "exportCount", previewCount).toInt()
            } else {
                previewCount.toInt()
            }
        val config =
            Particles3DConfig(
                count = particleCount,
                gravityY = -ctx.param(ctx.pass.nodeId, "gravity", 9.8f),
                turbulence = ctx.param(ctx.pass.nodeId, "turbulence", 0f),
                restitution = ctx.param(ctx.pass.nodeId, "restitution", 0.5f),
                floorY = (0.5f - ctx.param(ctx.pass.nodeId, "floorY", 0.85f)) * 4f,
                seed = ctx.param(ctx.pass.nodeId, "seed", 0f).toInt(),
                initialRadius = 1f,
            )
        val timeSeconds = ctx.ptsUs / 1_000_000f
        val solver = particles3DSolverFor(ctx.pass.nodeId, config, timeSeconds, ctx.export)
        val positions = solver.positions()
        val instanceData = FloatArray(solver.count * Particles3DKernel.INSTANCE_FLOATS)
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
        // Blit the current video/effect background first (never transparent-black).
        passThrough.render(
            inputTexture = ctx.currentTexture,
            outputFramebuffer = out.framebufferId,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            tileOffsetX = 0f,
            tileOffsetY = 0f,
            tileScaleX = 1f,
            tileScaleY = 1f,
        )
        val camera = stage3dEngine?.cameraController ?: fallbackCamera
        val viewMatrix = camera.viewMatrix()
        val projectionMatrix =
            camera.projectionMatrix(ctx.roiWidth.toFloat() / ctx.roiHeight.coerceAtLeast(1))
        val wboitEnabled =
            ctx.param(ctx.pass.nodeId, "wboitEnabled", 0f) != 0f ||
                ctx.param(ctx.pass.nodeId, "transparencyMode", 0f).toInt() == 2
        var wboitRendered = false
        if (wboitEnabled && wboitPass != null && wboitPass.canUseSeparatei()) {
            val mrt = pool.acquireWboitMrt(ctx.roiWidth, ctx.roiHeight)
            if (mrt != null) {
                try {
                    wboitPass.clear(mrt.framebufferId, ctx.roiWidth, ctx.roiHeight)
                    wboitPass.begin()
                    particles3D.render(
                        outputFramebuffer = mrt.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        instanceData = instanceData,
                        count = solver.count,
                        viewMatrix = viewMatrix,
                        projectionMatrix = projectionMatrix,
                        wboitMode = true,
                    )
                    wboitPass.end()
                    wboitPass.composite(
                        mrt.accumTextureId,
                        mrt.revealageTextureId,
                        out.framebufferId,
                        ctx.roiWidth,
                        ctx.roiHeight,
                        wboitQuad,
                    )
                    wboitRendered = true
                } finally {
                    pool.release(mrt)
                }
            }
        }
        if (!wboitRendered) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, out.framebufferId)
            GLES20.glViewport(0, 0, ctx.roiWidth, ctx.roiHeight)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            particles3D.render(
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                instanceData = instanceData,
                count = solver.count,
                viewMatrix = viewMatrix,
                projectionMatrix = projectionMatrix,
                wboitMode = false,
            )
        }
        GLES20.glDisable(GLES20.GL_BLEND)
        adoptOutput(ctx, out)
        checkGl("particles3d")
        return true
    }

    private fun execGlslSandbox(ctx: NodePassContext): Boolean {
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        if (quirks.disableGlslSandbox) {
            // Kill switch: never compile user GLSL; pass the input through.
            passThrough.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = 0f,
                tileOffsetY = 0f,
                tileScaleX = 1f,
                tileScaleY = 1f,
            )
            adoptOutput(ctx, out)
            checkGl("glsl-sandbox-disabled")
            return true
        }
        val node = ctx.graph.nodes[ctx.pass.nodeId]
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
        GLES20.glViewport(0, 0, ctx.roiWidth, ctx.roiHeight)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ctx.currentTexture)
        val paramValues = HashMap<String, FloatArray>()
        for (p in liveGlsl.compiledParams) {
            val d = p.defaultValue

            fun dv(i: Int): Float = d.getOrElse(i) { 0f }
            paramValues[p.name] =
                when (p.glslType) {
                    "vec2" -> {
                        floatArrayOf(
                            ctx.param(ctx.pass.nodeId, p.name, dv(0)),
                            ctx.paramY(ctx.pass.nodeId, p.name, dv(1)),
                        )
                    }

                    "vec3" -> {
                        floatArrayOf(
                            ctx.param(ctx.pass.nodeId, p.name, dv(0)),
                            ctx.paramY(ctx.pass.nodeId, p.name, dv(1)),
                            ctx.param(ctx.pass.nodeId, p.name + ".z", dv(2)),
                        )
                    }

                    "vec4" -> {
                        floatArrayOf(
                            ctx.param(ctx.pass.nodeId, p.name, dv(0)),
                            ctx.paramY(ctx.pass.nodeId, p.name, dv(1)),
                            ctx.param(ctx.pass.nodeId, p.name + ".z", dv(2)),
                            ctx.param(ctx.pass.nodeId, p.name + ".w", dv(3)),
                        )
                    }

                    else -> {
                        floatArrayOf(ctx.param(ctx.pass.nodeId, p.name, dv(0)))
                    }
                }
        }
        liveGlsl.draw(
            timeSec = ctx.ptsUs / 1_000_000f,
            width = ctx.roiWidth,
            height = ctx.roiHeight,
            paramValues = paramValues,
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        adoptOutput(ctx, out)
        checkGl("glsl-sandbox")
        return true
    }

    private fun execComposite(ctx: NodePassContext): Boolean {
        if (kernelInit.isFailed("composite")) return skip(ctx)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        val overlay = overlaySource
        if (overlay == null) {
            passThrough.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = 0f,
                tileOffsetY = 0f,
                tileScaleX = 1f,
                tileScaleY = 1f,
            )
        } else {
            val resolvedOverlay =
                ClipTransformMath.resolveTransform(
                    ctx.overlayClipTransform,
                    ctx.overrides,
                    ctx.overlayClipId,
                    ctx.overlayClipLocalPtsUs,
                )
            val nodeOpacity = ctx.param(ctx.pass.nodeId, "opacity", 1f).coerceIn(0f, 1f)
            val blendMode = ctx.param(ctx.pass.nodeId, "blendMode", 0f).toInt()
            if (!ClipTransformMath.isIdentity(resolvedOverlay) && !kernelInit.isFailed("clipTransform")) {
                var rawOverlayFbo: ReferenceCountedFboPool.Handle? = null
                var transformedOverlayFbo: ReferenceCountedFboPool.Handle? = null
                try {
                    val overlay2dTex: Int
                    if (overlay.isExternal) {
                        rawOverlayFbo =
                            pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: run {
                                pool.release(out)
                                return false
                            }
                        externalPassThrough.render(
                            inputTexture = overlay.textureId,
                            outputFramebuffer = rawOverlayFbo!!.framebufferId,
                            width = ctx.roiWidth,
                            height = ctx.roiHeight,
                            tileOffsetX = 0f,
                            tileOffsetY = 0f,
                            tileScaleX = 1f,
                            tileScaleY = 1f,
                            textureMatrix = overlay.textureMatrix(),
                            hdrMode = overlay.hdrMode,
                        )
                        overlay2dTex = rawOverlayFbo!!.textureId
                    } else {
                        overlay2dTex = overlay.textureId
                    }
                    transformedOverlayFbo =
                        pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: run {
                            pool.release(out)
                            return false
                        }
                    clipTransformKernel.draw(
                        sourceTexture = overlay2dTex,
                        outputFramebuffer = transformedOverlayFbo!!.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        uvMatrix =
                            ClipTransformMath.buildUvMatrix(
                                resolvedOverlay,
                                aspectRatio =
                                    ctx.viewportWidth.toFloat() / ctx.viewportHeight.toFloat().coerceAtLeast(1f),
                                tileOffsetX = ctx.offsetX,
                                tileOffsetY = ctx.offsetY,
                                tileScaleX = if (ctx.scaleX > 0f) ctx.scaleX else 1f,
                                tileScaleY = if (ctx.scaleY > 0f) ctx.scaleY else 1f,
                                sourceIsFullFrame = true,
                            ),
                        opacity = resolvedOverlay.opacity,
                        edgeMode = resolvedOverlay.edgeMode,
                    )
                    rawOverlayFbo?.let(pool::release)
                    rawOverlayFbo = null
                    composite.render(
                        baseTexture = ctx.currentTexture,
                        overlayTexture = transformedOverlayFbo!!.textureId,
                        outputFramebuffer = out.framebufferId,
                        width = ctx.roiWidth,
                        height = ctx.roiHeight,
                        opacity = nodeOpacity,
                        overlayExternal = false,
                        overlayMatrix = null,
                        blendMode = blendMode,
                        overlayPremultiplied = true,
                    )
                } finally {
                    rawOverlayFbo?.let(pool::release)
                    transformedOverlayFbo?.let(pool::release)
                }
            } else {
                composite.render(
                    baseTexture = ctx.currentTexture,
                    overlayTexture = overlay.textureId,
                    outputFramebuffer = out.framebufferId,
                    width = ctx.roiWidth,
                    height = ctx.roiHeight,
                    opacity = nodeOpacity,
                    overlayExternal = overlay.isExternal,
                    overlayMatrix = overlay.textureMatrix(),
                    blendMode = blendMode,
                    overlayPremultiplied = false,
                    overlayHdrMode = overlay.hdrMode,
                )
            }
        }
        adoptOutput(ctx, out)
        checkGl("composite")
        return true
    }

    private fun execPolygon(ctx: NodePassContext): Boolean {
        val node = ctx.graph.nodes[ctx.pass.nodeId]
        val target = DagParamResolver.resolveTargetPolygon(node, ctx.polygons)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        // clear output then draw SDF
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, out.framebufferId)
        GLES20.glViewport(0, 0, ctx.roiWidth, ctx.roiHeight)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val drewMask =
            if (target != null && ctx.currentTexture != 0) {
                val secondId = (node?.inputs?.get("booleanOtherPolygonId") as? NodeInput.Literal)?.value
                val second = secondId?.let { ctx.polygons[it] }
                val mode =
                    when (node?.modeId) {
                        "mask" -> 1
                        "stroke" -> 2
                        else -> 0
                    }
                val invert = ctx.param(ctx.pass.nodeId, "invert", 0f) >= 0.5f
                val feather = ctx.param(ctx.pass.nodeId, "feather", target.feather)
                val strokeWidth = ctx.param(ctx.pass.nodeId, "strokeWidth", 0.01f)
                polygonSdf.draw(
                    shape = target,
                    second = second,
                    width = ctx.roiWidth,
                    height = ctx.roiHeight,
                    outputFramebuffer = out.framebufferId,
                    sourceTexture = ctx.currentTexture,
                    mode = mode,
                    invert = invert,
                    featherOverride = feather,
                    strokeWidth = strokeWidth,
                    tileOffsetX = ctx.offsetX,
                    tileOffsetY = ctx.offsetY,
                    tileScaleX = if (ctx.scaleX > 0f) ctx.scaleX else 1f,
                    tileScaleY = if (ctx.scaleY > 0f) ctx.scaleY else 1f,
                )
            } else {
                false
            }
        if (!drewMask) {
            // Fail-open: never adopt a cleared (black) buffer when the SDF kernel or
            // the source texture is unavailable - pass the input through unchanged.
            passThrough.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = 0f,
                tileOffsetY = 0f,
                tileScaleX = 1f,
                tileScaleY = 1f,
            )
        }
        adoptOutput(ctx, out)
        checkGl("polygon")
        return true
    }

    private fun execFollowPath(ctx: NodePassContext): Boolean {
        val node = ctx.graph.nodes[ctx.pass.nodeId]
        val target = DagParamResolver.resolveTargetPolygon(node, ctx.polygons)
        val out = pool.acquire(ctx.roiWidth, ctx.roiHeight) ?: return false
        val mode = node?.modeId ?: "transform"
        if (target != null && mode == "curve_deform") {
            val points = PolygonEvaluator.flatten(target)
            val table = PolygonEvaluator.toArcLengthTable(points)
            val strength = ctx.param(ctx.pass.nodeId, "deformStrength", 1f)
            val version =
                (target.polygonId.hashCode().toLong() shl 32) xor target.vertices.size.toLong()
            curveDeform.render(
                table = table,
                polygonVersion = version,
                deformStrength = strength,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                sourceTextureId = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
            )
        } else if (target != null) {
            // Transform mode: evaluate FollowPathEvaluator (per spec) then pass through.
            val points = PolygonEvaluator.flatten(target)
            val table = PolygonEvaluator.toArcLengthTable(points)
            val progress = ctx.param(ctx.pass.nodeId, "progress", 0f)
            val orient = ctx.param(ctx.pass.nodeId, "orientToPath", 0f) >= 0.5f
            val rotOffset = ctx.param(ctx.pass.nodeId, "rotationOffset", 0f)
            val loopMode = ctx.param(ctx.pass.nodeId, "loopMode", 0f).toInt()
            val fp =
                FollowPathEvaluator.evaluate(
                    table = table,
                    progress = progress,
                    orientToPath = orient,
                    rotationOffsetDegrees = rotOffset,
                    loopMode = loopMode,
                )
            if (!kernelInit.isFailed("clipTransform")) {
                val pathTransform =
                    ResolvedClipTransform(
                        posX = fp.x - 0.5f,
                        posY = 0.5f - fp.y,
                        rotationZDeg = fp.rotationDegrees,
                    )
                clipTransformKernel.draw(
                    sourceTexture = ctx.currentTexture,
                    outputFramebuffer = out.framebufferId,
                    width = ctx.roiWidth,
                    height = ctx.roiHeight,
                    uvMatrix =
                        ClipTransformMath.buildUvMatrix(
                            pathTransform,
                            aspectRatio = ctx.viewportWidth.toFloat() / ctx.viewportHeight.toFloat().coerceAtLeast(1f),
                            tileOffsetX = ctx.offsetX,
                            tileOffsetY = ctx.offsetY,
                            tileScaleX = if (ctx.scaleX > 0f) ctx.scaleX else 1f,
                            tileScaleY = if (ctx.scaleY > 0f) ctx.scaleY else 1f,
                        ),
                    opacity = 1f,
                    edgeMode = TransformEdgeMode.TRANSPARENT.ordinal,
                )
            } else {
                passThrough.render(
                    inputTexture = ctx.currentTexture,
                    outputFramebuffer = out.framebufferId,
                    width = ctx.roiWidth,
                    height = ctx.roiHeight,
                    tileOffsetX = 0f,
                    tileOffsetY = 0f,
                    tileScaleX = 1f,
                    tileScaleY = 1f,
                )
            }
        } else {
            passThrough.render(
                inputTexture = ctx.currentTexture,
                outputFramebuffer = out.framebufferId,
                width = ctx.roiWidth,
                height = ctx.roiHeight,
                tileOffsetX = 0f,
                tileOffsetY = 0f,
                tileScaleX = 1f,
                tileScaleY = 1f,
            )
        }
        adoptOutput(ctx, out)
        checkGl("follow-path")
        return true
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
        clipTransformKernel.release()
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
        alphaOverPassInstance?.release()
        alphaOverPassInstance = null
        if (ownsStage3dEngine) stage3dEngine?.destroy()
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
