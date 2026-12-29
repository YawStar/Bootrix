package com.yawstar.bootrix.core

import java.util.UUID

/**
 * The content of a persistence file: an empty ext3 filesystem, made without
 * Linux tools. Only the tables and the journal have content that matters; free
 * blocks may hold anything, so creating a large file takes seconds, not minutes.
 */
object ExtImage {
    private const val BLOCK = 4096
    private const val PER_GROUP = 32768
    private const val INODE = 256
    private const val MB = 1L shl 20

    /** Bytes that must be at [offset]; [data] null means zeros. */
    class Region(val offset: Long, val length: Long, val data: ByteArray?)

    const val MIN_SIZE = 64 * MB
    const val MAX_SIZE = 512L shl 30

    /**
     * [size] in bytes, a multiple of one megabyte. [label] is what the live system
     * looks for. [config] becomes the content of /persistence.conf when not null.
     * The regions come in order and do not overlap.
     */
    fun build(size: Long, label: String, config: String?, uuid: UUID = UUID.randomUUID()): List<Region> {
        require(size % MB == 0L && size in MIN_SIZE..MAX_SIZE)
        require(label.length in 1..16)
        val perGroup = if (size <= (2048 * MB)) 8192 else 4096
        val table = perGroup * INODE / BLOCK
        var blocks = size / BLOCK
        var groups = ((blocks + PER_GROUP - 1) / PER_GROUP).toInt()
        fun hasSuper(g: Int): Boolean =
            g <= 1 || listOf(3, 5, 7).any { base -> var n = base; while (n < g) n *= base; n == g }
        fun gdtBlocks(n: Int) = (n * 32 + BLOCK - 1) / BLOCK
        // A last group too small to hold its own tables is left out.
        val last = blocks - (groups - 1L) * PER_GROUP
        if (groups > 1 && last < 1 + gdtBlocks(groups) + 2 + table + 64) {
            groups--
            blocks = groups.toLong() * PER_GROUP
        }
        val gdt = gdtBlocks(groups)
        val now = System.currentTimeMillis() / 1000

        val blockMaps = Array(groups) { ByteArray(BLOCK) }
        val inodeMaps = Array(groups) { ByteArray(BLOCK) }
        fun set(map: ByteArray, i: Int) { map[i / 8] = (map[i / 8].toInt() or (1 shl (i % 8))).toByte() }
        val used = IntArray(groups)
        val blockMapAt = LongArray(groups)
        for (g in 0 until groups) {
            val start = g.toLong() * PER_GROUP
            val head = if (hasSuper(g)) 1 + gdt else 0
            blockMapAt[g] = start + head
            used[g] = head + 2 + table
            for (i in 0 until used[g]) set(blockMaps[g], i)
            // Bits past the end of the filesystem or of the inode table count as taken.
            val length = minOf(PER_GROUP.toLong(), blocks - start).toInt()
            for (i in length until BLOCK * 8) set(blockMaps[g], i)
            for (i in perGroup until BLOCK * 8) set(inodeMaps[g], i)
        }

        var group = 0
        var next = used[0]
        fun allocate(): Long {
            while (next >= minOf(PER_GROUP.toLong(), blocks - group.toLong() * PER_GROUP)) {
                group++
                next = used[group]
            }
            set(blockMaps[group], next)
            used[group]++
            return group.toLong() * PER_GROUP + next++
        }

        val out = ArrayList<Region>()
        fun block(at: Long, data: ByteArray) = out.add(Region(at * BLOCK, data.size.toLong(), data))
        val inodes = ByteArray(16 * INODE) // the first block of group 0's table

        fun inode(number: Int, mode: Int, links: Int, bytes: Long, sectors: Long, pointers: LongArray) {
            val at = (number - 1) * INODE
            inodes.put16(at, mode)
            inodes.put32(at + 4, bytes and 0xFFFFFFFFL)
            for (o in intArrayOf(8, 12, 16)) inodes.put32(at + o, now)
            inodes.put16(at + 26, links)
            inodes.put32(at + 28, sectors)
            for (i in pointers.indices) inodes.put32(at + 40 + i * 4, pointers[i])
            inodes.put16(at + 128, 32) // extra inode size
        }

        /** Maps [data] through direct and indirect pointers; returns pointers and blocks used. */
        fun map(data: LongArray): Pair<LongArray, Long> {
            val pointers = LongArray(15)
            var taken = data.size.toLong()
            var at = 0
            while (at < minOf(12, data.size)) { pointers[at] = data[at]; at++ }
            fun indirect(): Long {
                val self = allocate()
                taken++
                val table2 = ByteArray(BLOCK)
                var i = 0
                while (i < BLOCK / 4 && at < data.size) table2.put32(i++ * 4, data[at++])
                block(self, table2)
                return self
            }
            if (at < data.size) pointers[12] = indirect()
            if (at < data.size) {
                val self = allocate()
                taken++
                val table2 = ByteArray(BLOCK)
                var i = 0
                while (at < data.size) table2.put32(i++ * 4, indirect())
                block(self, table2)
                pointers[13] = self
            }
            return pointers to taken
        }

        class Name(val inode: Int, val type: Int, val name: String)
        fun folder(entries: List<Name>): ByteArray {
            val dir = ByteArray(BLOCK)
            var at = 0
            entries.forEachIndexed { i, e ->
                val length = if (i == entries.lastIndex) BLOCK - at else (8 + e.name.length + 3) / 4 * 4
                dir.put32(at, e.inode.toLong())
                dir.put16(at + 4, length)
                dir.put8(at + 6, e.name.length)
                dir.put8(at + 7, e.type)
                dir.putAscii(at + 8, e.name)
                at += length
            }
            return dir
        }

        // The root folder, lost+found, the journal and, if asked for, persistence.conf.
        val rootBlock = allocate()
        val root = arrayListOf(Name(2, 2, "."), Name(2, 2, ".."), Name(11, 2, "lost+found"))
        if (config != null) root.add(Name(12, 1, "persistence.conf"))
        block(rootBlock, folder(root))
        inode(2, 0x41ED, 3, BLOCK.toLong(), 8, longArrayOf(rootBlock))

        val lost = LongArray(4) { allocate() }
        block(lost[0], folder(listOf(Name(11, 2, "."), Name(2, 2, ".."))))
        for (i in 1 until 4) block(lost[i], ByteArray(BLOCK).also { it.put16(4, BLOCK) })
        inode(11, 0x41C0, 2, 4L * BLOCK, 32, lost)

        val journalLength = if (size >= 512 * MB) 4096 else 1024
        val journal = LongArray(journalLength) { allocate() }
        val (journalMap, journalTaken) = map(journal)
        inode(8, 0x8180, 1, journalLength.toLong() * BLOCK, journalTaken * 8, journalMap)

        val id = ByteArray(16)
        for (i in 0 until 8) {
            id[i] = (uuid.mostSignificantBits shr (56 - 8 * i)).toByte()
            id[8 + i] = (uuid.leastSignificantBits shr (56 - 8 * i)).toByte()
        }
        // The journal's own header is big-endian. Start 0 says there is nothing to replay.
        val header = ByteArray(BLOCK)
        fun big(o: Int, v: Long) { for (i in 0 until 4) header[o + i] = (v shr (24 - 8 * i)).toByte() }
        big(0, 0xC03B3998L); big(4, 4)
        big(12, BLOCK.toLong()); big(16, journalLength.toLong()); big(20, 1); big(24, 1)
        id.copyInto(header, 48)
        big(64, 1)
        id.copyInto(header, 256)
        block(journal[0], header)
        for (i in 1 until journalLength) out.add(Region(journal[i] * BLOCK, BLOCK.toLong(), null))

        if (config != null) {
            val text = config.toByteArray(Charsets.US_ASCII)
            val at = allocate()
            block(at, ByteArray(BLOCK).also { text.copyInto(it) })
            inode(12, 0x81A4, 1, text.size.toLong(), 8, longArrayOf(at))
        }
        val reserved = if (config != null) 12 else 11
        for (i in 0 until reserved) set(inodeMaps[0], i)

        val descriptors = ByteArray(gdt * BLOCK)
        var freeBlocks = 0L
        for (g in 0 until groups) {
            val start = g.toLong() * PER_GROUP
            val free = (minOf(PER_GROUP.toLong(), blocks - start) - used[g]).toInt()
            freeBlocks += free
            val at = g * 32
            descriptors.put32(at, blockMapAt[g])
            descriptors.put32(at + 4, blockMapAt[g] + 1)
            descriptors.put32(at + 8, blockMapAt[g] + 2)
            descriptors.put16(at + 12, free)
            descriptors.put16(at + 14, if (g == 0) perGroup - reserved else perGroup)
            descriptors.put16(at + 16, if (g == 0) 2 else 0)
            block(blockMapAt[g], blockMaps[g])
            block(blockMapAt[g] + 1, inodeMaps[g])
            val tableAt = blockMapAt[g] + 2
            if (g == 0) {
                block(tableAt, inodes)
                out.add(Region((tableAt + 1) * BLOCK, (table - 1L) * BLOCK, null))
            } else out.add(Region(tableAt * BLOCK, table.toLong() * BLOCK, null))
        }

        fun superblock(g: Int): ByteArray {
            val s = ByteArray(1024)
            s.put32(0, groups.toLong() * perGroup)
            s.put32(4, blocks)
            s.put32(12, freeBlocks)
            s.put32(16, groups.toLong() * perGroup - reserved)
            s.put32(24, 2); s.put32(28, 2)
            s.put32(32, PER_GROUP.toLong()); s.put32(36, PER_GROUP.toLong())
            s.put32(40, perGroup.toLong())
            s.put32(48, now)
            s.put16(54, 0xFFFF) // no check after a number of mounts
            s.put16(56, 0xEF53)
            s.put16(58, 1) // clean
            s.put16(60, 1) // on errors: continue
            s.put32(64, now)
            s.put32(76, 1)
            s.put32(84, 11)
            s.put16(88, INODE)
            s.put16(90, g)
            s.put32(92, 0x4) // has_journal
            s.put32(96, 0x2) // filetype
            s.put32(100, 0x3) // sparse_super, large_file
            id.copyInto(s, 104)
            s.putAscii(120, label)
            s.put32(224, 8) // journal inode
            s.put32(256, 0xC) // user_xattr, acl
            s.put32(264, now)
            s.put16(348, 32); s.put16(350, 32)
            return s
        }
        for (g in 0 until groups) if (hasSuper(g)) {
            val start = g.toLong() * PER_GROUP
            val first = ByteArray(BLOCK)
            superblock(g).copyInto(first, if (g == 0) 1024 else 0)
            block(start, first)
            block(start + 1, descriptors)
        }

        out.sortBy { it.offset }
        // Signatures of an older filesystem near the end would confuse the system that looks for ours.
        val end = out.last().offset + out.last().length
        val tail = maxOf(end, size - MB)
        if (tail < size) out.add(Region(tail, size - tail, null))
        return out
    }

    /** The label of an ext filesystem, or null when [head] (its first 2 KiB) is not one. */
    fun label(head: ByteArray): String? {
        if (head.size < 2048 || head.le16(1024 + 56) != 0xEF53) return null
        return String(head, 1024 + 120, 16, Charsets.US_ASCII).substringBefore('\u0000')
    }
}
