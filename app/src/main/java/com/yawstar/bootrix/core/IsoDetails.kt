package com.yawstar.bootrix.core

/** Human readable facts about an ISO image. */
object IsoDetails {
    fun describe(iso: RandomSource): List<String> {
        val out = ArrayList<String>()
        fun sector(n: Long): ByteArray? =
            if ((n + 1) * 2048 > iso.size) null else ByteArray(2048).also { iso.read(n * 2048, it, 0, 2048) }

        out.add("Size: ${formatSize(iso.size)} (${iso.size} bytes)")
        var udf = false
        var pvd: ByteArray? = null
        var boot: ByteArray? = null
        for (i in 16L until 32L) {
            val d = sector(i) ?: break
            val id = String(d, 1, 5, Charsets.US_ASCII)
            if (id == "NSR02" || id == "NSR03") udf = true
            if (id == "CD001" && d.u8(0) == 1) pvd = d
            if (id == "CD001" && d.u8(0) == 0) boot = d
        }
        out.add("Format: " + listOfNotNull(pvd?.let { "ISO9660" }, if (udf) "UDF" else null).joinToString(" + "))

        pvd?.let { d ->
            fun field(o: Int, n: Int) = String(d, o, n, Charsets.ISO_8859_1).trim { it <= ' ' }
            fun add(name: String, value: String) { if (value.isNotEmpty()) out.add("$name: $value") }
            add("Volume label", field(40, 32))
            add("Publisher", field(318, 128))
            add("Created with", field(574, 128))
            val date = field(813, 14)
            if (date.length == 14 && date.all { it.isDigit() } && date.take(4) != "0000")
                add("Created", "${date.substring(0, 4)}-${date.substring(4, 6)}-${date.substring(6, 8)}")
        }
        out.add("Boot: " + bootModes(boot, ::sector))

        val info = Flasher.inspect(iso)
        out.add("Raw (DD) capable: " + if (info.isHybrid) "yes" else "no")

        val root = try { IsoImage.open(iso) } catch (e: BootrixException) { return out }
        var files = 0
        var folders = 0
        var largest: IsoEntry? = null
        var largestPath = ""
        fun walk(d: IsoEntry, prefix: String) {
            for (c in d.children) {
                if (files + folders > 200_000) return
                if (c.isDirectory) { folders++; walk(c, "$prefix${c.name}/") }
                else {
                    files++
                    if (c.size > (largest?.size ?: -1)) { largest = c; largestPath = prefix + c.name }
                }
            }
        }
        walk(root, "")
        out.add("Contents: $files files, $folders folders")
        largest?.let { out.add("Largest file: $largestPath (${formatSize(it.size)})") }

        root.find(".disk/info")?.let { f ->
            val b = ByteArray(minOf(f.size, 200L).toInt())
            f.read(0, b, 0, b.size)
            out.add("Distribution: " + String(b, Charsets.UTF_8).trim())
        }

        if (info.isWindows) {
            out.add("Type: Windows installer")
            val image = root.find("sources/install.wim") ?: root.find("sources/install.esd")
            if (image != null) {
                out.add("${image.name}: ${formatSize(image.size)}")
                out.addAll(editions(image))
            }
        }
        val mode = when {
            !info.isWindows -> if (info.isHybrid) "DD image copy" else "cannot be written"
            (largest?.size ?: 0) <= 0xFFFFFFFFL -> "FAT32"
            largestPath.equals("sources/install.wim", true) -> "FAT32, install.wim split"
            else -> "FAT32 boot + exFAT data"
        }
        out.add("Bootrix will use: $mode")
        out.add("Suggested drive: ${formatSize(iso.size + if (info.isWindows) 1_300_000_000L else 0L)} or larger")
        return out
    }

    /**
     * The system named inside the image, taken from the lines of [describe].
     * The file name can say anything, so it is not used. Null if nothing inside names it.
     */
    fun systemName(details: List<String>): String? {
        fun value(key: String) = details.firstOrNull { it.startsWith("$key: ") }?.substringAfter(": ")?.trim()
        value("Distribution")?.substringBefore(" - ")?.takeIf { it.isNotBlank() }?.let { return it }

        value("Windows version")?.let { v ->
            val build = v.substringAfter("build ").toIntOrNull() ?: 0
            val release = when (v.substringBefore(" build")) {
                "10.0" -> if (build >= 22000) "11" else "10"
                "6.3" -> "8.1"
                "6.2" -> "8"
                "6.1" -> "7"
                else -> return@let
            }
            val server = details.any { it.startsWith("  ") && it.contains("Server", ignoreCase = true) }
            return if (server) "Windows Server (build $build)" else "Windows $release (build $build)"
        }
        if ("Type: Windows installer" in details) return "Windows installer"
        return value("Volume label")?.replace('_', ' ')
    }

    /** Reads the El Torito boot catalogue. */
    private fun bootModes(record: ByteArray?, sector: (Long) -> ByteArray?): String {
        if (record == null || !String(record, 7, 23, Charsets.US_ASCII).startsWith("EL TORITO")) return "no boot record"
        val cat = sector(record.le32(71)) ?: return "unreadable boot record"
        val platforms = LinkedHashSet<String>()
        fun name(id: Int) = when (id) { 0 -> "BIOS"; 0xEF -> "UEFI"; else -> "other" }
        if (cat.u8(0) == 1) platforms.add(name(cat.u8(1)))
        var o = 64
        while (o + 32 <= cat.size && (cat.u8(o) == 0x90 || cat.u8(o) == 0x91)) {
            platforms.add(name(cat.u8(o + 1)))
            if (cat.u8(o) == 0x91) break
            o += 32 * (1 + cat.le16(o + 2))
        }
        return platforms.joinToString(" + ").ifEmpty { "unknown" }
    }

    /** Edition list from the XML block of a WIM/ESD file. */
    private fun editions(wim: RandomSource): List<String> {
        if (wim.size < 208) return emptyList()
        val head = ByteArray(208)
        wim.read(0, head, 0, 208)
        if (String(head, 0, 5, Charsets.US_ASCII) != "MSWIM") return emptyList()
        val size = head.le64(72) and 0x00FFFFFFFFFFFFFFL
        val at = head.le64(80)
        if (size < 4 || size > (4L shl 20) || at < 0 || at + size > wim.size) return emptyList()
        val raw = ByteArray(size.toInt())
        wim.read(at, raw, 0, raw.size)
        val xml = String(raw, Charsets.UTF_16LE)
        fun tag(s: String, t: String) = Regex("<$t>([^<]*)</$t>").find(s)?.groupValues?.get(1)
        val images = Regex("<IMAGE [^>]*>(.*?)</IMAGE>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).map { it.groupValues[1] }.toList()
        if (images.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val one = images.first()
        val arch = when (tag(one, "ARCH")) { "0" -> "x86"; "9" -> "x64"; "12" -> "ARM64"; else -> null }
        if (arch != null) out.add("Architecture: $arch")
        val build = tag(one, "BUILD")
        if (build != null) out.add("Windows version: ${tag(one, "MAJOR")}.${tag(one, "MINOR")} build $build")
        tag(one, "DEFAULT")?.let { out.add("Language: $it") }
        out.add("Editions (${images.size}):")
        images.take(32).forEachIndexed { i, x ->
            out.add("  ${i + 1}. ${tag(x, "DISPLAYNAME") ?: tag(x, "NAME") ?: "(unnamed)"}")
        }
        return out
    }
}
