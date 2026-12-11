package com.kinetix3d.ui

import com.kinetix3d.model.Easing
import com.kinetix3d.model.GraphNode
import com.kinetix3d.model.Keyframe
import com.kinetix3d.model.KeyframeCurve
import com.kinetix3d.model.NodeGraph
import com.kinetix3d.model.NodeInput
import com.kinetix3d.model.NodeSchemaIds
import com.kinetix3d.model.OverrideKey
import com.kinetix3d.model.ParamChannel
import com.kinetix3d.model.TimeRemapSpec
import com.kinetix3d.model.TransientOverrideMap
import com.kinetix3d.ui.state.TimelineEditCoordinator
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CurveGraphBindingTest {
    private fun graph(): NodeGraph {
        val color =
            GraphNode(
                nodeId = "color",
                schemaId = "kinetix.color-suite",
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode(NodeSchemaIds.GROUP_INPUT)),
                params =
                    persistentMapOf(
                        "contrast" to ParamChannel.constant(1.15f),
                        "saturation" to ParamChannel.constant(1.3f),
                    ),
            )
        // No authored params: editable params must come from the catalog.
        val blur =
            GraphNode(
                nodeId = "blur",
                schemaId = "kinetix.blur",
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode("color")),
            )
        val entries = linkedMapOf<String, GraphNode>()
        entries[NodeSchemaIds.GROUP_INPUT] = GraphNode(NodeSchemaIds.GROUP_INPUT, NodeSchemaIds.GROUP_INPUT)
        entries[color.nodeId] = color
        entries[blur.nodeId] = blur
        entries[NodeSchemaIds.GROUP_OUTPUT] =
            GraphNode(
                nodeId = NodeSchemaIds.GROUP_OUTPUT,
                schemaId = NodeSchemaIds.GROUP_OUTPUT,
                inputs = persistentMapOf("clipSource" to NodeInput.FromNode("blur")),
            )
        return NodeGraph(nodes = entries.toPersistentHashMap())
    }

    @Test
    fun listEditableParamsSkipsIoNodesAndUsesCatalogFallback() {
        val targets = CurveGraphBinding.listEditableParams(graph())
        assertTrue(targets.none { it.nodeId == NodeSchemaIds.GROUP_INPUT })
        assertTrue(targets.none { it.nodeId == NodeSchemaIds.GROUP_OUTPUT })

        val contrast = targets.firstOrNull { it.nodeId == "color" && it.paramKey == "contrast" }
        assertNotNull(contrast)
        assertEquals("ColorSuite · contrast", contrast.label)

        // blur has no authored params -> catalog FloatParam keys are offered.
        val blurParams = targets.filter { it.nodeId == "blur" }.map { it.paramKey }
        assertTrue("radius" in blurParams, "blur params $blurParams should include catalog radius")
    }

    @Test
    fun resolveValueCurveSeedsFromStaticValueAndCommitRoundTrips() {
        val graph = graph()
        val target = CurveParamTarget("color", "contrast", "ColorSuite · contrast")

        val seeded = CurveGraphBinding.resolveValueCurve(graph, target, clipDurationUs = 4_000_000L)
        assertEquals(2, seeded.keyframes.size)
        assertEquals(0L, seeded.keyframes[0].timeUs)
        assertEquals(4_000_000L, seeded.keyframes[1].timeUs)
        assertEquals(1.15f, seeded.keyframes[0].value)
        assertEquals(1.15f, seeded.keyframes[1].value)

        val authored =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 1f, Easing.CubicBezier(0.42f, 0f, 0.58f, 1f)),
                    Keyframe(4_000_000L, 2f, Easing.Linear),
                ),
            )
        val committed = CurveGraphBinding.commitValueCurve(graph, target, authored)
        val channel =
            committed.nodes
                .getValue("color")
                .params
                .getValue("contrast")
        assertEquals(authored, channel.curve)
        assertEquals(1f, channel.value)
        assertEquals(authored, CurveGraphBinding.resolveValueCurve(committed, target, 4_000_000L))
    }

    @Test
    fun resolveSpeedCurveSynthesisesConstantRateAndCommitRoundTrips() {
        val state = demoProjectState()
        val clipId = "Winter Olympics"
        val clip = state.activeComposition().clips.getValue(clipId)
        val constantClip = clip.copy(timeRemap = TimeRemapSpec.ConstantRate(2f))

        val resolved = CurveGraphBinding.resolveSpeedCurve(constantClip)
        assertEquals(2, resolved.keyframes.size)
        assertEquals(2f, resolved.keyframes[0].value)
        assertEquals(2f, resolved.keyframes[1].value)
        assertEquals(constantClip.durationUs, resolved.keyframes[1].timeUs)

        val withSpeed = CurveGraphBinding.commitSpeedCurve(state, clipId, resolved)
        val remap =
            withSpeed
                .activeComposition()
                .clips
                .getValue(clipId)
                .timeRemap
        assertTrue(remap is TimeRemapSpec.VelocityBezierCurve)
        assertEquals(resolved, (remap as TimeRemapSpec.VelocityBezierCurve).curve)
        assertEquals(
            resolved,
            CurveGraphBinding.resolveSpeedCurve(withSpeed.activeComposition().clips.getValue(clipId)),
        )

        val reset = CurveGraphBinding.resetSpeedToConstant(withSpeed, clipId, 1f)
        val resetRemap =
            reset
                .activeComposition()
                .clips
                .getValue(clipId)
                .timeRemap
        assertEquals(TimeRemapSpec.ConstantRate(1f), resetRemap)

        // Non-finite / non-positive rates are sanitised to 1x instead of throwing.
        val guarded = CurveGraphBinding.resetSpeedToConstant(withSpeed, clipId, Float.POSITIVE_INFINITY)
        assertEquals(
            TimeRemapSpec.ConstantRate(1f),
            guarded
                .activeComposition()
                .clips
                .getValue(clipId)
                .timeRemap,
        )
    }

    @Test
    fun applyEasingToCurveAndActiveEasingOfRoundTrip() {
        val linear =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0f, Easing.Linear),
                    Keyframe(1_000_000L, 1f, Easing.Linear),
                ),
            )
        assertEquals(Easing.Linear, CurveGraphBinding.activeEasingOf(linear))
        assertEquals(Easing.Linear, CurveGraphBinding.activeEasingOf(KeyframeCurve()))

        val easing = Easing.CubicBezier(0.42f, 0f, 0.58f, 1f)
        val eased = CurveGraphBinding.applyEasingToCurve(linear, easing)
        assertTrue(eased.keyframes.all { it.easing == easing })
        assertEquals(easing, CurveGraphBinding.activeEasingOf(eased))
        // Values and times are untouched by an easing swap.
        assertEquals(linear.keyframes.map { it.value }, eased.keyframes.map { it.value })
        assertEquals(linear.keyframes.map { it.timeUs }, eased.keyframes.map { it.timeUs })
    }

    @Test
    fun timelineCoordinatorSpeedCurveUndoRedoAndPersist() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        val persists = mutableListOf<String>()
        coordinator.onPersist = { _, message -> persists += message }
        val clipId = "Winter Olympics"
        val speedCurve =
            KeyframeCurve(
                listOf(
                    Keyframe(0L, 0.5f, Easing.Linear),
                    Keyframe(8_000_000L, 2f, Easing.Linear),
                ),
            )

        coordinator.updateClipSpeedCurve(clipId, speedCurve)
        val afterCommit =
            coordinator.demoState
                .activeComposition()
                .clips
                .getValue(clipId)
                .timeRemap
        assertTrue(afterCommit is TimeRemapSpec.VelocityBezierCurve)
        assertEquals(listOf("speed curve saved"), persists)
        assertTrue(coordinator.canUndo)

        coordinator.undo()
        val afterUndo =
            coordinator.demoState
                .activeComposition()
                .clips
                .getValue(clipId)
                .timeRemap
        assertEquals(TimeRemapSpec.ConstantRate(1f), afterUndo)

        coordinator.redo()
        val afterRedo =
            coordinator.demoState
                .activeComposition()
                .clips
                .getValue(clipId)
                .timeRemap
        assertTrue(afterRedo is TimeRemapSpec.VelocityBezierCurve)

        coordinator.resetClipSpeedToConstant(clipId, 1f)
        val afterReset =
            coordinator.demoState
                .activeComposition()
                .clips
                .getValue(clipId)
                .timeRemap
        assertEquals(TimeRemapSpec.ConstantRate(1f), afterReset)
        assertEquals("speed curve reset", persists.last())
    }

    @Test
    fun timelineCoordinatorClipTransformPersists() {
        val coordinator = TimelineEditCoordinator(demoProjectState())
        val persists = mutableListOf<String>()
        coordinator.onPersist = { _, message -> persists += message }
        val clipId = "Winter Olympics"
        val committed =
            TransientOverrideMap.of(
                mapOf(
                    OverrideKey(clipId, "transform.pos.x") to 0.25f,
                    OverrideKey(clipId, "transform.scale.z") to 2f,
                ),
            )

        coordinator.updateClipTransform(clipId, committed)
        assertEquals(listOf("clip transform saved"), persists)
        val transform =
            coordinator.demoState
                .activeComposition()
                .clips
                .getValue(clipId)
                .transform
        assertEquals(0.25f, transform.position.x)
        assertEquals(2f, transform.scale.z)
        assertEquals(1f, transform.scale.x)
        assertNull(coordinator.redoStack.firstOrNull())
    }
}

class CurveGraphBindingP0BTest {
    @org.junit.Test fun transformTargetsAndOverrideKeys() {
        val targets = CurveGraphBinding.listTransformTargets("clip1")
        org.junit.Assert.assertEquals(8, targets.size)
        val rot = targets.first { it.paramKey == "rotationDeg" }
        org.junit.Assert.assertEquals("transform.rotation.z", CurveGraphBinding.overrideKeyFor(rot).propertyPath)
        val op = targets.first { it.paramKey == "opacity" }
        org.junit.Assert.assertEquals("transform.opacity", CurveGraphBinding.overrideKeyFor(op).propertyPath)
        org.junit.Assert.assertEquals(com.kinetix3d.render.ClipTransformMath.PROP_OPACITY, "transform.opacity")
    }

    @org.junit.Test fun applyEasingToSegmentIsolation() {
        val curve =
            com.kinetix3d.model.KeyframeCurve(
                listOf(
                    com.kinetix3d.model.Keyframe(0L, 0f, com.kinetix3d.model.Easing.Linear),
                    com.kinetix3d.model.Keyframe(1_000_000L, 1f, com.kinetix3d.model.Easing.Linear),
                    com.kinetix3d.model.Keyframe(2_000_000L, 2f, com.kinetix3d.model.Easing.Linear),
                ),
            )
        val snap =
            com.kinetix3d.model.Easing
                .CubicBezier(0.19f, 1f, 0.22f, 1f)
        val out = CurveGraphBinding.applyEasingToSegment(curve, 0, snap)
        org.junit.Assert.assertEquals(snap, out.segmentEasing(0))
        org.junit.Assert.assertEquals(com.kinetix3d.model.Easing.Linear, out.segmentEasing(1))
        val reset = CurveGraphBinding.applyEasingToSegment(out, 0, com.kinetix3d.model.Easing.Linear)
        org.junit.Assert.assertEquals(com.kinetix3d.model.Easing.Linear, reset.segmentEasing(0))
    }

    @org.junit.Test fun resolveTransformCurveSeedsStatic() {
        val tb =
            com.kinetix3d.model.TransformBlock(
                position = com.kinetix3d.model.Vec3(0.25f, -0.5f, 0f),
                opacity = 0.75f,
            )
        val c = CurveGraphBinding.resolveTransformCurve(tb, "posX", 3_000_000L)
        org.junit.Assert.assertEquals(0.25f, c.keyframes[0].value, 0.001f)
        val oc = CurveGraphBinding.resolveTransformCurve(tb, "opacity", 3_000_000L)
        org.junit.Assert.assertEquals(0.75f, oc.keyframes[0].value, 0.001f)
    }
}
