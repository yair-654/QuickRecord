package com.israel.quickrecord

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class DatesTest {
    private val ms = Instant.parse("2026-11-25T20:05:12.340Z").toEpochMilli()

    @Test fun isoWithMillisecondsAndOffset() {
        assertEquals("2026-11-25T20:05:12.340Z", Times.utc(ms))
        assertEquals("2026-11-25T22:05:12.340+02:00", Times.local(ms, ZoneId.of("Asia/Jerusalem")))
        assertEquals("2026-11-25T20:05:12.340+00:00", Times.local(ms, ZoneId.of("UTC")))
        assertEquals("2026-11-25T20:05:12.000Z", Times.utc(ms - 340))
    }

    @Test fun summerTimeHasItsOwnOffset() {
        val summer = Instant.parse("2026-07-01T12:00:00Z").toEpochMilli()
        assertEquals("2026-07-01T15:00:00.000+03:00", Times.local(summer, ZoneId.of("Asia/Jerusalem")))
    }

    @Test fun sameInEveryLanguage() {
        val before = Locale.getDefault()
        try {
            for (tag in listOf("he", "ar-EG", "fa", "th-TH-u-ca-buddhist")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals("2026-11-25T20:05:12.340Z", Times.utc(ms))
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    // ---- MP4 ----

    private fun box(type: String, body: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()

    private fun header(version: Int): ByteArray = ByteBuffer.allocate(32).put(version.toByte()).array()

    private fun mp4(version: Int, withMoov: Boolean = true): ByteArray {
        val trak = box("trak", box("tkhd", header(version)) + box("mdia", box("mdhd", header(version))))
        val moov = box("moov", box("mvhd", header(version)) + trak + trak)
        return box("ftyp", ByteArray(8)) + box("mdat", ByteArray(100) { 7 }) + (if (withMoov) moov else ByteArray(0))
    }

    private fun <T> onFile(bytes: ByteArray, block: (RandomAccessFile) -> T): Pair<T, ByteArray> {
        val f = File.createTempFile("dates", ".mp4")
        try {
            f.writeBytes(bytes)
            val result = RandomAccessFile(f, "rw").use(block)
            return result to f.readBytes()
        } finally {
            f.delete()
        }
    }

    @Test fun setsTheStartInEveryHeaderAndNothingElse() {
        for ((version, size) in listOf(0 to 4, 1 to 8)) {
            val original = mp4(version)
            val (read, changed) = onFile(original) { assertTrue(Mp4Dates.write(it.channel, ms)); Mp4Dates.read(it.channel) }
            assertEquals(ms / 1000 * 1000, read)
            assertEquals(original.size, changed.size)
            // mvhd + 2 × (tkhd + mdhd): at most that many bytes differ.
            assertTrue(original.indices.count { original[it] != changed[it] } in 1..5 * size)
        }
    }

    @Test fun aFileThatWasNeverClosedIsLeftAlone() {
        val original = mp4(0, withMoov = false)
        val (ok, after) = onFile(original) { assertNull(Mp4Dates.read(it.channel)); Mp4Dates.write(it.channel, ms) }
        assertFalse(ok)
        assertArrayEquals(original, after)
    }
}
