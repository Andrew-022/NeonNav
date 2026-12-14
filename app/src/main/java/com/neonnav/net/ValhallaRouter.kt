package com.neonnav.net

import com.neonnav.geo.Geo
import com.neonnav.model.LatLon
import com.neonnav.model.Maneuver
import com.neonnav.model.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Cálculo de rutas con Valhalla (servidor público de FOSSGIS, datos de OpenStreetMap).
 * Devuelve las indicaciones ya redactadas en español, también las pensadas para la voz.
 */
object ValhallaRouter {
    private const val URL = "https://valhalla1.openstreetmap.de/route"

    suspend fun route(from: LatLon, to: LatLon, headingDeg: Double? = null): Route = withContext(Dispatchers.IO) {
        val origin = JSONObject().put("lat", from.lat).put("lon", from.lon).put("type", "break")
        if (headingDeg != null) {
            origin.put("heading", headingDeg.roundToInt() % 360)
            origin.put("heading_tolerance", 60)
        }
        val destination = JSONObject().put("lat", to.lat).put("lon", to.lon).put("type", "break")
        val body = JSONObject()
            .put("locations", JSONArray().put(origin).put(destination))
            .put("costing", "auto")
            .put("units", "kilometers")
            .put("language", "es-ES")
        val text = try {
            Http.postJson(URL, body.toString())
        } catch (e: HttpException) {
            val msg = runCatching { JSONObject(e.body).optString("error") }.getOrNull()
            throw IOException(if (!msg.isNullOrBlank()) "No hay ruta: $msg" else "Error del servidor de rutas (${e.code})")
        }
        parse(text)
    }

    fun parse(json: String): Route {
        val trip = JSONObject(json).getJSONObject("trip")
        val leg = trip.getJSONArray("legs").getJSONObject(0)
        val points = Geo.decodePolyline(leg.getString("shape"), 6)
        if (points.size < 2) throw IOException("Ruta vacía")
        val ms = leg.getJSONArray("maneuvers")
        val maneuvers = (0 until ms.length()).map { i ->
            val m = ms.getJSONObject(i)
            val names = m.optJSONArray("street_names")
            Maneuver(
                type = m.optInt("type"),
                instruction = es(m.optString("instruction")),
                verbalAlert = es(m.optString("verbal_transition_alert_instruction")).ifBlank { null },
                verbalPre = es(m.optString("verbal_pre_transition_instruction")).ifBlank { null },
                verbalPost = es(m.optString("verbal_post_transition_instruction")).ifBlank { null },
                streetNames = if (names == null) emptyList() else (0 until names.length()).map { names.getString(it) },
                beginShapeIndex = m.optInt("begin_shape_index").coerceIn(0, points.size - 1),
                endShapeIndex = m.optInt("end_shape_index").coerceIn(0, points.size - 1),
                lengthMeters = m.optDouble("length", 0.0) * 1000.0,
                timeSeconds = m.optDouble("time", 0.0),
                roundaboutExitCount = m.optInt("roundabout_exit_count", 0),
            )
        }
        if (maneuvers.isEmpty()) throw IOException("Ruta sin indicaciones")
        val summary = trip.getJSONObject("summary")
        return Route(points, maneuvers, summary.optDouble("length", 0.0) * 1000.0, summary.optDouble("time", 0.0))
    }

    private val ORDINAL_EXIT = Regex("""(salida \d+)\.º""")

    /** Pequeños retoques al español de Valhalla: "la salida 3.º" → "la salida 3.ª" (la voz dice "tercera"). */
    private fun es(text: String): String = ORDINAL_EXIT.replace(text) { "${it.groupValues[1]}.ª" }
}
