package com.kinetix3d.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class QrMatrixEncoderTest {
    private fun finderOk(
        m: QrMatrix,
        x0: Int,
        y0: Int,
    ): Boolean {
        for (dy in 0..6) {
            for (dx in 0..6) {
                val expected =
                    dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx in 2..4 && dy in 2..4)
                if (m[x0 + dx, y0 + dy] != expected) return false
            }
        }
        return true
    }

    @Test
    fun `short payload encodes at version 1 with finder patterns`() {
        val qr = QrMatrixEncoder.encode("HELLO")
        assertEquals(1, qr.version)
        assertEquals(21, qr.size)
        assertTrue(finderOk(qr, 0, 0))
        assertTrue(finderOk(qr, qr.size - 7, 0))
        assertTrue(finderOk(qr, 0, qr.size - 7))
        // Timing strip alternates.
        assertTrue(qr[8, 6])
        assertTrue(!qr[9, 6])
    }

    @Test
    fun `600 byte payload fits version 20 ECC M`() {
        val payload = "kinetix3d://p/v1/" + "A".repeat(600 - 17)
        val qr = QrMatrixEncoder.encode(payload)
        assertTrue(qr.version in 14..20, "version=${qr.version}")
        assertEquals(17 + 4 * qr.version, qr.size)
        assertTrue(finderOk(qr, 0, 0))
        val density = qr.modules.count { it }.toDouble() / qr.modules.size
        assertTrue(density in 0.30..0.70, "density=$density")
    }

    @Test
    fun `encoding is deterministic`() {
        assertEquals(
            QrMatrixEncoder.encode("kinetix3d://p/v1/abc"),
            QrMatrixEncoder.encode("kinetix3d://p/v1/abc"),
        )
    }

    @Test
    fun `oversized payload is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            QrMatrixEncoder.encode("x".repeat(2000))
        }
    }

    @Test
    fun `capacity table matches known ECC M byte capacities`() {
        assertEquals(14, QrMatrixEncoder.maxPayloadBytes(1, QrEcLevel.M))
        assertEquals(42, QrMatrixEncoder.maxPayloadBytes(3, QrEcLevel.M))
        assertEquals(62, QrMatrixEncoder.maxPayloadBytes(4, QrEcLevel.M))
        assertEquals(666, QrMatrixEncoder.maxPayloadBytes(20, QrEcLevel.M))
        assertTrue(QrMatrixEncoder.maxPayloadBytes(20, QrEcLevel.L) > 850)
    }
}
