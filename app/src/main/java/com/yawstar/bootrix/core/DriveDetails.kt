package com.yawstar.bootrix.core

import java.util.Locale

fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.2f GB", bytes / 1e9)
    bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1e6)
    else -> "$bytes bytes"
}

/** Read-only description of what is currently on a drive. */
object DriveDetails {
    fun describe(dev: BlockDevice): List<String> {
        if (dev.blockSize != 512) return listOf("Unsupported sector size: ${dev.blockSize}")
        val out = ArrayList<String>()
        val first = read(dev, 0, 1) ?: return listOf("Cannot read the first sector")

        if (fileSystem(first) != null) {
            out.add("Partition table: none (whole drive formatted)")
            out.add(volume(dev, 0, dev.blockCount))
            return out
        }
        val iso = isoLabel(dev)
        if (iso != null) out.add("Raw ISO image on drive: $iso")
        if (first.le16(510) != 0xAA55) {
            out.add("Partition table: none")
            return out
        }
        val parts = ArrayList<Pair<Long, Long>>()
        if (first.u8(446 + 4) == 0xEE) {
            val header = read(dev, 1, 1)
            if (header != null && String(header, 0, 8, Charsets.US_ASCII) == "EFI PART") {
                out.add("Partition table: GPT")
                val at = header.le64(72)
                val size = header.le32(84).toInt()
                val table = read(dev, at, 32)
                if (table != null && size >= 128) {
                    var o = 0
                    while (o + size <= table.size && parts.size < 16) {
                        if ((0 until 16).any { table[o + it].toInt() != 0 }) {
                            val start = table.le64(o + 32)
                            parts.add(start to table.le64(o + 40) - start + 1)
                        }
                        o += size
                    }
                }
            }
        } else {
            out.add("Partition table: MBR")
            for (i in 0 until 4) {
                val o = 446 + i * 16
                if (first.u8(o + 4) != 0 && first.le32(o + 12) > 0) {
                    parts.add(first.le32(o + 8) to first.le32(o + 12))
                    if (first.u8(o) == 0x80) out.add("Active (bootable) partition: ${parts.size}")
                }
            }
        }
        if (parts.isEmpty()) out.add("No partitions")
        parts.forEachIndexed { i, (start, sectors) -> out.add("${i + 1}) " + volume(dev, start, sectors)) }
        return out
    }

    private fun read(dev: BlockDevice, lba: Long, sectors: Int): ByteArray? {
        if (lba < 0 || lba + sectors > dev.blockCount) return null
        return ByteArray(sectors * 512).also { dev.read(lba, it, 0, sectors) }
    }

    private fun ascii(b: ByteArray, o: Int, n: Int) = String(b, o, n, Charsets.US_ASCII)

    private fun isoLabel(dev: BlockDevice): String? {
        val pvd = read(dev, 64, 1) ?: return null
        return if (ascii(pvd, 1, 5) == "CD001") ascii(pvd, 40, 32).trim().ifEmpty { "(no label)" } else null
    }

    private fun fileSystem(b: ByteArray): String? = when {
        b.le16(510) != 0xAA55 -> null
        ascii(b, 3, 8) == "NTFS    " -> "NTFS"
        ascii(b, 3, 8) == "EXFAT   " -> "exFAT"
        ascii(b, 82, 5) == "FAT32" -> "FAT32"
        ascii(b, 54, 5) == "FAT16" -> "FAT16"
        ascii(b, 54, 5) == "FAT12" -> "FAT12"
        else -> null
    }

    private fun volume(dev: BlockDevice, start: Long, sectors: Long): String {
        val boot = read(dev, start, 1) ?: return "${formatSize(sectors * 512)}: outside the drive"
        var type = fileSystem(boot)
        if (type == null) {
            val ext = read(dev, start + 2, 1)
            type = if (ext != null && ext.le16(56) == 0xEF53) "Linux ext" else "unknown format"
        }
        var label = ""
        var used = -1L
        try {
            when (type) {
                "FAT32", "FAT16" -> fat(dev, start, boot, type == "FAT32").let { label = it.first; used = it.second }
                "exFAT" -> {
                    val percent = boot.u8(112)
                    if (percent <= 100) used = sectors * 512 / 100 * percent
                    val spc = 1L shl boot.u8(109)
                    val root = start + boot.le32(88) + (boot.le32(96) - 2) * spc
                    val dir = read(dev, root, 8)
                    if (dir != null) for (o in dir.indices step 32) if (dir.u8(o) == 0x83) {
                        label = String(dir, o + 2, minOf(dir.u8(o + 1), 11) * 2, Charsets.UTF_16LE)
                        break
                    }
                }
                "NTFS" -> {}
            }
        } catch (e: IndexOutOfBoundsException) {
            type += " (damaged)"
        }
        val sb = StringBuilder("$type  ${formatSize(sectors * 512)}")
        if (label.isNotBlank()) sb.append("  \"${label.trim()}\"")
        if (used >= 0) sb.append("\n    used about ${formatSize(used)}, free ${formatSize(maxOf(0, sectors * 512 - used))}")
        return sb.toString()
    }

    /** Returns label and used bytes (-1 if unknown). */
    private fun fat(dev: BlockDevice, start: Long, b: ByteArray, fat32: Boolean): Pair<String, Long> {
        val spc = b.u8(13)
        val reserved = b.le16(14)
        val fatSize = if (fat32) b.le32(36) else b.le16(22).toLong()
        val afterFats = start + reserved + b.u8(16) * fatSize
        val rootAt = if (fat32) afterFats + (b.le32(44) - 2) * spc else afterFats
        var label = String(b, if (fat32) 71 else 43, 11, Charsets.US_ASCII)
        val dir = read(dev, rootAt, maxOf(1, minOf(spc, 32)))
        if (dir != null) for (o in dir.indices step 32) {
            if (dir.u8(o) == 0) break
            if (dir.u8(o) != 0xE5 && dir.u8(o + 11) == 0x08) { label = String(dir, o, 11, Charsets.US_ASCII); break }
        }
        if (label.trim() == "NO NAME") label = ""
        var used = -1L
        val total = if (b.le16(19) != 0) b.le16(19).toLong() else b.le32(32)
        if (spc > 0) {
            val data = total - (afterFats - start) - (if (fat32) 0 else b.le16(17) * 32 / 512)
            val clusters = data / spc
            var free = -1L
            if (fat32) {
                val info = read(dev, start + b.le16(48), 1)
                if (info != null && info.le32(0) == 0x41615252L && info.le32(488) <= clusters) free = info.le32(488)
            } else {
                val table = read(dev, start + reserved, minOf(fatSize, 256L).toInt())
                if (table != null) free = (2 until minOf(clusters + 2, table.size / 2L)).count {
                    table.le16(it.toInt() * 2) == 0
                }.toLong()
            }
            if (free >= 0) used = (clusters - free) * spc * 512
        }
        return label to used
    }
}
