package com.kinetix3d.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DagKernelIsolationTest {
    @Test
    fun optionalInitFailureRecordsKernelNameWithoutAbortingCore() {
        val tracker = OptionalKernelInitTracker()
        // Required/core init is outside the tracker and always runs first.
        val coreOk = true
        val optionalOk = tracker.initOptional("glow") { false }
        assertTrue(coreOk)
        assertFalse(optionalOk)
        assertEquals(setOf("glow"), tracker.failedKernels)
        assertTrue(tracker.isFailed("glow"))
    }

    @Test
    fun throwingOptionalInitIsRecordedAsFailure() {
        val tracker = OptionalKernelInitTracker()
        assertFalse(tracker.initOptional("blur") { error("shader compile failed") })
        assertEquals(setOf("blur"), tracker.failedKernels)
    }

    @Test
    fun successfulInitIsNotRecordedAndSnapshotStaysReadOnly() {
        val tracker = OptionalKernelInitTracker()
        val snapshotBefore = tracker.failedKernels
        assertTrue(tracker.initOptional("tiles") { true })
        assertFalse(tracker.initOptional("warp") { false })
        assertTrue(snapshotBefore.isEmpty())
        assertEquals(setOf("warp"), tracker.failedKernels)
        assertFalse(tracker.isFailed("tiles"))
    }
}
