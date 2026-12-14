package com.neonnav.net

import com.neonnav.model.Bounds
import com.neonnav.places.Outline
import com.neonnav.places.Place
import com.neonnav.places.PlaceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Sitios de OpenStreetMap con Nominatim: buscar por tipo dentro de una zona ("restaurant" en
 * esta caja) y pedir los datos de un sitio concreto (horario, teléfono, web, dirección).
 *
 * Normas de uso de Nominatim: como mucho una petición por segundo, nada de buscar mientras se
 * escribe y una app que se identifique (lo hace [Http]). Por eso todo pasa por [request], que
 * espera su turno, y solo se llama al tocar un tipo de sitio, al buscar o al abrir una ficha.
 */
object NominatimClient {
    private const val BASE = "https://nominatim.openstreetmap.org"
    private const val MIN_INTERVAL_MS = 1100L

    private val gate = Mutex()
    private var lastRequestMs = 0L

    /** Un resultado: el sitio y su tipo en OpenStreetMap (category=type, como amenity=restaurant). */
    data class Result(val place: Place, val category: String, val type: String)

    /** Sitios de un tipo ([phrase] en inglés: "restaurant", "fuel"…) dentro de la caja dada. */
    suspend fun search(phrase: String, west: Double, south: Double, east: Double, north: Double, limit: Int = 40): List<Result> {
        val box = String.format(Locale.ROOT, "%.5f,%.5f,%.5f,%.5f", west, north, east, south)
        val q = URLEncoder.encode(phrase, "UTF-8")
        return parse(request("$BASE/search?q=$q&format=jsonv2&viewbox=$box&bounded=1&limit=$limit&extratags=1&addressdetails=1"))
    }

    /** Los datos de un sitio ([type] 'N', 'W' o 'R' y su id de OpenStreetMap). */
    suspend fun lookup(type: Char, id: Long): Result? =
        parse(request("$BASE/lookup?osm_ids=$type$id&format=jsonv2&extratags=1&addressdetails=1")).firstOrNull()

    /**
     * El contorno de una zona (una vía o relación: un municipio, una isla, una provincia…),
     * simplificado a unos 50 m para que pese poco. null si no es un área.
     */
    suspend fun outline(type: Char, id: Long): Outline? =
        parseOutline(request("$BASE/lookup?osm_ids=$type$id&format=json&polygon_geojson=1&polygon_threshold=0.0005"))

    /** La geometría (Polygon o MultiPolygon) y la caja ("boundingbox": sur, norte, oeste, este) del primer resultado. */
    fun parseOutline(json: String): Outline? {
        val o = runCatching { JSONArray(json).optJSONObject(0) }.getOrNull() ?: return null
        val g = o.optJSONObject("geojson") ?: return null
        if (g.optString("type") != "Polygon" && g.optString("type") != "MultiPolygon") return null
        val bb = o.optJSONArray("boundingbox") ?: return null
        if (bb.length() < 4) return null
        val v = (0 until 4).map { bb.optString(it).toDoubleOrNull() ?: return null }
        return Outline(g.toString(), Bounds(south = v[0], west = v[2], north = v[1], east = v[3]))
    }

    private suspend fun request(url: String): String = gate.withLock {
        val wait = lastRequestMs + MIN_INTERVAL_MS - nowMs()
        if (wait > 0) delay(wait)
        try {
            withContext(Dispatchers.IO) { Http.get(url) }
        } finally {
            lastRequestMs = nowMs()
        }
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000

    fun parse(json: String): List<Result> {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Result>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lat = o.optString("lat").toDoubleOrNull() ?: continue
            val lon = o.optString("lon").toDoubleOrNull() ?: continue
            val category = o.optString("category").ifBlank { o.optString("class") }
            val type = o.optString("type")
            val tags = LinkedHashMap<String, String>()
            o.optJSONObject("extratags")?.let { extra -> extra.keys().forEach { k -> tags[k] = extra.optString(k) } }
            if (category.isNotEmpty() && type.isNotEmpty()) tags.putIfAbsent(category, type)
            val osmType = when (o.optString("osm_type")) {
                "node" -> 'N'
                "way" -> 'W'
                "relation" -> 'R'
                else -> null
            }
            val osmId = o.optLong("osm_id", -1L).takeIf { it > 0 }
            val kind = PlaceKind.fromTags(tags)
            val name = o.optString("name").ifBlank { tags["brand"].orEmpty() }.ifBlank { kind.label }
            out += Result(
                Place(name, lat, lon, kind, osmType, osmId, tags, formatAddress(o.optJSONObject("address")), detailed = true),
                category,
                type,
            )
        }
        return out
    }

    /** "Calle Deán Pedro Jiménez, 6, Telde". */
    fun formatAddress(a: JSONObject?): String {
        if (a == null) return ""
        val road = listOf("road", "pedestrian", "footway", "square").map { a.optString(it) }.firstOrNull { it.isNotBlank() }.orEmpty()
        val number = a.optString("house_number")
        val street = listOf(road, number).filter { it.isNotBlank() }.joinToString(", ")
        val town = listOf("city", "town", "village", "hamlet", "suburb").map { a.optString(it) }.firstOrNull { it.isNotBlank() }
        return listOfNotNull(street.ifBlank { null }, town).joinToString(", ")
    }
}
