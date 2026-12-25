package com.yawstar.bootrix

import android.hardware.usb.UsbDevice
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.yawstar.bootrix.core.ErrorKind
import com.yawstar.bootrix.core.FlashOptions
import com.yawstar.bootrix.core.PartitionSpec

enum class Task { FLASH, FORMAT, CLEAN, SCAN, CAPACITY }

/** What the user asked for. */
class FlashJob(
    val device: UsbDevice,
    val task: Task,
    val iso: Uri?,
    val options: FlashOptions,
    val partitions: List<PartitionSpec> = emptyList(),
    val full: Boolean = false
)

/** State shared between the service and the activity (same process). */
object FlashState {
    @Volatile var pending: FlashJob? = null
    @Volatile var running = false
    /** Held by whoever has the USB device open. */
    val usbLock = Any()
    @Volatile var cancel = false
    @Volatile var stage = ""
    @Volatile var percent = 0
    private val lines = ArrayDeque<String>()
    var listener: (() -> Unit)? = null
    /** Failure not yet shown to the user. */
    @Volatile var failure: Pair<ErrorKind, String>? = null
    private val main = Handler(Looper.getMainLooper())

    fun log(s: String) {
        synchronized(lines) {
            lines.addLast(s)
            while (lines.size > 200) lines.removeFirst()
        }
        changed()
    }

    fun logText(): String = synchronized(lines) { lines.joinToString("\n") }

    fun reset() {
        synchronized(lines) { lines.clear() }
        cancel = false
        failure = null
        stage = ""
        percent = 0
    }

    fun changed() { main.post { listener?.invoke() } }
}
