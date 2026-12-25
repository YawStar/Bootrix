package com.yawstar.bootrix.core

import java.util.zip.CRC32

/** A file stored contiguously at [lba]; [crc] is the CRC-32 of its content. */
class WrittenFile(val path: String, val lba: Long, val size: Long, val crc: Long) {
    fun verify(dev: BlockDevice, buf: ByteArray, progress: Progress, onBytes: (Int) -> Unit) {
        val sum = CRC32()
        var pos = 0L
        while (pos < size) {
            progress.checkCancel()
            if (progress.skipVerify()) return
            val n = minOf(size - pos, buf.size.toLong()).toInt()
            dev.read(lba + pos / dev.blockSize, buf, 0, (n + dev.blockSize - 1) / dev.blockSize)
            sum.update(buf, 0, n)
            pos += n
            onBytes(n)
        }
        if (sum.value != crc) throw BootrixException("Verification failed: $path", ErrorKind.VERIFY)
    }
}
