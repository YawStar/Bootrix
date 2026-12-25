package com.yawstar.bootrix.core

import java.security.MessageDigest

enum class WriteMode { AUTO, DD, WINDOWS }

data class IsoInfo(val isWindows: Boolean, val isHybrid: Boolean, val hasUefi: Boolean)

data class FlashOptions(
    val mode: WriteMode = WriteMode.AUTO,
    val scheme: PartitionScheme = PartitionScheme.MBR,
    val bypassWin11: Boolean = false,
    val verify: Boolean = true,
    val label: String = "BOOTRIX"
)

object Flasher {
    fun inspect(iso: RandomSource): IsoInfo {
        val head = ByteArray(512)
        if (iso.size >= 512) iso.read(0, head, 0, 512)
        val hybrid = head.le16(510) == 0xAA55 && (0 until 4).any { head.u8(446 + it * 16 + 4) != 0 }
        return try {
            val root = IsoImage.open(iso)
            val windows = root.find("bootmgr") != null &&
                (root.find("sources/install.wim") != null || root.find("sources/install.esd") != null ||
                    root.find("sources/boot.wim") != null)
            val uefi = root.find("efi/boot/bootx64.efi") != null || root.find("efi/boot/bootaa64.efi") != null
            IsoInfo(windows, hybrid, uefi)
        } catch (e: BootrixException) {
            IsoInfo(false, hybrid, false)
        }
    }

    fun flash(iso: RandomSource, dev: BlockDevice, options: FlashOptions, progress: Progress) {
        AsyncBlockDevice(dev).use {
            flashTo(iso, it, options, progress)
            it.flush()
        }
    }

    private fun flashTo(iso: RandomSource, dev: BlockDevice, options: FlashOptions, progress: Progress) {
        val info = inspect(iso)
        val mode = when (options.mode) {
            WriteMode.AUTO -> if (info.isWindows) WriteMode.WINDOWS else WriteMode.DD
            else -> options.mode
        }
        if (mode == WriteMode.WINDOWS) {
            if (!info.isWindows) throw BootrixException("This is not a Windows installer ISO")
            WindowsWriter.write(iso, dev, options, info, progress)
        } else {
            if (!info.isHybrid)
                throw BootrixException("This ISO is not a hybrid image, so a raw (DD) copy would not boot")
            writeRaw(iso, dev, options.verify, progress)
        }
    }

    /** Etcher-style sector copy with optional read-back verification. */
    private fun writeRaw(iso: RandomSource, dev: BlockDevice, verify: Boolean, progress: Progress) {
        if (dev.blockSize != 512) throw BootrixException("Only 512-byte sector drives are supported")
        if (iso.size > dev.blockCount * 512) throw BootrixException("The ISO is larger than the drive")
        DriveCheck.run(dev, progress)
        // Remove a leftover backup GPT at the end of the drive.
        dev.zero(dev.blockCount - 2048, 2048)
        val buf = ByteArray(1 shl 20)
        val written = MessageDigest.getInstance("SHA-256")
        var pos = 0L
        while (pos < iso.size) {
            progress.checkCancel()
            val n = minOf(iso.size - pos, buf.size.toLong()).toInt()
            iso.read(pos, buf, 0, n)
            written.update(buf, 0, n)
            val padded = (n + 511) / 512 * 512
            buf.fill(0, n, padded)
            dev.write(pos / 512, buf, 0, padded / 512)
            pos += n
            progress.update("Writing", pos, iso.size)
        }
        dev.flush()
        if (!verify) return
        val readBack = MessageDigest.getInstance("SHA-256")
        pos = 0
        while (pos < iso.size) {
            progress.checkCancel()
            val n = minOf(iso.size - pos, buf.size.toLong()).toInt()
            dev.read(pos / 512, buf, 0, (n + 511) / 512)
            readBack.update(buf, 0, n)
            pos += n
            progress.update("Verifying", pos, iso.size)
        }
        if (!written.digest().contentEquals(readBack.digest()))
            throw BootrixException("Verification failed: the drive may be faulty or fake", ErrorKind.VERIFY)
        progress.log("Verification passed (SHA-256)")
    }

    /** Partition + empty filesystem. */
    fun format(dev: BlockDevice, type: FileSystemType, scheme: PartitionScheme, label: String, progress: Progress) {
        AsyncBlockDevice(dev).use {
            formatTo(it, type, scheme, label, progress)
            it.flush()
        }
    }

    private fun formatTo(dev: BlockDevice, type: FileSystemType, scheme: PartitionScheme, label: String, progress: Progress) {
        DriveCheck.run(dev, progress)
        progress.update("Formatting", 0, 1)
        val part = Partitioner.create(dev, scheme, type, false, null)
        when (type) {
            FileSystemType.EXFAT -> ExFatVolume(dev, part, label).finish()
            else -> FatVolume(dev, part.startLba, part.sectors, type == FileSystemType.FAT32, label).finish()
        }
        progress.update("Formatting", 1, 1)
    }
}
