package com.yawstar.bootrix

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Thin rounded progress bar: filled part, a small gap, the remaining track and a
 * dot at the end. A highlight sweeps along the filled part so that it is visible
 * that the job is alive even when the percentage barely moves.
 */
class SlimProgressBar(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#333B5C") }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#22D3EE") }

    private var shown = 0f
    private var target = 0f
    private var move: ValueAnimator? = null
    private var sweep = 0f
    private val loop = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { sweep = it.animatedValue as Float; invalidate() }
    }

    /** [fraction] from 0 to 1. Moves smoothly forward and jumps back for a new stage. */
    fun setFraction(fraction: Float) {
        val value = fraction.coerceIn(0f, 1f)
        if (value == target) return
        move?.cancel()
        if (value < target) shown = value
        target = value
        move = ValueAnimator.ofFloat(shown, value).apply {
            duration = 400
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun setRunning(running: Boolean) {
        if (running && !loop.isStarted) loop.start()
        if (!running) loop.cancel()
    }

    override fun onDetachedFromWindow() {
        loop.cancel()
        move?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), (12 * density).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        fill.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            Color.parseColor("#6366F1"), Color.parseColor("#22D3EE"), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val thick = 6 * density
        val top = (height - thick) / 2
        val r = thick / 2
        val gap = 5 * density
        val done = if (shown <= 0f) 0f else maxOf(thick, w * shown)
        val rest = if (done == 0f) 0f else done + gap
        if (rest < w - thick) canvas.drawRoundRect(rest, top, w, top + thick, r, r, track)
        if (done > 0f) {
            canvas.drawRoundRect(0f, top, done, top + thick, r, r, fill)
            val band = 60 * density
            val x = sweep * (done + band) - band
            shine.shader = LinearGradient(
                x, 0f, x + band, 0f,
                intArrayOf(Color.TRANSPARENT, Color.argb(150, 255, 255, 255), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(0f, top, done, top + thick, r, r, shine)
        }
        canvas.drawCircle(w - r, height / 2f, r * 0.7f, dot)
    }
}
