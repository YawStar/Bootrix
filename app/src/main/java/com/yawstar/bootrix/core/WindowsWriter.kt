package com.yawstar.bootrix.core

/** Rufus-style extraction of a Windows installer onto a FAT32 partition. */
object WindowsWriter {
    private const val FAT_MAX = 0xFFFFFFFFL

    /** bootmgfw.efi for a 64-bit installer that has UEFI boot data but no loader file. */
    private fun win7Loader(files: List<Pair<String, RandomSource>>, progress: Progress): ByteArray? {
        fun find(path: String) = files.firstOrNull { it.first.equals(path, true) }?.second
        if (find("efi/microsoft/boot/bcd") == null) return null
        val wim = find("sources/install.wim") ?: return null
        return try {
            WimReader(wim).file("Windows/Boot/EFI/bootmgfw.efi")?.takeIf { isX64(it) }
        } catch (e: BootrixException) {
            progress.log("UEFI loader not added: ${e.message}")
            null
        } catch (e: IndexOutOfBoundsException) {
            progress.log("UEFI loader not added: install.wim is damaged")
            null
        }
    }

    private fun isX64(pe: ByteArray): Boolean {
        if (pe.size < 64 || pe[0] != 'M'.code.toByte() || pe[1] != 'Z'.code.toByte()) return false
        val at = pe.le32(0x3C).toInt()
        return at > 0 && at + 6 <= pe.size && pe.le16(at + 4) == 0x8664
    }

    fun write(iso: RandomSource, dev: BlockDevice, o: FlashOptions, info: IsoInfo, progress: Progress) {
        val root = IsoImage.open(iso)
        val folders = ArrayList<String>()
        val files = ArrayList<Pair<String, RandomSource>>()
        var needsDataPartition = false

        fun walk(d: IsoEntry, prefix: String) {
            for (c in d.children) {
                val path = prefix + c.name
                if (c.isDirectory) { folders.add(path); walk(c, "$path/") }
                else if (c.size <= FAT_MAX) files.add(path to c)
                else {
                    val parts = if (!path.equals("sources/install.wim", true)) null else try {
                        WimSplitter.split(c)
                    } catch (e: BootrixException) {
                        progress.log("Cannot split install.wim: ${e.message}")
                        null
                    }
                    if (parts == null) {
                        needsDataPartition = true
                        files.add(path to c)
                    } else {
                        progress.log("install.wim is over 4 GB, splitting into .swm parts")
                        parts.forEachIndexed { i, part ->
                            files.add("${prefix}install${if (i == 0) "" else (i + 1).toString()}.swm" to part)
                        }
                    }
                }
            }
        }
        walk(root, "")

        if (o.bypassWin11) {
            if (files.any { it.first.equals("autounattend.xml", true) })
                progress.log("WARNING: ISO already has autounattend.xml, TPM bypass was NOT added")
            else {
                files.add("autounattend.xml" to BytesSource(Autounattend.windows11Bypass()))
                progress.log("Added Windows 11 TPM / Secure Boot / RAM bypass")
            }
        }

        var uefi = info.hasUefi
        if (!uefi) win7Loader(files, progress)?.let { loader ->
            // Windows 7 keeps its UEFI loader inside install.wim only.
            val efi = folders.firstOrNull { it.equals("efi", true) } ?: "efi".also { folders.add(it) }
            val boot = folders.firstOrNull { it.equals("$efi/boot", true) } ?: "$efi/boot".also { folders.add(it) }
            files.add("$boot/bootx64.efi" to BytesSource(loader))
            uefi = true
            progress.log("Windows 7: added the UEFI loader from install.wim (turn Secure Boot off)")
        }
        if (o.scheme == PartitionScheme.GPT && !uefi)
            throw BootrixException("This ISO has no UEFI boot file. Choose MBR (Legacy BIOS)")
        if (!uefi) progress.log("No UEFI boot file in this ISO: it will boot in Legacy BIOS mode only")

        // Two-partition layout: FAT32 boots Windows PE, exFAT holds Setup's sources.
        // boot, efi and support are needed on both (Windows 11 24H2 and later).
        fun inSources(p: String) = p.startsWith("sources/", true)
        val bootFiles = if (!needsDataPartition) files else files.filter {
            !inSources(it.first) || it.first.equals("sources/boot.wim", true) || it.first.equals("sources/ei.cfg", true)
        }
        val dataFiles = if (!needsDataPartition) emptyList() else files.filter {
            !it.first.equals("sources/boot.wim", true) &&
                listOf("sources/", "boot/", "efi/", "support/").any { d -> it.first.startsWith(d, true) }
        }
        if (bootFiles.any { it.second.size > FAT_MAX })
            throw BootrixException("A boot file is over 4 GB and cannot go on FAT32")

        val bootSize = bootFiles.sumOf { it.second.size }
        val total = bootSize + dataFiles.sumOf { it.second.size }
        val firstBytes = if (needsDataPartition) maxOf(bootSize + bootSize / 8 + (200L shl 20), 1L shl 30) else 0L
        if (maxOf(firstBytes, bootSize) + (total - bootSize) + (128L shl 20) > dev.blockCount * dev.blockSize)
            throw BootrixException("The drive is too small for this ISO")

        DriveCheck.run(dev, progress)
        val bios = o.scheme == PartitionScheme.MBR
        if (needsDataPartition) progress.log("A file is over 4 GB: using FAT32 boot + exFAT data partitions")
        val specs = if (needsDataPartition) listOf(firstBytes to FileSystemType.FAT32, 0L to FileSystemType.EXFAT)
        else listOf(0L to FileSystemType.FAT32)
        val parts = Partitioner.createLayout(dev, o.scheme, specs, bios, if (bios) BootCode.mbr else null)
        val volume = FatVolume(
            dev, parts[0].startLba, parts[0].sectors, true, o.label, if (bios) BootCode.fat32 else null
        )
        fun onDataPartition(dir: String) =
            listOf("sources", "boot", "efi", "support").any { dir.equals(it, true) || dir.startsWith("$it/", true) }
        folders.filter { !needsDataPartition || !it.startsWith("sources/", true) }.forEach { volume.mkdirs(it) }

        val written = ArrayList<WrittenFile>()
        var done = 0L
        val onBytes: (Int) -> Unit = { n ->
            done += n
            progress.update("Copying", done, total)
        }
        for ((path, src) in bootFiles) {
            progress.log(path)
            volume.addFile(path, src, progress, onBytes)?.let { written.add(it) }
        }
        volume.finish()

        if (needsDataPartition) {
            val data = ExFatVolume(dev, parts[1], "BOOTRIXDATA")
            folders.filter { onDataPartition(it) }.forEach { data.mkdirs(it) }
            for ((path, src) in dataFiles) {
                progress.log(path)
                data.addFile(path, src, progress, onBytes)?.let { written.add(it) }
            }
            progress.update("Finishing", total, total)
            data.finish()
        }

        if (!o.verify) return
        val buf = ByteArray(1 shl 20)
        val bytes = written.sumOf { it.size }
        var checked = 0L
        for (file in written) {
            if (progress.skipVerify()) break
            file.verify(dev, buf, progress) { n ->
                checked += n
                progress.update("Verifying", checked, bytes)
            }
        }
        progress.log(if (progress.skipVerify()) "Verification skipped" else "Verification passed (${written.size} files)")
    }
}
