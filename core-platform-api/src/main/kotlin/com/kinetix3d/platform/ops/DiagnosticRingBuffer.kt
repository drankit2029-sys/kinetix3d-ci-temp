/*
 * Kinetix3D Studio — core-platform-api
 * Thread-safe bounded ring buffer for operational diagnostics (Phase 7A).
 * Oldest entries are evicted first; snapshots are oldest → newest.
 */

package com.kinetix3d.platform.ops

data class DiagnosticEvent(
    val epochMs: Long,
    val tag: String,
    val level: String,
    val message: String,
)

class DiagnosticRingBuffer(
    private val maxEntries: Int = MAX_ENTRIES,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val entries = ArrayDeque<DiagnosticEvent>()

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    @Synchronized
    fun record(
        tag: String,
        level: String,
        message: String,
    ) {
        if (entries.size >= maxEntries) entries.removeFirst()
        entries.addLast(DiagnosticEvent(clock(), tag, level, message))
    }

    /** Copy of the buffer, oldest entry first. */
    @Synchronized
    fun snapshot(): List<DiagnosticEvent> = entries.toList()

    companion object {
        const val MAX_ENTRIES = 200
    }
}
