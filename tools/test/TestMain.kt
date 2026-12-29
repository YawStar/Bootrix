import java.io.File
import com.yawstar.bootrix.core.*
import java.io.RandomAccessFile

class FileDev(path: String) : BlockDevice {
    private val f = RandomAccessFile(path, "rw")
    override val blockSize = 512
    override val blockCount = f.length() / 512
    override fun read(lba: Long, buf: ByteArray, offset: Int, blocks: Int) { f.seek(lba * 512); f.readFully(buf, offset, blocks * 512) }
    override fun write(lba: Long, buf: ByteArray, offset: Int, blocks: Int) {
        require(lba >= 0 && lba + blocks <= blockCount) { "write out of range $lba+$blocks" }
        f.seek(lba * 512); f.write(buf, offset, blocks * 512)
    }
    override fun flush() {}
}
class FileSrc(path: String) : RandomSource {
    private val f = RandomAccessFile(path, "r")
    override val size = f.length()
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) { f.seek(pos); f.readFully(buf, off, len) }
}
object Skip : Progress by Quiet {
    override fun skipVerify() = true
}
object Quiet : Progress {
    override fun update(stage: String, done: Long, total: Long) {}
    override fun log(message: String) { if (!message.contains('/')) println("  log: $message") }
    override fun isCancelled() = false
}

/** A misbehaving drive. */
class Faulty(private val real: BlockDevice, private val mode: String) : BlockDevice by real {
    private var written = 0L
    override fun write(lba: Long, buf: ByteArray, offset: Int, blocks: Int) {
        written += blocks
        when {
            mode == "protected" -> throw BootrixException("locked", ErrorKind.WRITE_PROTECTED)
            mode == "removed" && written > 4000 -> throw BootrixException("gone", ErrorKind.REMOVED)
            // fake capacity: everything past 64 MiB is silently thrown away
            mode == "fake" && lba >= 131072 -> return
            // silently damages one large data write
            mode == "corrupt" && blocks > 1000 && written > 4000 -> {
                val copy = buf.copyOfRange(offset, offset + blocks * 512); copy[0] = (copy[0] + 1).toByte()
                real.write(lba, copy, 0, blocks)
            }
            else -> real.write(lba, buf, offset, blocks)
        }
    }
}

/** A drive with bad areas that make it error or stop answering. */
class BadSectors(private val real: BlockDevice) : BlockDevice by real {
    var recovered = 0
    override fun read(lba: Long, buf: ByteArray, offset: Int, blocks: Int) {
        if (lba == 4096L) throw BootrixException("medium error", ErrorKind.MEDIA)
        if (lba == 20480L) throw BootrixException("no status", ErrorKind.NOT_RESPONDING)
        real.read(lba, buf, offset, blocks)
    }
    override fun recover() { recovered++ }
}

fun main(a: Array<String>) {
    if (a[0] == "wimfile") {
        // wimfile <wim> <path> <out>
        RandomAccessFile(a[1], "r").use { f ->
            val src = object : RandomSource {
                override val size = f.length()
                override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) { f.seek(pos); f.readFully(buf, off, len) }
            }
            val data = WimReader(src).file(a[2]) ?: error("not found")
            File(a[3]).writeBytes(data)
        }
        return
    }
    if (a[0] == "sum") {
        val bytes = File(a[1]).readBytes()
        val h = Checksums.compute(BytesSource(bytes)) { true }!!
        check(Checksums.match(h, "  " + h.getValue("SHA-256").uppercase() + "  x.iso") == "SHA-256")
        check(Checksums.match(h, "abc") == null)
        println(h.getValue("SHA-256") + " " + h.getValue("SHA-1") + " " + h.getValue("MD5"))
        return
    }

    when (a[0]) {
        "backup" -> {
            // backup <archive> <dir>
            val archive = java.io.File(a[1])
            val zip = java.io.File(a[2], "b.zip")
            zip.outputStream().use {
                Backup.write(it, mapOf("theme" to "3", "vtoyVersion" to Ventoy.VERSION, "vtoySha" to "0".repeat(64)), archive)
            }
            val values = zip.inputStream().use { Backup.manifest(it) }
            val release = Backup.release(values)!!
            // The checksum for the built-in version never comes from the file.
            println("${values["theme"]} ${release.sha256 == Ventoy.SHA256}")
            zip.inputStream().use { input ->
                println(Backup.entry(input, Ventoy.fileName(release.version)) {
                    println(Ventoy.import(it, java.io.File(a[2]), listOf(release), Quiet).version)
                })
            }
            println(java.io.File(a[2], Ventoy.fileName(release.version)).readBytes().contentEquals(archive.readBytes()))
            println(Backup.release(mapOf("vtoyVersion" to "../../x", "vtoySha" to "0".repeat(64))))
            try { "junk".byteInputStream().use { Backup.manifest(it) }; println("accepted") }
            catch (e: BootrixException) { println("refused") }
        }
        "queue" -> {
            // queue <exFAT image> <first> <skipped half way> <added meanwhile> <skipped while checked> <skipped while waiting>
            class Item(val file: java.io.File) : QueueItem(file.name, file.length())
            class Source(f: java.io.File) : RandomSource, java.io.Closeable {
                private val raf = java.io.RandomAccessFile(f, "r")
                override val size = raf.length()
                override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) { raf.seek(pos); raf.readFully(buf, off, len) }
                override fun close() = raf.close()
            }
            val items = a.drop(2).map { Item(java.io.File(it)) }
            val (first, half, late, checked, never) = items
            val queue = CopyQueue(listOf(first, half, checked, never))
            queue.skip(never)
            var current: Item? = null
            var added = false
            val progress = object : Progress {
                override fun update(stage: String, done: Long, total: Long) {
                    val c = current ?: return
                    if (c === first && !added) { added = true; check(queue.add(listOf(late))) }
                    if (c === half && stage == "Copying" && done > total / 2) queue.skip(half)
                    if (c === checked && stage == "Verifying") queue.skip(checked)
                }
                override fun log(message: String) = println(message)
                override fun isCancelled() = false
            }
            val dev = FileDev(a[1])
            val volume = ExFatEditor(dev, Partition(0, java.io.File(a[1]).length() / 512))
            queue.copy(volume, dev, true, progress, { Source(it.file) }) { current = it }
            check(!queue.add(listOf(first))) { "a finished queue must refuse files" }
            queue.items.forEach { println("${it.name} ${it.state} unchecked=${it.unchecked}") }
        }
        "exadd" -> {
            // exadd <exFAT image> <cancel after bytes, or 0> <file>...
            val dev = AsyncBlockDevice(FileDev(a[1]))
            var copied = 0L
            val stop = a[2].toLong()
            val progress = object : Progress by Quiet {
                override fun isCancelled() = stop > 0 && copied >= stop
            }
            try {
                val volume = ExFatEditor(dev, Partition(0, dev.blockCount))
                val added = a.drop(3).map { path ->
                    volume.add(java.io.File(path).name, FileSrc(path), progress) { copied += it }
                }
                added.forEach { it.verify(dev, Quiet) {} }
                dev.flush()
                println("added ${added.size}")
            } catch (e: CancelledException) {
                println("cancelled")
            } catch (e: BootrixException) {
                println(e.message)
            } finally {
                dev.close()
            }
        }
        "exdelete" -> {
            // exdelete <exFAT image> <name>
            val dev = FileDev(a[1])
            try {
                ExFatEditor(dev, Partition(0, dev.blockCount)).delete(a[2])
                dev.flush()
                println("deleted")
            } catch (e: BootrixException) {
                println(e.message)
            }
        }
        "exhash" -> {
            // exhash <exFAT image> <name>: the SHA-256 of the file as it lies on the volume
            val volume = ExFatEditor(FileDev(a[1]), Partition(0, java.io.File(a[1]).length() / 512))
            println(Checksums.compute(volume.open(a[2])) { true }!!.getValue("SHA-256"))
        }
        "theme" -> {
            // theme <disk image> <id|default> <res/raw folder>: prints the theme before and after
            val dev = FileDev(a[1])
            val parts = ArrayList<Pair<Long, Long>>()
            DriveDetails.describe(dev, parts)
            val volume = ExFatEditor(dev, Partition(parts[0].first, parts[0].second))
            val theme = VentoyTheme.ALL.firstOrNull { it.id == a[2] }
            val before = VentoyTheme.current(volume)
            VentoyTheme.apply(volume, theme, theme?.let { java.io.File(a[3], "theme_${it.id}_bg.png").readBytes() },
                theme?.let { java.io.File(a[3], "theme_${it.id}_select.png").readBytes() })
            println("[$before] -> [${VentoyTheme.current(volume)}]")
        }
        "ventoybg" -> {
            // ventoybg <disk image> <out file>: the background of Ventoy's own menu
            val dev = FileDev(a[1])
            val parts = ArrayList<Pair<Long, Long>>()
            DriveDetails.describe(dev, parts)
            java.io.File(a[2]).writeBytes(DriveDetails.ventoyBackground(dev, parts)!!)
        }
        "menu" -> {
            // menu <disk image> <key=value...>: writes boot menu settings and prints them
            val dev = FileDev(a[1])
            val parts = ArrayList<Pair<Long, Long>>()
            DriveDetails.describe(dev, parts)
            val volume = ExFatEditor(dev, Partition(parts[0].first, parts[0].second))
            var s = BootMenu.read(volume)
            var password: String? = null
            val images = volume.entries.filter { !it.isDir && it.name.endsWith(".iso") }.map { "/" + it.name }
            for (arg in a.drop(2)) {
                val (k, v) = arg.split('=', limit = 2)
                s = when (k) {
                    "language" -> s.copy(language = v)
                    "keyboard" -> s.copy(keyboard = v)
                    "resolution" -> s.copy(resolution = v)
                    "autoboot" -> s.copy(autoBoot = v.toInt())
                    "image" -> s.copy(autoImage = v)
                    "tree" -> s.copy(treeView = v == "1")
                    "skip" -> s.copy(skipModeMenu = v == "1")
                    "dot" -> s.copy(hideDotFiles = v == "1")
                    "case" -> s.copy(caseSensitive = v == "1")
                    "text" -> s.copy(textMode = v == "1")
                    "hide" -> s.copy(hidden = v.split(',').filter { it.isNotEmpty() }.toSet())
                    "name" -> s.copy(names = if (v.isEmpty()) emptyMap() else mapOf(v.substringBefore(':') to v.substringAfter(':')))
                    "tip" -> s.copy(tips = if (v.isEmpty()) emptyMap() else mapOf(v.substringBefore(':') to v.substringAfter(':')))
                    "password" -> { password = v.ifEmpty { null }; s.copy(hasPassword = v.isNotEmpty()) }
                    else -> error(k)
                }
            }
            if (a.size > 2) BootMenu.write(volume, s, images, password)
            println(BootMenu.read(volume))
        }
        "exget" -> {
            // exget <disk image> <path on the image partition> <out file>
            val dev = FileDev(a[1])
            val parts = ArrayList<Pair<Long, Long>>()
            DriveDetails.describe(dev, parts)
            val volume = ExFatEditor(dev, Partition(parts[0].first, parts[0].second))
            java.io.File(a[3]).writeBytes(volume.read(a[2], 1 shl 20)!!)
        }
        "exput" -> {
            // exput <exFAT image> <path on the volume> <file>
            val volume = ExFatEditor(FileDev(a[1]), Partition(0, java.io.File(a[1]).length() / 512))
            volume.put(a[2], java.io.File(a[3]).readBytes())
            check(volume.read(a[2], 1 shl 26)!!.contentEquals(java.io.File(a[3]).readBytes()))
        }
        "extimage" -> {
            // extimage <out file> <size MB> <kind>: a persistence file by itself
            val kind = PersistKind.valueOf(a[3])
            val size = a[2].toLong() shl 20
            java.io.RandomAccessFile(a[1], "rw").use { f ->
                f.setLength(size)
                ExtImage.build(size, kind.label, kind.config).forEach { r ->
                    f.seek(r.offset)
                    var left = r.length
                    if (r.data != null) f.write(r.data) else while (left > 0) {
                        val n = minOf(left, 1L shl 20).toInt()
                        f.write(ByteArray(n)); left -= n
                    }
                }
            }
        }
        "update" -> {
            // update <disk image> <Ventoy archive>: replaces the boot files, keeping the data
            val files = java.io.File(a[2]).inputStream().use { Ventoy.load(it) }
            try {
                Ventoy.update(FileDev(a[1]), files, Quiet)
                println("updated")
            } catch (e: BootrixException) {
                println("refused ${e.message}")
            }
        }
        "persist" -> {
            // persist <exFAT image> <file name> <size MB> <kind> <image to pair>
            val volume = ExFatEditor(FileDev(a[1]), Partition(0, java.io.File(a[1]).length() / 512))
            val kind = PersistKind.valueOf(a[4])
            try {
                Persistence.create(volume, a[2], a[3].toLong() shl 20, kind, Quiet)
                Persistence.set(volume, a[5], "/" + a[2])
                println("made ${Persistence.labelOf(volume, a[2])} ${Persistence.read(volume)}")
            } catch (e: BootrixException) {
                println("refused ${e.message}")
            }
        }
        "unpersist" -> {
            // unpersist <exFAT image> <file name>: deletes a persistence file
            val volume = ExFatEditor(FileDev(a[1]), Partition(0, java.io.File(a[1]).length() / 512))
            Persistence.delete(volume, a[2])
            println(Persistence.read(volume))
        }
        "exlist" -> {
            val volume = ExFatEditor(FileDev(a[1]), Partition(0, java.io.File(a[1]).length() / 512))
            println("label ${volume.label} free ${volume.freeBytes}")
            volume.entries.forEach { println("${it.name}\t${it.size}") }
        }
        "summary" -> {
            val dev = FileDev(a[1])
            val parts = ArrayList<Pair<Long, Long>>()
            DriveDetails.describe(dev, parts)
            val s = DriveDetails.summary(dev, parts)!!
            println("${s.ventoy} ${s.type} ${s.label} ${s.used >= 0}")
        }
        "ventoyfile" -> {
            // ventoyfile <archive> <cache dir> <sha256.txt> <release json>
            val dir = java.io.File(a[2])
            java.io.File(dir, "ventoy-0.0.1-linux.tar.gz").writeText("old")
            val got = java.io.File(a[1]).inputStream().use { Ventoy.import(it, dir, listOf(Ventoy.TESTED), Quiet) }
            println("import ${got.version} ${dir.list()!!.sorted()}")
            try {
                "not ventoy".byteInputStream().use { Ventoy.import(it, dir, listOf(Ventoy.TESTED), Quiet) }
                println("accepted")
            } catch (e: BootrixException) { println("refused ${dir.list()!!.size}") }
            println(Ventoy.parseChecksum(java.io.File(a[3]).readText(), Ventoy.VERSION) == Ventoy.SHA256)
            println(Ventoy.parseTag(java.io.File(a[4]).readText()))
        }
        "ventoy" -> {
            // ventoy <image> <MBR|GPT> <cache dir> <url>
            val archive = Ventoy.fetch(java.io.File(a[3]), Quiet, urls = a.drop(4))
            val files = archive.inputStream().use { Ventoy.load(it) }
            Ventoy.install(FileDev(a[1]), PartitionScheme.valueOf(a[2]), files, Quiet)
        }
        "format" -> Flasher.format(FileDev(a[1]), FileSystemType.valueOf(a[2]), PartitionScheme.valueOf(a[3]), "BOOTRIX", Quiet)
        "flash" -> Flasher.flash(FileSrc(a[1]), FileDev(a[2]),
            FlashOptions(scheme = PartitionScheme.valueOf(a[3]), bypassWin11 = true), Quiet)
        "fault" -> {
            val got = try {
                Flasher.flash(FileSrc(a[1]), Faulty(FileDev(a[2]), a[3]), FlashOptions(), if (a.size > 5) Skip else Quiet); "NONE"
            } catch (e: BootrixException) { e.kind.name }
            println("fault ${a[3]} -> $got")
            if (got != a[4]) kotlin.system.exitProcess(1)
        }
        "iso" -> IsoDetails.describe(FileSrc(a[1])).forEach { println(it) }
        "drive" -> DriveDetails.describe(FileDev(a[1])).forEach { println(it) }
        "multi" -> DiskTools.format(FileDev(a[1]), PartitionScheme.valueOf(a[2]), listOf(
            PartitionSpec(500_000_000, FileSystemType.FAT16, "ONE"), PartitionSpec(1_000_000_000, FileSystemType.FAT32, "TWO"),
            PartitionSpec(0, FileSystemType.EXFAT, "THREE")), true, Quiet)
        "clean" -> DiskTools.clean(FileDev(a[1]), a[2] == "full", Quiet)
        "scan" -> DiskTools.scan(FileDev(a[1]), Quiet)
        "capacity" -> {
            val real = FileDev(a[1])
            val got = try { DiskTools.capacityTest(if (a[2] == "good") real else Faulty(real, a[2]), Quiet); "OK" }
            catch (e: BootrixException) { e.kind.name }
            println("capacity ${a[2]} -> $got")
            if (got != a[3]) kotlin.system.exitProcess(1)
        }
        "badscan" -> {
            val dev = BadSectors(FileDev(a[1]))
            val got = try { DiskTools.scan(dev, Quiet); "no error" } catch (e: BootrixException) { e.message!! }
            println("badscan -> $got, recovered ${dev.recovered}")
            if (!got.startsWith("2 bad area") || dev.recovered != 2) kotlin.system.exitProcess(1)
        }
        "split" -> WimSplitter.split(FileSrc(a[1]), a[3].toLong()).forEachIndexed { i, p ->
            java.io.File(a[2], "install${if (i == 0) "" else "${i + 1}"}.swm").outputStream().use { o ->
                val b = ByteArray(65536); var pos = 0L
                while (pos < p.size) { val n = minOf(b.size.toLong(), p.size - pos).toInt(); p.read(pos, b, 0, n); o.write(b, 0, n); pos += n }
            }
        }
    }
}
