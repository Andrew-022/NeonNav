package com.neonnav.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import kotlin.math.ceil

/**
 * La N del norte, pegada al borde del mapa hacia donde queda el norte (como el punto del destino).
 * Como en el minimapa de GTA VI: un círculo negro sin aro, del tamaño del punto del destino, con la
 * N blanca en negrita y siempre derecha. Es un dibujo propio (un círculo y la letra de la fuente del
 * sistema). No se puede tocar: los toques pasan al mapa.
 */
@SuppressLint("ViewConstructor")
class NorthBadgeView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val radius = RouteOverlays.NORTH_RADIUS_DP * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val letter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = RouteOverlays.NORTH_TEXT_DP * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    /** Cuánto baja la línea de la letra desde el centro para que la N quede centrada en vertical. */
    private val letterDrop = Rect().let {
        letter.getTextBounds("N", 0, 1, it)
        -(it.top + it.bottom) / 2f
    }

    /** Lado de la vista: el círculo y un píxel de margen para el suavizado del borde. */
    val sizePx = ceil(2 * radius).toInt() + 2

    init {
        contentDescription = "Norte"
        isClickable = false
        isFocusable = false
    }

    /** Coloca el centro de la N en (x, y), en píxeles del mapa. */
    fun moveCenterTo(x: Float, y: Float) {
        translationX = x - sizePx / 2f
        translationY = y - sizePx / 2f
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawCircle(cx, cy, radius, fill)
        canvas.drawText("N", cx, cy + letterDrop, letter)
    }
}
