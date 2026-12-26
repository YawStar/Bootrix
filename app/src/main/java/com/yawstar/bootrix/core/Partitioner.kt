package com.yawstar.bootrix.core

import java.security.SecureRandom
import java.util.UUID
import java.util.zip.CRC32

enum class PartitionScheme { MBR, GPT }
enum class FileSystemType(val label: String, val mbrType: Int) {
    FAT16("FAT (FAT16)", 0x0E),
    FAT32("FAT32", 0x0C),
    EXFAT("exFAT", 0x07),
    NTFS("NTFS", 0x07)
}

data class Partition(val startLba: Long, val sectors: Long)

object Partitioner {
    private const val START = 2048L
    private const val BASIC_DATA = "EBD0A0A2-B9E5-4433-87C0-68B6B72699C7"

    /** Wipes old partition structures and writes a table with one partition. */
    fun create(
        dev: BlockDevice, scheme: PartitionScheme, type: FileSystemType,
        bootable: Boolean, mbrCode: ByteArray?
    ): Partition = createLayout(dev, scheme, listOf(0L to type), bootable, mbrCode)[0]

    /**
     * Works out where each (size in bytes, type) partition goes, without writing.
     * A size of 0 means the remaining space and is allowed for the last one only.
     */
    fun plan(dev: BlockDevice, scheme: PartitionScheme, specs: List<Pair<Long, FileSystemType>>): List<Partition> {
        if (dev.blockSize != 512) throw BootrixException("Only 512-byte sector drives are supported")
        val total = dev.blockCount
        if (total < 65536) throw BootrixException("Drive is too small")
        if (specs.isEmpty() || specs.size > 4) throw BootrixException("Choose 1 to 4 partitions")
        var end = if (scheme == PartitionScheme.GPT) total - 34 else total
        if (scheme == PartitionScheme.MBR) end = minOf(end, 0xFFFFFFFFL)
        var at = START
        return specs.mapIndexed { i, (bytes, type) ->
            val rest = bytes <= 0
            if (rest && i != specs.lastIndex) throw BootrixException("Only the last partition may have an empty size")
            val room = (end - at) / START * START
            var sectors = if (rest) room else alignUp(bytes / 512, START)
            // FAT16 tops out at 2 GiB with 32 KiB clusters.
            val fat16Max = 4_000_000L / START * START
            if (type == FileSystemType.FAT16 && sectors > fat16Max) {
                if (!rest) throw BootrixException("FAT16 partitions can be 2 GB at most")
                sectors = fat16Max
            }
            if (sectors > room) throw BootrixException("The partitions are larger than the drive")
            if (sectors < 65536L * 2) {
                if (specs.size > 1 || sectors <= 0) throw BootrixException("Each partition needs at least 70 MB")
            }
            Partition(at, sectors).also { at += sectors }
        }
    }

    fun createLayout(
        dev: BlockDevice, scheme: PartitionScheme, specs: List<Pair<Long, FileSystemType>>,
        bootable: Boolean, mbrCode: ByteArray?
    ): List<Partition> {
        val parts = plan(dev, scheme, specs)
        dev.zero(0, START)
        dev.zero(dev.blockCount - START, START)
        // Old file systems at the new start positions would otherwise show through.
        parts.forEach { dev.zero(it.startLba, minOf(it.sectors, 128)) }
        val types = specs.map { it.second }
        if (scheme == PartitionScheme.MBR) writeMbr(dev, parts, types, bootable, mbrCode)
        else writeGpt(dev, parts)
        return parts
    }

    private fun writeMbr(dev: BlockDevice, parts: List<Partition>, types: List<FileSystemType>, bootable: Boolean, code: ByteArray?) {
        val mbr = ByteArray(512)
        code?.copyInto(mbr, 0, 0, minOf(code.size, 440))
        mbr.put32(440, SecureRandom().nextInt().toLong() and 0xFFFFFFFFL)
        parts.forEachIndexed { i, p ->
            val t = types[i].mbrType
            entry(mbr, 446 + i * 16, if (bootable && i == 0) 0x80 else 0, t, p.startLba, p.sectors)
        }
        mbr.put16(510, 0xAA55)
        dev.writeSector(0, mbr)
    }

    private fun entry(b: ByteArray, o: Int, status: Int, type: Int, start: Long, count: Long) {
        b.put8(o, status)
        b.put8(o + 1, 0xFE); b.put8(o + 2, 0xFF); b.put8(o + 3, 0xFF)
        b.put8(o + 4, type)
        b.put8(o + 5, 0xFE); b.put8(o + 6, 0xFF); b.put8(o + 7, 0xFF)
        b.put32(o + 8, start)
        b.put32(o + 12, count)
    }

    private fun guid(b: ByteArray, o: Int, u: UUID) {
        val hi = u.mostSignificantBits
        b.put32(o, hi ushr 32)
        b.put16(o + 4, (hi ushr 16).toInt())
        b.put16(o + 6, hi.toInt())
        for (i in 0 until 8) b[o + 8 + i] = (u.leastSignificantBits ushr (56 - 8 * i)).toByte()
    }

    private fun crc(b: ByteArray, len: Int = b.size): Long = CRC32().apply { update(b, 0, len) }.value

    /** Ventoy's MBR: its boot code, the active data partition and the EFI partition. */
    fun writeVentoyMbr(dev: BlockDevice, data: Partition, efi: Partition, code: ByteArray) {
        val mbr = ByteArray(512)
        code.copyInto(mbr)
        mbr.put32(440, SecureRandom().nextInt().toLong() and 0xFFFFFFFFL)
        entry(mbr, 446, 0x80, 0x07, data.startLba, data.sectors)
        entry(mbr, 462, 0, 0xEF, efi.startLba, efi.sectors)
        mbr.put16(510, 0xAA55)
        dev.writeSector(0, mbr)
    }

    fun writeGpt(
        dev: BlockDevice, parts: List<Partition>, code: ByteArray? = null,
        names: List<String> = emptyList(), attributes: List<Long> = emptyList()
    ) {
        val total = dev.blockCount
        val pmbr = ByteArray(512)
        if (code != null) {
            code.copyInto(pmbr)
            pmbr.put32(440, SecureRandom().nextInt().toLong() and 0xFFFFFFFFL)
        }
        entry(pmbr, 446, 0, 0xEE, 1, minOf(total - 1, 0xFFFFFFFFL))
        pmbr.put16(510, 0xAA55)

        val entries = ByteArray(128 * 128)
        parts.forEachIndexed { n, p ->
            val at = n * 128
            guid(entries, at, UUID.fromString(BASIC_DATA))
            guid(entries, at + 16, UUID.randomUUID())
            entries.put64(at + 32, p.startLba)
            entries.put64(at + 40, p.startLba + p.sectors - 1)
            entries.put64(at + 48, attributes.getOrElse(n) { 0L })
            names.getOrElse(n) { "Bootrix" }.forEachIndexed { i, c -> entries.put16(at + 56 + i * 2, c.code) }
        }

        val diskId = UUID.randomUUID()
        fun header(self: Long, other: Long, entryLba: Long): ByteArray {
            val h = ByteArray(512)
            h.putAscii(0, "EFI PART")
            h.put32(8, 0x00010000)
            h.put32(12, 92)
            h.put64(24, self)
            h.put64(32, other)
            h.put64(40, 34)
            h.put64(48, total - 34)
            guid(h, 56, diskId)
            h.put64(72, entryLba)
            h.put32(80, 128)
            h.put32(84, 128)
            h.put32(88, crc(entries))
            h.put32(16, crc(h, 92))
            return h
        }
        dev.writeSector(0, pmbr)
        dev.writeSector(1, header(1, total - 1, 2))
        dev.writeSector(2, entries)
        dev.writeSector(total - 33, entries)
        dev.writeSector(total - 1, header(total - 1, 1, total - 33))
    }
}
