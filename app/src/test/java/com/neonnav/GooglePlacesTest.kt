package com.neonnav

import android.app.Application
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.test.core.app.ApplicationProvider
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.net.SearchByTextRequest
import com.google.android.libraries.places.api.net.SearchNearbyRequest
import com.google.android.libraries.places.widget.PlaceDetailsCompactFragment
import com.google.android.libraries.places.widget.PlaceDetailsFragment
import com.google.android.libraries.places.widget.model.Orientation
import com.neonnav.geo.Geo
import com.neonnav.map.MapThemes
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.nav.PlacesStore
import com.neonnav.places.GooglePlaces
import com.neonnav.places.Place
import com.neonnav.places.PlaceCategories
import com.neonnav.places.PlaceKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.google.android.libraries.places.api.model.Place as GooglePlace

/** Las fichas de Google: dónde se busca el sitio, cuándo no se enseñan y con qué colores. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GooglePlacesTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theSiteIsLookedUpOnlyAroundItself() {
        // Parque Santa Catalina, en Las Palmas.
        val box = GooglePlaces.searchBox(28.1408, -15.4307)
        assertTrue(box.south < 28.1408 && 28.1408 < box.north)
        assertTrue(box.west < -15.4307 && -15.4307 < box.east)
        // Unos 300 m de lado, de norte a sur y de este a oeste.
        assertEquals(300.0, Geo.distance(box.south, -15.4307, box.north, -15.4307), 3.0)
        assertEquals(300.0, Geo.distance(28.1408, box.west, 28.1408, box.east), 3.0)
    }

    @Test
    fun noGoogleCardsWhileDriving() {
        assertTrue(GooglePlaces.allowedAtSpeed(null))
        assertTrue("andando", GooglePlaces.allowedAtSpeed(1.4))
        assertTrue("parado en un semáforo", GooglePlaces.allowedAtSpeed(0.0))
        assertFalse("en coche por la ciudad", GooglePlaces.allowedAtSpeed(8.0))
        assertFalse("por la GC-1", GooglePlaces.allowedAtSpeed(30.0))
    }

    @Test
    fun withoutStartingGoogleNothingIsLookedUp() = runBlocking {
        // En las pruebas no se arranca la app (ni Google), así que no sale nada hacia Google.
        val place = Place("Parque Santa Catalina", 28.1408, -15.4307, PlaceKind.SIGHT)
        assertNull(GooglePlaces.placeIdFor(place))
        assertFalse(GooglePlaces.usableNow(null))
    }

    /** Una pantalla vacía con el tema de la app, para montar en ella las fichas de Google. */
    class Host : AppCompatActivity() {
        override fun onCreate(savedInstanceState: android.os.Bundle?) {
            setTheme(R.style.Theme_NeonNav)
            super.onCreate(savedInstanceState)
        }
    }

    @Test
    fun googleCardsBuildWithOurColorsInEveryStyle() {
        // La librería de Google usa clases de Java 21 (MatchException). En el móvil las adapta el
        // compilador de Android, pero estas pruebas corren en el Java del PC: hace falta el 21, el
        // que trae Android Studio.
        val java = System.getProperty("java.specification.version")?.substringBefore('.')?.toIntOrNull() ?: 0
        assumeTrue("Necesita Java 21 (el de Android Studio)", java >= 21)
        // Como en la app: siempre en oscuro y con Places iniciado (aquí con una clave de mentira: no se carga nada).
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        Places.initializeWithNewPlacesApiEnabled(app, "clave-de-prueba")
        val host = Robolectric.buildActivity(Host::class.java).setup().get()
        val box = FrameLayout(host).apply { id = View.generateViewId() }
        host.setContentView(box)
        for (style in listOf(R.style.NeonPlaces_Pink, R.style.NeonPlaces_Purple, R.style.NeonPlaces_Cyan)) {
            val compact = PlaceDetailsCompactFragment.newInstance(PlaceDetailsCompactFragment.ALL_CONTENT, Orientation.HORIZONTAL, style)
            host.supportFragmentManager.beginTransaction().replace(box.id, compact).commitNow()
            assertNotNull("ficha pequeña", compact.view)
            val full = PlaceDetailsFragment.newInstance(PlaceDetailsFragment.ALL_CONTENT, Orientation.VERTICAL, style)
            host.supportFragmentManager.beginTransaction().replace(box.id, full).commitNow()
            assertNotNull("ficha completa", full.view)
        }
        // Y la lista de resultados del buscador, con los colores de cada estilo del mapa. Cada una en
        // su sitio: al quitar una, Google prepara su conexión, que en el Java del PC no carga (le
        // falta org.apache.http, que en Android no se usa).
        for (theme in MapThemes.all(app)) {
            val slot = FrameLayout(host).apply { id = View.generateViewId() }
            box.addView(slot)
            val list = GooglePlaces.resultsList(theme.color("accent"))
            host.supportFragmentManager.beginTransaction().add(slot.id, list).commitNow()
            assertNotNull("lista de ${theme.id}", list.view)
        }
        Places.deinitialize()
    }

    @Test
    fun eachMapStyleGetsItsGoogleCardColors() {
        val expected = mapOf(
            "gta6" to R.style.NeonPlaces_Pink,
            "gta6_night" to R.style.NeonPlaces_Pink,
            "gta5" to R.style.NeonPlaces_Purple,
            "vice" to R.style.NeonPlaces_Cyan,
        )
        for (theme in MapThemes.all(app)) {
            assertEquals(theme.id, expected[theme.id], GooglePlaces.themeFor(theme.color("accent")))
        }
    }

    // ------------------------------------------------------------ Lista de resultados del buscador

    private val santaCatalina = LatLon(28.1408, -15.4307)
    private val onlyIdAndPosition = listOf(GooglePlace.Field.ID, GooglePlace.Field.LOCATION)

    @Test
    fun everyCategoryButBeachesIsLookedUpInGoogle() {
        for (category in PlaceCategories.all) {
            val types = GooglePlaces.typesFor(category)
            if (category.id == "beach") {
                // Google no tiene un tipo para las playas: siguen saliendo de OpenStreetMap.
                assertNull(types)
            } else {
                assertTrue(category.id, !types.isNullOrEmpty())
            }
        }
        assertEquals(listOf("gas_station"), GooglePlaces.typesFor(PlaceCategories.byId("fuel")!!))
        assertEquals(listOf("pharmacy"), GooglePlaces.typesFor(PlaceCategories.byId("pharmacy")!!))
    }

    @Test
    fun aNamedSearchAsksOnlyForIdAndPositionNearestFirst() {
        val r = GooglePlaces.textRequest("  spar ", santaCatalina, 1_000.0)
        assertEquals("spar", r.textQuery)
        assertEquals(onlyIdAndPosition, r.placeFields)
        assertEquals(SearchByTextRequest.RankPreference.DISTANCE, r.rankPreference)
        assertEquals(GooglePlaces.MAX_RESULTS, r.maxResultCount)
        assertEquals(20, GooglePlaces.MAX_RESULTS)
        // Alrededor de lo que se ve (cuatro veces más lejos), sin dejar fuera lo que está más allá.
        val near = r.locationBias as CircularBounds
        assertEquals(28.1408, near.center.latitude, 1e-9)
        assertEquals(-15.4307, near.center.longitude, 1e-9)
        assertEquals(4_000.0, near.radius, 0.1)
        assertNull(r.locationRestriction)
        // Ni menos de 2 km ni más de lo que deja Google (50 km).
        assertEquals(2_000.0, (GooglePlaces.textRequest("spar", santaCatalina, 100.0).locationBias as CircularBounds).radius, 0.1)
        assertEquals(50_000.0, (GooglePlaces.textRequest("spar", santaCatalina, 90_000.0).locationBias as CircularBounds).radius, 0.1)
    }

    @Test
    fun aCategorySearchAsksForItsTypesNearestFirst() {
        val r = GooglePlaces.nearbyRequest(listOf("gas_station"), santaCatalina, 2_000.0)
        assertEquals(listOf("gas_station"), r.includedTypes)
        assertEquals(onlyIdAndPosition, r.placeFields)
        assertEquals(SearchNearbyRequest.RankPreference.DISTANCE, r.rankPreference)
        assertEquals(GooglePlaces.MAX_RESULTS, r.maxResultCount)
        val area = r.locationRestriction as CircularBounds
        assertEquals(28.1408, area.center.latitude, 1e-9)
        assertEquals(8_000.0, area.radius, 0.1)
        // Ni menos de 3 km ni más de 50 km.
        assertEquals(3_000.0, (GooglePlaces.nearbyRequest(listOf("cafe"), santaCatalina, 100.0).locationRestriction as CircularBounds).radius, 0.1)
        assertEquals(50_000.0, (GooglePlaces.nearbyRequest(listOf("cafe"), santaCatalina, 90_000.0).locationRestriction as CircularBounds).radius, 0.1)
    }

    @Test
    fun withoutGoogleTheSearchStaysInOpenStreetMap() {
        // Sin clave (o sin arrancar Google, como aquí), ni parado ni en marcha se usa la lista de Google.
        assertFalse(GooglePlaces.usableNow(null))
        assertFalse(GooglePlaces.usableNow(0.0))
        assertFalse(GooglePlaces.usableNow(20.0))
    }

    @Test
    fun aGoogleResultKeepsOnlyItsIdAndPosition() {
        // Un punto de la lista de Google: se llama como lo buscado, no como lo llama Google.
        val pin = Place("Spar", 28.1404, -15.4318, PlaceKind.OTHER, googleId = "ChIJ-prueba")
        assertEquals("g:ChIJ-prueba", pin.key)
        val dest = pin.toDestination()
        assertEquals("ChIJ-prueba", dest.googlePlaceId)
        assertFalse(dest.saveable)
        assertTrue(pin.googleMapsUrl(), pin.googleMapsUrl().endsWith("query=28.140400,-15.431800&query_place_id=ChIJ-prueba"))

        val store = PlacesStore(app)
        store.addRecent(dest)
        assertTrue("no va a recientes", store.recents().none { it.googlePlaceId != null })
        // A favoritos sí, pero con el nombre que le pone el usuario y sin su dirección (ver FavoritesTest).
        assertTrue(store.toggleFavorite(dest.copy(name = "Mi Spar", address = "Calle de prueba 1")))
        assertEquals(listOf(Destination("Mi Spar", "", 28.1404, -15.4318, "ChIJ-prueba")), store.favorites())
        store.setHome(dest)
        assertNull("ni como casa", store.home.value)

        // Uno de OpenStreetMap sí se guarda.
        val osm = Place("Parque Santa Catalina", 28.1408, -15.4307, PlaceKind.SIGHT).toDestination()
        assertTrue(osm.saveable)
        store.addRecent(osm)
        assertEquals("Parque Santa Catalina", store.recents().first().name)
    }
}
