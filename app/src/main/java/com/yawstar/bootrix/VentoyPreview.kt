package com.yawstar.bootrix

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface

/**
 * A sketch of Ventoy's own boot menu. The background comes from the drive, so no
 * Ventoy artwork is part of this app; the box and the sample files are drawn here,
 * where a boot of that menu puts them.
 */
object VentoyPreview {
    private const val W = 640
    private const val H = 480

    fun draw(background: ByteArray, version: String): Bitmap? {
        val source = BitmapFactory.decodeByteArray(background, 0, background.size) ?: return null
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, null, Rect(0, 0, W, H), paint)
        fun box(color: Int, left: Int, top: Int, right: Int, bottom: Int) {
            paint.color = color
            canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), paint)
        }
        box(0xA6404244.toInt(), 64, 150, 576, 384)
        box(0xFF5E8AA0.toInt(), 83, 163, 555, 182)
        box(0x99FFFFFF.toInt(), 64, 365, 576, 366)
        paint.typeface = Typeface.MONOSPACE
        paint.textSize = 11f
        paint.color = Color.WHITE
        listOf("Arch-linux-2026.12.01-x86_64.iso", "ubuntu-26.04-desktop-amd64.iso", "Win11_25H2_English_x64.iso")
            .forEachIndexed { i, name -> canvas.drawText(name, 103f, 177f + i * 19.5f, paint) }
        val keys = "$version  www.ventoy.net  L:Language F1:Help F2:Browse F3:TreeView F4:Localboot F5:Tools F6:ExMenu"
        paint.color = 0xFF1E1EC8.toInt()
        paint.textSize = 10f
        paint.textScaleX = minOf(1f, (W - 40) / paint.measureText(keys))
        canvas.drawText(keys, 20f, 464f, paint)
        return out
    }
}
