package com.neonnav.nav

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.neonnav.geo.Geo
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.Mission
import com.neonnav.util.Images
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Misiones (amigo + sitio fijo) creadas en la app. Se guardan solo en el móvil, fotos incluidas. */
class MissionsStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("missions", Context.MODE_PRIVATE)
    private val photoDir = File(context.filesDir, "missions")
    private val photoCache = HashMap<String, Pair<Long, Bitmap>>()
    private val coverCache = HashMap<String, Pair<Long, Bitmap>>()

    private val _missions = MutableStateFlow(read())

    /** Lista de misiones (la más nueva primero). Cambia cada vez que se guarda o se borra una. */
    val missions: StateFlow<List<Mission>> = _missions.asStateFlow()

    fun all(): List<Mission> = _missions.value

    fun get(id: String): Mission? = all().firstOrNull { it.id == id }

    /** La misión que hay en ese punto (con unos metros de margen), si la hay. */
    fun at(lat: Double, lon: Double): Mission? {
        val here = LatLon(lat, lon)
        return all()
            .map { it to Geo.distance(here, it.place.latLon) }
            .filter { it.second <= NEAR_METERS }
            .minByOrNull { it.second }
            ?.first
    }

    fun at(d: Destination): Mission? = at(d.lat, d.lon)

    /**
     * Crea la misión o, si ya existe una con el mismo id, la actualiza.
     * [newPhoto] / [newCover] sustituyen la foto del icono / la portada; [removePhoto] / [removeCover] las quitan.
     */
    fun save(
        mission: Mission,
        newPhoto: Bitmap? = null,
        removePhoto: Boolean = false,
        newCover: Bitmap? = null,
        removeCover: Boolean = false,
    ): Mission {
        var m = mission
        val now = System.currentTimeMillis()
        if (newPhoto != null) {
            writeImage(photoFile(m.id), newPhoto, 90)
            photoCache.remove(m.id)
            m = m.copy(photoStamp = now)
        } else if (removePhoto) {
            photoFile(m.id).delete()
            photoCache.remove(m.id)
            m = m.copy(photoStamp = 0L)
        }
        if (newCover != null) {
            writeImage(coverFile(m.id), newCover, 88)
            coverCache.remove(m.id)
            m = m.copy(coverStamp = now)
        } else if (removeCover) {
            coverFile(m.id).delete()
            coverCache.remove(m.id)
            m = m.copy(coverStamp = 0L)
        }
        val list = all().toMutableList()
        val index = list.indexOfFirst { it.id == m.id }
        if (index >= 0) list[index] = m else list.add(0, m)
        write(list)
        return m
    }

    fun delete(id: String) {
        photoFile(id).delete()
        coverFile(id).delete()
        photoCache.remove(id)
        coverCache.remove(id)
        write(all().filterNot { it.id == id })
    }

    /** Foto (cuadrada) de la misión, o null si no tiene. */
    fun photo(m: Mission): Bitmap? = if (m.hasPhoto) cached(photoCache, m.id, m.photoStamp, photoFile(m.id)) else null

    /** Portada (la imagen grande de la ficha), o null si no tiene. */
    fun cover(m: Mission): Bitmap? = if (m.hasCover) cached(coverCache, m.id, m.coverStamp, coverFile(m.id)) else null

    // ------------------------------------------------------------------ Misiones que trae la app

    /**
     * Añade las misiones que vienen dentro de la app (assets/missions/seed.json), cada una una sola
     * vez: si se borra, no vuelve. Sus imágenes se ponen aunque lleguen en una versión posterior,
     * pero solo si la misión no tiene ya una (ni se quitó a mano).
     */
    fun applyBundledSeed(): Int {
        val json = runCatching { context.assets.open(SEED_ASSET).bufferedReader().use { it.readText() } }.getOrNull() ?: return 0
        return applySeed(json) { path -> runCatching { context.assets.open(path) }.getOrNull() }
    }

    /** Ver [applyBundledSeed]. Devuelve cuántas misiones se han creado o completado con imágenes. */
    fun applySeed(json: String, openAsset: (String) -> InputStream?): Int {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return 0
        val done = prefs.getStringSet(KEY_SEEDED, emptySet()).orEmpty().toMutableSet()
        var changed = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val lat = o.optDouble("lat")
            val lon = o.optDouble("lon")
            if (id.isBlank() || lat.isNaN() || lon.isNaN()) continue
            var m = get(id)
            if (m == null && id !in done) {
                m = save(
                    Mission(
                        id = id,
                        friend = o.optString("friend"),
                        title = o.optString("title"),
                        place = Destination(o.optString("name"), o.optString("address"), lat, lon),
                        colorIndex = o.optInt("color"),
                        description = o.optString("description"),
                    ),
                )
                changed++
            }
            done += id
            if (m != null) {
                val photo = seedImage(o, "photo", id, m.hasPhoto, done, openAsset) { Images.squareFrom(it) }
                val cover = seedImage(o, "cover", id, m.hasCover, done, openAsset) { Images.fitFrom(it) }
                if (photo != null || cover != null) {
                    save(m, newPhoto = photo, newCover = cover)
                    changed++
                }
            }
        }
        prefs.edit().putStringSet(KEY_SEEDED, done).apply()
        return changed
    }

    /** La imagen [key] de la misión [id] que trae la app, si aún no se puso nunca y la misión no tiene. */
    private fun seedImage(
        o: JSONObject,
        key: String,
        id: String,
        alreadyHas: Boolean,
        done: MutableSet<String>,
        openAsset: (String) -> InputStream?,
        decode: (InputStream) -> Bitmap?,
    ): Bitmap? {
        val path = o.optString(key).takeIf { it.isNotBlank() } ?: return null
        val mark = "$id#$key"
        if (mark in done) return null
        if (alreadyHas) {
            done += mark
            return null
        }
        val bmp = openAsset(path)?.use { runCatching { decode(it) }.getOrNull() } ?: return null
        done += mark
        return bmp
    }

    // ------------------------------------------------------------------ Disco

    private fun cached(cache: HashMap<String, Pair<Long, Bitmap>>, id: String, stamp: Long, file: File): Bitmap? {
        cache[id]?.let { (s, bmp) -> if (s == stamp) return bmp }
        val bmp = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() ?: return null
        cache[id] = stamp to bmp
        return bmp
    }

    private fun writeImage(file: File, bmp: Bitmap, quality: Int) {
        photoDir.mkdirs()
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
    }

    private fun photoFile(id: String) = File(photoDir, "$id.jpg")

    private fun coverFile(id: String) = File(photoDir, "$id-cover.jpg")

    private fun read(): List<Mission> {
        val arr = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val lat = o.optDouble("lat")
            val lon = o.optDouble("lon")
            val id = o.optString("id")
            if (lat.isNaN() || lon.isNaN() || id.isBlank()) return@mapNotNull null
            Mission(
                id = id,
                friend = o.optString("friend"),
                title = o.optString("title"),
                place = Destination(o.optString("name"), o.optString("address"), lat, lon),
                colorIndex = o.optInt("color"),
                photoStamp = o.optLong("photo"),
                description = o.optString("description"),
                coverStamp = o.optLong("cover"),
            )
        }
    }

    private fun write(list: List<Mission>) {
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("friend", m.friend)
                    .put("title", m.title)
                    .put("name", m.place.name)
                    .put("address", m.place.address)
                    .put("lat", m.place.lat)
                    .put("lon", m.place.lon)
                    .put("color", m.colorIndex)
                    .put("photo", m.photoStamp)
                    .put("description", m.description)
                    .put("cover", m.coverStamp),
            )
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
        _missions.value = list
    }

    companion object {
        private const val KEY = "missions"
        private const val KEY_SEEDED = "seeded"
        const val SEED_ASSET = "missions/seed.json"

        /** Distancia máxima para considerar que un destino es el sitio de una misión. */
        const val NEAR_METERS = 40.0

        fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(12)
    }
}
