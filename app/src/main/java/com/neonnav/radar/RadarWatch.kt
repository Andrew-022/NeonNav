package com.neonnav.radar

import com.neonnav.geo.Geo
import com.neonnav.model.LatLon
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * El avisador de radares: con cada posición dice si hay que avisar de alguno, como los avisadores
 * de los navegadores (en España avisar de radares es legal; los detectores, no).
 *
 * - Se avisa de un radar que está delante (a menos de 45° de tu rumbo), en tu sentido de la marcha
 *   (los de autopista vigilan una sola calzada) y a unos 22 segundos o menos (entre 250 y 900 m).
 *   Por debajo de 15 km/h no se avisa de ninguno nuevo.
 * - Unos 6 segundos antes de pasar por su lado hay un segundo aviso ([Event.Near]), que solo suena.
 * - El aviso dura hasta pasarlo: cuando te alejas después de haber estado al lado, cuando queda
 *   detrás o cuando te desvías.
 * - El radar de tramo se avisa igual al llegar a su inicio. Desde ahí hasta su fin se lleva tu
 *   velocidad media, que es lo que mide. Si en su fin empieza otro tramo en tu sentido, se sigue
 *   con el nuevo sin pararse.
 *
 * No depende de Android: se prueba con viajes inventados (RadarWatchTest).
 */
class RadarWatch(private val radars: List<Radar>) {

    data class Warning(
        val radar: Radar,
        /** Metros hasta el radar; dentro de un tramo, los que quedan de él (aproximados). */
        val distance: Double,
        /** Dentro de un tramo: desde su radar de inicio hasta el de fin. */
        val inSection: Boolean,
        /** Velocidad media en el tramo (km/h), en cuanto hay recorrido para calcularla. */
        val averageKmh: Int?,
        /** Vas por encima del límite (dentro de un tramo: la media). */
        val over: Boolean,
    )

    sealed interface Event {
        /** Empieza el aviso de un radar fijo o del inicio de un tramo. */
        data class Ahead(val radar: Radar, val distance: Double) : Event

        /** Estás a punto de pasar por el radar (o por el inicio del tramo) del que ya se avisó. */
        data class Near(val radar: Radar, val distance: Double) : Event

        /** Se ha pasado el fin de un tramo. [radar] es su inicio (con su límite). */
        data class SectionEnd(val radar: Radar, val averageKmh: Int?) : Event
    }

    /** Lo que sale de cada posición: el aviso de ahora, si empieza o acaba algo y qué decir. */
    data class Update(val warning: Warning?, val event: Event?, val speech: String?)

    private class Run(val start: Radar, val end: Radar?, val startMs: Long, var lat: Double, var lon: Double) {
        var meters = 0.0
        var closestEnd = Double.MAX_VALUE
        var warnedOver = false
    }

    private var active: Radar? = null
    private var closest = Double.MAX_VALUE
    private var nearDone = false
    private var run: Run? = null
    private val passedAt = HashMap<String, Long>()

    /**
     * Una posición nueva: [heading] en grados, [speed] en m/s y [nowMs] de un reloj que no salte
     * (el de las lecturas GPS).
     */
    fun update(lat: Double, lon: Double, heading: Double, speed: Double, nowMs: Long): Update {
        run?.let { return inSection(it, lat, lon, heading, speed, nowMs) }
        active?.let { r ->
            val d = Geo.distance(lat, lon, r.lat, r.lon)
            closest = min(closest, d)
            when (leaving(r, d, closest, lat, lon, heading, speed)) {
                Leave.STAY -> {
                    val near = !nearDone && d <= near(speed)
                    if (near) nearDone = true
                    return Update(Warning(r, d, false, null, over(speed, r.limit)), if (near) Event.Near(r, d) else null, null)
                }
                Leave.PASSED -> {
                    passedAt[r.id] = nowMs
                    active = null
                    if (r.kind == Radar.Kind.SECTION_START) return startSection(r, lat, lon, nowMs)
                }
                Leave.AWAY -> active = null
            }
        }
        if (speed < MIN_SPEED) return NONE
        val reach = reach(speed)
        // Con los de toda España (miles), primero se descartan los que están lejos por la latitud o
        // la longitud, que es casi gratis; la distancia de verdad solo se calcula para los cercanos.
        val maxDLat = reach / METERS_PER_DEGREE + 0.001
        val maxDLon = maxDLat / max(0.2, cos(Math.toRadians(lat)))
        var best: Radar? = null
        var bestD = Double.MAX_VALUE
        for (r in radars) {
            if (abs(r.lat - lat) > maxDLat || abs(r.lon - lon) > maxDLon) continue
            if (r.kind == Radar.Kind.SECTION_END) continue
            val passed = passedAt[r.id]
            if (passed != null && nowMs - passed < COOLDOWN_MS) continue
            val d = Geo.distance(lat, lon, r.lat, r.lon)
            if (d > reach || d >= bestD) continue
            if (!facing(r, heading) || !ahead(lat, lon, r, d, heading)) continue
            best = r
            bestD = d
        }
        val r = best ?: return NONE
        active = r
        closest = bestD
        // Si el primero ya sale tarde (al entrar en su calle, por ejemplo), el segundo le pisaría la frase.
        nearDone = bestD < near(speed) + speed * 5.0
        return Update(Warning(r, bestD, false, null, over(speed, r.limit)), Event.Ahead(r, bestD), speech(r, bestD))
    }

    private enum class Leave { STAY, PASSED, AWAY }

    private fun leaving(r: Radar, d: Double, closest: Double, lat: Double, lon: Double, heading: Double, speed: Double): Leave = when {
        // Ya estuviste a su lado y te alejas.
        closest < PASS_NEAR && d > closest + 15.0 -> Leave.PASSED
        // Ha quedado detrás (van al borde de la carretera, a veces a unas decenas de metros).
        d < 300.0 && speed >= MIN_SPEED && angle(bearing(lat, lon, r), heading) > 100.0 -> Leave.PASSED
        // Te has desviado o has dado la vuelta.
        d > reach(speed) + 400.0 || (speed >= MIN_SPEED && !facing(r, heading)) -> Leave.AWAY
        else -> Leave.STAY
    }

    private fun startSection(start: Radar, lat: Double, lon: Double, nowMs: Long): Update {
        val r = Run(start, endOf(start), nowMs, lat, lon)
        run = r
        return Update(sectionWarning(r, null), null, null)
    }

    private fun endOf(start: Radar): Radar? =
        radars.firstOrNull { it.kind == Radar.Kind.SECTION_END && it.section != null && it.section == start.section }

    /** El inicio de otro tramo en el fin [end] de este y en tu sentido, si lo hay. */
    private fun nextSection(end: Radar, heading: Double, nowMs: Long): Radar? = radars.firstOrNull { s ->
        s.kind == Radar.Kind.SECTION_START && s.section != end.section &&
            abs(s.lat - end.lat) < 0.001 && Geo.distance(end.lat, end.lon, s.lat, s.lon) <= CHAIN_NEAR &&
            facing(s, heading) && passedAt[s.id].let { it == null || nowMs - it >= COOLDOWN_MS }
    }

    private fun inSection(r: Run, lat: Double, lon: Double, heading: Double, speed: Double, nowMs: Long): Update {
        val step = Geo.distance(r.lat, r.lon, lat, lon)
        if (step < MAX_STEP) r.meters += step
        r.lat = lat
        r.lon = lon
        val seconds = (nowMs - r.startMs) / 1000.0
        val average = if (seconds >= 10.0 && r.meters >= 150.0) (r.meters / seconds * 3.6).roundToInt() else null
        val end = r.end
        var finished = r.meters > (r.start.length ?: DEFAULT_SECTION) + 1500.0 || seconds > MAX_SECTION_SECONDS
        var passedEnd = false
        if (end != null) {
            val d = Geo.distance(lat, lon, end.lat, end.lon)
            r.closestEnd = min(r.closestEnd, d)
            if (d > r.closestEnd + 800.0) {
                // Te has salido del tramo antes de su fin: se deja sin decir nada.
                run = null
                return NONE
            }
            if (leaving(end, d, r.closestEnd, lat, lon, heading, speed) == Leave.PASSED) {
                finished = true
                passedEnd = true
            }
        }
        if (finished) {
            run = null
            end?.let { passedAt[it.id] = nowMs }
            val said = average?.let { "Fin del tramo, media de $it kilómetros por hora." } ?: "Fin del tramo."
            // Tramos seguidos (el fin de uno es el inicio del siguiente): se lleva ya la media del
            // nuevo, sin esperar a su aviso, que a mucha velocidad llegaría con el inicio ya pasado.
            val next = if (passedEnd && end != null) nextSection(end, heading, nowMs) else null
            if (next != null) {
                passedAt[next.id] = nowMs
                val n = Run(next, endOf(next), nowMs, lat, lon)
                run = n
                val limit = next.limit?.let { ", límite $it" } ?: ""
                return Update(sectionWarning(n, null), Event.SectionEnd(r.start, average), "$said Empieza otro tramo$limit.")
            }
            return Update(null, Event.SectionEnd(r.start, average), said)
        }
        val limit = r.start.limit
        var speech: String? = null
        if (average != null && limit != null && average > limit && !r.warnedOver && r.meters >= 500.0) {
            r.warnedOver = true
            speech = "Tu media en el tramo pasa de $limit."
        }
        return Update(sectionWarning(r, average), null, speech)
    }

    private fun sectionWarning(r: Run, average: Int?): Warning {
        val limit = r.start.limit
        val left = max(0.0, (r.start.length ?: DEFAULT_SECTION) - r.meters)
        return Warning(r.start, left, true, average, average != null && limit != null && average > limit)
    }

    private fun facing(r: Radar, heading: Double): Boolean = r.dirs.isEmpty() || r.dirs.any { angle(it, heading) <= SAME_WAY }

    /**
     * Delante y cerca de tu línea de marcha: a menos de 45° y, de lado, a menos de un cuarto de la
     * distancia (150 m a 600 m). Así no salta el de una carretera paralela, y sí el de la tuya
     * aunque haga una curva suave.
     */
    private fun ahead(lat: Double, lon: Double, r: Radar, d: Double, heading: Double): Boolean {
        if (d < 40.0) return true
        val off = angle(bearing(lat, lon, r), heading)
        return off <= AHEAD && d * sin(Math.toRadians(off)) <= max(40.0, d * 0.25)
    }

    private fun bearing(lat: Double, lon: Double, r: Radar): Double = Geo.bearing(LatLon(lat, lon), LatLon(r.lat, r.lon))

    /** Por encima del límite en km/h enteros, como se ve en un velocímetro: a 100,1 km/h no se pasa de 100. */
    private fun over(speed: Double, limit: Int?): Boolean = limit != null && (speed * 3.6).roundToInt() > limit

    companion object {
        /** Por debajo de esta velocidad (m/s, unos 15 km/h) no se avisa de radares nuevos. */
        const val MIN_SPEED = 4.2

        /** Grados entre tu rumbo y la dirección al radar para contarlo "delante". */
        private const val AHEAD = 45.0

        /** Grados entre tu rumbo y el sentido que vigila el radar. */
        private const val SAME_WAY = 50.0

        /** A menos de esto (m) ya has pasado por su lado. */
        private const val PASS_NEAR = 60.0

        /** Un tramo empieza donde acaba otro si su inicio está a menos de esto (m) del fin del otro. */
        private const val CHAIN_NEAR = 80.0

        /** Un mismo radar no se repite en 5 minutos (el GPS a veces salta). */
        private const val COOLDOWN_MS = 300_000L

        /** Un salto más largo entre dos posiciones no cuenta para la media (GPS perdido). */
        private const val MAX_STEP = 500.0

        /** Metros que hay en un grado de latitud (para descartar rápido los radares lejanos). */
        private const val METERS_PER_DEGREE = 111_000.0

        private const val DEFAULT_SECTION = 3000.0
        private const val MAX_SECTION_SECONDS = 1800.0

        private val NONE = Update(null, null, null)

        /** Hasta dónde se avisa: unos 22 segundos a tu velocidad, entre 250 y 900 m. */
        fun reach(speed: Double): Double = (speed * 22.0).coerceIn(250.0, 900.0)

        /** Desde dónde estás a punto de pasarlo: unos 6 segundos a tu velocidad, entre 60 y 200 m. */
        fun near(speed: Double): Double = (speed * 6.0).coerceIn(60.0, 200.0)

        /** Diferencia entre dos rumbos, de 0 a 180 grados. */
        fun angle(a: Double, b: Double): Double {
            val d = abs((a - b) % 360.0)
            return if (d > 180.0) 360.0 - d else d
        }

        /** Lo que se dice al empezar el aviso: "Radar a 500 metros, límite 100." */
        fun speech(r: Radar, distance: Double): String {
            val what = if (r.kind == Radar.Kind.SECTION_START) "Radar de tramo" else "Radar"
            val limit = r.limit?.let { ", límite $it" } ?: ""
            return "$what a ${spokenMeters(distance)} metros$limit."
        }

        /** Los metros redondeados a 50 (a 10 si está cerca). */
        fun spokenMeters(m: Double): Int = if (m >= 150.0) (m / 50.0).roundToInt() * 50 else max(10, (m / 10.0).roundToInt() * 10)
    }
}
