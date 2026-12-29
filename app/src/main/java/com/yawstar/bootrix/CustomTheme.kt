package com.yawstar.bootrix

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.IOException

/** The background of the boot menu theme made from the user's own picture. */
object CustomTheme {
    private const val W = 1024
    private const val H = 768

    fun file(c: Context) = File(c.filesDir, "theme_photo_bg.png")

    private fun decode(c: Context, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            // Turns a camera picture the right way up, which BitmapFactory does not.
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { decoder, info, _ ->
                val scale = maxOf(W.toFloat() / info.size.width, H.toFloat() / info.size.height)
                if (scale < 1f) decoder.setTargetSize(
                    (info.size.width * scale).toInt() + 1, (info.size.height * scale).toInt() + 1
                )
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        fun open() = c.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the picture")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= W && bounds.outHeight / (sample * 2) >= H) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return open().use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("Not a picture")
    }

    /**
     * Fills 1024 x 768 with the middle of the picture and darkens the places where the
     * menu and Ventoy's key help go, so that they stay readable on any picture.
     */
    fun save(c: Context, uri: Uri) {
        val source = decode(c, uri)
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val scale = maxOf(W.toFloat() / source.width, H.toFloat() / source.height)
        val w = (W / scale).toInt().coerceIn(1, source.width)
        val h = (H / scale).toInt().coerceIn(1, source.height)
        val left = (source.width - w) / 2
        val top = (source.height - h) / 2
        canvas.drawColor(0xFF000000.toInt())
        canvas.drawBitmap(source, Rect(left, top, left + w, top + h), Rect(0, 0, W, H), paint)
        paint.color = 0xC8080A12.toInt()
        canvas.drawRoundRect(RectF(86f, 214f, 938f, 630f), 14f, 14f, paint)
        canvas.drawRoundRect(RectF(86f, 636f, 938f, 712f), 10f, 10f, paint)
        // A half written file must never be taken for the background.
        val temp = File(c.filesDir, "theme_photo_bg.tmp")
        temp.outputStream().use { if (!out.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException() }
        if (!temp.renameTo(file(c))) throw IOException("Cannot save the picture")
    }

    /** The saved background with a sample menu on it, or null when no picture was chosen. */
    fun preview(c: Context): Bitmap? {
        val saved = BitmapFactory.decodeFile(file(c).path) ?: return null
        val out = saved.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFF6366F1.toInt()
        canvas.drawRect(108f, 236f, 916f, 266f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        paint.typeface = Typeface.MONOSPACE
        paint.textSize = 17f
        listOf("Arch-linux-2026.12.01-x86_64.iso", "ubuntu-26.04-desktop-amd64.iso", "Win11_25H2_English_x64.iso")
            .forEachIndexed { i, name -> canvas.drawText(name, 140f, 257f + i * 34f, paint) }
        paint.color = 0xFF22D3EE.toInt()
        canvas.drawText("L:Language  F1:Help  F2:Browse  F3:TreeView  F4:Localboot", 102f, 696f, paint)
        return out
    }
}
