package com.yawstar.bootrix.core

import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/**
 * Writes an empty NTFS 3.1 volume: 512-byte sectors, 4 KiB clusters, 1 KiB file
 * records. Written from the published on-disk layout; the result is checked in
 * the host tests with the ntfs-3g tools.
 */
class NtfsFormatter(private val dev: BlockDevice, private val part: Partition, label: String) {
    private val label = label.take(32)
    private val sectors = part.sectors - 1 // the last one holds the backup boot sector
    private val clusters = sectors / 8
    private val now = (System.currentTimeMillis() + 11_644_473_600_000L) * 10_000

    private class Run(val lcn: Long, val count: Long)

    // Where everything goes.
    private val mftBitmapRun = Run(2, 1)
    private val mftRun = Run(4, 7)
    private val mirrorRun = Run(clusters / 2, 1)
    private val logRun = Run(mirrorRun.lcn + 1, (clusters / 200).coerceIn(512L, 16384L))
    private val attrDefRun = Run(mftRun.lcn + mftRun.count, 1)
    private val rootIndexRun = Run(attrDefRun.lcn + 1, 1)
    private val bitmapBytes = alignUp((clusters + 7) / 8, 8)
    private val bitmapRun = Run(rootIndexRun.lcn + 1, (bitmapBytes + 4095) / 4096)
    private val upcaseRun = Run(bitmapRun.lcn + bitmapRun.count, 32)
    private val sdsRun = Run(upcaseRun.lcn + upcaseRun.count, 65)
    private val bootRun = Run(0, 2)

    private val records = arrayOfNulls<ByteArray>(RECORDS)

    fun finish() {
        // Room for the tables in front of the middle of the volume, and for the log behind it.
        if (dev.blockSize != 512 || clusters < 8192 || sdsRun.lcn + sdsRun.count >= mirrorRun.lcn)
            throw BootrixException("This partition is too small or too large for NTFS")
        if (clusters > 0xFFFFFFFFL) throw BootrixException("Partitions over 16 TB are not supported")

        val upcase = upcaseTable()
        val (sds, sdsIndexes) = secure()
        buildRecords(sds.size, sdsIndexes)

        // The old boot sectors go first, so that a half written volume is not mounted.
        dev.zero(part.startLba, 16)

        val mft = ByteArray((mftRun.count * 4096).toInt())
        records.forEachIndexed { i, r -> r!!.copyInto(mft, i * 1024) }
        write(mftRun, mft)
        write(mirrorRun, mft.copyOf(4096))
        write(mftBitmapRun, byteArrayOf(-1, -1, 0, 7, 0, 0, 0, 0))
        write(logRun, ByteArray(1 shl 20) { -1 }, logRun.count * 4096)
        write(attrDefRun, attrDef())
        write(rootIndexRun, rootIndexBlock())
        write(bitmapRun, volumeBitmap())
        write(upcaseRun, upcase)
        write(sdsRun, ByteArray((sdsRun.count * 4096).toInt()).also { sds.copyInto(it) })

        val boot = bootSector()
        dev.writeSector(part.startLba + part.sectors - 1, boot)
        write(bootRun, boot.copyOf(8192))
    }

    private fun write(run: Run, data: ByteArray) =
        dev.writeSector(part.startLba + run.lcn * 8, data.copyOf((run.count * 4096).toInt()))

    /** Fills [length] bytes by repeating [chunk], for the large log file. */
    private fun write(run: Run, chunk: ByteArray, length: Long) {
        var at = 0L
        while (at < length) {
            val n = minOf(length - at, chunk.size.toLong()).toInt()
            dev.write(part.startLba + run.lcn * 8 + at / 512, chunk, 0, n / 512)
            at += n
        }
    }

    private fun bootSector(): ByteArray {
        val b = ByteArray(512)
        b.put8(0, 0xEB); b.put8(1, 0x52); b.put8(2, 0x90)
        b.putAscii(3, "NTFS    ")
        b.put16(11, 512)
        b.put8(13, 8)
        b.put8(21, 0xF8)
        b.put16(24, 63)
        b.put16(26, 255)
        b.put32(28, part.startLba and 0xFFFFFFFFL)
        b.put32(36, 0x00800080)
        b.put64(40, sectors)
        b.put64(48, mftRun.lcn)
        b.put64(56, mirrorRun.lcn)
        b.put8(64, 0xF6) // 2^10 bytes per file record
        b.put8(68, 1)    // clusters per index block
        b.put64(72, SecureRandom().nextLong())
        // Not a system volume: hand over to the next boot device.
        byteArrayOf(0xCD.toByte(), 0x18, 0xF4.toByte(), 0xEB.toByte(), 0xFD.toByte()).copyInto(b, 84)
        b.put16(510, 0xAA55)
        return b
    }

    // ---- structures ----

    private fun bytes(size: Int, fill: ByteArray.() -> Unit) = ByteArray(size).apply(fill)
    private fun utf16(s: String) = s.toByteArray(Charsets.UTF_16LE)
    private fun align8(n: Int) = (n + 7) and 7.inv()
    private fun ref(record: Int) = record.toLong() or (seq(record).toLong() shl 48)
    private fun seq(record: Int) = if (record == 0 || record >= 24) 1 else record

    private class Attribute(val type: Int, val name: String, val body: ByteArray)

    private fun resident(type: Int, value: ByteArray, name: String = "", indexed: Boolean = false): Attribute {
        val valueAt = align8(24 + name.length * 2)
        val a = bytes(align8(valueAt + value.size)) {
            put32(0, type.toLong())
            put32(4, size.toLong())
            put8(9, name.length)
            put16(10, 24)
            put32(16, value.size.toLong())
            put16(20, valueAt)
            put8(22, if (indexed) 1 else 0)
        }
        utf16(name).copyInto(a, 24)
        value.copyInto(a, valueAt)
        return Attribute(type, name, a)
    }

    private fun mappingPairs(run: Run, sparse: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        fun signed(v: Long): ByteArray {
            var n = 1
            while (n < 8 && v !in -(1L shl (8 * n - 1)) until (1L shl (8 * n - 1))) n++
            return ByteArray(n) { (v shr (8 * it)).toByte() }
        }
        val length = signed(run.count)
        val start = if (sparse) ByteArray(0) else signed(run.lcn)
        out.write(length.size or (start.size shl 4))
        out.write(length)
        out.write(start)
        out.write(0)
        return out.toByteArray()
    }

    private fun nonResident(
        type: Int, run: Run, dataSize: Long, name: String = "",
        initialized: Long = dataSize, sparse: Boolean = false
    ): Attribute {
        val pairsAt = align8(64 + name.length * 2)
        val pairs = mappingPairs(run, sparse)
        val a = bytes(align8(pairsAt + pairs.size)) {
            put32(0, type.toLong())
            put32(4, size.toLong())
            put8(8, 1)
            put8(9, name.length)
            put16(10, 64)
            put64(24, run.count - 1)
            put16(32, pairsAt)
            put64(40, run.count * 4096)
            put64(48, dataSize)
            put64(56, initialized)
        }
        utf16(name).copyInto(a, 64)
        pairs.copyInto(a, pairsAt)
        return Attribute(type, name, a)
    }

    /** [securityId] 0 gives the short form, for files that carry their own descriptor. */
    private fun standardInfo(flags: Long, securityId: Int = 0) = resident(0x10, bytes(if (securityId == 0) 48 else 72) {
        for (i in 0 until 4) put64(i * 8, now)
        put32(32, flags)
        if (securityId != 0) put32(52, securityId.toLong())
    })

    private fun fileName(name: String, parent: Int, allocated: Long, size: Long, flags: Long) =
        bytes(66 + name.length * 2) {
            put64(0, ref(parent))
            for (i in 1..4) put64(i * 8, now)
            put64(40, allocated)
            put64(48, size)
            put32(56, flags)
            put8(64, name.length)
            put8(65, 3) // Win32 and DOS name
            utf16(name).copyInto(this, 66)
        }

    private fun record(number: Int, flags: Int, links: Int, attributes: List<Attribute>) {
        val r = ByteArray(1024)
        r.putAscii(0, "FILE")
        r.put16(4, 48)
        r.put16(6, 3)
        r.put16(16, seq(number))
        r.put16(18, links)
        r.put16(20, 56)
        r.put16(22, flags)
        r.put32(28, 1024)
        r.put16(40, attributes.size)
        r.put32(44, number.toLong())
        var at = 56
        attributes.sortedWith(compareBy<Attribute> { it.type }.thenBy { it.name.uppercase() })
            .forEachIndexed { id, a ->
                a.body.copyInto(r, at)
                r.put16(at + 14, id)
                at += a.body.size
            }
        r.put32(at, 0xFFFFFFFFL)
        r.put32(24, at + 8L)
        protect(r, 48)
        records[number] = r
    }

    /** Multi-sector protection: the last two bytes of each sector move into a list. */
    private fun protect(b: ByteArray, usaAt: Int) {
        b.put16(usaAt, 1)
        for (i in 1..b.size / 512) {
            val end = i * 512 - 2
            b[usaAt + i * 2] = b[end]
            b[usaAt + i * 2 + 1] = b[end + 1]
            b.put16(end, 1)
        }
    }

    // ---- security ----

    private fun sid(vararg parts: Long) = bytes(8 + (parts.size - 1) * 4) {
        put8(0, 1)
        put8(1, parts.size - 1)
        put8(7, parts[0].toInt())
        for (i in 1 until parts.size) put32(8 + (i - 1) * 4, parts[i])
    }

    private val system = sid(5, 18)
    private val admins = sid(5, 32, 544)
    private val everyone = sid(1, 0)

    private fun descriptor(owner: ByteArray, group: ByteArray, access: Long, flags: Int, vararg who: ByteArray): ByteArray {
        val aces = who.map { s ->
            bytes(8 + s.size) {
                put8(1, flags)
                put16(2, size)
                put32(4, access)
                s.copyInto(this, 8)
            }
        }
        val acl = bytes(8 + aces.sumOf { it.size }) {
            put8(0, 2)
            put16(2, size)
            put16(4, aces.size)
            var at = 8
            aces.forEach { it.copyInto(this, at); at += it.size }
        }
        val ownerAt = 20 + acl.size
        return bytes(ownerAt + owner.size + group.size) {
            put8(0, 1)
            put16(2, 0x8004) // self relative, has a discretionary list
            put32(4, ownerAt.toLong())
            put32(8, (ownerAt + owner.size).toLong())
            put32(16, 20)
            acl.copyInto(this, 20)
            owner.copyInto(this, ownerAt)
            group.copyInto(this, ownerAt + owner.size)
        }
    }

    private fun ownDescriptor(access: Long) =
        resident(0x50, descriptor(system, admins, access, 0, system, admins))

    /** The shared descriptor stream of $Secure and its two indexes. */
    private fun secure(): Pair<ByteArray, List<Attribute>> {
        class Stored(val hash: Long, val id: Int, val header: ByteArray)

        val stream = ByteArray(0x40000 + 0x200)
        var at = 0
        var end = 0
        val stored = listOf(0x120089L, 0x12019FL).mapIndexed { i, access ->
            val sd = descriptor(admins, admins, access, 0, system, admins)
            var hash = 0
            for (w in 0 until sd.size / 4) hash = sd.le32(w * 4).toInt() + Integer.rotateLeft(hash, 3)
            val id = 0x100 + i
            val header = bytes(20) {
                put32(0, hash.toLong() and 0xFFFFFFFFL)
                put32(4, id.toLong())
                put64(8, at.toLong())
                put32(16, 20L + sd.size)
            }
            // Each entry is kept twice, 256 KiB apart.
            for (base in intArrayOf(0, 0x40000)) {
                header.copyInto(stream, base + at)
                sd.copyInto(stream, base + at + 20)
            }
            end = 0x40000 + at + 20 + sd.size
            at += (20 + sd.size + 15) and 15.inv()
            Stored(hash.toLong() and 0xFFFFFFFFL, id, header)
        }
        val sii = stored.map { s -> viewEntry(bytes(4) { put32(0, s.id.toLong()) }, s.header) }
        val sdh = stored.sortedWith(compareBy<Stored> { it.hash }.thenBy { it.id }).map { s ->
            val key = bytes(8) { put32(0, s.hash); put32(4, s.id.toLong()) }
            viewEntry(key, s.header, utf16("II"))
        }
        return stream.copyOf(end) to listOf(
            indexRoot("\$SDH", 0, 0x12, sdh), indexRoot("\$SII", 0, 0x10, sii)
        )
    }

    // ---- indexes ----

    private fun viewEntry(key: ByteArray, data: ByteArray, tail: ByteArray = ByteArray(0)): ByteArray {
        val dataAt = 16 + key.size
        return bytes(align8(dataAt + data.size + tail.size)) {
            put16(0, dataAt)
            put16(2, data.size)
            put16(8, size)
            put16(10, key.size)
            key.copyInto(this, 16)
            data.copyInto(this, dataAt)
            tail.copyInto(this, dataAt + data.size)
        }
    }

    private fun nameEntry(record: Int, key: ByteArray) = bytes(align8(16 + key.size)) {
        put64(0, ref(record))
        put16(8, size)
        put16(10, key.size)
        key.copyInto(this, 16)
    }

    private fun indexRoot(name: String, keyType: Int, collation: Int, entries: List<ByteArray>, hasBlocks: Boolean = false): Attribute {
        val last = bytes(if (hasBlocks) 24 else 16) {
            put16(8, size)
            put16(12, if (hasBlocks) 3 else 2)
        }
        val length = entries.sumOf { it.size } + last.size
        val value = bytes(32 + length) {
            put32(0, keyType.toLong())
            put32(4, collation.toLong())
            put32(8, 4096)
            put8(12, 1)
            put32(16, 16)
            put32(20, 16L + length)
            put32(24, 16L + length)
            put8(28, if (hasBlocks) 1 else 0)
            var at = 32
            (entries + listOf(last)).forEach { it.copyInto(this, at); at += it.size }
        }
        return resident(0x90, value, name)
    }

    // ---- the files ----

    private class SystemFile(
        val record: Int, val name: String, val allocated: Long, val size: Long, val flags: Long = HIDDEN_SYSTEM
    )

    private val rootFiles = mutableListOf<SystemFile>()

    private fun named(record: Int, name: String, allocated: Long, size: Long, parent: Int = 5, flags: Long = HIDDEN_SYSTEM): Attribute {
        if (parent == 5) rootFiles.add(SystemFile(record, name, allocated, size, flags))
        return resident(0x30, fileName(name, parent, allocated, size, flags), indexed = true)
    }

    private fun buildRecords(sdsSize: Int, sdsIndexes: List<Attribute>) {
        val data = 0x80
        fun whole(run: Run) = run.count * 4096

        record(0, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM, 0x100),
            named(0, "\$MFT", whole(mftRun), RECORDS * 1024L),
            nonResident(data, mftRun, RECORDS * 1024L),
            nonResident(0xB0, mftBitmapRun, 8)
        ))
        record(1, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM, 0x100),
            named(1, "\$MFTMirr", 4096, 4096),
            nonResident(data, mirrorRun, 4096)
        ))
        record(2, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM, 0x100),
            named(2, "\$LogFile", whole(logRun), whole(logRun)),
            nonResident(data, logRun, whole(logRun))
        ))
        record(3, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM),
            named(3, "\$Volume", 0, 0),
            ownDescriptor(0x12019F),
            resident(0x60, utf16(label)),
            resident(0x70, bytes(12) { put8(8, 3); put8(9, 1) }),
            resident(data, ByteArray(0))
        ))
        record(4, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM),
            named(4, "\$AttrDef", 4096, 2560),
            ownDescriptor(0x120089),
            nonResident(data, attrDefRun, 2560)
        ))
        record(6, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM, 0x100),
            named(6, "\$Bitmap", whole(bitmapRun), bitmapBytes),
            nonResident(data, bitmapRun, bitmapBytes)
        ))
        record(7, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM),
            named(7, "\$Boot", 8192, 8192),
            ownDescriptor(0x120089),
            nonResident(data, bootRun, 8192)
        ))
        record(8, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM, 0x100),
            named(8, "\$BadClus", 0, 0),
            resident(data, ByteArray(0)),
            // One hole as large as the volume: no cluster is marked bad.
            nonResident(data, Run(0, clusters), clusters * 4096, "\$Bad", initialized = 0, sparse = true)
        ))
        record(9, 9, 1, listOf(
            standardInfo(HIDDEN_SYSTEM or VIEW_INDEX, 0x101),
            named(9, "\$Secure", 0, 0, flags = HIDDEN_SYSTEM or VIEW_INDEX),
            nonResident(data, sdsRun, sdsSize.toLong(), "\$SDS")
        ) + sdsIndexes)
        record(10, 1, 1, listOf(
            standardInfo(HIDDEN_SYSTEM, 0x100),
            named(10, "\$UpCase", whole(upcaseRun), 131072),
            nonResident(data, upcaseRun, 131072),
            resident(data, upcaseInfo(), "\$Info")
        ))

        val extended = listOf(24 to "\$Quota", 25 to "\$ObjId", 26 to "\$Reparse")
        val extendFlags = HIDDEN_SYSTEM or ARCHIVE or VIEW_INDEX
        record(11, 3, 1, listOf(
            standardInfo(HIDDEN_SYSTEM, 0x101),
            named(11, "\$Extend", 0, 0, flags = HIDDEN_SYSTEM or DIRECTORY),
            indexRoot("\$I30", 0x30, 1, extended.sortedBy { it.second.uppercase() }.map { (n, name) ->
                nameEntry(n, fileName(name, 11, 0, 0, extendFlags))
            })
        ))
        for (i in 12..15) record(i, 1, 0, listOf(
            standardInfo(HIDDEN_SYSTEM), ownDescriptor(0x12019F), resident(data, ByteArray(0))
        ))
        for (i in 16..23) record(i, 0, 0, listOf(standardInfo(HIDDEN_SYSTEM)))

        fun extend(number: Int, name: String, indexes: List<Attribute>) = record(number, 0x0D, 1, listOf(
            standardInfo(extendFlags, 0x101),
            resident(0x30, fileName(name, 11, 0, 0, extendFlags), indexed = true)
        ) + indexes)

        fun quota(version: Int, ownerSid: ByteArray) = bytes(48 + ownerSid.size) {
            put32(0, version.toLong())
            put32(4, 1) // default limits
            put64(16, now)
            put64(24, -1L)
            put64(32, -1L)
            ownerSid.copyInto(this, 48)
        }
        fun id(v: Int) = bytes(4) { put32(0, v.toLong()) }
        extend(24, "\$Quota", listOf(
            indexRoot("\$O", 0, 0x11, listOf(viewEntry(admins, id(0x100)))),
            indexRoot("\$Q", 0, 0x10, listOf(
                viewEntry(id(1), quota(2, ByteArray(0))),
                viewEntry(id(0x100), quota(2, admins))
            ))
        ))
        extend(25, "\$ObjId", listOf(indexRoot("\$O", 0, 0x13, emptyList())))
        extend(26, "\$Reparse", listOf(indexRoot("\$R", 0, 0x13, emptyList())))

        // The root directory goes last: its index repeats the names and sizes above.
        record(5, 3, 1, listOf(
            standardInfo(HIDDEN_SYSTEM),
            resident(0x30, fileName(".", 5, 0, 0, HIDDEN_SYSTEM or DIRECTORY), indexed = true),
            // Anyone may use the drive, and new files inherit that.
            resident(0x50, descriptor(admins, system, 0x1F01FF, 0x03, everyone)),
            indexRoot("\$I30", 0x30, 1, emptyList(), hasBlocks = true),
            nonResident(0xA0, rootIndexRun, 4096, "\$I30"),
            resident(0xB0, bytes(8) { put8(0, 1) }, "\$I30")
        ))
    }

    private fun rootIndexBlock(): ByteArray {
        val names = rootFiles + SystemFile(5, ".", 0, 0, HIDDEN_SYSTEM or DIRECTORY)
        val entries = names.sortedBy { it.name.uppercase() }.map {
            nameEntry(it.record, fileName(it.name, 5, it.allocated, it.size, it.flags))
        } + bytes(16) { put16(8, 16); put16(12, 2) }
        val b = ByteArray(4096)
        b.putAscii(0, "INDX")
        b.put16(4, 40)
        b.put16(6, 9)
        b.put32(24, 40)                             // entries start, counted from here
        b.put32(28, 40L + entries.sumOf { it.size }) // used
        b.put32(32, 4096L - 24)                     // available
        var at = 64
        entries.forEach { it.copyInto(b, at); at += it.size }
        protect(b, 40)
        return b
    }

    private fun volumeBitmap(): ByteArray {
        val map = ByteArray(bitmapBytes.toInt())
        fun set(from: Long, count: Long) {
            for (c in from until from + count) {
                val i = (c / 8).toInt()
                map[i] = (map[i].toInt() or (1 shl (c % 8).toInt())).toByte()
            }
        }
        listOf(bootRun, mftBitmapRun, mftRun, mirrorRun, logRun, attrDefRun, rootIndexRun, bitmapRun, upcaseRun, sdsRun)
            .forEach { set(it.lcn, it.count) }
        set(clusters, bitmapBytes * 8 - clusters) // past the end of the volume
        return map
    }

    /**
     * The upper case table Windows expects, the same one mkntfs writes. It follows an old
     * Unicode version, so it must not be built from the phone's own case rules: chkdsk
     * reports any difference as a bad table.
     */
    private fun upcaseTable(): ByteArray {
        val table = ByteArray(131072)
        for (c in 0 until 65536) table.put16(c * 2, c)
        // Each group of four: first character, last character, step, value to add.
        for (i in UPCASE_RUNS.indices step 4) {
            for (c in UPCASE_RUNS[i]..UPCASE_RUNS[i + 1] step UPCASE_RUNS[i + 2]) {
                table.put16(c * 2, (c + UPCASE_RUNS[i + 3]) and 0xFFFF)
            }
        }
        return table
    }

    /** \$UpCase:\$Info: its own length, a CRC-64 of the table above, and no OS version. */
    private fun upcaseInfo() = bytes(32) {
        put32(0, 32)
        put64(8, 0xDADC7E776B1B690CuL.toLong())
    }

    private val UPCASE_RUNS = intArrayOf(
            0x0061, 0x007A, 1, 0xFFE0, 0x00E0, 0x00F6, 1, 0xFFE0, 0x00F8, 0x00FE, 1, 0xFFE0,
            0x00FF, 0x00FF, 1, 0x0079, 0x0101, 0x012F, 2, 0xFFFF, 0x0133, 0x0137, 2, 0xFFFF,
            0x013A, 0x0148, 2, 0xFFFF, 0x014B, 0x0177, 2, 0xFFFF, 0x017A, 0x017E, 2, 0xFFFF,
            0x0180, 0x0180, 1, 0x00C3, 0x0183, 0x0185, 2, 0xFFFF, 0x0188, 0x0188, 1, 0xFFFF,
            0x018C, 0x018C, 1, 0xFFFF, 0x0192, 0x0192, 1, 0xFFFF, 0x0195, 0x0195, 1, 0x0061,
            0x0199, 0x0199, 1, 0xFFFF, 0x019A, 0x019A, 1, 0x00A3, 0x019E, 0x019E, 1, 0x0082,
            0x01A1, 0x01A5, 2, 0xFFFF, 0x01A8, 0x01A8, 1, 0xFFFF, 0x01AD, 0x01AD, 1, 0xFFFF,
            0x01B0, 0x01B0, 1, 0xFFFF, 0x01B4, 0x01B6, 2, 0xFFFF, 0x01B9, 0x01B9, 1, 0xFFFF,
            0x01BD, 0x01BD, 1, 0xFFFF, 0x01BF, 0x01BF, 1, 0x0038, 0x01C6, 0x01C6, 1, 0xFFFE,
            0x01C9, 0x01C9, 1, 0xFFFE, 0x01CC, 0x01CC, 1, 0xFFFE, 0x01CE, 0x01DC, 2, 0xFFFF,
            0x01DD, 0x01DD, 1, 0xFFB1, 0x01DF, 0x01EF, 2, 0xFFFF, 0x01F3, 0x01F3, 1, 0xFFFE,
            0x01F5, 0x01F5, 1, 0xFFFF, 0x01F9, 0x021F, 2, 0xFFFF, 0x0223, 0x0233, 2, 0xFFFF,
            0x023C, 0x023C, 1, 0xFFFF, 0x0242, 0x0242, 1, 0xFFFF, 0x0247, 0x024F, 2, 0xFFFF,
            0x0250, 0x0250, 1, 0x2A1F, 0x0251, 0x0251, 1, 0x2A1C, 0x0253, 0x0253, 1, 0xFF2E,
            0x0254, 0x0254, 1, 0xFF32, 0x0256, 0x0257, 1, 0xFF33, 0x0259, 0x0259, 1, 0xFF36,
            0x025B, 0x025B, 1, 0xFF35, 0x0260, 0x0260, 1, 0xFF33, 0x0263, 0x0263, 1, 0xFF31,
            0x0268, 0x0268, 1, 0xFF2F, 0x0269, 0x0269, 1, 0xFF2D, 0x026B, 0x026B, 1, 0x29F7,
            0x026F, 0x026F, 1, 0xFF2D, 0x0271, 0x0271, 1, 0x29FD, 0x0272, 0x0272, 1, 0xFF2B,
            0x0275, 0x0275, 1, 0xFF2A, 0x027D, 0x027D, 1, 0x29E7, 0x0280, 0x0280, 1, 0xFF26,
            0x0283, 0x0283, 1, 0xFF26, 0x0288, 0x0288, 1, 0xFF26, 0x0289, 0x0289, 1, 0xFFBB,
            0x028A, 0x028B, 1, 0xFF27, 0x028C, 0x028C, 1, 0xFFB9, 0x0292, 0x0292, 1, 0xFF25,
            0x0371, 0x0373, 2, 0xFFFF, 0x0377, 0x0377, 1, 0xFFFF, 0x037B, 0x037D, 1, 0x0082,
            0x03AC, 0x03AC, 1, 0xFFDA, 0x03AD, 0x03AF, 1, 0xFFDB, 0x03B1, 0x03C1, 1, 0xFFE0,
            0x03C3, 0x03CB, 1, 0xFFE0, 0x03CC, 0x03CC, 1, 0xFFC0, 0x03CD, 0x03CE, 1, 0xFFC1,
            0x03D7, 0x03D7, 1, 0xFFF8, 0x03D9, 0x03EF, 2, 0xFFFF, 0x03F2, 0x03F2, 1, 0x0007,
            0x03F8, 0x03F8, 1, 0xFFFF, 0x03FB, 0x03FB, 1, 0xFFFF, 0x0430, 0x044F, 1, 0xFFE0,
            0x0450, 0x045F, 1, 0xFFB0, 0x0461, 0x0481, 2, 0xFFFF, 0x048B, 0x04BF, 2, 0xFFFF,
            0x04C2, 0x04CE, 2, 0xFFFF, 0x04CF, 0x04CF, 1, 0xFFF1, 0x04D1, 0x0523, 2, 0xFFFF,
            0x0561, 0x0586, 1, 0xFFD0, 0x1D79, 0x1D79, 1, 0x8A04, 0x1D7D, 0x1D7D, 1, 0x0EE6,
            0x1E01, 0x1E95, 2, 0xFFFF, 0x1EA1, 0x1EFF, 2, 0xFFFF, 0x1F00, 0x1F07, 1, 0x0008,
            0x1F10, 0x1F15, 1, 0x0008, 0x1F20, 0x1F27, 1, 0x0008, 0x1F30, 0x1F37, 1, 0x0008,
            0x1F40, 0x1F45, 1, 0x0008, 0x1F51, 0x1F57, 2, 0x0008, 0x1F60, 0x1F67, 1, 0x0008,
            0x1F70, 0x1F71, 1, 0x004A, 0x1F72, 0x1F75, 1, 0x0056, 0x1F76, 0x1F77, 1, 0x0064,
            0x1F78, 0x1F79, 1, 0x0080, 0x1F7A, 0x1F7B, 1, 0x0070, 0x1F7C, 0x1F7D, 1, 0x007E,
            0x1F80, 0x1F87, 1, 0x0008, 0x1F90, 0x1F97, 1, 0x0008, 0x1FA0, 0x1FA7, 1, 0x0008,
            0x1FB0, 0x1FB1, 1, 0x0008, 0x1FB3, 0x1FB3, 1, 0x0009, 0x1FC3, 0x1FC3, 1, 0x0009,
            0x1FD0, 0x1FD1, 1, 0x0008, 0x1FE0, 0x1FE1, 1, 0x0008, 0x1FE5, 0x1FE5, 1, 0x0007,
            0x1FF3, 0x1FF3, 1, 0x0009, 0x214E, 0x214E, 1, 0xFFE4, 0x2170, 0x217F, 1, 0xFFF0,
            0x2184, 0x2184, 1, 0xFFFF, 0x24D0, 0x24E9, 1, 0xFFE6, 0x2C30, 0x2C5E, 1, 0xFFD0,
            0x2C61, 0x2C61, 1, 0xFFFF, 0x2C65, 0x2C65, 1, 0xD5D5, 0x2C66, 0x2C66, 1, 0xD5D8,
            0x2C68, 0x2C6C, 2, 0xFFFF, 0x2C73, 0x2C73, 1, 0xFFFF, 0x2C76, 0x2C76, 1, 0xFFFF,
            0x2C81, 0x2CE3, 2, 0xFFFF, 0x2D00, 0x2D25, 1, 0xE3A0, 0xA641, 0xA65F, 2, 0xFFFF,
            0xA663, 0xA66D, 2, 0xFFFF, 0xA681, 0xA697, 2, 0xFFFF, 0xA723, 0xA72F, 2, 0xFFFF,
            0xA733, 0xA76F, 2, 0xFFFF, 0xA77A, 0xA77C, 2, 0xFFFF, 0xA77F, 0xA787, 2, 0xFFFF,
            0xA78C, 0xA78C, 1, 0xFFFF, 0xFF41, 0xFF5A, 1, 0xFFE0
    )

    private fun attrDef(): ByteArray {
        class Def(val name: String, val type: Int, val flags: Int, val min: Long, val max: Long)
        val defs = listOf(
            Def("\$STANDARD_INFORMATION", 0x10, 0x40, 48, 72),
            Def("\$ATTRIBUTE_LIST", 0x20, 0x80, 0, -1),
            Def("\$FILE_NAME", 0x30, 0x42, 68, 578),
            Def("\$OBJECT_ID", 0x40, 0x40, 0, 256),
            Def("\$SECURITY_DESCRIPTOR", 0x50, 0x80, 0, -1),
            Def("\$VOLUME_NAME", 0x60, 0x40, 2, 256),
            Def("\$VOLUME_INFORMATION", 0x70, 0x40, 12, 12),
            Def("\$DATA", 0x80, 0, 0, -1),
            Def("\$INDEX_ROOT", 0x90, 0x40, 0, -1),
            Def("\$INDEX_ALLOCATION", 0xA0, 0x80, 0, -1),
            Def("\$BITMAP", 0xB0, 0x80, 0, -1),
            Def("\$REPARSE_POINT", 0xC0, 0x80, 0, 16384),
            Def("\$EA_INFORMATION", 0xD0, 0x40, 8, 8),
            Def("\$EA", 0xE0, 0, 0, 65536),
            Def("\$LOGGED_UTILITY_STREAM", 0x100, 0x80, 0, 65536)
        )
        val out = ByteArray(2560)
        defs.forEachIndexed { i, d ->
            val at = i * 160
            utf16(d.name).copyInto(out, at)
            out.put32(at + 128, d.type.toLong())
            out.put32(at + 140, d.flags.toLong())
            out.put64(at + 144, d.min)
            out.put64(at + 152, d.max)
        }
        return out
    }

    private companion object {
        const val RECORDS = 27
        const val HIDDEN_SYSTEM = 0x06L
        const val ARCHIVE = 0x20L
        const val DIRECTORY = 0x10000000L
        const val VIEW_INDEX = 0x20000000L
    }
}
