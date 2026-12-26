package com.neonnav

import android.app.Application
import android.content.Intent
import android.location.Location
import android.os.SystemClock
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.testing.SessionController
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.neonnav.car.NavSession
import com.neonnav.car.PlacesCarScreen
import com.neonnav.map.MapThemes
import com.neonnav.model.Destination
import com.neonnav.model.ParkedCar
import com.neonnav.nav.NavEngine
import com.neonnav.nav.PlacesStore
import com.neonnav.util.Format
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** La casa y el coche aparcado: se guardan, sobreviven a cerrar la app y salen en el mapa y en el coche. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeAndCarTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    // Sitios públicos de Las Palmas de Gran Canaria (solo para las pruebas).
    private val park = Destination("Parque Santa Catalina", "Las Palmas de Gran Canaria", 28.1408, -15.4307)
    private val square = Destination("Plaza de la Feria", "", 28.1135, -15.4196)

    @Before
    fun setUp() {
        NavEngine.init(app)
        NavEngine.awaitRadars()
    }

    @After
    fun tearDown() {
        NavEngine.setStateForTest(NavEngine.State.Idle)
    }

    @Test
    fun homeIsSavedAsCasaAndSurvivesARestart() {
        val places = NavEngine.places
        assertNull(places.home.value)
        places.setHome(park)
        val home = places.home.value!!
        assertEquals("Casa", home.name)
        assertEquals("Las Palmas de Gran Canaria", home.address)
        assertTrue(places.isHome(park))
        assertFalse(places.isHome(square))
        // Sin dirección, su nombre queda como dirección.
        places.setHome(square)
        assertEquals("Plaza de la Feria", places.home.value!!.address)
        // Al abrir la app otra vez sigue ahí.
        assertEquals(places.home.value, PlacesStore(app).home.value)
        places.setHome(null)
        assertNull(places.home.value)
        assertNull(PlacesStore(app).home.value)
    }

    @Test
    fun parkedCarSurvivesARestartAndCanBeForgotten() {
        val places = NavEngine.places
        val car = ParkedCar(park.lat, park.lon, Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 12, 18, 42, 0) }.timeInMillis)
        places.setParkedCar(car)
        assertEquals(car, PlacesStore(app).parkedCar.value)
        val parked = NavEngine.parkedNow().single()
        val dest = parked.destination(now = car.savedAt + 60_000)
        assertEquals("Tu coche", dest.name)
        assertEquals("Aparcado hoy a las 18:42", dest.address)
        assertEquals(parked, NavEngine.parkedAt(dest))
        assertNull(NavEngine.parkedAt(square))
        NavEngine.forgetParked(parked)
        assertNull(PlacesStore(app).parkedCar.value)
        assertTrue(NavEngine.parkedNow().isEmpty())
    }

    @Test
    fun dayAndTimeSaysTodayYesterdayOrTheDate() {
        fun at(day: Int, hour: Int, minute: Int) =
            Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, day, hour, minute, 0) }.timeInMillis
        val now = at(12, 18, 42)
        assertEquals("hoy a las 18:42", Format.dayAndTime(now, now))
        assertEquals("ayer a la 1:05", Format.dayAndTime(at(11, 1, 5), now))
        assertEquals("el 3 de diciembre a las 9:30", Format.dayAndTime(at(3, 9, 30), now))
        // Pasada la medianoche, lo de hace un rato ya es "ayer".
        assertEquals("ayer a las 23:50", Format.dayAndTime(at(11, 23, 50), at(12, 0, 10)))
    }

    @Test
    fun theCarStaysWhereTheLastPositionWas() {
        val minute = 60_000_000_000L
        val start = 100 * minute
        val now = start + 30 * minute
        val previous = ParkedCar(28.0, -15.5, 1L)
        fun fix(at: Long) = Location("test").apply {
            latitude = park.lat
            longitude = park.lon
            elapsedRealtimeNanos = at
        }
        // Reciente (también si es de hace unos minutos, como al perder la señal en un garaje): ahí.
        assertEquals(ParkedCar(park.lat, park.lon, 42L), NavEngine.parkedAfterTrip(previous, fix(now - 4 * minute), start, now, 42L))
        // Vieja pero del viaje: el coche se ha movido y no se sabe a dónde.
        assertNull(NavEngine.parkedAfterTrip(previous, fix(start + minute), start, now, 42L))
        // Ninguna durante el viaje: no se sabe nada nuevo, sigue el de antes.
        assertEquals(previous, NavEngine.parkedAfterTrip(previous, fix(start - minute), start, now, 42L))
        assertEquals(previous, NavEngine.parkedAfterTrip(previous, null, start, now, 42L))
    }

    @Test
    fun disconnectingAndroidAutoParksTheCarWhereThePhoneIs() {
        val session = SessionController(NavSession(), TestCarContext.createCarContext(app), Intent())
        session.moveToState(Lifecycle.State.CREATED)
        assertTrue(NavEngine.inCar.value)
        session.moveToState(Lifecycle.State.STARTED)
        session.moveToState(Lifecycle.State.CREATED)
        // En el coche se ve otra app: sigue contando como "en el coche".
        assertTrue(NavEngine.inCar.value)
        NavEngine.onRawLocation(
            Location("gps").apply {
                latitude = park.lat
                longitude = park.lon
                accuracy = 8f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        val before = System.currentTimeMillis()
        session.moveToState(Lifecycle.State.DESTROYED)
        assertFalse(NavEngine.inCar.value)
        val car = NavEngine.places.parkedCar.value
        assertNotNull(car)
        assertEquals(park.lat, car!!.lat, 1e-9)
        assertEquals(park.lon, car.lon, 1e-9)
        assertTrue(car.savedAt >= before)
        // Queda guardado aunque la app se cierre justo después.
        assertEquals(car, PlacesStore(app).parkedCar.value)
    }

    @Suppress("DEPRECATION")
    @Test
    fun homeGoesFirstInTheCarList() {
        NavEngine.places.setHome(park)
        // Un favorito en el mismo sitio que la casa no se repite.
        NavEngine.places.toggleFavorite(park)
        NavEngine.places.toggleFavorite(square)
        val list = PlacesCarScreen(TestCarContext.createCarContext(app)).onGetTemplate() as ListTemplate
        assertEquals(listOf("Casa", "Misiones secundarias"), list.sectionedLists.map { it.header.toString() })
        val home = list.sectionedLists[0].itemList.items.single() as Row
        assertEquals("Casa", home.title.toString())
        assertNotNull(home.image)
        assertEquals(listOf("Plaza de la Feria"), list.sectionedLists[1].itemList.items.map { (it as Row).title.toString() })
    }

    @Test
    fun homeAndCarHaveTheirOwnLayerOverTheMissions() {
        for (theme in MapThemes.all(app)) {
            val style = JSONObject(MapThemes.styleJson(app, theme))
            assertTrue(theme.id, style.getJSONObject("sources").has("saved"))
            val layers = style.getJSONArray("layers")
            val ids = (0 until layers.length()).map { layers.getJSONObject(it).getString("id") }
            val i = ids.indexOf("saved-spots")
            assertTrue(theme.id, i > ids.indexOf("mission-blips"))
            // Justo debajo de la flecha del jugador.
            assertEquals(theme.id, ids.indexOf("player") - 1, i)
            assertEquals("saved", layers.getJSONObject(i).getString("source"))
        }
    }
}
