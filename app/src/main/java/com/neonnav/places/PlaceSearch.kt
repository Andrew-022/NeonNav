package com.neonnav.places

import com.neonnav.geo.Geo
import com.neonnav.model.Bounds
import com.neonnav.model.LatLon
import com.neonnav.net.NominatimClient

/**
 * Buscar sitios por tipo o por nombre alrededor de un punto y completar la ficha de un sitio del
 * mapa. Guarda lo último que ha pedido un rato, para no repetir peticiones a Nominatim.
 */
object PlaceSearch {
    private const val CACHE_MS = 10 * 60 * 1000L
    private const val MAX_RESULTS = 30
    internal const val MAX_RADIUS = 25_000.0

    private val details = object : LinkedHashMap<String, Place>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Place>?) = size > 80
    }
    private val searches = object : LinkedHashMap<String, Pair<Long, List<Place>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<Place>>>?) = size > 12
    }

    /**
     * Sitios de [category] cerca de [center], del más cercano al más lejano. Si en [radiusMeters]
     * hay muy pocos, se mira una zona cuatro veces más grande.
     */
    suspend fun nearby(category: PlaceCategory, center: LatLon, radiusMeters: Double): List<Place> {
        val radius = radiusMeters.coerceIn(800.0, 25_000.0)
        val first = fetch(category, center, radius)
        if (first.size >= 5 || radius >= 25_000.0) return first
        return fetch(category, center, (radius * 4).coerceAtMost(25_000.0))
    }

    private suspend fun fetch(category: PlaceCategory, center: LatLon, radius: Double): List<Place> =
        fetchBox(category, Bounds.around(center, radius))

    /** Los sitios de [category] dentro de [box], del más cercano a su centro al más lejano. */
    private suspend fun fetchBox(category: PlaceCategory, box: Bounds): List<Place> {
        val key = "${category.id}@${boxKey(box)}"
        synchronized(searches) { searches[key] }?.let { (at, list) -> if (now() - at < CACHE_MS) return list }
        val merged = LinkedHashMap<String, Place>()
        for (phrase in category.phrases) {
            NominatimClient.search(phrase, box.west, box.south, box.east, box.north)
                .filter { category.accepts(it.category, it.type) }
                .forEach { merged.putIfAbsent(it.place.key, it.place) }
        }
        val list = merged.values.sortedBy { Geo.distance(box.center, it.latLon) }.take(MAX_RESULTS)
        synchronized(searches) { searches[key] = now() to list }
        synchronized(details) { list.forEach { details[it.key] = it } }
        return list
    }

    /**
     * Sitios que se llaman como [query] ("spar", "mcdonalds", "farmacia lópez"…) cerca de
     * [center], del más cercano al más lejano. Si en [radiusMeters] hay muy pocos, se mira una zona
     * cuatro veces más grande y, si aún faltan, 25 km alrededor.
     */
    suspend fun named(query: String, center: LatLon, radiusMeters: Double): List<Place> =
        widening(radiusMeters) { radius -> fetchNamed(query.trim(), center, radius) }

    /**
     * Prueba el radio pedido, uno cuatro veces mayor y [MAX_RADIUS] (tres peticiones como mucho), y
     * para en cuanto hay 5 sitios. Devuelve lo del último radio que ha mirado.
     */
    internal suspend fun widening(radiusMeters: Double, fetch: suspend (Double) -> List<Place>): List<Place> {
        val first = radiusMeters.coerceIn(800.0, MAX_RADIUS)
        var list = emptyList<Place>()
        for (radius in listOf(first, first * 4, MAX_RADIUS).map { it.coerceAtMost(MAX_RADIUS) }.distinct()) {
            list = fetch(radius)
            if (list.size >= 5) break
        }
        return list
    }

    private suspend fun fetchNamed(query: String, center: LatLon, radius: Double): List<Place> =
        fetchNamedBox(query, Bounds.around(center, radius))

    /** Los sitios que se llaman [query] dentro de [box], del más cercano a su centro al más lejano. */
    private suspend fun fetchNamedBox(query: String, box: Bounds): List<Place> {
        val key = "q:${query.lowercase(java.util.Locale.ROOT)}@${boxKey(box)}"
        synchronized(searches) { searches[key] }?.let { (at, list) -> if (now() - at < CACHE_MS) return list }
        val merged = LinkedHashMap<String, Place>()
        NominatimClient.search(query, box.west, box.south, box.east, box.north)
            .forEach { merged.putIfAbsent(it.place.key, it.place) }
        val list = merged.values.sortedBy { Geo.distance(box.center, it.latLon) }
        synchronized(searches) { searches[key] = now() to list }
        synchronized(details) { list.forEach { details[it.key] = it } }
        return list
    }

    // ------------------------------------------------------------ En la zona que se ve (como Google Maps)

    /**
     * Lo que encontró una búsqueda en la zona que se ve: sus sitios ([inView]) o, si allí no había
     * ninguno, los más cercanos de alrededor.
     */
    data class Found(val places: List<Place>, val inView: Boolean)

    /** Sitios de [category] en la zona que se ve ([view]); [onScreen] dice si un punto se ve de verdad. */
    suspend fun nearbyIn(category: PlaceCategory, view: Bounds, onScreen: (LatLon) -> Boolean = view::contains): Found =
        inViewOrNearest(view, wider(view, listOf(4.0), minHalfMeters = 3_000.0), onScreen) { box -> fetchBox(category, box) }

    /** Sitios que se llaman [query] en la zona que se ve ([view]); si no hay, los más cercanos (hasta 25 km). */
    suspend fun namedIn(query: String, view: Bounds, onScreen: (LatLon) -> Boolean = view::contains): Found =
        inViewOrNearest(view, wider(view, listOf(4.0, Double.MAX_VALUE)), onScreen) { box -> fetchNamedBox(query.trim(), box) }

    /**
     * Primero lo que hay en [view] y se ve ([onScreen]): si hay algo, eso, sin tocar el mapa. Si no,
     * las zonas de [wider] por orden, hasta la primera con algún sitio (los más cercanos de fuera).
     */
    internal suspend fun inViewOrNearest(
        view: Bounds,
        wider: List<Bounds>,
        onScreen: (LatLon) -> Boolean,
        fetch: suspend (Bounds) -> List<Place>,
    ): Found {
        val inView = fetch(view).filter { onScreen(it.latLon) }
        if (inView.isNotEmpty()) return Found(inView, inView = true)
        for (box in wider) {
            val list = fetch(box)
            if (list.isNotEmpty()) return Found(list, inView = false)
        }
        return Found(emptyList(), inView = false)
    }

    /**
     * Las zonas alrededor de [view] para cuando en ella no hay nada: [factors] veces más grandes
     * (Double.MAX_VALUE: 25 km alrededor), cada medio lado entre [minHalfMeters] y 25 km. Las que no
     * se salen de [view] no hacen falta: ya se miró ahí.
     */
    internal fun wider(view: Bounds, factors: List<Double>, minHalfMeters: Double = 0.0): List<Bounds> =
        factors.map { f ->
            val box = if (f == Double.MAX_VALUE) Bounds.around(view.center, MAX_RADIUS) else view.scaled(f, MAX_RADIUS)
            if (box.halfHeightMeters >= minHalfMeters && box.halfWidthMeters >= minHalfMeters) {
                box
            } else {
                Bounds.around(view.center, maxOf(box.halfHeightMeters, minHalfMeters), maxOf(box.halfWidthMeters, minHalfMeters))
            }
        }.filterNot { view.contains(it) }.distinct()

    private fun boxKey(b: Bounds): String =
        String.format(java.util.Locale.ROOT, "%.4f,%.4f,%.4f,%.4f", b.south, b.west, b.north, b.east)

    /** La ficha completa del sitio (horario, teléfono, web, dirección). Si no se puede, el sitio tal cual. */
    suspend fun details(place: Place): Place {
        if (place.detailed) return place
        val type = place.osmType ?: return place
        val id = place.osmId ?: return place
        synchronized(details) { details[place.key] }?.let { return it }
        val found = NominatimClient.lookup(type, id)?.place ?: return place
        val merged = found.copy(
            name = if (found.name == found.kind.label && place.name.isNotBlank()) place.name else found.name,
            kind = if (found.kind == PlaceKind.OTHER) place.kind else found.kind,
        )
        synchronized(details) { details[place.key] = merged }
        return merged
    }

    private fun now(): Long = System.nanoTime() / 1_000_000
}
