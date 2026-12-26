package com.neonnav

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import com.neonnav.map.MapTheme
import kotlin.math.max
import kotlin.math.roundToInt

/** Lo que comparten Ajustes y sus pantallas: los colores del estilo del mapa, como los paneles del mapa. */
internal object SettingsStyle {
    /** El fondo de una tarjeta. */
    fun card(context: Context, theme: MapTheme) = GradientDrawable().apply {
        cornerRadius = dp(context, 18).toFloat()
        setColor(ColorUtils.setAlphaComponent(theme.color("card"), 0xEB))
        setStroke(max(1, dp(context, 1)), Color.argb(0x33, 255, 255, 255))
    }

    /** Negro sobre los acentos claros (el rosa de GTA VI, el cian de Vice '86); blanco sobre el morado de GTA V. */
    fun onAccent(accent: Int): Int = if (ColorUtils.calculateLuminance(accent) > 0.25) Color.BLACK else Color.WHITE

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
}
