package com.neonnav.radar

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject

/** Un radar fijo, o el principio o el final de un radar de tramo. */
data class Radar(
    val id: String,
    val lat: Double,
    val lon: Double,
    val kind: Kind,
    /** Límite de velocidad (km/h), o null si no se sabe. */
    val limit: Int?,
    /** Rumbos (grados) de la marcha que vigila; vacío = cualquiera. Dos rumbos: los dos sentidos. */
    val dirs: List<Double>,
    /** Carretera y punto, para enseñar: "GC-1 · km 15,3". */
    val label: String,
    /** El tramo al que pertenece (su inicio y su fin llevan el mismo). */
    val section: String? = null,
    /** Largo del tramo en metros (solo en el inicio). */
    val length: Double? = null,
) {
    enum class Kind { FIXED, SECTION_START, SECTION_END }
}

/**
 * Los radares de assets/radars.json: los fijos y de tramo de toda España. Salen de las listas
 * oficiales de la DGT y de OpenStreetMap (los de ayuntamientos, Cataluña y el País Vasco, que la DGT
 * no publica). Ver el LEEME.
 */
object Radars {
    private const val TAG = "NeonNavRadar"

    fun load(context: Context): List<Radar> = try {
        val t0 = SystemClock.elapsedRealtime()
        parse(context.assets.open("radars.json").bufferedReader().use { it.readText() })
            .also { Log.i(TAG, "Radares: ${it.size}, leídos en ${SystemClock.elapsedRealtime() - t0} ms") }
    } catch (e: Exception) {
        Log.w(TAG, "No se pudieron leer los radares", e)
        emptyList()
    }

    fun parse(json: String): List<Radar> {
        val list = JSONObject(json).getJSONArray("radars")
        return (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val dirs = o.optJSONArray("dirs")
            Radar(
                id = o.getString("id"),
                lat = o.getDouble("lat"),
                lon = o.getDouble("lon"),
                kind = when (o.getString("kind")) {
                    "section_start" -> Radar.Kind.SECTION_START
                    "section_end" -> Radar.Kind.SECTION_END
                    else -> Radar.Kind.FIXED
                },
                limit = o.optInt("limit", 0).takeIf { it > 0 },
                dirs = if (dirs == null) emptyList() else (0 until dirs.length()).map { dirs.getDouble(it) },
                label = o.optString("label"),
                section = o.optString("section").ifEmpty { null },
                length = o.optDouble("length").takeIf { !it.isNaN() },
            )
        }
    }
}
