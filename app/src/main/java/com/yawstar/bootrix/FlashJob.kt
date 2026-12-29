package com.yawstar.bootrix

import android.hardware.usb.UsbDevice
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.yawstar.bootrix.core.CopyQueue
import com.yawstar.bootrix.core.ErrorKind
import com.yawstar.bootrix.core.FlashOptions
import com.yawstar.bootrix.core.PartitionSpec
import com.yawstar.bootrix.core.QueueItem

enum class Task { FLASH, FORMAT, CLEAN, SCAN, CAPACITY, VENTOY, VENTOY_UPDATE, ADD_ISO }

/** A file chosen to be copied to a Ventoy drive. */
class CopyItem(val uri: Uri, name: String, size: Long) : QueueItem(name, size)

/** A finished copy that the user has not been told about yet. */
class CopyResult(val count: Int, val already: Int, val verifySkipped: Boolean, val left: List<String>)

/** What the user asked for. */
class FlashJob(
    val device: UsbDevice,
    val task: Task,
    val iso: Uri?,
    val options: FlashOptions,
    val partitions: List<PartitionSpec> = emptyList(),
    val full: Boolean = false,
    val isoName: String = "",
    val files: List<CopyItem> = emptyList()
)

/** A successful flash that the user has not been told about yet. */
class FlashResult(val isoName: String, val verifySkipped: Boolean, val uefiOnly: Boolean)

/** State shared between the service and the activity (same process). */
object FlashState {
    @Volatile var pending: FlashJob? = null
    @Volatile var running = false
    /** Held by whoever has the USB device open. */
    val usbLock = Any()
    @Volatile var cancel = false
    @Volatile var skipVerify = false
    @Volatile var isoName = ""
    @Volatile var result: FlashResult? = null
    /** A finished Ventoy install that the user has not been told about yet. */
    @Volatile var ventoyDone = false
    /** A finished Ventoy update that the user has not been told about yet. */
    @Volatile var updated: String? = null
    /** Files of the running or last copy to a Ventoy drive. */
    @Volatile var queue: CopyQueue<CopyItem>? = null
    val files: List<CopyItem> get() = queue?.items.orEmpty()
    @Volatile var copied: CopyResult? = null
    @Volatile var stage = ""
    @Volatile var percent = 0
    @Volatile var task = Task.FLASH
    @Volatile var driveName = ""
    /** Bytes of the current stage; total is 0 when the stage is not measured in bytes. */
    @Volatile var done = 0L
    @Volatile var total = 0L
    @Volatile var speed = ""
    /** Set while the drive is not answering. */
    @Volatile var stalled = ""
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

    /** Empties the log and the result line under the Start button. */
    fun clearLog() {
        synchronized(lines) { lines.clear() }
        if (!running) stage = ""
        changed()
    }

    fun reset() {
        synchronized(lines) { lines.clear() }
        cancel = false
        skipVerify = false
        result = null
        ventoyDone = false
        updated = null
        queue = null
        copied = null
        failure = null
        done = 0
        total = 0
        speed = ""
        stalled = ""
        stage = ""
        percent = 0
    }

    fun changed() { main.post { listener?.invoke() } }
}
