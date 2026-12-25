package com.yawstar.bootrix.core

import java.security.SecureRandom
import java.util.Calendar

/**
 * Creates a FAT16/FAT32 volume and fills it. Files are allocated contiguously;
 * directories and the FAT itself are written by [finish].
 */
class FatVolume(
    private val dev: BlockDevice,
    private val start: Long,
    sectors: Long,
    private val fat32: Boolean,
    label: String,
    private val bootCode: ByteArray? = null
) {
    private class Node(val name: String, val isDir: Boolean, val parent: Node?) {
        var cluster = 0L
        var size = 0L
        val children = LinkedHashMap<String, Node>()
        val shortNames = HashSet<String>()
        var short = ByteArray(11)
        var needsLfn = false
    }

    private val label = sanitizeLabel(label)
    private var total = sectors
    private val spc: Int
    private val reserved: Int
    private val rootSectors: Int
    private val fatSectors: Long
    private val clusters: Long
    private val dataStart: Long
    private val fat: IntArray
    private var next = 2L
    private val root = Node("", true, null)

    val clusterBytes: Int get() = spc * 512

    init {
        rootSectors = if (fat32) 0 else 32
        if (fat32) {
            val gib = 1L shl 21
            spc = when {
                total < 532480 -> 1
                total <= 8 * gib -> 8
                total <= 16 * gib -> 16
                total <= 32 * gib -> 32
                else -> 64
            }
        } else {
            var s = 1
            while (s < 64 && total / s > 65000) s *= 2
            spc = s
            total = minOf(total, 65000L * s)
        }
        val baseReserved = if (fat32) 32 else 1
        val entrySize = if (fat32) 4 else 2
        var fs = 1L
        while (true) {
            val c = (total - baseReserved - rootSectors - 2 * fs) / spc
            val need = ((c + 2) * entrySize + 511) / 512
            if (need <= fs) break
            fs = need
        }
        fatSectors = fs
        // Align the data area to the cluster size (partition itself is 1 MiB aligned).
        val meta = baseReserved + 2 * fatSectors + rootSectors
        reserved = baseReserved + (alignUp(meta, spc.toLong()) - meta).toInt()
        dataStart = reserved + 2 * fatSectors + rootSectors
        clusters = (total - dataStart) / spc
        if (fat32 && clusters < 65525) throw BootrixException("Volume too small for FAT32")
        if (!fat32 && (clusters < 4085 || clusters > 65524)) throw BootrixException("Volume size not valid for FAT16")
        fat = IntArray((clusters + 2).toInt())
        fat[0] = if (fat32) 0x0FFFFFF8 else 0xFFF8
        fat[1] = if (fat32) 0x0FFFFFFF else 0xFFFF
        if (fat32) root.cluster = allocate(1)
    }

    val freeBytes: Long get() = (clusters + 2 - next) * clusterBytes

    private val eoc: Int get() = if (fat32) 0x0FFFFFFF else 0xFFFF

    private fun allocate(n: Long): Long {
        if (next + n > clusters + 2) throw BootrixException("Not enough space on the drive")
        val first = next
        for (i in 0 until n) fat[(first + i).toInt()] = if (i == n - 1) eoc else (first + i + 1).toInt()
        next += n
        return first
    }

    private fun clusterLba(c: Long) = start + dataStart + (c - 2) * spc

    fun mkdirs(path: String) { dirFor(path.split('/').filter { it.isNotEmpty() }) }

    private fun dirFor(parts: List<String>): Node {
        var d = root
        for (p in parts) {
            val existing = d.children[p.lowercase()]
            d = if (existing != null) {
                if (!existing.isDir) throw BootrixException("$p is a file, not a folder")
                existing
            } else create(d, p, true)
        }
        return d
    }

    private fun create(parent: Node, name: String, isDir: Boolean): Node {
        if (name.length > 255) throw BootrixException("Name too long: $name")
        val n = Node(name, isDir, parent)
        assignShortName(parent, n)
        parent.children[name.lowercase()] = n
        return n
    }

    fun addFile(path: String, src: RandomSource, progress: Progress? = null, onBytes: (Int) -> Unit = {}): WrittenFile? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        val dir = dirFor(parts.dropLast(1))
        if (dir.children.containsKey(parts.last().lowercase())) throw BootrixException("Duplicate file: $path")
        if (src.size > 0xFFFFFFFFL) throw BootrixException("$path is larger than 4 GB (FAT32 limit)")
        val node = create(dir, parts.last(), false)
        node.size = src.size
        if (src.size == 0L) return null
        node.cluster = allocate((src.size + clusterBytes - 1) / clusterBytes)
        val buf = ByteArray(1 shl 20)
        var pos = 0L
        val crc = java.util.zip.CRC32()
        var lba = clusterLba(node.cluster)
        while (pos < src.size) {
            progress?.checkCancel()
            val n = minOf(src.size - pos, buf.size.toLong()).toInt()
            src.read(pos, buf, 0, n)
            crc.update(buf, 0, n)
            // Only the last piece is short; fill its cluster so the next file follows on.
            val padded = minOf(alignUp(n.toLong(), clusterBytes.toLong()), buf.size.toLong()).toInt()
            buf.fill(0, n, padded)
            dev.write(lba, buf, 0, padded / 512)
            lba += padded / 512
            pos += n
            onBytes(n)
        }
        return WrittenFile(path, clusterLba(node.cluster), src.size, crc.value)
    }

    // ---- directory entries ----

    private fun assignShortName(parent: Node, n: Node) {
        val valid = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789$%'-_@~`!(){}^#&"
        val dot = n.name.lastIndexOf('.').let { if (it <= 0) n.name.length else it }
        fun clean(s: String) = s.uppercase().filter { it != ' ' && it != '.' }
            .map { if (it in valid) it else '_' }.joinToString("")
        val base = clean(n.name.substring(0, dot)).ifEmpty { "_" }
        val ext = if (dot < n.name.length) clean(n.name.substring(dot + 1)) else ""
        fun pack(b: String) = (b.padEnd(8) + ext.take(3).padEnd(3))
        val exact = base.length <= 8 && ext.length <= 3 &&
            n.name == base + (if (ext.isEmpty()) "" else ".$ext")
        var candidate = pack(base.take(8))
        val fits = base.length <= 8 && ext.length <= 3 &&
            n.name.uppercase() == base + (if (ext.isEmpty()) "" else ".$ext")
        if (!fits || candidate in parent.shortNames) {
            var i = 1
            do {
                val tail = "~$i"
                candidate = pack(base.take(8 - tail.length) + tail)
                i++
            } while (candidate in parent.shortNames)
        }
        parent.shortNames.add(candidate)
        n.short = candidate.toByteArray(Charsets.US_ASCII)
        n.needsLfn = !exact || !fits || candidate != pack(base.take(8))
    }

    private fun entryCount(n: Node) = 1 + if (n.needsLfn) (n.name.length + 12) / 13 else 0

    private val now = Calendar.getInstance()
    private val dosDate = ((now.get(Calendar.YEAR) - 1980) shl 9) or
        ((now.get(Calendar.MONTH) + 1) shl 5) or now.get(Calendar.DAY_OF_MONTH)
    private val dosTime = (now.get(Calendar.HOUR_OF_DAY) shl 11) or
        (now.get(Calendar.MINUTE) shl 5) or (now.get(Calendar.SECOND) / 2)

    private fun shortEntry(b: ByteArray, o: Int, name: ByteArray, attr: Int, cluster: Long, size: Long) {
        name.copyInto(b, o)
        b.put8(o + 11, attr)
        b.put16(o + 14, dosTime); b.put16(o + 16, dosDate); b.put16(o + 18, dosDate)
        b.put16(o + 20, (cluster shr 16).toInt())
        b.put16(o + 22, dosTime); b.put16(o + 24, dosDate)
        b.put16(o + 26, cluster.toInt())
        b.put32(o + 28, size)
    }

    private fun lfnEntries(b: ByteArray, at: Int, n: Node): Int {
        var sum = 0
        for (c in n.short) sum = (((sum and 1) shl 7) + (sum shr 1) + (c.toInt() and 0xFF)) and 0xFF
        val count = (n.name.length + 12) / 13
        val slots = intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
        var o = at
        for (seq in count downTo 1) {
            b.put8(o, seq or if (seq == count) 0x40 else 0)
            b.put8(o + 11, 0x0F)
            b.put8(o + 13, sum)
            for (k in 0 until 13) {
                val i = (seq - 1) * 13 + k
                val ch = when {
                    i < n.name.length -> n.name[i].code
                    i == n.name.length -> 0
                    else -> 0xFFFF
                }
                b.put16(o + slots[k], ch)
            }
            o += 32
        }
        return o
    }

    private fun dirBytes(d: Node): Int {
        var e = d.children.values.sumOf { entryCount(it) }
        e += if (d === root) 1 else 2
        return e * 32
    }

    private fun serialize(d: Node, size: Int): ByteArray {
        val b = ByteArray(size)
        var o = 0
        if (d === root) {
            shortEntry(b, o, label.padEnd(11).toByteArray(Charsets.US_ASCII), 0x08, 0, 0); o += 32
        } else {
            val parent = d.parent!!
            shortEntry(b, o, ".          ".toByteArray(), 0x10, d.cluster, 0); o += 32
            shortEntry(b, o, "..         ".toByteArray(), 0x10, if (parent === root) 0 else parent.cluster, 0); o += 32
        }
        for (c in d.children.values) {
            if (c.needsLfn) o = lfnEntries(b, o, c)
            shortEntry(b, o, c.short, if (c.isDir) 0x10 else 0x20, c.cluster, if (c.isDir) 0 else c.size)
            o += 32
        }
        return b
    }

    private fun allDirs(d: Node): List<Node> =
        listOf(d) + d.children.values.filter { it.isDir }.flatMap { allDirs(it) }

    fun finish() {
        val dirs = allDirs(root)
        val sizes = HashMap<Node, Int>()
        for (d in dirs) {
            if (d === root && !fat32) {
                if (dirBytes(d) > rootSectors * 512) throw BootrixException("Too many files in the root folder")
                sizes[d] = rootSectors * 512
                continue
            }
            val n = (dirBytes(d) + clusterBytes - 1L) / clusterBytes
            sizes[d] = (n * clusterBytes).toInt()
            if (d === root) {
                if (n > 1) fat[root.cluster.toInt()] = allocate(n - 1).toInt()
            } else d.cluster = allocate(n)
        }
        for (d in dirs) {
            val data = serialize(d, sizes.getValue(d))
            if (d === root && !fat32) {
                dev.writeSector(start + reserved + 2 * fatSectors, data)
                continue
            }
            var c = d.cluster
            var off = 0
            while (off < data.size) {
                dev.write(clusterLba(c), data, off, spc)
                off += clusterBytes
                c = fat[c.toInt()].toLong()
            }
        }
        writeFats()
        writeBoot()
        dev.flush()
    }

    private fun writeFats() {
        val width = if (fat32) 4 else 2
        val buf = ByteArray(1 shl 20)
        var sector = 0L
        var index = 0
        while (sector < fatSectors) {
            val n = minOf(fatSectors - sector, (buf.size / 512).toLong()).toInt()
            buf.fill(0)
            var o = 0
            while (o < n * 512 && index < fat.size) {
                if (fat32) buf.put32(o, fat[index].toLong()) else buf.put16(o, fat[index])
                o += width
                index++
            }
            dev.write(start + reserved + sector, buf, 0, n)
            dev.write(start + reserved + fatSectors + sector, buf, 0, n)
            sector += n
        }
    }

    private fun writeBoot() {
        val b = ByteArray(512)
        val code = if (fat32) bootCode else null
        if (code != null) code.copyInto(b) else { b.put8(0, 0xEB); b.put8(1, if (fat32) 0x58 else 0x3C); b.put8(2, 0x90) }
        b.fill(0, 3, if (fat32) 90 else 62)
        b.putAscii(3, "MSWIN4.1")
        b.put16(11, 512)
        b.put8(13, spc)
        b.put16(14, reserved)
        b.put8(16, 2)
        b.put16(17, if (fat32) 0 else 512)
        b.put16(19, if (!fat32 && total < 65536) total.toInt() else 0)
        b.put8(21, 0xF8)
        b.put16(22, if (fat32) 0 else fatSectors.toInt())
        b.put16(24, 63)
        b.put16(26, 255)
        b.put32(28, start)
        b.put32(32, if (!fat32 && total < 65536) 0 else total)
        val ext = if (fat32) 64 else 36
        if (fat32) {
            b.put32(36, fatSectors)
            b.put32(44, root.cluster)
            b.put16(48, 1)
            b.put16(50, 6)
        }
        b.put8(ext, 0x80)
        b.put8(ext + 2, 0x29)
        b.put32(ext + 3, SecureRandom().nextInt().toLong() and 0xFFFFFFFFL)
        b.putAscii(ext + 7, label.padEnd(11))
        b.putAscii(ext + 18, if (fat32) "FAT32   " else "FAT16   ")
        b.put16(510, 0xAA55)
        dev.writeSector(start, b)
        if (!fat32) return
        val info = ByteArray(512)
        info.put32(0, 0x41615252)
        info.put32(484, 0x61417272)
        info.put32(488, clusters + 2 - next)
        info.put32(492, if (next < clusters + 2) next else 0xFFFFFFFFL)
        info.put32(508, 0xAA550000L)
        dev.writeSector(start + 1, info)
        dev.writeSector(start + 6, b)
        dev.writeSector(start + 7, info)
    }

    companion object {
        fun sanitizeLabel(s: String): String =
            s.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' || it == ' ' }
                .take(11).trim().ifEmpty { "BOOTRIX" }
    }
}
