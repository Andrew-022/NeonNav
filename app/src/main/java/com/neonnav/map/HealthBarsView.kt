package com.neonnav.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Dibuja las barras de [HealthBars]: la franja oscura y, dentro, las tres barras. En el coche la
 * vista ocupa toda la pantalla y las pinta en [band] (lo pone CarMapRenderer); en Ajustes, de
 * muestra, llenan la vista entera. Todo se mide por el alto de la franja. No se puede tocar.
 */
class HealthBarsView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    // Sin suavizado: bordes nítidos, como en el juego.
    private val paint = Paint().apply { style = Paint.Style.FILL }
    private val area = RectF()

    /** Dónde van, en píxeles de la vista. null = la vista entera. */
    var band: RectF? = null
        set(value) {
            if (field == value) return
            field = value?.let { RectF(it) }
            invalidate()
        }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val given = band
        if (given != null) area.set(given) else area.set(0f, 0f, width.toFloat(), height.toFloat())
        val h = area.height()
        if (h <= 0f || area.width() <= 0f) return
        paint.color = HealthBars.BAND
        canvas.drawRect(area, paint)
        val pad = h * HealthBars.PAD_DP / HealthBars.BAND_DP
        val gap = h * HealthBars.GAP_DP / HealthBars.BAND_DP
        HealthBars.segments(area.left + pad, area.right - pad, gap).forEachIndexed { i, s ->
            paint.color = HealthBars.COLORS[i]
            canvas.drawRect(s.left, area.top + pad, s.right, area.bottom - pad, paint)
        }
    }
}
