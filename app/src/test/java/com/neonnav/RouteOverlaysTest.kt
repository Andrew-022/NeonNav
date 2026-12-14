package com.neonnav

import com.neonnav.geo.Geo
import com.neonnav.map.RouteOverlays
import com.neonnav.model.LatLon
import com.neonnav.model.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cuentas de la ruta difuminada y del punto del destino en el borde (sin mapa). */
class RouteOverlaysTest {

    // Tres tramos rectos de unos 111 m cada uno (0,001° de latitud) hacia el norte y luego al este.
    private val route = Route(
        points = listOf(LatLon(28.0, -15.4), LatLon(28.001, -15.4), LatLon(28.002, -15.4), LatLon(28.002, -15.399)),
        maneuvers = emptyList(),
        lengthMeters = 0.0,
        durationSeconds = 0.0,
    )

    @Test
    fun sliceKeepsTheInnerPointsAndInterpolatesTheEnds() {
        val c = route.cumulative
        val from = c[1] / 2
        val to = c[2] + 20.0
        val part = route.slice(from, to)
        assertEquals(4, part.size)
        assertEquals(route.points[1], part[1])
        assertEquals(route.points[2], part[2])
        assertEquals(from, Geo.distance(route.points[0], part.first()), 0.01)
        assertEquals(20.0, Geo.distance(route.points[2], part.last()), 0.05)
        // El tramo cercano y el lejano se tocan justo en el mismo punto.
        assertEquals(route.slice(0.0, to).last(), route.slice(to, route.totalMeters).first())
    }

    @Test
    fun pointAtAndSegmentAtStayInsideTheRoute() {
        assertEquals(route.points.first(), route.pointAt(-5.0))
        assertEquals(route.points.last(), route.pointAt(route.totalMeters + 5.0))
        assertEquals(0, route.segmentAt(0.0))
        assertEquals(1, route.segmentAt(route.cumulative[1]))
        assertEquals(2, route.segmentAt(route.totalMeters))
        assertEquals(2, route.slice(route.totalMeters, route.totalMeters).size)
    }

    @Test
    fun fadeStopsAreAlwaysIncreasingAndInsideTheLine() {
        val normal = RouteOverlays.fadeStops(nearMeters = 120.0, clearMeters = 10.0, solidMeters = 60.0)
        assertEquals(10.0 / 120.0, normal.clear, 1e-9)
        assertEquals(0.5, normal.solid, 1e-9)
        // Al llegar al destino el tramo es más corto que el degradado: no se sale de 0..1.
        val short = RouteOverlays.fadeStops(nearMeters = 30.0, clearMeters = 10.0, solidMeters = 60.0)
        assertTrue(short.clear < short.solid)
        assertEquals(1.0, short.solid, 1e-9)
        val tiny = RouteOverlays.fadeStops(nearMeters = 5.0, clearMeters = 10.0, solidMeters = 60.0)
        assertTrue(tiny.clear < tiny.solid && tiny.solid <= 1.0)
    }

    @Test
    fun theFadeStartsFromTheSameColorMadeTransparent() {
        assertEquals("rgba(245,117,182,0)", RouteOverlays.transparent("#f575b6"))
        assertEquals("rgba(255,0,170,0)", RouteOverlays.transparent("#F0A"))
        assertEquals("rgba(48,56,80,0)", RouteOverlays.transparent("rgba(48,56,80,0.75)"))
        assertEquals("rgba(0,0,0,0)", RouteOverlays.transparent("rgba(0,0,0,0)"))
        assertEquals("rgba(0,0,0,0)", RouteOverlays.transparent("none"))
    }

    @Test
    fun edgePointFollowsTheDirectionUntilTheBorder() {
        // Rectángulo 0..400 x 0..800, flecha en (200, 500).
        val up = RouteOverlays.edgePoint(0f, 0f, 400f, 800f, 200f, 500f, 0f, -1f)!!
        assertEquals(200f, up.x, 1e-3f)
        assertEquals(0f, up.y, 1e-3f)
        val upRight = RouteOverlays.edgePoint(0f, 0f, 400f, 800f, 200f, 500f, 1f, -1f)!!
        assertEquals(400f, upRight.x, 1e-3f)
        assertEquals(300f, upRight.y, 1e-3f)
        val behind = RouteOverlays.edgePoint(0f, 0f, 400f, 800f, 200f, 500f, -0.1f, 1f)!!
        assertEquals(800f, behind.y, 1e-3f)
        assertEquals(170f, behind.x, 1e-3f)
        // Un origen fuera del rectángulo se mete dentro antes de buscar el borde.
        val outside = RouteOverlays.edgePoint(0f, 0f, 400f, 800f, -50f, 900f, 0f, -1f)!!
        assertEquals(0f, outside.x, 1e-3f)
        assertEquals(0f, outside.y, 1e-3f)
        assertNull(RouteOverlays.edgePoint(0f, 0f, 400f, 800f, 200f, 500f, 0f, 0f))
        assertNull(RouteOverlays.edgePoint(10f, 0f, 10f, 800f, 200f, 500f, 0f, 1f))
    }

    @Test
    fun towardsWalksTheStraightLineToTheDestination() {
        val from = LatLon(28.0, -15.4)
        val to = LatLon(28.1, -15.3)   // unos 15 km al noreste
        val p = RouteOverlays.towards(from, to, 100.0)
        assertEquals(100.0, Geo.distance(from, p), 0.5)
        // Mismo rumbo que el destino (la recta, no otra dirección).
        assertEquals(Geo.bearing(from, to), Geo.bearing(from, p), 0.5)
        // Más lejos que el destino: el propio destino.
        assertEquals(to, RouteOverlays.towards(from, to, 50_000.0))
    }

    private fun pt(x: Float, y: Float) = RouteOverlays.ScreenPoint(x, y)

    @Test
    fun destinationSpotUsesTheStraightLineFromTheArrow() {
        // Pantalla 0..400 x 0..800 sin márgenes, flecha abajo en (200, 600).
        val frame = RouteOverlays.Frame(0f, 0f, 400f, 800f)
        val arrow = pt(200f, 600f)
        val north = pt(200f, 580f)   // la recta hacia el destino sube por la pantalla

        // Destino lejos por delante, fuera de pantalla: punto arriba del todo, encima de la flecha.
        val ahead = RouteOverlays.destinationSpot(frame, 0f, arrow, north, pt(200f, -3000f))!!
        assertEquals(200f, ahead.x, 1e-3f)
        assertEquals(0f, ahead.y, 1e-3f)

        // El fallo del móvil: destino detrás de la cámara, su proyección sale en espejo (abajo).
        // El punto tiene que ir arriba, hacia donde está de verdad, no abajo.
        val mirrored = RouteOverlays.destinationSpot(frame, 0f, arrow, north, pt(200f, 700f))!!
        assertEquals(0f, mirrored.y, 1e-3f)

        // Sin proyección posible: también por la recta.
        assertEquals(0f, RouteOverlays.destinationSpot(frame, 0f, arrow, north, null)!!.y, 1e-3f)

        // Destino en pantalla y por delante: no hace falta el punto.
        assertNull(RouteOverlays.destinationSpot(frame, 0f, arrow, north, pt(200f, 300f)))

        // Diagonal: arriba a la izquierda, sale por el borde izquierdo a la altura que toca.
        val upLeft = RouteOverlays.destinationSpot(frame, 10f, arrow, pt(190f, 590f), pt(-500f, -100f))!!
        assertEquals(10f, upLeft.x, 1e-3f)
        assertEquals(410f, upLeft.y, 1e-3f)

        // Destino detrás de la flecha (abajo): punto en el borde de abajo.
        val behind = RouteOverlays.destinationSpot(frame, 0f, arrow, pt(200f, 620f), pt(200f, 5000f))!!
        assertEquals(800f, behind.y, 1e-3f)
    }

    @Test
    fun carFramesReachTheScreenEdgesAroundTheCards() {
        // Pantalla dividida de Android Auto: superficie 1190x700, se ven 770 px (el resto queda bajo
        // la tarjeta de música) y la zona visible es una franja centrada (343..439) bajo la tarjeta.
        val frames = RouteOverlays.carEdgeFrames(1190f, 700f, 343f, 230f, 439f, 700f, snap = 48f, extra = 12f, tripCard = 110f)
        assertEquals(listOf(RouteOverlays.Frame(343f, 0f, 770f, 700f), RouteOverlays.Frame(0f, 230f, 770f, 590f)), frames)

        // Sin tarjetas (mapa a pantalla dividida, sin navegar): un rectángulo, el que se ve.
        assertEquals(listOf(RouteOverlays.Frame(0f, 0f, 770f, 700f)), RouteOverlays.carEdgeFrames(1190f, 700f, 0f, 0f, 770f, 700f, 48f, 12f, 110f))
        // Pantalla entera.
        assertEquals(1190f, RouteOverlays.carEdgeFrames(1190f, 700f, 343f, 230f, 847f, 700f, 48f, 12f, 110f).first().right, 1e-3f)

        val arrow = pt(391f, 565f)
        // Hacia la izquierda: hasta el borde de la pantalla (no se queda junto a la flecha).
        val left = RouteOverlays.destinationSpot(frames, 17f, arrow, pt(381f, 565f), null)!!
        assertEquals(17f, left.x, 1e-3f)
        // Arriba a la izquierda: la recta sale bajo la tarjeta de las indicaciones; el punto se
        // corre por el borde de la izquierda hasta debajo de ella.
        val upLeft = RouteOverlays.destinationSpot(frames, 17f, arrow, pt(391f - 26.6f, 565f - 31.8f), null)!!
        assertEquals(pt(17f, 247f), upLeft)
        // Casi recto hacia arriba, pero por encima de la tarjeta: arriba, a su derecha.
        assertEquals(pt(360f, 17f), RouteOverlays.destinationSpot(frames, 17f, arrow, pt(389f, 555f), null))
        // A la izquierda y un poco hacia atrás: en el borde, justo encima de la tarjeta del viaje
        // (no junto a la flecha, que es donde choca la recta con la tarjeta).
        assertEquals(pt(17f, 573f), RouteOverlays.destinationSpot(frames, 17f, arrow, pt(359f, 573f), null))
        // Abajo a la izquierda: abajo, a la derecha de la tarjeta del viaje.
        assertEquals(pt(360f, 683f), RouteOverlays.destinationSpot(frames, 17f, arrow, pt(381f, 575f), null))
        // A la derecha: hasta el borde de lo que se ve (770), no hasta la zona visible (439).
        assertEquals(753f, RouteOverlays.destinationSpot(frames, 17f, arrow, pt(401f, 565f), null)!!.x, 1e-3f)
        // Recto: hasta arriba del todo (a la derecha de la tarjeta de las indicaciones no hay nada).
        val ahead = RouteOverlays.destinationSpot(frames, 17f, arrow, pt(391f, 545f), null)!!
        assertEquals(17f, ahead.y, 1e-3f)
        // Recto hacia abajo: hasta abajo del todo.
        assertEquals(683f, RouteOverlays.destinationSpot(frames, 17f, arrow, pt(391f, 585f), null)!!.y, 1e-3f)
    }
}
