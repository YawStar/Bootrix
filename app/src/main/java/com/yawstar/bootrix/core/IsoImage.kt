package com.yawstar.bootrix.core

/** A file or folder inside an ISO image. */
class IsoEntry(
    val name: String,
    val isDirectory: Boolean,
    override val size: Long,
    private val image: RandomSource,
    /** (absolute byte offset or -1 for unrecorded, length) */
    private val extents: List<Pair<Long, Long>>,
    private val embedded: ByteArray? = null,
    private val loader: (() -> List<IsoEntry>)? = null
) : RandomSource {
    val children: List<IsoEntry> by lazy { loader?.invoke() ?: emptyList() }

    fun child(n: String): IsoEntry? = children.firstOrNull { it.name.equals(n, ignoreCase = true) }

    fun find(path: String): IsoEntry? {
        var e: IsoEntry = this
        for (p in path.split('/').filter { it.isNotEmpty() }) e = e.child(p) ?: return null
        return e
    }

    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) {
        if (pos < 0 || pos + len > size) throw BootrixException("Read past end of $name")
        if (embedded != null) { System.arraycopy(embedded, pos.toInt(), buf, off, len); return }
        var skip = pos
        var o = off
        var left = len
        for ((at, length) in extents) {
            if (left == 0) break
            if (skip >= length) { skip -= length; continue }
            val n = minOf(left.toLong(), length - skip).toInt()
            if (at < 0) buf.fill(0, o, o + n) else image.read(at + skip, buf, o, n)
            skip = 0; o += n; left -= n
        }
        if (left != 0) throw BootrixException("ISO image is truncated: $name")
    }
}

/** Reads UDF (Windows ISOs), Joliet, or plain ISO9660. */
object IsoImage {
    private const val S = 2048

    fun open(src: RandomSource): IsoEntry =
        openUdf(src) ?: openIso9660(src) ?: throw BootrixException("Not a readable ISO image")

    private fun block(src: RandomSource, pos: Long, len: Int = S): ByteArray {
        if (pos < 0 || len < 0 || pos + len > src.size) throw BootrixException("ISO image is truncated")
        return ByteArray(len).also { src.read(pos, it, 0, len) }
    }

    // ---- ISO 9660 / Joliet ----

    private fun openIso9660(src: RandomSource): IsoEntry? {
        var primary: ByteArray? = null
        var joliet: ByteArray? = null
        for (i in 16 until 64) {
            if ((i + 1L) * S > src.size) break
            val d = block(src, i.toLong() * S)
            if (String(d, 1, 5, Charsets.US_ASCII) != "CD001") break
            val type = d.u8(0)
            if (type == 255) break
            if (type == 1) primary = d
            if (type == 2 && d.u8(88) == 0x25 && d.u8(89) == 0x2F) joliet = d
        }
        val vd = joliet ?: primary ?: return null
        return isoDir(src, "", vd.le32(156 + 2), vd.le32(156 + 10), joliet != null, 0)
    }

    private fun isoDir(src: RandomSource, name: String, lba: Long, len: Long, joliet: Boolean, depth: Int): IsoEntry =
        IsoEntry(name, true, 0, src, emptyList(), loader = {
            if (depth > 32 || len > (16 shl 20)) throw BootrixException("Invalid ISO folder structure")
            val data = block(src, lba * S, len.toInt())
            val out = ArrayList<IsoEntry>()
            var o = 0
            var pending = ArrayList<Pair<Long, Long>>()
            while (o < data.size) {
                val rl = data.u8(o)
                if (rl == 0) { o = (o / S + 1) * S; continue }
                val at = data.le32(o + 2)
                val size = data.le32(o + 10)
                val flags = data.u8(o + 25)
                val nl = data.u8(o + 32)
                if (!(nl == 1 && data.u8(o + 33) <= 1)) {
                    var n = String(data, o + 33, nl, if (joliet) Charsets.UTF_16BE else Charsets.ISO_8859_1)
                    n = n.substringBefore(';').removeSuffix(".")
                    if (flags and 2 != 0) out.add(isoDir(src, safeName(n), at, size, joliet, depth + 1))
                    else {
                        pending.add(at * S to size)
                        if (flags and 0x80 == 0) {
                            out.add(IsoEntry(safeName(n), false, pending.sumOf { it.second }, src, pending))
                            pending = ArrayList()
                        }
                    }
                }
                o += rl
            }
            out
        })

    private fun safeName(n: String): String {
        if (n.isEmpty() || n == "." || n == ".." || n.any { it == '/' || it == '\\' || it.code < 32 })
            throw BootrixException("Unsafe file name in ISO")
        return n
    }

    // ---- UDF 1.02 ----

    private fun openUdf(src: RandomSource): IsoEntry? {
        if (257L * S > src.size) return null
        val avdp = block(src, 256L * S)
        if (avdp.le16(0) != 2) return null
        val vdsLen = avdp.le32(16)
        val vdsLoc = avdp.le32(20)
        var partStart = -1L
        var fsdLbn = -1L
        for (i in 0 until minOf(vdsLen / S, 64)) {
            val d = block(src, (vdsLoc + i) * S)
            when (d.le16(0)) {
                5 -> partStart = d.le32(188)
                6 -> {
                    if (d.le32(212) != S.toLong()) return null
                    // Only plain (type 1) partition maps; UDF 2.50 metadata partitions are not supported.
                    if (d.le32(268) != 1L || d.u8(440) != 1) return null
                    fsdLbn = d.le32(252)
                }
                8 -> break
            }
        }
        if (partStart < 0 || fsdLbn < 0) return null
        val fsd = block(src, (partStart + fsdLbn) * S)
        if (fsd.le16(0) != 256) return null
        return udfNode(src, partStart, "", fsd.le32(404), 0)
    }

    private fun udfNode(src: RandomSource, part: Long, name: String, lbn: Long, depth: Int): IsoEntry {
        val fe = block(src, (part + lbn) * S)
        val tag = fe.le16(0)
        if (tag != 261 && tag != 266) throw BootrixException("Unsupported UDF file entry")
        val isDir = fe.u8(27) == 4
        val size = fe.le64(56)
        val adType = fe.le16(34) and 7
        val base = if (tag == 261) 176 else 216
        val lea = fe.le32(base - 8).toInt()
        val lad = fe.le32(base - 4).toInt()
        var table = fe
        var o = base + lea
        var end = o + lad
        var embedded: ByteArray? = null
        val extents = ArrayList<Pair<Long, Long>>()
        if (adType == 3) embedded = fe.copyOfRange(o, o + size.toInt())
        else {
            if (adType != 0 && adType != 1) throw BootrixException("Unsupported UDF allocation type")
            val step = if (adType == 0) 8 else 16
            var chains = 0
            while (o + step <= end) {
                val raw = table.le32(o)
                val len = raw and 0x3FFFFFFF
                val kind = (raw shr 30).toInt()
                val pos = table.le32(o + 4)
                if (len == 0L) break
                if (kind == 3) {
                    if (++chains > 1000) throw BootrixException("Invalid UDF extent chain")
                    table = block(src, (part + pos) * S)
                    o = 24
                    end = 24 + table.le32(20).toInt()
                    continue
                }
                extents.add((if (kind == 0) (part + pos) * S else -1L) to len)
                o += step
            }
        }
        val node = IsoEntry(name, isDir, if (isDir) 0 else size, src, extents, embedded)
        if (!isDir) return node
        return IsoEntry(name, true, 0, src, emptyList(), loader = {
            if (depth > 32 || size > (16 shl 20)) throw BootrixException("Invalid UDF folder")
            val data = ByteArray(size.toInt())
            IsoEntry(name, false, size, src, extents, embedded).read(0, data, 0, data.size)
            val out = ArrayList<IsoEntry>()
            var p = 0
            while (p + 38 <= data.size) {
                if (data.le16(p) != 257) break
                val chars = data.u8(p + 18)
                val lfi = data.u8(p + 19)
                val liu = data.le16(p + 36)
                if (chars and 0x0C == 0 && lfi > 1) {
                    val at = p + 38 + liu
                    val n = if (data.u8(at) == 16) String(data, at + 1, lfi - 1, Charsets.UTF_16BE)
                    else String(data, at + 1, lfi - 1, Charsets.ISO_8859_1)
                    out.add(udfNode(src, part, safeName(n), data.le32(p + 24), depth + 1))
                }
                p += (38 + liu + lfi + 3) / 4 * 4
            }
            out
        })
    }
}
