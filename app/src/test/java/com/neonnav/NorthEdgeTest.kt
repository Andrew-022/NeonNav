package com.neonnav

import com.neonnav.geo.Geo
import com.neonnav.map.RouteOverlays
import com.neonnav.map.RouteOverlays.Frame
import com.neonnav.map.RouteOverlays.ScreenPoint
import com.neonnav.model.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * La N del norte en el borde del mapa, y los tramos del borde del móvil que tapan los botones de
 * la derecha y la pestaña de misiones (sin mapa: píxeles de una pantalla de 1080 x 2400).
 */
class NorthEdgeTest {

    private val inset = 45f
    private val gap = 45f

    // Lo que no tapan los paneles, los botones de la derecha, la pestaña de misiones y la flecha.
    private val free = Frame(0f, 200f, 1080f, 2200f)
    private val buttons = Frame(888f, 930f, 1044f, 1470f)
    private val missionTab = Frame(0f, 1100f, 120f, 1300f)
    private val arrow = ScreenPoint(540f, 1640f)

    private val plain = listOf(free)
    private val phone = RouteOverlays.phoneEdgeFrames(free, missionTab, buttons, gap, inset)

    /** Dónde va la N con el mapa girado [cameraBearing] grados (lo de arriba de la pantalla). */
    private fun north(frames: List<Frame>, cameraBearing: Double): ScreenPoint {
        val probe = RouteOverlays.towardsBearing(arrow, 0.0, cameraBearing)
        val spot = RouteOverlays.northSpot(frames, inset, arrow, probe)
        assertNotNull("Sin sitio para la N", spot)
        return spot!!
    }

    private fun assertAt(x: Float, y: Float, p: ScreenPoint) {
        assertEquals("x de $p", x, p.x, 0.5f)
        assertEquals("y de $p", y, p.y, 0.5f)
    }

    @Test
    fun northGoesAroundTheEdgeAsTheMapTurns() {
        assertAt(540f, 245f, north(plain, 0.0)) // Mirando al norte: arriba, encima de la flecha.
        assertAt(45f, 1640f, north(plain, 90.0)) // Mirando al este: a la izquierda.
        assertAt(540f, 2155f, north(plain, 180.0)) // Mirando al sur: abajo.
        assertAt(1035f, 1640f, north(plain, 270.0)) // Mirando al oeste: a la derecha.
        assertAt(1035f, 1145f, north(plain, 315.0)) // Mirando al noroeste: arriba a la derecha.
    }

    @Test
    fun onThePhoneItSlidesPastTheButtonsAndTheMissionTab() {
        // Mirando al noroeste caería detrás de los botones de la derecha: se queda justo encima.
        assertAt(1035f, buttons.top - gap, north(phone, 315.0))
        // Mirando al noreste caería detrás de la pestaña de misiones: también se queda encima.
        assertAt(45f, missionTab.top - gap, north(phone, 45.0))
        // Cuando no tapa nada, va donde iría sin los botones.
        assertAt(540f, 245f, north(phone, 0.0))
        assertAt(45f, 1640f, north(phone, 90.0))
        assertAt(1035f, 1640f, north(phone, 270.0))
        assertAt(540f, 2155f, north(phone, 180.0))
    }

    @Test
    fun withoutButtonsThePhoneEdgeIsTheWholeFreeArea() {
        val open = RouteOverlays.phoneEdgeFrames(free, null, null, gap, inset)
        for (bearing in listOf(0.0, 45.0, 90.0, 135.0, 180.0, 225.0, 270.0, 315.0)) {
            val alone = north(plain, bearing)
            assertAt(alone.x, alone.y, north(open, bearing))
        }
    }

    @Test
    fun destinationDotStillHidesWhenTheDestinationIsOnScreen() {
        val probe = RouteOverlays.towardsBearing(arrow, 0.0, 0.0)
        // Delante y a la vista (también al lado de los botones): no hace falta el punto del borde.
        assertNull(RouteOverlays.destinationSpot(phone, inset, arrow, probe, ScreenPoint(540f, 1000f)))
        assertNull(RouteOverlays.destinationSpot(phone, inset, arrow, probe, ScreenPoint(860f, 1200f)))
        // Fuera de la pantalla, por la derecha a la altura de los botones: se corre por el borde.
        val dest = ScreenPoint(1500f, 1145f)
        val towards = ScreenPoint(arrow.x + (dest.x - arrow.x) / 10, arrow.y + (dest.y - arrow.y) / 10)
        val spot = RouteOverlays.destinationSpot(phone, inset, arrow, towards, dest)
        assertNotNull("Sin punto en el borde", spot)
        assertEquals(1035f, spot!!.x, 0.5f)
        assertEquals(true, spot.y <= buttons.top - gap + 0.5f || spot.y >= buttons.bottom + gap - 0.5f)
    }

    @Test
    fun probesPointNorth() {
        val p = LatLon(28.1235, -15.4363)
        val n = RouteOverlays.northOf(p, 100.0)
        assertEquals(100.0, Geo.distance(p, n), 0.5)
        assertEquals(0.0, Geo.bearing(p, n), 0.01)
        assertEquals(89.9, RouteOverlays.northOf(LatLon(89.95, 0.0), 100.0).lat, 1e-9)
        // Con el mapa sin girar, el norte está arriba; mirando al este, a la izquierda.
        assertAt(540f, 1600f, RouteOverlays.towardsBearing(arrow, 0.0, 0.0))
        assertAt(500f, 1640f, RouteOverlays.towardsBearing(arrow, 0.0, 90.0))
    }
}
