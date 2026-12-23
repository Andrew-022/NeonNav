package com.neonnav

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.materialswitch.MaterialSwitch
import com.neonnav.databinding.ActivitySettingsBinding
import com.neonnav.map.MapTheme
import com.neonnav.nav.AppSettings
import com.neonnav.nav.NavEngine
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Ajustes (el engranaje de los botones de la derecha): lo que se puede quitar del mapa y del coche.
 * Todo viene activado, salvo la nieve y la escarcha, que salen solas en Navidad. Cada cambio vale
 * al momento, también en la pantalla del coche.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        b.btnBack.setOnClickListener { finish() }

        bind(b.rowNorth, b.switchNorth, AppSettings.northBadge.value) { AppSettings.northBadge.set(it) }
        bind(b.rowSnow, b.switchSnow, AppSettings.christmasSnow.value) { AppSettings.christmasSnow.set(it) }
        bind(b.rowFrost, b.switchFrost, AppSettings.christmasFrost.value) { AppSettings.christmasFrost.set(it) }
        bind(b.rowBars, b.switchBars, AppSettings.healthBars.value) { on ->
            AppSettings.healthBars.set(on)
            showBarsPreview(on)
        }
        showBarsPreview(AppSettings.healthBars.value)
        bind(b.rowCar, b.switchCar, AppSettings.parkedCar.value) { on ->
            if (NavEngine.setParkedCarSaving(on)) toast(getString(R.string.settings_car_forgotten))
        }
        applyTheme(NavEngine.currentTheme())
    }

    /** Un ajuste: su interruptor y, para acertar más fácil, toda su fila. */
    private fun bind(row: View, toggle: MaterialSwitch, on: Boolean, changed: (Boolean) -> Unit) {
        toggle.isChecked = on
        toggle.setOnCheckedChangeListener { _, checked -> changed(checked) }
        row.setOnClickListener { toggle.toggle() }
    }

    /** La muestra de las barras, apagada si se han quitado. */
    private fun showBarsPreview(on: Boolean) {
        b.barsPreview.alpha = if (on) 1f else 0.3f
    }

    /** Con los colores del estilo del mapa, como los paneles de la pantalla del mapa. */
    private fun applyTheme(theme: MapTheme) {
        val accent = theme.color("accent")
        val card = ColorUtils.setAlphaComponent(theme.color("card"), 0xEB)
        val stroke = Color.argb(0x33, 255, 255, 255)
        for (c in listOf(b.cardMap, b.cardCar)) {
            c.background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(card)
                setStroke(max(1, dp(1)), stroke)
            }
        }
        val checked = intArrayOf(android.R.attr.state_checked)
        val states = arrayOf(checked, intArrayOf())
        // Bola negra sobre acentos claros (el rosa de GTA VI, el cian de Vice '86); blanca sobre el morado de GTA V.
        val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.25) Color.BLACK else Color.WHITE
        val track = ColorStateList(states, intArrayOf(accent, Color.argb(0x1F, 255, 255, 255)))
        val thumb = ColorStateList(states, intArrayOf(onAccent, Color.argb(0x99, 255, 255, 255)))
        val outline = ColorStateList(states, intArrayOf(Color.TRANSPARENT, Color.argb(0x80, 255, 255, 255)))
        for (s in listOf(b.switchNorth, b.switchSnow, b.switchFrost, b.switchBars, b.switchCar)) {
            s.trackTintList = track
            s.thumbTintList = thumb
            s.trackDecorationTintList = outline
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
