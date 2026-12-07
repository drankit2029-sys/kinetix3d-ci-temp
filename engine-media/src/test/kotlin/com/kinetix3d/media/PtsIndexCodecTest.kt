package com.kinetix3d.media

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PtsIndexCodecTest {
    private fun tempDir(): File = Files.createTempDirectory("ptsidx-test").toFile()

    @Test
    fun `encode decode round trips exact fields`() {
        val index =
            PtsIndex(
                durationUs = 3_333_333L,
                sampleCount = 100,
                syncPtsUs = longArrayOf(0L, 500_000L, 1_000_000L, 3_000_000L),
            )
        val decoded = PtsIndexCodec.decode(PtsIndexCodec.encode(index))
        assertEquals(index.durationUs, decoded.durationUs)
        assertEquals(index.sampleCount, decoded.sampleCount)
        assertTrue(index.syncPtsUs.contentEquals(decoded.syncPtsUs))
        assertEquals(index, decoded)
    }

    @Test
    fun `encode sorts unsorted syncPtsUs ascending`() {
        val index = PtsIndex(durationUs = 10L, sampleCount = 3, syncPtsUs = longArrayOf(9L, 1L, 5L))
        val decoded = PtsIndexCodec.decode(PtsIndexCodec.encode(index))
        assertTrue(longArrayOf(1L, 5L, 9L).contentEquals(decoded.syncPtsUs))
    }

    @Test
    fun `compact little endian layout magic version header and crc32`() {
        val index = PtsIndex(durationUs = 7L, sampleCount = 2, syncPtsUs = longArrayOf(1L, 4L))
        val bytes = PtsIndexCodec.encode(index)
        assertEquals(PtsIndexCodec.HEADER_BYTES + 2 * 8, bytes.size)
        // magic KPTX
        assertEquals(0x4B, bytes[0].toInt() and 0xFF)
        assertEquals(0x50, bytes[1].toInt() and 0xFF)
        assertEquals(0x54, bytes[2].toInt() and 0xFF)
        assertEquals(0x58, bytes[3].toInt() and 0xFF)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(4)
        assertEquals(PtsIndexCodec.VERSION, buf.short.toInt())
        val crc = buf.int // skip crc field
        assertEquals(7L, buf.long)
        assertEquals(2, buf.int)
        assertEquals(2, buf.int)
        assertEquals(1L, buf.long)
        assertEquals(4L, buf.long)
    }

    @Test
    fun `contentEquals and contentHashCode compare syncPtsUs by content`() {
        val a = PtsIndex(1L, 1, longArrayOf(1L, 2L, 3L))
        val b = PtsIndex(1L, 1, longArrayOf(1L, 2L, 3L))
        assertTrue(a.contentEquals(b))
        assertEquals(a.contentHashCode(), b.contentHashCode())
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertFalse(a.contentEquals(PtsIndex(1L, 1, longArrayOf(1L, 2L, 4L))))
        assertFalse(a.contentEquals(PtsIndex(2L, 1, longArrayOf(1L, 2L, 3L))))
        assertFalse(a.contentEquals(PtsIndex(1L, 2, longArrayOf(1L, 2L, 3L))))
    }

    @Test
    fun `encode rejects negative durationUs and sampleCount`() {
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.encode(PtsIndex(-1L, 0, longArrayOf())) }
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.encode(PtsIndex(0L, -1, longArrayOf())) }
    }

    @Test
    fun `writeAtomic round trips readOrNull with no tmp leftovers`() {
        val dir = tempDir()
        try {
            val file = File(dir, "clip.ptsidx")
            val index = PtsIndex(12_345L, 42, longArrayOf(0L, 40_000L, 80_000L))
            val returned = PtsIndexCodec.writeAtomic(file, index)
            assertEquals(file, returned)
            assertTrue(file.isFile)
            // zero .tmp leftovers
            val leftovers = dir.listFiles { f -> f.name.endsWith(".tmp") } ?: emptyArray()
            assertEquals(0, leftovers.size, "tmp leftovers: ${leftovers.toList()}")
            assertFalse(File(file.path + ".tmp").exists())
            val read = PtsIndexCodec.readOrNull(file)
            assertNotNull(read)
            assertEquals(index.durationUs, read.durationUs)
            assertEquals(index.sampleCount, read.sampleCount)
            assertTrue(index.syncPtsUs.contentEquals(read.syncPtsUs))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `writeAtomic creates parent directories`() {
        val dir = tempDir()
        try {
            val file = File(dir, "nested/deeper/x.ptsidx")
            PtsIndexCodec.writeAtomic(file, PtsIndex(0L, 0, longArrayOf()))
            assertTrue(file.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `readOrNull returns null when missing or corrupt`() {
        val dir = tempDir()
        try {
            assertNull(PtsIndexCodec.readOrNull(File(dir, "nope.ptsidx")))
            val bad = File(dir, "bad.ptsidx")
            bad.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertNull(PtsIndexCodec.readOrNull(bad))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `rejects bad magic`() {
        val bytes = PtsIndexCodec.encode(PtsIndex(1L, 1, longArrayOf(0L)))
        bytes[0] = 'X'.code.toByte()
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(bytes) }
    }

    @Test
    fun `rejects unsupported version`() {
        val bytes = PtsIndexCodec.encode(PtsIndex(1L, 1, longArrayOf(0L)))
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(4, 99.toShort()) // version field at offset 4; CRC now stale, but version check fires first
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(bytes) }
    }

    @Test
    fun `rejects truncated payload`() {
        val bytes = PtsIndexCodec.encode(PtsIndex(1L, 1, longArrayOf(0L, 1L, 2L)))
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(bytes.copyOf(bytes.size - 1)) }
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(bytes.copyOf(PtsIndexCodec.HEADER_BYTES - 1)) }
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(ByteArray(0)) }
    }

    @Test
    fun `rejects crafted overflow syncCount without huge allocation`() {
        // Hand-crafted minimal header with syncCount = Int.MAX_VALUE but no payload.
        val buf = ByteBuffer.allocate(PtsIndexCodec.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("KPTX".toByteArray(Charsets.US_ASCII))
        buf.putShort(PtsIndexCodec.VERSION.toShort())
        buf.putInt(0) // crc32
        buf.putLong(0L) // durationUs
        buf.putInt(0) // sampleCount
        buf.putInt(Int.MAX_VALUE) // syncCount overflow attempt
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(buf.array()) }
        // syncCount beyond the 1_000_000 ceiling
        val buf2 = ByteBuffer.allocate(PtsIndexCodec.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf2.put("KPTX".toByteArray(Charsets.US_ASCII))
        buf2.putShort(PtsIndexCodec.VERSION.toShort())
        buf2.putInt(0)
        buf2.putLong(0L)
        buf2.putInt(0)
        buf2.putInt(1_000_001)
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(buf2.array()) }
    }

    @Test
    fun `rejects negative durationUs and sampleCount on decode`() {
        // craft with valid CRC over payload to prove field validation, not just CRC
        fun craft(
            durationUs: Long,
            sampleCount: Int,
        ): ByteArray {
            val payload = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            payload.putLong(durationUs).putInt(sampleCount).putInt(0)
            val payloadBytes = payload.array()
            val crc =
                java.util.zip
                    .CRC32()
                    .apply { update(payloadBytes) }
                    .value
                    .toInt()
            val buf = ByteBuffer.allocate(PtsIndexCodec.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            buf.put("KPTX".toByteArray(Charsets.US_ASCII))
            buf.putShort(PtsIndexCodec.VERSION.toShort())
            buf.putInt(crc)
            buf.put(payloadBytes)
            return buf.array()
        }
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(craft(-1L, 0)) }
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(craft(0L, -1)) }
    }

    @Test
    fun `rejects non decreasing violation in syncPtsUs`() {
        // craft sorted-violating payload with valid CRC
        val payload = ByteBuffer.allocate(16 + 16).order(ByteOrder.LITTLE_ENDIAN)
        payload
            .putLong(0L)
            .putInt(0)
            .putInt(2)
            .putLong(5L)
            .putLong(4L)
        val payloadBytes = payload.array()
        val crc =
            java.util.zip
                .CRC32()
                .apply { update(payloadBytes) }
                .value
                .toInt()
        val buf = ByteBuffer.allocate(PtsIndexCodec.HEADER_BYTES + 16).order(ByteOrder.LITTLE_ENDIAN)
        buf
            .put(
                "KPTX".toByteArray(Charsets.US_ASCII),
            ).putShort(PtsIndexCodec.VERSION.toShort())
            .putInt(crc)
            .put(payloadBytes)
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(buf.array()) }
    }

    @Test
    fun `rejects single bit CRC32 corruption`() {
        val bytes = PtsIndexCodec.encode(PtsIndex(99L, 5, longArrayOf(0L, 33_333L, 66_666L)))
        // flip one bit in the payload (durationUs) without fixing CRC
        val corrupt = bytes.copyOf()
        corrupt[PtsIndexCodec.HEADER_BYTES - 16] = (corrupt[PtsIndexCodec.HEADER_BYTES - 16].toInt() xor 0x01).toByte()
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(corrupt) }
        // flip one bit inside syncPtsUs payload
        val corrupt2 = bytes.copyOf()
        val idx = PtsIndexCodec.HEADER_BYTES + 3
        corrupt2[idx] = (corrupt2[idx].toInt() xor 0x02).toByte()
        assertFailsWith<IllegalArgumentException> { PtsIndexCodec.decode(corrupt2) }
    }

    // ---- PtsIndexLookup ----------------------------------------------------

    @Test
    fun `nearestSyncBefore empty array returns 0`() {
        assertEquals(0L, PtsIndexLookup.nearestSyncBefore(longArrayOf(), 123L))
        assertEquals(0L, PtsIndexLookup.nearestSyncBefore(longArrayOf(), 0L))
    }

    @Test
    fun `nearestSyncBefore before first returns first`() {
        val sync = longArrayOf(100L, 200L, 300L)
        assertEquals(100L, PtsIndexLookup.nearestSyncBefore(sync, 50L))
        assertEquals(100L, PtsIndexLookup.nearestSyncBefore(sync, 0L))
        assertEquals(100L, PtsIndexLookup.nearestSyncBefore(sync, -5L))
    }

    @Test
    fun `nearestSyncBefore exact hit returns target`() {
        val sync = longArrayOf(100L, 200L, 300L)
        assertEquals(100L, PtsIndexLookup.nearestSyncBefore(sync, 100L))
        assertEquals(200L, PtsIndexLookup.nearestSyncBefore(sync, 200L))
        assertEquals(300L, PtsIndexLookup.nearestSyncBefore(sync, 300L))
    }

    @Test
    fun `nearestSyncBefore between keyframes returns greatest syncPts not exceeding target`() {
        val sync = longArrayOf(0L, 100L, 250L, 1000L)
        assertEquals(0L, PtsIndexLookup.nearestSyncBefore(sync, 50L))
        assertEquals(100L, PtsIndexLookup.nearestSyncBefore(sync, 249L))
        assertEquals(250L, PtsIndexLookup.nearestSyncBefore(sync, 251L))
        assertEquals(250L, PtsIndexLookup.nearestSyncBefore(sync, 999L))
    }

    @Test
    fun `nearestSyncBefore past last returns last`() {
        val sync = longArrayOf(100L, 200L, 300L)
        assertEquals(300L, PtsIndexLookup.nearestSyncBefore(sync, 301L))
        assertEquals(300L, PtsIndexLookup.nearestSyncBefore(sync, Long.MAX_VALUE))
    }

    @Test
    fun `nearestSyncBefore PtsIndex overload`() {
        val index = PtsIndex(1_000L, 10, longArrayOf(0L, 500L))
        assertEquals(500L, PtsIndexLookup.nearestSyncBefore(index, 750L))
        assertEquals(0L, PtsIndexLookup.nearestSyncBefore(PtsIndex(0L, 0, longArrayOf()), 750L))
    }
}
