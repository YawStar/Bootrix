package com.yawstar.bootrix.core

import java.security.MessageDigest

object Checksums {
    val NAMES = listOf("SHA-256", "SHA-1", "MD5")

    /** Hashes [src] once with all three. [step] returns false to stop, which gives null. */
    fun compute(src: RandomSource, step: (Long) -> Boolean): Map<String, String>? {
        val digests = NAMES.map { MessageDigest.getInstance(it) }
        val buf = ByteArray(1 shl 20)
        var pos = 0L
        while (pos < src.size) {
            if (!step(pos)) return null
            val n = minOf(src.size - pos, buf.size.toLong()).toInt()
            src.read(pos, buf, 0, n)
            digests.forEach { it.update(buf, 0, n) }
            pos += n
        }
        return NAMES.indices.associate { i -> NAMES[i] to digests[i].digest().joinToString("") { "%02x".format(it) } }
    }

    /** Which hash [pasted] equals, or null. Spaces, case and a trailing file name are ignored. */
    fun match(hashes: Map<String, String>, pasted: String): String? {
        val words = pasted.trim().lowercase().split(Regex("\\s+"))
        return hashes.entries.firstOrNull { (_, v) -> v in words || v == words.joinToString("") }?.key
    }
}
