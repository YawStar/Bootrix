package com.yawstar.bootrix.core

import java.security.SecureRandom

object ExFatFormatter {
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

    fun format(dev: BlockDevice, part: Partition, label: String) {
        val total = part.sectors
        val spcShift = when {
            total <= 524288 -> 3           // 4 KiB
            total <= 67108864 -> 6         // 32 KiB
            else -> 8                      // 128 KiB
        }
        val spc = 1L shl spcShift
        val clusterBytes = (spc * 512).toInt()
        val fatOffset = 2048L
        var count = (total - fatOffset) / spc
        val fatLength = ((count + 2) * 4 + 511) / 512
        val heap = alignUp(fatOffset + fatLength, 2048)
        count = (total - heap) / spc

        val upcase = upcaseTable()
        val bitmapBytes = (count + 7) / 8
        val bitmapClusters = (bitmapBytes + clusterBytes - 1) / clusterBytes
        val upClusters = (upcase.size + clusterBytes - 1L) / clusterBytes
        val bitmapAt = 2L
        val upAt = bitmapAt + bitmapClusters
        val rootAt = upAt + upClusters
        val used = bitmapClusters + upClusters + 1

        fun lba(c: Long) = part.startLba + heap + (c - 2) * spc

        val fat = ByteArray((fatLength * 512).toInt())
        fat.put32(0, 0xFFFFFFF8L)
        fat.put32(4, 0xFFFFFFFFL)
        fun chain(first: Long, n: Long) {
            for (i in 0 until n) fat.put32(((first + i) * 4).toInt(), if (i == n - 1) 0xFFFFFFFFL else first + i + 1)
        }
        chain(bitmapAt, bitmapClusters)
        chain(upAt, upClusters)
        chain(rootAt, 1)
        dev.writeSector(part.startLba + fatOffset, fat)

        val bitmap = ByteArray((bitmapClusters * clusterBytes).toInt())
        for (i in 0 until used) bitmap[(i / 8).toInt()] = (bitmap[(i / 8).toInt()].toInt() or (1 shl (i % 8).toInt())).toByte()
        dev.writeSector(lba(bitmapAt), bitmap)

        val up = ByteArray((upClusters * clusterBytes).toInt())
        upcase.copyInto(up)
        dev.writeSector(lba(upAt), up)
        var upSum = 0
        for (b in upcase) upSum = Integer.rotateRight(upSum, 1) + (b.toInt() and 0xFF)

        val root = ByteArray(clusterBytes)
        val name = label.trim().take(11)
        root.put8(0, 0x83)
        root.put8(1, name.length)
        name.forEachIndexed { i, c -> root.put16(2 + i * 2, c.code) }
        root.put8(32, 0x81)
        root.put32(32 + 20, bitmapAt)
        root.put64(32 + 24, bitmapBytes)
        root.put8(64, 0x82)
        root.put32(64 + 4, upSum.toLong() and 0xFFFFFFFFL)
        root.put32(64 + 20, upAt)
        root.put64(64 + 24, upcase.size.toLong())
        dev.writeSector(lba(rootAt), root)

        val region = ByteArray(12 * 512)
        region.put8(0, 0xEB); region.put8(1, 0x76); region.put8(2, 0x90)
        region.putAscii(3, "EXFAT   ")
        region.put64(64, part.startLba)
        region.put64(72, total)
        region.put32(80, fatOffset)
        region.put32(84, fatLength)
        region.put32(88, heap)
        region.put32(92, count)
        region.put32(96, rootAt)
        region.put32(100, SecureRandom().nextInt().toLong() and 0xFFFFFFFFL)
        region.put16(104, 0x0100)
        region.put8(108, 9)
        region.put8(109, spcShift)
        region.put8(110, 1)
        region.put8(111, 0x80)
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
        dev.flush()
    }
}
