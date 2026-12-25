package com.yawstar.bootrix.core

import java.security.SecureRandom

/**
 * Quick test before a drive is erased: writes marked blocks across the whole
 * capacity, then reads them back. Finds write protection, dead areas and many
 * fake-capacity sticks. It overwrites data, so call it only after confirmation.
 */
object DriveCheck {
    private const val POINTS = 32
    private const val SECTORS = 8

    fun run(dev: BlockDevice, progress: Progress) {
        val last = dev.blockCount - SECTORS
        if (last <= 0) throw BootrixException("The drive reports no usable capacity", ErrorKind.BAD_DRIVE)
        val nonce = SecureRandom().nextLong()
        val places = (0 until POINTS).map { last / (POINTS - 1) * it }.dropLast(1) + last
        fun pattern(lba: Long) = ByteArray(SECTORS * dev.blockSize).also {
            for (i in 0 until it.size step 16) { it.put64(i, nonce); it.put64(i + 8, lba + i) }
        }
        for ((i, lba) in places.withIndex()) {
            progress.checkCancel()
            dev.write(lba, pattern(lba), 0, SECTORS)
            progress.update("Checking drive", i.toLong(), POINTS * 2L)
        }
        dev.flush()
        val got = ByteArray(SECTORS * dev.blockSize)
        for ((i, lba) in places.withIndex()) {
            progress.checkCancel()
            dev.read(lba, got, 0, SECTORS)
            if (!got.contentEquals(pattern(lba))) throw BootrixException(
                "Drive check failed at ${lba * dev.blockSize / 1_000_000} MB: data read back is different",
                ErrorKind.BAD_DRIVE
            )
            progress.update("Checking drive", POINTS + i.toLong(), POINTS * 2L)
        }
        progress.log("Drive check passed")
    }
}
