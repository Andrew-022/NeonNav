package com.neonnav.places

import android.content.Context
import android.graphics.Color
import android.util.Log
import androidx.annotation.StyleRes
import androidx.annotation.VisibleForTesting
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.tasks.Task
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.model.RectangularBounds
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.PlacesClient
import com.google.android.libraries.places.api.net.PlacesStatusCodes
import com.google.android.libraries.places.api.net.SearchByTextRequest
import com.google.android.libraries.places.api.net.SearchNearbyRequest
import com.google.android.libraries.places.widget.PlaceSearchFragment
import com.google.android.libraries.places.widget.model.AttributionPosition
import com.google.android.libraries.places.widget.model.Orientation
import com.neonnav.BuildConfig
import com.neonnav.R
import com.neonnav.model.Bounds
import com.neonnav.model.LatLon
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import com.google.android.libraries.places.api.model.Place as GooglePlace

/**
 * Las fichas de Google (Places UI Kit): fotos, valoración, reseñas y horario de un sitio, dentro de la app.
 *
 * Son opcionales: solo funcionan si al compilar hay una clave de Google (NEONNAV_PLACES_API_KEY; ver
 * app/build.gradle.kts y el LEEME). Sin clave, o si algo falla, la ficha es la de OpenStreetMap de siempre.
 *
 * - Para saber qué sitio de Google es uno del mapa se busca su nombre solo dentro de un cuadrado de
 *   unos 300 m a su alrededor, y se pide únicamente su identificador. Esa búsqueda es gratis y sin
 *   límite ("Text Search Essentials (IDs Only)"). Los identificadores se recuerdan mientras la app está abierta.
 * - Cada ficha que se enseña (la pequeña de la tarjeta y la completa de Reseñas) es una carga del
 *   Places UI Kit: 10.000 gratis al mes y después 1 $ cada 1.000 (tarifas de diciembre de 2026).
 * - Las condiciones de Google para el Espacio Económico Europeo permiten el UI Kit sobre cualquier
 *   mapa, pero no otros datos de Google junto al mapa. Por eso de la búsqueda solo se usa el
 *   identificador: todo lo demás lo pinta el propio UI Kit, con su atribución a Google.
 * - Yendo en coche (a más de unos 15 km/h) no se cargan: las normas de seguridad vial de Google piden
 *   no dejar curiosear sitios mientras el vehículo se mueve.
 * - La lista de resultados del buscador (Place Search del UI Kit) también es de Google: la pinta
 *   Google, con su atribución. De sus sitios NeonNav solo usa la posición (un punto sin nombre en el
 *   mapa y el destino de la ruta) y el identificador (para abrir su ficha), y no guarda nada. Cada
 *   búsqueda es una carga del UI Kit (la misma cuota que las fichas), con las posiciones incluidas.
 */
object GooglePlaces {
    private const val TAG = "NeonNavGoogle"

    /** Medio lado del cuadrado en el que se busca el sitio, en metros. */
    private const val HALF_BOX_M = 150.0

    /** Por encima de esta velocidad (m/s, unos 15 km/h) no se enseñan fichas de Google. */
    const val MAX_SPEED_MS = 4.2

    /** Si al compilar se puso una clave. */
    val configured: Boolean get() = BuildConfig.PLACES_API_KEY.isNotBlank()

    private var client: PlacesClient? = null

    private val ids = object : LinkedHashMap<String, String?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>?): Boolean = size > 300
    }

    /** Se llama al abrir NeonNav en el móvil. Sin clave no hace nada. */
    fun init(context: Context) {
        if (!configured || client != null) return
        try {
            val app = context.applicationContext
            if (!Places.isInitialized()) {
                Places.initializeWithNewPlacesApiEnabled(app, BuildConfig.PLACES_API_KEY.trim(), Locale.forLanguageTag("es-ES"))
            }
            client = Places.createClient(app)
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo iniciar Google Places", e)
        }
    }

    /** Si ahora se puede enseñar una ficha de Google: hay clave y no se va en coche ([speed] en m/s). */
    fun usableNow(speed: Double?): Boolean = client != null && allowedAtSpeed(speed)

    @VisibleForTesting
    internal fun allowedAtSpeed(speed: Double?): Boolean = speed == null || speed <= MAX_SPEED_MS

    /**
     * El identificador de Google del sitio, o null si no hay clave, si el sitio no tiene nombre o si
     * Google no tiene nada con ese nombre a su alrededor. Lanza una excepción si falla la conexión.
     */
    suspend fun placeIdFor(place: Place): String? {
        val c = client ?: return null
        val name = place.name.trim()
        if (name.isEmpty()) return null
        synchronized(ids) { if (ids.containsKey(place.key)) return ids[place.key] }
        val box = searchBox(place.lat, place.lon)
        val request = SearchByTextRequest.builder(name, listOf(GooglePlace.Field.ID))
            .setLocationRestriction(RectangularBounds.newInstance(LatLng(box.south, box.west), LatLng(box.north, box.east)))
            .setMaxResultCount(1)
            .build()
        val id = c.searchByText(request).awaitResult().places.firstOrNull()?.id
        synchronized(ids) { ids[place.key] = id }
        return id
    }

    /**
     * Dónde está ahora un sitio de Google, para los favoritos (sus normas dejan guardar la posición 30
     * días como mucho). null si Google ya no tiene ese sitio. Lanza una excepción si no hay clave o si
     * falla la conexión. Es una consulta de Place Details Essentials (solo la posición).
     */
    suspend fun locationOf(placeId: String): LatLon? {
        val c = client ?: throw IllegalStateException("Sin clave de Google")
        return try {
            c.fetchPlace(FetchPlaceRequest.newInstance(placeId, listOf(GooglePlace.Field.LOCATION))).awaitResult()
                .place.location?.let { LatLon(it.latitude, it.longitude) }
        } catch (e: ApiException) {
            if (e.statusCode == PlacesStatusCodes.NOT_FOUND) null else throw e
        }
    }

    // ------------------------------------------------------------ Lista de resultados del buscador

    /** Cuántos sitios trae como mucho una búsqueda (el máximo que da Google de una vez). */
    const val MAX_RESULTS = 20

    /** Lo que se pide de cada sitio de la lista: solo su identificador y su posición. */
    internal val PIN_FIELDS: List<GooglePlace.Field> = listOf(GooglePlace.Field.ID, GooglePlace.Field.LOCATION)

    /**
     * Lo que enseña cada fila de la lista, además del nombre: valoración, tipo, si está abierto y
     * dirección. Sin foto: en filas tan estrechas Google no la enseña.
     */
    private val LIST_CONTENT = listOf(
        PlaceSearchFragment.Content.RATING,
        PlaceSearchFragment.Content.TYPE,
        PlaceSearchFragment.Content.OPEN_NOW_STATUS,
        PlaceSearchFragment.Content.ADDRESS,
    )

    /**
     * Los tipos de sitio de Google (su tabla A) de cada categoría del buscador. Las que no están aquí
     * (las playas) se buscan siempre en OpenStreetMap.
     */
    private val TYPES: Map<String, List<String>> = mapOf(
        "food" to listOf("restaurant"),
        "fast_food" to listOf("fast_food_restaurant"),
        "cafe" to listOf("cafe", "coffee_shop"),
        "bar" to listOf("bar", "night_club"),
        "bakery" to listOf("bakery"),
        "ice_cream" to listOf("ice_cream_shop"),
        "supermarket" to listOf("supermarket", "grocery_store", "convenience_store"),
        "pharmacy" to listOf("pharmacy"),
        "fuel" to listOf("gas_station"),
        "parking" to listOf("parking"),
        "money" to listOf("atm", "bank"),
        "hotel" to listOf("lodging"),
        "health" to listOf("hospital", "doctor"),
        "sights" to listOf("tourist_attraction", "museum"),
    )

    /**
     * Cómo se busca cada tipo de sitio en la zona que se ve. Google solo deja limitar a una caja la
     * búsqueda por texto (la de "cerca" solo admite un círculo): el texto, y su tipo principal.
     */
    private val TEXT: Map<String, String> = mapOf(
        "food" to "restaurantes",
        "fast_food" to "comida rápida",
        "cafe" to "cafeterías",
        "bar" to "bares",
        "bakery" to "panaderías",
        "ice_cream" to "heladerías",
        "supermarket" to "supermercados",
        "pharmacy" to "farmacias",
        "fuel" to "gasolineras",
        "parking" to "aparcamientos",
        "money" to "cajeros",
        "hotel" to "hoteles",
        "health" to "hospitales y centros de salud",
        "sights" to "lugares de interés",
    )

    /** Los tipos de Google de [category], o null si esa categoría se busca en OpenStreetMap. */
    fun typesFor(category: PlaceCategory): List<String>? = TYPES[category.id]

    /** La caja de Google para la zona que se ve. */
    private fun rect(view: Bounds): RectangularBounds =
        RectangularBounds.newInstance(LatLng(view.south, view.west), LatLng(view.north, view.east))

    /**
     * Buscar por nombre ("sakura") solo dentro de la zona que se ve ([view]), como Google Maps: los
     * más cercanos a su centro primero (a ti, si el mapa te sigue).
     */
    fun textRequestIn(query: String, view: Bounds): SearchByTextRequest =
        SearchByTextRequest.builder(query.trim(), PIN_FIELDS)
            .setLocationRestriction(rect(view))
            .setRankPreference(SearchByTextRequest.RankPreference.DISTANCE)
            .setMaxResultCount(MAX_RESULTS)
            .build()

    /**
     * Sitios de [category] solo dentro de la zona que se ve ([view]): su texto ("gasolineras") y su
     * tipo principal; si la categoría tiene un solo tipo, solo de ese tipo. Los más cercanos al centro
     * primero, como [textRequestIn]. null si se busca en OpenStreetMap.
     */
    fun categoryRequestIn(category: PlaceCategory, view: Bounds): SearchByTextRequest? {
        val types = TYPES[category.id] ?: return null
        val text = TEXT[category.id] ?: category.title.lowercase(java.util.Locale("es", "ES"))
        return SearchByTextRequest.builder(text, PIN_FIELDS)
            .setIncludedType(types.first())
            .setStrictTypeFiltering(types.size == 1)
            .setLocationRestriction(rect(view))
            .setRankPreference(SearchByTextRequest.RankPreference.DISTANCE)
            .setMaxResultCount(MAX_RESULTS)
            .build()
    }

    /**
     * Buscar por nombre ("spar") alrededor de [center]: los más cercanos primero. [radiusMeters] es
     * la zona que se ve; Google mira hasta cuatro veces más lejos (entre 2 y 50 km).
     */
    fun textRequest(query: String, center: LatLon, radiusMeters: Double): SearchByTextRequest =
        SearchByTextRequest.builder(query.trim(), PIN_FIELDS)
            .setLocationBias(CircularBounds.newInstance(LatLng(center.lat, center.lon), (radiusMeters * 4).coerceIn(2_000.0, 50_000.0)))
            .setRankPreference(SearchByTextRequest.RankPreference.DISTANCE)
            .setMaxResultCount(MAX_RESULTS)
            .build()

    /**
     * Buscar sitios de esos [types] de Google alrededor de [center], los más cercanos primero, hasta
     * cuatro veces más lejos que la zona que se ve (entre 3 y 50 km).
     */
    fun nearbyRequest(types: List<String>, center: LatLon, radiusMeters: Double): SearchNearbyRequest =
        SearchNearbyRequest.builder(
            CircularBounds.newInstance(LatLng(center.lat, center.lon), (radiusMeters * 4).coerceIn(3_000.0, 50_000.0)),
            PIN_FIELDS,
        )
            .setIncludedTypes(types)
            .setRankPreference(SearchNearbyRequest.RankPreference.DISTANCE)
            .setMaxResultCount(MAX_RESULTS)
            .build()

    /** La lista de resultados de Google (la pinta Google, con su atribución abajo) con los colores del estilo ([accent]). */
    fun resultsList(accent: Int): PlaceSearchFragment =
        PlaceSearchFragment.newInstance(LIST_CONTENT, Orientation.VERTICAL, themeFor(accent)).apply {
            selectable = true
            preferTruncation = true
            attributionPosition = AttributionPosition.BOTTOM
        }

    @VisibleForTesting
    internal data class Box(val south: Double, val west: Double, val north: Double, val east: Double)

    /** Un cuadrado de 2 × [halfSide] metros de lado centrado en el sitio. */
    @VisibleForTesting
    internal fun searchBox(lat: Double, lon: Double, halfSide: Double = HALF_BOX_M): Box {
        val dLat = halfSide / 111_320.0
        val dLon = halfSide / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        return Box(lat - dLat, lon - dLon, lat + dLat, lon + dLon)
    }

    /**
     * El tema de la ficha según el color de acento del estilo del mapa: rosa (GTA VI), morado (GTA V)
     * o cian (Vice '86). Un estilo nuevo coge el más parecido.
     */
    @StyleRes
    fun themeFor(accent: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(accent, hsv)
        val options = listOf(
            330f to R.style.NeonPlaces_Pink,
            270f to R.style.NeonPlaces_Purple,
            188f to R.style.NeonPlaces_Cyan,
        )
        return options.minBy { (hue, _) -> abs(hsv[0] - hue).let { min(it, 360f - it) } }.second
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }
}
