package com.muxics.app

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Writes iTunes-style tags (title, artist, album, cover) into an .m4a so every player, the gallery and
 * the Flixisx server see real metadata. Replaces the file's `udta` and shifts chunk offsets when needed.
 */
internal object Mp4Tagger {
    private fun be(n: Int) = ByteBuffer.allocate(4).putInt(n).array()
    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val size = 8 + parts.sumOf { it.size }
        val b = ByteBuffer.allocate(size).putInt(size).put(type.toByteArray(Charsets.ISO_8859_1))
        parts.forEach { b.put(it) }
        return b.array()
    }
    private fun item(type: String, flags: Int, data: ByteArray) = box(type, box("data", be(flags), be(0), data))
    private fun text(type: String, v: String) = item(type, 1, v.toByteArray(Charsets.UTF_8))

    private fun udta(title: String, artist: String, album: String, jpeg: ByteArray?): ByteArray {
        val items = mutableListOf(text("©nam", title), text("©ART", artist), text("aART", artist), text("©alb", album))
        if (jpeg != null) items += item("covr", 13, jpeg)
        val hdlr = box("hdlr", be(0), be(0), "mdir".toByteArray(), "appl".toByteArray(), be(0), be(0), byteArrayOf(0))
        return box("udta", box("meta", be(0), hdlr, box("ilst", *items.toTypedArray())))
    }

    private val containers = setOf("trak", "mdia", "minf", "stbl")

    private fun patchOffsets(buf: ByteArray, start: Int, end: Int, delta: Int) {
        var p = start
        while (p + 8 <= end) {
            val size = ByteBuffer.wrap(buf, p, 4).int
            if (size < 8 || p + size > end) return
            val type = String(buf, p + 4, 4, Charsets.ISO_8859_1)
            when (type) {
                in containers -> patchOffsets(buf, p + 8, p + size, delta)
                "stco" -> { val n = ByteBuffer.wrap(buf, p + 12, 4).int; for (i in 0 until n) { val at = p + 16 + i * 4; ByteBuffer.wrap(buf, at, 4).putInt(ByteBuffer.wrap(buf, at, 4).int + delta) } }
                "co64" -> { val n = ByteBuffer.wrap(buf, p + 12, 4).int; for (i in 0 until n) { val at = p + 16 + i * 8; ByteBuffer.wrap(buf, at, 8).putLong(ByteBuffer.wrap(buf, at, 8).long + delta) } }
            }
            p += size
        }
    }

    /** Returns true when tags were written; on any problem the original file is left untouched. */
    fun tag(file: File, title: String, artist: String, album: String, jpeg: ByteArray?): Boolean = try {
        RandomAccessFile(file, "r").use { raf ->
            // top-level scan
            var pos = 0L; var moovAt = -1L; var moovSize = 0L; var mdatAt = Long.MAX_VALUE
            while (pos + 8 <= raf.length()) {
                raf.seek(pos)
                var size = raf.readInt().toLong() and 0xFFFFFFFFL
                val type = ByteArray(4).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
                if (size == 1L) size = raf.readLong() else if (size == 0L) size = raf.length() - pos
                if (size < 8) break
                if (type == "moov") { moovAt = pos; moovSize = size }
                if (type == "mdat" && mdatAt == Long.MAX_VALUE) mdatAt = pos
                pos += size
            }
            if (moovAt < 0 || moovSize > 64L * 1024 * 1024) return false
            val oldMoov = ByteArray(moovSize.toInt()).also { raf.seek(moovAt); raf.readFully(it) }
            // rebuild moov without an existing udta, then append ours
            val kept = java.io.ByteArrayOutputStream()
            var p = 8
            while (p + 8 <= oldMoov.size) {
                val s = ByteBuffer.wrap(oldMoov, p, 4).int
                if (s < 8 || p + s > oldMoov.size) return false
                if (String(oldMoov, p + 4, 4, Charsets.ISO_8859_1) != "udta") kept.write(oldMoov, p, s)
                p += s
            }
            val body = kept.toByteArray() + udta(title, artist, album, jpeg)
            val newMoov = ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put("moov".toByteArray()).put(body).array()
            val delta = newMoov.size - oldMoov.size
            if (moovAt < mdatAt && delta != 0) patchOffsets(newMoov, 8, newMoov.size, delta)
            val out = File(file.parentFile, file.name + ".tag")
            out.outputStream().buffered().use { o ->
                val buf = ByteArray(256 * 1024)
                fun copy(from: Long, to: Long) { raf.seek(from); var left = to - from; while (left > 0) { val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break; o.write(buf, 0, n); left -= n } }
                copy(0, moovAt); o.write(newMoov); copy(moovAt + moovSize, raf.length())
            }
            if (!out.renameTo(file)) { file.delete(); out.renameTo(file) }
        }
        true
    } catch (_: Exception) { File(file.parentFile, file.name + ".tag").delete(); false }
}
