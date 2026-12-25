package com.yawstar.bootrix.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.yawstar.bootrix.core.BlockDevice
import com.yawstar.bootrix.core.BootrixException
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** USB Mass Storage (Bulk-Only Transport + SCSI) driver. No root required. */
class UsbBlockDevice private constructor(
    private val manager: UsbManager,
    private val device: UsbDevice,
    private var conn: UsbDeviceConnection,
    private val iface: UsbInterface,
    private val input: UsbEndpoint,
    private val output: UsbEndpoint
) : BlockDevice, Closeable {

    override var blockSize = 512
        private set
    override var blockCount = 0L
        private set
    var model = ""
        private set
    private var tag = 0
    /** Receives a line each time a transfer has to be repeated. */
    var onRetry: (String) -> Unit = {}

    companion object {
        private const val SMALL_CHUNK = 16384
        private const val MAX_BLOCKS = 128 // 64 KiB per SCSI command
        private const val TIMEOUT = 30000
        private const val RETRIES = 5

        fun storageInterface(d: UsbDevice): UsbInterface? =
            (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull {
                it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE && it.interfaceProtocol == 0x50
            }

        fun open(manager: UsbManager, device: UsbDevice): UsbBlockDevice {
            val iface = storageInterface(device) ?: throw BootrixException("Not a USB storage device")
            val endpoints = (0 until iface.endpointCount).map { iface.getEndpoint(it) }
                .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            val input = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_IN }
            val output = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT }
            if (input == null || output == null) throw BootrixException("USB endpoints not found")
            val conn = manager.openDevice(device) ?: throw BootrixException("Cannot open the USB device")
            if (!conn.claimInterface(iface, true)) {
                conn.close()
                throw BootrixException("Cannot claim the USB interface")
            }
            val dev = UsbBlockDevice(manager, device, conn, iface, input, output)
            try {
                dev.init()
            } catch (e: Exception) {
                dev.close()
                throw e
            }
            return dev
        }
    }

    private class CommandFailed(message: String, val linkLost: Boolean = false) : Exception(message)

    private fun init() {
        val inquiry = ByteArray(36)
        command(byteArrayOf(0x12, 0, 0, 0, 36, 0), inquiry, 0, 36, true)
        model = String(inquiry, 8, 24, Charsets.US_ASCII).trim().replace(Regex("\\s+"), " ")

        var ready = false
        var attempt = 0
        while (!ready && attempt++ < 20) {
            try {
                command(ByteArray(6), ByteArray(0), 0, 0, false, retries = 1)
                ready = true
            } catch (e: BootrixException) {
                Thread.sleep(500)
            }
        }
        if (!ready) throw BootrixException("The drive is not ready (no media?)")

        val cap = ByteArray(8)
        command(byteArrayOf(0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0), cap, 0, 8, true)
        val b = ByteBuffer.wrap(cap)
        var last = b.int.toLong() and 0xFFFFFFFFL
        blockSize = b.int
        if (last == 0xFFFFFFFFL) {
            val cap16 = ByteArray(32)
            val cdb = ByteArray(16)
            cdb[0] = 0x9E.toByte(); cdb[1] = 0x10; cdb[13] = 32
            command(cdb, cap16, 0, 32, true)
            val b16 = ByteBuffer.wrap(cap16)
            last = b16.long
            blockSize = b16.int
        }
        blockCount = last + 1
        if (blockSize != 512) throw BootrixException("Only 512-byte sector drives are supported (got $blockSize)")
    }

    override fun read(lba: Long, buf: ByteArray, offset: Int, blocks: Int) = transfer(lba, buf, offset, blocks, true)
    override fun write(lba: Long, buf: ByteArray, offset: Int, blocks: Int) = transfer(lba, buf, offset, blocks, false)

    private fun transfer(lba: Long, buf: ByteArray, offset: Int, blocks: Int, read: Boolean) {
        if (lba < 0 || lba + blocks > blockCount) throw BootrixException("Access beyond the end of the drive")
        var done = 0
        while (done < blocks) {
            val n = minOf(blocks - done, MAX_BLOCKS)
            val at = lba + done
            val cdb: ByteArray
            if (at + n <= 0xFFFFFFFFL) {
                cdb = ByteArray(10)
                cdb[0] = if (read) 0x28 else 0x2A
                ByteBuffer.wrap(cdb, 2, 4).putInt(at.toInt())
                ByteBuffer.wrap(cdb, 7, 2).putShort(n.toShort())
            } else {
                cdb = ByteArray(16)
                cdb[0] = if (read) 0x88.toByte() else 0x8A.toByte()
                ByteBuffer.wrap(cdb, 2, 8).putLong(at)
                ByteBuffer.wrap(cdb, 10, 4).putInt(n)
            }
            command(cdb, buf, offset + done * blockSize, n * blockSize, read)
            done += n
        }
    }

    override fun flush() {
        try {
            command(byteArrayOf(0x35, 0, 0, 0, 0, 0, 0, 0, 0, 0), ByteArray(0), 0, 0, false, retries = 1)
        } catch (e: BootrixException) {
            // Many sticks do not implement SYNCHRONIZE CACHE.
        }
    }

    private fun command(
        cdb: ByteArray, data: ByteArray, offset: Int, length: Int, read: Boolean, retries: Int = RETRIES
    ) {
        var last = ""
        for (attempt in 1..retries) {
            try {
                execute(cdb, data, offset, length, read)
                return
            } catch (e: CommandFailed) {
                last = e.message ?: ""
                if (attempt < retries) {
                    if (retries == RETRIES) onRetry("USB retry $attempt: $last")
                    Thread.sleep(500L * attempt)
                    if (e.linkLost) reconnect()
                }
            }
        }
        throw BootrixException("USB error: $last")
    }

    /**
     * Reopens the device. SET_INTERFACE makes Android reset its side of both
     * bulk endpoints too, which a hand-sent CLEAR_FEATURE does not do.
     */
    private fun reconnect() {
        conn.releaseInterface(iface)
        conn.close()
        Thread.sleep(1500)
        if (manager.deviceList[device.deviceName] == null)
            throw BootrixException("The USB drive disconnected. Check the OTG adapter, or try another drive")
        conn = manager.openDevice(device) ?: throw BootrixException("Cannot reopen the USB drive")
        if (!conn.claimInterface(iface, true)) throw BootrixException("Cannot reclaim the USB drive")
        conn.controlTransfer(0x21, 0xFF, 0, iface.id, null, 0, 2000) // Bulk-Only reset
        Thread.sleep(200)
        conn.setInterface(iface)
    }

    private fun execute(cdb: ByteArray, data: ByteArray, offset: Int, length: Int, read: Boolean) {
        val cbw = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN)
        cbw.putInt(0x43425355)
        cbw.putInt(++tag)
        cbw.putInt(length)
        cbw.put(if (read) 0x80.toByte() else 0)
        cbw.put(0)
        cbw.put(cdb.size.toByte())
        cbw.put(cdb)
        if (conn.bulkTransfer(output, cbw.array(), 31, TIMEOUT) != 31) fail("command not accepted")

        var done = 0
        val ep = if (read) input else output
        while (done < length) {
            val n = conn.bulkTransfer(ep, data, offset + done, minOf(SMALL_CHUNK, length - done), TIMEOUT)
            if (n <= 0) {
                clearHalt(ep)
                break
            }
            done += n
        }

        val csw = ByteArray(13)
        var got = conn.bulkTransfer(input, csw, 13, TIMEOUT)
        if (got != 13) {
            clearHalt(input)
            got = conn.bulkTransfer(input, csw, 13, TIMEOUT)
        }
        val s = ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN)
        if (got != 13 || s.getInt(0) != 0x53425355 || s.getInt(4) != tag) fail("no status after $done of $length bytes")
        when (csw[12].toInt()) {
            0 -> if (done != length || (!read && s.getInt(8) != 0)) fail("short transfer")
            1 -> {
                val sense = if (cdb[0].toInt() != 0x03) senseKey() else ""
                throw CommandFailed("drive rejected command $sense")
            }
            else -> fail("phase error")
        }
    }

    /** Also clears the pending check condition. */
    private fun senseKey(): String {
        val s = ByteArray(18)
        return try {
            execute(byteArrayOf(0x03, 0, 0, 0, 18, 0), s, 0, 18, true)
            val key = s[2].toInt() and 0x0F
            if (key == 7) "(write protected)" else "(sense $key/${s[12].toInt() and 0xFF})"
        } catch (e: CommandFailed) {
            ""
        }
    }

    private fun fail(message: String): Nothing = throw CommandFailed(message, linkLost = true)

    private fun clearHalt(ep: UsbEndpoint) {
        conn.controlTransfer(0x02, 0x01, 0, ep.address, null, 0, 2000)
    }

    override fun close() {
        conn.releaseInterface(iface)
        conn.close()
    }
}
