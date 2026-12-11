/*
 * Kinetix3D Studio — engine-render
 * Offscreen EGL readback for GIF / image-sequence export (TASK-P0D §3.4):
 * runs the exact multi-clip ProjectState + DagRenderExecutor(export=true)
 * pipeline on a pbuffer context and returns pixels via glReadPixels with
 * vertical flip into a single reused Bitmap.
 */

package com.kinetix3d.render.export

import android.graphics.Bitmap
import android.opengl.GLES20
import com.kinetix3d.model.DeviceCapabilityProfile
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.Stage3DAndSimSchemas
import com.kinetix3d.model.TrackType
import com.kinetix3d.render.DagRenderExecutor
import com.kinetix3d.render.EglCore
import com.kinetix3d.render.ReferenceCountedFboPool
import com.kinetix3d.render.plan.DagRenderPlanner
import com.kinetix3d.render.plan.FboBudget
import com.kinetix3d.render.stage3d.Stage3DEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OffscreenDagFrameReader(
    private val state: ProjectState,
    private val profile: DeviceCapabilityProfile,
    private val width: Int,
    private val height: Int,
    private val decoderPool: com.kinetix3d.media.DecoderPool? = null,
) : AutoCloseable {
    private var egl: EglCore? = null
    private var pool: ReferenceCountedFboPool? = null
    private var handoff: SequentialClipHandoff? = null
    private var executor: DagRenderExecutor? = null
    private var exportStage3d: Stage3DEngine? = null
    private var readbackBytes: ByteBuffer? = null
    private var cachedPlanGraph: com.kinetix3d.model.NodeGraph? = null
    private var cachedRenderPlan: com.kinetix3d.render.plan.RenderPlan? = null
    private var pixelScratch: IntArray? = null
    private var initialized = false

    private val exportClips: List<ExportClipSource> by lazy {
        val comp = state.activeComposition()
        comp.clips.values.sortedBy { it.timelineInUs }.mapNotNull { clip ->
            val track = comp.trackById(clip.trackId) ?: return@mapNotNull null
            if (track.type != TrackType.VIDEO) return@mapNotNull null
            val asset = clip.assetId?.let { state.mediaPool[it] } ?: return@mapNotNull null
            ExportClipSource(
                clipId = clip.clipId,
                sourcePath = asset.uri,
                timelineInUs = clip.timelineInUs,
                timelineOutUs = clip.timelineOutUs,
                sourceInUs = clip.sourceInUs,
                sourceOutUs = clip.sourceOutUs,
                trackId = clip.trackId,
                reversed = clip.reversed,
                sourceWidth = asset.width,
                sourceHeight = asset.height,
                originalSourcePath = asset.uri,
            )
        }
    }

    private fun ensureInitialized(): Boolean {
        if (initialized) return true
        val core = EglCore()
        if (!core.initialize()) return false
        egl = core
        if (!core.createPbufferSurface(width, height)) return false
        if (!core.makeCurrent()) return false
        core.refreshGlVersion()
        // Bounded pool for readback: full export budget (up to 128MB+) inflates
        // Graphics PSS during GIF/image-sequence export (TASK-P0D PSS gate).
        // The cap must still cover the peak concurrent FBOs of a full overlay
        // graph at 1080p (target + group-input + composite (+transform temps)
        // + polygon + color ~= 5 x 8.3MB); 32MB starved execComposite/polygon
        // acquires and silently produced 0-frame GIFs. 64MB is allocated once
        // during warm-up and reused by the process-scoped reader cache, so the
        // measured warm PSS delta stays bounded.
        val baseBudget = FboBudget.forProfile(profile)
        val readbackBudget =
            baseBudget.copy(
                previewBudgetBytes = minOf(baseBudget.previewBudgetBytes, 64L * 1024 * 1024),
                exportBudgetBytes = 64L * 1024 * 1024,
            )
        val fboPool = ReferenceCountedFboPool(readbackBudget.exportBudgetBytes)
        pool = fboPool
        val seq = SequentialClipHandoff(decoderPool)
        seq.setMaxForTier(profile.tier, transition = true)
        handoff = seq
        val comp = state.activeComposition()
        val needsStage3d =
            comp.clips.values.any { clip ->
                clip.nodeGraph.nodes.values
                    .any { it.schemaId == Stage3DAndSimSchemas.STAGE3D_ID }
            }
        exportStage3d =
            if (needsStage3d) {
                Stage3DEngine(core, profile).also { it.ensureCreated(width, height) }
            } else {
                null
            }
        val dag =
            DagRenderExecutor(
                pool = fboPool,
                source = seq.slot(0),
                overlaySource = seq.slot(1),
                eglCore = core,
                profile = profile,
                injectedStage3dEngine = exportStage3d,
            )
        executor = dag
        if (!dag.initialize()) return false
        readbackBytes =
            ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        pixelScratch = IntArray(width * height)
        initialized = true
        return true
    }

    /**
     * Render the frame at absolute timeline [ptsUs] and copy it into [recycle]
     * (or a new Bitmap). Returns null when no clip is active at [ptsUs].
     * Note: DagRenderExecutor clears to opaque black; frames with an opaque
     * bottom video layer are exact, graphic-only frames keep alpha = 1.
     */
    fun readFrame(
        ptsUs: Long,
        recycle: Bitmap? = null,
        alphaFormat: OffscreenAlphaFormat = OffscreenAlphaFormat.NONE,
    ): Bitmap? {
        if (!ensureInitialized()) return null
        val core = egl ?: return null
        val fboPool = pool ?: return null
        val seq = handoff ?: return null
        val dag = executor ?: return null
        val bytes = readbackBytes ?: return null
        val pixels = pixelScratch ?: return null
        val comp = state.activeComposition()
        val rangeUs = ((comp.durationUs() - ptsUs).coerceAtLeast(1L))
        val plan =
            MultiClipExportTimeline.plan(
                clips = exportClips,
                transitions = comp.transitions.toList(),
                startUs = 0L,
                rangeUs = rangeUs + ptsUs,
            )
        val active = MultiClipExportTimeline.activeSegmentsAt(plan, ptsUs)
        if (active.isEmpty()) return null
        val primary = active.firstOrNull { it.trackId.equals("V1", ignoreCase = true) } ?: active[0]
        if (!seq.request(0, primary.sourcePath)) return null
        val secondary = active.firstOrNull { it.clipId != primary.clipId }
        if (secondary != null) {
            seq.request(1, secondary.sourcePath)
        } else {
            seq.request(1, null)
        }
        val target = fboPool.acquire(width, height) ?: return null
        try {
            // C3/A5: absolute timeline position (plan starts at 0 here) drives the
            // pure-JVM render params and the transparent-background clear policy.
            // A4: resolve params first so the render plan is built from the same
            // effective frame graph that is rendered below (overlay/preview graph),
            // not unconditionally from the primary clip graph.
            val timelineUs = ptsUs
            val renderParams =
                resolveExportRenderParams(
                    composition = comp,
                    primaryClip = comp.clips[primary.clipId],
                    timelineUs = timelineUs,
                    overlayFallbackPtsUs =
                        secondary?.let { MultiClipExportTimeline.sourcePtsUsAt(it, ptsUs) }
                            ?: MultiClipExportTimeline.sourcePtsUsAt(primary, ptsUs),
                    fallbackGraph = com.kinetix3d.render.demoClipGraph(),
                )
            val graph =
                renderParams.frameGraph.takeIf { it.nodes.containsKey(it.outputNodeId) }
                    ?: com.kinetix3d.render.demoClipGraph()
            val renderPlan =
                cachedRenderPlan?.takeIf { cachedPlanGraph == graph } ?: DagRenderPlanner()
                    .plan(
                        graph = graph,
                        comp = comp.settings.copy(width = width, height = height),
                        previewScale = 1f,
                        profile = profile,
                        export = true,
                    ).also {
                        cachedPlanGraph = graph
                        cachedRenderPlan = it
                    }
            val transparentBackground = resolveTransparentBackground(alphaFormat, comp, timelineUs)
            val ok =
                dag.render(
                    plan = renderPlan,
                    graph = graph,
                    windowWidth = width,
                    windowHeight = height,
                    ptsUs = MultiClipExportTimeline.sourcePtsUsAt(primary, ptsUs),
                    playing = false,
                    overlayPtsUs =
                        secondary?.let { MultiClipExportTimeline.sourcePtsUsAt(it, ptsUs) }
                            ?: MultiClipExportTimeline.sourcePtsUsAt(primary, ptsUs),
                    targetFboId = target.framebufferId,
                    polygons = renderParams.polygons,
                    export = true,
                    clipTransform = renderParams.clipTransform,
                    activeClipId = renderParams.activeClipId,
                    clipLocalPtsUs = renderParams.clipLocalPtsUs,
                    overlayClipTransform = renderParams.overlayClipTransform,
                    overlayClipId = renderParams.overlayClipId,
                    overlayClipLocalPtsUs = renderParams.overlayClipLocalPtsUs,
                    transparentBackground = transparentBackground,
                )
            if (!ok) return null
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target.framebufferId)
            bytes.position(0)
            GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            bytes.position(0)
            // Flip vertically (GL bottom-up -> Bitmap top-down), RGBA -> ARGB.
            for (y in 0 until height) {
                val srcRow = height - 1 - y
                for (x in 0 until width) {
                    val i = (srcRow * width + x) * 4
                    val r = bytes.get(i).toInt() and 0xFF
                    val g = bytes.get(i + 1).toInt() and 0xFF
                    val b = bytes.get(i + 2).toInt() and 0xFF
                    val a = bytes.get(i + 3).toInt() and 0xFF
                    pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            val bitmap =
                if (recycle != null && recycle.width == width && recycle.height == height) {
                    recycle
                } else {
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                }
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            return bitmap
        } finally {
            fboPool.release(target)
            core.makeCurrent()
        }
    }

    override fun close() {
        runCatching { executor?.close() }
        executor = null
        runCatching { handoff?.close() }
        handoff = null
        runCatching { pool?.close() }
        pool = null
        runCatching { exportStage3d?.release() }
        exportStage3d = null
        runCatching { egl?.destroy() }
        egl = null
        initialized = false
    }
}
