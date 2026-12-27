package com.yawstar.bootrix.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A backup is a zip holding the settings and, if it was downloaded, the Ventoy
 * archive. What is read back is checked: a backup file can come from anywhere.
 */
object Backup {
    private const val MANIFEST = "bootrix-backup.properties"
    private const val FORMAT = "1"

    fun write(out: OutputStream, values: Map<String, String>, archive: File?) {
        ZipOutputStream(out).use { zip ->
            val properties = Properties()
            values.forEach { properties.setProperty(it.key, it.value) }
            properties.setProperty("format", FORMAT)
            zip.putNextEntry(ZipEntry(MANIFEST))
            properties.store(zip, "YawStar Bootrix backup")
            zip.closeEntry()
            if (archive != null) {
                zip.putNextEntry(ZipEntry(archive.name))
                archive.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun wrong(): Nothing = throw BootrixException("This is not a Bootrix backup, or it is damaged")

    /** The settings in a backup. The manifest is always the first entry. */
    fun manifest(input: InputStream): Map<String, String> = try {
        val zip = ZipInputStream(input)
        if (zip.nextEntry?.name != MANIFEST) wrong()
        val bytes = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            bytes.write(buf, 0, n)
            if (bytes.size() > 65536) wrong()
        }
        val properties = Properties().apply { load(bytes.toByteArray().inputStream()) }
        if (properties.getProperty("format") != FORMAT) wrong()
        properties.stringPropertyNames().associateWith { properties.getProperty(it) }
    } catch (e: IOException) {
        wrong()
    } catch (e: IllegalArgumentException) {
        wrong()
    }

    /** The Ventoy release a backup names, if the name and checksum are well formed. */
    fun release(values: Map<String, String>): Ventoy.Release? {
        val version = values["vtoyVersion"] ?: return null
        val sum = values["vtoySha"] ?: return null
        // The version becomes part of a file name, so nothing but numbers and dots.
        if (!version.matches(Regex("[0-9]{1,4}(\\.[0-9]{1,4}){1,3}"))) return null
        if (version == Ventoy.VERSION) return Ventoy.TESTED // never the file's own word for it
        return if (sum.matches(Regex("[0-9a-f]{64}"))) Ventoy.Release(version, sum) else null
    }

    /** Hands the entry called [name] to [action]; false if the backup has none. */
    fun entry(input: InputStream, name: String, action: (InputStream) -> Unit): Boolean = try {
        val zip = ZipInputStream(input)
        var found = false
        while (!found) {
            val next = zip.nextEntry ?: break
            if (next.name == name) {
                action(zip)
                found = true
            }
        }
        found
    } catch (e: IOException) {
        wrong()
    }
}
