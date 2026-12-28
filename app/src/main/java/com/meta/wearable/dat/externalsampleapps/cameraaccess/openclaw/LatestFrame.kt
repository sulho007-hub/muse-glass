package com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import java.io.ByteArrayOutputStream

object LatestFrame {
    @Volatile var bitmap: Bitmap? = null
    @Volatile var updatedAtMs: Long = 0

    fun update(b: Bitmap) { bitmap = b; updatedAtMs = System.currentTimeMillis() }

    fun jpegBase64(): String? {
        val b = bitmap ?: return null
        val scale = 1024f / maxOf(b.width, b.height)
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(
            b, (b.width * scale).toInt().coerceAtLeast(1),
            (b.height * scale).toInt().coerceAtLeast(1), true) else b
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
        if (scaled !== b) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun saveToGallery(context: Context): String? {
        val b = bitmap ?: return null
        val name = "muse-glass-" + System.currentTimeMillis() + ".jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/VisionClaw")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        context.contentResolver.openOutputStream(uri)?.use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) } ?: return null
        values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        return "Pictures/VisionClaw/$name"
    }
}
