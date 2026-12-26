package com.neonnav

import android.app.Application
import android.location.Location
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.neonnav.geo.Geo
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.Route
import com.neonnav.nav.NavEngine
import com.neonnav.net.ValhallaRouter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.math.cos
import kotlin.math.sin

/**
 * Conduce de verdad (con GPS simulado) una ruta real de Valhalla por Madrid:
 * Puerta del Sol → Estadio Santiago Bernabéu, con giros y una rotonda.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NavSimulationTest {

    private val spoken = mutableListOf<String>()
    private lateinit var route: Route
    private var clockNanos = 1_000_000_000L

    @Before
    fun setUp() {
        NavEngine.init(ApplicationProvider.getApplicationContext())
        NavEngine.awaitRadars()
        NavEngine.onSpeak = { spoken += it }
        route = load("valhalla_madrid.json")
    }

    private fun load(name: String): Route = ValhallaRouter.parse(javaClass.getResource("/$name")!!.readText())

    @After
    fun tearDown() {
        NavEngine.onSpeak = null
        NavEngine.stopNavigation()
    }

    private fun startOnRoute(name: String = "Estadio Santiago Bernabéu") {
        val end = route.points.last()
        val dest = Destination(name, "", end.lat, end.lon)
        NavEngine.setStateForTest(NavEngine.State.Preview(dest, route, loading = false, error = null))
        NavEngine.startNavigation()
    }

    private fun fix(p: LatLon, speed: Double, bearing: Double) {
        clockNanos += 1_000_000_000L
        val loc = Location("gps").apply {
            latitude = p.lat
            longitude = p.lon
            this.speed = speed.toFloat()
            this.bearing = ((bearing + 360.0) % 360.0).toFloat()
            accuracy = 6f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = clockNanos
        }
        NavEngine.onRawLocation(loc)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    }

    /** Punto a [meters] metros del inicio de la ruta, desplazado [side] metros a la derecha. */
    private fun pointAt(meters: Double, side: Double = 0.0): LatLon {
        val c = route.cumulative
        val m = meters.coerceIn(0.0, route.totalMeters)
        var i = 0
        while (i < c.size - 2 && c[i + 1] < m) i++
        val a = route.points[i]
        val b = route.points[i + 1]
        val len = c[i + 1] - c[i]
        val t = if (len > 0) (m - c[i]) / len else 0.0
        val p = LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
        if (side == 0.0) return p
        val brg = Math.toRadians(Geo.bearing(a, b) + 90.0)
        val dLat = side * cos(brg) / 111_320.0
        val dLon = side * sin(brg) / (111_320.0 * cos(Math.toRadians(p.lat)))
        return LatLon(p.lat + dLat, p.lon + dLon)
    }

    @Test
    fun drivesTheWholeRouteWithNoisyGpsAndArrives() {
        startOnRoute()
        val speed = 13.9 // 50 km/h
        var along = 0.0
        var step = 0
        val seen = mutableListOf<Int>()
        var arrived = false
        while (along <= route.totalMeters + 60) {
            // GPS con ruido lateral de hasta ±7 m, como en una ciudad real.
            val noise = listOf(0.0, 4.0, -3.0, 7.0, -6.0, 2.0)[step % 6]
            val p = pointAt(along, noise)
            fix(p, speed, Geo.bearing(pointAt(along), pointAt(along + 10)))
            when (val st = NavEngine.state.value) {
                is NavEngine.State.Navigating -> {
                    val idx = st.progress.maneuverIndex
                    if (seen.lastOrNull() != idx) seen += idx
                    assertTrue("Fuera de ruta a ${along.toInt()} m", NavEngine.location.value!!.onRoute)
                    assertEquals("No debería recalcular", false, st.rerouting)
                }
                is NavEngine.State.Arrived -> {
                    arrived = true
                    break
                }
                else -> fail("Estado inesperado: $st")
            }
            along += speed
            step++
        }
        println("Ruta: ${route.totalMeters.toInt()} m, ${route.maneuvers.size} maniobras; llegada a ${along.toInt()} m")
        println("Maniobras vistas: $seen")
        spoken.forEach { println("VOZ: $it") }

        assertTrue("No llegó al destino", arrived)
        assertEquals("Las maniobras deben avanzar en orden", seen.sorted(), seen)
        assertEquals(route.maneuvers.size - 1, seen.last())
        // Cada giro se anuncia al menos una vez.
        // (Salir de la rotonda no se anuncia: ya se dijo "toma la segunda salida".)
        route.maneuvers.drop(1).dropLast(1).filter { it.type != 27 }.forEach { m ->
            val key = (m.verbalPre ?: m.instruction).removeSuffix(".").take(25)
            assertTrue("Sin aviso para: ${m.instruction}", spoken.any { it.contains(key) })
        }
        assertTrue(spoken.last().contains("destino", ignoreCase = true))
        assertTrue("Encadena dos veces", spoken.none { it.contains("Después", true) && it.contains("Luego", true) })
        assertTrue("Repite el mismo mensaje seguido", spoken.zipWithNext().none { (a, b) -> a == b })
    }

    /** Las Palmas → Faro de Maspalomas por la GC-1, a la velocidad que calcula Valhalla en cada tramo. */
    @Test
    fun drivesGranCanariaByMotorwayAndRoundabouts() {
        route = load("valhalla_gran_canaria.json")
        startOnRoute("Faro de Maspalomas")
        var along = 0.0
        val seen = mutableListOf<Int>()
        var arrived = false
        var seconds = 0
        while (along <= route.totalMeters + 60 && seconds < 7200) {
            val st = NavEngine.state.value
            if (st is NavEngine.State.Arrived) {
                arrived = true
                break
            }
            st as NavEngine.State.Navigating
            val idx = st.progress.maneuverIndex
            if (seen.lastOrNull() != idx) seen += idx
            // Velocidad realista: la del tramo actual según Valhalla (autopista ~110 km/h, ciudad ~30).
            val current = route.maneuvers[(idx - 1).coerceAtLeast(0)]
            val speed = if (current.timeSeconds > 0) (current.lengthMeters / current.timeSeconds).coerceIn(5.0, 33.0) else 14.0
            fix(pointAt(along), speed, Geo.bearing(pointAt(along), pointAt(along + 10)))
            assertTrue("Fuera de ruta a ${along.toInt()} m", NavEngine.location.value!!.onRoute)
            along += speed
            seconds++
        }
        println("Gran Canaria: ${route.totalMeters.toInt()} m en ${seconds / 60} min simulados; maniobras $seen")
        spoken.forEach { println("VOZ: $it") }
        assertTrue("No llegó a Maspalomas", arrived)
        assertEquals(seen.sorted(), seen)
        assertTrue("Debe avisar de la salida 48 con antelación", spoken.any { it.startsWith("En") && it.contains("salida 48") })
        assertTrue("Ordinales en femenino", spoken.none { Regex("""salida \d+\.º""").containsMatchIn(it) })
        assertTrue("Repite el mismo mensaje seguido", spoken.zipWithNext().none { (a, b) -> a == b })
    }

    @Test
    fun recalculatesWhenLeavingTheRoute() {
        startOnRoute()
        val original = (NavEngine.state.value as NavEngine.State.Navigating).route
        var along = 0.0
        repeat(30) {
            fix(pointAt(along), 12.0, Geo.bearing(pointAt(along), pointAt(along + 10)))
            along += 12.0
        }
        // Nos salimos 150 m de la ruta y seguimos así unos segundos.
        repeat(6) { i ->
            fix(pointAt(along, 150.0 + i * 10), 10.0, 90.0)
        }
        val deadline = System.currentTimeMillis() + 30_000
        var rerouted: Route? = null
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            val st = NavEngine.state.value as NavEngine.State.Navigating
            if (!st.rerouting && st.route !== original) {
                rerouted = st.route
                break
            }
            Thread.sleep(100)
        }
        spoken.forEach { println("VOZ: $it") }
        assertTrue("Debe decir 'Recalculando'", spoken.contains("Recalculando."))
        assertNotSame(original, rerouted ?: original)
        assertTrue("La nueva ruta no llegó a tiempo (¿sin internet?)", rerouted != null)
        println("Nueva ruta: ${rerouted!!.totalMeters.toInt()} m, ${rerouted.maneuvers.size} maniobras")
    }
}
