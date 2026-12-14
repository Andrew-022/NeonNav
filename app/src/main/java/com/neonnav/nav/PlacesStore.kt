package com.neonnav.nav

import android.content.Context
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.ParkedCar
import com.neonnav.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Casa, coche aparcado, favoritos (las misiones secundarias del panel Misiones) y destinos
 * recientes, guardados en el propio móvil.
 */
class PlacesStore(context: Context) {
    private val prefs = context.getSharedPreferences("places", Context.MODE_PRIVATE)

    private val _home = MutableStateFlow(readHome())

    /** La casa que se ha elegido (se llama siempre "Casa"; la dirección va en [Destination.address]). */
    val home: StateFlow<Destination?> = _home.asStateFlow()

    private val _parkedCar = MutableStateFlow(readParkedCar())

    /** Dónde se quedó el coche la última vez que se desconectó Android Auto. */
    val parkedCar: StateFlow<ParkedCar?> = _parkedCar.asStateFlow()

    private val _favorites = MutableStateFlow<List<Favorite>>(emptyList())

    /** Los favoritos que se pueden enseñar (los de [favoritePlaces]), al día: para pintarlos en el mapa. */
    val favoritesFlow: StateFlow<List<Favorite>> = _favorites.asStateFlow()

    init {
        _favorites.value = favoritePlaces()
    }

    fun recents(): List<Destination> = read(KEY_RECENTS)

    fun addRecent(d: Destination) {
        // Los resultados de Google no se guardan (ver Destination.googlePlaceId).
        if (!d.saveable) return
        val list = recents().filterNot { it.sameSpot(d) }.toMutableList()
        list.add(0, d)
        write(KEY_RECENTS, list.take(15))
    }

    // ---------------------------------------------------------------- Favoritos (misiones secundarias)

    /**
     * Un favorito: una misión secundaria del panel de misiones. [kind] es el tipo de sitio
     * ([com.neonnav.places.PlaceKind], por su nombre), para su icono, si se sabe; [osm], su número de
     * OpenStreetMap ("N123", ver [com.neonnav.places.Place.key]), para pedir su horario y demás al
     * abrirlo. De los de Google ([gid]) se guarda solo lo que sus normas dejan: su identificador, su
     * posición con la hora a la que se pidió ([at]; 30 días como mucho, después se borra hasta pedirla
     * otra vez) y el nombre que le pone el usuario. Ni su dirección ni nada más.
     */
    data class Favorite(
        val name: String,
        val address: String,
        val lat: Double?,
        val lon: Double?,
        val kind: String? = null,
        val osm: String? = null,
        val gid: String? = null,
        val at: Long = 0L,
    ) {
        /** Adónde ir; null si es de Google y su posición caducó (se está pidiendo otra vez). */
        val destination: Destination?
            get() = if (lat != null && lon != null) Destination(name, address, lat, lon, googlePlaceId = gid) else null

        internal fun matches(d: Destination, osm: String?): Boolean = when {
            gid != null || d.googlePlaceId != null -> gid == d.googlePlaceId
            // Con número de OpenStreetMap, aunque su punto se haya movido un poco al pedir sus datos.
            osm != null && this.osm == osm -> true
            else -> destination?.sameSpot(d) == true
        }

        internal fun needsRefresh(now: Long): Boolean = gid != null && (lat == null || now - at > GOOGLE_REFRESH_MS)
    }

    /** Los favoritos que se pueden enseñar (con posición), el último guardado primero. */
    fun favoritePlaces(now: Long = System.currentTimeMillis()): List<Favorite> = readFavorites(now).filter { it.destination != null }

    fun favorites(now: Long = System.currentTimeMillis()): List<Destination> = favoritePlaces(now).mapNotNull { it.destination }

    /** [osm]: el número de OpenStreetMap del sitio, si se sabe (ver [Favorite.osm]). */
    fun isFavorite(d: Destination, osm: String? = null, now: Long = System.currentTimeMillis()): Boolean =
        readFavorites(now).any { it.matches(d, osm) }

    /**
     * Guarda [d] en favoritos o, si ya estaba, lo quita. Devuelve true si ha quedado guardado. De un
     * sitio de Google ([Destination.googlePlaceId]) [d].name tiene que ser el nombre que le pone el
     * usuario (el de Google no se puede guardar), y su dirección no se guarda.
     */
    fun toggleFavorite(
        d: Destination,
        kind: String? = null,
        osm: String? = null,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val favs = readFavorites(now).toMutableList()
        val existing = favs.indexOfFirst { it.matches(d, osm) }
        if (existing >= 0) {
            favs.removeAt(existing)
            writeFavorites(favs)
            return false
        }
        val gid = d.googlePlaceId
        favs.add(
            0,
            if (gid != null) {
                Favorite(d.name, "", d.lat, d.lon, kind, osm = null, gid = gid, at = now)
            } else {
                Favorite(d.name, d.address, d.lat, d.lon, kind, osm)
            },
        )
        writeFavorites(favs)
        return true
    }

    /** Si hay favoritos de Google sin posición o a los que pronto se les pasa (ver [refreshGoogleFavorites]). */
    fun googleFavoritesNeedRefresh(now: Long = System.currentTimeMillis()): Boolean = readFavorites(now).any { it.needsRefresh(now) }

    /**
     * Pide a Google ([locate]) la posición de los favoritos de Google sin posición o con más de
     * [GOOGLE_REFRESH_MS]. [locate] devuelve null si Google ya no tiene ese sitio (entonces se quita) y
     * lanza una excepción si falla la conexión (se intenta otra vez la próxima vez que se abra la app).
     */
    suspend fun refreshGoogleFavorites(now: Long = System.currentTimeMillis(), locate: suspend (String) -> LatLon?) {
        val gids = readFavorites(now).filter { it.needsRefresh(now) }.mapNotNull { it.gid }
        for (gid in gids) {
            val at = try {
                locate(gid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                continue
            }
            // Entre tanto se ha podido quitar o añadir otro: se cambia solo ese.
            val favs = readFavorites(now)
            writeFavorites(
                if (at == null) {
                    favs.filterNot { it.gid == gid }
                } else {
                    favs.map { if (it.gid == gid) it.copy(lat = at.lat, lon = at.lon, at = now) else it }
                },
            )
        }
    }

    /** Lee los favoritos y borra la posición de los de Google que pasan de [GOOGLE_MAX_AGE_MS]. */
    private fun readFavorites(now: Long): List<Favorite> {
        val arr = runCatching { JSONArray(prefs.getString(KEY_FAVORITES, "[]")) }.getOrNull() ?: return emptyList()
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val lat = o.optDouble("lat").takeIf { !it.isNaN() }
            val lon = o.optDouble("lon").takeIf { !it.isNaN() }
            val gid = o.optString("gid").takeIf { it.isNotBlank() }
            // Sin posición solo puede quedar uno de Google (que la espera).
            if (gid == null && (lat == null || lon == null)) return@mapNotNull null
            Favorite(
                name = o.optString("name"),
                address = o.optString("address"),
                lat = lat?.takeIf { lon != null },
                lon = lon?.takeIf { lat != null },
                kind = o.optString("kind").takeIf { it.isNotBlank() },
                osm = o.optString("osm").takeIf { it.isNotBlank() },
                gid = gid,
                at = o.optLong("at"),
            )
        }
        if (list.none { it.expired(now) }) return list
        val kept = list.map { if (it.expired(now)) it.copy(lat = null, lon = null) else it }
        writeFavorites(kept)
        return kept
    }

    private fun Favorite.expired(now: Long): Boolean = gid != null && lat != null && now - at > GOOGLE_MAX_AGE_MS

    private fun writeFavorites(list: List<Favorite>) {
        val arr = JSONArray()
        list.forEach { f ->
            val o = JSONObject().put("name", f.name).put("address", f.address)
            if (f.lat != null && f.lon != null) o.put("lat", f.lat).put("lon", f.lon)
            f.kind?.let { o.put("kind", it) }
            f.osm?.let { o.put("osm", it) }
            if (f.gid != null) o.put("gid", f.gid).put("at", f.at)
            arr.put(o)
        }
        prefs.edit().putString(KEY_FAVORITES, arr.toString()).apply()
        _favorites.value = list.filter { it.destination != null }
    }

    // ---------------------------------------------------------------- Casa

    fun isHome(d: Destination): Boolean = _home.value?.sameSpot(d) == true

    /** Guarda [d] como casa (o la quita, con null). Su nombre pasa a la dirección si no la tenía. */
    fun setHome(d: Destination?) {
        if (d != null && !d.saveable) return
        val home = d?.let { Destination(HOME_NAME, it.address.ifBlank { it.name }, it.lat, it.lon) }
        if (home == null) {
            prefs.edit().remove(KEY_HOME).apply()
        } else {
            prefs.edit().putString(KEY_HOME, toJson(home).toString()).apply()
        }
        _home.value = home
    }

    private fun readHome(): Destination? =
        prefs.getString(KEY_HOME, null)?.let { runCatching { fromJson(JSONObject(it)) }.getOrNull() }

    // ---------------------------------------------------------------- Coche aparcado

    /** El coche aparcado como destino: "Tu coche", "Aparcado hoy a las 18:42". */
    fun parkedCarDestination(now: Long = System.currentTimeMillis()): Destination? = _parkedCar.value?.let {
        Destination(CAR_NAME, "Aparcado " + Format.dayAndTime(it.savedAt, now), it.lat, it.lon)
    }

    fun isParkedCar(d: Destination): Boolean =
        _parkedCar.value?.let { abs(it.lat - d.lat) < 1e-5 && abs(it.lon - d.lon) < 1e-5 } == true

    /**
     * Guarda dónde está el coche (o lo olvida, con null). Se escribe en el momento ([commit]):
     * al desconectar el coche la app puede cerrarse enseguida.
     */
    fun setParkedCar(car: ParkedCar?) {
        val edit = prefs.edit()
        if (car == null) {
            edit.remove(KEY_CAR)
        } else {
            edit.putString(KEY_CAR, JSONObject().put("lat", car.lat).put("lon", car.lon).put("at", car.savedAt).toString())
        }
        edit.commit()
        _parkedCar.value = car
    }

    private fun readParkedCar(): ParkedCar? = prefs.getString(KEY_CAR, null)?.let { s ->
        runCatching {
            val o = JSONObject(s)
            ParkedCar(o.getDouble("lat"), o.getDouble("lon"), o.getLong("at"))
        }.getOrNull()
    }

    // ---------------------------------------------------------------- Listas

    private fun read(key: String): List<Destination> {
        val arr = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { fromJson(it) } }
    }

    private fun write(key: String, list: List<Destination>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun toJson(d: Destination): JSONObject =
        JSONObject().put("name", d.name).put("address", d.address).put("lat", d.lat).put("lon", d.lon)

    private fun fromJson(o: JSONObject): Destination? =
        Destination(o.optString("name"), o.optString("address"), o.optDouble("lat"), o.optDouble("lon"))
            .takeIf { !it.lat.isNaN() && !it.lon.isNaN() }

    companion object {
        const val HOME_NAME = "Casa"
        const val CAR_NAME = "Tu coche"
        private const val KEY_RECENTS = "recents"
        private const val KEY_FAVORITES = "favorites"

        /** Lo que Google deja guardar la posición de uno de sus sitios: 30 días. */
        const val GOOGLE_MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

        /** A partir de cuándo se pide otra vez a Google la posición de un favorito suyo (antes de que caduque). */
        const val GOOGLE_REFRESH_MS = 25L * 24 * 60 * 60 * 1000
        private const val KEY_HOME = "home"
        private const val KEY_CAR = "parked_car"
    }
}
