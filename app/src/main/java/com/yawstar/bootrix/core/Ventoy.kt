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
    /** Volume label of the partition that holds the images. */
    const val DATA_LABEL = "Bootrix"

    /** The version this app was tested with. */
    const val VERSION = "1.1.19"
    /** Of its linux.tar.gz, as published with the release. */
    const val SHA256 = "7eaa775fc5ecaef75ee81b5f0e98c976560db8e1d4032190ea8d70144da1e4a9"

    /** A release the user may install, and the checksum its archive must have. */
    class Release(val version: String, val sha256: String)

    val TESTED = Release(VERSION, SHA256)

    private const val GITHUB = "https://github.com/ventoy/Ventoy/releases/download"

    fun fileName(version: String) = "ventoy-$version-linux.tar.gz"

    /** GitHub first; SourceForge, which Ventoy's site also points to, where GitHub is blocked. */
    fun urls(version: String) = listOf(
        "$GITHUB/v$version/${fileName(version)}",
        "https://sourceforge.net/projects/ventoy/files/v$version/${fileName(version)}/download"
    )

    private const val FIRST = 2048L
    /** The VTOYEFI partition is always 32 MiB. */
    private const val EFI_SECTORS = 65536L

    /** The three pieces of the release that go onto the drive. */
    class Files(val version: String, val boot: ByteArray, val core: ByteArray, val efi: ByteArray)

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

    /** Copies [input] to [out], refusing anything far larger than a Ventoy archive. */
    private fun save(
        input: InputStream, out: File, total: Long, stage: String, progress: Progress,
        deadline: Long = Long.MAX_VALUE
    ) {
        out.outputStream().use { o ->
            val buf = ByteArray(1 shl 16)
            var done = 0L
            while (true) {
                progress.checkCancel()
                if (System.nanoTime() > deadline) throw IOException("too slow, gave up after 10 minutes")
                val n = input.read(buf)
                if (n < 0) break
                o.write(buf, 0, n)
                done += n
                if (done > 100_000_000) throw IOException("the file is far too large")
                progress.update(stage, done, if (total > 0) maxOf(total, done) else 0) // 0: size unknown
            }
        }
    }

    /** Moves a verified download into place and removes the archives of other versions. */
    private fun keep(part: File, dir: File, version: String): File {
        val target = File(dir, fileName(version))
        target.delete()
        if (!part.renameTo(target)) throw BootrixException("Cannot save the Ventoy file")
        dir.listFiles()?.forEach { if (it.name.startsWith("ventoy-") && it != target) it.delete() }
        return target
    }

    /**
     * Returns the verified archive, downloading it into [dir] unless it is already there.
     * [source] is told which server is tried next and which one has just failed.
     */
    fun fetch(
        dir: File, progress: Progress, release: Release = TESTED, urls: List<String> = urls(release.version),
        source: (host: String, failed: String?) -> Unit = { _, _ -> }
    ): File {
        val target = File(dir, fileName(release.version))
        if (target.isFile && sha256(target) == release.sha256) return target
        val part = File(dir, "download.part")
        var problem = ""
        var failed: String? = null
        for (url in urls) {
            progress.checkCancel()
            val host = URL(url).host
            source(host, failed)
            progress.update("Downloading Ventoy", 0, 0) // shown while the server has not answered yet
            try {
                val link = URL(url).openConnection()
                // A server that stays silent this long is given up on.
                link.connectTimeout = 15_000
                link.readTimeout = 20_000
                link.setRequestProperty("User-Agent", "Bootrix")
                if (link is HttpURLConnection && link.responseCode != 200)
                    throw IOException("HTTP ${link.responseCode}")
                link.getInputStream().use {
                    save(
                        it, part, link.contentLength.toLong(), "Downloading Ventoy", progress,
                        System.nanoTime() + 600_000_000_000L
                    )
                }
                if (sha256(part) == release.sha256) return keep(part, dir, release.version)
                problem = "a file failed the SHA-256 check"
            } catch (e: IOException) {
                problem = e.message ?: e.javaClass.simpleName
            } finally {
                part.delete()
            }
            progress.log("Ventoy download failed from $host: $problem")
            failed = host
        }
        throw BootrixException("Cannot download Ventoy ($problem)", ErrorKind.DOWNLOAD)
    }

    /** Takes an archive the user got some other way; only a known checksum is accepted. */
    fun import(input: InputStream, dir: File, known: List<Release>, progress: Progress): Release {
        val part = File(dir, "import.part")
        try {
            save(input, part, 0, "Reading file", progress)
            val sum = sha256(part)
            val release = known.firstOrNull { it.sha256 == sum } ?: throw BootrixException(
                "This is not an unchanged ${known.joinToString(" or ") { fileName(it.version) }}"
            )
            keep(part, dir, release.version)
            return release
        } catch (e: IOException) {
            throw BootrixException("Cannot read the file (${e.message})")
        } finally {
            part.delete()
        }
    }

    /** The version in GitHub's description of the latest release. */
    fun parseTag(json: String): String? =
        Regex("\"tag_name\"\\s*:\\s*\"v?([0-9]+(\\.[0-9]+)+)\"").find(json)?.groupValues?.get(1)

    /** The linux archive's line in the sha256.txt of a release. */
    fun parseChecksum(list: String, version: String): String? =
        list.lineSequence().map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size == 2 && it[1].removePrefix("*") == fileName(version) }
            ?.get(0)?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }

    private fun read(url: String): String {
        val link = URL(url).openConnection() as HttpURLConnection
        link.connectTimeout = 10_000
        link.readTimeout = 10_000
        link.setRequestProperty("User-Agent", "Bootrix")
        try {
            return link.inputStream.bufferedReader().use { it.readText() }
        } finally {
            link.disconnect()
        }
    }

    /** Asks GitHub for the newest Ventoy and its published checksum. */
    fun latest(): Release {
        val version = parseTag(read("https://api.github.com/repos/ventoy/Ventoy/releases/latest"))
            ?: throw IOException("no release found")
        val sum = parseChecksum(read("$GITHUB/v$version/sha256.txt"), version)
            ?: throw IOException("no checksum published")
        return Release(version, sum)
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
    fun load(archive: InputStream, version: String = VERSION): Files {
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
        return Files(version, boot, unxz(found.getValue(wanted[1]), 2047 * 512), efi)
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

    /** The partitions of a drive that Ventoy was installed on. */
    class Existing(val data: Partition, val efi: Partition, val gpt: Boolean)

    /**
     * Recognises a Ventoy drive by its partition table alone, so that a drive whose boot
     * files were only half updated is still recognised. Null for any other drive.
     */
    fun existing(dev: BlockDevice): Existing? {
        if (dev.blockSize != 512 || dev.blockCount < FIRST + EFI_SECTORS) return null
        val mbr = ByteArray(512)
        dev.read(0, mbr, 0, 1)
        if (mbr.le16(510) != 0xAA55) return null
        val gpt = mbr.u8(446 + 4) == 0xEE
        val data: Partition
        val efi: Partition
        if (gpt) {
            val header = ByteArray(512)
            dev.read(1, header, 0, 1)
            if (String(header, 0, 8, Charsets.US_ASCII) != "EFI PART" || header.le32(84) != 128L) return null
            val entries = ByteArray(512)
            dev.read(header.le64(72), entries, 0, 1)
            fun part(at: Int) = Partition(entries.le64(at + 32), entries.le64(at + 40) - entries.le64(at + 32) + 1)
            if (String(entries, 128 + 56, 14, Charsets.UTF_16LE) != "VTOYEFI") return null
            data = part(0)
            efi = part(128)
        } else {
            if (mbr.u8(462 + 4) != 0xEF) return null
            fun part(at: Int) = Partition(mbr.le32(at + 8), mbr.le32(at + 12))
            data = part(446)
            efi = part(462)
        }
        // The boot code goes in front of the first partition: it must start where Ventoy puts it.
        if (data.startLba != FIRST || data.sectors <= 0 || efi.sectors != EFI_SECTORS ||
            efi.startLba < data.startLba + data.sectors || efi.startLba + EFI_SECTORS > dev.blockCount
        ) return null
        return Existing(data, efi, gpt)
    }

    /**
     * Replaces the boot files of a Ventoy drive the way Ventoy's own "update" does. The
     * partition table, the data partition and the drive's Ventoy identifier stay. A cancel
     * is only heeded before the first write; an interrupted update can simply be run again.
     */
    fun update(device: BlockDevice, files: Files, progress: Progress) {
        val drive = existing(device) ?: throw BootrixException("This drive has no Ventoy on it")
        val gpt = drive.gpt
        AsyncBlockDevice(device).use { dev ->
            progress.update("Planning the layout", 0, 1)
            val mbr = ByteArray(512)
            dev.read(0, mbr, 0, 1)
            // Everything in front of the data partition that is rewritten. Its last eight
            // sectors hold Ventoy's reserved data and go back as they were.
            val coreAt = if (gpt) 34 else 1
            val gap = ByteArray(((FIRST - coreAt) * 512).toInt())
            files.core.copyInto(gap, 0, 0, minOf(files.core.size, gap.size))
            if (gpt) gap[500] = 0x23
            val reserved = ByteArray(8 * 512)
            dev.read(FIRST - 8, reserved, 0, 8)
            reserved.copyInto(gap, gap.size - reserved.size)

            val sector = mbr.copyOf()
            files.boot.copyInto(sector, 0, 0, 440)
            mbr.copyInto(sector, 384, 384, 400)
            if (gpt) sector[92] = 0x22
            else if (sector.u8(446) == 0 && sector.u8(462) == 0x80) {
                sector[446] = 0x80.toByte()
                sector[462] = 0
            }
            progress.checkCancel()

            val total = (files.efi.size + gap.size).toLong()
            var done = 0L
            fun put(lba: Long, bytes: ByteArray) {
                var at = 0
                while (at < bytes.size) {
                    val n = minOf(bytes.size - at, 1 shl 20)
                    dev.write(lba + at / 512, bytes, at, n / 512)
                    at += n
                    done += n
                    progress.update("Writing Ventoy system image", done, total)
                }
            }
            put(drive.efi.startLba, files.efi)
            put(coreAt.toLong(), gap)
            progress.update("Finishing", 0, 1)
            dev.write(0, sector, 0, 1)
            dev.flush()

            var checked = 0L
            fun same(lba: Long, bytes: ByteArray) {
                val back = ByteArray(bytes.size)
                var at = 0
                while (at < bytes.size) {
                    val n = minOf(bytes.size - at, 1 shl 20)
                    dev.read(lba + at / 512, back, at, n / 512)
                    at += n
                    checked += n
                    progress.update("Verifying Ventoy system image", minOf(checked, total), total)
                }
                if (!back.contentEquals(bytes))
                    throw BootrixException("The drive did not keep what was written", ErrorKind.VERIFY)
            }
            same(coreAt.toLong(), gap)
            same(drive.efi.startLba, files.efi)
            same(0, sector)
        }
        progress.log("Ventoy updated to ${files.version}")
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
        progress.update("Planning the layout", 0, 1)
        AsyncBlockDevice(device).use { dev ->
            progress.update("Formatting data partition", 0, 1)
            dev.zero(0, FIRST)
            dev.zero(dev.blockCount - FIRST, FIRST)
            dev.zero(data.startLba, 128)
            // Ventoy finds this partition by its place, not its name, so it can carry ours.
            // Ventoy uses 128 KiB clusters above 32 GB and 32 KiB below.
            val shift = if (device.blockCount / 2097152 > 32) 8 else 6
            ExFatVolume(dev, data, DATA_LABEL, shift).finish()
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
                    progress.update("Writing Ventoy system image", done, total)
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

            var checked = 0L
            fun same(lba: Long, bytes: ByteArray) {
                val back = ByteArray(bytes.size)
                var at = 0
                while (at < bytes.size) {
                    progress.checkCancel()
                    val n = minOf(bytes.size - at, 1 shl 20)
                    dev.read(lba + at / 512, back, at, n / 512)
                    at += n
                    checked += n
                    progress.update("Verifying Ventoy system image", checked, total)
                }
                if (!back.contentEquals(bytes))
                    throw BootrixException("The drive did not keep what was written", ErrorKind.VERIFY)
            }
            same(coreAt.toLong(), core)
            same(efi.startLba, files.efi)
        }
        progress.log("Ventoy ${files.version} installed: copy ISO files to the \"Ventoy\" volume")
    }
}
