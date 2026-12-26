package com.yawstar.bootrix.core

/** The two per-chunk codecs used by Windows 7/8 WIM files (LZX and XPRESS). */
internal object Decompress {
    private fun bad(): Nothing = throw BootrixException("Damaged compressed data in install.wim")

    /** Canonical Huffman code built from code lengths. */
    private class Huffman(lengths: IntArray) {
        private val count = IntArray(17)
        private val symbols: IntArray

        init {
            for (l in lengths) count[l]++
            count[0] = 0
            val next = IntArray(17)
            for (l in 1..16) next[l] = next[l - 1] + count[l - 1]
            symbols = IntArray(next[16] + count[16])
            for (s in lengths.indices) if (lengths[s] != 0) symbols[next[lengths[s]]++] = s
        }

        inline fun decode(bit: () -> Int): Int {
            var code = 0
            var first = 0
            var index = 0
            for (l in 1..16) {
                code = code or bit()
                val n = count[l]
                if (code - first < n) return symbols[index + code - first]
                index += n
                first = (first + n) shl 1
                code = code shl 1
            }
            bad()
        }
    }

    /** Bits of little-endian 16-bit words, most significant first. */
    private class Bits(val data: ByteArray) {
        var at = 0L // bit position
        fun bit(): Int {
            val word = (at ushr 4).toInt() * 2
            val w = (if (word < data.size) data.u8(word) else 0) or
                (if (word + 1 < data.size) data.u8(word + 1) shl 8 else 0)
            val b = (w ushr (15 - (at and 15).toInt())) and 1
            at++
            return b
        }

        fun read(n: Int): Int {
            var v = 0
            repeat(n) { v = (v shl 1) or bit() }
            return v
        }

        fun decode(h: Huffman) = h.decode { bit() }
    }

    fun lzx(data: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        val bits = Bits(data)
        val mainLengths = IntArray(496)
        val lengthLengths = IntArray(249)
        var r0 = 1
        var r1 = 1
        var r2 = 1
        var pos = 0

        /** Code lengths are stored as differences from the previous block. */
        fun readLengths(target: IntArray, from: Int, to: Int) {
            val pre = Huffman(IntArray(20) { bits.read(4) })
            var i = from
            while (i < to) {
                val s = bits.decode(pre)
                var run = 1
                var value = 0
                when (s) {
                    17 -> run = 4 + bits.read(4)
                    18 -> run = 20 + bits.read(5)
                    19 -> {
                        run = 4 + bits.read(1)
                        value = (target[i] - bits.decode(pre) + 17) % 17
                    }
                    else -> value = (target[i] - s + 17) % 17
                }
                repeat(run) { if (i < to) target[i++] = value }
            }
        }

        while (pos < size) {
            val type = bits.read(3)
            val blockSize = if (bits.read(1) == 1) 32768 else bits.read(16)
            val end = pos + blockSize
            if (blockSize == 0 || end > size) bad()
            if (type == 3) {
                var p = ((bits.at / 16 + 1) * 2).toInt()
                if (p + 12 + blockSize > data.size) bad()
                r0 = data.le32(p).toInt(); r1 = data.le32(p + 4).toInt(); r2 = data.le32(p + 8).toInt()
                p += 12
                data.copyInto(out, pos, p, p + blockSize)
                p += blockSize + (blockSize and 1)
                bits.at = p * 8L
                pos = end
                continue
            }
            if (type != 1 && type != 2) bad()
            val aligned = if (type == 2) Huffman(IntArray(8) { bits.read(3) }) else null
            readLengths(mainLengths, 0, 256)
            readLengths(mainLengths, 256, 496)
            readLengths(lengthLengths, 0, 249)
            val main = Huffman(mainLengths)
            val lengths = Huffman(lengthLengths)
            while (pos < end) {
                val s = bits.decode(main)
                if (s < 256) { out[pos++] = s.toByte(); continue }
                val v = s - 256
                var length = v and 7
                if (length == 7) length += bits.decode(lengths)
                length += 2
                val slot = v ushr 3
                val offset: Int
                when (slot) {
                    0 -> offset = r0
                    1 -> { offset = r1; r1 = r0; r0 = offset }
                    2 -> { offset = r2; r2 = r0; r0 = offset }
                    else -> {
                        val extra = if (slot < 4) 0 else slot / 2 - 1
                        var formatted = if (slot < 4) slot else (2 + (slot and 1)) shl extra
                        formatted += if (aligned != null && extra >= 3)
                            (bits.read(extra - 3) shl 3) + bits.decode(aligned)
                        else bits.read(extra)
                        offset = formatted - 2
                        r2 = r1; r1 = r0; r0 = offset
                    }
                }
                if (offset <= 0 || offset > pos || pos + length > end) bad()
                repeat(length) { out[pos] = out[pos - offset]; pos++ }
            }
        }
        undoCallTranslation(out)
        return out
    }

    /** LZX stores x86 CALL targets as absolute addresses; turn them back. */
    private fun undoCallTranslation(b: ByteArray) {
        val magic = 12_000_000
        var i = 0
        while (i < b.size - 10) {
            if (b[i] != 0xE8.toByte()) { i++; continue }
            val v = b.le32(i + 1).toInt()
            if (v >= 0 && v < magic) b.put32(i + 1, (v - i).toLong() and 0xFFFFFFFFL)
            else if (v < 0 && v >= -i) b.put32(i + 1, (v + magic).toLong() and 0xFFFFFFFFL)
            i += 5
        }
    }

    fun xpress(data: ByteArray, size: Int): ByteArray {
        if (data.size < 260) bad()
        val huffman = Huffman(IntArray(512) { (data.u8(it / 2) shr (4 * (it and 1))) and 15 })
        val out = ByteArray(size)
        var p = 256
        fun byte(): Int = if (p < data.size) data.u8(p++) else { p++; 0 }
        fun word(): Int = byte() or (byte() shl 8)
        // The next 32 bits are kept at the top of [next]; extra bytes for long
        // matches are interleaved with the words, so the refill order matters.
        var next = (word() shl 16) or word()
        var spare = 16
        fun consume(n: Int) {
            next = next shl n
            spare -= n
            if (spare < 0) {
                next = next or (word() shl -spare)
                spare += 16
            }
        }
        var pos = 0
        while (pos < size) {
            var peek = next
            var used = 0
            val s = huffman.decode { val b = peek ushr 31; peek = peek shl 1; used++; b }
            consume(used)
            if (s < 256) { out[pos++] = s.toByte(); continue }
            var length = (s - 256) and 15
            val offsetBits = (s - 256) ushr 4
            if (length == 15) {
                length = byte()
                if (length == 255) {
                    length = word()
                    if (length == 0) length = word() or (word() shl 16)
                    length -= 15
                }
                length += 15
            }
            length += 3
            val offset = (1 shl offsetBits) + (if (offsetBits == 0) 0 else next ushr (32 - offsetBits))
            consume(offsetBits)
            if (offset > pos || length < 0 || pos + length > size) bad()
            repeat(length) { out[pos] = out[pos - offset]; pos++ }
        }
        return out
    }
}
