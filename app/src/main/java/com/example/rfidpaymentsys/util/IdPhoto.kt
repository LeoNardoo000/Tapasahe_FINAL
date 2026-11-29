package com.example.rfidpaymentsys.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Prepares a photo of an ID so it is small enough to store, and turns stored text back into a picture. */
object IdPhoto {
    private const val MAX_SIDE = 1280
    private const val PREVIEW_SIDE = 640
    private const val MAX_TEXT_LENGTH = 800_000

    /** The photo as upright, shrunk JPEG text, or null if it could not be read. */
    fun encode(context: Context, uri: Uri): String? {
        return try {
            val bitmap = loadUpright(context, uri, MAX_SIDE) ?: return null
            var quality = 75
            var text = ""
            while (quality >= 35) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                text = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                if (text.length <= 600_000) break
                quality -= 10
            }
            if (text.isNotEmpty() && text.length <= MAX_TEXT_LENGTH) text else null
        } catch (e: Exception) {
            null
        }
    }

    /** A smaller version for showing on screen. */
    fun preview(context: Context, uri: Uri): Bitmap? =
        try { loadUpright(context, uri, PREVIEW_SIDE) } catch (e: Exception) { null }

    fun decode(text: String): Bitmap? =
        try {
            val bytes = Base64.decode(text, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            null
        }

    private fun loadUpright(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val rotation = resolver.openInputStream(uri)?.use { rotationOf(it) } ?: 0
        val matrix = Matrix().apply {
            postRotate(rotation.toFloat())
            val scale = maxSide.toFloat() / maxOf(decoded.width, decoded.height)
            if (scale < 1f) postScale(scale, scale)
        }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    }

    private fun rotationOf(stream: InputStream): Int =
        when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
}
