package com.yawstar.bootrix

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.yawstar.bootrix.core.Checksums
import com.yawstar.bootrix.core.RandomSource
import com.yawstar.bootrix.core.formatSize
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A card that hashes a file with a progress bar that can be stopped, then lists
 * the values to copy or to compare with the maker's. [onChanged] is called when
 * the reading ends or the card goes away.
 */
class ChecksumCard(
    private val activity: Activity,
    private val p: Palette,
    private val onChanged: () -> Unit
) : LinearLayout(activity) {
    /** Set while a file is being read; setting it to true ends that run. */
    private var stop: AtomicBoolean? = null
    private var file: String? = null

    val showing get() = visibility == View.VISIBLE
    val computing get() = stop != null

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply { setColor(p.bg); cornerRadius = dp(12).toFloat() }
        setPadding(dp(14), dp(6), dp(8), dp(14))
        visibility = View.GONE
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun start(uri: Uri) = start(null) { _, hash -> UriSource.open(activity, uri).use { hash(it) } }

    /**
     * [read] opens the file, gives it to hash and closes it again; it runs on its own
     * thread. [file] is named on the card when it is not obvious which one is read.
     */
    fun start(
        file: String?,
        read: (stopped: () -> Boolean, hash: (RandomSource) -> Map<String, String>?) -> Map<String, String>?
    ) {
        clear()
        val cancel = AtomicBoolean(false)
        stop = cancel
        visibility = View.VISIBLE
        this.file = file
        header(R.string.checksum_reading, R.string.checksum_stop)
        val bar = SlimProgressBar(activity, p)
        bar.setRunning(true)
        addView(bar, LayoutParams(-1, -2).apply { rightMargin = dp(6) })
        val amount = label("0%", 13f, p.muted)
        addView(amount)

        Thread {
            val result = runCatching {
                read({ cancel.get() }) { src ->
                    var shown = 0L
                    Checksums.compute(src) { pos ->
                        val now = SystemClock.uptimeMillis()
                        if (now - shown >= 200) {
                            shown = now
                            val total = src.size
                            activity.runOnUiThread {
                                if (stop !== cancel) return@runOnUiThread
                                bar.setFraction(pos.toFloat() / total)
                                amount.text = activity.getString(
                                    R.string.checksum_progress,
                                    (pos * 100 / total).toInt(), formatSize(pos), formatSize(total)
                                )
                            }
                        }
                        !cancel.get()
                    }
                }
            }
            activity.runOnUiThread {
                // A stopped or replaced run has nothing left to say.
                if (stop !== cancel) return@runOnUiThread
                stop = null
                result.onSuccess { found -> if (found != null) showValues(found) }
                    .onFailure { showError(it.message ?: it.toString()) }
                onChanged()
            }
        }.start()
    }

    /** Stops any reading and takes the card away. */
    fun clear() {
        stop?.set(true)
        stop = null
        removeAllViews()
        visibility = View.GONE
    }

    private fun close() {
        clear()
        onChanged()
    }

    private fun showValues(hashes: Map<String, String>) {
        removeAllViews()
        header(R.string.checksum_result, R.string.close)
        hashes.forEach { (name, value) ->
            val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(
                label(name, 13f, p.text).apply { typeface = Typeface.DEFAULT_BOLD },
                LayoutParams(0, -2, 1f)
            )
            row.addView(icon(R.drawable.ic_copy, activity.getString(R.string.checksum_copy, name)) {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(name, value))
                Toast.makeText(activity, activity.getString(R.string.checksum_copied, name), Toast.LENGTH_SHORT).show()
            }, LayoutParams(dp(40), dp(40)))
            addView(row)
            val box = label(value, 12f, p.text).apply {
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply { setColor(p.card); cornerRadius = dp(8).toFloat() }
            }
            addView(box, LayoutParams(-1, -2).apply { rightMargin = dp(6) })
        }

        val input = EditText(activity).apply {
            hint = activity.getString(R.string.checksum_hint)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(p.text)
            setHintTextColor(p.muted)
            backgroundTintList = ColorStateList.valueOf(p.muted)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val verdict = label("", 15f, p.accent).apply { typeface = Typeface.DEFAULT_BOLD }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val pasted = input.text.toString()
                val hit = Checksums.match(hashes, pasted)
                verdict.text = when {
                    pasted.isBlank() -> ""
                    hit != null -> activity.getString(R.string.checksum_match, hit)
                    else -> activity.getString(R.string.checksum_differs)
                }
                verdict.setTextColor(if (hit != null) p.accent else p.danger)
            }
        })
        addView(input, LayoutParams(-1, -2).apply { topMargin = dp(10); rightMargin = dp(6) })
        addView(verdict)
    }

    private fun showError(message: String) {
        removeAllViews()
        header(R.string.checksum_result, R.string.close)
        addView(label(message, 13f, p.danger))
    }

    private fun header(title: Int, closeLabel: Int) {
        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_fingerprint)
            imageTintList = ColorStateList.valueOf(p.accent)
        }, LayoutParams(dp(20), dp(20)))
        row.addView(
            label(activity.getString(title), 14f, p.text).apply { typeface = Typeface.DEFAULT_BOLD },
            LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) }
        )
        row.addView(
            icon(R.drawable.ic_close, activity.getString(closeLabel)) { close() },
            LayoutParams(dp(44), dp(44))
        )
        addView(row)
        file?.let { addView(label(it, 12f, p.muted)) }
    }

    private fun label(s: CharSequence, size: Float, color: Int) = TextView(activity).apply {
        text = s
        textSize = size
        setTextColor(color)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun icon(drawable: Int, description: String, onClick: () -> Unit) = ImageButton(activity).apply {
        setImageResource(drawable)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(10), dp(10), dp(10), dp(10))
        imageTintList = ColorStateList.valueOf(p.muted)
        contentDescription = description
        background = RippleDrawable(
            ColorStateList.valueOf(if (p.light) 0x33000000 else 0x6EFFFFFF), null, null
        )
        setOnClickListener { onClick() }
    }
}
