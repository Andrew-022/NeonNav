package com.neonnav

import com.neonnav.map.FollowPacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowPacingTest {
    @Test
    fun theArrowStepsHalfAsOftenInTheCar() {
        // A 120 Hz (un fotograma cada 8,3 ms): un paso de cada dos en el móvil y de cada cuatro en el coche;
        // a 60 Hz, uno de cada uno y de cada dos; a 90 Hz, de cada dos y de cada tres.
        assertEquals(12L, FollowPacing.stepMs(isCar = false))
        assertEquals(29L, FollowPacing.stepMs(isCar = true))
        for ((hz, phoneEvery, carEvery) in listOf(Triple(120, 2, 4), Triple(60, 1, 2), Triple(90, 2, 3))) {
            val frame = 1000.0 / hz
            assertEquals(phoneEvery, framesPerStep(frame, FollowPacing.stepMs(isCar = false)))
            assertEquals(carEvery, framesPerStep(frame, FollowPacing.stepMs(isCar = true)))
        }
        // El mapa, como mucho a 60 en el móvil y a 40 en el coche: algo más que los 30 pasos de la flecha.
        assertEquals(60, FollowPacing.maxFps(isCar = false))
        assertEquals(40, FollowPacing.maxFps(isCar = true))
        assertTrue(FollowPacing.maxFps(isCar = true) > FollowPacing.CAR_STEPS)
    }

    /** Cada cuántos fotogramas de [frame] ms da un paso una animación que espera [stepMs] ms entre pasos. */
    private fun framesPerStep(frame: Double, stepMs: Long): Int {
        var n = 1
        while (n * frame < stepMs) n++
        return n
    }

    @Test
    fun standingStillTheGpsWobbleDoesNotMoveTheArrow() {
        // Aparcado con buen GPS: baila un par de metros, a 0,2 m/s y sin girar.
        assertTrue(FollowPacing.isJitter(speed = 0.2, moved = 2.0, accuracy = 4.0, fromBearing = 150.0, toBearing = 150.0))
        assertTrue(FollowPacing.isJitter(speed = 0.0, moved = 5.9, accuracy = 4.0, fromBearing = 359.0, toBearing = 1.0))
        // En casa (medido en el móvil): sin velocidad del GPS, saltos de menos de 1 m con 15-20 m de
        // precisión; la velocidad sale de los saltos. Y alguno más grande, dentro de la mitad de la precisión.
        assertTrue(FollowPacing.isJitter(speed = 0.8, moved = 0.8, accuracy = 20.0, fromBearing = 150.0, toBearing = 150.0))
        assertTrue(FollowPacing.isJitter(speed = 0.5, moved = 9.0, accuracy = 20.0, fromBearing = 150.0, toBearing = 150.0))
        // Andando, conduciendo, un salto grande o un giro: sí se mueve.
        assertFalse(FollowPacing.isJitter(speed = 1.4, moved = 1.4, accuracy = 5.0, fromBearing = 150.0, toBearing = 150.0))
        assertFalse(FollowPacing.isJitter(speed = 14.0, moved = 14.0, accuracy = 5.0, fromBearing = 150.0, toBearing = 150.0))
        assertFalse(FollowPacing.isJitter(speed = 2.0, moved = 2.0, accuracy = 20.0, fromBearing = 150.0, toBearing = 150.0))
        assertFalse(FollowPacing.isJitter(speed = 0.3, moved = 6.0, accuracy = 4.0, fromBearing = 150.0, toBearing = 150.0))
        assertFalse(FollowPacing.isJitter(speed = 0.3, moved = 10.0, accuracy = 20.0, fromBearing = 150.0, toBearing = 150.0))
        assertFalse(FollowPacing.isJitter(speed = 0.3, moved = 1.0, accuracy = 4.0, fromBearing = 150.0, toBearing = 170.0))
        assertFalse(FollowPacing.isJitter(speed = 0.3, moved = 1.0, accuracy = 4.0, fromBearing = 358.0, toBearing = 5.0))
    }

    @Test
    fun theZoomEasesTheSameAtAnyFrameRate() {
        // Como antes a 60 fotogramas por segundo: un 4 % del camino en cada uno.
        assertEquals(16.3 + 0.7 * 0.04, FollowPacing.easeZoom(16.3, 17.0, 17), 0.002)
        // En 0,4 s, un 63 % del camino, a 50 fotogramas por segundo (20 ms) como a 25 (40 ms).
        var fast = 16.3
        repeat(20) { fast = FollowPacing.easeZoom(fast, 17.0, 20) }
        var slow = 16.3
        repeat(10) { slow = FollowPacing.easeZoom(slow, 17.0, 40) }
        assertEquals(16.3 + 0.7 * 0.632, fast, 0.001)
        assertEquals(fast, slow, 1e-9)
        // Sin tiempo no se mueve, y tras una pausa larga cuenta como mucho un cuarto de segundo.
        assertEquals(16.3, FollowPacing.easeZoom(16.3, 17.0, 0), 1e-9)
        assertEquals(FollowPacing.easeZoom(16.3, 17.0, 250), FollowPacing.easeZoom(16.3, 17.0, 60_000), 1e-9)
    }

    @Test
    fun turnsGoTheShortWayRound() {
        assertEquals(20.0, FollowPacing.turn(150.0, 170.0), 1e-9)
        assertEquals(2.0, FollowPacing.turn(359.0, 1.0), 1e-9)
        assertEquals(-2.0, FollowPacing.turn(1.0, 359.0), 1e-9)
        assertEquals(-90.0, FollowPacing.turn(0.0, 270.0), 1e-9)
    }
}
