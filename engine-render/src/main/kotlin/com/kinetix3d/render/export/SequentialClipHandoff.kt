/*
 * Kinetix3D Studio — engine-render
 * Phase 6B sequential multi-clip decoder handoff.
 *
 * The outgoing [SynchronousVideoSource] is always explicitly released
 * (returning its [DecoderPool.Lease]) BEFORE the next clip is opened. At most
 * one export decoder is active on Tier-3, and at most two during a
 * transition, preventing `ERROR_INSUFFICIENT_RESOURCE`.
 */

package com.kinetix3d.render.export

import com.kinetix3d.media.DecoderPool
import com.kinetix3d.media.PtsIndexRepository
import com.kinetix3d.model.GpuCodecQuirks
import com.kinetix3d.model.HardwareTier
import com.kinetix3d.render.HdrToneMapPolicy
import com.kinetix3d.render.SourceTexture
import com.kinetix3d.render.SynchronousVideoSource

/**
 * Owns up to two [SynchronousVideoSource] slots (primary + transition
 * overlay). [request] closes the outgoing source first, then opens the next.
 */
class SequentialClipHandoff(
    private val decoderPool: DecoderPool? = null,
    private val quirks: GpuCodecQuirks = GpuCodecQuirks(),
    private val ptsIndexRepository: PtsIndexRepository? = null,
) : AutoCloseable {
    private class Slot {
        var path: String? = null
        var source: SynchronousVideoSource? = null
    }

    private val slots = arrayOf(Slot(), Slot())

    /** 1 on Tier-3 (or no transition); 2 during a transition on Tier-1/2. */
    var maxActiveDecoders: Int = 1
        private set

    val activeCount: Int get() = slots.count { it.source != null }

    val activePaths: List<String> get() = slots.mapNotNull { it.path }

    /** Resolve the decoder cap from the device tier + transition flag + quirks. */
    fun setMaxForTier(
        tier: HardwareTier,
        transition: Boolean,
    ) {
        val tierCap = if (tier == HardwareTier.TIER_3 || !transition) 1 else 2
        val quirkCap = quirks.maxHwDecodersOverride?.coerceAtLeast(1) ?: Int.MAX_VALUE
        maxActiveDecoders = minOf(tierCap, quirkCap)
    }

    /** Stable [SourceTexture] view of [slotIndex] for the DAG executor. */
    fun slot(slotIndex: Int): SourceTexture = SlotSource(slotIndex)

    fun sourceAt(slotIndex: Int): SynchronousVideoSource? = slots[slotIndex].source

    fun pathAt(slotIndex: Int): String? = slots[slotIndex].path

    /**
     * Ensure [slotIndex] holds [path] (or is closed when null). The outgoing
     * source is released before the incoming one is created. Returns true on
     * success. Runs on the GL thread (needs a current context).
     */
    fun request(
        slotIndex: Int,
        path: String?,
    ): Boolean {
        require(slotIndex in slots.indices) { "slot index out of range: $slotIndex" }
        val slot = slots[slotIndex]
        if (slot.path == path) return path == null || slot.source != null

        // 1. Release the outgoing decoder (returns its DecoderPool.Lease) FIRST.
        closeSlot(slotIndex)
        if (path == null) return true

        // 2. Enforce the active-decoder cap by closing other slots.
        if (activeCount >= maxActiveDecoders) {
            for (i in slots.indices.reversed()) {
                if (i != slotIndex) closeSlot(i)
            }
        }

        // 3. Original-source only.
        ExportSourceGuard.validate(path, null)

        // 4. Open the incoming clip.
        val source = SynchronousVideoSource(path, decoderPool, quirks, ptsIndexRepository)
        if (!source.initialize()) {
            source.release()
            return false
        }
        slot.path = path
        slot.source = source
        return true
    }

    private fun closeSlot(slotIndex: Int) {
        val slot = slots[slotIndex]
        slot.source?.release()
        slot.source = null
        slot.path = null
    }

    override fun close() {
        closeSlot(0)
        closeSlot(1)
    }

    /** Delegating texture view; the DAG resolves the current source each frame. */
    private inner class SlotSource(
        private val slotIndex: Int,
    ) : SourceTexture {
        override val textureId: Int get() = slots[slotIndex].source?.textureId ?: 0

        override val sourceWidth: Int get() = slots[slotIndex].source?.sourceWidth ?: 0

        override val sourceHeight: Int get() = slots[slotIndex].source?.sourceHeight ?: 0

        override val hdrMode: Int
            get() = slots[slotIndex].source?.hdrMode ?: HdrToneMapPolicy.HDR_MODE_SDR

        override val isExternal: Boolean get() = true

        override val isFrameReady: Boolean get() = slots[slotIndex].source != null

        /** No-op: real sources are opened per segment by [request]. */
        override fun initialize(): Boolean = true

        override fun setPlaying(playing: Boolean) {
            slots[slotIndex].source?.setPlaying(playing)
        }

        override fun update(ptsUs: Long) {
            slots[slotIndex].source?.update(ptsUs)
        }

        override fun textureMatrix(): FloatArray? = slots[slotIndex].source?.textureMatrix()

        /** No-op: the handoff owns source lifetimes. */
        override fun release() = Unit
    }
}
