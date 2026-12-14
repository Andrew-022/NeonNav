package com.neonnav.net

import com.neonnav.model.Bounds
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.places.Area
import com.neonnav.places.Areas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Búsqueda de lugares con Photon (komoot), basado en OpenStreetMap.
 * Gratis y sin clave; pensado para uso razonable (no abusar).
 */
object PhotonGeocoder {
    private const val BASE = "https://photon.komoot.io"
    private const val CACHE_MS = 2 * 60 * 1000L

    /** Un resultado: el destino de siempre y, si es una zona (ciudad, municipio, barrio, isla…), la zona. */
    data class Hit(val destination: Destination, val area: Area?)

    // Las últimas búsquedas: al pulsar Buscar se reutilizan las sugerencias que ya se pidieron al escribir.
    private val recent = object : LinkedHashMap<String, Pair<Long, List<Hit>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<Hit>>>?) = size > 10
    }

    suspend fun search(query: String, near: LatLon?, limit: Int = 8): List<Destination> =
        searchHits(query, near, limit).map { it.destination }

    /** Como [search], con las zonas marcadas. Los resultados salen antes cuanto más cerca de [near]. */
    suspend fun searchHits(query: String, near: LatLon?, limit: Int = 8): List<Hit> {
        val key = String.format(
            java.util.Locale.ROOT, "%s|%d|%.2f,%.2f", Areas.normalize(query), limit, near?.lat ?: 0.0, near?.lon ?: 0.0,
        )
        synchronized(recent) { recent[key] }?.let { (at, hits) -> if (now() - at < CACHE_MS) return hits }
        val hits = withContext(Dispatchers.IO) {
            val q = URLEncoder.encode(query.trim(), "UTF-8")
            val bias = if (near != null) "&lat=${near.lat}&lon=${near.lon}" else ""
            parseHits(Http.get("$BASE/api/?q=$q&limit=$limit$bias"))
        }
        synchronized(recent) { recent[key] = now() to hits }
        return hits
    }

    private fun now(): Long = System.nanoTime() / 1_000_000

    suspend fun reverse(p: LatLon): Destination? = withContext(Dispatchers.IO) {
        parseHits(Http.get("$BASE/reverse?lat=${p.lat}&lon=${p.lon}&limit=1"), areaSubtitles = false).firstOrNull()?.destination
    }

    /** Los resultados de Photon. Con [areaSubtitles], la dirección de una zona dice qué es ("Municipio · Las Palmas, Canarias"). */
    fun parseHits(json: String, areaSubtitles: Boolean = true): List<Hit> {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        val out = ArrayList<Hit>(features.length())
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            val p = f.optJSONObject("properties") ?: continue
            val street = p.optString("street")
            val house = p.optString("housenumber")
            val streetLine = listOf(street, house).filter { it.isNotBlank() }.joinToString(" ")
            val city = p.optString("city").ifBlank { p.optString("locality").ifBlank { p.optString("county") } }
            val name = p.optString("name").ifBlank { streetLine.ifBlank { city } }.ifBlank { "Sin nombre" }
            val parts = LinkedHashSet<String>()
            if (streetLine.isNotBlank() && streetLine != name) parts += streetLine
            listOf(p.optString("district"), city, p.optString("state"), p.optString("country"))
                .filter { it.isNotBlank() && it != name }
                .forEach { parts += it }
            val lat = coords.getDouble(1)
            val lon = coords.getDouble(0)
            val area = areaOf(p, name, lat, lon)
            val address = area?.subtitle?.takeIf { areaSubtitles } ?: parts.take(3).joinToString(", ")
            out += Hit(Destination(name, address, lat, lon), area)
        }
        return out
    }

    /** La zona, si el resultado lo es (ver [Areas.kindOf]); su caja viene en "extent" (oeste, norte, este, sur). */
    private fun areaOf(p: JSONObject, name: String, lat: Double, lon: Double): Area? {
        val osmType = p.optString("osm_type").firstOrNull() ?: return null
        val osmId = p.optLong("osm_id", -1L).takeIf { it > 0 } ?: return null
        val adminLevel = p.optJSONObject("extra")?.optString("admin_level")?.toIntOrNull()
        val kind = Areas.kindOf(p.optString("osm_key"), p.optString("osm_value"), osmType, p.optString("type"), adminLevel)
            ?: return null
        val bounds = p.optJSONArray("extent")?.takeIf { it.length() == 4 }?.let { e ->
            Bounds(south = e.optDouble(3), west = e.optDouble(0), north = e.optDouble(1), east = e.optDouble(2))
                .takeIf { !it.south.isNaN() && !it.west.isNaN() && !it.north.isNaN() && !it.east.isNaN() }
        }
        // Dónde está: su municipio (si es un barrio o un pueblo), la provincia y la comunidad.
        val context = listOf("city", "county", "state", "country").map { p.optString(it) }
            .filter { it.isNotBlank() && it != name }
            .distinct()
            .take(2)
            .joinToString(", ")
        return Area(name, kind, lat, lon, osmType, osmId, context, bounds)
    }
}
