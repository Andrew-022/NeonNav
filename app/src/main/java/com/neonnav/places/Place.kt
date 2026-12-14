package com.neonnav.places

import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import java.net.URLEncoder
import java.util.Locale

/**
 * Un sitio del mapa (restaurante, gasolinera, playa…) con lo que se sabe de él en
 * OpenStreetMap. [osmType] es 'N' (nodo), 'W' (vía) o 'R' (relación); con [osmId] identifica el
 * sitio para pedir sus datos. [detailed] dice si ya se tienen sus etiquetas y su dirección.
 *
 * [googleId]: es un resultado de la lista de Google. De esos sitios NeonNav solo tiene su posición y
 * su identificador (lo único de Google que sus normas dejan usar junto a nuestro mapa); su nombre,
 * foto y demás los enseña la propia ficha de Google. Su [name] es lo que se buscó ("Spar", "Gasolinera").
 */
data class Place(
    val name: String,
    val lat: Double,
    val lon: Double,
    val kind: PlaceKind,
    val osmType: Char? = null,
    val osmId: Long? = null,
    val tags: Map<String, String> = emptyMap(),
    val address: String = "",
    val detailed: Boolean = false,
    val googleId: String? = null,
) {
    val latLon: LatLon get() = LatLon(lat, lon)

    /** Identificador estable: el de Google, el de OpenStreetMap o, si no lo hay, la posición. */
    val key: String
        get() = when {
            googleId != null -> "g:$googleId"
            osmType != null && osmId != null -> "$osmType$osmId"
            else -> String.format(Locale.ROOT, "%.6f,%.6f", lat, lon)
        }

    val phone: String?
        get() = firstOf("phone", "contact:phone", "contact:mobile")?.split(';', ',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    val website: String?
        get() = firstOf("website", "contact:website", "url")?.split(';')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }

    val openingHours: String? get() = tags["opening_hours"]?.trim()?.takeIf { it.isNotEmpty() }

    /** "Restaurante · italiana", "Gasolinera · Shell"… */
    val subtitle: String
        get() {
            val extra = cuisineLabel() ?: tags["brand"]?.takeIf { it.isNotBlank() && !name.contains(it, ignoreCase = true) }
            return if (extra != null) "${kind.label} · $extra" else kind.label
        }

    /** La cocina en español ("italiana", "canaria"…), si OpenStreetMap la tiene. */
    fun cuisineLabel(): String? {
        val raw = tags["cuisine"] ?: return null
        val names = raw.split(';').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            .map { CUISINES[it] ?: it.replace('_', ' ') }
            .distinct()
        return names.take(2).joinToString(", ").ifEmpty { null }
    }

    fun toDestination(): Destination = Destination(name, address, lat, lon, googlePlaceId = googleId)

    /**
     * Enlace que abre este sitio en Google Maps (la app, si está instalada) para ver sus reseñas
     * y fotos. Va el nombre con la dirección o, si no la hay, con las coordenadas. Un resultado de
     * Google va directo por su identificador.
     */
    fun googleMapsUrl(): String {
        if (googleId != null) {
            val id = URLEncoder.encode(googleId, "UTF-8")
            return String.format(Locale.ROOT, "https://www.google.com/maps/search/?api=1&query=%.6f,%.6f&query_place_id=%s", lat, lon, id)
        }
        val where = address.ifBlank { String.format(Locale.ROOT, "%.5f,%.5f", lat, lon) }
        val q = URLEncoder.encode("$name, $where", "UTF-8")
        return "https://www.google.com/maps/search/?api=1&query=$q"
    }

    private fun firstOf(vararg keys: String): String? = keys.firstNotNullOfOrNull { tags[it]?.takeIf { v -> v.isNotBlank() } }

    companion object {
        private val CUISINES = mapOf(
            "spanish" to "española", "regional" to "regional", "canarian" to "canaria", "italian" to "italiana",
            "pizza" to "pizzería", "burger" to "hamburguesas", "chinese" to "china", "japanese" to "japonesa",
            "sushi" to "sushi", "mexican" to "mexicana", "indian" to "india", "kebab" to "kebab",
            "chicken" to "pollo", "seafood" to "marisco", "fish" to "pescado", "tapas" to "tapas",
            "mediterranean" to "mediterránea", "american" to "americana", "argentinian" to "argentina",
            "venezuelan" to "venezolana", "thai" to "tailandesa", "vegetarian" to "vegetariana", "vegan" to "vegana",
            "coffee_shop" to "café", "sandwich" to "bocadillos", "ice_cream" to "helados", "steak_house" to "carnes",
            "grill" to "parrilla", "asian" to "asiática", "french" to "francesa", "german" to "alemana",
            "greek" to "griega", "turkish" to "turca", "international" to "internacional", "breakfast" to "desayunos",
            "cake" to "tartas", "donut" to "dónuts", "bubble_tea" to "té de burbujas", "fish_and_chips" to "fish & chips",
            "barbecue" to "barbacoa", "lebanese" to "libanesa", "arab" to "árabe", "korean" to "coreana",
            "vietnamese" to "vietnamita", "peruvian" to "peruana", "colombian" to "colombiana", "cuban" to "cubana",
            "brazilian" to "brasileña", "portuguese" to "portuguesa", "british" to "británica", "irish" to "irlandesa",
            "noodle" to "fideos", "ramen" to "ramen", "crepe" to "crepes", "churros" to "churros", "bagel" to "bagels",
            "tex-mex" to "tex-mex", "wok" to "wok", "poke" to "poke", "hot_dog" to "perritos", "tea" to "té",
            "juice" to "zumos", "pastry" to "pasteles", "bakery" to "panadería", "dessert" to "postres",
            "local" to "local", "fusion" to "fusión",
        )

        /** El sitio de una tesela del mapa: id = id de OpenStreetMap × 10 + tipo (1 nodo, 2 vía, 3 relación). */
        fun fromTile(featureId: Long?, name: String, cls: String?, subclass: String?, lat: Double, lon: Double): Place =
            fromTile(featureId, name, PlaceKind.fromTileClass(cls, subclass), lat, lon)

        /** Igual, con el tipo ya decidido (los aeropuertos vienen de otra capa, con otras clases). */
        fun fromTile(featureId: Long?, name: String, kind: PlaceKind, lat: Double, lon: Double): Place {
            val type = when (featureId?.mod(10L)) {
                1L -> 'N'
                2L -> 'W'
                3L -> 'R'
                else -> null
            }
            val id = if (type != null && featureId != null) featureId / 10 else null
            return Place(name, lat, lon, kind, type, id)
        }
    }
}
