package com.yawstar.bootrix.core

/** Rufus-style extraction of a Windows installer onto a FAT32 partition. */
object WindowsWriter {
    private const val FAT_MAX = 0xFFFFFFFFL

    fun write(iso: RandomSource, dev: BlockDevice, o: FlashOptions, info: IsoInfo, progress: Progress) {
        val root = IsoImage.open(iso)
        val folders = ArrayList<String>()
        val files = ArrayList<Pair<String, RandomSource>>()

        fun walk(d: IsoEntry, prefix: String) {
            for (c in d.children) {
                val path = prefix + c.name
                if (c.isDirectory) { folders.add(path); walk(c, "$path/") }
                else if (path.equals("sources/install.wim", true) && c.size > FAT_MAX) {
                    progress.log("install.wim is over 4 GB, splitting into .swm parts")
                    WimSplitter.split(c).forEachIndexed { i, part ->
                        files.add("${prefix}install${if (i == 0) "" else (i + 1).toString()}.swm" to part)
                    }
                } else {
                    if (c.size > FAT_MAX) throw BootrixException("$path is over 4 GB and cannot go on FAT32")
                    files.add(path to c)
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

        if (o.scheme == PartitionScheme.GPT && !info.hasUefi)
            throw BootrixException("This ISO has no UEFI boot file. Choose MBR (Legacy BIOS)")
        if (!info.hasUefi) progress.log("No UEFI boot file in this ISO: it will boot in Legacy BIOS mode only")

        val total = files.sumOf { it.second.size }
        if (total + (64L shl 20) > dev.blockCount * dev.blockSize)
            throw BootrixException("The drive is too small for this ISO")

        val bios = o.scheme == PartitionScheme.MBR
        val part = Partitioner.create(dev, o.scheme, FileSystemType.FAT32, bios, if (bios) BootCode.mbr else null)
        val volume = FatVolume(dev, part.startLba, part.sectors, true, o.label, if (bios) BootCode.fat32 else null)
        folders.forEach { volume.mkdirs(it) }
        var done = 0L
        for ((path, src) in files) {
            progress.log(path)
            volume.addFile(path, src, progress) { n ->
                done += n
                progress.update("Copying", done, total)
            }
        }
        progress.update("Finishing", total, total)
        volume.finish()
    }
}
