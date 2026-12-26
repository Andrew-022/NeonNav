package com.neonnav

import com.neonnav.model.LatLon
import com.neonnav.nav.ForgottenRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForgottenRouteTest {
    private val min = 60_000L
    private val home = LatLon(28.1406, -15.4309)

    /** [meters] metros al sur de [home]. */
    private fun south(meters: Double) = LatLon(home.lat - meters / 111_195.0, home.lon)

    @Test
    fun aRouteLeftOnAtHomeEndsAfterTwentyMinutes() {
        val f = ForgottenRoute()
        f.reset(0)
        // El GPS de casa baila unos metros (y alguna vez 20-30): sigues en el mismo sitio.
        var t = 0L
        var k = 0
        while (t < 20 * min) {
            f.moved(south(listOf(0.0, 3.0, 25.0, 1.0)[k++ % 4]), t)
            t += 1000
        }
        assertFalse(f.isForgotten(20 * min - 1, inCar = false))
        assertTrue(f.isForgotten(20 * min, inCar = false))
    }

    @Test
    fun movingAwayStartsTheCountAgain() {
        val f = ForgottenRoute()
        f.reset(0)
        f.moved(home, 0)
        // A los 15 minutos te alejas 200 m (te has puesto en marcha): vuelve a contar desde ahí.
        f.moved(south(200.0), 15 * min)
        assertFalse(f.isForgotten(30 * min, inCar = false))
        assertTrue(f.isForgotten(35 * min, inCar = false))
        // Avanzar 100 m (como un atasco muy parado) no vuelve a contar: sigues casi en el mismo sitio.
        f.moved(south(300.0), 35 * min)
        assertTrue(f.isForgotten(36 * min, inCar = false))
        // Otros 200 m más allá, sí.
        f.moved(south(500.0), 36 * min)
        assertFalse(f.isForgotten(37 * min, inCar = false))
    }

    @Test
    fun withTheCarConnectedItNeverEnds() {
        val f = ForgottenRoute()
        f.reset(0)
        f.moved(home, 0)
        assertFalse(f.isForgotten(60 * min, inCar = true))
        // Al desconectar el coche (lo normal: se ha apagado), otros 20 minutos desde entonces.
        assertFalse(f.isForgotten(79 * min, inCar = false))
        assertTrue(f.isForgotten(80 * min, inCar = false))
    }

    @Test
    fun withoutAnySignalTheTimeStillCounts() {
        val f = ForgottenRoute()
        f.reset(5 * min)
        assertFalse(f.isForgotten(24 * min, inCar = false))
        assertTrue(f.isForgotten(25 * min, inCar = false))
    }

    @Test
    fun approximatePositionsOnlyCountIfYouReallyMove() {
        val f = ForgottenRoute()
        f.reset(0)
        f.moved(home, 0)
        // En casa y sin GPS, las antenas dan sitios a cientos de metros: sigues sin moverte.
        for (t in 1..19) f.moved(south(if (t % 2 == 0) 600.0 else -500.0), t * min, doubt = 800.0)
        assertTrue(f.isForgotten(20 * min, inCar = false))
        // En marcha, en cambio, cada vez estás más lejos: la ruta sigue.
        f.reset(20 * min)
        for (t in 1..60) f.moved(south(t * 800.0), (20 + t) * min, doubt = 800.0)
        assertFalse(f.isForgotten(80 * min, inCar = false))
    }

    @Test
    fun theVoiceSaysHowLong() {
        assertEquals("Ruta terminada: llevabas 20 minutos sin moverte.", ForgottenRoute().farewell())
        assertEquals("Ruta terminada: llevabas 1 minuto sin moverte.", ForgottenRoute(limitMs = 60_000L).farewell())
    }
}
