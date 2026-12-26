package com.neonnav.nav

import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * El ahorro de batería de algunos móviles (los Samsung, por ejemplo) apaga el GPS en cuanto se apaga la
 * pantalla, también a la app que está guiando. Una app no lo puede evitar, solo avisar: en el panel y en la
 * notificación de la ruta y, al apagar la pantalla, por voz. Con Android Auto no pasa: Android lo tiene en
 * cuenta y no lo apaga.
 */
object BatterySaver {
    private lateinit var power: PowerManager
    private val _cutsGps = MutableStateFlow(false)

    /** Con el ahorro como está, no hay GPS con la pantalla apagada. */
    val cutsGps: StateFlow<Boolean> = _cutsGps.asStateFlow()

    /** No hay GPS ahora mismo por el ahorro: la pantalla está apagada. */
    val cuttingNow: Boolean get() = refresh() && !power.isInteractive

    fun init(context: Context) {
        power = context.getSystemService(PowerManager::class.java)
        _cutsGps.value = false
    }

    /** Vuelve a mirar cómo está el ahorro. Se mira cuando hace falta, no todo el rato. */
    fun refresh(): Boolean {
        val cuts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            power.locationPowerSaveMode in CUTTING_MODES
        } else {
            // Android 8 no dice qué hace con el GPS, y lo normal era que lo apagara.
            power.isPowerSaveMode
        }
        _cutsGps.value = cuts
        return cuts
    }

    /** (El que falta, LOCATION_MODE_FOREGROUND_ONLY, deja el GPS a las apps en primer plano, como NavigationService.) */
    private val CUTTING_MODES = setOf(
        PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF,
        PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF,
        PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF,
    )
}
