package com.neonnav.geo

import com.neonnav.model.LatLon
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val EARTH_RADIUS = 6_371_008.8
    private const val METERS_PER_DEG_LAT = 111_320.0

    fun distance(a: LatLon, b: LatLon): Double = distance(a.lat, a.lon, b.lat, b.lon)

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS * asin(min(1.0, sqrt(h)))
    }

    /** Rumbo inicial de a hacia b, en grados desde el norte (0..360). */
    fun bearing(a: LatLon, b: LatLon): Double {
        val p1 = Math.toRadians(a.lat)
        val p2 = Math.toRadians(b.lat)
        val dl = Math.toRadians(b.lon - a.lon)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Interpola dos ángulos por el camino más corto. */
    fun lerpAngle(from: Double, to: Double, t: Double): Double {
        val delta = ((to - from + 540.0) % 360.0) - 180.0
        return (from + delta * t + 360.0) % 360.0
    }

    /** Cuánto se dobla el camino en su punto [index], en grados (a la derecha, positivo), mirando [meters] a cada lado. */
    fun bend(points: List<LatLon>, index: Int, meters: Double): Double {
        if (index <= 0 || index >= points.size - 1) return 0.0
        val turn = bearing(points[index], walk(points, index, meters, 1)) - bearing(walk(points, index, meters, -1), points[index])
        return (turn + 540.0) % 360.0 - 180.0
    }

    /** El punto que está a [meters] del punto [index], yendo por el camino hacia delante ([step] = 1) o hacia atrás (-1). */
    private fun walk(points: List<LatLon>, index: Int, meters: Double, step: Int): LatLon {
        var left = meters
        var i = index
        while (i + step in points.indices) {
            val a = points[i]
            val b = points[i + step]
            val d = distance(a, b)
            if (d >= left) return LatLon(a.lat + (b.lat - a.lat) * left / d, a.lon + (b.lon - a.lon) * left / d)
            left -= d
            i += step
        }
        return points[i]
    }

    data class Projection(val segment: Int, val t: Double, val point: LatLon, val distance: Double)

    /** Punto de la polilínea más cercano a [p], buscando solo entre los segmentos indicados. */
    fun nearestOnRoute(points: List<LatLon>, p: LatLon, fromSegment: Int, toSegment: Int): Projection? {
        if (points.size < 2) return null
        val lastSegment = points.size - 2
        val start = fromSegment.coerceIn(0, lastSegment)
        val end = toSegment.coerceIn(start, lastSegment)
        val mx = METERS_PER_DEG_LAT * cos(Math.toRadians(p.lat))
        val my = METERS_PER_DEG_LAT
        var best: Projection? = null
        for (i in start..end) {
            val a = points[i]
            val b = points[i + 1]
            val ax = (a.lon - p.lon) * mx
            val ay = (a.lat - p.lat) * my
            val dx = (b.lon - a.lon) * mx
            val dy = (b.lat - a.lat) * my
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 1e-9) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
            val px = ax + t * dx
            val py = ay + t * dy
            val d = sqrt(px * px + py * py)
            if (best == null || d < best.distance - 0.01) {
                best = Projection(i, t, LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t), d)
            }
        }
        return best
    }

    /** Decodifica una polilínea codificada (Valhalla usa precisión 6). */
    fun decodePolyline(encoded: String, precision: Int = 6): List<LatLon> {
        val factor = 10.0.pow(precision)
        val out = ArrayList<LatLon>(encoded.length / 4 + 1)
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            var shift = 0
            var result = 0L
            var b: Int
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            lat += if ((result and 1L) != 0L) (result shr 1).inv() else (result shr 1)
            if (index >= encoded.length) break
            shift = 0
            result = 0L
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            lon += if ((result and 1L) != 0L) (result shr 1).inv() else (result shr 1)
            out.add(LatLon(lat / factor, lon / factor))
        }
        return out
    }
}
