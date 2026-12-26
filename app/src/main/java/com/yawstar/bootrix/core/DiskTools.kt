package com.yawstar.bootrix.core

import java.security.SecureRandom

/** One partition the user asked for. [bytes] == 0 means "all remaining space". */
data class PartitionSpec(val bytes: Long, val type: FileSystemType, val label: String)

/** diskpart / H2testw style tools. */
object DiskTools {
    private const val CHUNK = 1 shl 20
    private const val MAX_BAD = 16

    /** Removes the partition table; [full] overwrites every sector with zeros. */
    fun clean(device: BlockDevice, full: Boolean, progress: Progress) {
        AsyncBlockDevice(device).use { dev ->
            if (full) fill(dev, "Wiping", progress)
            else {
                progress.update("Cleaning", 0, 1)
                val n = minOf(2048L, dev.blockCount)
                dev.zero(0, n)
                dev.zero(dev.blockCount - n, n)
                progress.update("Cleaning", 1, 1)
            }
            dev.flush()
        }
        progress.log(if (full) "Drive wiped: every sector is zero" else "Partition table removed")
    }

    private fun fill(dev: BlockDevice, stage: String, progress: Progress) {
        val zero = ByteArray(CHUNK)
        val step = (CHUNK / dev.blockSize).toLong()
        var at = 0L
        while (at < dev.blockCount) {
            progress.checkCancel()
            val n = minOf(step, dev.blockCount - at).toInt()
            dev.write(at, zero, 0, n)
            at += n
            progress.update(stage, at * dev.blockSize, dev.blockCount * dev.blockSize)
        }
    }

    /** Creates the partitions and an empty file system in each. */
    fun format(
        device: BlockDevice, scheme: PartitionScheme, specs: List<PartitionSpec>, full: Boolean, progress: Progress
    ) {
        Partitioner.plan(device, scheme, specs.map { it.bytes to it.type }) // fail before erasing
        DriveCheck.run(device, progress)
        if (full) clean(device, true, progress)
        AsyncBlockDevice(device).use { dev ->
            progress.update("Formatting", 0, specs.size.toLong())
            val parts = Partitioner.createLayout(dev, scheme, specs.map { it.bytes to it.type }, false, null)
            parts.forEachIndexed { i, part ->
                progress.checkCancel()
                val spec = specs[i]
                when (spec.type) {
                    FileSystemType.NTFS -> NtfsFormatter(dev, part, spec.label).finish()
                    FileSystemType.EXFAT -> ExFatVolume(dev, part, spec.label).finish()
                    else -> FatVolume(dev, part.startLba, part.sectors, spec.type == FileSystemType.FAT32, spec.label).finish()
                }
                progress.log("Partition ${i + 1}: ${spec.type.label}, ${formatSize(part.sectors * 512)}")
                progress.update("Formatting", i + 1L, specs.size.toLong())
            }
            dev.flush()
        }
    }

    /** Reads every sector. Does not change anything on the drive. */
    fun scan(dev: BlockDevice, progress: Progress) {
        val buf = ByteArray(CHUNK)
        val step = (CHUNK / dev.blockSize).toLong()
        val total = dev.blockCount * dev.blockSize
        var at = 0L
        var bad = 0
        while (at < dev.blockCount) {
            progress.checkCancel()
            val n = minOf(step, dev.blockCount - at).toInt()
            try {
                dev.read(at, buf, 0, n)
            } catch (e: BootrixException) {
                // A bad sector shows up as a read error or as a drive that stops answering.
                if (e.kind != ErrorKind.MEDIA && e.kind != ErrorKind.NOT_RESPONDING) throw e
                progress.log("Bad area at ${formatSize(at * dev.blockSize)}: ${e.message}")
                dev.recover()
                if (++bad >= MAX_BAD) throw BootrixException("Stopped after $bad bad areas", ErrorKind.MEDIA)
            }
            at += n
            progress.update("Scanning", at * dev.blockSize, total)
        }
        if (bad > 0) throw BootrixException("$bad bad area(s) found. Do not trust this drive", ErrorKind.MEDIA)
        progress.log("Surface scan passed: all ${formatSize(total)} readable")
    }

    /** Writes a unique pattern to every sector and reads it back. Destroys all data. */
    fun capacityTest(device: BlockDevice, progress: Progress) {
        val nonce = SecureRandom().nextLong()
        val buf = ByteArray(CHUNK)
        val size = device.blockSize
        val step = (CHUNK / size).toLong()
        val total = device.blockCount * size
        fun fillPattern(lba: Long, sectors: Int) {
            for (s in 0 until sectors) {
                val o = s * size
                for (i in 0 until size step 16) { buf.put64(o + i, nonce); buf.put64(o + i + 8, lba + s + i * 31L) }
            }
        }
        AsyncBlockDevice(device).use { dev ->
            var at = 0L
            while (at < dev.blockCount) {
                progress.checkCancel()
                val n = minOf(step, dev.blockCount - at).toInt()
                fillPattern(at, n)
                dev.write(at, buf, 0, n)
                at += n
                progress.update("Test: writing", at * size, total)
            }
            dev.flush()
            val got = ByteArray(CHUNK)
            var badSectors = 0L
            var firstBad = -1L
            at = 0
            while (at < dev.blockCount) {
                progress.checkCancel()
                val n = minOf(step, dev.blockCount - at).toInt()
                fillPattern(at, n)
                dev.read(at, got, 0, n)
                for (s in 0 until n) {
                    var same = true
                    for (i in s * size until (s + 1) * size) if (got[i] != buf[i]) { same = false; break }
                    if (!same) {
                        badSectors++
                        if (firstBad < 0) firstBad = at + s
                    }
                }
                at += n
                progress.update("Test: reading", at * size, total)
            }
            // Leave a blank drive rather than test data.
            dev.zero(0, minOf(2048L, dev.blockCount))
            dev.zero(dev.blockCount - minOf(2048L, dev.blockCount), minOf(2048L, dev.blockCount))
            dev.flush()
            if (badSectors > 0) throw BootrixException(
                "Capacity test FAILED: ${formatSize(badSectors * size)} returned wrong data, " +
                    "first at ${formatSize(firstBad * size)}", ErrorKind.BAD_DRIVE
            )
        }
        progress.log("Capacity test passed: ${formatSize(total)} is real and working")
    }
}
