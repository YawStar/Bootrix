package com.yawstar.bootrix

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

private const val HOME = 0
private const val MODE = 1
private const val THEME = 2
private const val LANGUAGE = 3

/** Settings with three sub pages: display mode, app theme and language. */
class SettingsActivity : Activity() {
    private lateinit var p: Palette
    private var page = HOME

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Settings.localized(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        p = applyAppearance()
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getInt("page") ?: HOME
        show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", page)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page == HOME) finish() else open(HOME)
    }

    private fun open(target: Int) {
        page = target
        show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: CharSequence, size: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
    }

    private fun tappable(view: View, onClick: () -> Unit) {
        view.background = RippleDrawable(
            ColorStateList.valueOf(p.button), null, ColorDrawable(-1)
        )
        view.setOnClickListener { onClick() }
    }

    private fun modeNames() = listOf(R.string.system_default, R.string.mode_light, R.string.mode_dark).map { getString(it) }
    private fun languageNames() = listOf(getString(R.string.system_default), "English", "မြန်မာ")

    private fun show() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(24))
        }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            imageTintList = ColorStateList.valueOf(p.text)
            contentDescription = getString(R.string.back)
            // Round ripple around the arrow, as in the system toolbar.
            background = RippleDrawable(ColorStateList.valueOf(p.button), null,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(-1) })
            setOnClickListener { onBackPressed() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8); rightMargin = dp(16) })
        val title = when (page) {
            MODE -> R.string.display_mode
            THEME -> R.string.app_theme
            LANGUAGE -> R.string.language
            else -> R.string.settings
        }
        bar.addView(text(getString(title), 22f, p.text).apply { typeface = Typeface.DEFAULT_BOLD })
        bar.minimumHeight = dp(64)
        body.addView(bar)

        when (page) {
            HOME -> {
                section(body, R.string.appearance)
                entry(body, R.string.display_mode, modeNames()[Settings.mode(this)]) { open(MODE) }
                entry(body, R.string.app_theme, THEMES[Settings.theme(this)].name) { open(THEME) }
                entry(body, R.string.language, languageNames()[Settings.language(this)]) { open(LANGUAGE) }
            }
            MODE -> choices(body, modeNames(), Settings.mode(this), "mode")
            LANGUAGE -> choices(body, languageNames(), Settings.language(this), "language")
            THEME -> themeGrid(body)
        }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(p.bg)
            addView(body)
        })
    }

    private fun section(body: LinearLayout, title: Int) {
        body.addView(text(getString(title), 14f, p.accent).apply { setPadding(dp(24), dp(20), dp(24), dp(4)) })
    }

    private fun entry(body: LinearLayout, title: Int, value: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(14), dp(24), dp(14))
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(text(getString(title), 17f, p.text))
        column.addView(text(value, 14f, p.muted))
        row.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text("›", 24f, p.muted))
        tappable(row, onClick)
        body.addView(row)
    }

    private fun choices(body: LinearLayout, names: List<String>, selected: Int, key: String) {
        names.forEachIndexed { i, name ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(24), dp(18), dp(24), dp(18))
            }
            row.addView(text(name, 17f, p.text), LinearLayout.LayoutParams(0, -2, 1f))
            if (i == selected) row.addView(text("✓", 20f, p.accent))
            tappable(row) { choose(key, i) }
            body.addView(row)
        }
    }

    private fun choose(key: String, value: Int) {
        Settings.set(this, key, value)
        recreate()
    }

    private fun themeGrid(body: LinearLayout) {
        val selected = Settings.theme(this)
        var row = LinearLayout(this)
        THEMES.forEachIndexed { i, spec ->
            if (i % 2 == 0) {
                row = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), 0) }
                body.addView(row)
            }
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(10), dp(8), dp(6))
            }
            tile.addView(Preview(this, Palette(spec, p.light), i == selected), LinearLayout.LayoutParams(-1, dp(140)))
            tile.addView(text(if (i == selected) "${spec.name}  ✓" else spec.name, 15f,
                if (i == selected) p.accent else p.text).apply {
                setPadding(dp(4), dp(8), 0, 0)
                if (i == selected) typeface = Typeface.DEFAULT_BOLD
            })
            tappable(tile) { choose("theme", i) }
            row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    /** A tiny picture of the main screen in one theme. */
    private class Preview(context: Context, val c: Palette, val selected: Boolean) : View(context) {
        private val d = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        private fun box(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawRoundRect(l, t, r, b, radius, radius, paint)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            box(canvas, 0f, 0f, w, h, 16 * d, c.bg)
            box(canvas, 12 * d, 12 * d, 26 * d, 24 * d, 6 * d, c.accent)
            box(canvas, 34 * d, 15 * d, w * 0.55f, 21 * d, 3 * d, c.text)
            box(canvas, 12 * d, 34 * d, w - 12 * d, h - 14 * d, 10 * d, c.card)
            box(canvas, 22 * d, 46 * d, w * 0.6f, 53 * d, 3 * d, c.text)
            box(canvas, 22 * d, 62 * d, w * 0.75f, 68 * d, 3 * d, c.muted)
            box(canvas, 22 * d, h - 50 * d, w * 0.55f, h - 28 * d, 11 * d, c.primary)
            box(canvas, w * 0.6f, h - 50 * d, w - 24 * d, h - 28 * d, 11 * d, c.button)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (selected) 3 * d else d
            paint.color = if (selected) c.accent else c.track
            val half = paint.strokeWidth / 2
            canvas.drawRoundRect(half, half, w - half, h - half, 16 * d, 16 * d, paint)
        }
    }
}
