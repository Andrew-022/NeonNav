package com.neonnav

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.TextViewCompat
import com.neonnav.nav.SoundMode
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * El menú del altavoz del mapa, como en Google Maps: indicaciones completas, solo radares o en silencio.
 * Sale a la izquierda del botón y se cierra al elegir, al tocar fuera o con Atrás.
 */
class SoundMenu(private val button: View, private val onPick: (SoundMode) -> Unit) {
    private var popup: PopupWindow? = null

    /** Al dejar la pantalla: un menú abierto no puede quedarse sin ella. */
    fun close() {
        popup?.dismiss()
        popup = null
    }

    fun show(current: SoundMode, accent: Int, cardColor: Int) {
        val rows = LinearLayout(button.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val popup = PopupWindow(rows, WRAP_CONTENT, WRAP_CONTENT, true)
        for (mode in SoundMode.entries) {
            rows.addView(
                row(mode, mode == current, accent) {
                    close()
                    onPick(mode)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ROW_DP)),
            )
        }
        popup.setBackgroundDrawable(
            GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                // Casi opaco: es texto encima de un mapa lleno de nombres.
                setColor(ColorUtils.setAlphaComponent(cardColor, 0xF7))
                setStroke(max(1, dp(1)), Color.argb(0x33, 255, 255, 255))
            },
        )
        popup.elevation = dp(8).toFloat()
        this.popup = popup
        rows.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        popup.showAsDropDown(button, -(rows.measuredWidth + dp(10)), -(button.height + rows.measuredHeight) / 2)
    }

    private fun row(mode: SoundMode, chosen: Boolean, accent: Int, onClick: () -> Unit): View {
        val color = if (chosen && ColorUtils.calculateLuminance(accent) > 0.25) Color.BLACK else Color.WHITE
        fun shape(fill: Int) = GradientDrawable().apply {
            cornerRadius = dp(13).toFloat()
            setColor(fill)
        }
        return TextView(button.context, null, 0, R.style.HudText).apply {
            text = mode.title
            textSize = 16f
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(20), 0)
            setTextColor(color)
            // (A la izquierda, no "al principio": así cuenta en el ancho aunque el menú aún no esté en pantalla.)
            setCompoundDrawablesWithIntrinsicBounds(mode.icon, 0, 0, 0)
            TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(color))
            compoundDrawablePadding = dp(14)
            background = RippleDrawable(
                ColorStateList.valueOf(Color.argb(0x40, 255, 255, 255)),
                shape(if (chosen) accent else Color.TRANSPARENT),
                shape(Color.WHITE),
            )
            // Para TalkBack: "seleccionado".
            isSelected = chosen
            setOnClickListener { onClick() }
        }
    }

    private fun dp(v: Int): Int = (v * button.resources.displayMetrics.density).roundToInt()

    private companion object {
        const val ROW_DP = 54
    }
}
