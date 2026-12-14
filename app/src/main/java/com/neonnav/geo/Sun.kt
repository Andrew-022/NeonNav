package com.neonnav.geo

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Dónde está el sol, para el estilo automático (de día o de noche). Son las fórmulas de baja
 * precisión del Astronomical Almanac: la salida y la puesta salen con uno o dos minutos de error,
 * de sobra para cambiar los colores del mapa. No necesita internet.
 */
object Sun {
    /** Altura del centro del sol al salir o ponerse (grados): cuenta la refracción y su radio. */
    const val HORIZON = -0.833

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE

    /** Cada cuánto se mira, buscando la próxima salida o puesta. */
    private const val STEP = 5 * MINUTE

    /** Hasta dónde se busca: más allá, es la noche o el día polar. */
    private const val SEARCH = 36 * HOUR

    /** Altura del sol en grados sobre el horizonte (negativa si está por debajo) en ese momento y lugar. */
    fun altitude(epochMillis: Long, lat: Double, lon: Double): Double {
        val n = epochMillis / 86_400_000.0 + 2_440_587.5 - 2_451_545.0 // días desde el 1-1-2000 a mediodía
        val meanLongitude = (280.460 + 0.9856474 * n).mod(360.0)
        val anomaly = Math.toRadians((357.528 + 0.9856003 * n).mod(360.0))
        val eclipticLongitude = Math.toRadians(meanLongitude + 1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly))
        val obliquity = Math.toRadians(23.439 - 0.0000004 * n)
        val rightAscension = atan2(cos(obliquity) * sin(eclipticLongitude), cos(eclipticLongitude))
        val declination = asin(sin(obliquity) * sin(eclipticLongitude))
        val siderealTime = Math.toRadians((280.46061837 + 360.98564736629 * n).mod(360.0) + lon)
        val hourAngle = siderealTime - rightAscension
        val phi = Math.toRadians(lat)
        return Math.toDegrees(asin(sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hourAngle)))
    }

    /** Es de día: el sol ya ha salido y todavía no se ha puesto. */
    fun isDay(epochMillis: Long, lat: Double, lon: Double): Boolean = altitude(epochMillis, lat, lon) > HORIZON

    /**
     * La próxima salida o puesta del sol después de [epochMillis] (la que toque), con un segundo de
     * margen, o null si no hay ninguna en las próximas 36 horas (noche o día polar).
     */
    fun nextChange(epochMillis: Long, lat: Double, lon: Double): Long? {
        val dayNow = isDay(epochMillis, lat, lon)
        var before = epochMillis
        while (before - epochMillis < SEARCH) {
            val after = before + STEP
            if (isDay(after, lat, lon) != dayNow) {
                var lo = before
                var hi = after
                while (hi - lo > 1_000) {
                    val mid = (lo + hi) / 2
                    if (isDay(mid, lat, lon) == dayNow) lo = mid else hi = mid
                }
                return hi
            }
            before = after
        }
        return null
    }
}
