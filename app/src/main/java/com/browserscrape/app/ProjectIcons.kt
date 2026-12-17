package com.browserscrape.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import java.io.File

/** Stores each project's site favicon as a small PNG in the app's private files. */
object ProjectIcons {
    private const val SIZE = 64

    private fun file(c: Context, projectId: String) = File(File(c.filesDir, "favicons").apply { mkdirs() }, "$projectId.png")

    fun save(c: Context, projectId: String, icon: Bitmap) {
        val scaled = if (icon.width > SIZE || icon.height > SIZE) Bitmap.createScaledBitmap(icon, SIZE, SIZE, true) else icon
        file(c, projectId).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun drawable(c: Context, projectId: String, sizeDp: Int = 20): Drawable? {
        val f = file(c, projectId)
        if (!f.exists()) return null
        val bmp = BitmapFactory.decodeFile(f.path) ?: return null
        val px = (sizeDp * c.resources.displayMetrics.density).toInt()
        val scaled = Bitmap.createScaledBitmap(bmp, px, px, true).apply { density = c.resources.displayMetrics.densityDpi }
        return BitmapDrawable(c.resources, scaled).apply { setBounds(0, 0, px, px) }
    }

    fun delete(c: Context, projectId: String) {
        file(c, projectId).delete()
    }
}
