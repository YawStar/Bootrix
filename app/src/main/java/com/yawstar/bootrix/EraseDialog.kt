package com.yawstar.bootrix

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.Window
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Last warning before a drive is erased. The action stays disabled until the box is ticked. */
object EraseDialog {
    fun show(activity: Activity, title: Int, action: Int, drive: String, detail: String?, onConfirm: () -> Unit): Dialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val silver = Color.parseColor("#C0C7D1")
        val danger = Color.parseColor("#F87171")
        val cyan = Color.parseColor("#22D3EE")
        val muted = Color.parseColor("#6B7280")

        fun text(s: CharSequence, size: Float, color: Int) = TextView(activity).apply {
            text = s
            textSize = size
            setTextColor(color)
        }
        fun flat(label: Int, onClick: () -> Unit) = Button(activity).apply {
            setText(label)
            isAllCaps = false
            textSize = 15f
            stateListAnimator = null
            setPadding(dp(16), 0, dp(16), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null,
                GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(24).toFloat() })
            setOnClickListener { onClick() }
        }

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(14))
        }
        fun add(view: android.view.View, top: Int) =
            body.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })

        add(text("⚠", 36f, danger).apply { gravity = Gravity.CENTER }, 0)
        add(text(activity.getString(title), 22f, Color.WHITE).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }, 8)
        add(text(drive, 15f, cyan), 18)
        if (detail != null) add(text(detail, 14f, Color.WHITE), 8)
        add(text(activity.getString(R.string.erase_warning), 14f, silver), 12)

        val understood = CheckBox(activity).apply {
            setText(R.string.erase_understand)
            textSize = 14f
            setTextColor(Color.WHITE)
            buttonTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(cyan, silver)
            )
            setPadding(dp(10), dp(8), 0, dp(8))
        }
        add(understood, 14)

        val confirm = flat(action) { dialog.dismiss(); onConfirm() }.apply {
            isEnabled = false
            setTextColor(muted)
        }
        understood.setOnCheckedChangeListener { _, checked ->
            confirm.isEnabled = checked
            confirm.setTextColor(if (checked) danger else muted)
        }
        val buttons = LinearLayout(activity).apply { gravity = Gravity.END }
        buttons.addView(flat(android.R.string.cancel) { dialog.dismiss() }.apply { setTextColor(cyan) })
        buttons.addView(confirm)
        add(buttons, 10)

        val scroll = ScrollView(activity).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#252D4A"))
                cornerRadius = dp(24).toFloat()
            }
            addView(body)
        }
        dialog.setContentView(scroll)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        val width = minOf(activity.resources.displayMetrics.widthPixels - dp(40), dp(420))
        dialog.window?.setLayout(width, -2)
        return dialog
    }
}
