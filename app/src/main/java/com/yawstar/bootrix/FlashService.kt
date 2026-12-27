package com.yawstar.bootrix

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import java.io.IOException
import com.yawstar.bootrix.core.ErrorKind
import android.os.Looper
import android.os.Handler
import android.hardware.usb.UsbDevice
import android.content.IntentFilter
import android.content.Context
import android.content.BroadcastReceiver
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import com.yawstar.bootrix.core.BootrixException
import com.yawstar.bootrix.core.AsyncBlockDevice
import com.yawstar.bootrix.core.BlockDevice
import com.yawstar.bootrix.core.DriveDetails
import com.yawstar.bootrix.core.ExFatEditor
import com.yawstar.bootrix.core.Partition
import com.yawstar.bootrix.core.checkCancel
import com.yawstar.bootrix.core.formatSize
import com.yawstar.bootrix.core.CancelledException
import com.yawstar.bootrix.core.DiskTools
import com.yawstar.bootrix.core.Flasher
import com.yawstar.bootrix.core.PartitionScheme
import com.yawstar.bootrix.core.Progress
import com.yawstar.bootrix.core.RandomSource
import com.yawstar.bootrix.core.Ventoy
import com.yawstar.bootrix.usb.UsbBlockDevice
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer

class UriSource(private val pfd: ParcelFileDescriptor) : RandomSource, Closeable {
    private val stream = FileInputStream(pfd.fileDescriptor)
    private val channel = stream.channel
    override val size: Long = pfd.statSize

    init {
        if (size <= 0) {
            close()
            throw BootrixException("Cannot read this file directly. Copy the ISO to internal storage first")
        }
    }

    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int) {
        val b = ByteBuffer.wrap(buf, off, len)
        var at = pos
        try {
            while (b.hasRemaining()) {
                val n = channel.read(b, at)
                if (n < 0) throw BootrixException("Unexpected end of ISO file", ErrorKind.ISO_READ)
                at += n
            }
        } catch (e: IOException) {
            throw BootrixException("Cannot read the ISO: ${e.message}", ErrorKind.ISO_READ)
        }
    }

    override fun close() {
        stream.close()
        pfd.close()
    }

    companion object {
        fun open(service: android.content.Context, uri: Uri): UriSource = UriSource(
            service.contentResolver.openFileDescriptor(uri, "r") ?: throw BootrixException("Cannot open the ISO")
        )
    }
}

class FlashService : Service(), Progress {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Settings.localized(base))

    private var lastStage = ""
    private var lastPercent = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val job = FlashState.pending
        if (job == null || FlashState.running) {
            if (!FlashState.running) stopSelf()
            return START_NOT_STICKY
        }
        FlashState.pending = null
        FlashState.reset()
        FlashState.task = job.task
        FlashState.isoName = job.isoName
        FlashState.driveName = "${job.device.manufacturerName ?: "USB"} ${job.device.productName ?: "Storage"}"
        FlashState.running = true
        FlashState.changed() // lock the screen at once; opening the drive can take a while
        startInForeground()

        val wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bootrix:flash")
        wake.acquire(12 * 60 * 60 * 1000L)

        Thread {
            var result = getString(R.string.done)
            try {
                synchronized(FlashState.usbLock) { run(job) }
                FlashState.percent = 100
                if (job.task == Task.VENTOY) FlashState.ventoyDone = true
                if (job.task == Task.FLASH) FlashState.result = FlashResult(
                    job.isoName, FlashState.skipVerify, job.options.scheme == PartitionScheme.GPT
                )
            } catch (e: CancelledException) {
                result = getString(R.string.cancelled)
            } catch (e: Throwable) {
                val detail = e.message ?: e.javaClass.simpleName
                result = getString(R.string.failed, detail)
                FlashState.copied = null
                FlashState.failure = ((e as? BootrixException)?.kind ?: ErrorKind.OTHER) to detail
            } finally {
                FlashState.running = false
                FlashState.stage = result
                FlashState.log(result)
                if (wake.isHeld) wake.release()
                stopForeground(STOP_FOREGROUND_REMOVE)
                manager().notify(2, notification(result, 0, false))
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }

    private fun run(job: FlashJob) {
        val usb = getSystemService(USB_SERVICE) as UsbManager
        if (usb.deviceList[job.device.deviceName] == null)
            throw BootrixException("The USB drive was removed", ErrorKind.REMOVED)
        // Downloaded before the drive is opened, so a network problem leaves it untouched.
        val ventoy = if (job.task != Task.VENTOY) null
        else VentoyStore.fetch(this, this).inputStream().use { Ventoy.load(it, VentoyStore.selected(this).version) }
        UsbBlockDevice.open(usb, job.device).use { dev ->
            dev.onRetry = ::log
            dev.shouldAbort = { FlashState.cancel }
            val detach = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    @Suppress("DEPRECATION")
                    val gone = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    if (gone?.deviceName == job.device.deviceName) {
                        dev.removed = true
                        log(getString(R.string.err_removed_title))
                    }
                }
            }
            val filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(detach, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(detach, filter)

            // Tells the user when the drive has gone quiet, instead of a frozen percentage.
            val main = Handler(Looper.getMainLooper())
            val watch = object : Runnable {
                override fun run() {
                    val quiet = (SystemClock.elapsedRealtime() - dev.lastAnswer) / 1000
                    if (quiet >= 10) {
                        FlashState.stalled = getString(R.string.not_responding, quiet.toInt())
                        FlashState.changed()
                    } else if (FlashState.stalled.isNotEmpty()) {
                        FlashState.stalled = ""
                        FlashState.changed()
                    }
                    main.postDelayed(this, 2000)
                }
            }
            main.postDelayed(watch, 2000)
            try {
                log("USB: ${dev.model} (${dev.blockCount * dev.blockSize / 1_000_000} MB)")
                when (job.task) {
                    Task.FLASH -> UriSource.open(this, job.iso!!).use { Flasher.flash(it, dev, job.options, this) }
                    Task.FORMAT -> DiskTools.format(dev, job.options.scheme, job.partitions, job.full, this)
                    Task.CLEAN -> DiskTools.clean(dev, job.full, this)
                    Task.SCAN -> DiskTools.scan(dev, this)
                    Task.CAPACITY -> DiskTools.capacityTest(dev, this)
                    Task.VENTOY -> Ventoy.install(dev, job.options.scheme, ventoy!!, this)
                    Task.ADD_ISO -> addFiles(dev, job)
                }
                dev.flush()
            } finally {
                main.removeCallbacks(watch)
                unregisterReceiver(detach)
            }
        }
    }

    /** Copies files onto the data partition of a Ventoy drive, keeping what is there. */
    private fun addFiles(drive: BlockDevice, job: FlashJob) {
        val parts = ArrayList<Pair<Long, Long>>()
        DriveDetails.describe(drive, parts)
        if (DriveDetails.summary(drive, parts)?.ventoy == null)
            throw BootrixException("This drive has no Ventoy on it")
        FlashState.files = job.files
        // Every file is opened once first, so that an unreadable one stops the job before it writes.
        job.files.forEach { UriSource.open(this, it.uri).close() }

        AsyncBlockDevice(drive).use { dev ->
            val volume = ExFatEditor(dev, Partition(parts[0].first, parts[0].second))
            val wanted = job.files.filter { !volume.exists(it.name) }
            if (volume.spaceNeeded(wanted.map { it.size }) > volume.freeBytes)
                throw BootrixException("Not enough space on the drive")
            var count = 0
            for (item in job.files) {
                checkCancel()
                if (volume.exists(item.name)) {
                    item.state = CopyItem.State.ALREADY_THERE
                    log("Already on the drive: ${item.name}")
                    continue
                }
                log("Copying ${item.name} (${formatSize(item.size)})")
                UriSource.open(this, item.uri).use { source ->
                    item.state = CopyItem.State.COPYING
                    lastStage = ""
                    var done = 0L
                    update("Copying", 0, source.size)
                    val added = volume.add(item.name, source, this) {
                        done += it
                        update("Copying", done, source.size)
                    }
                    if (job.options.verify && !skipVerify()) {
                        item.state = CopyItem.State.VERIFYING
                        lastStage = ""
                        var read = 0L
                        update("Verifying", 0, source.size)
                        added.verify(dev, this) {
                            read += it
                            update("Verifying", read, source.size)
                        }
                    }
                }
                item.state = CopyItem.State.COPIED
                count++
                FlashState.changed()
            }
            dev.flush()
            FlashState.copied = CopyResult(
                count, job.files.size - count, !job.options.verify || FlashState.skipVerify
            )
        }
    }

    private var stageStart = 0L
    private var lastShown = 0L

    override fun update(stage: String, done: Long, total: Long) {
        val now = SystemClock.elapsedRealtime()
        if (stage != lastStage) stageStart = now
        val p = if (total > 0) (done * 100 / total).toInt() else 0
        if (stage == lastStage && p == lastPercent && now - lastShown < 500) return
        lastPercent = p
        lastStage = stage
        lastShown = now

        // Small totals are step counts, not bytes.
        val bytes = total > 10_000_000
        var speed = ""
        val seconds = (now - stageStart) / 1000.0
        if (bytes && seconds > 3 && done > 0) {
            val rate = done / seconds
            val left = ((total - done) / rate).toLong()
            val time = if (left >= 3600) "%d:%02d:%02d".format(left / 3600, left / 60 % 60, left % 60)
            else "%d:%02d".format(left / 60, left % 60)
            speed = "%.1f MB/s  •  %s".format(rate / 1e6, getString(R.string.time_left, time))
        }
        FlashState.stage = stage
        FlashState.percent = p
        FlashState.done = if (bytes) done else 0
        FlashState.total = if (bytes) total else 0
        FlashState.speed = speed
        FlashState.stalled = ""
        FlashState.changed()
        manager().notify(1, notification("$stage  $p%", p, true))
    }

    override fun log(message: String) = FlashState.log(message)
    override fun isCancelled() = FlashState.cancel
    override fun skipVerify() = FlashState.skipVerify

    private fun manager() = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

    private fun notification(text: String, percent: Int, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, "flash")
            .setSmallIcon(R.drawable.ic_stat_usb)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
        if (ongoing) b.setProgress(100, percent, false)
        return b.build()
    }

    private fun startInForeground() {
        manager().createNotificationChannel(
            NotificationChannel("flash", getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
        )
        val n = notification("…", 0, true)
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(1, n)
    }
}
