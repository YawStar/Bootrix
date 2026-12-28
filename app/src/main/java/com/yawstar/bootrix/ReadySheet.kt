package com.yawstar.bootrix

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.graphics.drawable.InsetDrawable
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Bottom sheet shown after a successful write or copy: what to do next on the PC. */
object ReadySheet {
    /** [summary] says what was done, [choose] is the last step, [notes] are warnings under the summary. */
    fun show(
        activity: Activity, p: Palette, summary: String, choose: Int,
        notes: List<String> = emptyList(), onEject: () -> Unit
    ): Dialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val white = p.text
        val silver = p.muted
        val primary = p.primary
        val cyan = p.accent

        fun shape(color: Int, radius: Int) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
        fun text(s: String, size: Float, color: Int = white) = TextView(activity).apply {
            text = s
            textSize = size
            setTextColor(color)
        }
        fun pill(label: String, color: Int, onClick: () -> Unit) = Button(activity).apply {
            text = label
            isAllCaps = false
            setTextColor(p.on(color))
            stateListAnimator = null
            setPadding(dp(24), 0, dp(24), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x6EFFFFFF), shape(color, 24), null)
            setOnClickListener { onClick() }
        }

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        body.addView(
            android.view.View(activity).apply { background = shape(silver, 3) },
            LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL }
        )
        body.addView(
            text("✓  " + activity.getString(R.string.ready_title), 22f, cyan).apply { typeface = Typeface.DEFAULT_BOLD },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) }
        )
        body.addView(
            text(summary, 14f, silver),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        )
        notes.forEach { body.addView(text(it, 13f, p.warn)) }

        fun step(number: Int, label: String, extra: Button? = null, link: TextView? = null) {
            val row = LinearLayout(activity)
            val badge = text(number.toString(), 14f).apply {
                gravity = Gravity.CENTER
                setTextColor(p.on(primary))
                background = shape(primary, 16)
            }
            row.addView(badge, LinearLayout.LayoutParams(dp(30), dp(30)))
            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            column.addView(text(label, 16f).apply { setPadding(0, dp(3), 0, 0) })
            if (extra != null) column.addView(extra, LinearLayout.LayoutParams(-2, dp(44)).apply { topMargin = dp(10) })
            if (link != null) column.addView(link)
            row.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) })
            body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        }

        lateinit var keys: Button
        keys = pill(activity.getString(R.string.choose_brand), p.button) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.choose_brand_title)
                .setItems(BootKeys.ALL.map { "${it.maker}  —  ${it.boot}" }.toTypedArray()) { _, i ->
                    keys.text = "${BootKeys.ALL[i].maker}: ${BootKeys.ALL[i].boot}"
                }
                .show()
                .window?.setBackgroundDrawable(InsetDrawable(shape(p.card, 20), dp(16)))
        }
        val all = text(activity.getString(R.string.all_brands), 14f, cyan).apply {
            setPadding(dp(4), dp(10), dp(4), dp(6))
            setOnClickListener {
                activity.startActivity(Intent(activity, SettingsActivity::class.java).putExtra(EXTRA_BOOT_KEYS, true))
            }
        }
        step(1, activity.getString(R.string.next_eject), pill(activity.getString(R.string.eject), p.button, onEject))
        step(2, activity.getString(R.string.next_plug))
        step(3, activity.getString(R.string.next_key), keys, all)
        step(4, activity.getString(choose))
        body.addView(
            pill(activity.getString(R.string.done_button), primary) { dialog.dismiss() },
            LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(24) }
        )

        val scroll = ScrollView(activity).apply {
            background = GradientDrawable().apply {
                setColor(p.card)
                val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            addView(body)
        }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setGravity(Gravity.BOTTOM)
        }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return dialog
    }
}
