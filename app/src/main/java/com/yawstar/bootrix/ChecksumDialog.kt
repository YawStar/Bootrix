package com.yawstar.bootrix

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Typeface
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.yawstar.bootrix.core.Checksums

/** Hashes the chosen ISO and compares it with the value published by its maker. */
object ChecksumDialog {
    fun show(activity: Activity, p: Palette, uri: Uri, name: String): Dialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val input = EditText(activity).apply {
            hint = activity.getString(R.string.checksum_hint)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val verdict = TextView(activity).apply { textSize = 15f; typeface = Typeface.DEFAULT_BOLD }
        val values = TextView(activity).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            text = activity.getString(R.string.checksum_working, 0)
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(values)
            addView(input)
            addView(verdict)
        }

        var hashes: Map<String, String>? = null
        fun compare() {
            val found = hashes ?: return
            val pasted = input.text.toString()
            val hit = Checksums.match(found, pasted)
            verdict.text = when {
                pasted.isBlank() -> ""
                hit != null -> activity.getString(R.string.checksum_match, hit)
                else -> activity.getString(R.string.checksum_differs)
            }
            verdict.setTextColor(if (hit != null) p.accent else p.danger)
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = compare()
        })

        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val dialog = AlertDialog.Builder(activity)
            .setTitle(name)
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener { stop.set(true) }
        dialog.show()

        Thread {
            val result = runCatching {
                UriSource.open(activity, uri).use { src ->
                    var shown = -1
                    Checksums.compute(src) { pos ->
                        val percent = (pos * 100 / src.size).toInt()
                        if (percent != shown) {
                            shown = percent
                            activity.runOnUiThread { if (hashes == null) values.text = activity.getString(R.string.checksum_working, percent) }
                        }
                        !stop.get()
                    }
                }
            }
            activity.runOnUiThread {
                result.onSuccess { found ->
                    if (found == null) return@onSuccess
                    hashes = found
                    values.text = found.entries.joinToString("\n\n") { "${it.key}\n${it.value}" }
                    compare()
                }.onFailure { values.text = it.message }
            }
        }.start()
        return dialog
    }
}
