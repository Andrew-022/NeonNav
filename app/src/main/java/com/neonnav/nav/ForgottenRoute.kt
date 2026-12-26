package com.neonnav.nav

import com.neonnav.geo.Geo
import com.neonnav.model.LatLon

/**
 * Una ruta olvidada: navegando sin el coche conectado (ni el Bluetooth de otro vehículo) y sin moverte
 * más de [RADIUS_M] metros durante [limitMs]. Se acaba sola, porque navegando el GPS va cada segundo y,
 * con la app delante, la pantalla no se apaga. Con el coche o el otro vehículo conectado nunca (y vuelve
 * a contar desde que se desconecta).
 *
 * Los tiempos, en ms del reloj SystemClock.elapsedRealtime.
 */
class ForgottenRoute(var limitMs: Long = LIMIT_MS) {
    private var anchor: LatLon? = null
    private var since = 0L

    /** Empieza una ruta: cuenta desde [now]. */
    fun reset(now: Long) {
        anchor = null
        since = now
    }

    /**
     * Una posición nueva: si te has alejado más de [RADIUS_M] metros de donde estabas, vuelve a contar. Las
     * aproximadas bailan mucho sin que te muevas: esas, solo si te alejas además los metros de [doubt].
     */
    fun moved(p: LatLon, now: Long, doubt: Double = 0.0) {
        val a = anchor
        if (a == null) {
            anchor = p
        } else if (Geo.distance(a, p) > RADIUS_M + doubt) {
            anchor = p
            since = now
        }
    }

    /** Si la ruta ya se puede dar por olvidada. Sin posiciones (sin señal) también cuenta el tiempo. */
    fun isForgotten(now: Long, inCar: Boolean): Boolean {
        if (inCar) {
            since = now
            return false
        }
        return now - since >= limitMs
    }

    /** Lo que dice la voz al acabarla. */
    fun farewell(): String {
        val minutes = (limitMs / 60_000L).coerceAtLeast(1L)
        return "Ruta terminada: llevabas $minutes ${if (minutes == 1L) "minuto" else "minutos"} sin moverte."
    }

    companion object {
        const val LIMIT_MS = 20 * 60_000L
        const val RADIUS_M = 150.0
    }
}
