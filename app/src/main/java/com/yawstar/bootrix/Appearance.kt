package com.yawstar.bootrix

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import java.util.Locale

/** Saved choices from the Settings page. */
object Settings {
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun mode(c: Context) = prefs(c).getInt("mode", 0).coerceIn(0, 2) // system, light, dark
    fun theme(c: Context) = prefs(c).getInt("theme", 0).coerceIn(0, THEMES.lastIndex)
    fun language(c: Context) = prefs(c).getInt("language", 0).coerceIn(0, 2) // system, en, my

    fun isoGrid(c: Context) = prefs(c).getInt("isoGrid", 0) == 1

    fun set(c: Context, key: String, value: Int) = prefs(c).edit().putInt(key, value).apply()

    /** Changes when any choice changes, so that an open screen knows to rebuild. */
    fun signature(c: Context) = "${mode(c)}/${theme(c)}/${language(c)}/${VentoyStore.selected(c).version}"

    /** The context to read strings from, honouring the language choice. */
    fun localized(base: Context): Context {
        val tag = when (language(base)) { 1 -> "en"; 2 -> "my"; else -> return base }
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return base.createConfigurationContext(config)
    }

    fun isLight(c: Context) = when (mode(c)) {
        1 -> true
        2 -> false
        else -> c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK !=
            Configuration.UI_MODE_NIGHT_YES
    }
}

class ThemeSpec(
    val name: String, primary: String, accentDark: String, accentLight: String,
    bgDark: String, cardDark: String, bgLight: String
) {
    val primary = Color.parseColor(primary)
    val accentDark = Color.parseColor(accentDark)
    val accentLight = Color.parseColor(accentLight)
    val bgDark = Color.parseColor(bgDark)
    val cardDark = Color.parseColor(cardDark)
    val bgLight = Color.parseColor(bgLight)
}

val THEMES = listOf(
    ThemeSpec("YawStar", "#6366F1", "#22D3EE", "#0E7490", "#161B2E", "#1F2640", "#F3F4FB"),
    ThemeSpec("Slate", "#4A7BD0", "#A8C7FA", "#1D4ED8", "#1B1C20", "#2F3138", "#F4F5F7"),
    ThemeSpec("Neon", "#0E8F9A", "#4DD8E0", "#0F766E", "#0D0F1C", "#1E2136", "#EFF9FA"),
    ThemeSpec("Terminal", "#1F8A52", "#4ADE80", "#15803D", "#08120A", "#152216", "#F0F8F1"),
    ThemeSpec("Nebula", "#8B5CF6", "#D3BCFD", "#6D28D9", "#15111C", "#332D3C", "#F7F4FD"),
    ThemeSpec("Sunset", "#C8553D", "#FFB59D", "#B4432B", "#1C110D", "#3D2D29", "#FDF3EF"),
    ThemeSpec("Sakura", "#C2457A", "#FFB0C8", "#AD2E66", "#1C1014", "#3D2C32", "#FDF2F6"),
    ThemeSpec("Espresso", "#96704C", "#E6C2A4", "#7C5533", "#1A130F", "#3A312A", "#F9F5F0")
)

/** Every colour the screens use. */
class Palette(spec: ThemeSpec, val light: Boolean) {
    val bg = if (light) spec.bgLight else spec.bgDark
    val card = if (light) Color.WHITE else spec.cardDark
    val primary = spec.primary
    val accent = if (light) spec.accentLight else spec.accentDark
    val text = Color.parseColor(if (light) "#111827" else "#FFFFFF")
    val muted = Color.parseColor(if (light) "#4B5563" else "#C0C7D1")
    val button = mix(card, primary, if (light) 0.16f else 0.28f)
    val banner = mix(bg, primary, if (light) 0.18f else 0.38f)
    val track = mix(bg, muted, 0.22f)
    val danger = Color.parseColor(if (light) "#DC2626" else "#F87171")
    val warn = Color.parseColor(if (light) "#B45309" else "#FBBF24")

    /** Readable text on top of [color]. */
    fun on(color: Int) = if (color == primary) Color.WHITE else text

    companion object {
        fun of(c: Context) = Palette(THEMES[Settings.theme(c)], Settings.isLight(c))

        fun mix(a: Int, b: Int, t: Float): Int {
            fun ch(x: Int, y: Int) = (x + (y - x) * t).toInt()
            return Color.rgb(
                ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b))
            )
        }
    }
}

/** Call before building any view. */
fun Activity.applyAppearance(): Palette {
    val p = Palette.of(this)
    setTheme(if (p.light) R.style.Theme_Bootrix_Light else R.style.Theme_Bootrix)
    window.statusBarColor = p.bg
    window.navigationBarColor = p.bg
    window.decorView.setBackgroundColor(p.bg)
    // Some phones (MIUI among them) darken light screens themselves when the system is dark.
    if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
    return p
}
