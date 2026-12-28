package com.yawstar.bootrix.core

import java.io.Closeable

enum class CopyState { WAITING, COPYING, VERIFYING, COPIED, ALREADY_THERE, SKIPPED, NO_SPACE, UNREADABLE }

/** A file waiting for, or on its way to, a Ventoy drive. */
open class QueueItem(val name: String, val size: Long) {
    @Volatile var state = CopyState.WAITING
    /** The user pressed the cross while this file was being worked on. */
    @Volatile var skip = false
    /** Copied, but not read back. */
    @Volatile var unchecked = false

    val pending get() = state == CopyState.WAITING || state == CopyState.COPYING || state == CopyState.VERIFYING
    /** Left out: nothing of it went to the drive. */
    val dropped get() = state == CopyState.SKIPPED || state == CopyState.NO_SPACE || state == CopyState.UNREADABLE
}

/** The files of one copy job. More can be added until the last one has been taken. */
class CopyQueue<T : QueueItem>(initial: List<T>) {
    private val list = ArrayList(initial)
    private var closed = false

    val items: List<T> @Synchronized get() = list.toList()

    /** False once the copy has run out of files: they need a new job. */
    @Synchronized
    fun add(more: List<T>): Boolean {
        if (closed) return false
        list.addAll(more)
        return true
    }

    @Synchronized
    fun next(): T? {
        val item = list.firstOrNull { it.state == CopyState.WAITING }
        if (item == null) closed = true else item.state = CopyState.COPYING
        return item
    }

    @Synchronized
    fun skip(item: T) {
        when (item.state) {
            CopyState.WAITING -> item.state = CopyState.SKIPPED
            CopyState.COPYING, CopyState.VERIFYING -> item.skip = true
            else -> {}
        }
    }

    /**
     * Copies everything in the queue to [volume], one file after the other.
     * Skipping a file while it is written leaves nothing of it on the drive;
     * while it is read back, the file stays and only the check is given up.
     * [step] is called before each pass over a file and after each file.
     */
    fun <S> copy(
        volume: ExFatEditor, dev: BlockDevice, verify: Boolean, progress: Progress,
        open: (T) -> S, step: (T) -> Unit
    ) where S : RandomSource, S : Closeable {
        while (true) {
            progress.checkCancel()
            val item = next() ?: return
            val own = object : Progress by progress {
                override fun isCancelled() = progress.isCancelled() || (item.skip && item.state == CopyState.COPYING)
                override fun skipVerify() = progress.skipVerify() || item.skip
            }
            copyOne(item, volume, dev, verify, own, progress, open, step)
            step(item)
        }
    }

    private fun <S> copyOne(
        item: T, volume: ExFatEditor, dev: BlockDevice, verify: Boolean, own: Progress, job: Progress,
        open: (T) -> S, step: (T) -> Unit
    ) where S : RandomSource, S : Closeable {
        if (volume.exists(item.name)) {
            item.state = CopyState.ALREADY_THERE
            job.log("Already on the drive: ${item.name}")
            return
        }
        if (volume.spaceNeeded(listOf(item.size)) > volume.freeBytes) {
            item.state = CopyState.NO_SPACE
            job.log("Not enough space for ${item.name}")
            return
        }
        val source = try {
            open(item)
        } catch (e: Exception) {
            item.state = CopyState.UNREADABLE
            job.log("Cannot read ${item.name}: ${e.message}")
            return
        }
        source.use {
            job.log("Copying ${item.name} (${formatSize(item.size)})")
            val added = try {
                step(item)
                var done = 0L
                own.update("Copying", 0, it.size)
                volume.add(item.name, it, own) { n ->
                    done += n
                    own.update("Copying", done, it.size)
                }
            } catch (e: CancelledException) {
                if (job.isCancelled()) throw e
                item.state = CopyState.SKIPPED
                job.log("Skipped: ${item.name}")
                return
            }
            if (verify && !own.skipVerify()) {
                item.state = CopyState.VERIFYING
                step(item)
                var read = 0L
                own.update("Verifying", 0, it.size)
                added.verify(dev, own) { n ->
                    read += n
                    own.update("Verifying", read, it.size)
                }
            }
            item.unchecked = !verify || own.skipVerify()
            item.state = CopyState.COPIED
        }
    }
}
