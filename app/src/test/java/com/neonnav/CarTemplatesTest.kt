package com.neonnav

import android.app.Application
import android.os.Looper
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.testing.TestCarContext
import androidx.car.app.testing.navigation.TestNavigationManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.neonnav.car.CarMapRenderer
import com.neonnav.car.CarNav
import com.neonnav.car.CarNavigationBridge
import com.neonnav.car.MainCarScreen
import com.neonnav.car.NearbyCarScreen
import com.neonnav.car.PermissionCarScreen
import com.neonnav.car.PlacesCarScreen
import com.neonnav.car.RoutePreviewCarScreen
import com.neonnav.car.SearchCarScreen
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.Maneuver
import com.neonnav.model.Mission
import com.neonnav.model.Route
import com.neonnav.nav.NavEngine
import com.neonnav.net.ValhallaRouter
import com.neonnav.places.Place
import com.neonnav.places.PlaceCategories
import com.neonnav.places.PlaceKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Comprueba que todas las pantallas de Android Auto se pueden construir en cada estado sin
 * romper ninguna de las reglas de las plantillas (Android Auto las valida al crearlas).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CarTemplatesTest {

    private class TestOwner : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
        fun moveTo(state: Lifecycle.State) {
            registry.currentState = state
        }
    }

    private lateinit var carContext: TestCarContext
    private lateinit var route: Route
    private lateinit var dest: Destination
    private val owner = TestOwner()

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        NavEngine.init(app)
        NavEngine.awaitRadars()
        carContext = TestCarContext.createCarContext(app)
        route = ValhallaRouter.parse(javaClass.getResource("/valhalla_madrid.json")!!.readText())
        val end = route.points.last()
        dest = Destination("Estadio Santiago Bernabéu", "Av. de Concha Espina, Madrid", end.lat, end.lon)
    }

    @After
    fun tearDown() {
        NavEngine.setStateForTest(NavEngine.State.Idle)
    }

    private fun navigating(index: Int, rerouting: Boolean = false) = NavEngine.State.Navigating(
        dest,
        route,
        NavEngine.Progress(index, 120.0, 3200.0, 420.0, 0),
        rerouting,
    )

    @Test
    fun mainScreen_buildsEveryState() {
        val screen = MainCarScreen(carContext, CarMapRenderer(carContext, owner.lifecycle))

        val idle = screen.buildTemplate(NavEngine.State.Idle) as NavigationTemplate
        assertNull(idle.navigationInfo)
        assertEquals(4, idle.actionStrip!!.actions.size)
        assertEquals(4, idle.mapActionStrip!!.actions.size)

        listOf(
            NavEngine.State.Preview(dest, null, loading = true, error = null),
            NavEngine.State.Preview(dest, route, loading = false, error = null),
            NavEngine.State.Preview(dest, null, loading = false, error = "Sin conexión con el servidor de rutas"),
        ).forEach { st ->
            val t = screen.buildTemplate(st) as NavigationTemplate
            assertTrue(t.navigationInfo is MessageInfo)
        }

        for (i in 1 until route.maneuvers.size) {
            val t = screen.buildTemplate(navigating(i)) as NavigationTemplate
            val info = t.navigationInfo as RoutingInfo
            assertNotNull(info.currentStep)
            assertNotNull(t.destinationTravelEstimate)
        }
        val rerouting = screen.buildTemplate(navigating(3, rerouting = true)) as NavigationTemplate
        assertTrue((rerouting.navigationInfo as RoutingInfo).isLoading)

        val arrived = screen.buildTemplate(NavEngine.State.Arrived(dest)) as NavigationTemplate
        assertTrue(arrived.navigationInfo is MessageInfo)

        // La pantalla real (sin la red de seguridad) también funciona.
        NavEngine.setStateForTest(navigating(2))
        assertTrue((screen.onGetTemplate() as NavigationTemplate).navigationInfo is RoutingInfo)
    }

    @Test
    fun everyValhallaManeuverConvertsToAndroidAuto() {
        for (type in 0..45) {
            for (exits in 0..3) {
                val m = Maneuver(type, "Gire a la derecha hacia Calle Mayor.", null, null, null, listOf("Calle Mayor"), 0, 1, 50.0, 10.0, exits)
                assertNotNull(CarNav.step(carContext, m))
            }
        }
        assertNotNull(CarNav.distance(0.0))
        assertNotNull(CarNav.distance(12_345.0))
        assertNotNull(CarNav.travelEstimate(5000.0, 600.0))
    }

    @Test
    fun routePreview_loadingRouteAndError() {
        NavEngine.setStateForTest(NavEngine.State.Preview(dest, null, loading = true, error = null))
        val screen = RoutePreviewCarScreen(carContext)
        assertTrue((screen.onGetTemplate() as RoutePreviewNavigationTemplate).isLoading)

        NavEngine.setStateForTest(NavEngine.State.Preview(dest, route, loading = false, error = null))
        val ready = screen.onGetTemplate() as RoutePreviewNavigationTemplate
        assertEquals(1, ready.itemList!!.items.size)
        assertNotNull(ready.navigateAction)

        NavEngine.setStateForTest(NavEngine.State.Preview(dest, null, loading = false, error = "No hay ruta"))
        assertTrue(screen.onGetTemplate() is MessageTemplate)
    }

    @Test
    fun search_emptyAndWithResults() {
        val screen = SearchCarScreen(carContext, null)
        assertTrue(screen.onGetTemplate() is SearchTemplate)

        val field = SearchCarScreen::class.java.getDeclaredField("results").apply { isAccessible = true }
        field.set(screen, listOf(dest, dest.copy(name = "Sin dirección", address = "")))
        val t = screen.onGetTemplate() as SearchTemplate
        assertEquals(2, t.itemList!!.items.size)
    }

    @Test
    fun search_offersPlaceTypesAndListsThePlacesNearby() {
        // Sin texto, los tipos de sitio ("Comida cerca", "Gasolineras cerca"…).
        val search = SearchCarScreen(carContext, null)
        val types = (search.onGetTemplate() as SearchTemplate).itemList!!.items
        assertTrue(types.size >= 2)
        assertEquals("Comida cerca", (types[0] as Row).title.toString())
        // Si lo escrito es un tipo, va arriba de los resultados.
        SearchCarScreen::class.java.getDeclaredField("query").apply { isAccessible = true }.set(search, "gasolinera shell")
        SearchCarScreen::class.java.getDeclaredField("results").apply { isAccessible = true }.set(search, listOf(dest))
        val mixed = (search.onGetTemplate() as SearchTemplate).itemList!!.items
        assertEquals(listOf("Gasolineras cerca", dest.name), mixed.map { (it as Row).title.toString() })

        val nearby = NearbyCarScreen(carContext, PlaceCategories.byId("food")!!)
        assertTrue((nearby.onGetTemplate() as ListTemplate).isLoading)
        val places = NearbyCarScreen::class.java.getDeclaredField("places").apply { isAccessible = true }
        NearbyCarScreen::class.java.getDeclaredField("here").apply { isAccessible = true }.set(nearby, LatLon(28.0, -15.41))
        places.set(
            nearby,
            listOf(
                Place("Casa Ejemplo", 28.0, -15.4, PlaceKind.RESTAURANT, address = "Calle Cervantes, 1, Telde", tags = mapOf("opening_hours" to "24/7")),
                Place("Sin dirección", 28.001, -15.4, PlaceKind.FAST_FOOD),
            ),
        )
        val list = (nearby.onGetTemplate() as ListTemplate).singleList!!.items.map { it as Row }
        assertEquals(listOf("Casa Ejemplo", "Sin dirección"), list.map { it.title.toString() })
        assertEquals("1,0 km · Restaurante · Abierto", list[0].texts[0].toString())
        assertEquals(2, list[0].texts.size)
        assertNotNull(list[0].image)

        places.set(nearby, emptyList<Place>())
        val none = (nearby.onGetTemplate() as ListTemplate).singleList!!
        assertTrue(none.items.isEmpty())
        assertEquals("No hay comida por aquí", none.noItemsMessage.toString())
    }

    @Test
    fun places_emptyAndWithSections() {
        val empty = PlacesCarScreen(carContext).onGetTemplate() as ListTemplate
        assertNotNull(empty.singleList)

        NavEngine.places.toggleFavorite(dest)
        NavEngine.places.addRecent(dest.copy(name = "Puerta del Sol", lat = 40.4169, lon = -3.7035))
        NavEngine.places.addRecent(dest)
        val full = PlacesCarScreen(carContext).onGetTemplate() as ListTemplate
        assertEquals(2, full.sectionedLists.size)
    }

    @Suppress("DEPRECATION")
    @Test
    fun missions_inTheCar() {
        val mission = NavEngine.missions.save(Mission("t1", "Ana", "Operación Prueba", Destination("Casa de Ana", "", dest.lat, dest.lon), 6))
        // Un favorito en el mismo sitio que la misión no se repite.
        NavEngine.places.toggleFavorite(dest)
        NavEngine.places.toggleFavorite(dest.copy(name = "Puerta del Sol", lat = 40.4169, lon = -3.7035))

        // Mis sitios: las misiones primero, con su icono redondo.
        val places = PlacesCarScreen(carContext).onGetTemplate() as ListTemplate
        assertEquals("Misiones y sitios", places.title.toString())
        assertEquals(listOf("Misiones", "Misiones secundarias"), places.sectionedLists.map { it.header.toString() })
        val row = places.sectionedLists[0].itemList.items[0] as Row
        assertEquals("Operación Prueba", row.title.toString())
        assertEquals("Ana", row.texts[0].toString())
        assertNotNull(row.image)
        assertEquals(listOf("Puerta del Sol"), places.sectionedLists[1].itemList.items.map { (it as Row).title.toString() })

        // Vista previa y llegada, con el estilo de misión.
        val screen = MainCarScreen(carContext, CarMapRenderer(carContext, owner.lifecycle))
        val target = mission.destination()
        val preview = screen.buildTemplate(NavEngine.State.Preview(target, route, loading = false, error = null)) as NavigationTemplate
        val info = preview.navigationInfo as MessageInfo
        assertEquals("Operación Prueba", info.title.toString())
        assertTrue(info.text.toString().startsWith("Ana · "))
        assertNotNull(info.image)
        assertEquals("Iniciar misión", preview.actionStrip!!.actions[0].title.toString())
        val arrived = screen.buildTemplate(NavEngine.State.Arrived(target)).let { (it as NavigationTemplate).navigationInfo as MessageInfo }
        assertEquals("¡Misión completada!", arrived.title.toString())
        assertEquals("Operación Prueba · Ana", arrived.text.toString())

        NavEngine.setStateForTest(NavEngine.State.Preview(target, route, loading = false, error = null))
        val routePreview = RoutePreviewCarScreen(carContext).onGetTemplate() as RoutePreviewNavigationTemplate
        assertEquals("Operación Prueba", routePreview.title.toString())
        assertEquals("Iniciar misión", routePreview.navigateAction!!.title.toString())

        // Un favorito es una misión secundaria.
        val side = screen.buildTemplate(NavEngine.State.Arrived(dest.copy(name = "Puerta del Sol", lat = 40.4169, lon = -3.7035)))
            .let { (it as NavigationTemplate).navigationInfo as MessageInfo }
        assertEquals("¡Misión secundaria completada!", side.title.toString())
        assertEquals("Puerta del Sol", side.text.toString())

        // Un destino normal sigue igual.
        val normal = screen.buildTemplate(NavEngine.State.Arrived(dest.copy(lat = 40.4153, lon = -3.6845))) as NavigationTemplate
        assertEquals("Has llegado", (normal.navigationInfo as MessageInfo).title.toString())
    }

    @Test
    fun permissionScreen() {
        assertTrue(PermissionCarScreen(carContext).onGetTemplate() is MessageTemplate)
    }

    @Test
    fun navigationManager_followsTheNavigation() {
        CarNavigationBridge(carContext, owner.lifecycle)
        owner.moveTo(Lifecycle.State.CREATED)
        val nav = carContext.getCarService(TestNavigationManager::class.java)

        NavEngine.setStateForTest(navigating(1))
        shadowOf(Looper.getMainLooper()).idle()
        NavEngine.setStateForTest(navigating(2))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, nav.navigationStartedCount)
        assertTrue(nav.tripsSent.size >= 2)

        NavEngine.setStateForTest(NavEngine.State.Arrived(dest))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, nav.navigationEndedCount)
        owner.moveTo(Lifecycle.State.DESTROYED)
    }
}
