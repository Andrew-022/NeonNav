package com.neonnav

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.neonnav.geo.Geo
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.Route
import com.neonnav.nav.BatterySaver
import com.neonnav.nav.NavEngine
import com.neonnav.nav.NavigationService
import com.neonnav.nav.SoundMode
import com.neonnav.net.ValhallaRouter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.math.cos
import kotlin.math.sin

/**
 * Una ruta que se queda sin GPS. Pasa con el móvil bloqueado y el ahorro de batería de muchos móviles: el sistema
 * apaga el GPS con la pantalla y solo llegan posiciones aproximadas, de las antenas y las wifis.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WithoutGpsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val power = shadowOf(app.getSystemService(PowerManager::class.java))
    private val looper = shadowOf(Looper.getMainLooper())
    private val spoken = mutableListOf<String>()
    private var service: ServiceController<NavigationService>? = null

    /** Las Palmas → Faro de Maspalomas, por la GC-1. */
    private val route: Route = ValhallaRouter.parse(javaClass.getResource("/valhalla_gran_canaria.json")!!.readText())

    @Before
    fun setUp() {
        NavEngine.init(app)
        NavEngine.awaitRadars()
        NavEngine.setSound(SoundMode.ALL)
        NavEngine.onSpeak = { spoken += it }
    }

    @After
    fun tearDown() {
        service?.destroy()
        NavEngine.onSpeak = null
        NavEngine.stopNavigation()
        power.setIsPowerSaveMode(false)
        power.setIsInteractive(true)
    }

    private fun start() {
        val end = route.points.last()
        NavEngine.setStateForTest(NavEngine.State.Preview(Destination("Faro", "", end.lat, end.lon), route, loading = false, error = null))
        NavEngine.startNavigation()
        service = Robolectric.buildService(NavigationService::class.java, Intent(app, NavigationService::class.java)).create().startCommand(0, 1)
        looper.idle()
    }

    /** Una posición a [meters] del principio de la ruta, [side] metros a un lado, con [accuracy] metros de error posible. */
    private fun fix(meters: Double, side: Double = 0.0, accuracy: Float = 6f, gps: Boolean = true) {
        val p = route.pointAt(meters)
        val next = route.pointAt(meters + 10)
        NavEngine.onRawLocation(
            Location(if (gps) "gps" else "network").apply {
                val across = Math.toRadians(Geo.bearing(p, next) + 90.0)
                latitude = p.lat + side * cos(across) / 111_195.0
                longitude = p.lon + side * sin(across) / (111_195.0 * cos(Math.toRadians(p.lat)))
                this.accuracy = accuracy
                if (gps) {
                    speed = SPEED.toFloat()
                    bearing = ((Geo.bearing(p, next) + 360.0) % 360.0).toFloat()
                }
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
    }

    private fun pass(seconds: Long) = looper.idleFor(Duration.ofSeconds(seconds))

    private fun navigating() = NavEngine.state.value as NavEngine.State.Navigating

    /** Por la autovía con GPS, [seconds] segundos. Devuelve hasta dónde se ha llegado. */
    private fun drive(from: Double, seconds: Int): Double {
        var along = from
        repeat(seconds) {
            fix(along)
            pass(1)
            along += SPEED
        }
        return along
    }

    @Test
    fun approximatePositionsNeverMakeItRecalculate() {
        start()
        var along = drive(from = 8_000.0, seconds = 30)
        val before = navigating()
        val shown = NavEngine.location.value!!
        spoken.clear()
        assertFalse(NavEngine.gpsLost.value)

        // Un minuto sin GPS: cada 4 segundos, un sitio a cientos de metros de donde vas, sin haberte salido nunca.
        for ((k, error) in listOf(150, 400, 600, 250, 600, 150, 400, 250, 600, 400, 250, 150, 600, 400, 250).withIndex()) {
            pass(4)
            along += 4 * SPEED
            fix(along, side = if (k % 2 == 0) error * 0.9 else -error * 0.7, accuracy = error.toFloat(), gps = false)
            assertFalse("No te has salido de la ruta", navigating().rerouting)
        }
        assertEquals("Sin GPS no se dice nada de la ruta", emptyList<String>(), spoken)
        assertEquals(before.route, navigating().route)
        assertEquals("La flecha se queda donde se supo por última vez", shown.copy(), NavEngine.location.value)
        assertTrue(NavEngine.gpsLost.value)

        // Vuelve el GPS, kilómetro y medio más allá: sigue por la misma ruta, desde ahí.
        fix(along)
        assertFalse(NavEngine.gpsLost.value)
        assertTrue(NavEngine.location.value!!.onRoute)
        assertEquals(route.totalMeters - along, navigating().progress.distanceRemaining, 30.0)
        drive(along, seconds = 10)
        assertEquals(before.route, navigating().route)
        assertFalse(spoken.toString(), "Recalculando." in spoken)
    }

    @Test
    fun leavingTheRouteWithoutGpsIsNoticedWhenItComesBack() {
        start()
        val along = drive(from = 8_000.0, seconds = 10)
        spoken.clear()
        repeat(10) {
            pass(4)
            fix(along + 1_000, side = 500.0, accuracy = 400f, gps = false)
        }
        assertEquals(emptyList<String>(), spoken)
        // Tres posiciones buenas fuera de la ruta, como siempre: recalcula, y desde donde estás de verdad.
        repeat(3) {
            assertFalse("Recalculando." in spoken)
            fix(along + 1_000, side = 500.0 + it * 10)
            pass(1)
        }
        assertEquals(listOf("Recalculando."), spoken)
        assertTrue(navigating().rerouting)
    }

    @Test
    fun aWeakButRealSignalStillGuides() {
        start()
        val along = drive(from = 8_000.0, seconds = 5)
        fix(along + 500, side = 30.0, accuracy = 45f)
        assertTrue(NavEngine.location.value!!.onRoute)
        assertEquals(route.totalMeters - along - 500, navigating().progress.distanceRemaining, 60.0)
    }

    @Test
    fun withNoPositionsAtAllItSaysThereIsNoGpsToo() {
        start()
        drive(from = 8_000.0, seconds = 5)
        pass(10)
        assertFalse("Unos segundos sin señal son normales", NavEngine.gpsLost.value)
        pass(15)
        assertTrue(NavEngine.gpsLost.value)
        NavEngine.stopNavigation()
        assertFalse(NavEngine.gpsLost.value)
    }

    // ------------------------------------------------------------------ El ahorro de batería

    private fun saver(mode: Int?) {
        power.setIsPowerSaveMode(mode != null)
        mode?.let { power.setLocationPowerSaveMode(it) }
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        looper.idle()
    }

    private fun screen(on: Boolean) {
        power.setIsInteractive(on)
        app.sendBroadcast(Intent(if (on) Intent.ACTION_SCREEN_ON else Intent.ACTION_SCREEN_OFF))
        looper.idle()
    }

    private fun unlock() {
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        looper.idle()
    }

    private fun warnings() = spoken.count { it.startsWith("Sin GPS: el ahorro de batería") }

    @Test
    fun turningTheScreenOffWithTheSaverSaysThereWillBeNoGps() {
        start()
        saver(PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF)
        assertEquals("Con la pantalla encendida todavía hay GPS", 0, warnings())
        for ((mode, times) in listOf(SoundMode.ALL to 1, SoundMode.RADARS to 1, SoundMode.SILENT to 0)) {
            spoken.clear()
            NavEngine.setSound(mode)
            screen(on = false)
            assertEquals(mode.title, times, warnings())
            screen(on = true)
            assertEquals(mode.title, times, warnings())
            unlock()
        }
    }

    @Test
    fun aMessageLightingUpTheScreenDoesNotRepeatTheWarning() {
        start()
        saver(PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF)
        repeat(5) {
            screen(on = false)
            screen(on = true)
        }
        assertEquals(1, warnings())
        // Si lo desbloqueas y lo vuelves a bloquear igual, sí. Y en otra ruta, también.
        // (Ese aviso no lo manda el sistema, sino la interfaz de Android: sin exportar, no llegaría.)
        val receiver = shadowOf(app).registeredReceivers.single { it.intentFilter.hasAction(Intent.ACTION_USER_PRESENT) }
        assertEquals(Context.RECEIVER_EXPORTED, receiver.flags and (Context.RECEIVER_EXPORTED or Context.RECEIVER_NOT_EXPORTED))
        unlock()
        screen(on = false)
        assertEquals(2, warnings())
        screen(on = true)
        service!!.destroy()
        NavEngine.stopNavigation()
        start()
        screen(on = false)
        assertEquals(3, warnings())
    }

    @Test
    fun withoutTheProblemItSaysNothing() {
        start()
        // Sin el ahorro; con uno que deja el GPS a las apps en primer plano (el de Android de serie); y ya sin ruta.
        screen(on = false)
        screen(on = true)
        saver(PowerManager.LOCATION_MODE_FOREGROUND_ONLY)
        assertFalse(BatterySaver.cutsGps.value)
        screen(on = false)
        screen(on = true)
        saver(PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF)
        NavEngine.stopNavigation()
        screen(on = false)
        assertEquals(0, warnings())
    }

    private fun routeNotification(): Notification =
        shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.single()

    @Test
    fun theRouteNotificationOffersToTurnTheSaverOff() {
        start()
        val usual = routeNotification()
        assertEquals(listOf("Terminar"), usual.actions.map { it.title.toString() })
        assertTrue(usual.extras.getCharSequence(Notification.EXTRA_TEXT)!!.contains("llegada"))

        saver(PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF)
        val warning = routeNotification()
        assertEquals(app.getString(R.string.saver_notification), warning.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(warning.extras.getCharSequence(Notification.EXTRA_TEXT).toString(), warning.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(warning.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)!!.contains("llegada"))
        assertEquals(listOf("Terminar", "Quitar el ahorro"), warning.actions.map { it.title.toString() })
        assertEquals(Settings.ACTION_BATTERY_SAVER_SETTINGS, shadowOf(warning.actions[1].actionIntent).savedIntent.action)

        // En el coche no hace falta: con Android Auto el ahorro no toca el GPS. Y al quitarlo, tampoco.
        NavEngine.carConnected()
        looper.idle()
        assertEquals(1, routeNotification().actions.size)
        NavEngine.carDisconnected()
        looper.idle()
        assertEquals(2, routeNotification().actions.size)
        saver(null)
        assertEquals(1, routeNotification().actions.size)
        assertNull(routeNotification().extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
    }

    private companion object {
        /** 90 km/h, en m/s. */
        const val SPEED = 25.0
    }
}
