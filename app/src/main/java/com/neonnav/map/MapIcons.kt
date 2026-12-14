package com.neonnav.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.neonnav.model.Mission
import com.neonnav.util.Images
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Iconos del mapa dibujados en código (diseño propio, sin recursos de ningún juego). */
object MapIcons {
    enum class Blip { FUEL, HOSPITAL, POLICE }

    /**
     * Lienzo para un icono. MapLibre calcula el tamaño en pantalla con la densidad que lleva el
     * bitmap, así que se marca con la de la pantalla donde se va a ver. Si no, en el coche (que
     * suele tener mucha menos densidad que el móvil) los iconos salían hasta 3 veces más pequeños.
     */
    private fun newBitmap(context: Context, width: Int, height: Int = width): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            density = context.resources.displayMetrics.densityDpi
        }

    /** Indicador del jugador: círculo oscuro con flecha blanca (o flecha sola si la paleta no tiene fondo). */
    fun playerArrow(context: Context, theme: MapTheme): Bitmap {
        val d = context.resources.displayMetrics.density
        val size = (44 * d).roundToInt()
        val bmp = newBitmap(context, size)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bg = theme.colorOrNull("puck_bg")
        val fg = theme.color("puck_fg")
        if (bg != null) {
            paint.color = Color.argb(90, 0, 0, 0)
            c.drawCircle(cx, cy + d, size * 0.45f, paint)
            paint.color = bg
            c.drawCircle(cx, cy, size * 0.42f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * d
            paint.color = Color.argb(115, 255, 255, 255)
            c.drawCircle(cx, cy, size * 0.42f, paint)
            paint.style = Paint.Style.FILL
        }
        val s = if (bg != null) size * 0.25f else size * 0.4f
        val arrow = Path().apply {
            moveTo(cx, cy - s)
            lineTo(cx + s * 0.78f, cy + s * 0.85f)
            lineTo(cx, cy + s * 0.42f)
            lineTo(cx - s * 0.78f, cy + s * 0.85f)
            close()
        }
        if (bg == null) {
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = 3f * d
            paint.color = Color.argb(205, 0, 0, 0)
            c.drawPath(arrow, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = fg
        c.drawPath(arrow, paint)
        return bmp
    }

    /** Pico de montaña: triángulo pequeño con borde oscuro (Pico de las Nieves, Roque Nublo…). */
    fun peak(context: Context, theme: MapTheme): Bitmap {
        val d = context.resources.displayMetrics.density
        val w = (16 * d).roundToInt()
        val h = (13 * d).roundToInt()
        val bmp = newBitmap(context, w, h)
        val c = Canvas(bmp)
        val m = 1.5f * d
        val tri = Path().apply {
            moveTo(w / 2f, m)
            lineTo(w - m, h - m)
            lineTo(m, h - m)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 2.2f * d
        paint.color = theme.color("label_halo")
        c.drawPath(tri, paint)
        paint.style = Paint.Style.FILL
        paint.color = theme.color("label_peak")
        c.drawPath(tri, paint)
        return bmp
    }

    /**
     * Icono de misión: la foto del amigo recortada en círculo con un aro de su color o, si no
     * tiene foto, su inicial sobre ese color.
     */
    fun missionBlip(context: Context, mission: Mission, photo: Bitmap?, sizeDp: Int = 46): Bitmap {
        val d = context.resources.displayMetrics.density
        val size = (sizeDp * d).roundToInt()
        val u = size / 46f
        val bmp = newBitmap(context, size)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.argb(110, 0, 0, 0)
        c.drawCircle(cx, cy + 1.2f * u, size * 0.47f, paint)
        paint.color = Color.parseColor("#15181c")
        c.drawCircle(cx, cy, size * 0.47f, paint)
        paint.color = mission.color
        c.drawCircle(cx, cy, size * 0.445f, paint)
        val inner = size * 0.445f - 3.4f * u
        if (photo != null) {
            val r = inner.roundToInt()
            // Con rectángulo de destino: así no se reescala por la densidad de cada bitmap.
            c.drawBitmap(Images.circle(photo, r * 2), null, RectF(cx - r, cy - r, cx + r, cy + r), null)
        } else {
            paint.color = Color.argb(60, 0, 0, 0)
            c.drawCircle(cx, cy, inner, paint)
            paint.color = mission.color
            c.drawCircle(cx, cy - 0.8f * u, inner - 0.8f * u, paint)
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            paint.textSize = size * 0.5f
            val baseline = cy - (paint.descent() + paint.ascent()) / 2f
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = 3.2f * u
            paint.color = Color.argb(200, 0, 0, 0)
            c.drawText(mission.initial, cx, baseline, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            c.drawText(mission.initial, cx, baseline, paint)
        }
        return bmp
    }

    /**
     * Icono de misión secundaria (un sitio favorito): un círculo del color del estilo con una
     * estrella blanca, con el mismo borde oscuro que las misiones pero más pequeño.
     */
    fun sideMissionBlip(context: Context, theme: MapTheme, sizeDp: Int = 30): Bitmap {
        val d = context.resources.displayMetrics.density
        val size = (sizeDp * d).roundToInt()
        val u = size / 30f
        val bmp = newBitmap(context, size)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.argb(110, 0, 0, 0)
        c.drawCircle(cx, cy + 1f * u, size * 0.47f, paint)
        paint.color = Color.parseColor("#15181c")
        c.drawCircle(cx, cy, size * 0.47f, paint)
        paint.color = theme.color("accent")
        c.drawCircle(cx, cy, size * 0.40f, paint)
        // La estrella, con un contorno oscuro: se ve igual sobre acentos claros (el cian de Vice '86).
        val star = star(cx, cy + 0.5f * u, size * 0.28f, size * 0.12f)
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 2.4f * u
        paint.color = Color.argb(150, 0, 0, 0)
        c.drawPath(star, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        c.drawPath(star, paint)
        return bmp
    }

    /** Estrella de cinco puntas, una hacia arriba: [outer] y [inner] son los radios de las puntas y de los huecos. */
    private fun star(cx: Float, cy: Float, outer: Float, inner: Float): Path = Path().apply {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) outer else inner
            val a = Math.toRadians(-90.0 + i * 36.0)
            val x = cx + r * cos(a).toFloat()
            val y = cy + r * sin(a).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    /** Iconos de puntos de interés al estilo "blip": gasolinera, hospital y policía. */
    fun blip(context: Context, kind: Blip): Bitmap {
        val d = context.resources.displayMetrics.density
        val size = (30 * d).roundToInt()
        val bmp = newBitmap(context, size)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val u = size / 30f
        val bgColor = when (kind) {
            Blip.FUEL -> Color.parseColor("#2a2e33")
            Blip.HOSPITAL -> Color.parseColor("#d64541")
            Blip.POLICE -> Color.parseColor("#2f6fd6")
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = bgColor
        c.drawCircle(cx, cy, size * 0.44f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.6f * u
        paint.color = Color.WHITE
        c.drawCircle(cx, cy, size * 0.44f, paint)
        paint.style = Paint.Style.FILL
        when (kind) {
            Blip.FUEL -> {
                c.drawRect(cx - 6 * u, cy - 7 * u, cx + 2 * u, cy + 7 * u, paint)
                paint.color = bgColor
                c.drawRect(cx - 4.5f * u, cy - 5.5f * u, cx + 0.5f * u, cy - 1.5f * u, paint)
                paint.color = Color.WHITE
                paint.style = Paint.Style.STROKE
                val hose = Path().apply {
                    moveTo(cx + 2 * u, cy - 3 * u)
                    lineTo(cx + 5 * u, cy - 1 * u)
                    lineTo(cx + 5 * u, cy + 4 * u)
                    lineTo(cx + 7 * u, cy + 4 * u)
                    lineTo(cx + 7 * u, cy - 4 * u)
                }
                c.drawPath(hose, paint)
            }
            Blip.HOSPITAL -> {
                c.drawRect(cx - 2 * u, cy - 7 * u, cx + 2 * u, cy + 7 * u, paint)
                c.drawRect(cx - 7 * u, cy - 2 * u, cx + 7 * u, cy + 2 * u, paint)
            }
            Blip.POLICE -> {
                val star = Path()
                for (i in 0 until 10) {
                    val a = -Math.PI / 2 + i * Math.PI / 5
                    val r = if (i % 2 == 0) 8 * u else 3.4f * u
                    val x = cx + (cos(a) * r).toFloat()
                    val y = cy + (sin(a) * r).toFloat()
                    if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
                }
                star.close()
                c.drawPath(star, paint)
            }
        }
        return bmp
    }
}
