package com.yawstar.bootrix.core

import org.tukaani.xz.SeekableInputStream
import org.tukaani.xz.SeekableXZInputStream
import org.tukaani.xz.XZInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** Disk images shipped as .gz or .xz, unpacked on the fly while they are written. */
object Compressed {
    enum class Kind { GZIP, XZ }

    fun kind(src: RandomSource): Kind? {
        if (src.size < 6) return null
        val h = ByteArray(6)
        src.read(0, h, 0, 6)
        return when {
            h.u8(0) == 0x1F && h.u8(1) == 0x8B -> Kind.GZIP
            h.contentEquals(byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00)) -> Kind.XZ
            else -> null
        }
    }

    /** Reads the packed file from the start; [position] is how far into it we are. */
    class Source(private val src: RandomSource) : InputStream() {
        var position = 0L
            private set

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 1) -1 else one.u8(0)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (position >= src.size) return -1
            val n = minOf(len.toLong(), src.size - position).toInt()
            src.read(position, b, off, n)
            position += n
            return n
        }

        override fun available() = minOf(src.size - position, Int.MAX_VALUE.toLong()).toInt()
    }

    fun open(kind: Kind, packed: Source): InputStream = guard {
        if (kind == Kind.XZ) XZInputStream(packed) else GZIPInputStream(packed, 1 shl 16)
    }

    /** Fills [buf] unless the image ends first; returns the number of bytes. */
    fun fill(stream: InputStream, buf: ByteArray): Int = guard {
        var n = 0
        while (n < buf.size) {
            val got = stream.read(buf, n, buf.size - n)
            if (got < 0) break
            n += got
        }
        n
    }

    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw BootrixException("The compressed image is damaged: ${e.message ?: "unexpected end"}", ErrorKind.ISO_READ)
    }

    /** The unpacked size, where the file records it (.xz only). */
    fun unpackedSize(src: RandomSource): Long? {
        if (kind(src) != Kind.XZ) return null
        val seekable = object : SeekableInputStream() {
            private var at = 0L
            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 1) -1 else one.u8(0)
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (at >= src.size) return -1
                val n = minOf(len.toLong(), src.size - at).toInt()
                src.read(at, b, off, n)
                at += n
                return n
            }
            override fun length() = src.size
            override fun position() = at
            override fun seek(pos: Long) { at = pos }
        }
        return try { SeekableXZInputStream(seekable).length() } catch (e: IOException) { null }
    }

    /** True if the first sector looks like a whole disk image that a PC could boot. */
    fun looksBootable(head: ByteArray) =
        head.le16(510) == 0xAA55 && (0 until 4).any { head.u8(446 + it * 16 + 4) != 0 }
}
