package com.neonnav

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.neonnav.map.MapThemes
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.nav.PlacesStore
import com.neonnav.places.PlaceKind
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** Los favoritos: las misiones secundarias del panel de misiones (la estrella de cada sitio). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FavoritesTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val day = 24L * 60 * 60 * 1000

    // Sitios públicos de Las Palmas de Gran Canaria (solo para las pruebas).
    private val park = Destination("Parque Santa Catalina", "Las Palmas de Gran Canaria", 28.1408, -15.4307)
    private val google = Destination("Mi farmacia", "Dirección que da Google", 28.1135, -15.4196, googlePlaceId = "ChIJ-prueba")

    private fun raw(): String = app.getSharedPreferences("places", Context.MODE_PRIVATE).getString("favorites", "[]")!!

    @Test
    fun theStarSavesAPlaceWithItsTypeAndNumber() {
        val store = PlacesStore(app)
        assertTrue(store.toggleFavorite(park, kind = PlaceKind.SIGHT.name, osm = "W123"))
        val f = store.favoritePlaces().single()
        assertEquals("Parque Santa Catalina", f.name)
        assertEquals("SIGHT", f.kind)
        assertEquals("W123", f.osm)
        // Sigue ahí al volver a abrir la app.
        assertEquals(listOf(park), PlacesStore(app).favorites())
        // Con su número de OpenStreetMap se reconoce aunque, al pedir sus datos, su punto se mueva un poco.
        val moved = park.copy(lat = park.lat + 0.0004)
        assertTrue(store.isFavorite(moved, osm = "W123"))
        assertFalse(store.isFavorite(moved))
        assertTrue(store.isFavorite(park))
        // La estrella otra vez lo quita.
        assertFalse(store.toggleFavorite(moved, osm = "W123"))
        assertTrue(store.favorites().isEmpty())
    }

    @Test
    fun theMapHearsOfEachNewSideMission() {
        val store = PlacesStore(app)
        assertTrue(store.favoritesFlow.value.isEmpty())
        store.toggleFavorite(park, kind = PlaceKind.SIGHT.name)
        assertEquals(listOf("Parque Santa Catalina"), store.favoritesFlow.value.map { it.name })
        store.toggleFavorite(google, now = System.currentTimeMillis())
        assertEquals(listOf("Mi farmacia", "Parque Santa Catalina"), store.favoritesFlow.value.map { it.name })
        store.toggleFavorite(park)
        assertEquals(listOf("Mi farmacia"), store.favoritesFlow.value.map { it.name })
        // Uno de Google con la posición caducada no se pinta hasta que Google la dé otra vez.
        store.favorites(now = System.currentTimeMillis() + 31 * day)
        assertTrue(store.favoritesFlow.value.isEmpty())
        // Otra vez abierta la app, empieza con los que hay.
        store.toggleFavorite(park)
        assertEquals(listOf("Parque Santa Catalina"), PlacesStore(app).favoritesFlow.value.map { it.name })
    }

    @Test
    fun sideMissionsHaveTheirOwnLayerUnderTheMissions() {
        for (theme in MapThemes.all(app)) {
            val style = JSONObject(MapThemes.styleJson(app, theme))
            assertTrue(theme.id, style.getJSONObject("sources").has("side-missions"))
            val layers = style.getJSONArray("layers")
            val ids = (0 until layers.length()).map { layers.getJSONObject(it).getString("id") }
            val i = ids.indexOf("side-mission-blips")
            // Encima de los sitios y de los resultados de una búsqueda; debajo de las misiones y la casa.
            assertTrue(theme.id, i > ids.indexOf("place-results") && i > ids.indexOf("poi-places"))
            assertEquals(theme.id, ids.indexOf("mission-blips") - 1, i)
            assertEquals("side-missions", layers.getJSONObject(i).getString("source"))
        }
    }

    @Test
    fun theFavoritesSavedBeforeStillShow() {
        // Como se guardaban antes (sin tipo ni número).
        app.getSharedPreferences("places", Context.MODE_PRIVATE).edit()
            .putString("favorites", """[{"name":"Parque Santa Catalina","address":"Las Palmas de Gran Canaria","lat":28.1408,"lon":-15.4307}]""")
            .commit()
        val store = PlacesStore(app)
        assertEquals(listOf(park), store.favorites())
        assertNull(store.favoritePlaces().single().kind)
        assertTrue(store.isFavorite(park))
    }

    @Test
    fun aGoogleFavoriteKeepsOnlyItsIdItsPositionAndTheUsersName() {
        val store = PlacesStore(app)
        assertTrue(store.toggleFavorite(google, kind = PlaceKind.PHARMACY.name, now = 0))
        val saved = JSONArray(raw()).getJSONObject(0)
        assertEquals(setOf("name", "address", "lat", "lon", "kind", "gid", "at"), saved.keys().asSequence().toSet())
        assertEquals("Mi farmacia", saved.getString("name"))
        assertEquals("ni la dirección de Google", "", saved.getString("address"))
        assertEquals(listOf(google.copy(address = "")), store.favorites(now = 0))
        // Se reconoce por su identificador, aunque Google lo mueva o lo busque con otro nombre.
        assertTrue(store.isFavorite(google.copy(name = "Farmacia", lat = 28.2), now = 0))
        assertFalse(store.isFavorite(google.copy(googlePlaceId = "ChIJ-otro"), now = 0))
        assertFalse("uno de OpenStreetMap en el mismo punto es otro sitio", store.isFavorite(google.copy(googlePlaceId = null), now = 0))
        assertFalse(store.googleFavoritesNeedRefresh(now = 10 * day))
    }

    @Test
    fun aGooglePositionIsForgottenAfter30DaysUntilGoogleGivesItAgain() = runBlocking {
        val store = PlacesStore(app)
        store.toggleFavorite(google, now = 0)
        // A los 25 días se pide otra vez, antes de que caduque.
        assertTrue(store.googleFavoritesNeedRefresh(now = 26 * day))
        assertEquals(1, store.favorites(now = 26 * day).size)
        // A los 30 su posición se borra: no sale hasta que Google la dé otra vez.
        assertTrue(store.favorites(now = 31 * day).isEmpty())
        assertFalse(raw(), raw().contains("28.11"))
        assertTrue(raw().contains("ChIJ-prueba"))
        assertTrue(store.isFavorite(google, now = 31 * day))
        // Sin conexión sigue esperando.
        store.refreshGoogleFavorites(now = 31 * day) { throw IOException("sin conexión") }
        assertTrue(store.googleFavoritesNeedRefresh(now = 31 * day))
        // Google la da otra vez: vuelve con la posición nueva y su nombre.
        val asked = mutableListOf<String>()
        store.refreshGoogleFavorites(now = 31 * day) {
            asked += it
            LatLon(28.1136, -15.4197)
        }
        assertEquals(listOf("ChIJ-prueba"), asked)
        assertEquals(listOf(Destination("Mi farmacia", "", 28.1136, -15.4197, "ChIJ-prueba")), store.favorites(now = 31 * day))
        assertFalse(store.googleFavoritesNeedRefresh(now = 32 * day))
    }

    @Test
    fun aGoogleFavoriteThatGoogleNoLongerHasGoesAway() = runBlocking {
        val store = PlacesStore(app)
        store.toggleFavorite(park, now = 0)
        store.toggleFavorite(google, now = 0)
        store.refreshGoogleFavorites(now = 26 * day) { null }
        assertEquals(listOf(park), store.favorites(now = 26 * day))
    }
}
