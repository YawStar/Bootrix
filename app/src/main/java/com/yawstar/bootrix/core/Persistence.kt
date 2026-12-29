package com.yawstar.bootrix.core

/** Which kind of persistence file a live system looks for. */
enum class PersistKind(val label: String, val config: String?, val fileName: String) {
    UBUNTU("casper-rw", null, "ubuntu-persistence"),
    KALI("persistence", "/ union\n", "kali-persistence"),
    MX("MX-Persist", null, "mx-persistence"),
    ARCH("vtoycow", null, "arch-persistence")
}

/**
 * Ventoy's persistence plugin: ventoy.json pairs an image with a file that
 * keeps the live system's changes. Both are files in the root folder here.
 */
object Persistence {
    const val EXTENSION = ".dat"

    private fun isKey(k: String) = k == "persistence" || k.startsWith("persistence_")

    private fun entries(value: Any?) = value as? List<*> ?: emptyList<Any?>()

    private fun backendOf(value: Any?): String? = when (value) {
        is String -> value
        is List<*> -> value.filterIsInstance<String>().firstOrNull()
        else -> null
    }

    /** Image path to backend path, as Ventoy reads them. */
    fun pairs(config: Map<String, Any?>): Map<String, String> = entries(config["persistence"]).mapNotNull {
        val entry = it as? Map<*, *> ?: return@mapNotNull null
        val image = entry["image"] as? String ?: return@mapNotNull null
        val backend = backendOf(entry["backend"]) ?: return@mapNotNull null
        image to backend
    }.toMap()

    /** Pairs [image] with [backend], or takes its pairing away when null. */
    fun change(config: LinkedHashMap<String, Any?>, image: String, backend: String?) {
        for (key in config.keys.filter { isKey(it) }.ifEmpty { listOf("persistence") }) {
            val old = entries(config[key])
            val before = old.firstOrNull { (it as? Map<*, *>)?.get("image") == image } as? Map<*, *>
            val kept = old.filter { (it as? Map<*, *>)?.get("image") != image }.toMutableList<Any?>()
            if (backend != null) {
                val entry = LinkedHashMap<String, Any?>()
                entry["image"] = image
                entry["backend"] = backend
                // Other choices stay; "autosel" counted the backends that are gone now.
                before?.forEach { (k, v) -> if (k != "image" && k != "backend" && k != "autosel") entry[k.toString()] = v }
                kept.add(entry)
            }
            if (kept.isEmpty()) config.remove(key) else config[key] = kept
        }
    }

    /** Takes a deleted backend file out of every pairing. */
    fun forget(config: LinkedHashMap<String, Any?>, backend: String) {
        for (key in config.keys.filter { isKey(it) }) {
            val kept = entries(config[key]).mapNotNull {
                val entry = it as? Map<*, *> ?: return@mapNotNull it
                val value = entry["backend"]
                val left: Any? = when {
                    value == backend -> null
                    value is List<*> -> value.filter { b -> b != backend }.ifEmpty { null }
                    else -> return@mapNotNull it
                }
                if (left == null) return@mapNotNull null
                LinkedHashMap<String, Any?>().also { copy ->
                    entry.forEach { (k, v) -> if (k != "autosel") copy[k.toString()] = v }
                    copy["backend"] = left
                }
            }
            if (kept.isEmpty()) config.remove(key) else config[key] = kept
        }
    }

    /** The family that fits an image by its name, or null. */
    fun kindOf(image: String): PersistKind? = when (OsName.of(image)) {
        "ubuntu", "mint", "zorin" -> PersistKind.UBUNTU
        "kali" -> PersistKind.KALI
        "arch" -> PersistKind.ARCH
        else -> image.lowercase().let {
            when {
                "clonezilla" in it -> PersistKind.KALI
                it.startsWith("mx-") || it.startsWith("mx_") -> PersistKind.MX
                "elementary" in it -> PersistKind.UBUNTU
                else -> null
            }
        }
    }

    fun read(volume: ExFatEditor): Map<String, String> = pairs(VentoyTheme.config(volume))

    fun set(volume: ExFatEditor, image: String, backend: String?) {
        val config = VentoyTheme.config(volume)
        change(config, image, backend)
        VentoyTheme.save(volume, config)
    }

    fun delete(volume: ExFatEditor, fileName: String) {
        val config = VentoyTheme.config(volume)
        val before = Json.write(config)
        forget(config, "/$fileName")
        if (Json.write(config) != before) VentoyTheme.save(volume, config)
        volume.delete(fileName)
    }

    /** The label of the filesystem inside a file of the drive, or null. */
    fun labelOf(volume: ExFatEditor, fileName: String): String? {
        val file = volume.open(fileName)
        if (file.size < 2048) return null
        val head = ByteArray(2048)
        file.read(0, head, 0, head.size)
        return ExtImage.label(head)
    }

    /** Makes a new persistence file of [size] bytes in one piece. */
    fun create(volume: ExFatEditor, fileName: String, size: Long, kind: PersistKind, progress: Progress,
               onBytes: (done: Long, total: Long) -> Unit = { _, _ -> }) {
        volume.addSparse(fileName, size, ExtImage.build(size, kind.label, kind.config), progress, onBytes)
    }
}
