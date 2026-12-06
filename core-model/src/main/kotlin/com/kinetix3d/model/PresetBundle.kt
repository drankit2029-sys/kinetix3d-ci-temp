/*
 * Kinetix3D Studio — core-model
 * Shareable preset bundle. ProtoBuf-only wire format (kotlinx-serialization-protobuf);
 * ZERO kotlinx-serialization-json. See [PresetBundleCodec] for the binary envelope.
 */

package com.kinetix3d.model

import kotlinx.serialization.Serializable

/** What a [PresetBundle] restores. File extensions: krack / knode / ktrans. */
@Serializable
enum class PresetKind {
    /** Effects-rack (ordered operator chain). */
    RACK,

    /** Full node-graph patch. */
    NODE_GRAPH,

    /** Transition template (dual-input graph). */
    TRANSITION,
}

/**
 * Declarative preset: a [NodeGraph] plus metadata. Binary container magic "KPRS"
 * (see [PresetBundleCodec]); [schemaVersion] in `1..[CURRENT_VERSION]`.
 *
 * equals/hashCode compare [thumbnailWebp] by CONTENT (contentEquals/contentHashCode).
 */
@Serializable
data class PresetBundle(
    val kind: PresetKind,
    val schemaVersion: Int = CURRENT_VERSION,
    val name: String,
    val graph: NodeGraph,
    val thumbnailWebp: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PresetBundle) return false
        if (kind != other.kind) return false
        if (schemaVersion != other.schemaVersion) return false
        if (name != other.name) return false
        if (graph != other.graph) return false
        val a = thumbnailWebp
        val b = other.thumbnailWebp
        return when {
            a == null && b == null -> true
            a == null || b == null -> false
            else -> a.contentEquals(b)
        }
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + schemaVersion
        result = 31 * result + name.hashCode()
        result = 31 * result + graph.hashCode()
        result = 31 * result + (thumbnailWebp?.contentHashCode() ?: 0)
        return result
    }

    companion object {
        /** Current on-disk schema version. */
        const val CURRENT_VERSION: Int = 1
    }
}

/** Preset kind -> file extension (without dot). */
fun PresetKind.fileExtension(): String =
    when (this) {
        PresetKind.RACK -> "krack"
        PresetKind.NODE_GRAPH -> "knode"
        PresetKind.TRANSITION -> "ktrans"
    }
