package com.yawstar.bootrix.core

import java.util.Calendar
import java.util.zip.CRC32

/** A file in the root folder of an exFAT volume. */
class ExFatEntry(val name: String, val size: Long, val isDir: Boolean)

/** A run of consecutive sectors holding part of a file. */
class Extent(val lba: Long, val bytes: Long)

/** What [ExFatEditor.add] wrote, for reading it back. */
class AddedFile(val name: String, val size: Long, val crc: Long, private val extents: List<Extent>) {
    fun verify(dev: BlockDevice, progress: Progress, onBytes: (Int) -> Unit) {
        val buf = ByteArray(1 shl 20)
        val sum = CRC32()
        for (e in extents) {
            var pos = 0L
            while (pos < e.bytes) {
                progress.checkCancel()
                if (progress.skipVerify()) return
                val n = minOf(e.bytes - pos, buf.size.toLong()).toInt()
                dev.read(e.lba + pos / 512, buf, 0, (n + 511) / 512)
                sum.update(buf, 0, n)
                pos += n
                onBytes(n)
            }
        }
        if (sum.value != crc) throw BootrixException("$name reads back differently from what was written", ErrorKind.VERIFY)
    }
}

/**
 * Adds files to the root folder of an exFAT volume that already holds data.
 * Nothing that is already there is moved or overwritten: only clusters that are
 * free in the bitmap and unused by every file are written, and a new file only
 * appears once its data is on the drive.
 */
class ExFatEditor(private val dev: BlockDevice, private val part: Partition) {
    private val boot = ByteArray(512)
    private val fatAt: Long
    private val heapAt: Long
    private val count: Int
    private val spc: Int
    private val clusterBytes: Long
    private val fat: IntArray
    private val bitmap: ByteArray
    private val bitmapClusters: List<Int>
    private val upcase = CharArray(65536) { it.toChar() }
    private val rootClusters = ArrayList<Int>()
    private val upcaseClusters: List<Int>
    private var root: ByteArray
    /** Bit per cluster: taken according to the bitmap or to any file. */
    private val used: BooleanArray
    val label: String

    private val files = ArrayList<ExFatEntry>()
    /** Files and folders in the root folder. */
    val entries: List<ExFatEntry> get() = files

    init {
        if (dev.blockSize != 512) throw BootrixException("Unsupported sector size: ${dev.blockSize}")
        dev.read(part.startLba, boot, 0, 1)
        if (String(boot, 3, 8, Charsets.US_ASCII) != "EXFAT   " || boot.le16(510) != 0xAA55)
            throw BootrixException("The first partition is not exFAT")
        if (boot.u8(108) != 9 || boot.u8(110) != 1) throw damaged("unsupported exFAT layout")
        val fatOffset = boot.le32(80)
        val fatLength = boot.le32(84)
        val heap = boot.le32(88)
        val clusters = boot.le32(92)
        val shift = boot.u8(109)
        if (shift > 16 || clusters <= 0 || clusters > 50_000_000 || fatLength * 128 < clusters + 2 ||
            fatOffset < 24 || heap < fatOffset + fatLength || heap + (clusters shl shift) > part.sectors
        ) throw damaged("the volume header does not add up")
        fatAt = part.startLba + fatOffset
        heapAt = part.startLba + heap
        count = clusters.toInt()
        spc = 1 shl shift
        clusterBytes = spc * 512L

        fat = IntArray(count + 2)
        val buf = ByteArray(1 shl 20)
        var index = 0
        var sector = 0L
        while (index < fat.size) {
            val n = minOf((buf.size / 512).toLong(), fatLength - sector).toInt()
            dev.read(fatAt + sector, buf, 0, n)
            var o = 0
            while (o < n * 512 && index < fat.size) {
                fat[index++] = buf.le32(o).toInt()
                o += 4
            }
            sector += n
        }

        rootClusters.addAll(chain(boot.le32(96).toInt(), false, Long.MAX_VALUE))
        root = load(rootClusters)

        var bitmapFirst = 0
        var bitmapSize = 0L
        var upFirst = 0
        var upSize = 0L
        var name = ""
        forEntries(root) { at ->
            when (root.u8(at)) {
                0x81 -> if (root.u8(at + 1) and 1 == 0) {
                    bitmapFirst = root.le32(at + 20).toInt()
                    bitmapSize = root.le64(at + 24)
                }
                0x82 -> {
                    upFirst = root.le32(at + 20).toInt()
                    upSize = root.le64(at + 24)
                }
                0x83 -> name = String(root, at + 2, minOf(root.u8(at + 1), 11) * 2, Charsets.UTF_16LE)
            }
        }
        label = name
        if (bitmapFirst < 2 || bitmapSize < (count + 7) / 8) throw damaged("no allocation bitmap")
        if (upFirst < 2 || upSize !in 2..262144) throw damaged("no upper case table")

        bitmapClusters = chain(bitmapFirst, false, clustersFor(bitmapSize))
        if (bitmapClusters.size < clustersFor(bitmapSize)) throw damaged("the allocation bitmap is cut short")
        bitmap = load(bitmapClusters)

        upcaseClusters = chain(upFirst, false, clustersFor(upSize))
        val up = load(upcaseClusters)
        var i = 0
        var o = 0
        while (o + 1 < upSize && i < 65536) {
            val v = up.le16(o)
            o += 2
            if (v == 0xFFFF && o + 1 < upSize) {
                i += up.le16(o)
                o += 2
            } else upcase[i++] = v.toChar()
        }

        used = BooleanArray(count + 2)
        for (c in 2 until count + 2) used[c] = bitmap[(c - 2) / 8].toInt() and (1 shl ((c - 2) % 8)) != 0
        rootClusters.forEach { used[it] = true }
        walk(root, files, 0)
    }

    private fun damaged(why: String) =
        BootrixException("Cannot change the drive safely: $why. Check the drive on a PC first")

    private fun clustersFor(bytes: Long) = (bytes + clusterBytes - 1) / clusterBytes

    private fun lba(c: Int) = heapAt + (c - 2L) * spc

    private fun chain(first: Int, contiguous: Boolean, limit: Long): List<Int> {
        val out = ArrayList<Int>()
        var c = first
        while (out.size < limit && c >= 2 && c < count + 2) {
            out.add(c)
            if (out.size > count) throw damaged("a cluster chain loops")
            c = if (contiguous) c + 1 else fat[c]
        }
        return out
    }

    private fun load(clusters: List<Int>): ByteArray {
        if (clusters.size * clusterBytes > 64 shl 20) throw damaged("a folder or table is too large")
        val out = ByteArray((clusters.size * clusterBytes).toInt())
        clusters.forEachIndexed { i, c -> dev.read(lba(c), out, (i * clusterBytes).toInt(), spc) }
        return out
    }

    private inline fun forEntries(dir: ByteArray, action: (Int) -> Unit) {
        var at = 0
        while (at + 32 <= dir.size && dir.u8(at) != 0) {
            action(at)
            at += 32
        }
    }

    /** Marks the clusters of every file below [dir]; fills [list] with its direct children. */
    private fun walk(dir: ByteArray, list: MutableList<ExFatEntry>?, depth: Int, mark: BooleanArray = used) {
        if (depth > 32) throw damaged("folders are nested too deeply")
        forEntries(dir) { at ->
            if (dir.u8(at) != 0x85) return@forEntries
            val extra = dir.u8(at + 1)
            val s = at + 32
            if (extra < 2 || at + (extra + 1) * 32 > dir.size || dir.u8(s) != 0xC0) return@forEntries
            val isDir = dir.le16(at + 4) and 0x10 != 0
            val length = dir.u8(s + 3)
            val first = dir.le32(s + 20).toInt()
            val size = dir.le64(s + 24)
            val contiguous = dir.u8(s + 1) and 2 != 0
            var clusters: List<Int> = emptyList()
            if (first >= 2 && size > 0) {
                clusters = chain(first, contiguous, clustersFor(size))
                clusters.forEach { mark[it] = true }
            }
            if (list != null) {
                val name = StringBuilder()
                for (i in 0 until length) {
                    val e = at + 64 + i / 15 * 32
                    if (e + 32 > at + (extra + 1) * 32) break
                    name.append(dir.le16(e + 2 + i % 15 * 2).toChar())
                }
                list.add(ExFatEntry(name.toString(), size, isDir))
            }
            if (isDir && clusters.isNotEmpty()) walk(load(clusters), null, depth + 1, mark)
        }
    }

    val totalBytes: Long get() = count * clusterBytes

    val freeBytes: Long get() = (2 until count + 2).count { !used[it] } * clusterBytes

    /** Space that files of these sizes will take, rounded to whole clusters. */
    fun spaceNeeded(sizes: List<Long>): Long = sizes.sumOf { clustersFor(it) * clusterBytes }

    private fun upper(s: String) = String(CharArray(s.length) { upcase[s[it].code] })

    fun exists(name: String): Boolean = upper(name).let { u -> files.any { upper(it.name) == u } }

    /** A file of the root folder as it lies on the volume. [at] is its place in the folder. */
    private class Found(val at: Int, val records: Int, val size: Long, val valid: Long,
        val clusters: List<Int>, val contiguous: Boolean)

    private fun find(name: String): Found {
        val wanted = upper(name)
        forEntries(root) { at ->
            if (root.u8(at) != 0x85 || root.le16(at + 4) and 0x10 != 0) return@forEntries
            val extra = root.u8(at + 1)
            val s = at + 32
            if (extra < 2 || at + (extra + 1) * 32 > root.size || root.u8(s) != 0xC0) return@forEntries
            val own = StringBuilder()
            for (i in 0 until root.u8(s + 3)) {
                val e = at + 64 + i / 15 * 32
                if (e + 32 > at + (extra + 1) * 32) break
                own.append(root.le16(e + 2 + i % 15 * 2).toChar())
            }
            if (upper(own.toString()) != wanted) return@forEntries
            val first = root.le32(s + 20).toInt()
            val size = root.le64(s + 24)
            val contiguous = root.u8(s + 1) and 2 != 0
            val clusters = if (first >= 2 && size > 0) chain(first, contiguous, clustersFor(size)) else emptyList()
            if (clusters.size < clustersFor(size)) throw damaged("the file $name is cut short")
            return Found(at, extra + 1, size, root.le64(s + 8), clusters, contiguous)
        }
        throw BootrixException("The file is not on the drive: $name")
    }

    /** The content of a file in the root folder, for reading. */
    fun open(name: String): RandomSource {
        val file = find(name)
        val runs = runs(file.clusters)
        return object : RandomSource {
            override val size = file.size
            private val sector = ByteArray(1 shl 16)

            override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) {
                if (pos < 0 || pos + len > size) throw BootrixException("Read past the end of $name")
                var at = pos
                var out = off
                var left = len
                var start = 0L
                for ((first, length) in runs) {
                    val end = start + length * clusterBytes
                    while (left > 0 && at < end) {
                        val inRun = at - start
                        val skip = (inRun % 512).toInt()
                        val n = minOf(left.toLong(), end - at, (sector.size - skip).toLong()).toInt()
                        dev.read(lba(first) + inRun / 512, sector, 0, (skip + n + 511) / 512)
                        System.arraycopy(sector, skip, buf, out, n)
                        at += n
                        out += n
                        left -= n
                    }
                    if (left == 0) break
                    start = end
                }
                // Past the valid length a file reads as zeros, whatever the clusters hold.
                if (pos + len > file.valid) {
                    val from = (maxOf(file.valid, pos) - pos).toInt()
                    buf.fill(0, off + from, off + len)
                }
            }
        }
    }

    /**
     * Removes a file from the root folder and frees its space. The name goes first:
     * if the drive is pulled half way, space may be lost until a PC checks it, but
     * no other file is touched.
     */
    fun delete(name: String) {
        val file = find(name)
        for (i in 0 until file.records) {
            val e = file.at + i * 32
            root.put8(e, root.u8(e) and 0x7F)
        }
        // Clusters that something else also claims (a damaged volume) are left alone.
        val others = BooleanArray(count + 2)
        (rootClusters + bitmapClusters + upcaseClusters).forEach { others[it] = true }
        walk(root, null, 0, others)

        val wasDirty = boot.u8(106) and 2 != 0
        setDirty(true)
        val perCluster = clusterBytes.toInt()
        for (s in file.at / 512..(file.at + file.records * 32 - 1) / 512) {
            dev.write(lba(rootClusters[s * 512 / perCluster]) + s % spc, root, s * 512, 1)
        }
        dev.flush()

        val fatSectors = sortedSetOf<Int>()
        val bitmapSectors = sortedSetOf<Int>()
        for (c in file.clusters) {
            if (others[c]) continue
            used[c] = false
            val i = (c - 2) / 8
            bitmap[i] = (bitmap[i].toInt() and (1 shl ((c - 2) % 8)).inv()).toByte()
            bitmapSectors.add(i / 512)
            if (!file.contiguous) {
                fat[c] = 0
                fatSectors.add(c / 128)
            }
        }
        writeFat(fatSectors)
        writeBitmap(bitmapSectors)
        writePercent()
        setDirty(wasDirty)
        val gone = upper(name)
        files.removeAll { !it.isDir && upper(it.name) == gone }
    }

    private fun writeFat(sectors: Collection<Int>) {
        val sector = ByteArray(512)
        for (s in sectors) {
            // Read first: entries of this sector beyond the volume must stay as they are.
            dev.read(fatAt + s, sector, 0, 1)
            for (j in 0 until 128) {
                val c = s * 128 + j
                if (c < fat.size) sector.put32(j * 4, fat[c].toLong() and 0xFFFFFFFFL)
            }
            dev.write(fatAt + s, sector, 0, 1)
        }
    }

    private fun writeBitmap(sectors: Collection<Int>) {
        for (s in sectors) dev.write(lba(bitmapClusters[s / spc]) + s % spc, bitmap, s * 512, 1)
    }

    /** The "percent in use" byte of the boot sector; written out by the next [setDirty]. */
    private fun writePercent() {
        var total = 0L
        for (c in 2 until count + 2) if (used[c]) total++
        boot.put8(112, (total * 100 / count).toInt())
    }

    /**
     * Writes [src] as [name] in the root folder. A cancel or an error leaves the
     * volume with the files it had before.
     */
    fun add(name: String, src: RandomSource, progress: Progress, onBytes: (Int) -> Unit = {}): AddedFile {
        var crc = 0L
        val extents = ArrayList<Extent>()
        place(name, src.size, false, progress) { runs -> crc = copy(src, runs, extents, progress, onBytes) }
        return AddedFile(name, src.size, crc, extents)
    }

    /** The largest file that can be written in one piece. */
    val largestFreeRun: Long get() {
        var run = 0L
        var best = 0L
        for (c in 2 until count + 2) {
            run = if (used[c]) 0 else run + 1
            if (run > best) best = run
        }
        return best * clusterBytes
    }

    /**
     * Makes a file of [size] bytes in one piece with only [regions] written; the
     * rest keeps whatever the drive held there. [regions] must be in order, whole
     * sectors long, and must not overlap.
     */
    fun addSparse(name: String, size: Long, regions: List<ExtImage.Region>, progress: Progress,
                  onBytes: (done: Long, total: Long) -> Unit) {
        val total = regions.sumOf { it.length }
        place(name, size, true, progress) { runs ->
            val start = lba(runs.first().first)
            val buf = ByteArray(1 shl 20)
            var fill = 0
            var from = 0L
            var done = 0L
            fun flushBuffer() {
                if (fill == 0) return
                progress.checkCancel()
                dev.write(start + from / 512, buf, 0, fill / 512)
                done += fill
                onBytes(done, total)
                fill = 0
            }
            // Neighbouring regions go out together: thousands of small writes are slow on USB.
            for (r in regions) {
                if (r.offset != from + fill) {
                    flushBuffer()
                    from = r.offset
                }
                var at = 0L
                while (at < r.length) {
                    val n = minOf(r.length - at, (buf.size - fill).toLong()).toInt()
                    if (r.data == null) buf.fill(0, fill, fill + n)
                    else System.arraycopy(r.data, at.toInt(), buf, fill, n)
                    fill += n
                    at += n
                    if (fill == buf.size) {
                        val next = from + fill
                        flushBuffer()
                        from = next
                    }
                }
            }
            flushBuffer()
        }
    }

    private fun copy(src: RandomSource, runs: List<Pair<Int, Int>>, extents: MutableList<Extent>,
                     progress: Progress, onBytes: (Int) -> Unit): Long {
        val size = src.size
        val crc = CRC32()
        val buf = ByteArray(1 shl 20)
        var pos = 0L
        for ((first, length) in runs) {
            val bytes = minOf(length * clusterBytes, size - pos)
            extents.add(Extent(lba(first), bytes))
            var done = 0L
            while (done < bytes) {
                progress.checkCancel()
                val n = minOf(bytes - done, buf.size.toLong()).toInt()
                src.read(pos, buf, 0, n)
                crc.update(buf, 0, n)
                val sectors = (n + 511) / 512
                buf.fill(0, n, sectors * 512)
                dev.write(lba(first) + done / 512, buf, 0, sectors)
                done += n
                pos += n
                onBytes(n)
            }
        }
        return crc.value
    }

    /** Gives a new file its space, lets [write] fill it, and only then names it. */
    private fun place(name: String, size: Long, oneRun: Boolean, progress: Progress,
                      write: (List<Pair<Int, Int>>) -> Unit) {
        if (name != safeName(name)) throw BootrixException("The name cannot be used: $name")
        if (exists(name)) throw BootrixException("A file with this name is already on the drive: $name")
        val records = 2 + (name.length + 14) / 15

        // Room in the folder first, then room for the data.
        var slot = freeSlot(records)
        var grow = 0
        if (slot < 0) {
            val tail = trailingFree()
            grow = clustersFor((records - tail) * 32L).toInt()
            slot = root.size / 32 - tail
        }
        val need = clustersFor(size)
        var free = 0L
        for (c in 2 until count + 2) if (!used[c]) free++
        if (need + grow > free) throw BootrixException("Not enough space on the drive for $name")

        val taken = pick(need.toInt())
        taken.forEach { used[it] = true }
        val extraDir = pick(grow)
        taken.forEach { used[it] = false }

        val runs = runs(taken)
        val contiguous = runs.size <= 1
        if (oneRun && !contiguous) throw BootrixException("There is no free space in one piece that is large enough for $name")
        val wasDirty = boot.u8(106) and 2 != 0
        var committed = false
        try {
            setDirty(true)
            write(runs)
            dev.flush()
            progress.checkCancel()
            commit(name, size, taken, contiguous, extraDir, slot, records)
            committed = true
            files.add(ExFatEntry(name, size, false))
        } finally {
            // A drive that was already marked dirty stays that way, so a PC still checks it.
            try {
                setDirty(wasDirty)
            } catch (e: BootrixException) {
                if (committed) throw e
            }
        }
    }

    /** Free clusters: one run if there is one long enough, otherwise whatever is free. */
    private fun pick(n: Int): List<Int> {
        if (n == 0) return emptyList()
        var run = 0
        for (c in 2 until count + 2) {
            run = if (used[c]) 0 else run + 1
            if (run == n) return List(n) { c - n + 1 + it }
        }
        val out = ArrayList<Int>(n)
        var c = 2
        while (out.size < n && c < count + 2) {
            if (!used[c]) out.add(c)
            c++
        }
        if (out.size < n) throw BootrixException("Not enough space on the drive")
        return out
    }

    private fun runs(clusters: List<Int>): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        for (c in clusters) {
            val last = out.lastOrNull()
            if (last != null && last.first + last.second == c) out[out.size - 1] = last.first to last.second + 1
            else out.add(c to 1)
        }
        return out
    }

    private fun freeSlot(records: Int): Int {
        var run = 0
        var ended = false
        for (i in 0 until root.size / 32) {
            val type = root.u8(i * 32)
            if (type == 0) ended = true
            run = if (ended || type < 0x80) run + 1 else 0
            if (run == records) return i - records + 1
        }
        return -1
    }

    private fun trailingFree(): Int {
        var free = 0
        var ended = false
        for (i in 0 until root.size / 32) {
            val type = root.u8(i * 32)
            if (type == 0) ended = true
            free = if (ended || type < 0x80) free + 1 else 0
        }
        return free
    }

    private fun setDirty(dirty: Boolean) {
        boot.put8(106, if (dirty) boot.u8(106) or 2 else boot.u8(106) and 2.inv())
        dev.write(part.startLba, boot, 0, 1)
        dev.flush()
    }

    private fun commit(
        name: String, size: Long, taken: List<Int>, contiguous: Boolean, extraDir: List<Int>, slot: Int, records: Int
    ) {
        val fatSectors = sortedSetOf<Int>()
        fun link(c: Int, next: Int) {
            fat[c] = next
            fatSectors.add(c / 128)
        }
        if (!contiguous) taken.forEachIndexed { i, c -> link(c, if (i == taken.lastIndex) -1 else taken[i + 1]) }

        val before = root.size
        if (extraDir.isNotEmpty()) {
            root = root.copyOf((before + extraDir.size * clusterBytes).toInt())
            var previous = rootClusters.last()
            for (c in extraDir) {
                link(previous, c)
                previous = c
                rootClusters.add(c)
            }
            link(previous, -1)
        }
        val at = slot * 32
        root.fill(0, at, at + records * 32)
        entrySet(root, at, name, size, taken.firstOrNull() ?: 0, contiguous && taken.isNotEmpty())

        val bitmapSectors = sortedSetOf<Int>()
        for (c in taken + extraDir) {
            used[c] = true
            val i = (c - 2) / 8
            bitmap[i] = (bitmap[i].toInt() or (1 shl ((c - 2) % 8))).toByte()
            bitmapSectors.add(i / 512)
        }

        // New folder clusters must hold their content before anything points at them.
        for (i in extraDir.indices) {
            val c = extraDir[i]
            dev.write(lba(c), root, (before + i * clusterBytes).toInt(), spc)
        }
        writeFat(fatSectors)
        writeBitmap(bitmapSectors)
        dev.flush()

        val perCluster = clusterBytes.toInt()
        for (s in at / 512..(at + records * 32 - 1) / 512) {
            val c = rootClusters[s * 512 / perCluster]
            dev.write(lba(c) + s % spc, root, s * 512, 1)
        }
        writePercent()
        dev.flush()
    }

    private fun entrySet(dir: ByteArray, at: Int, name: String, size: Long, first: Int, contiguous: Boolean, attr: Int = 0x20) {
        val records = 2 + (name.length + 14) / 15
        val stamp: Long = Calendar.getInstance().let {
            (((it.get(Calendar.YEAR) - 1980).toLong() shl 25) or ((it.get(Calendar.MONTH) + 1).toLong() shl 21) or
                (it.get(Calendar.DAY_OF_MONTH).toLong() shl 16) or (it.get(Calendar.HOUR_OF_DAY).toLong() shl 11) or
                (it.get(Calendar.MINUTE).toLong() shl 5) or (it.get(Calendar.SECOND) / 2).toLong())
        }
        dir.put8(at, 0x85)
        dir.put8(at + 1, records - 1)
        dir.put16(at + 4, attr)
        dir.put32(at + 8, stamp); dir.put32(at + 12, stamp); dir.put32(at + 16, stamp)
        var hash = 0
        for (ch in upper(name)) {
            val u = ch.code
            hash = (((hash and 1) shl 15) + (hash shr 1) + (u and 0xFF)) and 0xFFFF
            hash = (((hash and 1) shl 15) + (hash shr 1) + (u shr 8)) and 0xFFFF
        }
        val s = at + 32
        dir.put8(s, 0xC0)
        dir.put8(s + 1, if (contiguous) 3 else 1)
        dir.put8(s + 3, name.length)
        dir.put16(s + 4, hash)
        dir.put64(s + 8, size)
        dir.put32(s + 20, first.toLong())
        dir.put64(s + 24, size)
        name.forEachIndexed { i, ch ->
            val e = at + 64 + i / 15 * 32
            dir.put8(e, 0xC1)
            dir.put16(e + 2 + i % 15 * 2, ch.code)
        }
        var sum = 0
        for (i in 0 until records * 32) {
            if (i == 2 || i == 3) continue
            sum = (((sum and 1) shl 15) + (sum shr 1) + (dir[at + i].toInt() and 0xFF)) and 0xFFFF
        }
        dir.put16(at + 2, sum)
    }

    // ---- small files below the root folder (boot menu settings) ----

    /** A folder held in memory with the clusters it lives in. */
    private class Folder(var data: ByteArray, val clusters: List<Int>, val isRoot: Boolean)

    /** An entry set of a folder. */
    private class Item(val at: Int, val records: Int, val isDir: Boolean, val first: Int, val size: Long,
        val contiguous: Boolean)

    private fun rootFolder() = Folder(root, rootClusters, true)

    private fun item(folder: Folder, name: String): Item? {
        val wanted = upper(name)
        val dir = folder.data
        forEntries(dir) { at ->
            if (dir.u8(at) != 0x85) return@forEntries
            val extra = dir.u8(at + 1)
            val s = at + 32
            if (extra < 2 || at + (extra + 1) * 32 > dir.size || dir.u8(s) != 0xC0) return@forEntries
            val own = StringBuilder()
            for (i in 0 until dir.u8(s + 3)) {
                val e = at + 64 + i / 15 * 32
                if (e + 32 > at + (extra + 1) * 32) break
                own.append(dir.le16(e + 2 + i % 15 * 2).toChar())
            }
            if (upper(own.toString()) == wanted) return Item(at, extra + 1, dir.le16(at + 4) and 0x10 != 0,
                dir.le32(s + 20).toInt(), dir.le64(s + 24), dir.u8(s + 1) and 2 != 0)
        }
        return null
    }

    private fun clustersOf(item: Item): List<Int> {
        if (item.first < 2 || item.size <= 0) return emptyList()
        val out = chain(item.first, item.contiguous, clustersFor(item.size))
        if (out.size < clustersFor(item.size)) throw damaged("a file or folder is cut short")
        return out
    }

    private fun child(folder: Folder, item: Item): Folder {
        if (!item.isDir) throw damaged("a file is where a folder should be")
        val clusters = clustersOf(item)
        if (clusters.isEmpty()) throw damaged("a folder has no space")
        return Folder(load(clusters), clusters, false)
    }

    /** The content of the file at [path] such as "/ventoy/ventoy.json", or null if there is none. */
    fun read(path: String, limit: Int): ByteArray? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        var folder = rootFolder()
        for (name in parts.dropLast(1)) folder = child(folder, item(folder, name) ?: return null)
        val file = item(folder, parts.last()) ?: return null
        if (file.isDir || file.size > limit) throw BootrixException("Cannot read $path from the drive")
        val clusters = clustersOf(file)
        val all = ByteArray((clusters.size * clusterBytes).toInt())
        clusters.forEachIndexed { i, c -> dev.read(lba(c), all, (i * clusterBytes).toInt(), spc) }
        return all.copyOf(file.size.toInt())
    }

    /**
     * Writes [bytes] to [path], making the folders on the way. A file that is there
     * already is replaced: its new content is complete before the name points to it.
     */
    fun put(path: String, bytes: ByteArray) {
        val parts = path.split('/').filter { it.isNotEmpty() }
        val wasDirty = boot.u8(106) and 2 != 0
        setDirty(true)
        try {
            var folder = rootFolder()
            for (name in parts.dropLast(1)) {
                val found = item(folder, name)
                folder = if (found != null) child(folder, found) else makeFolder(folder, name)
            }
            store(folder, parts.last(), bytes)
            writePercent()
        } finally {
            setDirty(wasDirty)
        }
    }

    /** Puts [content] into free clusters and marks them as taken. */
    private fun allocate(content: ByteArray): Pair<List<Int>, Boolean> {
        val taken = pick(clustersFor(content.size.toLong()).toInt())
        val contiguous = runs(taken).size <= 1
        val cluster = ByteArray(clusterBytes.toInt())
        taken.forEachIndexed { i, c ->
            cluster.fill(0)
            val from = (i * clusterBytes).toInt()
            content.copyInto(cluster, 0, from, minOf(content.size, from + cluster.size))
            dev.write(lba(c), cluster, 0, spc)
        }
        dev.flush()
        val fatSectors = sortedSetOf<Int>()
        val bitmapSectors = sortedSetOf<Int>()
        taken.forEachIndexed { i, c ->
            used[c] = true
            val bit = (c - 2) / 8
            bitmap[bit] = (bitmap[bit].toInt() or (1 shl ((c - 2) % 8))).toByte()
            bitmapSectors.add(bit / 512)
            if (!contiguous) {
                fat[c] = if (i == taken.lastIndex) -1 else taken[i + 1]
                fatSectors.add(c / 128)
            }
        }
        writeFat(fatSectors)
        writeBitmap(bitmapSectors)
        dev.flush()
        return taken to contiguous
    }

    private fun release(clusters: List<Int>, contiguous: Boolean) {
        val fatSectors = sortedSetOf<Int>()
        val bitmapSectors = sortedSetOf<Int>()
        for (c in clusters) {
            used[c] = false
            val bit = (c - 2) / 8
            bitmap[bit] = (bitmap[bit].toInt() and (1 shl ((c - 2) % 8)).inv()).toByte()
            bitmapSectors.add(bit / 512)
            if (!contiguous) {
                fat[c] = 0
                fatSectors.add(c / 128)
            }
        }
        writeFat(fatSectors)
        writeBitmap(bitmapSectors)
        dev.flush()
    }

    private fun writeRecords(folder: Folder, at: Int, records: Int) {
        val perCluster = clusterBytes.toInt()
        for (s in at / 512..(at + records * 32 - 1) / 512) {
            dev.write(lba(folder.clusters[s * 512 / perCluster]) + s % spc, folder.data, s * 512, 1)
        }
        dev.flush()
    }

    /** Where [records] unused entries start in [folder]; the root folder grows if it has to. */
    private fun room(folder: Folder, records: Int): Int {
        val dir = folder.data
        var run = 0
        var ended = false
        for (i in 0 until dir.size / 32) {
            val type = dir.u8(i * 32)
            if (type == 0) ended = true
            run = if (ended || type < 0x80) run + 1 else 0
            if (run == records) return (i - records + 1) * 32
        }
        if (!folder.isRoot) throw BootrixException("A folder on the drive is full")
        val extra = pick(1)[0]
        val blank = ByteArray(clusterBytes.toInt())
        dev.write(lba(extra), blank, 0, spc)
        used[extra] = true
        val bit = (extra - 2) / 8
        bitmap[bit] = (bitmap[bit].toInt() or (1 shl ((extra - 2) % 8))).toByte()
        val last = rootClusters.last()
        fat[extra] = -1
        fat[last] = extra
        writeFat(sortedSetOf(extra / 128, last / 128))
        writeBitmap(listOf(bit / 512))
        dev.flush()
        rootClusters.add(extra)
        root = root.copyOf(root.size + blank.size)
        folder.data = root
        return (dir.size / 32 - run) * 32
    }

    private fun link(folder: Folder, name: String, size: Long, taken: List<Int>, contiguous: Boolean, attr: Int) {
        val records = 2 + (name.length + 14) / 15
        val at = room(folder, records)
        folder.data.fill(0, at, at + records * 32)
        entrySet(folder.data, at, name, size, taken.firstOrNull() ?: 0, contiguous && taken.isNotEmpty(), attr)
        writeRecords(folder, at, records)
    }

    private fun makeFolder(parent: Folder, name: String): Folder {
        val blank = ByteArray(clusterBytes.toInt())
        val (taken, contiguous) = allocate(blank)
        link(parent, name, clusterBytes, taken, contiguous, 0x10)
        if (parent.isRoot) files.add(ExFatEntry(name, clusterBytes, true))
        return Folder(blank, taken, false)
    }

    private fun store(folder: Folder, name: String, bytes: ByteArray) {
        val old = item(folder, name)
        if (old != null && old.isDir) throw damaged("a folder is where a file should be")
        val (taken, contiguous) = allocate(bytes)
        if (old == null) {
            link(folder, name, bytes.size.toLong(), taken, contiguous, 0x20)
            if (folder.isRoot) files.add(ExFatEntry(name, bytes.size.toLong(), false))
            return
        }
        val previous = clustersOf(old)
        // The same name needs the same records, so the entry is rewritten where it is.
        val dir = folder.data
        dir.fill(0, old.at, old.at + old.records * 32)
        entrySet(dir, old.at, name, bytes.size.toLong(), taken.firstOrNull() ?: 0, contiguous && taken.isNotEmpty())
        // Records that the old entry had and the new one does not need are marked unused.
        for (i in 2 + (name.length + 14) / 15 until old.records) dir.put8(old.at + i * 32, 0x40)
        writeRecords(folder, old.at, old.records)
        release(previous, old.contiguous)
    }

    companion object {
        /** [name] without the characters exFAT does not allow. */
        fun safeName(name: String): String {
            val clean = String(CharArray(name.length) {
                val c = name[it]
                if (c < ' ' || c in "\"*/:<>?\\|") '_' else c
            }).trim().trimEnd('.')
            if (clean.isEmpty()) return "file"
            if (clean.length <= 255) return clean
            val extension = clean.substringAfterLast('.', "").take(16)
            return clean.take(254 - extension.length) + "." + extension
        }
    }
}
