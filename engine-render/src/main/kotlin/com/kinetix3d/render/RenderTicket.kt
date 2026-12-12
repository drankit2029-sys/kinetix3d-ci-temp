/*
 * Kinetix3D Studio — engine-render
 * Immutable snapshot posted to the RenderThread by the UI thread.
 */

package com.kinetix3d.render

import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.PolygonShape
import com.kinetix3d.model.ProjectState
import com.kinetix3d.model.TransformBlock
import com.kinetix3d.model.TransientOverrideMap

data class RenderTicket(
    val state: ProjectState,
    val overrides: TransientOverrideMap,
    val ptsUs: Long,
    val previewScale: Float,
    val generation: Long,
    val graph: NodeGraph = NodeGraph.passthrough(),
    val playing: Boolean = false,
    val overlayPtsUs: Long = 0L,
    val onionSkinConfig: OnionSkinConfig = OnionSkinConfig(),
    val loupeSpec: LoupeSpec = LoupeSpec(),
    val polygons: Map<String, PolygonShape> = emptyMap(),
    /** Phase 5B A/B split: compare node id (null disables split). */
    val compareNodeId: String? = null,
    /** Phase 5B A/B split fraction in [0,1]. */
    val splitFraction: Float = 1f,
    /** Committed transform of the active video clip (identity by default). */
    val clipTransform: TransformBlock = TransformBlock(),
    /** Active video clip id matching transient override target ids ("" by default). */
    val activeClipId: String = "",
    val clipLocalPtsUs: Long = ptsUs,
    val overlayClipTransform: TransformBlock = TransformBlock(),
    val overlayClipId: String = "",
    val overlayClipLocalPtsUs: Long = overlayPtsUs,
    val audioBass: Float = 0f,
    val audioMid: Float = 0f,
    val audioHigh: Float = 0f,
    val audioRms: Float = 0f,
)
