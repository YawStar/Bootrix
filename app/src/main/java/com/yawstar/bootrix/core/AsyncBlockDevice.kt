package com.yawstar.bootrix.core

import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue

/**
 * Write-behind layer: joins neighbouring writes into 1 MiB blocks and sends them
 * on a second thread, so the ISO is read while the drive is being written.
 */
class AsyncBlockDevice(private val dev: BlockDevice) : BlockDevice, Closeable {
    private class Chunk {
        val data = ByteArray(1 shl 20)
        var lba = 0L
        var length = 0
    }

    private val count = 4
    private val free = ArrayBlockingQueue<Chunk>(count)
    private val full = ArrayBlockingQueue<Chunk>(count + 1)
    private val stop = Chunk()
    private var current: Chunk? = null
    @Volatile private var error: Throwable? = null
    @Volatile private var closing = false

    private val writer = Thread {
        while (true) {
            val c = full.take()
            if (c === stop) break
            try {
                if (error == null && !closing) dev.write(c.lba, c.data, 0, c.length / dev.blockSize)
            } catch (e: Throwable) {
                error = e
            }
            free.put(c)
        }
    }

    init {
        repeat(count) { free.put(Chunk()) }
        writer.start()
    }

    override val blockSize get() = dev.blockSize
    override val blockCount get() = dev.blockCount

    private fun check() { error?.let { throw it } }

    private fun submit() {
        current?.let { full.put(it) }
        current = null
    }

    override fun write(lba: Long, buf: ByteArray, offset: Int, blocks: Int) {
        check()
        var at = lba
        var off = offset
        var left = blocks * blockSize
        while (left > 0) {
            var c = current
            if (c != null && (c.length == c.data.size || c.lba + c.length / blockSize != at)) {
                submit()
                c = null
            }
            if (c == null) {
                c = free.take()
                c.lba = at
                c.length = 0
                current = c
            }
            val n = minOf(left, c.data.size - c.length)
            System.arraycopy(buf, off, c.data, c.length, n)
            c.length += n
            off += n
            left -= n
            at += n / blockSize
        }
    }

    /** Waits until everything queued has reached the drive. */
    private fun drain() {
        submit()
        val all = ArrayList<Chunk>()
        repeat(count) { all.add(free.take()) }
        all.forEach { free.put(it) }
        check()
    }

    override fun read(lba: Long, buf: ByteArray, offset: Int, blocks: Int) {
        drain()
        dev.read(lba, buf, offset, blocks)
    }

    override fun flush() {
        drain()
        dev.flush()
    }

    /** Stops the writer thread. Call [flush] first on success. */
    override fun close() {
        closing = true
        full.put(stop)
        writer.join()
    }
}
