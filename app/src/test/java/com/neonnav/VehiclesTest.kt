package com.neonnav

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.location.Location
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.testing.TestCarContext
import androidx.test.core.app.ApplicationProvider
import com.neonnav.car.PlacesCarScreen
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.Maneuver
import com.neonnav.model.ParkedCar
import com.neonnav.model.Route
import com.neonnav.model.Vehicle
import com.neonnav.nav.NavEngine
import com.neonnav.nav.NavigationService
import com.neonnav.nav.VehicleTracker
import com.neonnav.nav.VehiclesStore
import com.neonnav.places.PlaceKind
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
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * Los otros vehículos (la moto): al desconectarse su Bluetooth te has bajado, y ahí queda aparcada; solo, si se
 * puede leer la ubicación, o tocando un aviso. Que se conecta solo se mira con NeonNav en marcha.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VehiclesTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val helmet: BluetoothDevice = adapter.getRemoteDevice("00:11:22:33:44:55")
    private val watch: BluetoothDevice = adapter.getRemoteDevice("66:77:88:99:AA:BB")
    private var service: ServiceController<NavigationService>? = null

    // Sitios públicos de Las Palmas de Gran Canaria (solo para las pruebas).
    private val park = LatLon(28.1408, -15.4307)
    private val square = LatLon(28.1135, -15.4196)
    private val old = ParkedCar(square.lat, square.lon, 1L)

    @Before
    fun setUp() {
        NavEngine.init(app)
        NavEngine.awaitRadars()
        NavEngine.setStateForTest(NavEngine.State.Idle)
    }

    @After
    fun tearDown() {
        service?.destroy()
        NavEngine.vehicles.all.value.forEach { NavEngine.vehicles.delete(it.id) }
        NavEngine.releaseLocation("phone")
        NavEngine.setStateForTest(NavEngine.State.Idle)
    }

    /** Añade la moto y, como de verdad, se vuelve a Ajustes. */
    private fun moto(name: String = ""): Vehicle {
        val v = NavEngine.vehicles.add(Vehicle.Kind.MOTO, name, helmet.address, "Casco")
        VehicleTracker.onAppVisible()
        return v
    }

    private fun now(id: String): Vehicle = NavEngine.vehicles.get(id)!!

    /** Cómo dice el mapa que está: "Aparcada hoy a las 18:42". */
    private fun line(): String = NavEngine.parkedNow().single().line()

    /**
     * Se conecta o se desconecta uno de los enlaces de [device], que se queda conectado o no ([still]), y Android
     * manda el aviso: al receptor que diga el manifiesto (Robolectric no se los reparte) y a los puestos en marcha.
     */
    private fun bluetooth(
        connected: Boolean,
        device: BluetoothDevice = helmet,
        transport: Int? = BluetoothDevice.TRANSPORT_BREDR,
        still: Boolean = connected,
    ) {
        shadowOf(device).setConnected(still)
        val intent = Intent(if (connected) BluetoothDevice.ACTION_ACL_CONNECTED else BluetoothDevice.ACTION_ACL_DISCONNECTED)
            .putExtra(BluetoothDevice.EXTRA_DEVICE, device)
        transport?.let { intent.putExtra(BluetoothDevice.EXTRA_TRANSPORT, it) }
        for (target in app.packageManager.queryBroadcastReceivers(intent, 0).map { it.activityInfo }) {
            // El aviso lo manda la app de Bluetooth de Android, no el sistema: sin exportar, no llegaría.
            assertTrue(target.exported)
            (Class.forName(target.name).getDeclaredConstructor().newInstance() as BroadcastReceiver).onReceive(app, intent)
        }
        app.sendBroadcast(intent)
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun fix(at: LatLon, accuracy: Float = 8f) = NavEngine.onRawLocation(
        Location("gps").apply {
            latitude = at.lat
            longitude = at.lon
            this.accuracy = accuracy
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        },
    )

    private fun notifications(): List<Notification> =
        shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    private fun titles(): List<String> = notifications().map { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }

    /** Arranca el servicio de verdad (Robolectric solo apunta que se ha pedido). */
    private fun startService(intent: Intent) {
        service = Robolectric.buildService(NavigationService::class.java, intent).create().startCommand(0, 1)
        idle()
    }

    private fun assertAt(expected: LatLon, spot: ParkedCar?) {
        assertNotNull(spot)
        assertEquals(expected.lat, spot!!.lat, 1e-9)
        assertEquals(expected.lon, spot.lon, 1e-9)
    }

    @Test
    fun gettingOffParksItWhereThePhoneIs() {
        val id = moto().id
        NavEngine.vehicles.update(id) { it.copy(parked = old) }
        assertEquals(listOf("Tu moto"), NavEngine.parkedNow().map { it.name })

        bluetooth(connected = true)
        assertNotNull(now(id).ride)
        assertTrue(NavEngine.vehicles.riding)
        // Vas en ella: no sale aparcada en ningún sitio.
        assertTrue(NavEngine.parkedNow().isEmpty())

        fix(park)
        val before = System.currentTimeMillis()
        bluetooth(connected = false)
        assertNull(now(id).ride)
        assertAt(park, now(id).parked)
        assertTrue(now(id).parked!!.savedAt >= before)
        val spot = NavEngine.parkedNow().single()
        assertEquals(PlaceKind.MOTO, spot.kind)
        assertTrue(spot.destination().address, spot.destination().address.startsWith("Aparcada hoy a la"))
        assertEquals(spot, NavEngine.parkedAt(spot.destination()))
        // Con la app cerrada, un aviso sin sonido dice que ya está.
        assertEquals(listOf("Tu moto"), titles())
        // Queda guardado aunque la app se cierre justo después.
        assertEquals(now(id), VehiclesStore(app).get(id))
    }

    /** Con la app cerrada, cada aviso la despierta y eso gasta: solo el de que se desconecta, y solo si hay algún vehículo. */
    @Test
    fun androidOnlyWakesItToParkAVehicle() {
        fun wakes(action: String) = app.packageManager.queryBroadcastReceivers(Intent(action), 0).size
        VehicleTracker.onAppVisible()
        assertEquals(0, wakes(BluetoothDevice.ACTION_ACL_DISCONNECTED))
        val v = moto()
        assertEquals(1, wakes(BluetoothDevice.ACTION_ACL_DISCONNECTED))
        assertEquals(0, wakes(BluetoothDevice.ACTION_ACL_CONNECTED))
        NavEngine.vehicles.delete(v.id)
        VehicleTracker.onAppVisible()
        assertEquals(0, wakes(BluetoothDevice.ACTION_ACL_DISCONNECTED))
    }

    @Test
    fun otherBluetoothDevicesDoNothing() {
        val v = moto()
        bluetooth(connected = true, device = watch)
        fix(park)
        bluetooth(connected = false, device = watch)
        assertEquals(v, now(v.id))
        assertTrue(titles().isEmpty())
    }

    @Test
    fun withTheAppClosedItAsksAndOneTapParksIt() {
        val id = moto().id
        NavEngine.vehicles.update(id) { it.copy(parked = old) }
        // Del viaje no sabe nada: solo que el casco se ha desconectado.
        bluetooth(connected = false)
        // No se sabe dónde ha quedado, y lo pregunta. Mientras, sale donde estaba, sin asegurar que siga ahí: también
        // se apaga y se enciende el casco en casa, con la moto en su sitio.
        assertEquals(listOf("¿Has dejado aquí la moto?"), titles())
        assertEquals(old, now(id).parked)
        assertTrue(line(), line().startsWith("Vista por última vez"))
        assertEquals(now(id), VehiclesStore(app).get(id))

        // Al tocarlo se busca la posición (en primer plano, que es lo que deja leerla) y queda apuntada.
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val tapped = shadowOf(notifications().single().contentIntent)
        assertTrue(tapped.isForegroundServiceIntent)
        startService(tapped.savedIntent)
        assertEquals(listOf("Apuntando dónde está la moto…"), titles())
        fix(park, accuracy = 60f) // todavía poco precisa: espera otra mejor
        idle()
        assertEquals(old, now(id).parked)
        fix(park, accuracy = 6f)
        idle()
        assertAt(park, now(id).parked)
        assertTrue(line(), line().startsWith("Aparcada hoy"))
        assertTrue(titles().contains("Tu moto"))
        assertTrue(shadowOf(service!!.get()).isStoppedBySelf)
    }

    @Test
    fun ifNoGoodPositionComesTheBestOneCountsAndWithoutAnyItAsksAgain() {
        val id = moto().id
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        startService(NavigationService.parkIntent(app, id))
        fix(square, accuracy = 900f) // aproximada: no sirve
        fix(park, accuracy = 45f)
        fix(square, accuracy = 80f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(26))
        assertAt(park, now(id).parked)

        NavEngine.vehicles.update(id) { it.copy(parked = null) }
        ShadowSystemClock.advanceBy(Duration.ofMinutes(20))
        service!!.destroy()
        startService(NavigationService.parkIntent(app, id))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(26))
        assertNull(now(id).parked)
        assertTrue(titles().toString(), titles().contains("No he podido ver dónde está la moto"))
    }

    @Test
    fun openingNeonNavOnTheRoadAgainTakesTheQuestionAway() {
        val id = moto("Vespa").id
        bluetooth(connected = false)
        assertEquals(listOf("¿Has dejado aquí «Vespa»?"), titles())
        // Cada vez que te bajas vuelve a sonar, aunque el aviso de antes siga ahí.
        assertEquals(0, notifications().single().flags and Notification.FLAG_ONLY_ALERT_ONCE)
        shadowOf(helmet).setConnected(true)
        VehicleTracker.onAppVisible()
        assertTrue(titles().isEmpty())
        assertNotNull(now(id).ride)
    }

    @Test
    fun aHelmetWithTwoLinksCountsOnce() {
        // Un casco con dos enlaces: el del audio y el de bajo consumo, para la app del fabricante.
        val id = moto().id
        bluetooth(connected = true)
        fix(park)
        // Se cierra la app del fabricante: el del audio sigue, y tú en la moto.
        bluetooth(connected = false, transport = BluetoothDevice.TRANSPORT_LE, still = true)
        assertNotNull(now(id).ride)
        assertNull(now(id).parked)
        // Se apaga el casco. El otro enlace se corta un poco después, cuando ya te estás yendo: la moto no se mueve.
        bluetooth(connected = false)
        assertNull(now(id).ride)
        assertAt(park, now(id).parked)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(6))
        fix(square)
        bluetooth(connected = false, transport = BluetoothDevice.TRANSPORT_LE)
        assertAt(park, now(id).parked)
        assertEquals(listOf("Tu moto"), titles())
    }

    @Test
    fun beforeAndroid13TheLinkIsUnknownAndItLooksIfItIsStillConnected() {
        val id = moto().id
        bluetooth(connected = true, transport = null)
        assertNotNull(now(id).ride)
        fix(park)
        bluetooth(connected = false, transport = null, still = true)
        assertNotNull(now(id).ride)
        bluetooth(connected = false, transport = null)
        assertAt(park, now(id).parked)
    }

    /** A una app parada en segundo plano Android le guarda los avisos, y se los da cuando vuelve a andar. */
    @Test
    fun aLateNoticeOfAConnectionAlreadyOverIsIgnored() {
        val id = moto().id
        bluetooth(connected = true, still = false)
        assertNull(now(id).ride)
    }

    @Test
    fun anOldPositionIsNotWhereYouGotOff() {
        // NeonNav se usó al salir y se cerró: esa posición es la de la salida, no la de llegada.
        val id = moto().id
        fix(square)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(8))
        bluetooth(connected = false)
        assertNull(now(id).parked)
        assertEquals(listOf("¿Has dejado aquí la moto?"), titles())
    }

    @Test
    fun aPositionFromSecondsAgoIsNotEnoughWhileThereCanBeABetterOne() {
        // Llegas, se acaba la ruta (y con ella el GPS) y sigues unos metros hasta aparcar.
        val id = moto().id
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        bluetooth(connected = true)
        startService(Intent(app, NavigationService::class.java))
        fix(square)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(8))
        bluetooth(connected = false)
        assertNull(now(id).parked)
        assertTrue(id in VehicleTracker.locating.value)
        fix(park)
        idle()
        assertAt(park, now(id).parked)
    }

    @Test
    fun whenTheSaverCutsTheGpsAnOldPositionIsNotWhereYouParked() {
        val id = moto().id
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        NavEngine.setStateForTest(navigatingTo(Destination("Plaza de la Feria", "", square.lat, square.lon)))
        NavEngine.acquireLocation("phone")
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        for (saver in listOf(false, true)) {
            NavEngine.vehicles.update(id) { it.copy(parked = null) }
            bluetooth(connected = true)
            startService(Intent(app, NavigationService::class.java))
            fix(square)
            // Cinco minutos sin una sola posición, con la pantalla apagada, y te bajas.
            power.setIsInteractive(false)
            power.setIsPowerSaveMode(saver)
            power.setLocationPowerSaveMode(PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF)
            ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
            bluetooth(connected = false)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
            if (saver) {
                // Ibas en marcha sin GPS: a saber dónde estás. Se pregunta.
                assertNull(now(id).parked)
                assertTrue(titles().toString(), titles().any { it.startsWith("¿Has dejado aquí") })
            } else {
                // Un garaje: donde se perdió la señal.
                assertAt(square, now(id).parked)
            }
            service?.destroy()
            service = null
            ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
        }
        power.setIsPowerSaveMode(false)
        power.setIsInteractive(true)
    }

    @Test
    fun turningThePhonesBluetoothOffIsGettingOffToo() {
        val id = moto().id
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        bluetooth(connected = true)
        startService(Intent(app, NavigationService::class.java))
        fix(park)
        for (state in listOf(BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF)) {
            assertNotNull(now(id).ride)
            app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, state))
            idle()
        }
        assertNull(now(id).ride)
        assertAt(park, now(id).parked)
        assertTrue(shadowOf(service!!.get()).isStoppedBySelf)
    }

    @Test
    fun aRideFromBeforeRestartingThePhoneIsOver() {
        val id = moto().id
        NavEngine.vehicles.update(id) { it.copy(parked = old) }
        bluetooth(connected = true)
        // Cerrar y abrir la app en marcha no la acaba.
        assertNotNull(VehiclesStore(app).get(id)!!.ride)
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7)
        val after = VehiclesStore(app).get(id)!!
        assertNull(after.ride)
        // Iba en marcha: puede que ya no esté donde estaba antes de ese viaje.
        assertEquals(old, after.parked)
        assertTrue(after.maybeMoved)
    }

    @Test
    fun theServiceStaysForTheRideWhenTheRouteEnds() {
        val id = moto().id
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val dest = Destination("Plaza de la Feria", "", square.lat, square.lon)
        NavEngine.setStateForTest(navigatingTo(dest))
        startService(Intent(app, NavigationService::class.java))
        assertEquals(listOf("Plaza de la Feria"), titles())
        bluetooth(connected = true)
        assertEquals(listOf("Plaza de la Feria"), titles())

        // Llegas: se acaba la ruta, pero sigues en la moto.
        NavEngine.stopNavigation()
        idle()
        assertEquals(listOf("Vas en la moto"), titles())
        assertFalse(shadowOf(service!!.get()).isStoppedBySelf)

        // Te bajas un rato después: se busca dónde estás, sin preguntar nada.
        ShadowSystemClock.advanceBy(Duration.ofMinutes(4))
        bluetooth(connected = false)
        assertEquals(listOf("Apuntando dónde está la moto…"), titles())
        fix(park)
        idle()
        assertAt(park, now(id).parked)
        assertTrue(shadowOf(service!!.get()).isStoppedBySelf)
    }

    @Test
    fun aRouteIsNotForgottenWhileYouRide() {
        moto()
        val dest = Destination("Plaza de la Feria", "", square.lat, square.lon)
        val stopped = Duration.ofMinutes(25)
        // Sin moverte y sin ir en nada, la ruta se acaba sola.
        NavEngine.setStateForTest(NavEngine.State.Preview(dest, navigatingTo(dest).route, loading = false, error = null))
        NavEngine.startNavigation()
        shadowOf(Looper.getMainLooper()).idleFor(stopped)
        assertEquals(NavEngine.State.Idle, NavEngine.state.value)
        // En la moto, no: puede ser un atasco.
        bluetooth(connected = true)
        NavEngine.setStateForTest(NavEngine.State.Preview(dest, navigatingTo(dest).route, loading = false, error = null))
        NavEngine.startNavigation()
        shadowOf(Looper.getMainLooper()).idleFor(stopped)
        assertTrue(NavEngine.state.value is NavEngine.State.Navigating)
        NavEngine.stopNavigation()
    }

    /** Su sitio cambia cada vez que se aparca: en "recientes" se quedaría uno viejo, con un "hoy" que ya no lo es. */
    @Test
    fun goingToAParkedVehicleDoesNotLeaveItInRecents() {
        fun goTo(d: Destination): List<String> {
            NavEngine.setStateForTest(NavEngine.State.Preview(d, navigatingTo(d).route, loading = false, error = null))
            NavEngine.startNavigation()
            NavEngine.stopNavigation()
            return NavEngine.places.recents().map { it.name }
        }
        val feria = Destination("Plaza de la Feria", "Las Palmas de Gran Canaria", square.lat, square.lon)
        assertEquals(listOf("Plaza de la Feria"), goTo(feria))
        val spot = ParkedCar(park.lat, park.lon, System.currentTimeMillis())
        NavEngine.vehicles.update(moto().id) { it.copy(parked = spot) }
        NavEngine.places.setParkedCar(spot.copy(lat = 28.15))
        val parked = NavEngine.parkedNow()
        assertEquals(listOf("Tu coche", "Tu moto"), parked.map { it.name })
        parked.forEach { assertEquals(listOf("Plaza de la Feria"), goTo(it.destination())) }
        // El coche que dejó apuntado una versión anterior tampoco sale; un sitio que se llame igual, sí.
        NavEngine.places.addRecent(parked.first().destination())
        assertEquals(listOf("Plaza de la Feria"), NavEngine.places.recents().map { it.name })
        NavEngine.places.addRecent(feria.copy(name = "Tu coche", lat = 28.12))
        assertEquals(listOf("Tu coche", "Plaza de la Feria"), NavEngine.places.recents().map { it.name })
        NavEngine.places.setParkedCar(null)
    }

    @Test
    fun onOpeningTheAppItLooksIfYouAreOnTheBike() {
        val id = moto().id
        NavEngine.vehicles.update(id) { it.copy(parked = old) }
        // Te has subido con NeonNav cerrado: al abrirlo, lo ve.
        shadowOf(helmet).setConnected(true)
        VehicleTracker.onAppVisible()
        assertNotNull(now(id).ride)
        // Y al desconectarse, te has bajado, sea cual sea el enlace.
        fix(park)
        bluetooth(connected = false, transport = BluetoothDevice.TRANSPORT_LE)
        assertAt(park, now(id).parked)

        // Al revés: te bajaste con la app forzada a cerrar. Ya no vas en ella, y a saber dónde quedó.
        bluetooth(connected = true)
        assertNotNull(now(id).ride)
        shadowOf(helmet).setConnected(false)
        VehicleTracker.onAppVisible()
        assertNull(now(id).ride)
        assertTrue(line(), line().startsWith("Vista por última vez"))
        assertFalse(titles().contains("¿Has dejado aquí la moto?"))
    }

    @Test
    fun openingTheAppDuringTheRideKeepsItsServiceUntilYouGetOff() {
        moto()
        shadowOf(helmet).setConnected(true)
        // Sin permiso de ubicación el servicio no puede hacer nada: ni se intenta.
        VehicleTracker.onAppVisible()
        assertNull(shadowOf(app).nextStartedService)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        VehicleTracker.onAppVisible()
        assertEquals(NavigationService::class.java.name, shadowOf(app).nextStartedService.component?.className)
    }

    @Test
    fun deletingItTakesItsNoticeAway() {
        val v = moto()
        bluetooth(connected = true)
        bluetooth(connected = false)
        NavEngine.vehicles.delete(v.id)
        VehicleTracker.forget(v.id)
        assertTrue(titles().isEmpty())
        assertNull(VehiclesStore(app).byAddress(helmet.address))
    }

    @Suppress("DEPRECATION")
    @Test
    fun theCarListShowsTheParkedMotorbikeButNotTheCarYouAreIn() {
        val id = moto().id
        NavEngine.vehicles.update(id) { it.copy(parked = ParkedCar(park.lat, park.lon, System.currentTimeMillis())) }
        NavEngine.places.setParkedCar(old)
        assertEquals(listOf("Tu coche", "Tu moto"), NavEngine.parkedNow().map { it.name })
        NavEngine.carConnected()
        try {
            val list = PlacesCarScreen(TestCarContext.createCarContext(app)).onGetTemplate() as ListTemplate
            assertEquals("Vehículos", list.sectionedLists.first().header.toString())
            val row = list.sectionedLists.first().itemList.items.single() as Row
            assertEquals("Tu moto", row.title.toString())
            assertTrue(row.texts.single().toString().startsWith("Aparcada hoy"))
        } finally {
            NavEngine.carDisconnected()
            NavEngine.places.setParkedCar(null)
        }
    }

    @Test
    fun addingAMotorbikeFromSettings() {
        shadowOf(app).grantPermissions(
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
        )
        shadowOf(adapter).setEnabled(true)
        shadowOf(helmet).setName("Casco de prueba")
        shadowOf(watch).setName("Reloj de prueba")
        shadowOf(adapter).setBondedDevices(setOf(helmet, watch))

        val screen = Robolectric.buildActivity(VehicleActivity::class.java, VehicleActivity.intent(app)).setup().get()
        // Sin dispositivo elegido no se guarda.
        screen.findViewById<View>(R.id.btnSave).performClick()
        assertTrue(NavEngine.vehicles.all.value.isEmpty())
        row(screen.findViewById(R.id.devices), "Casco de prueba").performClick()
        screen.findViewById<TextView>(R.id.name).text = "Vespa"
        screen.findViewById<View>(R.id.btnSave).performClick()
        val v = NavEngine.vehicles.all.value.single()
        assertEquals(listOf(Vehicle.Kind.MOTO, "Vespa", helmet.address, "Casco de prueba"), listOf(v.kind, v.name, v.address, v.device))
        assertTrue(screen.isFinishing)

        // En Ajustes sale con su dispositivo, y debajo sigue «Añadir vehículo».
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        idle()
        val rows = settings.findViewById<android.view.ViewGroup>(R.id.vehicles)
        assertEquals("Casco de prueba · todavía no se sabe dónde está", row(rows, "Vespa").findViewById<TextView>(R.id.summary).text.toString())
        assertNotNull(row(rows, "Añadir vehículo"))

        // Al añadir otro, el casco ya no se puede elegir: es el de la moto.
        val second = Robolectric.buildActivity(VehicleActivity::class.java, VehicleActivity.intent(app)).setup().get()
        val taken = row(second.findViewById(R.id.devices), "Casco de prueba")
        assertFalse(taken.isEnabled)
        assertEquals("Ya es el de «Vespa»", taken.findViewById<TextView>(R.id.detail).text.toString())
    }

    private fun row(list: android.view.ViewGroup, title: String): View =
        (0 until list.childCount).map { list.getChildAt(it) }.first { it.findViewById<TextView>(R.id.title)?.text?.toString() == title }

    private fun navigatingTo(d: Destination): NavEngine.State.Navigating {
        val maneuver = Maneuver(1, "Sigue", null, null, null, emptyList(), 0, 1, 3000.0, 300.0, 0)
        val route = Route(listOf(park, d.latLon), listOf(maneuver), 3000.0, 300.0)
        return NavEngine.State.Navigating(d, route, NavEngine.Progress(0, 3000.0, 3000.0, 300.0, 0), rerouting = false)
    }
}
