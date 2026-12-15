package com.neonnav.map

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Cada cuánto se vuelve a pintar el mapa mientras sigue tu posición, para no gastar batería de más.
 *
 * Antes, cada posición del GPS (una por segundo) movía la flecha y la cámara con una animación de casi
 * un segundo, pintando el mapa a lo que diera la pantalla: 90-130 veces por segundo en el coche y hasta
 * 120 en el móvil, sin parar, aunque estuvieras quieto (el GPS baila unos metros). Ahora:
 * - la flecha da [PHONE_STEPS] pasos por segundo en el móvil y [CAR_STEPS] en el coche (Android Auto manda
 *   la pantalla del coche como vídeo, normalmente a 30 imágenes por segundo: más no se ve);
 * - el mapa no pinta más de [maxFps] fotogramas por segundo, tampoco al moverlo con el dedo;
 * - parado, el baile del GPS no mueve la flecha ni la cámara, así que el mapa no se vuelve a pintar.
 */
object FollowPacing {
    const val PHONE_STEPS = 60
    const val CAR_STEPS = 30

    /**
     * Por debajo de esta velocidad (m/s, 3,6 km/h) estás parado. Dentro de casa el GPS no suele dar la
     * velocidad y se calcula con lo que salta la posición, así que queda algo por encima de cero.
     */
    const val STILL_SPEED = 1.0

    /**
     * Lo que puede bailar el GPS estando parado (m) sin que se mueva la flecha; si el GPS va peor (dentro
     * de casa, 15-20 m de precisión), hasta la mitad de su precisión.
     */
    const val STILL_METERS = 6.0

    /** Lo que puede girar la flecha estando parado (grados) sin que se mueva. */
    const val STILL_DEGREES = 3.0

    /**
     * El zoom que sigue a la velocidad se acerca al que toca un 63 % en este tiempo (s), vaya el mapa
     * a los fotogramas que vaya. Es lo que hacía antes a 60 fotogramas por segundo (un 4 % en cada uno).
     */
    const val ZOOM_EASE_SECONDS = 0.4

    /**
     * Fotogramas por segundo, como mucho, del mapa. En el coche, algo más que los pasos de la flecha: si
     * fuera justo lo mismo, el mapa se perdería alguno y la flecha iría a unos 25 pasos por segundo.
     */
    fun maxFps(isCar: Boolean): Int = if (isCar) 40 else 60

    /**
     * Cada cuántos ms, como mucho, se da un paso de la animación de la flecha. Con 4 ms de margen, porque
     * los fotogramas de la pantalla no llegan siempre a la misma hora: a 120 Hz, 60 pasos por segundo
     * en el móvil (uno de cada dos fotogramas) y 30 en el coche (uno de cada cuatro).
     */
    fun stepMs(isCar: Boolean): Long = 1000L / (if (isCar) CAR_STEPS else PHONE_STEPS) - 4

    /**
     * Si una posición nueva es solo el baile del GPS estando parado: a [speed] m/s, a [moved] metros de
     * donde está la flecha, con [accuracy] metros de precisión y girando de [fromBearing] a [toBearing] grados.
     */
    fun isJitter(speed: Double, moved: Double, accuracy: Double, fromBearing: Double, toBearing: Double): Boolean =
        speed < STILL_SPEED &&
            moved < max(STILL_METERS, accuracy / 2) &&
            abs(turn(fromBearing, toBearing)) < STILL_DEGREES

    /** El zoom [current] acercándose a [target] tras [dtMs] ms (contando como mucho 250, por si hubo una pausa). */
    fun easeZoom(current: Double, target: Double, dtMs: Long): Double {
        val dt = dtMs.coerceIn(0L, 250L) / 1000.0
        return current + (target - current) * (1.0 - exp(-dt / ZOOM_EASE_SECONDS))
    }

    /** El giro más corto de [from] a [to], en grados, entre -180 y 180. */
    fun turn(from: Double, to: Double): Double = ((to - from + 540.0) % 360.0) - 180.0
}
