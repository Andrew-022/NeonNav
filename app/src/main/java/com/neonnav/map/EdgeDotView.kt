package com.neonnav.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * El punto del destino pegado al borde del mapa. Se pinta en pantalla, encima del mapa, y no
 * como un sitio del mapa: con la cámara inclinada, los bordes de arriba de la pantalla pueden
 * quedar tan lejos (o por encima del horizonte) que pasarlos a coordenadas falla.
 */
@SuppressLint("ViewConstructor")
class EdgeDotView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val radius = RouteOverlays.EDGE_DOT_RADIUS_DP * density
    private val ringWidth = RouteOverlays.EDGE_DOT_RING_DP * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringWidth
    }

    /** Lado de la vista: más grande que el punto, para poder tocarlo con el dedo. */
    val sizePx = (RouteOverlays.EDGE_DOT_TOUCH_DP * density).toInt()

    init {
        contentDescription = "Destino"
        setColors(Color.WHITE, Color.BLACK)
    }

    fun setColors(fillColor: Int, ringColor: Int) {
        fill.color = fillColor
        ring.color = ringColor
        invalidate()
    }

    /** Coloca el centro del punto en (x, y), en píxeles del mapa. */
    fun moveCenterTo(x: Float, y: Float) {
        translationX = x - sizePx / 2f
        translationY = y - sizePx / 2f
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawCircle(cx, cy, radius, fill)
        // El aro va por fuera del círculo, como circle-stroke en MapLibre.
        if (Color.alpha(ring.color) > 0) canvas.drawCircle(cx, cy, radius + ringWidth / 2f, ring)
    }
}
