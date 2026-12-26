package com.neonnav.net

import com.neonnav.geo.Geo
import com.neonnav.model.LatLon
import com.neonnav.model.Maneuver
import com.neonnav.model.Route
import com.neonnav.net.ValhallaPhrases.Fork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Cálculo de rutas con Valhalla (servidor público de FOSSGIS, datos de OpenStreetMap).
 * Devuelve las indicaciones ya redactadas en español, también las pensadas para la voz (ver ValhallaPhrases).
 */
object ValhallaRouter {
    private const val URL = "https://valhalla1.openstreetmap.de/route"

    // Maniobras de Valhalla que pueden ser una bifurcación.
    private const val STAY_STRAIGHT = 22
    private const val STAY_RIGHT = 23
    private const val STAY_LEFT = 24
    private val BEARS = setOf(9, 16)
    private val TURNS = setOf(10, 11, 14, 15)
    private val TO_THE_LEFT = setOf(14, 15, 16, STAY_LEFT)

    /** Un cruce dobla el camino de golpe (en 20 m, unos 90°); un ramal de autopista se va curvando poco a poco. */
    private const val CORNER_METERS = 20.0
    private const val CORNER_DEGREES = 45.0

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
        val ms = leg.getJSONArray("maneuvers").let { all -> (0 until all.length()).map { all.getJSONObject(it) } }
        val forks = ms.mapIndexed { i, m -> fork(m, ms.getOrNull(i - 1), points) }
        val maneuvers = ms.mapIndexed { i, m ->
            fun phrase(key: String) = ValhallaPhrases.say(m.optString(key), forks[i], forks.getOrNull(i + 1))
            Maneuver(
                type = typeOf(m, forks[i]),
                instruction = phrase("instruction"),
                verbalAlert = phrase("verbal_transition_alert_instruction").ifBlank { null },
                verbalPre = phrase("verbal_pre_transition_instruction").ifBlank { null },
                verbalPost = phrase("verbal_post_transition_instruction").ifBlank { null },
                streetNames = names(m),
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

    private fun names(m: JSONObject): List<String> =
        m.optJSONArray("street_names")?.let { all -> (0 until all.length()).map { all.getString(it) } }.orEmpty()

    /**
     * Si la maniobra [m] es una bifurcación, de qué clase. En una autopista no se gira: lo que Valhalla da como un giro,
     * porque el ramal se curva enseguida (la GC-23, en Las Palmas), es ir por un lado. Que [previous] vaya por autopista
     * no basta: también lo dice si solo fue al principio y luego has salido a una calle, y ahí los giros lo son de verdad.
     */
    private fun fork(m: JSONObject, previous: JSONObject?, points: List<LatLon>): Fork? {
        val type = m.optInt("type")
        val fromMotorway = previous?.optBoolean("highway") == true
        val toMotorway = m.optBoolean("highway")
        val sameRoad = previous != null && names(previous).any { it in names(m) }
        val isFork = when (type) {
            STAY_STRAIGHT, STAY_RIGHT, STAY_LEFT -> true
            in BEARS -> fromMotorway
            in TURNS -> fromMotorway && (toMotorway || sameRoad) &&
                abs(Geo.bend(points, m.optInt("begin_shape_index"), CORNER_METERS)) < CORNER_DEGREES
            else -> false
        }
        return when {
            !isFork -> null
            // Del carril izquierdo solo se habla si la autopista sigue: en una carretera de doble sentido es el contrario.
            fromMotorway && (toMotorway || type !in TO_THE_LEFT) -> Fork.LANE
            else -> Fork.SIDE
        }
    }

    /** El tipo de la maniobra, que decide la flecha: en una bifurcación, nunca la de girar. */
    private fun typeOf(m: JSONObject, fork: Fork?): Int {
        val type = m.optInt("type")
        return when {
            fork == null || type == STAY_STRAIGHT -> type
            type in TO_THE_LEFT -> STAY_LEFT
            else -> STAY_RIGHT
        }
    }
}
