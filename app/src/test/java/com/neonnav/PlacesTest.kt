package com.neonnav

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.neonnav.map.MapThemes
import com.neonnav.net.NominatimClient
import com.neonnav.places.OpeningHours
import com.neonnav.places.Place
import com.neonnav.places.PlaceCategories
import com.neonnav.places.PlaceKind
import com.neonnav.places.PlaceSearch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking
import java.time.LocalDateTime

/** Búsqueda de sitios: qué se entiende al escribir, horarios, respuestas de Nominatim y teselas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlacesTest {

    // 7 de diciembre de 2026 es lunes.
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)

    @Test
    fun writtenCategoriesAreUnderstood() {
        assertEquals("food", PlaceCategories.exact("comida")?.id)
        assertEquals("food", PlaceCategories.exact("¿Dónde comer?")?.id)
        assertEquals("fast_food", PlaceCategories.exact("Comida rápida")?.id)
        assertEquals("fuel", PlaceCategories.exact("gasolineras cerca")?.id)
        assertEquals("pharmacy", PlaceCategories.exact("una farmacia")?.id)
        assertEquals("pharmacy", PlaceCategories.exact("FARMACIAS")?.id)
        assertEquals("parking", PlaceCategories.exact("aparcamiento cerca de aquí")?.id)
        // Un nombre no es una categoría: no se busca por tipo sin preguntar…
        assertNull(PlaceCategories.exact("Pizza Hut"))
        assertNull(PlaceCategories.exact("cerca"))
        assertNull(PlaceCategories.exact(""))
        // …pero se propone arriba de los resultados.
        assertEquals("fast_food", PlaceCategories.mentioned("pizza hut")?.id)
        assertEquals("pharmacy", PlaceCategories.mentioned("Farmacia La Garita")?.id)
        assertNull(PlaceCategories.mentioned("Calle Mayor, Telde"))
        assertNull(PlaceCategories.mentioned("San Juan"))
    }

    @Test
    fun categoriesAreConsistent() {
        val all = PlaceCategories.all
        assertEquals(all.size, all.map { it.id }.toSet().size)
        val keywords = all.flatMap { it.keywords }
        assertEquals("palabras repetidas en dos categorías", keywords.size, keywords.toSet().size)
        for (c in all) {
            assertTrue(c.id, c.phrases.isNotEmpty() && c.tags.isNotEmpty())
            for (k in c.keywords) assertEquals("${c.id}: $k", PlaceCategories.normalize(k), k)
        }
        assertTrue(PlaceCategories.quick.isNotEmpty())
        assertTrue(PlaceCategories.byId("health")!!.accepts("healthcare", "dentist"))
        assertTrue(PlaceCategories.byId("food")!!.accepts("amenity", "restaurant"))
        assertTrue(!PlaceCategories.byId("cafe")!!.accepts("amenity", "restaurant"))
    }

    @Test
    fun openingHoursSayIfItIsOpen() {
        val spec = "Mo-Fr 09:00-14:00,17:00-20:00; Sa 10:00-14:00; Su off"
        val week = OpeningHours.parse(spec)!!
        assertEquals(listOf(540 until 840, 1020 until 1200), week[0])
        assertEquals(listOf(600 until 840), week[5])
        assertEquals(emptyList<IntRange>(), week[6])

        assertEquals(OpeningHours.Status.Open("14:00"), OpeningHours.status(spec, at(7, 10)))
        assertEquals(OpeningHours.Status.Closed("a las 17:00"), OpeningHours.status(spec, at(7, 14)))
        assertEquals(OpeningHours.Status.Closed("mañana a las 09:00"), OpeningHours.status(spec, at(7, 21)))
        assertEquals(OpeningHours.Status.Closed("el lunes a las 09:00"), OpeningHours.status(spec, at(12, 15)))

        // Pasada la medianoche sigue abierto por el tramo de la noche anterior.
        assertEquals(OpeningHours.Status.Open("02:00"), OpeningHours.status("Mo-Su 20:00-02:00", at(8, 1)))
        assertEquals(OpeningHours.Status.Open(null), OpeningHours.status("24/7", at(9, 4)))
        // Rangos que dan la vuelta a la semana, listas de días y festivos (que se ignoran).
        assertEquals(OpeningHours.Status.Open("12:00"), OpeningHours.status("Fr-Mo 10:00-12:00", at(13, 11)))
        assertEquals(OpeningHours.Status.Closed("mañana a las 10:00"), OpeningHours.status("Mo,We,Fr 10:00-12:00", at(8, 11)))
        assertEquals(OpeningHours.Status.Open("14:00"), OpeningHours.status("Mo-Fr 09:00-14:00; PH off", at(7, 9)))
        // Lo que no se entiende no se adivina.
        assertNull(OpeningHours.status("sunrise-sunset", at(7, 12)))
        assertNull(OpeningHours.status("Jan-Mar Mo-Fr 09:00-14:00", at(7, 12)))
        assertNull(OpeningHours.status("", at(7, 12)))

        assertEquals("lun-vie 09:00-21:00 · sáb 09:00-14:00", OpeningHours.pretty("Mo-Fr 09:00-21:00; Sa 09:00-14:00"))
        assertEquals("dom cerrado", OpeningHours.pretty("Su off"))
        assertEquals("Abierto 24 horas", OpeningHours.pretty("24/7"))
    }

    @Test
    fun nominatimAnswersBecomePlaces() {
        val json = JSONArray()
            .put(
                JSONObject()
                    .put("osm_type", "node").put("osm_id", 123).put("lat", "27.99").put("lon", "-15.41")
                    .put("category", "amenity").put("type", "restaurant").put("name", "Casa Ejemplo")
                    .put("address", JSONObject().put("road", "Calle Cervantes").put("house_number", "1").put("town", "Telde"))
                    .put(
                        "extratags",
                        JSONObject().put("cuisine", "canarian;tapas").put("opening_hours", "Mo-Sa 13:00-16:00")
                            .put("phone", "+34 600 000 000; +34 600 000 001").put("website", "example.com"),
                    ),
            )
            .put(
                JSONObject()
                    .put("osm_type", "way").put("osm_id", 456).put("lat", "28.0").put("lon", "-15.4")
                    .put("category", "amenity").put("type", "fuel").put("name", "")
                    .put("address", JSONObject().put("city", "Telde")).put("extratags", JSONObject().put("brand", "Marca")),
            )
            .put(JSONObject().put("osm_type", "node").put("osm_id", 789).put("lat", "x").put("lon", "-15.4"))
        val results = NominatimClient.parse(json.toString())
        assertEquals(2, results.size)

        val food = results[0].place
        assertEquals("N123", food.key)
        assertEquals(PlaceKind.RESTAURANT, food.kind)
        assertEquals("Restaurante · canaria, tapas", food.subtitle)
        assertEquals("+34 600 000 000", food.phone)
        assertEquals("https://example.com", food.website)
        assertEquals("Mo-Sa 13:00-16:00", food.openingHours)
        assertEquals("Calle Cervantes, 1, Telde", food.address)
        assertEquals("amenity" to "restaurant", results[0].category to results[0].type)

        val fuel = results[1].place
        assertEquals("Marca", fuel.name)
        assertEquals(PlaceKind.FUEL, fuel.kind)
        assertEquals('W', fuel.osmType)
        assertEquals("Telde", fuel.address)

        assertTrue(NominatimClient.parse("no es json").isEmpty())
    }

    @Test
    fun tilePlacesKeepTheirOpenStreetMapId() {
        // Id de la tesela = id de OpenStreetMap × 10 + tipo (1 nodo, 2 vía, 3 relación).
        val node = Place.fromTile(90107376371L, "Hospital", "hospital", null, 28.0, -15.4)
        assertEquals("N9010737637", node.key)
        assertEquals("W42", Place.fromTile(422L, "Playa", "beach", null, 28.0, -15.4).key)
        assertNull(Place.fromTile(null, "Sin id", "cafe", null, 28.0, -15.4).osmId)
        assertEquals(PlaceKind.CAFE, Place.fromTile(null, "Sin id", "cafe", null, 28.0, -15.4).kind)

        val url = Place("Casa Ejemplo", 28.0, -15.4, PlaceKind.RESTAURANT, address = "Calle Cervantes, 1, Telde").googleMapsUrl()
        assertTrue(url, url.startsWith("https://www.google.com/maps/search/?api=1&query=Casa+Ejemplo%2C+Calle+Cervantes"))
    }

    @Test
    fun theMapShowsAnIconForEveryTileClassItKnows() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        for (theme in MapThemes.all(app)) {
            val layers = JSONObject(MapThemes.styleJson(app, theme)).getJSONArray("layers")
            val poi = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == "poi-places" }
            // ["all", ["has","name"], ["match", ["get","class"], [clases…], true, false]]
            val match = poi.getJSONArray("filter").getJSONArray(2)
            val classes = match.getJSONArray(2).let { a -> (0 until a.length()).map { a.getString(it) } }
            assertEquals(theme.id, PlaceKind.TILE_CLASSES.toList(), classes)
        }
    }

    @Test
    fun newPlaceTypesFromOpenStreetMap() {
        fun kind(vararg tags: Pair<String, String>) = PlaceKind.fromTags(mapOf(*tags))
        assertEquals(PlaceKind.SHOES, kind("shop" to "shoes"))
        assertEquals(PlaceKind.CLOTHES, kind("shop" to "clothes"))
        assertEquals(PlaceKind.ELECTRONICS, kind("shop" to "mobile_phone"))
        assertEquals(PlaceKind.ELECTRONICS, kind("shop" to "music"))
        assertEquals(PlaceKind.TATTOO, kind("shop" to "tattoo"))
        assertEquals(PlaceKind.PERFUME, kind("shop" to "perfumery"))
        assertEquals(PlaceKind.LIQUOR, kind("shop" to "wine"))
        assertEquals(PlaceKind.HAIRDRESSER, kind("shop" to "beauty"))
        assertEquals(PlaceKind.PORT, kind("leisure" to "marina"))
        assertEquals(PlaceKind.PORT, kind("amenity" to "ferry_terminal"))
        assertEquals(PlaceKind.GOLF, kind("leisure" to "golf_course"))
        assertEquals(PlaceKind.GOLF, kind("leisure" to "miniature_golf"))
        assertEquals(PlaceKind.TENNIS, kind("leisure" to "sports_centre", "sport" to "tennis;padel"))
        assertEquals(PlaceKind.TENNIS, kind("leisure" to "pitch", "sport" to "padel"))
        assertEquals(PlaceKind.GYM, kind("leisure" to "sports_centre", "sport" to "multi"))
        assertEquals(PlaceKind.OTHER, kind("leisure" to "pitch", "sport" to "soccer"))
        assertEquals(PlaceKind.BILLIARDS, kind("amenity" to "bar", "sport" to "billiards"))
        assertEquals(PlaceKind.BAR, kind("amenity" to "bar"))
        assertEquals(PlaceKind.AIRPORT, kind("aeroway" to "aerodrome"))

        assertEquals(PlaceKind.SHOES, PlaceKind.fromTileClass("shop", "shoes"))
        assertEquals(PlaceKind.ELECTRONICS, PlaceKind.fromTileClass("shop", "computer"))
        assertEquals(PlaceKind.ELECTRONICS, PlaceKind.fromTileClass("music", "musical_instrument"))
        assertEquals(PlaceKind.PERFUME, PlaceKind.fromTileClass("shop", "cosmetics"))
        assertEquals(PlaceKind.LIQUOR, PlaceKind.fromTileClass("alcohol_shop", "wine"))
        assertEquals(PlaceKind.PORT, PlaceKind.fromTileClass("harbor", "marina"))
        assertEquals(PlaceKind.PORT, PlaceKind.fromTileClass("ferry_terminal", "ferry_terminal"))
        assertEquals(PlaceKind.GOLF, PlaceKind.fromTileClass("golf", "miniature_golf"))
        assertEquals(PlaceKind.TENNIS, PlaceKind.fromTileClass("pitch", "tennis"))
        assertEquals(PlaceKind.OTHER, PlaceKind.fromTileClass("pitch", "soccer"))
        assertEquals(PlaceKind.SHOP, PlaceKind.fromTileClass("shop", "sports"))

        // El aeropuerto viene de otra capa: su id también es el de OpenStreetMap (relación).
        val airport = Place.fromTile(168369303L, "Aeropuerto de Gran Canaria", PlaceKind.AIRPORT, 27.93, -15.39)
        assertEquals("R16836930", airport.key)
        assertEquals(PlaceKind.AIRPORT, airport.kind)
    }

    /**
     * La capa de sitios del mapa elige el icono con una expresión de MapLibre; la ficha, con
     * PlaceKind.fromTileClass. Esta prueba evalúa la expresión (con lo poco que usa: match, get,
     * concat, ==, !=, has, all, any) para que el icono del mapa y el de la ficha coincidan siempre.
     */
    @Test
    fun theMapIconIsTheSameAsTheCardIcon() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val layers = JSONObject(MapThemes.styleJson(app, MapThemes.all(app).first())).getJSONArray("layers")
        val poi = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == "poi-places" }
        val filter = poi.get("filter")
        val icon = poi.getJSONObject("layout").get("icon-image")

        val subclasses = listOf(
            null, "shoes", "electronics", "computer", "mobile_phone", "hifi", "video_games", "music", "musical_instrument",
            "tattoo", "perfumery", "perfume", "cosmetics", "beauty", "supermarket", "convenience", "sports", "mall",
            "tennis", "padel", "squash", "racquet", "soccer", "miniature_golf", "golf_course", "marina", "wine",
        )
        var shown = 0
        for (cls in PlaceKind.TILE_CLASSES + listOf("bus_stop", "fuel")) {
            for (sub in subclasses) {
                val props = mapOf("class" to cls, "subclass" to sub, "name" to "Sitio")
                if (eval(filter, props) != true) {
                    // Solo se esconden las clases que no están en la lista y las canchas que no son de raqueta.
                    assertTrue("$cls/$sub", cls !in PlaceKind.TILE_CLASSES || (cls == "pitch" && sub !in PlaceKind.TILE_PITCHES))
                    continue
                }
                shown++
                val image = eval(icon, props) as String
                val kind = when {
                    image.startsWith("place-") -> PlaceKind.valueOf(image.removePrefix("place-").uppercase())
                    image.startsWith("poi-") -> {
                        val c = image.removePrefix("poi-")
                        assertTrue("no hay icono $image", c in PlaceKind.TILE_CLASSES)
                        PlaceKind.fromTileClass(c, null)
                    }
                    else -> error(image)
                }
                assertEquals("$cls/$sub", PlaceKind.fromTileClass(cls, sub), kind)
            }
        }
        assertTrue(shown > 100)
        // Sin nombre no se pinta.
        assertEquals(false, eval(filter, mapOf("class" to "shop", "subclass" to "shoes")))

        // Los aeropuertos, en su capa: solo los de pasajeros (no la base militar).
        for (theme in MapThemes.all(app)) {
            val all = JSONObject(MapThemes.styleJson(app, theme)).getJSONArray("layers")
            val airports = (0 until all.length()).map { all.getJSONObject(it) }.first { it.getString("id") == "poi-airports" }
            assertEquals("aerodrome_label", airports.getString("source-layer"))
            assertEquals("place-airport", airports.getJSONObject("layout").getString("icon-image"))
            val f = airports.get("filter")
            assertEquals(true, eval(f, mapOf("class" to "international", "name" to "Aeropuerto de Gran Canaria")))
            assertEquals(false, eval(f, mapOf("class" to "military", "name" to "Base Aérea")))
        }
    }

    /** Evalúa lo poco de las expresiones de MapLibre que usa la capa de sitios. */
    @Test
    fun searchingByNameLooksFurtherOnlyWhenThereAreFewNearby() = runBlocking {
        fun spars(n: Int) = List(n) { i -> Place("Spar", 28.10 + i * 0.001, -15.43, PlaceKind.SUPERMARKET) }
        val asked = mutableListOf<Double>()
        // 2 a 1,5 km: mira 6 km, donde hay 7, y se queda con esos.
        val found = PlaceSearch.widening(1500.0) { r -> asked += r; if (r < 5000) spars(2) else spars(7) }
        assertEquals(listOf(1500.0, 6000.0), asked)
        assertEquals(7, found.size)
        // 5 o más a la primera: no amplía.
        asked.clear()
        PlaceSearch.widening(1500.0) { r -> asked += r; spars(5) }
        assertEquals(listOf(1500.0), asked)
        // Nada en ningún sitio: tres zonas como mucho, la última de 25 km, y la lista vacía.
        asked.clear()
        assertTrue(PlaceSearch.widening(1500.0) { r -> asked += r; emptyList() }.isEmpty())
        assertEquals(listOf(1500.0, 6000.0, 25_000.0), asked)
        // Con el mapa muy alejado no repite los 25 km.
        asked.clear()
        PlaceSearch.widening(10_000.0) { r -> asked += r; emptyList() }
        assertEquals(listOf(10_000.0, 25_000.0), asked)
    }

    private fun eval(e: Any?, props: Map<String, String?>): Any? {
        if (e !is JSONArray) return e
        val op = e.getString(0)
        val args = (1 until e.length()).map { e.get(it) }
        return when (op) {
            "get" -> props[args[0] as String]
            "has" -> props[args[0] as String] != null
            "==" -> eval(args[0], props) == eval(args[1], props)
            "!=" -> eval(args[0], props) != eval(args[1], props)
            "all" -> args.all { eval(it, props) == true }
            "any" -> args.any { eval(it, props) == true }
            "concat" -> args.joinToString("") { eval(it, props).toString() }
            "match" -> {
                val input = eval(args[0], props)
                var i = 1
                while (i + 1 < args.size) {
                    val label = args[i]
                    val labels = if (label is JSONArray) (0 until label.length()).map { label.get(it) } else listOf(label)
                    if (input in labels) return eval(args[i + 1], props)
                    i += 2
                }
                eval(args.last(), props)
            }
            else -> error("expresión sin probar: $op")
        }
    }
}
