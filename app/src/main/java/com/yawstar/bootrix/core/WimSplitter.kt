package com.yawstar.bootrix.core

/**
 * Splits install.wim into install.swm, install2.swm ... without recompressing,
 * so that every part fits on FAT32. Each part is exposed as a virtual file.
 */
object WimSplitter {
    private const val HEADER = 208
    private const val ENTRY = 50
    private const val META = 0x02
    private const val COMPRESSED = 0x04
    private const val SOLID = 0x10

    private class Res(val size: Long, val flags: Int, val offset: Long, val original: Long)

    private fun res(b: ByteArray, o: Int) = Res(b.le64(o) and 0x00FFFFFFFFFFFFFFL, b.u8(o + 7), b.le64(o + 8), b.le64(o + 16))

    private fun putRes(b: ByteArray, o: Int, size: Long, flags: Int, offset: Long, original: Long) {
        b.put64(o, size)
        b.put8(o + 7, flags)
        b.put64(o + 8, offset)
        b.put64(o + 16, original)
    }

    private class Part {
        val entries = ArrayList<ByteArray>()
        var bytes = 0L
    }

    /** Joins ranges that follow each other in the same source. */
    private fun merge(list: List<Pair<RandomSource, Pair<Long, Long>>>): List<Pair<RandomSource, Pair<Long, Long>>> {
        val out = ArrayList<Pair<RandomSource, Pair<Long, Long>>>()
        for (item in list) {
            val last = out.lastOrNull()
            if (last != null && last.first === item.first && last.second.first + last.second.second == item.second.first)
                out[out.size - 1] = last.first to (last.second.first to last.second.second + item.second.second)
            else out.add(item)
        }
        return out
    }

    private class Segments(private val list: List<Pair<RandomSource, Pair<Long, Long>>>) : RandomSource {
        override val size = list.sumOf { it.second.second }
        override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) {
            var skip = pos
            var o = off
            var left = len
            for ((src, range) in list) {
                if (left == 0) break
                val (start, length) = range
                if (skip >= length) { skip -= length; continue }
                val n = minOf(left.toLong(), length - skip).toInt()
                src.read(start + skip, buf, o, n)
                skip = 0; o += n; left -= n
            }
            if (left != 0) throw BootrixException("WIM read past end")
        }
    }

    fun split(wim: RandomSource, maxPart: Long = 3800L shl 20): List<RandomSource> {
        val head = ByteArray(HEADER)
        wim.read(0, head, 0, HEADER)
        if (String(head, 0, 5, Charsets.US_ASCII) != "MSWIM") throw BootrixException("install.wim is not a WIM file")
        if (head.le16(42) != 1) throw BootrixException("install.wim is already split")
        val table = res(head, 48)
        val xml = res(head, 72)
        val boot = res(head, 96)
        if (table.flags and (COMPRESSED or SOLID) != 0 || table.size > (64L shl 20))
            throw BootrixException("Unsupported WIM lookup table")
        val data = ByteArray(table.size.toInt())
        wim.read(table.offset, data, 0, data.size)

        val entries = (0 until data.size / ENTRY).map { data.copyOfRange(it * ENTRY, (it + 1) * ENTRY) }
        if (entries.any { it.u8(7) and SOLID != 0 }) throw BootrixException("Solid (ESD) images cannot be split")
        val ordered = entries.filter { it.u8(7) and META != 0 } +
            entries.filter { it.u8(7) and META == 0 }.sortedBy { it.le64(8) }

        val overhead = HEADER + xml.size
        val parts = arrayListOf(Part())
        for (e in ordered) {
            val cost = res(e, 0).size + ENTRY
            var p = parts.last()
            val isMeta = e.u8(7) and META != 0
            if (!isMeta && p.entries.isNotEmpty() && p.bytes + cost + overhead > maxPart) {
                p = Part()
                parts.add(p)
            }
            if (p.bytes + cost + overhead > 0xFFFFFFFFL) throw BootrixException("A WIM resource is too large to split")
            p.entries.add(e)
            p.bytes += cost
        }

        return parts.mapIndexed { index, part ->
            val segments = ArrayList<Pair<RandomSource, Pair<Long, Long>>>()
            val h = head.copyOf()
            segments.add(BytesSource(h) to (0L to HEADER.toLong()))
            val newTable = ByteArray(part.entries.size * ENTRY)
            var offset = HEADER.toLong()
            var bootOffset = 0L
            var bootSize: Res? = null
            part.entries.forEachIndexed { i, e ->
                val r = res(e, 0)
                if (boot.offset != 0L && r.offset == boot.offset) { bootOffset = offset; bootSize = r }
                segments.add(wim to (r.offset to r.size))
                val ne = e.copyOf()
                ne.put64(8, offset)
                ne.put16(24, index + 1)
                ne.copyInto(newTable, i * ENTRY)
                offset += r.size
            }
            segments.add(BytesSource(newTable) to (0L to newTable.size.toLong()))
            val tableAt = offset
            offset += newTable.size
            segments.add(wim to (xml.offset to xml.size))
            h.put32(16, h.le32(16) or 0x08)          // SPANNED
            h.put16(40, index + 1)
            h.put16(42, parts.size)
            putRes(h, 48, newTable.size.toLong(), table.flags, tableAt, newTable.size.toLong())
            putRes(h, 72, xml.size, xml.flags, offset, xml.original)
            val b = bootSize
            if (b != null) putRes(h, 96, b.size, b.flags, bootOffset, b.original) else h.fill(0, 96, 120)
            h.fill(0, 124, 148)                      // drop integrity table
            Segments(merge(segments))
        }
    }
}
