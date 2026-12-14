package com.neonnav.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.roundToInt

/**
 * Los iconos de los radares: el dibujo del radar ("RADAR" en assets/place_glyphs.json, propio) con
 * el estilo de cada tema y, en la esquina, la señal redonda de su límite de velocidad.
 */
object RadarIcons {
    private val RED = Color.parseColor("#d7262b")
    private val INK = Color.parseColor("#141414")

    /** El nombre de la imagen en el estilo del mapa para un límite (0: sin límite conocido). */
    fun imageId(limit: Int?): String = "radar-${limit ?: 0}"

    /** El icono del mapa: el radar con la señal de [limit] abajo a la derecha. */
    fun bitmap(context: Context, theme: MapTheme, limit: Int?): Bitmap {
        val base = PlaceIcons.glyph(context, theme, "RADAR")
        if (limit == null) return base
        val dm = context.resources.displayMetrics
        val extra = (7 * dm.density).roundToInt()
        val out = Bitmap.createBitmap(base.width + extra, base.height + extra, Bitmap.Config.ARGB_8888).apply { density = dm.densityDpi }
        val c = Canvas(out)
        c.drawBitmap(base, 0f, 0f, null)
        val r = 9.5f * dm.density
        drawSign(c, out.width - r - dm.density, out.height - r - dm.density, r, limit)
        return out
    }

    /** La señal de límite sola, de [sizePx] de lado (para el aviso del móvil y del coche). */
    fun sign(limit: Int?, sizePx: Int): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        drawSign(Canvas(out), sizePx / 2f, sizePx / 2f * 0.97f, sizePx / 2f * 0.92f, limit)
        return out
    }

    /** Círculo blanco con aro rojo y el número en negro, como las señales de límite de velocidad. */
    private fun drawSign(c: Canvas, cx: Float, cy: Float, r: Float, limit: Int?) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.argb(80, 0, 0, 0)
        c.drawCircle(cx, cy + r * 0.08f, r, p)
        p.color = Color.WHITE
        c.drawCircle(cx, cy, r, p)
        val ring = r * 0.2f
        p.style = Paint.Style.STROKE
        p.strokeWidth = ring
        p.color = RED
        c.drawCircle(cx, cy, r - ring / 2, p)
        if (limit == null) return
        p.style = Paint.Style.FILL
        p.color = INK
        p.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        p.textAlign = Paint.Align.CENTER
        val text = limit.toString()
        p.textSize = r * 1.05f
        val room = (r - ring) * 2 * 0.84f
        val width = p.measureText(text)
        if (width > room) p.textSize *= room / width
        val fm = p.fontMetrics
        c.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2, p)
    }
}
