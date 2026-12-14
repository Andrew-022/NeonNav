package com.neonnav.model

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Una caja del mapa (grados): lo que se ve en pantalla, la zona donde buscar o lo que ocupa un municipio. */
data class Bounds(val south: Double, val west: Double, val north: Double, val east: Double) {

    val center: LatLon get() = LatLon((south + north) / 2, (west + east) / 2)

    /** Medio alto y medio ancho, en metros. */
    val halfHeightMeters: Double get() = (north - south) / 2 * M_PER_DEG
    val halfWidthMeters: Double get() = (east - west) / 2 * M_PER_DEG * cos(Math.toRadians(center.lat)).coerceAtLeast(0.01)

    fun contains(p: LatLon): Boolean = p.lat in south..north && p.lon in west..east

    /** Si [other] queda entera dentro de esta caja. */
    fun contains(other: Bounds): Boolean =
        other.south >= south && other.north <= north && other.west >= west && other.east <= east

    /**
     * La misma caja, [factor] veces más alta y más ancha, con el mismo centro; cada medio lado, como
     * mucho [maxHalfMeters].
     */
    fun scaled(factor: Double, maxHalfMeters: Double = Double.MAX_VALUE): Bounds {
        val c = center
        val halfH = min(halfHeightMeters * factor, maxHalfMeters)
        val halfW = min(halfWidthMeters * factor, maxHalfMeters)
        return around(c, halfH, halfW)
    }

    companion object {
        private const val M_PER_DEG = 111_320.0

        /** Una caja de 2 × [halfHeightMeters] de alto y 2 × [halfWidthMeters] de ancho centrada en [center]. */
        fun around(center: LatLon, halfHeightMeters: Double, halfWidthMeters: Double = halfHeightMeters): Bounds {
            val dLat = halfHeightMeters / M_PER_DEG
            val dLon = halfWidthMeters / (M_PER_DEG * cos(Math.toRadians(center.lat)).coerceAtLeast(0.01))
            return Bounds(center.lat - dLat, center.lon - dLon, center.lat + dLat, center.lon + dLon)
        }

        /** La caja que contiene todos los [points] (null si no hay ninguno). */
        fun of(points: List<LatLon>): Bounds? {
            if (points.isEmpty()) return null
            var s = points[0].lat
            var n = s
            var w = points[0].lon
            var e = w
            for (p in points) {
                s = min(s, p.lat)
                n = max(n, p.lat)
                w = min(w, p.lon)
                e = max(e, p.lon)
            }
            return Bounds(s, w, n, e)
        }
    }
}
