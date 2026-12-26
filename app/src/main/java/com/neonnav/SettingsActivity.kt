package com.neonnav

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.materialswitch.MaterialSwitch
import com.neonnav.databinding.ActivitySettingsBinding
import com.neonnav.databinding.ItemVehicleBinding
import com.neonnav.map.MapTheme
import com.neonnav.model.Vehicle
import com.neonnav.nav.AppSettings
import com.neonnav.nav.NavEngine
import com.neonnav.nav.ParkedVehicle
import com.neonnav.nav.VehicleNotifications
import com.neonnav.util.Format
import kotlinx.coroutines.launch

/**
 * Ajustes (el engranaje de los botones de la derecha): lo que se puede quitar del mapa y del coche, y
 * los vehículos. Todo viene activado, salvo la nieve y la escarcha, que salen solas en Navidad. Cada
 * cambio vale al momento, también en la pantalla del coche.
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
        lifecycleScope.launch {
            // (Al volver de darle el permiso, también se repintan.)
            repeatOnLifecycle(Lifecycle.State.RESUMED) { NavEngine.vehicles.all.collect { showVehicles(it) } }
        }
    }

    /** Los otros vehículos, cada uno con su dispositivo y dónde está, y «Añadir vehículo». */
    private fun showVehicles(list: List<Vehicle>) {
        b.vehicles.removeAllViews()
        for (v in list) {
            val row = addVehicleRow(v.id)
            row.icon.setImageResource(VehicleNotifications.icon(v.kind))
            row.title.text = v.displayName
            if (VehicleActivity.canSeeDevices(this)) {
                row.summary.text = "${v.device} · ${whereIs(v)}"
            } else {
                row.summary.setText("Falta el permiso de dispositivos cercanos: sin él no sé cuándo te subes ni te bajas. Toca para darlo.")
                row.summary.setTextColor(Color.parseColor("#FF7A7A"))
            }
        }
        addVehicleRow(null)
    }

    private fun whereIs(v: Vehicle): String {
        val moto = v.kind == Vehicle.Kind.MOTO
        val spot = v.parked
        return when {
            v.ride != null -> if (moto) "vas en ella" else "vas en él"
            spot != null -> Format.lowerFirst(ParkedVehicle.parkedLine(ParkedVehicle.placeKind(v.kind), spot))
            else -> "todavía no se sabe dónde está"
        }
    }

    /** Una fila que abre el vehículo [id] o, con null, la de añadir uno. */
    private fun addVehicleRow(id: String?): ItemVehicleBinding {
        layoutInflater.inflate(R.layout.view_settings_divider, b.vehicles, true)
        val row = ItemVehicleBinding.inflate(layoutInflater, b.vehicles, true)
        row.icon.imageTintList = ColorStateList.valueOf(NavEngine.currentTheme().color("accent"))
        row.root.setOnClickListener { startActivity(VehicleActivity.intent(this, id)) }
        return row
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
        for (c in listOf(b.cardMap, b.cardCar, b.cardVehicles)) c.background = SettingsStyle.card(this, theme)
        val checked = intArrayOf(android.R.attr.state_checked)
        val states = arrayOf(checked, intArrayOf())
        val onAccent = SettingsStyle.onAccent(accent)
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
}
