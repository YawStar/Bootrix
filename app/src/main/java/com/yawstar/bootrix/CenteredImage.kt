package com.yawstar.bootrix

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.style.ReplacementSpan

/** A picture inside a line of text, centred on the height of the letters around it. */
class CenteredImage(private val picture: Drawable) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?) =
        picture.bounds.width()

    override fun draw(
        canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float,
        top: Int, y: Int, bottom: Int, paint: Paint
    ) {
        val middle = y + (paint.ascent() + paint.descent()) / 2
        canvas.save()
        canvas.translate(x, middle - picture.bounds.height() / 2f)
        picture.draw(canvas)
        canvas.restore()
    }
}
