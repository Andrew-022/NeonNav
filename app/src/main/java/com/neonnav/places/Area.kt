package com.neonnav.places

import com.neonnav.geo.Geo
import com.neonnav.model.Bounds
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.net.NominatimClient
import java.text.Normalizer
import java.util.Locale

/**
 * Una zona con nombre: ciudad, municipio, pueblo, barrio, isla, provincia… (de OpenStreetMap, vía
 * Photon). Con [osmType] 'W' o 'R' tiene contorno, que se pide a Nominatim ([Areas.outline]); los
 * nodos ('N', como Vecindario o Maspalomas) son solo un punto. [bounds]: lo que ocupa, si se sabe.
 */
data class Area(
    val name: String,
    val kind: Kind,
    val lat: Double,
    val lon: Double,
    val osmType: Char,
    val osmId: Long,
    /** Dónde está: "Santa Lucía de Tirajana, Las Palmas". */
    val context: String = "",
    val bounds: Bounds? = null,
) {
    /** Qué es, cómo se llama en la ficha y a qué zoom se ve entera si solo es un punto. */
    enum class Kind(val label: String, val zoom: Double) {
        COUNTRY("País", 5.0),
        REGION("Comunidad autónoma", 6.5),
        ARCHIPELAGO("Archipiélago", 6.5),
        PROVINCE("Provincia", 7.5),
        ISLAND("Isla", 9.0),
        CITY("Ciudad", 11.5),
        MUNICIPALITY("Municipio", 11.5),
        LOCALITY("Localidad", 13.0),
        DISTRICT("Barrio", 13.5),
    }

    val latLon: LatLon get() = LatLon(lat, lon)
    val key: String get() = "$osmType$osmId"
    val hasOutline: Boolean get() = osmType == 'W' || osmType == 'R'

    /** "Municipio · Las Palmas, Canarias". */
    val subtitle: String get() = listOf(kind.label, context).filter { it.isNotBlank() }.joinToString(" · ")

    /** Para "Cómo llegar": a su centro. */
    fun toDestination(): Destination = Destination(name, subtitle, lat, lon)
}

/** El contorno de una zona: su geometría en GeoJSON (Polygon o MultiPolygon) y su caja. */
data class Outline(val geometry: String, val bounds: Bounds)

object Areas {

    /** Las islas Canarias, con margen: al pulsar Buscar se va directo a sus zonas (ver [pick]). */
    private val CANARIES = Bounds(27.4, -18.4, 29.6, -13.2)

    /** Las zonas grandes: con el mismo nombre que una ciudad, va antes la ciudad (ver [pick]). */
    private val BIG = setOf(Area.Kind.PROVINCE, Area.Kind.REGION, Area.Kind.ARCHIPELAGO, Area.Kind.COUNTRY)

    /** Hasta dónde se va directo a una zona de fuera de Canarias, desde lo que se ve. */
    private const val MAX_AWAY_M = 300_000.0

    fun inCanaries(p: LatLon): Boolean = CANARIES.contains(p)

    /**
     * Qué tipo de zona es, según las etiquetas que da Photon ([osmKey]=[osmValue], su "type" y su
     * admin_level), o null si no es una zona (un restaurante, una calle…).
     */
    fun kindOf(osmKey: String, osmValue: String, osmType: Char, photonType: String = "", adminLevel: Int? = null): Area.Kind? {
        val shape = osmType == 'R' || osmType == 'W'
        return when {
            osmKey == "place" -> when (osmValue) {
                "country" -> Area.Kind.COUNTRY
                "state", "region" -> Area.Kind.REGION
                "archipelago" -> Area.Kind.ARCHIPELAGO
                "province", "county" -> Area.Kind.PROVINCE
                "island", "islet" -> Area.Kind.ISLAND
                "city" -> Area.Kind.CITY
                "municipality" -> Area.Kind.MUNICIPALITY
                // Las relaciones de un pueblo (Telde, Agüimes…) son el límite de su municipio.
                "town", "village", "hamlet" -> if (osmType == 'R' && (adminLevel == null || adminLevel == 8)) Area.Kind.MUNICIPALITY else Area.Kind.LOCALITY
                "suburb", "quarter", "neighbourhood", "city_district", "borough" -> Area.Kind.DISTRICT
                else -> null
            }
            osmKey == "boundary" && osmValue == "administrative" && shape -> when {
                adminLevel == 2 || photonType == "country" -> Area.Kind.COUNTRY
                adminLevel == 4 || photonType == "state" -> Area.Kind.REGION
                adminLevel == 6 || photonType == "county" -> Area.Kind.PROVINCE
                adminLevel != null && adminLevel >= 9 -> Area.Kind.DISTRICT
                photonType == "district" || photonType == "locality" -> Area.Kind.DISTRICT
                else -> Area.Kind.MUNICIPALITY
            }
            else -> null
        }
    }

    /** "Santa Lucía de Tirajana" → "santa lucia de tirajana": sin mayúsculas, tildes ni signos. */
    fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** "provincia de …", "isla de …": el tipo de zona que se pide y el nombre sin esas palabras. */
    private val PREFIXES: List<Pair<String, Set<Area.Kind>>> = listOf(
        "provincia de " to setOf(Area.Kind.PROVINCE),
        "provincia " to setOf(Area.Kind.PROVINCE),
        "municipio de " to setOf(Area.Kind.MUNICIPALITY, Area.Kind.CITY),
        "municipio " to setOf(Area.Kind.MUNICIPALITY, Area.Kind.CITY),
        "isla de " to setOf(Area.Kind.ISLAND),
        "isla " to setOf(Area.Kind.ISLAND),
        "ciudad de " to setOf(Area.Kind.CITY, Area.Kind.MUNICIPALITY),
        "pueblo de " to setOf(Area.Kind.LOCALITY, Area.Kind.MUNICIPALITY),
        "barrio de " to setOf(Area.Kind.DISTRICT),
        "barrio " to setOf(Area.Kind.DISTRICT),
    )

    /**
     * Lo que hay que pedir a Photon para [query]: lo escrito y, si empieza por "provincia de", "isla
     * de"…, también sin esas palabras (con ellas Photon no encuentra la provincia de Las Palmas; sin
     * ellas se perdería Isla Cristina).
     */
    fun queries(query: String): List<String> {
        val text = query.trim()
        val q = normalize(text)
        val prefix = PREFIXES.firstOrNull { q.startsWith(it.first) && q.length > it.first.length } ?: return listOf(text)
        // Se quitan del texto original tantas palabras como tiene el prefijo, para no perder las tildes.
        val words = prefix.first.trim().split(' ').size
        val bare = text.split(Regex("\\s+")).drop(words).joinToString(" ")
        return if (bare.isBlank()) listOf(text) else listOf(text, bare)
    }

    /**
     * La zona que se busca con [query] al pulsar Buscar ("Telde", "las palmas", "provincia de las
     * palmas"), si alguna de [areas] (en el orden de Photon) lo es claramente; si no, null y se
     * buscan sitios con ese nombre.
     *
     * Vale si el nombre es el buscado o, con dos palabras o más, si empieza por ellas ("las palmas" →
     * Las Palmas de Gran Canaria). Si la misma zona sale como punto y con contorno (Triana), la de
     * contorno. Solo zonas de Canarias, a menos de [MAX_AWAY_M] de [near] (lo que se ve) o que Photon
     * da la primera de todo ([best]: "Madrid" lleva a Madrid; "Sakura", con sus restaurantes delante,
     * no lleva a Japón). Las de cerca, antes: "Puerto Rico" es el de Mogán, no el país. Y las
     * ciudades, pueblos, barrios e islas antes que las provincias, comunidades y países que se
     * llaman igual: "las palmas" es la ciudad, como en Google Maps ("provincia de las palmas", la
     * provincia).
     */
    fun pick(query: String, areas: List<Area>, near: LatLon? = null, best: Area? = null): Area? {
        val q = normalize(query)
        if (q.length < 3) return null
        val prefix = PREFIXES.firstOrNull { q.startsWith(it.first) && q.length > it.first.length }
        val bare = prefix?.let { q.removePrefix(it.first).trim() } ?: q
        val kinds = prefix?.second
        fun matches(a: Area): Boolean {
            val n = normalize(a.name)
            if (n == q) return true
            if (kinds != null && a.kind !in kinds) return false
            return n == bare || (bare.contains(' ') && n.startsWith("$bare "))
        }
        fun local(a: Area): Boolean = inCanaries(a.latLon) || (near != null && Geo.distance(near, a.latLon) < MAX_AWAY_M)
        val matching = areas.filter { matches(it) }
        val candidates = matching.filter { local(it) }.ifEmpty { matching.filter { it.key == best?.key } }
            .sortedBy { it.kind in BIG }
        val first = candidates.firstOrNull() ?: return null
        if (!first.hasOutline) {
            val name = normalize(first.name)
            candidates.firstOrNull { it.hasOutline && normalize(it.name) == name && Geo.distance(it.latLon, first.latLon) < 5_000.0 }
                ?.let { return it }
        }
        return first
    }

    // Contornos ya pedidos (se reutilizan al volver a buscar la misma zona).
    private val outlines = object : LinkedHashMap<String, Outline>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Outline>?) = size > 12
    }

    /** El contorno de [area] (null si no tiene o no se puede pedir). Una petición a Nominatim la primera vez. */
    suspend fun outline(area: Area): Outline? {
        if (!area.hasOutline) return null
        synchronized(outlines) { outlines[area.key] }?.let { return it }
        val found = NominatimClient.outline(area.osmType, area.osmId) ?: return null
        synchronized(outlines) { outlines[area.key] = found }
        return found
    }
}
