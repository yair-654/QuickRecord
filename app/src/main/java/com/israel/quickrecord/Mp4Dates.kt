package com.israel.quickrecord

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * The creation time inside MP4 and M4A files. The MP4 standard (ISO/IEC
 * 14496-12) stores it in UTC, as seconds since 1904, in three kinds of box:
 * mvhd (the file), tkhd and mdhd (each track).
 *
 * Android's recorder writes the moment the file was closed. Cameras, galleries
 * and players expect the moment it began, so QuickRecord corrects it once,
 * before the file is fingerprinted. No other byte is touched.
 */
object Mp4Dates {
    private const val EPOCH_OFFSET_S = 2082844800L // 1904-01-01 to 1970-01-01

    /** Epoch milliseconds, or null if the file has none (for example because it was never closed). */
    fun read(ch: FileChannel): Long? {
        val moov = children(ch, 0, ch.size()).firstOrNull { it.type == "moov" } ?: return null
        val mvhd = children(ch, moov.start, moov.end).firstOrNull { it.type == "mvhd" } ?: return null
        val seconds = creationField(ch, mvhd)?.second ?: return null
        return if (seconds <= 0) null else (seconds - EPOCH_OFFSET_S) * 1000
    }

    /** Sets every creation time to [epochMs]. All or nothing: false if the file isn't as expected. */
    fun write(ch: FileChannel, epochMs: Long, out: FileChannel = ch): Boolean {
        val seconds = Math.floorDiv(epochMs, 1000L) + EPOCH_OFFSET_S
        val moov = children(ch, 0, ch.size()).firstOrNull { it.type == "moov" } ?: return false
        val inMoov = children(ch, moov.start, moov.end)
        val headers = ArrayList<Box>()
        headers += inMoov.firstOrNull { it.type == "mvhd" } ?: return false
        for (trak in inMoov.filter { it.type == "trak" }) {
            val inTrak = children(ch, trak.start, trak.end)
            headers += inTrak.firstOrNull { it.type == "tkhd" } ?: return false
            val mdia = inTrak.firstOrNull { it.type == "mdia" } ?: return false
            headers += children(ch, mdia.start, mdia.end).firstOrNull { it.type == "mdhd" } ?: return false
        }
        val places = headers.map { it to (creationField(ch, it)?.first ?: return false) }
        for ((box, long) in places) {
            val b = ByteBuffer.allocate(if (long) 8 else 4)
            if (long) b.putLong(seconds) else b.putInt(seconds.toInt()) // unsigned: good until 2040
            b.flip()
            var at = box.start + 4
            while (b.hasRemaining()) at += out.write(b, at)
        }
        return true
    }

    private class Box(val type: String, val start: Long, val end: Long)

    /** Whether the field has 8 bytes (version 1) instead of 4, and its value in seconds since 1904. */
    private fun creationField(ch: FileChannel, box: Box): Pair<Boolean, Long>? {
        val b = readAt(ch, box.start, 12) ?: return null
        if (box.end - box.start < 12) return null
        return when (b.get(0).toInt()) {
            0 -> false to (b.getInt(4).toLong() and 0xFFFFFFFFL)
            1 -> true to b.getLong(4)
            else -> null
        }
    }

    /** The boxes directly inside [start, end), without reading what's in them. */
    private fun children(ch: FileChannel, start: Long, end: Long): List<Box> {
        val out = ArrayList<Box>()
        var pos = start
        while (pos + 8 <= end) {
            val h = readAt(ch, pos, 8) ?: return out
            var size = h.getInt(0).toLong() and 0xFFFFFFFFL
            val type = String(h.array(), 4, 4, Charsets.US_ASCII)
            var header = 8L
            if (size == 1L) {
                size = (readAt(ch, pos + 8, 8) ?: return out).getLong(0)
                header = 16
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < header || size > end - pos) return out
            out += Box(type, pos + header, pos + size)
            pos += size
        }
        return out
    }

    private fun readAt(ch: FileChannel, pos: Long, n: Int): ByteBuffer? {
        val b = ByteBuffer.allocate(n)
        while (b.hasRemaining()) if (ch.read(b, pos + b.position()) < 0) return null
        return b
    }
}
