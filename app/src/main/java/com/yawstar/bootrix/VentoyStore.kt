package com.yawstar.bootrix

import android.content.Context
import com.yawstar.bootrix.core.Progress
import com.yawstar.bootrix.core.Ventoy
import java.io.File
import java.io.InputStream

/** Where the Ventoy archive is kept on the phone, and which version the user chose. */
object VentoyStore {
    private val lock = Any()

    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Private to the app and not emptied by the system, so an offline user keeps the file. */
    private fun dir(c: Context) = File(c.noBackupFilesDir, "ventoy").apply {
        mkdirs()
        // 0.0.23 and 0.0.24 kept it in the cache.
        val old = File(c.cacheDir, Ventoy.fileName(Ventoy.VERSION))
        if (old.isFile) old.renameTo(File(this, old.name))
    }

    /** The chosen release; the tested one unless a newer one was picked. */
    fun selected(c: Context): Ventoy.Release {
        val version = prefs(c).getString("vtoyVersion", null)
        val sum = prefs(c).getString("vtoySha", null)
        return if (version == null || sum == null || !newer(version, Ventoy.VERSION)) Ventoy.TESTED
        else Ventoy.Release(version, sum)
    }

    fun select(c: Context, release: Ventoy.Release?) = prefs(c).edit()
        .putString("vtoyVersion", release?.version).putString("vtoySha", release?.sha256).apply()

    fun stored(c: Context): File? = dir(c).listFiles()?.firstOrNull { it.name.endsWith(".tar.gz") }

    fun delete(c: Context) = synchronized(lock) { dir(c).listFiles()?.forEach { it.delete() } }

    fun fetch(c: Context, progress: Progress, source: (String, String?) -> Unit = { _, _ -> }): File =
        synchronized(lock) { Ventoy.fetch(dir(c), progress, selected(c), source = source) }

    /** The line shown when the download moves to [host]; [c] supplies the app's language. */
    fun sourceLine(c: Context, host: String, failed: String?): String {
        fun name(h: String) = when { "github" in h -> "GitHub"; "sourceforge" in h -> "SourceForge"; else -> h }
        return if (failed == null) c.getString(R.string.vtoy_from, name(host))
        else c.getString(R.string.vtoy_retry, name(failed), name(host))
    }

    fun import(c: Context, input: InputStream, progress: Progress) = synchronized(lock) {
        Ventoy.import(input, dir(c), listOf(selected(c), Ventoy.TESTED).distinctBy { it.sha256 }, progress)
    }

    /** Takes the archive out of a backup; it must match [release]'s checksum. */
    fun restore(c: Context, input: InputStream, release: Ventoy.Release, progress: Progress) = synchronized(lock) {
        Ventoy.import(input, dir(c), listOf(release), progress)
    }

    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }
}
