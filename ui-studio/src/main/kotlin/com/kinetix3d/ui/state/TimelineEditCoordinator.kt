/*
 * Kinetix3D Studio — :ui-studio
 * Timeline edit owner: ProjectState plus bounded undo/redo and the TASK-006F
 * V1 rebinding policy.
 */

package com.kinetix3d.ui.state

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.kinetix3d.model.AssetKind
import com.kinetix3d.model.ClipNode
import com.kinetix3d.model.CopiedFxStack
import com.kinetix3d.model.ExtractedAudioProjectHelper
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.MediaAssetDescriptor
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.ProjectEditor
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.StudioClipboardHelper
import com.kinetix3d.model.TrackType
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.render.ClipTransformMath
import com.kinetix3d.ui.CurveGraphBinding

@Stable
class TimelineEditCoordinator(
    initialProject: ProjectState,
    /** Shared with [StudioStateHolder] so selection survives coordinator calls. */
    val selectedClipIdState: MutableState<String?> = mutableStateOf(null),
) {
    val demoStateState = mutableStateOf(initialProject)

    /** Convenience accessor over [demoStateState]. */
    var demoState: ProjectState
        get() = demoStateState.value
        set(value) {
            demoStateState.value = value
        }

    val undoStack = mutableStateListOf<ProjectState>()
    val redoStack = mutableStateListOf<ProjectState>()

    /** Persistence hook installed by the composition ((state, status message) -> Unit). */
    var onPersist: (ProjectState, String) -> Unit = { _, _ -> }

    /** Persistence hook for gestures whose original code only reported failures. */
    var onPersistQuiet: (ProjectState) -> Unit = {}

    /**
     * Undo/redo restore hook (FIX-004): invoked with the restored state at the
     * end of both [undo] and [redo] so the Node Studio graph state can be
     * re-synced (including back to null for an empty restored graph).
     */
    var onUndoRedo: (ProjectState) -> Unit = {}

    /**
     * TASK-009A §2.2: clip id captured at Undo/Redo time so an immediate
     * Undo -> Redo keeps restoring the right clip's FX even though
     * [selectedClipIdState] is cleared to null by [undo].
     */
    var lastUndoRedoSelectedClipId: String? = null
        private set

    /** Clip-split persistence hook (ProjectStore.recordClipSplit). */
    var onClipSplit: (ProjectState, ClipNode, ClipNode) -> Unit = { _, _, _ -> }

    /** Clip-delete persistence hook (ProjectStore.recordClipDelete). */
    var onClipDelete: (ProjectState, String) -> Unit = { _, _ -> }

    /** In-progress gesture snapshots. */
    var trimBefore: ProjectState? = null
    var moveBefore: ProjectState? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    val undoStackDepth: Int get() = undoStack.size

    fun overlapCount(): Int {
        val clips = demoState.activeComposition().clips.values
        var count = 0
        val byTrack = clips.groupBy { it.trackId }
        for ((_, trackClips) in byTrack) {
            val sorted = trackClips.sortedBy { it.timelineInUs }
            for (i in sorted.indices) {
                for (j in i + 1 until sorted.size) {
                    if (sorted[i].timelineOutUs > sorted[j].timelineOutUs &&
                        sorted[j].timelineInUs < sorted[i].timelineOutUs &&
                        sorted[i].timelineInUs < sorted[j].timelineOutUs
                    ) {
                        count++
                    } else if (sorted[j].timelineInUs >= sorted[i].timelineOutUs) {
                        break
                    }
                }
            }
        }
        return count
    }

    fun commitTrim(
        clipId: String,
        newInUs: Long,
        newOutUs: Long,
        ripple: Boolean = false,
    ) {
        val clip = demoState.activeComposition().clips[clipId] ?: return
        val onlyOutChanged = newInUs == clip.timelineInUs && newOutUs != clip.timelineOutUs
        val updated =
            if (ripple && onlyOutChanged) {
                ProjectEditor.rippleTrimOut(demoState, clipId, newOutUs)
            } else {
                ProjectEditor.trimClip(demoState, clipId, newInUs, newOutUs)
            }
        if (updated == demoState) return
        applyEdit(updated)
        onPersistQuiet(updated)
    }

    fun commitMove(
        clipId: String,
        newStartUs: Long,
    ) {
        val updated = ProjectEditor.moveClip(demoState, clipId, newStartUs)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "moved")
    }

    fun rippleTrimTo(
        id: String,
        newOutUs: Long,
    ) {
        val updated = ProjectEditor.rippleTrimOut(demoState, id, newOutUs)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "ripple saved")
    }

    /** Records one edit with the 50-entry undo ceiling; no-op for identical state. */
    fun applyEdit(updated: ProjectState) {
        if (updated != demoState) {
            lastUndoRedoSelectedClipId = null
            undoStack.add(demoState)
            if (undoStack.size > UNDO_LIMIT) undoStack.removeAt(0)
            redoStack.clear()
            demoState = updated
        }
    }

    /** Records an in-progress gesture (trim/move) before it commits. */
    fun pushUndo(before: ProjectState) {
        lastUndoRedoSelectedClipId = null
        undoStack.add(before)
        if (undoStack.size > UNDO_LIMIT) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun undo() {
        trimBefore = null
        moveBefore = null
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.add(demoState)
        demoState = previous
        selectedClipIdState.value?.let { lastUndoRedoSelectedClipId = it }
        selectedClipIdState.value = null
        onPersist(previous, "undo saved")
        onUndoRedo(previous)
    }

    fun redo() {
        trimBefore = null
        moveBefore = null
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.add(demoState)
        demoState = next
        selectedClipIdState.value?.let { lastUndoRedoSelectedClipId = it }
        selectedClipIdState.value = null
        onPersist(next, "redo saved")
        onUndoRedo(next)
    }

    /**
     * Commits a finished inspector gesture's node graph for [clipId] (one Undo
     * entry + one persist, never per drag frame) through the timeline owner.
     */
    fun updateClipNodeGraph(
        clipId: String,
        updatedGraph: NodeGraph,
        status: String,
    ) {
        if (clipId.isEmpty()) return
        val composition = demoState.activeComposition()
        val clip = composition.clips[clipId] ?: return
        val updatedComposition =
            composition.copy(
                clips = composition.clips.putting(clipId, clip.copy(nodeGraph = updatedGraph)),
            )
        val updated =
            demoState.copy(
                compositions = demoState.compositions.putting(composition.compositionId, updatedComposition),
            )
        applyEdit(updated)
        onPersist(updated, status)
    }

    /**
     * Commits transient clip-transform overrides into [ProjectState] through
     * the undo stack (FIX-002): resolves the clip, applies
     * [ClipTransformMath.applyCommittedOverrides], and records one edit.
     */
    fun updateClipTransform(
        clipId: String,
        committed: TransientOverrideMap,
    ) {
        if (clipId.isEmpty() || committed.isEmpty) return
        val composition = demoState.activeComposition()
        val clip = composition.clips[clipId] ?: return
        val updatedTransform = ClipTransformMath.applyCommittedOverrides(clip.transform, committed, clipId)
        val updatedComposition =
            composition.copy(clips = composition.clips.putting(clipId, clip.copy(transform = updatedTransform)))
        val updated =
            demoState.copy(
                compositions = demoState.compositions.putting(composition.compositionId, updatedComposition),
            )
        applyEdit(updated)
        onPersist(updated, "clip transform saved")
    }

    /**
     * Commits a finished speed-curve gesture (one Undo entry + one persist per
     * gesture, never per drag frame) through [CurveGraphBinding].
     */
    fun updateClipSpeedCurve(
        clipId: String,
        curve: KeyframeCurve<Float>,
    ) {
        if (clipId.isEmpty()) return
        if (demoState.activeComposition().clips[clipId] == null) return
        val updated = CurveGraphBinding.commitSpeedCurve(demoState, clipId, curve)
        applyEdit(updated)
        onPersist(updated, "speed curve saved")
    }

    /** Resets a clip's speed curve to a constant rate; one Undo entry + persist. */
    fun resetClipSpeedToConstant(
        clipId: String,
        rate: Float = 1f,
    ) {
        if (clipId.isEmpty()) return
        if (demoState.activeComposition().clips[clipId] == null) return
        val updated = CurveGraphBinding.resetSpeedToConstant(demoState, clipId, rate)
        applyEdit(updated)
        onPersist(updated, "speed curve reset")
    }

    /** TASK-006F: rebind the active/first V1 clip to [asset]; returns (state, playhead). */
    fun rebindV1ClipForAsset(
        asset: MediaAssetDescriptor,
        playheadUs: Long,
    ): Pair<ProjectState, Long> = com.kinetix3d.ui.rebindV1ClipForAsset(demoState, asset, playheadUs)

    /** Commit a trim/move gesture: records undo, applies and persists once. */
    fun commitGesture(
        before: ProjectState?,
        updated: ProjectState,
        status: String?,
    ) {
        if (before == null || updated == before) return
        pushUndo(before)
        demoState = updated
        if (status != null) onPersist(updated, status) else onPersistQuiet(updated)
    }

    fun splitClip(
        id: String,
        playheadUs: Long,
    ) {
        val before = demoState
        val updated = ProjectEditor.splitClip(before, id, playheadUs)
        if (updated == before) return
        val newId =
            updated
                .activeComposition()
                .clips.keys
                .firstOrNull { it !in before.activeComposition().clips }
        val left = updated.activeComposition().clips[id]
        val right = newId?.let { updated.activeComposition().clips[it] }
        applyEdit(updated)
        selectedClipIdState.value = newId ?: id
        if (left != null && right != null) onClipSplit(updated, left, right)
    }

    fun splitAll(playheadUs: Long) {
        val updated = ProjectEditor.splitAll(demoState, playheadUs)
        if (updated == demoState) return
        applyEdit(updated)
        selectedClipIdState.value = null
        onPersist(updated, "split all saved")
    }

    fun rippleTrim(
        id: String,
        stepUs: Long,
    ) {
        val clip = demoState.activeComposition().clips[id] ?: return
        val updated = ProjectEditor.rippleTrimOut(demoState, id, clip.timelineOutUs - stepUs)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "ripple saved")
    }

    fun moveSelected(deltaUs: Long) {
        val id = selectedClipIdState.value ?: return
        val clip = demoState.activeComposition().clips[id] ?: return
        val updated = ProjectEditor.moveClip(demoState, id, (clip.timelineInUs + deltaUs).coerceAtLeast(0L))
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "moved")
    }

    fun slipClip(
        id: String,
        deltaUs: Long,
    ) {
        val updated = ProjectEditor.slipClip(demoState, id, deltaUs)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "slipped")
    }

    fun slideClip(
        id: String,
        deltaUs: Long,
    ) {
        val updated = ProjectEditor.slideClip(demoState, id, deltaUs)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "slid")
    }

    fun detachAudio(id: String) {
        val updated = ProjectEditor.detachAudio(demoState, id)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "audio detached")
    }

    /**
     * TASK-009A §1.4: attaches a real extracted WAV as a linked audio clip in
     * one undoable edit. Returns false (no edit) when the helper is a no-op.
     */
    fun attachExtractedAudio(
        sourceClipId: String,
        wavUri: String,
        wavSizeBytes: Long,
        extractedDurationUs: Long,
    ): Boolean {
        val updated =
            ExtractedAudioProjectHelper.attachExtractedAudioClip(
                state = demoState,
                sourceClipId = sourceClipId,
                wavUri = wavUri,
                wavSizeBytes = wavSizeBytes,
                extractedDurationUs = extractedDurationUs,
            )
        if (updated == demoState) return false
        applyEdit(updated)
        onPersist(updated, "Audio extracted")
        return true
    }

    /** TASK-009A §2.2: pastes a copied FX/transform stack onto [targetClipId] in one undoable edit. */
    fun pasteFxToClip(
        targetClipId: String,
        copied: CopiedFxStack,
    ): Boolean {
        val updated = StudioClipboardHelper.pasteFxToClip(demoState, targetClipId, copied)
        if (updated == demoState) return false
        applyEdit(updated)
        onPersist(updated, "Pasted ${copied.summary}")
        return true
    }

    fun deleteClip(
        id: String,
        ripple: Boolean = false,
        syncAllTracks: Boolean = false,
    ) {
        val updated =
            if (ripple) {
                ProjectEditor.rippleDelete(demoState, id, syncAllTracks = syncAllTracks)
            } else {
                ProjectEditor.removeClip(demoState, id)
            }
        if (updated == demoState) return
        applyEdit(updated)
        selectedClipIdState.value = null
        if (ripple) {
            onPersist(updated, "ripple deleted")
        } else {
            onClipDelete(updated, id)
        }
    }

    /** Resets a clip's transform to identity [TransformBlock] in one undoable edit. */
    fun resetClipTransform(clipId: String) {
        if (clipId.isEmpty()) return
        val updated = ProjectEditor.updateClipTransform(demoState, clipId) { TransformBlock() }
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "clip transform reset")
    }

    /** Cycles the selected clip through the composition's clip order. */
    fun cycleClip() {
        val composition = demoState.activeComposition()
        val ids =
            composition.tracks.flatMap { track ->
                composition.clips.values
                    .filter { it.trackId == track.trackId }
                    .sortedBy { it.timelineInUs }
                    .map { it.clipId }
            }
        if (ids.isEmpty()) return
        val index = ids.indexOf(selectedClipIdState.value)
        selectedClipIdState.value = ids[(index + 1) % ids.size]
    }

    /** Adds a marker at [playheadUs]. */
    fun addMarker(playheadUs: Long) {
        val updated = ProjectEditor.addMarker(demoState, playheadUs)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "marker added")
    }

    fun removeMarker(markerId: String) {
        val updated = ProjectEditor.removeMarker(demoState, markerId)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "marker removed")
    }

    fun removeAsset(assetId: String) {
        val updated = demoState.copy(mediaPool = demoState.mediaPool.remove(assetId))
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "asset removed")
    }

    /** TASK-008A §4: appends a `V<n>`/`A<n>` track (1 undoable edit + persist). */
    fun addTrack(type: TrackType) {
        val updated = ProjectEditor.addTrack(demoState, type)
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "track added")
    }

    fun addAssetToTimeline(
        asset: MediaAssetDescriptor,
        playheadUs: Long,
    ) {
        // TASK-008A §4: audio assets route to A1 (spilling A1->A2... on
        // overlap); video/image route to V1 (spilling V1->V2...). Missing
        // tracks are auto-created inside the same undoable transition.
        val isAudio = asset.kind == AssetKind.AUDIO
        val duration = if (asset.durationUs > 0L) minOf(asset.durationUs, 5_000_000L) else 3_000_000L
        val updated =
            ProjectEditor.addClipNonOverlapping(
                state = demoState,
                preferredTrackId = if (isAudio) "A1" else "V1",
                startUs = playheadUs,
                durationUs = duration,
                sourceInUs = 0L,
                assetId = asset.assetId,
                isAudio = isAudio,
            )
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "asset added")
    }

    fun addOverlay(
        playheadUs: Long,
        activeMediaPath: String?,
    ) {
        val path = activeMediaPath ?: return
        val assetId =
            demoState.mediaPool.values
                .firstOrNull { it.uri == path }
                ?.assetId ?: path
        // TASK-008A §4: overlays prefer V2 and spill V2->V3... on overlap
        // (auto-creating the track in the same undoable transition).
        val updated =
            ProjectEditor.addClipNonOverlapping(
                state = demoState,
                preferredTrackId = "V2",
                startUs = playheadUs,
                durationUs = 3_000_000L,
                sourceInUs = 500_000L,
                assetId = assetId,
                isAudio = false,
            )
        if (updated == demoState) return
        applyEdit(updated)
        onPersist(updated, "overlay added")
    }

    /** Applies composition settings (resolution/fps) through the undo stack. */
    fun applySettings(
        width: Int,
        height: Int,
        fps: Double,
    ) {
        val newSettings = demoState.settings.copy(width = width, height = height, fps = fps)
        val composition = demoState.activeComposition().copy(settings = newSettings)
        val updated =
            demoState.copy(
                settings = newSettings,
                compositions = demoState.compositions.putting(composition.compositionId, composition),
            )
        applyEdit(updated)
        onPersist(updated, "settings saved")
    }

    companion object {
        const val UNDO_LIMIT = 50
    }
}
