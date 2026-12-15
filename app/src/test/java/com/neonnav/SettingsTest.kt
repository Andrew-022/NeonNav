package com.neonnav

import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.SystemClock
import androidx.car.app.testing.SessionController
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.neonnav.car.NavSession
import com.neonnav.model.ParkedCar
import com.neonnav.nav.AppSettings
import com.neonnav.nav.NavEngine
import com.neonnav.nav.PlacesStore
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

/** Ajustes: todo viene activado, los cambios se guardan y, sin guardar el coche, no se apunta. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SettingsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    // Un sitio público de Las Palmas de Gran Canaria (solo para las pruebas).
    private val parkLat = 28.1408
    private val parkLon = -15.4307

    @Before
    fun setUp() {
        NavEngine.init(app)
        NavEngine.awaitRadars()
    }

    @After
    fun tearDown() {
        // Como vienen de serie, para las demás pruebas.
        listOf(AppSettings.healthBars, AppSettings.northBadge, AppSettings.parkedCar).forEach { it.set(true) }
        NavEngine.setStateForTest(NavEngine.State.Idle)
    }

    @Test
    fun everythingIsOnByDefaultAndChangesSurviveARestart() {
        assertTrue(AppSettings.healthBars.value)
        assertTrue(AppSettings.northBadge.value)
        assertTrue(AppSettings.parkedCar.value)

        AppSettings.healthBars.set(false)
        AppSettings.northBadge.set(false)
        assertFalse(AppSettings.northBadge.on.value)
        AppSettings.init(app) // como al volver a abrir la app
        assertFalse(AppSettings.healthBars.value)
        assertFalse(AppSettings.northBadge.value)
        assertTrue(AppSettings.parkedCar.value)

        // En las mismas preferencias que el estilo del mapa: el paso de datos por cable también los lleva.
        val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        assertFalse(prefs.getBoolean("gta5_bars", true))
        assertFalse(prefs.getBoolean("north_badge", true))
        assertEquals(setOf("gta5_bars", "north_badge"), prefs.all.keys.filter { it in setOf("gta5_bars", "north_badge", "parked_car") }.toSet())
    }

    @Test
    fun withoutSavingTheParkedCarItIsForgottenAndNotSavedAgain() {
        val places = NavEngine.places
        places.setParkedCar(ParkedCar(parkLat, parkLon, 1L))
        assertTrue(NavEngine.setParkedCarSaving(false))
        assertNull(places.parkedCar.value)
        assertNull(PlacesStore(app).parkedCar.value)
        assertFalse(AppSettings.parkedCar.value)
        // Ya no queda ninguno que olvidar.
        assertFalse(NavEngine.setParkedCarSaving(false))

        // Al desconectar Android Auto no se apunta nada.
        driveAndPark()
        assertNull(places.parkedCar.value)

        // Activado otra vez, se vuelve a apuntar al acabar el siguiente viaje.
        assertFalse(NavEngine.setParkedCarSaving(true))
        driveAndPark()
        val car = places.parkedCar.value
        assertNotNull(car)
        assertEquals(parkLat, car!!.lat, 1e-9)
    }

    /** Un viaje en el coche: se conecta Android Auto, llega una posición y se desconecta. */
    private fun driveAndPark() {
        val session = SessionController(NavSession(), TestCarContext.createCarContext(app), Intent())
        session.moveToState(Lifecycle.State.CREATED)
        NavEngine.onRawLocation(
            Location("gps").apply {
                latitude = parkLat
                longitude = parkLon
                accuracy = 8f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        session.moveToState(Lifecycle.State.DESTROYED)
    }
}
