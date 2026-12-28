package com.yawstar.bootrix.core

/** Sector-addressed target (USB stick on Android, image file in tests). */
interface BlockDevice {
    val blockSize: Int
    val blockCount: Long
    fun read(lba: Long, buf: ByteArray, offset: Int, blocks: Int)
    fun write(lba: Long, buf: ByteArray, offset: Int, blocks: Int)
    fun flush()
    /** Restores the connection after a failed command, where that applies. */
    fun recover() {}
}

/** Random access byte source (ISO file, or a file inside an ISO). */
interface RandomSource {
    val size: Long
    /** Reads exactly [len] bytes at [pos] or throws. */
    fun read(pos: Long, buf: ByteArray, off: Int, len: Int)
}

class BytesSource(private val data: ByteArray) : RandomSource {
    override val size: Long get() = data.size.toLong()
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) {
        System.arraycopy(data, pos.toInt(), buf, off, len)
    }
}

interface Progress {
    fun update(stage: String, done: Long, total: Long)
    fun log(message: String)
    fun isCancelled(): Boolean
    /** The user does not want to wait for the read-back check. */
    fun skipVerify(): Boolean = false
}

class CancelledException : RuntimeException("Cancelled")
/** What went wrong, so the app can tell the user what to do about it. */
enum class ErrorKind { REMOVED, NOT_RESPONDING, WRITE_PROTECTED, MEDIA, BAD_DRIVE, VERIFY, ISO_READ, DOWNLOAD, OTHER }

class BootrixException(message: String, val kind: ErrorKind = ErrorKind.OTHER) : RuntimeException(message)

fun Progress.checkCancel() { if (isCancelled()) throw CancelledException() }

fun ByteArray.u8(o: Int): Int = this[o].toInt() and 0xFF
fun ByteArray.le16(o: Int): Int = u8(o) or (u8(o + 1) shl 8)
fun ByteArray.le32(o: Int): Long = le16(o).toLong() or (le16(o + 2).toLong() shl 16)
fun ByteArray.le64(o: Int): Long = le32(o) or (le32(o + 4) shl 32)
fun ByteArray.put8(o: Int, v: Int) { this[o] = v.toByte() }
fun ByteArray.put16(o: Int, v: Int) { put8(o, v); put8(o + 1, v shr 8) }
fun ByteArray.put32(o: Int, v: Long) { put16(o, v.toInt()); put16(o + 2, (v shr 16).toInt()) }
fun ByteArray.put64(o: Int, v: Long) { put32(o, v); put32(o + 4, v shr 32) }
fun ByteArray.putAscii(o: Int, s: String) { for (i in s.indices) this[o + i] = s[i].code.toByte() }

fun alignUp(v: Long, a: Long): Long = (v + a - 1) / a * a

fun BlockDevice.writeSector(lba: Long, data: ByteArray) = write(lba, data, 0, data.size / blockSize)

fun BlockDevice.zero(lba: Long, sectors: Long) {
    val chunk = ByteArray(1 shl 20)
    var at = lba
    var left = sectors
    while (left > 0) {
        val n = minOf(left, (chunk.size / blockSize).toLong()).toInt()
        write(at, chunk, 0, n)
        at += n
        left -= n
    }
}
