package com.yawstar.bootrix.core

/** A boot menu theme that the app can put on a Ventoy drive. */
class BootTheme(val id: String, val title: String, val accent: String, val item: String, val selected: String)

/**
 * Boot menu themes, through Ventoy's theme plugin: the files go to /ventoy/theme/ on
 * the image partition and /ventoy/ventoy.json names the one to use. Other settings
 * in that file are kept.
 */
object VentoyTheme {
    /** The theme built from a picture of the user. */
    const val PHOTO = "photo"

    val ALL = listOf(
        BootTheme("yawstar", "YawStar", "#22D3EE", "#C0C7D1", "#FFFFFF"),
        BootTheme("midnight", "Midnight", "#22D3EE", "#9FB8C8", "#FFFFFF"),
        BootTheme("terminal", "Terminal", "#4ADE80", "#9BD8AC", "#FFFFFF"),
        BootTheme("aubergine", "Aubergine", "#F58A52", "#E4C7D9", "#FFFFFF"),
        BootTheme("blueprint", "Blueprint", "#9CD3FF", "#CBE6FF", "#FFFFFF"),
        BootTheme("console", "Console", "#FFB000", "#D9A441", "#FFFFFF"),
        BootTheme("glacier", "Glacier", "#7FCBF5", "#C3DDEE", "#FFFFFF"),
        BootTheme("mint", "Mint", "#6EE7B7", "#BFE8D5", "#FFFFFF"),
        BootTheme("paper", "Paper", "#8A3B12", "#2B2620", "#FFFFFF"),
        // The user's own picture; the app prepares its background.
        BootTheme(PHOTO, "Custom image", "#22D3EE", "#E5E7EB", "#FFFFFF")
    )

    /** What [current] says for a theme that did not come from this app. */
    const val CUSTOM = "custom"

    private const val CONFIG = "/ventoy/ventoy.json"
    private fun folder(id: String) = "/ventoy/theme/bootrix_$id"

    private fun config(volume: ExFatEditor): LinkedHashMap<String, Any?> {
        val bytes = volume.read(CONFIG, 1 shl 20) ?: return LinkedHashMap()
        val parsed = try {
            Json.parse(String(bytes, Charsets.UTF_8))
        } catch (e: BootrixException) {
            null
        }
        // Writing over a file that cannot be understood would lose the user's settings.
        @Suppress("UNCHECKED_CAST")
        return parsed as? LinkedHashMap<String, Any?>
            ?: throw BootrixException("ventoy/ventoy.json on the drive is not valid. Fix or delete it on a PC first")
    }

    /** "" for Ventoy's own menu, the id of one of [ALL], or [CUSTOM]. */
    fun current(volume: ExFatEditor): String {
        val theme = config(volume)["theme"] as? Map<*, *> ?: return ""
        val file = theme["file"] ?: return ""
        return ALL.firstOrNull { file == folder(it.id) + "/theme.txt" }?.id ?: CUSTOM
    }

    /** Applies [theme], or goes back to Ventoy's own menu when it is null. */
    fun apply(volume: ExFatEditor, theme: BootTheme?, background: ByteArray?, select: ByteArray?) {
        val config = config(volume)
        // theme_legacy, theme_uefi and the like would override the choice.
        config.keys.removeAll { it == "theme" || it.startsWith("theme_") }
        if (theme != null) {
            val folder = folder(theme.id)
            volume.put("$folder/background.png", background!!)
            volume.put("$folder/select_c.png", select!!)
            volume.put("$folder/theme.txt", text(theme).toByteArray())
            config["theme"] = linkedMapOf<String, Any?>(
                "file" to "$folder/theme.txt",
                "gfxmode" to "1024x768",
                "display_mode" to "GUI",
                "ventoy_left" to "10%",
                "ventoy_top" to "84%",
                "ventoy_color" to theme.accent
            )
        }
        // Last, so that the menu never names files that are not there yet.
        volume.put(CONFIG, (Json.write(config) + "\n").toByteArray())
    }

    private fun label(left: String, top: String, text: String, color: String) =
        "+ hbox { left = $left top = $top width = 10% height = 25\n" +
            "    + label { text = \"$text\" color = \"$color\" align = \"left\" }\n}\n"

    fun text(t: BootTheme): String = buildString {
        append("desktop-image: \"background.png\"\n")
        append("title-text: \" \"\n")
        append("message-color: \"${t.item}\"\n\n")
        append("+ boot_menu {\n")
        append("    left = 10%\n    width = 80%\n    top = 30%\n    height = 50%\n")
        append("    item_color = \"${t.item}\"\n    selected_item_color = \"${t.selected}\"\n")
        append("    selected_item_pixmap_style = \"select_*.png\"\n")
        append("    item_height = 30\n    item_spacing = 4\n    item_padding = 6\n    item_icon_space = 0\n")
        append("    scrollbar = true\n    scrollbar_width = 8\n}\n\n")
        append("+ progress_bar {\n    id = \"__timeout__\"\n    text = \"@TIMEOUT_NOTIFICATION_SHORT@\"\n")
        append("    left = 80%\n    width = 10%\n    top = 84%\n    text_color = \"${t.accent}\"\n}\n\n")
        // Ventoy's key help and the notes about its boot modes.
        append(label("10%", "90%", "@VTOY_HOTKEY_TIP@", t.accent))
        append(label("55%", "8%", "@VTOY_ISO_UEFI_DRV@", t.accent))
        append(label("55%", "8%+25", "@VTOY_MEM_DISK@", t.accent))
        append(label("55%", "8%+50", "@VTOY_ISO_RAW@", t.accent))
        append(label("55%", "8%+75", "@VTOY_GRUB2_MODE@", t.accent))
        append(label("55%", "8%+100", "@VTOY_WIMBOOT_MODE@", t.accent))
    }
}
