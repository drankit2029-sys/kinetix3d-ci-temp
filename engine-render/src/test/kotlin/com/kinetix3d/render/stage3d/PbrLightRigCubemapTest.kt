package com.kinetix3d.render.stage3d

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PbrLightRigCubemapTest {
    @Test
    fun `cubemapFaceOffset maps every face to zoffset`() {
        for (face in 0..5) {
            assertEquals(Triple(0, 0, face), PbrLightRig.cubemapFaceOffset(face))
        }
    }

    @Test
    fun `buildStudioCubemap uploads faces via zoffset not xoffset`() {
        val candidates =
            listOf(
                File("src/main/kotlin/com/kinetix3d/render/stage3d/PbrLightRig.kt"),
                File("engine-render/src/main/kotlin/com/kinetix3d/render/stage3d/PbrLightRig.kt"),
            )
        val file = candidates.first { it.isFile }
        val text = file.readText()
        assertFalse(text.contains("tex.setImage(engine, level, face, 0, 0"))
        assertTrue(text.contains("xOffset, yOffset, zOffset") || text.contains("0, 0, face"))
    }
}
