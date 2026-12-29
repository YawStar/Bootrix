package com.yawstar.bootrix.core

import java.security.MessageDigest

/** What the boot menu settings page can change. "" and false mean Ventoy's own default. */
data class MenuSettings(
    val language: String = "",
    val keyboard: String = "",
    val resolution: String = "",
    /** Seconds until an image starts by itself; 0 is off. */
    val autoBoot: Int = 0,
    /** Path of the image that auto-boot starts, "" for the first one. */
    val autoImage: String = "",
    val treeView: Boolean = false,
    val skipModeMenu: Boolean = false,
    val hideDotFiles: Boolean = false,
    val caseSensitive: Boolean = false,
    val textMode: Boolean = false,
    val hasPassword: Boolean = false,
    /** By path such as "/name.iso". */
    val hidden: Set<String> = emptySet(),
    val names: Map<String, String> = emptyMap(),
    val tips: Map<String, String> = emptyMap()
)

/**
 * Ventoy's plugin settings in /ventoy/ventoy.json. Only what the app manages is
 * changed; everything else in the file is kept as it was.
 */
object BootMenu {
    val LANGUAGES = listOf(
        "en_US", "ar_AR", "bn_BN", "cs_CZ", "de_DE", "el_GR", "es_ES", "fa_IR", "fr_FR", "hi_HI",
        "hr_HR", "hu_HU", "id_ID", "it_IT", "ja_JP", "ka_GE", "ko_KR", "pl_PL", "pt_BR", "pt_PT",
        "ru_RU", "sl_SI", "sr_RS", "ta_IN", "tr_TR", "uk_UA", "vi_VN", "zh_CN", "zh_TW"
    )
    val KEYBOARDS = listOf(
        "QWERTY_USA", "AZERTY", "CZECH_QWERTY", "CZECH_QWERTZ", "DANISH", "DVORAK_USA", "FRENCH",
        "GERMAN", "ITALIANO", "JAPAN_106", "LATIN_USA", "PORTU_BRAZIL", "QWERTY_UK", "QWERTZ",
        "QWERTZ_HUN", "QWERTZ_SLOV_CROAT", "SPANISH"
    )
    val RESOLUTIONS = listOf("800x600", "1024x768", "1280x720", "1280x1024", "1920x1080", "max")

    private val KEYS = listOf(
        "VTOY_MENU_LANGUAGE", "VTOY_DEFAULT_KBD_LAYOUT", "VTOY_MENU_TIMEOUT", "VTOY_DEFAULT_IMAGE",
        "VTOY_DEFAULT_MENU_MODE", "VTOY_SECONDARY_BOOT_MENU", "VTOY_FILT_DOT_UNDERSCORE_FILE",
        "VTOY_SORT_CASE_SENSITIVE"
    )

    private fun map(value: Any?): Map<*, *> = value as? Map<*, *> ?: emptyMap<Any, Any>()
    private fun list(value: Any?): List<*> = value as? List<*> ?: emptyList<Any>()

    fun read(volume: ExFatEditor): MenuSettings = from(VentoyTheme.config(volume))

    fun from(config: Map<String, Any?>): MenuSettings {
        val control = HashMap<String, String>()
        list(config["control"]).forEach { one -> map(one).forEach { (k, v) -> control[k.toString()] = v.toString() } }
        val theme = map(config["theme"])
        fun texts(entries: List<*>, key: String) = entries.map { map(it) }.mapNotNull {
            val image = it["image"] as? String ?: return@mapNotNull null
            val text = it[key] as? String ?: return@mapNotNull null
            image to text
        }.toMap()
        val gfx = theme["gfxmode"] as? String ?: ""
        return MenuSettings(
            language = control["VTOY_MENU_LANGUAGE"].orEmpty(),
            keyboard = control["VTOY_DEFAULT_KBD_LAYOUT"].orEmpty(),
            resolution = if (gfx == "1024x768") "" else gfx,
            autoBoot = control["VTOY_MENU_TIMEOUT"]?.toIntOrNull() ?: 0,
            autoImage = control["VTOY_DEFAULT_IMAGE"].orEmpty(),
            treeView = control["VTOY_DEFAULT_MENU_MODE"] == "1",
            skipModeMenu = control["VTOY_SECONDARY_BOOT_MENU"] == "0",
            hideDotFiles = control["VTOY_FILT_DOT_UNDERSCORE_FILE"] == "1",
            caseSensitive = control["VTOY_SORT_CASE_SENSITIVE"] == "1",
            textMode = theme["display_mode"] == "CLI",
            hasPassword = map(config["password"])["bootpwd"] != null,
            hidden = list(config["image_blacklist"]).filterIsInstance<String>().toSet(),
            names = texts(list(config["menu_alias"]), "alias"),
            tips = texts(list(map(config["menu_tip"])["tips"]), "tip")
        )
    }

    /** Characters that would end a string early in Ventoy's menu script are dropped. */
    fun clean(text: String) = text.filter { it >= ' ' && it !in "\"\\\$" }.trim().take(120)

    /** A boot password is typed on a US keyboard at the PC. */
    fun usable(password: String) = password.length in 1..32 && password.all { it.code in 33..126 }

    private fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /**
     * Writes [s]. [images] are the paths of the images the page showed: entries for
     * other files and folders are someone else's and stay. [password] is a new boot
     * password, or null to keep or remove the old one according to [MenuSettings.hasPassword].
     */
    fun write(volume: ExFatEditor, s: MenuSettings, images: List<String>, password: String?) {
        val config = VentoyTheme.config(volume)
        change(config, s, images, password)
        VentoyTheme.save(volume, config)
    }

    fun change(config: LinkedHashMap<String, Any?>, s: MenuSettings, images: List<String>, password: String?) {
        fun put(key: String, value: Any?, empty: Boolean) { if (empty) config.remove(key) else config[key] = value }

        val wanted = linkedMapOf(
            "VTOY_MENU_LANGUAGE" to s.language,
            "VTOY_DEFAULT_KBD_LAYOUT" to s.keyboard,
            "VTOY_MENU_TIMEOUT" to if (s.autoBoot > 0) s.autoBoot.toString() else "",
            "VTOY_DEFAULT_IMAGE" to if (s.autoBoot > 0) s.autoImage else "",
            "VTOY_DEFAULT_MENU_MODE" to if (s.treeView) "1" else "",
            "VTOY_SECONDARY_BOOT_MENU" to if (s.skipModeMenu) "0" else "",
            "VTOY_FILT_DOT_UNDERSCORE_FILE" to if (s.hideDotFiles) "1" else "",
            "VTOY_SORT_CASE_SENSITIVE" to if (s.caseSensitive) "1" else ""
        )
        // control_uefi and the like would override the choice, so our keys leave them too.
        for (name in config.keys.filter { it == "control" || it.startsWith("control_") }.ifEmpty { listOf("control") }) {
            val kept = list(config[name]).filter { one -> map(one).keys.none { it in KEYS } }.toMutableList()
            if (name == "control") wanted.forEach { (k, v) -> if (v.isNotEmpty()) kept.add(linkedMapOf(k to v)) }
            put(name, kept, kept.isEmpty())
        }

        val theme = LinkedHashMap<String, Any?>()
        map(config["theme"]).forEach { (k, v) -> theme[k.toString()] = v }
        when {
            s.resolution.isNotEmpty() -> theme["gfxmode"] = s.resolution
            theme["file"] != null -> theme["gfxmode"] = "1024x768"
            else -> theme.remove("gfxmode")
        }
        when {
            s.textMode -> theme["display_mode"] = "CLI"
            theme["file"] != null -> theme["display_mode"] = "GUI"
            else -> theme.remove("display_mode")
        }
        put("theme", theme, theme.isEmpty())

        val hidden = list(config["image_blacklist"]).filter { it !in images } + images.filter { it in s.hidden }
        put("image_blacklist", hidden, hidden.isEmpty())

        fun entries(old: List<*>, key: String, values: Map<String, String>) =
            old.filter { map(it)["image"] !in images } + images.mapNotNull { image ->
                val text = clean(values[image].orEmpty())
                if (text.isEmpty()) null else linkedMapOf("image" to image, key to text)
            }
        val aliases = entries(list(config["menu_alias"]), "alias", s.names)
        put("menu_alias", aliases, aliases.isEmpty())

        val tip = LinkedHashMap<String, Any?>()
        map(config["menu_tip"]).forEach { (k, v) -> tip[k.toString()] = v }
        val tips = entries(list(tip["tips"]), "tip", s.tips)
        tip["tips"] = tips
        put("menu_tip", tip, tips.isEmpty())
        VentoyTheme.placeTips(config)

        val passwords = LinkedHashMap<String, Any?>()
        map(config["password"]).forEach { (k, v) -> passwords[k.toString()] = v }
        if (password != null) passwords["bootpwd"] = "md5#" + md5(password)
        else if (!s.hasPassword) passwords.remove("bootpwd")
        put("password", passwords, passwords.isEmpty())
    }
}
