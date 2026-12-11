package pl.ktotaniej.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import kotlin.math.roundToInt

/** Prostokąt w pikselach obrazu (bez zależności od Androida – łatwy do testowania). */
data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** Wczytywanie, przycinanie i zmniejszanie zdjęć. */
object Images {

    /** Wczytuje zdjęcie z [uri] zmniejszone tak, by dłuższy bok nie przekraczał [maxSide]; uwzględnia obrót z EXIF. */
    fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = minOf(1.0, maxSide.toDouble() / maxOf(w, h))
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: error("Cannot decode image")
        val orientation = resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val rotated = if (degrees == 0f) raw else
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(degrees) }, true)
        return scaleDown(rotated, maxSide)
    }

    /** Zmniejsza obraz, jeśli dłuższy bok przekracza [maxSide]. */
    fun scaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val scale = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
    }

    /**
     * Prostokąt wycięcia w pikselach obrazu na podstawie zaznaczenia w ułamkach (0..1).
     * Zwraca null, gdy zaznaczenie jest za małe, by było sensownym zdjęciem.
     */
    fun cropRect(width: Int, height: Int, left: Float, top: Float, right: Float, bottom: Float, minSide: Int = 24): PixelRect? {
        val l = (minOf(left, right).coerceIn(0f, 1f) * width).roundToInt()
        val r = (maxOf(left, right).coerceIn(0f, 1f) * width).roundToInt()
        val t = (minOf(top, bottom).coerceIn(0f, 1f) * height).roundToInt()
        val b = (maxOf(top, bottom).coerceIn(0f, 1f) * height).roundToInt()
        if (r - l < minSide || b - t < minSide) return null
        return PixelRect(l, t, r, b)
    }

    fun crop(bitmap: Bitmap, rect: PixelRect): Bitmap =
        Bitmap.createBitmap(bitmap, rect.left, rect.top, rect.width, rect.height)
}
