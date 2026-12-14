package com.neonnav.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object Images {
    /**
     * Abre una imagen de la galería, la recorta en cuadrado y la reduce a [size] px.
     * En imágenes verticales (retratos) el recorte se acerca al borde de arriba, donde suele estar la cara.
     */
    fun loadSquare(context: Context, uri: Uri, size: Int = 384): Bitmap? =
        decode(context, uri, size)?.let { square(it, size) }

    /** Abre una imagen de la galería sin recortarla, con su lado mayor reducido a [maxSide] px. */
    fun loadFit(context: Context, uri: Uri, maxSide: Int = 1024): Bitmap? =
        decode(context, uri, maxSide / 2)?.let { fit(it, maxSide) }

    /** Igual que [loadSquare] pero desde un flujo (las imágenes que vienen dentro de la app). */
    fun squareFrom(input: InputStream, size: Int = 384): Bitmap? =
        BitmapFactory.decodeStream(input)?.let { square(it, size) }

    /** Igual que [loadFit] pero desde un flujo. */
    fun fitFrom(input: InputStream, maxSide: Int = 1024): Bitmap? =
        BitmapFactory.decodeStream(input)?.let { fit(it, maxSide) }

    /** Recorte cuadrado; en imágenes verticales, más cerca del borde de arriba (donde suele ir la cara). */
    fun square(src: Bitmap, size: Int): Bitmap {
        val side = min(src.width, src.height)
        val x = (src.width - side) / 2
        val y = ((src.height - side) * 0.2f).roundToInt()
        val square = Bitmap.createBitmap(src, x, y, side, side)
        return Bitmap.createScaledBitmap(square, size, size, true)
    }

    /** La imagen entera, reducida (nunca ampliada) para que su lado mayor sea como mucho [maxSide]. */
    fun fit(src: Bitmap, maxSide: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxSide) return src
        val k = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(src, (src.width * k).roundToInt().coerceAtLeast(1), (src.height * k).roundToInt().coerceAtLeast(1), true)
    }

    /**
     * Recorte con la proporción ancho/alto [aspect] (por ejemplo, una franja panorámica de una
     * imagen vertical). [bias] dice de dónde se recorta: 0 arriba, 0,5 en el centro, 1 abajo.
     */
    fun cropToAspect(src: Bitmap, aspect: Float, bias: Float = 0.5f): Bitmap {
        val current = src.width.toFloat() / src.height
        return if (current > aspect) {
            val w = (src.height * aspect).roundToInt().coerceIn(1, src.width)
            Bitmap.createBitmap(src, ((src.width - w) * bias.coerceIn(0f, 1f)).roundToInt(), 0, w, src.height)
        } else {
            val h = (src.width / aspect).roundToInt().coerceIn(1, src.height)
            Bitmap.createBitmap(src, 0, ((src.height - h) * bias.coerceIn(0f, 1f)).roundToInt(), src.width, h)
        }
    }

    private fun decode(context: Context, uri: Uri, size: Int): Bitmap? {
        fun sampleFor(w: Int, h: Int): Int {
            var sample = 1
            while (min(w, h) / (sample * 2) >= size) sample *= 2
            return sample
        }
        return if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder respeta la rotación de las fotos hechas con la cámara.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sampleFor(info.size.width, info.size.height))
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight) }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }
    }

    /** Recorte circular de una imagen cuadrada, de [size] px de diámetro. */
    fun circle(src: Bitmap, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        c.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        c.drawBitmap(src, null, Rect(0, 0, size, size), paint)
        return out
    }
}
