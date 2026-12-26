package com.neonnav

import android.app.Application
import android.location.Location
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.neonnav.car.RadarAlertPlan
import com.neonnav.geo.Geo
import com.neonnav.map.MapThemes
import com.neonnav.map.RadarIcons
import com.neonnav.model.LatLon
import com.neonnav.nav.NavEngine
import com.neonnav.radar.Radar
import com.neonnav.radar.RadarBannerView
import com.neonnav.radar.RadarWatch
import com.neonnav.radar.Radars
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RadarTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val spoken = mutableListOf<String>()

    @Before
    fun setUp() {
        NavEngine.init(app)
        NavEngine.awaitRadars()
        NavEngine.onSpeak = { spoken += it }
    }

    @After
    fun tearDown() {
        NavEngine.onSpeak = null
    }

    // ------------------------------------------------------------------ Los datos

    @Test
    fun theSpainListLoads() {
        val radars = Radars.load(app)
        assertTrue("Los de toda España: ${radars.size}", radars.size > 2500)
        assertEquals("Sin ids repetidos", radars.size, radars.map { it.id }.toSet().size)
        // Península, Baleares, Canarias, Ceuta y Melilla.
        assertTrue(radars.all { it.lat in 27.6..43.9 && it.lon in -18.2..4.4 })
        assertTrue("Casi todos con sentido", radars.count { it.dirs.isNotEmpty() } > radars.size * 0.97)
        assertTrue("Casi todos con límite", radars.count { it.limit != null } > radars.size * 0.9)
        assertTrue(radars.all { r -> r.dirs.all { it in 0.0..360.0 } && (r.limit == null || r.limit in 10..130) })
        // Cada tramo con su inicio, su fin y su largo.
        val starts = radars.filter { it.kind == Radar.Kind.SECTION_START }
        val ends = radars.filter { it.kind == Radar.Kind.SECTION_END }
        assertTrue("Tramos: ${starts.size}", starts.size > 100)
        assertEquals(starts.size, starts.map { it.section }.toSet().size)
        assertEquals(starts.map { it.section }.toSet(), ends.map { it.section }.toSet())
        assertTrue(starts.all { (it.length ?: 0.0) >= 150.0 })
        // Gran Canaria, la de siempre (revisada a mano): 17, todos con límite y sentido.
        val gc = radars.filter { it.lat in 27.7..28.25 && it.lon in -15.9..-15.3 }
        assertEquals(17, gc.size)
        assertTrue(gc.all { it.limit != null && it.dirs.isNotEmpty() })
        val start = gc.single { it.kind == Radar.Kind.SECTION_START }
        assertEquals("gc23", start.section)
        assertEquals(2591.0, start.length!!, 0.1)
        assertEquals(NavEngine.radars.size, radars.size)
    }

    @Test
    fun iconsDrawInEveryStyle() {
        for (theme in MapThemes.all(app)) {
            for (limit in listOf(30, 80, 100, null)) {
                val bmp = RadarIcons.bitmap(app, theme, limit)
                assertTrue(bmp.width > 0 && bmp.height > 0)
            }
        }
        val sign = RadarIcons.sign(80, 128)
        assertEquals(128, sign.width)
    }

    // ------------------------------------------------------------------ El avisador

    private val north = Radar("n", 28.0, -15.4, Radar.Kind.FIXED, 100, listOf(0.0), "GC-1 · km 15,3")

    @Test
    fun warnsOnceAheadInItsDirection() {
        val watch = RadarWatch(listOf(north))
        val out = drive(watch, from = move(28.0, -15.4, 180.0, 1200.0), heading = 0.0, speed = 25.0, seconds = 85)
        assertEquals(1, out.count { it.event is RadarWatch.Event.Ahead })
        val first = out.first { it.warning != null }
        assertTrue("Avisa a unos 22 s: ${first.warning!!.distance}", first.warning!!.distance in 500.0..560.0)
        val said = out.mapNotNull { it.speech }
        assertEquals(1, said.size)
        assertTrue(said[0], Regex("""Radar a (500|550) metros, límite 100\.""").matches(said[0]))
        assertTrue("A 90 km/h no pasa de 100", out.mapNotNull { it.warning }.none { it.over })
        assertNull("Pasado el radar, se quita el aviso", out.last().warning)
    }

    @Test
    fun thousandsOfFarRadarsChangeNothing() {
        // Como con los de toda España: miles por todas partes y uno en tu camino.
        val far = (0 until 6000).map { i ->
            Radar("f$i", 36.0 + (i % 80) * 0.1, -9.0 + (i / 80) * 0.17, Radar.Kind.FIXED, 120, listOf(0.0), "A-$i")
        }
        // Y uno a 1,5 km a tu lado, en una paralela.
        val side = move(28.0, -15.4, 90.0, 1500.0)
        val near = Radar("p", side.first, side.second, Radar.Kind.FIXED, 50, listOf(0.0), "Paralela")
        val out = drive(RadarWatch(far + near + north), from = move(28.0, -15.4, 180.0, 1200.0), heading = 0.0, speed = 25.0, seconds = 85)
        assertEquals(listOf("n"), out.mapNotNull { it.event as? RadarWatch.Event.Ahead }.map { it.radar.id })
        assertEquals(listOf("n"), out.mapNotNull { it.event as? RadarWatch.Event.Near }.map { it.radar.id })
    }

    @Test
    fun aSecondAlertComesJustBeforePassingIt() {
        for (kmh in listOf(50, 90, 120)) {
            val speed = kmh / 3.6
            val out = drive(RadarWatch(listOf(north)), from = move(28.0, -15.4, 180.0, 1200.0), heading = 0.0, speed = speed, seconds = 110)
            val near = out.mapNotNull { it.event as? RadarWatch.Event.Near }.single()
            // Quedan entre 5 y 6 segundos: con una posición por segundo no se puede afinar más.
            assertTrue("A $kmh km/h, a ${near.distance} m", near.distance / speed in 4.9..6.01)
            val at = out.indexOfFirst { it.event is RadarWatch.Event.Near }
            assertTrue("Después del primero, con tiempo para la frase", at - out.indexOfFirst { it.event is RadarWatch.Event.Ahead } >= 5)
            assertNull("Solo suena", out[at].speech)
        }
    }

    @Test
    fun aLateFirstAlertHasNoSecondOne() {
        // Entras en su calle a 150 m del radar: el segundo le pisaría la frase al primero.
        val out = drive(RadarWatch(listOf(north)), from = move(28.0, -15.4, 180.0, 150.0), heading = 0.0, speed = 14.0, seconds = 20)
        assertTrue(out.first().event is RadarWatch.Event.Ahead)
        assertEquals(1, out.count { it.event != null })
    }

    @Test
    fun redOnlyAboveTheLimit() {
        val start = move(28.0, -15.4, 180.0, 1200.0)
        // 27,8 m/s son 100,08 km/h: en el límite, no por encima.
        val at = drive(RadarWatch(listOf(north)), from = start, heading = 0.0, speed = 27.8, seconds = 40).mapNotNull { it.warning }
        assertTrue(at.isNotEmpty() && at.none { it.over })
        // 28,2 m/s son 101,5 km/h.
        val above = drive(RadarWatch(listOf(north)), from = start, heading = 0.0, speed = 28.2, seconds = 40).mapNotNull { it.warning }
        assertTrue(above.isNotEmpty() && above.all { it.over })
    }

    @Test
    fun ignoresTheOtherCarriagewayAndParallelRoads() {
        val watch = RadarWatch(listOf(north))
        // Por la otra calzada (hacia el sur).
        val south = drive(watch, from = move(28.0, -15.4, 0.0, 1200.0), heading = 180.0, speed = 25.0, seconds = 90)
        assertTrue(south.all { it.warning == null })
        // Por una carretera paralela a 300 m.
        val side = move(28.0, -15.4, 90.0, 300.0)
        val parallel = drive(RadarWatch(listOf(north)), from = move(side.first, side.second, 180.0, 1200.0), heading = 0.0, speed = 25.0, seconds = 90)
        assertTrue(parallel.all { it.warning == null })
    }

    @Test
    fun saysNothingWhenSlow() {
        val out = drive(RadarWatch(listOf(north)), from = move(28.0, -15.4, 180.0, 300.0), heading = 0.0, speed = 3.0, seconds = 60)
        assertTrue(out.all { it.warning == null && it.speech == null })
    }

    @Test
    fun sectionKeepsTheAverage() {
        val start = Radar("s", 28.0, -15.4, Radar.Kind.SECTION_START, 80, listOf(180.0), "GC-23 · km 1,4", "t", 2000.0)
        val endPos = move(28.0, -15.4, 180.0, 2000.0)
        val end = Radar("e", endPos.first, endPos.second, Radar.Kind.SECTION_END, 80, listOf(180.0), "GC-23 · km 4,0", "t")
        val out = drive(RadarWatch(listOf(start, end)), from = move(28.0, -15.4, 0.0, 800.0), heading = 180.0, speed = 20.0, seconds = 160)
        val said = out.mapNotNull { it.speech }
        assertTrue(said.toString(), said.first().startsWith("Radar de tramo a"))
        // El segundo aviso, al llegar al inicio; en el fin no, que ya se va midiendo la media.
        assertEquals(listOf("s"), out.mapNotNull { it.event as? RadarWatch.Event.Near }.map { it.radar.id })
        val inside = out.mapNotNull { it.warning }.filter { it.inSection }
        assertTrue("Dentro del tramo", inside.size > 60)
        assertEquals(72, inside.last().averageKmh)
        assertTrue(inside.none { it.over })
        val endEvent = out.mapNotNull { it.event }.filterIsInstance<RadarWatch.Event.SectionEnd>().single()
        assertEquals(72, endEvent.averageKmh)
        assertEquals("Fin del tramo, media de 72 kilómetros por hora.", said.last())
        assertNull(out.last().warning)
    }

    @Test
    fun sectionWarnsWhenTheAverageIsTooHigh() {
        val start = Radar("s", 28.0, -15.4, Radar.Kind.SECTION_START, 80, listOf(180.0), "GC-23", "t", 2000.0)
        val endPos = move(28.0, -15.4, 180.0, 2000.0)
        val end = Radar("e", endPos.first, endPos.second, Radar.Kind.SECTION_END, 80, listOf(180.0), "GC-23", "t")
        val out = drive(RadarWatch(listOf(start, end)), from = move(28.0, -15.4, 0.0, 800.0), heading = 180.0, speed = 25.0, seconds = 130)
        val said = out.mapNotNull { it.speech }
        assertEquals(1, said.count { it == "Tu media en el tramo pasa de 80." })
        assertTrue(out.mapNotNull { it.warning }.any { it.inSection && it.over })
    }

    @Test
    fun chainedSectionsKeepGoingAtSpeed() {
        // Dos tramos seguidos hacia el sur: el fin del primero es el inicio del segundo. A 120 km/h la
        // siguiente posición ya cae lejos de ese inicio: se sigue con el segundo sin esperar su aviso.
        val mid = move(28.0, -15.4, 180.0, 3000.0)
        val endPos = move(28.0, -15.4, 180.0, 6000.0)
        val radars = listOf(
            Radar("s1", 28.0, -15.4, Radar.Kind.SECTION_START, 120, listOf(180.0), "A-1 · km 10", "t1", 3000.0),
            Radar("e1", mid.first, mid.second, Radar.Kind.SECTION_END, 120, listOf(180.0), "A-1 · km 13", "t1"),
            Radar("s2", mid.first, mid.second, Radar.Kind.SECTION_START, 100, listOf(180.0), "A-1 · km 13", "t2", 3000.0),
            Radar("e2", endPos.first, endPos.second, Radar.Kind.SECTION_END, 100, listOf(180.0), "A-1 · km 16", "t2"),
        )
        val out = drive(RadarWatch(radars), from = move(28.0, -15.4, 0.0, 800.0), heading = 180.0, speed = 33.0, seconds = 230)
        val ends = out.mapNotNull { it.event }.filterIsInstance<RadarWatch.Event.SectionEnd>()
        assertEquals(listOf("t1", "t2"), ends.map { it.radar.section })
        assertTrue(ends.all { it.averageKmh in 118..119 })
        val said = out.mapNotNull { it.speech }
        assertEquals(said.toString(), 1, said.count { it.startsWith("Radar de tramo a") })
        assertTrue(said.toString(), said.contains("Fin del tramo, media de 119 kilómetros por hora. Empieza otro tramo, límite 100."))
        assertEquals("Fin del tramo, media de 119 kilómetros por hora.", said.last())
        // Dentro del segundo, la tarjeta es la suya (límite 100).
        assertTrue(out.mapNotNull { it.warning }.any { it.inSection && it.radar.id == "s2" })
    }

    @Test
    fun timanfayaHasASectionBetweenEachTwoCameras() {
        // LZ-67 (Lanzarote): cuatro cámaras y un tramo entre cada dos seguidas, en los dos sentidos.
        val lz = Radars.load(app).filter { it.section?.startsWith("lz67-") == true }
        assertEquals(12, lz.size)
        assertTrue(lz.all { it.limit == 60 && it.dirs.size == 1 })
        fun start(section: String) = lz.single { it.section == section && it.kind == Radar.Kind.SECTION_START }
        val a = start("lz67-ab")
        val b = start("lz67-bc")
        val c = start("lz67-cd")
        val d = lz.single { it.section == "lz67-cd" && it.kind == Radar.Kind.SECTION_END }
        // Hacia Tinajo, por las cámaras: un aviso al llegar y los tres tramos seguidos.
        val toB = Geo.bearing(LatLon(a.lat, a.lon), LatLon(b.lat, b.lon))
        val toD = Geo.bearing(LatLon(c.lat, c.lon), LatLon(d.lat, d.lon))
        val path = listOf(move(a.lat, a.lon, toB + 180.0, 800.0), a.lat to a.lon, b.lat to b.lon, c.lat to c.lon, d.lat to d.lon,
            move(d.lat, d.lon, toD, 600.0))
        val out = driveAlong(RadarWatch(NavEngine.radars), path, speed = 15.0)
        val ends = out.mapNotNull { it.event }.filterIsInstance<RadarWatch.Event.SectionEnd>()
        assertEquals(listOf("lz67-ab", "lz67-bc", "lz67-cd"), ends.map { it.radar.section })
        assertTrue(ends.toString(), ends.all { it.averageKmh in 52..55 })
        val said = out.mapNotNull { it.speech }
        assertEquals(said.toString(), "Radar de tramo a 300 metros, límite 60.", said.first())
        assertEquals(said.toString(), 2, said.count { it.endsWith("Empieza otro tramo, límite 60.") })
    }

    // ------------------------------------------------------------------ Con el motor y el coche

    @Test
    fun theEngineWarnsForARealRadar() {
        // GC-1, km 15,3, hacia Las Palmas (rumbo 10°).
        val radar = NavEngine.radars.first { it.label == "GC-1 · km 15,3" }
        val from = move(radar.lat, radar.lon, 190.0, 1000.0)
        val t0 = android.os.SystemClock.elapsedRealtimeNanos()
        var seen: RadarWatch.Warning? = null
        for (s in 0..30) {
            val p = move(from.first, from.second, 10.0, 27.0 * s)
            NavEngine.onRawLocation(fix(p.first, p.second, 10f, 27f, t0 + s * 1_000_000_000L))
            NavEngine.radar.value?.let { if (seen == null) seen = it }
        }
        assertNotNull("Debe avisar", seen)
        assertEquals(radar.id, seen!!.radar.id)
        // (Lo que se oye, y que haga falta una ruta, en SoundTest.)
        assertTrue(spoken.toString(), spoken.isEmpty())
    }

    @Test
    fun phoneBannerFollowsTheEngine() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val banner = RadarBannerView(activity)
        activity.setContentView(banner)
        val looper = shadowOf(Looper.getMainLooper())
        looper.idle()
        assertEquals(View.GONE, banner.visibility)
        // GC-1, km 42,2, hacia el sur (rumbo 251°), a 100 km/h.
        val radar = NavEngine.radars.first { it.label == "GC-1 · km 42,2" }
        val from = move(radar.lat, radar.lon, 71.0, 1000.0)
        val t0 = SystemClock.elapsedRealtimeNanos()
        val shown = mutableListOf<List<String>>()
        var hiddenAfter = false
        for (s in 0..45) {
            val p = move(from.first, from.second, 251.0, 27.0 * s)
            NavEngine.onRawLocation(fix(p.first, p.second, 251f, 27f, t0 + s * 1_000_000_000L))
            looper.idle()
            if (banner.visibility == View.VISIBLE) shown += texts(banner) else if (shown.isNotEmpty()) hiddenAfter = true
        }
        assertTrue("Debe salir la tarjeta", shown.isNotEmpty())
        assertEquals("Radar · GC-1 · km 42,2", shown.first()[1])
        assertTrue(shown.first().toString(), Regex("""\d+ m""").matches(shown.first()[0]))
        assertTrue("Y se quita al pasarlo", hiddenAfter)
        assertEquals(View.GONE, banner.visibility)
    }

    @Test
    fun carAlertTexts() {
        val t = RadarAlertPlan.approach(north, 450.0)
        assertEquals("Radar · 100 km/h", t.title)
        assertEquals("A 450 m · GC-1 · km 15,3", t.subtitle)
        assertEquals(100, t.limit)
        val end = RadarAlertPlan().onSectionEnd(RadarWatch.Event.SectionEnd(north, 76)) as RadarAlertPlan.Command.Show
        assertEquals("Fin del tramo", end.texts.title)
        assertEquals("Tu media: 76 km/h", end.texts.subtitle)
        assertFalse("«Fin del tramo» dura unos segundos", end.untilPassed)
    }

    @Test
    fun carAlertCountsDownUntilThePassedRadar() {
        val plan = RadarAlertPlan()
        val out = drive(RadarWatch(listOf(north)), from = move(28.0, -15.4, 180.0, 1200.0), heading = 0.0, speed = 25.0, seconds = 85)
        val commands = out.mapNotNull { plan.onWarning(it.warning) }
        val shows = commands.filterIsInstance<RadarAlertPlan.Command.Show>()
        assertTrue("Sale al empezar el aviso", shows.first().fresh && shows.first().untilPassed)
        assertEquals("Una sola tarjeta nueva; las demás la cambian", 1, shows.count { it.fresh })
        assertTrue("Todas se quedan hasta pasar el radar", shows.all { it.untilPassed && it.texts.title == "Radar · 100 km/h" })
        val meters = shows.map { Regex("""^A (\d+) m · GC-1 · km 15,3$""").find(it.texts.subtitle)!!.groupValues[1].toInt() }
        assertTrue("Los metros bajan: $meters", meters.zipWithNext().all { (a, b) -> b < a })
        assertTrue("Hasta muy cerca: $meters", meters.last() <= 50)
        // Los mismos textos que el móvil, y solo se vuelve a mandar cuando cambia.
        val phone = out.mapNotNull { it.warning }.map { RadarAlertPlan.approach(it.radar, it.distance).subtitle }
        assertEquals(phone.distinct(), shows.map { it.texts.subtitle })
        assertEquals("Y se quita al pasarlo, cuando el móvil", RadarAlertPlan.Command.Dismiss, commands.last())
        assertEquals(1, commands.count { it == RadarAlertPlan.Command.Dismiss })
    }

    @Test
    fun carAlertStaysClosedWhenTheDriverClosesIt() {
        val plan = RadarAlertPlan()
        val out = drive(RadarWatch(listOf(north)), from = move(28.0, -15.4, 180.0, 1200.0), heading = 0.0, speed = 25.0, seconds = 85)
        val commands = mutableListOf<RadarAlertPlan.Command>()
        for (u in out) {
            val c = plan.onWarning(u.warning) ?: continue
            commands += c
            // El conductor la cierra en cuanto sale.
            if (c is RadarAlertPlan.Command.Show && c.fresh) plan.onClosed(c.seq, byDriver = true)
        }
        assertEquals("No vuelve a salir", 1, commands.count { it is RadarAlertPlan.Command.Show })
        assertEquals(RadarAlertPlan.Command.Dismiss, commands.last())
    }

    @Test
    fun carAlertIgnoresTheCardItReplaced() {
        val plan = RadarAlertPlan()
        val first = plan.onWarning(RadarWatch.Warning(north, 600.0, false, null, false)) as RadarAlertPlan.Command.Show
        val second = plan.onWarning(RadarWatch.Warning(north, 450.0, false, null, false)) as RadarAlertPlan.Command.Show
        assertFalse(second.fresh)
        // Android Auto quita la vieja al poner la nueva: no es que la cierre el conductor.
        plan.onClosed(first.seq, byDriver = false)
        assertNotNull("Sigue bajando", plan.onWarning(RadarWatch.Warning(north, 300.0, false, null, false)))
        // Lo mismo dicho sobre la última sí cuenta.
        val third = plan.onWarning(RadarWatch.Warning(north, 200.0, false, null, false)) as RadarAlertPlan.Command.Show
        plan.onClosed(third.seq, byDriver = false)
        assertNull(plan.onWarning(RadarWatch.Warning(north, 100.0, false, null, false)))
        // Otro radar vuelve a sacarla.
        val other = north.copy(id = "otro")
        assertTrue((plan.onWarning(RadarWatch.Warning(other, 500.0, false, null, false)) as RadarAlertPlan.Command.Show).fresh)
    }

    @Test
    fun carAlertForASection() {
        val start = Radar("s", 28.0, -15.4, Radar.Kind.SECTION_START, 80, listOf(180.0), "GC-23 · km 1,4", "t", 2000.0)
        val endPos = move(28.0, -15.4, 180.0, 2000.0)
        val end = Radar("e", endPos.first, endPos.second, Radar.Kind.SECTION_END, 80, listOf(180.0), "GC-23 · km 4,0", "t")
        val plan = RadarAlertPlan()
        val commands = mutableListOf<RadarAlertPlan.Command>()
        for (u in drive(RadarWatch(listOf(start, end)), from = move(28.0, -15.4, 0.0, 800.0), heading = 180.0, speed = 20.0, seconds = 160)) {
            plan.onWarning(u.warning)?.let { commands += it }
            (u.event as? RadarWatch.Event.SectionEnd)?.let { commands += plan.onSectionEnd(it) }
        }
        val shows = commands.filterIsInstance<RadarAlertPlan.Command.Show>()
        assertEquals("Radar de tramo · 80 km/h", shows.first().texts.title)
        // Se quita al entrar en el tramo y no vuelve hasta el final.
        val dismissAt = commands.indexOf(RadarAlertPlan.Command.Dismiss)
        assertTrue(dismissAt > 0)
        val after = commands.drop(dismissAt + 1)
        assertEquals(1, after.size)
        val endCard = after.single() as RadarAlertPlan.Command.Show
        assertEquals("Fin del tramo", endCard.texts.title)
        assertEquals("Tu media: 72 km/h", endCard.texts.subtitle)
        assertFalse(endCard.untilPassed)
        // «Fin del tramo» no se quita sola por no haber aviso: dura sus segundos.
        assertNull(plan.onWarning(null))
    }

    // ------------------------------------------------------------------ Ayudas

    /** Los textos que se ven en una vista, en orden. */
    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Un viaje en línea recta: una posición por segundo. */
    private fun drive(watch: RadarWatch, from: Pair<Double, Double>, heading: Double, speed: Double, seconds: Int): List<RadarWatch.Update> =
        (0..seconds).map { s ->
            val p = move(from.first, from.second, heading, speed * s)
            watch.update(p.first, p.second, heading, speed, s * 1000L)
        }

    /** Un viaje por una línea quebrada (sus puntos, en orden): una posición por segundo. */
    private fun driveAlong(watch: RadarWatch, points: List<Pair<Double, Double>>, speed: Double): List<RadarWatch.Update> {
        val out = mutableListOf<RadarWatch.Update>()
        var s = 0L
        for ((a, b) in points.zipWithNext()) {
            val heading = Geo.bearing(LatLon(a.first, a.second), LatLon(b.first, b.second))
            val length = Geo.distance(a.first, a.second, b.first, b.second)
            var m = 0.0
            while (m < length) {
                val p = move(a.first, a.second, heading, m)
                out += watch.update(p.first, p.second, heading, speed, s++ * 1000L)
                m += speed
            }
        }
        return out
    }

    /** El punto a [meters] de (lat, lon) con rumbo [bearing]. */
    private fun move(lat: Double, lon: Double, bearing: Double, meters: Double): Pair<Double, Double> {
        val r = 6_371_000.0
        val d = meters / r
        val b = Math.toRadians(bearing)
        val la = Math.toRadians(lat)
        val lo = Math.toRadians(lon)
        val la2 = asin(sin(la) * cos(d) + cos(la) * sin(d) * cos(b))
        val lo2 = lo + atan2(sin(b) * sin(d) * cos(la), cos(d) - sin(la) * sin(la2))
        return Math.toDegrees(la2) to Math.toDegrees(lo2)
    }

    private fun fix(lat: Double, lon: Double, bearing: Float, speed: Float, nanos: Long): Location = Location("gps").apply {
        latitude = lat
        longitude = lon
        this.bearing = bearing
        this.speed = speed
        accuracy = 5f
        elapsedRealtimeNanos = nanos
        time = System.currentTimeMillis()
    }
}
