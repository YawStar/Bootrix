package com.yawstar.bootrix.core

import org.tukaani.xz.XZInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream

/**
 * Installs Ventoy (GPLv3+, https://www.ventoy.net) on a drive. None of Ventoy is part of
 * this app: its official release is downloaded when the user asks for it, and its boot
 * images are copied to the drive unchanged. The partitioning code here is our own.
 */
object Ventoy {
    const val VERSION = "1.1.19"
    const val URL_LINUX = "https://github.com/ventoy/Ventoy/releases/download/v$VERSION/ventoy-$VERSION-linux.tar.gz"
    /** Of that file, as published with the release. A different file is refused. */
    const val SHA256 = "7eaa775fc5ecaef75ee81b5f0e98c976560db8e1d4032190ea8d70144da1e4a9"

    private const val FIRST = 2048L
    /** The VTOYEFI partition is always 32 MiB. */
    private const val EFI_SECTORS = 65536L

    /** The three pieces of the release that go onto the drive. */
    class Files(val boot: ByteArray, val core: ByteArray, val efi: ByteArray)

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Returns the verified release, downloading it into [dir] unless it is already there. */
    fun fetch(dir: File, progress: Progress, url: String = URL_LINUX, expected: String = SHA256): File {
        val target = File(dir, "ventoy-$VERSION-linux.tar.gz")
        if (target.isFile && sha256(target) == expected) return target
        val part = File(dir, target.name + ".part")
        try {
            val link = URL(url).openConnection()
            link.connectTimeout = 20_000
            link.readTimeout = 30_000
            if (link is HttpURLConnection && link.responseCode != 200)
                throw IOException("HTTP ${link.responseCode}")
            val total = link.contentLength.toLong()
            link.getInputStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = 0L
                    while (true) {
                        progress.checkCancel()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done > 100_000_000) throw IOException("The download is far too large")
                        progress.update("Downloading", done, maxOf(total, done))
                    }
                }
            }
            if (sha256(part) != expected)
                throw BootrixException("The downloaded Ventoy file failed the SHA-256 check")
            target.delete()
            if (!part.renameTo(target)) throw IOException("Cannot save the download")
        } catch (e: IOException) {
            throw BootrixException("Cannot download Ventoy. Check the internet connection (${e.message})")
        } finally {
            part.delete()
        }
        return target
    }

    private fun unxz(data: ByteArray, max: Int): ByteArray {
        val out = ByteArray(max + 1)
        var at = 0
        XZInputStream(data.inputStream()).use {
            while (at < out.size) {
                val n = it.read(out, at, out.size - at)
                if (n < 0) break
                at += n
            }
        }
        if (at > max) throw BootrixException("Unexpected Ventoy image size")
        return out.copyOf(at)
    }

    /** Picks boot.img, core.img and the EFI partition image out of the release archive. */
    fun load(archive: InputStream): Files {
        val wanted = listOf("/boot/boot.img", "/boot/core.img.xz", "/ventoy/ventoy.disk.img.xz")
        val found = HashMap<String, ByteArray>()
        DataInputStream(GZIPInputStream(archive)).use { tar ->
            val header = ByteArray(512)
            while (found.size < wanted.size) {
                try {
                    tar.readFully(header)
                } catch (e: EOFException) {
                    break
                }
                if (header[0] == 0.toByte()) break
                val name = String(header, 0, 100).substringBefore('\u0000')
                val size = String(header, 124, 12).trim(' ', '\u0000').ifEmpty { "0" }.toLong(8)
                val padded = alignUp(size, 512)
                val key = wanted.firstOrNull { name.endsWith(it) }
                if (key != null && size < 40_000_000) {
                    val data = ByteArray(size.toInt())
                    tar.readFully(data)
                    found[key] = data
                    tar.readFully(ByteArray((padded - size).toInt()))
                } else {
                    var left = padded
                    while (left > 0) {
                        val n = minOf(left, 512L).toInt()
                        tar.readFully(header, 0, n)
                        left -= n
                    }
                }
            }
        }
        if (found.size < wanted.size) throw BootrixException("The Ventoy archive is missing files")
        val efi = unxz(found.getValue(wanted[2]), (EFI_SECTORS * 512).toInt())
        if (efi.size.toLong() != EFI_SECTORS * 512) throw BootrixException("Unexpected Ventoy image size")
        val boot = found.getValue(wanted[0])
        if (boot.size != 512) throw BootrixException("Unexpected Ventoy boot sector")
        return Files(boot, unxz(found.getValue(wanted[1]), 2047 * 512), efi)
    }

    /** The data partition (first) and VTOYEFI (last), in the places Ventoy expects them. */
    fun layout(dev: BlockDevice, scheme: PartitionScheme): List<Partition> {
        if (dev.blockSize != 512) throw BootrixException("Only 512-byte sector drives are supported")
        val total = dev.blockCount
        if (total < 400_000) throw BootrixException("Drive is too small for Ventoy")
        if (scheme == PartitionScheme.MBR && total > 0xFFFFFFFFL)
            throw BootrixException("Drives over 2 TB need GPT")
        var efi = total - EFI_SECTORS - if (scheme == PartitionScheme.GPT) 33 else 0
        efi -= efi % 8
        return listOf(Partition(FIRST, efi - FIRST), Partition(efi, EFI_SECTORS))
    }

    /** Erases the drive and makes it a Ventoy drive. */
    fun install(device: BlockDevice, scheme: PartitionScheme, files: Files, progress: Progress) {
        val (data, efi) = layout(device, scheme)
        val gpt = scheme == PartitionScheme.GPT
        // In GPT the partition table occupies the first 34 sectors, so core.img starts later.
        val coreAt = if (gpt) 34 else 1
        // The image fills the gap before an MBR partition; GPT leaves less room and, like
        // Ventoy's own installer, takes only as much as fits.
        val room = ((FIRST - coreAt) * 512).toInt()
        val core = files.core.copyOf(minOf(alignUp(files.core.size.toLong(), 512).toInt(), room))
        // core.img begins with the list of sectors to load next, which moved along with it.
        if (gpt) core[500] = 0x23
        val code = files.boot.copyOf(446)
        if (gpt) code[92] = 0x22 // where boot.img finds core.img
        SecureRandom().let { r -> ByteArray(16).also { r.nextBytes(it) }.copyInto(code, 384) }

        DriveCheck.run(device, progress)
        AsyncBlockDevice(device).use { dev ->
            progress.update("Formatting", 0, 1)
            dev.zero(0, FIRST)
            dev.zero(dev.blockCount - FIRST, FIRST)
            dev.zero(data.startLba, 128)
            // Ventoy uses 128 KiB clusters above 32 GB and 32 KiB below.
            val shift = if (device.blockCount / 2097152 > 32) 8 else 6
            ExFatVolume(dev, data, "Ventoy", shift).finish()
            progress.checkCancel()

            val total = (core.size + files.efi.size).toLong()
            var done = 0L
            fun put(lba: Long, bytes: ByteArray) {
                var at = 0
                while (at < bytes.size) {
                    progress.checkCancel()
                    val n = minOf(bytes.size - at, 1 shl 20)
                    dev.write(lba + at / 512, bytes, at, n / 512)
                    at += n
                    done += n
                    progress.update("Writing", done, total)
                }
            }
            put(efi.startLba, files.efi)
            put(coreAt.toLong(), core)

            // The partition table goes last: a half written drive is never taken for Ventoy.
            progress.update("Finishing", 0, 1)
            if (gpt) Partitioner.writeGpt(
                dev, listOf(data, efi), code, listOf("Ventoy", "VTOYEFI"),
                listOf(0L, Long.MIN_VALUE) // bit 63: no drive letter for VTOYEFI
            ) else Partitioner.writeVentoyMbr(dev, data, efi, code)
            dev.flush()

            fun same(lba: Long, bytes: ByteArray) {
                val back = ByteArray(bytes.size)
                var at = 0
                while (at < bytes.size) {
                    progress.checkCancel()
                    val n = minOf(bytes.size - at, 1 shl 20)
                    dev.read(lba + at / 512, back, at, n / 512)
                    at += n
                    progress.update("Checking result", at.toLong(), bytes.size.toLong())
                }
                if (!back.contentEquals(bytes))
                    throw BootrixException("The drive did not keep what was written", ErrorKind.VERIFY)
            }
            same(coreAt.toLong(), core)
            same(efi.startLba, files.efi)
        }
        progress.log("Ventoy $VERSION installed: copy ISO files to the \"Ventoy\" volume")
    }
}
