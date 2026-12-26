package com.yawstar.bootrix.core

import java.security.SecureRandom
import java.util.Calendar

/** Creates an exFAT volume and fills it. Directories and metadata are written by [finish]. */
class ExFatVolume(
    private val dev: BlockDevice, private val part: Partition, label: String, clusterShift: Int = 0
) {
    private class Node(val name: String, val isDir: Boolean) {
        var cluster = 0L
        var size = 0L
        val children = LinkedHashMap<String, Node>()
    }

    private val label = label.trim().take(11)
    /** Sectors per cluster as a power of two; 0 picks by partition size. */
    private val spcShift = when {
        clusterShift > 0 -> clusterShift
        part.sectors <= 524288 -> 3           // 4 KiB
        part.sectors <= 67108864 -> 6         // 32 KiB
        else -> 8                             // 128 KiB
    }
    private val spc = 1 shl spcShift
    private val clusterBytes = spc * 512
    private val fatOffset = 2048L
    private val fatLength = (((part.sectors - fatOffset) / spc + 2) * 4 + 511) / 512
    private val heap = alignUp(fatOffset + fatLength, 2048)
    private val count = (part.sectors - heap) / spc
    private val fat = IntArray((count + 2).toInt())
    private var next = 2L
    private val root = Node("", true)

    private val upcase = upcaseTable()
    private val bitmapBytes = (count + 7) / 8
    private val bitmapCluster: Long
    private val upcaseCluster: Long

    init {
        fat[0] = -8          // 0xFFFFFFF8
        fat[1] = -1
        bitmapCluster = allocate(clustersFor(bitmapBytes))
        upcaseCluster = allocate(clustersFor(upcase.size.toLong()))
        root.cluster = allocate(1)
    }

    private fun clustersFor(bytes: Long) = maxOf(1L, (bytes + clusterBytes - 1) / clusterBytes)

    private fun allocate(n: Long): Long {
        if (next + n > count + 2) throw BootrixException("Not enough space on the drive")
        val first = next
        for (i in 0 until n) fat[(first + i).toInt()] = if (i == n - 1) -1 else (first + i + 1).toInt()
        next += n
        return first
    }

    private fun lba(c: Long) = part.startLba + heap + (c - 2) * spc

    private fun dirFor(parts: List<String>): Node {
        var d = root
        for (p in parts) d = d.children.getOrPut(p.uppercase()) { Node(p, true) }
        return d
    }

    fun mkdirs(path: String) { dirFor(path.split('/').filter { it.isNotEmpty() }) }

    fun addFile(path: String, src: RandomSource, progress: Progress? = null, onBytes: (Int) -> Unit = {}): WrittenFile? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        val dir = dirFor(parts.dropLast(1))
        if (parts.last().length > 255) throw BootrixException("Name too long: $path")
        if (dir.children.containsKey(parts.last().uppercase())) throw BootrixException("Duplicate file: $path")
        val node = Node(parts.last(), false)
        dir.children[parts.last().uppercase()] = node
        node.size = src.size
        if (src.size == 0L) return null
        node.cluster = allocate(clustersFor(src.size))
        val buf = ByteArray(1 shl 20)
        var pos = 0L
        val crc = java.util.zip.CRC32()
        var at = lba(node.cluster)
        while (pos < src.size) {
            progress?.checkCancel()
            val n = minOf(src.size - pos, buf.size.toLong()).toInt()
            src.read(pos, buf, 0, n)
            crc.update(buf, 0, n)
            // Only the last piece is short; fill its cluster so the next file follows on.
            val padded = minOf(alignUp(n.toLong(), clusterBytes.toLong()), buf.size.toLong()).toInt()
            buf.fill(0, n, padded)
            dev.write(at, buf, 0, padded / 512)
            at += padded / 512
            pos += n
            onBytes(n)
        }
        return WrittenFile(path, lba(node.cluster), src.size, crc.value)
    }

    private fun setSize(n: Node) = 2 + (n.name.length + 14) / 15
    private fun dirBytes(d: Node): Long =
        32L * (d.children.values.sumOf { setSize(it) } + if (d === root) 3 else 0)

    private val stamp: Long = Calendar.getInstance().let {
        (((it.get(Calendar.YEAR) - 1980).toLong() shl 25) or ((it.get(Calendar.MONTH) + 1).toLong() shl 21) or
            (it.get(Calendar.DAY_OF_MONTH).toLong() shl 16) or (it.get(Calendar.HOUR_OF_DAY).toLong() shl 11) or
            (it.get(Calendar.MINUTE).toLong() shl 5) or (it.get(Calendar.SECOND) / 2).toLong())
    }

    private fun entrySet(b: ByteArray, at: Int, n: Node): Int {
        val len = setSize(n) * 32
        b.put8(at, 0x85)
        b.put8(at + 1, setSize(n) - 1)
        b.put16(at + 4, if (n.isDir) 0x10 else 0x20)
        b.put32(at + 8, stamp); b.put32(at + 12, stamp); b.put32(at + 16, stamp)
        var hash = 0
        for (ch in n.name) {
            val u = ch.uppercaseChar().code
            hash = (((hash and 1) shl 15) + (hash shr 1) + (u and 0xFF)) and 0xFFFF
            hash = (((hash and 1) shl 15) + (hash shr 1) + (u shr 8)) and 0xFFFF
        }
        val s = at + 32
        b.put8(s, 0xC0)
        b.put8(s + 1, 1)
        b.put8(s + 3, n.name.length)
        b.put16(s + 4, hash)
        b.put64(s + 8, n.size)
        b.put32(s + 20, n.cluster)
        b.put64(s + 24, n.size)
        n.name.forEachIndexed { i, ch ->
            val e = at + 64 + i / 15 * 32
            b.put8(e, 0xC1)
            b.put16(e + 2 + i % 15 * 2, ch.code)
        }
        var sum = 0
        for (i in 0 until len) {
            if (i == 2 || i == 3) continue
            sum = (((sum and 1) shl 15) + (sum shr 1) + (b[at + i].toInt() and 0xFF)) and 0xFFFF
        }
        b.put16(at + 2, sum)
        return at + len
    }

    private fun allDirs(d: Node): List<Node> =
        listOf(d) + d.children.values.filter { it.isDir }.flatMap { allDirs(it) }

    fun finish() {
        val dirs = allDirs(root)
        for (d in dirs) {
            val n = clustersFor(dirBytes(d))
            if (d === root) {
                if (n > 1) fat[root.cluster.toInt()] = allocate(n - 1).toInt()
            } else {
                d.cluster = allocate(n)
                d.size = n * clusterBytes
            }
        }
        var upSum = 0
        for (x in upcase) upSum = Integer.rotateRight(upSum, 1) + (x.toInt() and 0xFF)

        for (d in dirs) {
            val data = ByteArray((clustersFor(dirBytes(d)) * clusterBytes).toInt())
            var o = 0
            if (d === root) {
                data.put8(0, 0x83)
                data.put8(1, label.length)
                label.forEachIndexed { i, ch -> data.put16(2 + i * 2, ch.code) }
                data.put8(32, 0x81)
                data.put32(32 + 20, bitmapCluster)
                data.put64(32 + 24, bitmapBytes)
                data.put8(64, 0x82)
                data.put32(64 + 4, upSum.toLong() and 0xFFFFFFFFL)
                data.put32(64 + 20, upcaseCluster)
                data.put64(64 + 24, upcase.size.toLong())
                o = 96
            }
            for (child in d.children.values) o = entrySet(data, o, child)
            var c = d.cluster
            var off = 0
            while (off < data.size) {
                dev.write(lba(c), data, off, spc)
                off += clusterBytes
                c = fat[c.toInt()].toLong()
            }
        }

        val bitmap = ByteArray((clustersFor(bitmapBytes) * clusterBytes).toInt())
        for (i in 0 until next - 2) {
            val at = (i / 8).toInt()
            bitmap[at] = (bitmap[at].toInt() or (1 shl (i % 8).toInt())).toByte()
        }
        dev.writeSector(lba(bitmapCluster), bitmap)
        val up = ByteArray((clustersFor(upcase.size.toLong()) * clusterBytes).toInt())
        upcase.copyInto(up)
        dev.writeSector(lba(upcaseCluster), up)

        val table = ByteArray((fatLength * 512).toInt())
        for (i in fat.indices) table.put32(i * 4, fat[i].toLong() and 0xFFFFFFFFL)
        dev.writeSector(part.startLba + fatOffset, table)
        writeBoot()
        dev.flush()
    }

    private fun writeBoot() {
        val region = ByteArray(12 * 512)
        region.put8(0, 0xEB); region.put8(1, 0x76); region.put8(2, 0x90)
        region.putAscii(3, "EXFAT   ")
        region.put64(64, part.startLba)
        region.put64(72, part.sectors)
        region.put32(80, fatOffset)
        region.put32(84, fatLength)
        region.put32(88, heap)
        region.put32(92, count)
        region.put32(96, root.cluster)
        region.put32(100, SecureRandom().nextInt().toLong() and 0xFFFFFFFFL)
        region.put16(104, 0x0100)
        region.put8(108, 9)
        region.put8(109, spcShift)
        region.put8(110, 1)
        region.put8(111, 0x80)
        region.put8(112, ((next - 2) * 100 / count).toInt())
        region.fill(0xF4.toByte(), 120, 510)
        region.put16(510, 0xAA55)
        for (s in 1..8) region.put32(s * 512 + 508, 0xAA550000L)
        var sum = 0
        for (i in 0 until 11 * 512) {
            if (i == 106 || i == 107 || i == 112) continue
            sum = Integer.rotateRight(sum, 1) + (region[i].toInt() and 0xFF)
        }
        for (i in 0 until 128) region.put32(11 * 512 + i * 4, sum.toLong() and 0xFFFFFFFFL)
        dev.writeSector(part.startLba, region)
        dev.writeSector(part.startLba + 12, region)
    }

    /** Compressed form: 0xFFFF, n = a run of n characters that map to themselves. */
    private fun upcaseTable(): ByteArray {
        val out = ByteArray(65536 * 2)
        var n = 0
        fun put(v: Int) { out.put16(n, v); n += 2 }
        var i = 0
        while (i < 65536) {
            var j = i
            while (j < 65536 && j.toChar().uppercaseChar().code == j) j++
            if (j - i > 2) { put(0xFFFF); put(j - i); i = j }
            else { put(i.toChar().uppercaseChar().code); i++ }
        }
        return out.copyOf(n)
    }
}
