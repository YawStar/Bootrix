package com.yawstar.bootrix.core

import java.security.MessageDigest

/** Reads single small files out of the first image of a WIM. */
class WimReader(private val wim: RandomSource) {
    private class Res(val size: Long, val flags: Int, val offset: Long, val original: Long)
    private class Entry(val res: Res, val hash: ByteArray)

    private val flags: Long
    private val entries: List<Entry>

    private fun bad(why: String): Nothing = throw BootrixException("Cannot read install.wim: $why")

    private fun res(b: ByteArray, o: Int) = Res(b.le64(o) and 0x00FFFFFFFFFFFFFFL, b.u8(o + 7), b.le64(o + 8), b.le64(o + 16))

    init {
        val head = ByteArray(208)
        if (wim.size < head.size) bad("too short")
        wim.read(0, head, 0, head.size)
        if (String(head, 0, 5, Charsets.US_ASCII) != "MSWIM") bad("not a WIM file")
        flags = head.le32(16)
        if (head.le32(20) != 32768L && flags and 2L != 0L) bad("unusual chunk size")
        val table = read(res(head, 48), 32L shl 20)
        entries = (0 until table.size / 50).map {
            Entry(res(table, it * 50), table.copyOfRange(it * 50 + 30, it * 50 + 50))
        }
    }

    /** A whole resource, decompressed. */
    private fun read(r: Res, limit: Long): ByteArray {
        if (r.original < 0 || r.original > limit || r.size > limit * 2 || r.offset + r.size > wim.size) bad("bad entry")
        if (r.flags and 0x10 != 0) bad("solid compression is not supported")
        val stored = ByteArray(r.size.toInt())
        wim.read(r.offset, stored, 0, stored.size)
        if (r.flags and 0x04 == 0) return stored
        val total = r.original.toInt()
        val chunks = (total + 32767) / 32768
        val tableBytes = maxOf(chunks - 1, 0) * 4
        val out = ByteArray(total)
        var start = 0
        for (i in 0 until chunks) {
            val end = if (i == chunks - 1) stored.size - tableBytes else stored.le32(i * 4).toInt()
            val want = minOf(32768, total - i * 32768)
            if (end < start || tableBytes + end > stored.size) bad("bad chunk table")
            val piece = stored.copyOfRange(tableBytes + start, tableBytes + end)
            val plain = when {
                piece.size == want -> piece
                flags and 0x40000L != 0L -> Decompress.lzx(piece, want)
                flags and 0x20000L != 0L -> Decompress.xpress(piece, want)
                else -> bad("unsupported compression")
            }
            plain.copyInto(out, i * 32768)
            start = end
        }
        return out
    }

    /** The file at [path] in image 1, or null if it is not there. */
    fun file(path: String): ByteArray? {
        val meta = entries.firstOrNull { it.res.flags and 0x02 != 0 } ?: bad("no image")
        val m = read(meta.res, 128L shl 20)
        fun align(n: Int) = (n + 7) and 7.inv()
        var dir = align(m.le32(0).toInt()) // root directory entry, after the security data
        var at = -1
        for (name in path.split('/')) {
            val parent = if (at < 0) dir else at
            var child = m.le64(parent + 16).toInt()
            at = -1
            var guard = 0
            while (child > 0 && child + 102 <= m.size && guard++ < 100_000) {
                val length = m.le64(child).toInt()
                if (length < 102) break
                val own = String(m, child + 102, minOf(m.le16(child + 100), m.size - child - 102), Charsets.UTF_16LE)
                val here = child
                child += align(length)
                repeat(m.le16(here + 96)) { child += align(m.le64(child).toInt().coerceAtLeast(38)) }
                if (own.equals(name, true)) { at = here; break }
            }
            if (at < 0) return null
        }
        var hash = m.copyOfRange(at + 64, at + 84)
        // With extra streams the file contents are listed as the unnamed one.
        var stream = at + align(m.le64(at).toInt())
        repeat(m.le16(at + 96)) {
            val h = m.copyOfRange(stream + 16, stream + 36)
            if (m.le16(stream + 36) == 0 && h.any { it.toInt() != 0 }) hash = h
            stream += align(m.le64(stream).toInt().coerceAtLeast(38))
        }
        val entry = entries.firstOrNull { it.hash.contentEquals(hash) } ?: bad("$path has no data")
        val data = read(entry.res, 32L shl 20)
        if (!MessageDigest.getInstance("SHA-1").digest(data).contentEquals(hash)) bad("$path is damaged")
        return data
    }
}
