package com.neonnav.nav

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lo que se activa y desactiva en la pantalla Ajustes. Todo viene activado. Se guarda en las
 * preferencias "settings", junto al estilo del mapa y la voz, así que el paso de datos por cable
 * (DataImport) también se lo lleva.
 */
object AppSettings {

    /** Un ajuste de sí o no, guardado con la clave [key]. */
    class Toggle internal constructor(private val key: String) {
        private val _on = MutableStateFlow(true)
        val on: StateFlow<Boolean> = _on.asStateFlow()
        val value: Boolean get() = _on.value

        fun set(value: Boolean) {
            if (_on.value == value) return
            _on.value = value
            prefs?.edit()?.putBoolean(key, value)?.apply()
        }

        internal fun load(from: SharedPreferences) {
            _on.value = from.getBoolean(key, true)
        }
    }

    /** Las barras de vida, blindaje y estamina bajo el mapa del coche, con el estilo GTA V. */
    val healthBars = Toggle("gta5_bars")

    /** La N del norte en el borde del mapa, en el móvil y en el coche. */
    val northBadge = Toggle("north_badge")

    /** Apuntar dónde se queda el coche al desconectar Android Auto. */
    val parkedCar = Toggle("parked_car")

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs = p
        listOf(healthBars, northBadge, parkedCar).forEach { it.load(p) }
    }
}
