package com.yawstar.bootrix

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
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

/** Bottom sheet shown after a successful flash: what to do next on the PC. */
object ReadySheet {
    // Common defaults; individual models can differ.
    private val bootKeys = listOf(
        "Acer" to "F12", "ASRock" to "F11", "ASUS laptop" to "Esc", "ASUS desktop board" to "F8",
        "Dell" to "F12", "Gigabyte" to "F12", "HP" to "Esc, then F9", "Lenovo" to "F12 (or the Novo button)",
        "MSI" to "F11", "Samsung" to "Esc or F10", "Toshiba" to "F12", "Intel Mac" to "hold Option (Alt)"
    )

    fun show(activity: Activity, result: FlashResult, onEject: () -> Unit): Dialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val white = Color.WHITE
        val silver = Color.parseColor("#C0C7D1")
        val primary = Color.parseColor("#6366F1")
        val cyan = Color.parseColor("#22D3EE")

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
            setTextColor(white)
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
            text(activity.getString(R.string.ready_written, result.isoName), 14f, silver),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        )
        if (result.verifySkipped) body.addView(text(activity.getString(R.string.ready_unverified), 13f, Color.parseColor("#FBBF24")))

        fun step(number: Int, label: String, extra: Button? = null) {
            val row = LinearLayout(activity)
            val badge = text(number.toString(), 14f).apply {
                gravity = Gravity.CENTER
                background = shape(primary, 16)
            }
            row.addView(badge, LinearLayout.LayoutParams(dp(30), dp(30)))
            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            column.addView(text(label, 16f).apply { setPadding(0, dp(3), 0, 0) })
            if (extra != null) column.addView(extra, LinearLayout.LayoutParams(-2, dp(44)).apply { topMargin = dp(10) })
            row.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) })
            body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        }

        lateinit var keys: Button
        keys = pill(activity.getString(R.string.choose_brand), Color.parseColor("#313A5C")) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.choose_brand)
                .setItems(bootKeys.map { "${it.first}  —  ${it.second}" }.toTypedArray()) { _, i ->
                    keys.text = "${bootKeys[i].first}: ${bootKeys[i].second}"
                }
                .show()
        }
        step(1, activity.getString(R.string.next_eject), pill(activity.getString(R.string.eject), Color.parseColor("#313A5C"), onEject))
        step(2, activity.getString(R.string.next_plug))
        step(3, activity.getString(R.string.next_key), keys)
        step(4, activity.getString(if (result.uefiOnly) R.string.next_choose_uefi else R.string.next_choose))
        body.addView(
            pill(activity.getString(R.string.done_button), primary) { dialog.dismiss() },
            LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(24) }
        )

        val scroll = ScrollView(activity).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1F2640"))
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
