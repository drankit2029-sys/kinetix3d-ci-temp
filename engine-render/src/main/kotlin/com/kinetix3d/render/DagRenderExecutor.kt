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
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.render.plan.RenderPlan
import com.kinetix3d.render.plan.TilePlan

class DagRenderExecutor(
    private val pool: ReferenceCountedFboPool,
    private val source: SourceTexture = ProceduralSource(),
    private val overlaySource: SourceTexture? = null,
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
    val onionSkinPass = OnionSkinPass()
    val loupeOverlayPass = LoupeOverlayPass()
    private val phase4Quad = FullscreenQuadEs3()

    @Volatile private var lastPtsUs: Long = 0L

    @Volatile private var lastOverrides: TransientOverrideMap = TransientOverrideMap.EMPTY

    @Volatile private var lastPolygons: Map<String, PolygonShape> = emptyMap()

    fun initialize(): Boolean =
        source.initialize() &&
            (overlaySource?.initialize() ?: true) &&
            passThrough.initialize() &&
            externalPassThrough.initialize() &&
            colorSuite.initialize() &&
            blur.initialize() &&
            tiles.initialize() &&
            glow.initialize() &&
            warp.initialize() &&
            glitch.initialize() &&
            vectorify.initialize() &&
            keyer.initialize() &&
            oscillate.initialize() &&
            optics.initialize() &&
            layerStyle.initialize() &&
            cornerPin.initialize() &&
            composite.initialize()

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
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        colorSuite.render(
                            inputTexture = currentTexture,
                            outputFramebuffer = out.framebufferId,
                            width = roiWidth,
                            height = roiHeight,
                            tileOffsetX = 0f,
                            tileOffsetY = 0f,
                            tileScaleX = 1f,
                            tileScaleY = 1f,
                            contrast = param(graph, pass.nodeId, "contrast", 1f),
                            saturation = param(graph, pass.nodeId, "saturation", 1f),
                            temperature = param(graph, pass.nodeId, "temperature", 0f),
                        )
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("color-suite")
                    }

                    "kinetix.tiles" -> {
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        tiles.render(
                            inputTexture = currentTexture,
                            outputFramebuffer = out.framebufferId,
                            width = roiWidth,
                            height = roiHeight,
                            gridX = param(graph, pass.nodeId, "gridX", 3f),
                            gridY = param(graph, pass.nodeId, "gridY", 3f),
                        )
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("tiles")
                    }

                    "kinetix.blur" -> {
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        val radiusPx = param(graph, pass.nodeId, "radius", 0.02f) * viewportHeight
                        val ok =
                            blur.render(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                pool = pool,
                                width = roiWidth,
                                height = roiHeight,
                                radiusPx = radiusPx,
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
                        checkGl("blur")
                    }

                    "kinetix.glow" -> {
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        val ok =
                            glow.render(
                                inputTexture = currentTexture,
                                outputFramebuffer = out.framebufferId,
                                pool = pool,
                                width = roiWidth,
                                height = roiHeight,
                                threshold = param(graph, pass.nodeId, "threshold", 0.8f),
                                intensity = param(graph, pass.nodeId, "intensity", 1f),
                                radiusPx = param(graph, pass.nodeId, "radius", 0.03f) * viewportHeight,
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
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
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
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("glitch")
                    }

                    "kinetix.vectorify" -> {
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        vectorify.render(
                            inputTexture = currentTexture,
                            outputFramebuffer = out.framebufferId,
                            width = roiWidth,
                            height = roiHeight,
                            levels = param(graph, pass.nodeId, "levels", 6f).toInt().coerceIn(2, 32),
                            mode = modeIndex(pass.modeId, "stylize", "posterize"),
                        )
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("vectorify")
                    }

                    "kinetix.keyer" -> {
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        keyer.render(
                            inputTexture = currentTexture,
                            outputFramebuffer = out.framebufferId,
                            width = roiWidth,
                            height = roiHeight,
                            tolerance = param(graph, pass.nodeId, "tolerance", 0.1f),
                            softness = param(graph, pass.nodeId, "softness", 0.05f),
                            despill = param(graph, pass.nodeId, "despill", 0.5f),
                            mode = modeIndex(pass.modeId, "chroma", "polyhedral", "luma"),
                        )
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("keyer")
                    }

                    "kinetix.oscillate" -> {
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        oscillate.render(
                            inputTexture = currentTexture,
                            outputFramebuffer = out.framebufferId,
                            width = roiWidth,
                            height = roiHeight,
                            amplitude = param(graph, pass.nodeId, "amplitude", 0.01f),
                            frequency = param(graph, pass.nodeId, "frequency", 2f),
                            seed = param(graph, pass.nodeId, "seed", 0f),
                            timeSeconds = ptsUs / 1_000_000f,
                            mode = modeIndex(pass.modeId, "oscillate", "auto_shake"),
                        )
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("oscillate")
                    }

                    "kinetix.optics" -> {
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        optics.render(
                            inputTexture = currentTexture,
                            outputFramebuffer = out.framebufferId,
                            width = roiWidth,
                            height = roiHeight,
                            length = param(graph, pass.nodeId, "length", 0.06f),
                            mode = modeIndex(pass.modeId, "god_rays", "anamorphic", "chromatic_aberration"),
                        )
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("optics")
                    }

                    "kinetix.layer-style" -> {
                        val out = pool.acquire(roiWidth, roiHeight) ?: return false
                        layerStyle.render(
                            inputTexture = currentTexture,
                            outputFramebuffer = out.framebufferId,
                            width = roiWidth,
                            height = roiHeight,
                            radius = param(graph, pass.nodeId, "radius", 0.06f),
                            opacity = param(graph, pass.nodeId, "opacity", 0.6f),
                            mode = modeIndex(pass.modeId, "drop_shadow", "outline", "bevel", "emboss"),
                        )
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("layer-style")
                    }

                    "kinetix.corner-pin" -> {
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
                        cornerPin.render(
                            inputTexture = currentTexture,
                            outputFramebuffer = out.framebufferId,
                            width = roiWidth,
                            height = roiHeight,
                            inverse = Homography.inverseFromUnitSquare(corners),
                        )
                        currentHandle?.let { pool.release(it) }
                        currentHandle = out
                        currentFramebuffer = out.framebufferId
                        currentTexture = out.textureId
                        checkGl("corner-pin")
                    }

                    "kinetix.composite" -> {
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
            }
            currentHandle?.let { pool.release(it) }
        }
        return true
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
        overlaySource?.release()
        source.release()
    }

    companion object {
        private const val TAG = "KinetixDagExecutor"
        private const val OVERLAY_INPUT_ID = "overlay-input"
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
