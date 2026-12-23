package com.neonnav.nav

import android.content.Context
import android.content.SharedPreferences
import com.neonnav.map.Winter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/**
 * Lo que se activa y desactiva en la pantalla Ajustes. Todo viene activado, salvo la nieve y la
 * escarcha, que salen solas en Navidad. Se guarda en las preferencias "settings", junto al estilo
 * del mapa y la voz, así que el paso de datos por cable (DataImport) también se lo lleva.
 */
object AppSettings {

    /** El día de hoy (las pruebas lo cambian). */
    internal var today: () -> LocalDate = { LocalDate.now() }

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

    /**
     * Un ajuste de sí o no que, si no se toca, sigue a la temporada: [inSeason] dice si toca un día.
     * Lo elegido a mano se guarda solo si es distinto de lo de la temporada, y se olvida en cuanto
     * vuelve a coincidir con ella (al empezar o acabar la temporada). Así, quitado en Navidad, vuelve
     * la Navidad siguiente; y puesto en verano, se va solo después de Reyes.
     */
    class SeasonToggle internal constructor(private val key: String, private val inSeason: (LocalDate) -> Boolean) {
        private val _on = MutableStateFlow(inSeason(today()))
        val on: StateFlow<Boolean> = _on.asStateFlow()
        val value: Boolean get() = _on.value

        fun set(value: Boolean) {
            if (_on.value == value) return
            _on.value = value
            val edit = prefs?.edit() ?: return
            if (value == inSeason(today())) edit.remove(key) else edit.putBoolean(key, value)
            edit.apply()
        }

        /** Vuelve a mirar la fecha: la app puede seguir abierta (o en segundo plano) de un día para otro. */
        fun refresh() {
            prefs?.let { load(it) }
        }

        internal fun load(from: SharedPreferences) {
            val season = inSeason(today())
            if (from.contains(key)) {
                val chosen = from.getBoolean(key, season)
                if (chosen == season) from.edit().remove(key).apply()
                _on.value = chosen
            } else {
                _on.value = season
            }
        }
    }

    /** Las barras de vida, blindaje y estamina bajo el mapa del coche, con el estilo GTA V. */
    val healthBars = Toggle("gta5_bars")

    /** La N del norte en el borde del mapa, en el móvil y en el coche. */
    val northBadge = Toggle("north_badge")

    /** Apuntar dónde se queda el coche al desconectar Android Auto. */
    val parkedCar = Toggle("parked_car")

    /** Los copos de nieve cayendo sobre el mapa del móvil y del coche: solos del 1 de diciembre al 6 de enero. */
    val christmasSnow = SeasonToggle("christmas_snow", Winter::isChristmas)

    /** La escarcha en los bordes del mapa del móvil y del coche: sola del 1 de diciembre al 6 de enero. */
    val christmasFrost = SeasonToggle("christmas_frost", Winter::isChristmas)

    /** Vuelve a mirar la fecha para la nieve y la escarcha (la app puede seguir abierta de un día para otro). */
    fun refreshSeason() {
        christmasSnow.refresh()
        christmasFrost.refresh()
    }

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs = p
        listOf(healthBars, northBadge, parkedCar).forEach { it.load(p) }
        christmasSnow.load(p)
        christmasFrost.load(p)
    }
}
