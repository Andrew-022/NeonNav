package com.neonnav

import android.app.Application
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.google.android.libraries.places.api.model.RectangularBounds
import com.google.android.libraries.places.api.net.SearchByTextRequest
import com.neonnav.map.AreaLayer
import com.neonnav.model.Bounds
import com.neonnav.model.LatLon
import com.neonnav.net.NominatimClient
import com.neonnav.net.PhotonGeocoder
import com.neonnav.places.Area
import com.neonnav.places.Areas
import com.neonnav.places.GooglePlaces
import com.neonnav.places.Outline
import com.neonnav.places.Place
import com.neonnav.places.PlaceCategories
import com.neonnav.places.PlaceKind
import com.neonnav.places.PlaceSearch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.google.android.libraries.places.api.model.Place as GooglePlace

/**
 * El buscador como el de Google Maps: busca en la zona que se ve sin mover el mapa (y, si allí no
 * hay nada, los más cercanos), y encuentra municipios, pueblos, barrios, islas y provincias con su
 * contorno.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AreaSearchTest {

    // Lo que se ve al mirar Las Palmas (unos 3,5 × 4 km alrededor de Santa Catalina).
    private val lasPalmasView = Bounds(south = 28.12, west = -15.45, north = 28.155, east = -15.415)

    private fun sakura(lat: Double, lon: Double) = Place("Sakura", lat, lon, PlaceKind.RESTAURANT)

    // Respuestas de Photon de verdad (recortadas): "vecindario" y "las palmas".
    private val photonVecindario = """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","geometry":{"type":"Point","coordinates":[-15.4407759,27.8466856]},
           "properties":{"osm_type":"N","osm_id":11601916084,"osm_key":"place","osm_value":"suburb","type":"district",
             "name":"Vecindario","city":"Santa Lucía de Tirajana","county":"Las Palmas","state":"Canarias",
             "country":"España","postcode":"35110","countrycode":"ES"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[-15.4458303,27.8441078]},
           "properties":{"osm_type":"N","osm_id":287006027,"osm_key":"amenity","osm_value":"fuel","type":"house",
             "housenumber":"360","name":"Vecindario","street":"Avenida de Canarias","district":"El Doctoral",
             "city":"Santa Lucía de Tirajana","county":"Las Palmas","state":"Canarias","country":"España","countrycode":"ES"}}
        ]}
    """.trimIndent()

    private val photonLasPalmas = """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","geometry":{"type":"Point","coordinates":[-15.4349015,28.1288694]},
           "properties":{"osm_type":"R","osm_id":340783,"osm_key":"place","osm_value":"city","type":"city",
             "name":"Las Palmas de Gran Canaria","county":"Las Palmas","state":"Canarias","country":"España",
             "countrycode":"ES","extra":{"admin_level":"8"},"extent":[-15.527249,28.181426,-15.3948989,28.0244326]}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[-15.6062305,27.9580004]},
           "properties":{"osm_type":"R","osm_id":349031,"osm_key":"place","osm_value":"province","type":"county",
             "name":"Las Palmas","state":"Canarias","country":"España","countrycode":"ES",
             "extra":{"admin_level":"6"},"extent":[-15.8346547,29.4160647,-13.3320145,27.7345839]}}
        ]}
    """.trimIndent()

    // ------------------------------------------------------------ La zona que se ve

    @Test
    fun boxesGrowAroundTheirCenter() {
        val b = Bounds.around(LatLon(28.0, -15.5), 1_000.0, 2_000.0)
        assertEquals(1_000.0, b.halfHeightMeters, 1.0)
        assertEquals(2_000.0, b.halfWidthMeters, 1.0)
        assertEquals(28.0, b.center.lat, 1e-9)
        assertEquals(-15.5, b.center.lon, 1e-9)
        val big = b.scaled(4.0)
        assertEquals(4_000.0, big.halfHeightMeters, 1.0)
        assertEquals(8_000.0, big.halfWidthMeters, 1.0)
        assertTrue(big.contains(b))
        assertFalse(b.contains(big))
        // Como mucho 25 km de medio lado.
        val capped = b.scaled(100.0, 25_000.0)
        assertEquals(25_000.0, capped.halfHeightMeters, 1.0)
        assertEquals(25_000.0, capped.halfWidthMeters, 1.0)
        val of = Bounds.of(listOf(LatLon(28.1, -15.4), LatLon(27.9, -15.6), LatLon(28.0, -15.3)))!!
        assertEquals(Bounds(south = 27.9, west = -15.6, north = 28.1, east = -15.3), of)
        assertNull(Bounds.of(emptyList()))
        assertTrue(of.contains(LatLon(28.0, -15.5)))
        assertFalse(of.contains(LatLon(28.2, -15.5)))
    }

    @Test
    fun whatIsInViewIsFoundWithoutLookingFurther() = runBlocking {
        val asked = mutableListOf<Bounds>()
        val inside = sakura(28.14, -15.43)
        val wider = PlaceSearch.wider(lasPalmasView, listOf(4.0, Double.MAX_VALUE))
        val found = PlaceSearch.inViewOrNearest(lasPalmasView, wider, lasPalmasView::contains) { box ->
            asked += box
            listOf(inside)
        }
        assertTrue(found.inView)
        assertEquals(listOf(inside), found.places)
        // Una sola petición: la de lo que se ve.
        assertEquals(listOf(lasPalmasView), asked)
    }

    @Test
    fun whatIsUnderAPanelDoesNotCountAsSeen() = runBlocking {
        val visible = sakura(28.15, -15.43)
        val underTheList = sakura(28.125, -15.43)
        val found = PlaceSearch.inViewOrNearest(lasPalmasView, emptyList(), { it.lat > 28.13 }) { listOf(visible, underTheList) }
        assertTrue(found.inView)
        assertEquals(listOf(visible), found.places)
    }

    @Test
    fun withNothingInViewTheNearestOnes() = runBlocking {
        val asked = mutableListOf<Bounds>()
        val far = sakura(28.10, -15.42)
        val wider = PlaceSearch.wider(lasPalmasView, listOf(4.0, Double.MAX_VALUE))
        val found = PlaceSearch.inViewOrNearest(lasPalmasView, wider, lasPalmasView::contains) { box ->
            asked += box
            if (box == lasPalmasView) emptyList() else listOf(far)
        }
        assertFalse(found.inView)
        assertEquals(listOf(far), found.places)
        // Lo que se ve y la zona cuatro veces mayor: la de 25 km ya no hace falta.
        assertEquals(2, asked.size)
        assertTrue(asked[1].contains(lasPalmasView))
        // Nada en ningún sitio: las tres zonas y la lista vacía.
        asked.clear()
        val none = PlaceSearch.inViewOrNearest(lasPalmasView, wider, lasPalmasView::contains) { box ->
            asked += box
            emptyList()
        }
        assertTrue(none.places.isEmpty())
        assertFalse(none.inView)
        assertEquals(3, asked.size)
    }

    @Test
    fun widerZonesGrowUpTo25KmAndAreNeverInsideTheView() {
        val small = Bounds.around(LatLon(28.14, -15.43), 300.0)
        val w = PlaceSearch.wider(small, listOf(4.0, Double.MAX_VALUE))
        assertEquals(2, w.size)
        assertEquals(1_200.0, w[0].halfHeightMeters, 1.0)
        assertEquals(25_000.0, w[1].halfHeightMeters, 1.0)
        // Por tipo de sitio, al menos 3 km alrededor (como antes).
        val byType = PlaceSearch.wider(small, listOf(4.0), minHalfMeters = 3_000.0).single()
        assertEquals(3_000.0, byType.halfHeightMeters, 1.0)
        assertEquals(3_000.0, byType.halfWidthMeters, 1.0)
        // Viendo la isla entera (más de 25 km), no hay nada más grande que mirar.
        val island = Bounds.around(LatLon(27.95, -15.6), 40_000.0)
        assertTrue(PlaceSearch.wider(island, listOf(4.0, Double.MAX_VALUE)).isEmpty())
    }

    @Test
    fun googleSearchesOnlyInsideWhatIsSeen() {
        val r = GooglePlaces.textRequestIn("  sakura ", lasPalmasView)
        assertEquals("sakura", r.textQuery)
        assertEquals(listOf(GooglePlace.Field.ID, GooglePlace.Field.LOCATION), r.placeFields)
        assertEquals(GooglePlaces.MAX_RESULTS, r.maxResultCount)
        val box = r.locationRestriction as RectangularBounds
        assertEquals(28.12, box.southwest.latitude, 1e-9)
        assertEquals(-15.45, box.southwest.longitude, 1e-9)
        assertEquals(28.155, box.northeast.latitude, 1e-9)
        assertEquals(-15.415, box.northeast.longitude, 1e-9)
        assertNull(r.locationBias)
        // Los más cercanos al centro de lo que se ve primero, como la lista de OpenStreetMap.
        assertEquals(SearchByTextRequest.RankPreference.DISTANCE, r.rankPreference)

        val fuel = GooglePlaces.categoryRequestIn(PlaceCategories.byId("fuel")!!, lasPalmasView)!!
        assertEquals("gasolineras", fuel.textQuery)
        assertEquals("gas_station", fuel.includedType)
        assertTrue(fuel.isStrictTypeFiltering)
        assertTrue(fuel.locationRestriction is RectangularBounds)
        assertEquals(listOf(GooglePlace.Field.ID, GooglePlace.Field.LOCATION), fuel.placeFields)
        assertEquals(SearchByTextRequest.RankPreference.DISTANCE, fuel.rankPreference)
        // Con varios tipos (cafeterías: cafe y coffee_shop), el principal, sin dejar fuera los demás.
        val cafe = GooglePlaces.categoryRequestIn(PlaceCategories.byId("cafe")!!, lasPalmasView)!!
        assertEquals("cafe", cafe.includedType)
        assertFalse(cafe.isStrictTypeFiltering)
        // Las playas siguen saliendo de OpenStreetMap.
        assertNull(GooglePlaces.categoryRequestIn(PlaceCategories.byId("beach")!!, lasPalmasView))
        for (category in PlaceCategories.all) {
            val request = GooglePlaces.categoryRequestIn(category, lasPalmasView) ?: continue
            assertTrue(category.id, request.textQuery.isNotBlank())
        }
    }

    // ------------------------------------------------------------ Zonas

    @Test
    fun photonTagsSayWhatKindOfZoneItIs() {
        assertEquals(Area.Kind.CITY, Areas.kindOf("place", "city", 'R', "city", 8))
        assertEquals(Area.Kind.PROVINCE, Areas.kindOf("place", "province", 'R', "county", 6))
        assertEquals(Area.Kind.ISLAND, Areas.kindOf("place", "island", 'R'))
        assertEquals(Area.Kind.ARCHIPELAGO, Areas.kindOf("place", "archipelago", 'R'))
        // Telde: la relación de un pueblo es su municipio; Maspalomas y Vecindario son solo un punto.
        assertEquals(Area.Kind.MUNICIPALITY, Areas.kindOf("place", "town", 'R', "city"))
        assertEquals(Area.Kind.LOCALITY, Areas.kindOf("place", "hamlet", 'N', "locality"))
        assertEquals(Area.Kind.DISTRICT, Areas.kindOf("place", "suburb", 'N', "district"))
        // Límites: Santa Lucía de Tirajana (municipio), Triana (distrito), Canarias (comunidad).
        assertEquals(Area.Kind.MUNICIPALITY, Areas.kindOf("boundary", "administrative", 'R', "city", 8))
        assertEquals(Area.Kind.DISTRICT, Areas.kindOf("boundary", "administrative", 'R', "district", 9))
        assertEquals(Area.Kind.REGION, Areas.kindOf("boundary", "administrative", 'R', "state", 4))
        // Un restaurante, una calle o un límite que es solo un punto no son zonas.
        assertNull(Areas.kindOf("amenity", "restaurant", 'N', "house"))
        assertNull(Areas.kindOf("highway", "residential", 'W', "street"))
        assertNull(Areas.kindOf("boundary", "administrative", 'N'))
    }

    @Test
    fun photonSaysWhichResultsAreZones() {
        val hits = PhotonGeocoder.parseHits(photonVecindario)
        assertEquals(2, hits.size)
        val vecindario = hits[0].area!!
        assertEquals(Area.Kind.DISTRICT, vecindario.kind)
        assertEquals('N', vecindario.osmType)
        assertEquals(11601916084L, vecindario.osmId)
        assertFalse(vecindario.hasOutline)
        assertNull(vecindario.bounds)
        assertEquals("Santa Lucía de Tirajana, Las Palmas", vecindario.context)
        assertEquals("Barrio · Santa Lucía de Tirajana, Las Palmas", hits[0].destination.address)
        // La gasolinera que se llama Vecindario es un sitio, no una zona.
        assertNull(hits[1].area)
        assertEquals("Avenida de Canarias 360, El Doctoral, Santa Lucía de Tirajana", hits[1].destination.address)
        // Al mantener pulsado el mapa, la dirección de siempre.
        assertEquals("Santa Lucía de Tirajana, Canarias, España", PhotonGeocoder.parseHits(photonVecindario, areaSubtitles = false)[0].destination.address)

        val lp = PhotonGeocoder.parseHits(photonLasPalmas)
        val city = lp[0].area!!
        assertEquals(Area.Kind.CITY, city.kind)
        assertTrue(city.hasOutline)
        assertEquals(Bounds(south = 28.0244326, west = -15.527249, north = 28.181426, east = -15.3948989), city.bounds)
        assertEquals("Ciudad · Las Palmas, Canarias", city.subtitle)
        assertEquals("Provincia · Canarias, España", lp[1].area!!.subtitle)
        // "Cómo llegar" lleva a su centro.
        val dest = city.toDestination()
        assertEquals(28.1288694, dest.lat, 1e-9)
        assertEquals("Las Palmas de Gran Canaria", dest.name)
    }

    @Test
    fun theZoneThatIsExactlyWhatWasTyped() {
        val lp = PhotonGeocoder.parseHits(photonLasPalmas).mapNotNull { it.area }
        val city = lp[0]
        val province = lp[1]
        // "las palmas" es la ciudad, aunque Photon dé antes la provincia; "provincia de las palmas", la provincia.
        assertEquals(city, Areas.pick("las palmas", lp))
        assertEquals(city, Areas.pick("las palmas", lp.reversed()))
        assertEquals(city, Areas.pick("Las Palmas de Gran Canaria", lp))
        assertEquals(province, Areas.pick("provincia de las palmas", lp))
        assertEquals(province, Areas.pick("Provincia de Las Palmas", lp.reversed()))
        // Media palabra, o algo que solo la contiene, no vale: se buscan sitios con ese nombre.
        assertNull(Areas.pick("las", lp))
        assertNull(Areas.pick("palmas", lp))
        assertNull(Areas.pick("sakura las palmas", lp))
        // Sin tildes ni mayúsculas.
        val vecindario = PhotonGeocoder.parseHits(photonVecindario).mapNotNull { it.area }
        assertEquals("Vecindario", Areas.pick("VECINDARIO", vecindario)?.name)
        val santaLucia = Area("Santa Lucía de Tirajana", Area.Kind.MUNICIPALITY, 27.91, -15.54, 'R', 345441)
        assertEquals(santaLucia, Areas.pick("santa lucia de tirajana", listOf(santaLucia)))
        val gc = Area("Gran Canaria", Area.Kind.ISLAND, 27.95, -15.6, 'R', 2214683)
        assertEquals(gc, Areas.pick("isla de gran canaria", listOf(gc)))
        // "Isla Cristina" es un pueblo que se llama así, no "la isla Cristina".
        val islaCristina = Area("Isla Cristina", Area.Kind.MUNICIPALITY, 37.2, -7.32, 'R', 7)
        assertEquals(islaCristina, Areas.pick("isla cristina", listOf(islaCristina), near = LatLon(37.25, -6.95)))
    }

    @Test
    fun farAwayZonesOnlyIfPhotonPutsThemFirstAndNoneIsNear() {
        val here = lasPalmasView.center
        // "Sakura" con sus restaurantes delante: no lleva a Japón.
        val japan = Area("Sakura", Area.Kind.CITY, 35.72, 140.22, 'R', 1)
        assertNull(Areas.pick("sakura", listOf(japan), near = here, best = null))
        // "Madrid", lo primero que da Photon: sí, aunque esté lejos.
        val madrid = Area("Madrid", Area.Kind.CITY, 40.4167, -3.7033, 'R', 5326784)
        assertEquals(madrid, Areas.pick("madrid", listOf(madrid), near = here, best = madrid))
        // "Puerto Rico" es el de Mogán aunque Photon dé antes el país.
        val country = Area("Puerto Rico", Area.Kind.COUNTRY, 18.22, -66.43, 'R', 4422604)
        val mogan = Area("Puerto Rico", Area.Kind.LOCALITY, 27.788, -15.712, 'N', 2)
        assertEquals(mogan, Areas.pick("puerto rico", listOf(country, mogan), near = here, best = country))
        // A menos de 300 km de lo que se ve, aunque no sea Canarias: Getafe mirando Madrid.
        val getafe = Area("Getafe", Area.Kind.MUNICIPALITY, 40.305, -3.732, 'R', 3)
        assertEquals(getafe, Areas.pick("getafe", listOf(getafe), near = LatLon(40.42, -3.70)))
        assertNull(Areas.pick("getafe", listOf(getafe), near = here))
    }

    @Test
    fun theOutlineWinsOverThePointOfTheSameZone() {
        // Triana (Las Palmas) sale como punto y como distrito con límite; la de Sevilla está lejos.
        val point = Area("Triana", Area.Kind.DISTRICT, 28.1023, -15.4155, 'N', 446995652)
        val sevilla = Area("Triana", Area.Kind.DISTRICT, 37.383, -6.003, 'R', 9)
        val district = Area("Triana", Area.Kind.DISTRICT, 28.1035, -15.417, 'R', 16904602)
        assertEquals(district, Areas.pick("triana", listOf(point, sevilla, district), near = lasPalmasView.center))
    }

    @Test
    fun prefixedNamesAreAlsoAskedWithoutThePrefix() {
        assertEquals(listOf("Telde"), Areas.queries(" Telde "))
        assertEquals(listOf("Provincia de Las Palmas", "Las Palmas"), Areas.queries("Provincia de Las Palmas"))
        assertEquals(listOf("isla de gran canaria", "gran canaria"), Areas.queries("isla de gran canaria"))
        assertEquals(listOf("Municipio de Agüimes", "Agüimes"), Areas.queries("Municipio de Agüimes"))
        assertEquals(listOf("provincia"), Areas.queries("provincia"))
        assertEquals("santa lucia de tirajana", Areas.normalize("  Santa Lucía de  Tirajana "))
        assertEquals("aguimes", Areas.normalize("Agüimes"))
    }

    @Test
    fun theOutlineComesFromNominatimAsGeoJson() {
        val telde = """
            [{"osm_type":"relation","osm_id":345437,"lat":"27.9984538","lon":"-15.4166761","class":"boundary","type":"administrative",
              "boundingbox":["27.9283414","28.0388375","-15.5319489","-15.3582810"],
              "geojson":{"type":"MultiPolygon","coordinates":[[[[-15.53,27.99],[-15.40,27.93],[-15.36,28.03],[-15.53,27.99]]]]}}]
        """.trimIndent()
        val outline = NominatimClient.parseOutline(telde)!!
        assertEquals(Bounds(south = 27.9283414, west = -15.5319489, north = 28.0388375, east = -15.358281), outline.bounds)
        assertEquals("MultiPolygon", JSONObject(outline.geometry).getString("type"))
        // Un nodo (Vecindario) no tiene contorno; una respuesta vacía o rota, tampoco.
        val node = """[{"osm_type":"node","boundingbox":["27.8","27.9","-15.5","-15.4"],"geojson":{"type":"Point","coordinates":[-15.44,27.85]}}]"""
        assertNull(NominatimClient.parseOutline(node))
        assertNull(NominatimClient.parseOutline("[]"))
        assertNull(NominatimClient.parseOutline("no es json"))
    }

    @Test
    fun theMapGetsTheOutlineAndThePin() {
        val telde = Area("Telde", Area.Kind.MUNICIPALITY, 27.998, -15.417, 'R', 345437)
        val outline = Outline(
            """{"type":"Polygon","coordinates":[[[-15.5,27.9],[-15.3,27.9],[-15.3,28.0],[-15.5,27.9]]]}""",
            Bounds(27.9, -15.5, 28.0, -15.3),
        )
        val features = JSONObject(AreaLayer.geoJson(telde, outline)).getJSONArray("features")
        assertEquals(2, features.length())
        assertEquals("outline", features.getJSONObject(0).getJSONObject("properties").getString("part"))
        assertEquals("Polygon", features.getJSONObject(0).getJSONObject("geometry").getString("type"))
        assertEquals("pin", features.getJSONObject(1).getJSONObject("properties").getString("part"))
        val pin = features.getJSONObject(1).getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(-15.417, pin.getDouble(0), 1e-9)
        assertEquals(27.998, pin.getDouble(1), 1e-9)
        // Solo un punto (como Vecindario): solo la chincheta. Sin zona: nada.
        assertEquals(1, JSONObject(AreaLayer.geoJson(telde.copy(osmType = 'N'), null)).getJSONArray("features").length())
        assertEquals(0, JSONObject(AreaLayer.geoJson(null, null)).getJSONArray("features").length())
        // La chincheta se dibuja del color del estilo, de 28 × 38 dp.
        val app = ApplicationProvider.getApplicationContext<Application>()
        val bmp = AreaLayer.pin(app, Color.MAGENTA)
        val d = app.resources.displayMetrics.density
        assertEquals(Math.round(28 * d), bmp.width)
        assertEquals(Math.round(38 * d), bmp.height)
    }
}
