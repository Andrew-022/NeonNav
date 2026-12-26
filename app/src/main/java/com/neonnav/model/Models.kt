package com.neonnav.model

import com.neonnav.geo.Geo
import kotlin.math.abs

data class LatLon(val lat: Double, val lon: Double)

/**
 * Un sitio al que se puede ir (resultado de búsqueda, favorito, punto del mapa...).
 *
 * [googlePlaceId]: viene de la lista de Google. No se guarda en recientes, casa ni misiones: las
 * normas de Google solo dejan guardar su identificador, y su posición 30 días como mucho. A favoritos
 * sí va, pero solo con eso y el nombre que le pone el usuario (ver PlacesStore.Favorite).
 */
data class Destination(
    val name: String,
    val address: String,
    val lat: Double,
    val lon: Double,
    val googlePlaceId: String? = null,
) {
    /** Si se puede guardar en recientes, como casa o como misión (en favoritos, ver [googlePlaceId]). */
    val saveable: Boolean get() = googlePlaceId == null

    val latLon: LatLon get() = LatLon(lat, lon)

    fun sameSpot(other: Destination): Boolean =
        abs(lat - other.lat) < 1e-5 && abs(lon - other.lon) < 1e-5
}

/**
 * Dónde se quedó aparcado el coche al desconectar Android Auto, u otro vehículo al bajarte (ver Vehicle);
 * [savedAt] es la hora (System.currentTimeMillis).
 */
data class ParkedCar(val lat: Double, val lon: Double, val savedAt: Long) {
    val latLon: LatLon get() = LatLon(lat, lon)
}

/** Una maniobra de la ruta tal y como la devuelve Valhalla (tipos numéricos de Valhalla). */
data class Maneuver(
    val type: Int,
    val instruction: String,
    val verbalAlert: String?,
    val verbalPre: String?,
    val verbalPost: String?,
    val streetNames: List<String>,
    val beginShapeIndex: Int,
    val endShapeIndex: Int,
    val lengthMeters: Double,
    val timeSeconds: Double,
    val roundaboutExitCount: Int,
)

class Route(
    val points: List<LatLon>,
    val maneuvers: List<Maneuver>,
    val lengthMeters: Double,
    val durationSeconds: Double,
) {
    /** Distancia acumulada (m) desde el inicio hasta cada punto de la geometría. */
    val cumulative: DoubleArray = DoubleArray(points.size).also { acc ->
        for (i in 1 until points.size) acc[i] = acc[i - 1] + Geo.distance(points[i - 1], points[i])
    }

    val totalMeters: Double get() = if (cumulative.isEmpty()) 0.0 else cumulative[cumulative.size - 1]

    fun metersAt(shapeIndex: Int): Double =
        if (cumulative.isEmpty()) 0.0 else cumulative[shapeIndex.coerceIn(0, cumulative.size - 1)]

    /** Segmento (índice de su primer punto) en el que cae la distancia [meters] desde el inicio. */
    fun segmentAt(meters: Double): Int {
        if (points.size < 2) return 0
        var lo = 0
        var hi = points.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (cumulative[mid] <= meters) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** Punto de la ruta a [meters] del inicio (interpolado dentro de su segmento). */
    fun pointAt(meters: Double): LatLon {
        if (points.size < 2 || meters <= 0.0) return points.first()
        if (meters >= totalMeters) return points.last()
        val i = segmentAt(meters)
        val len = cumulative[i + 1] - cumulative[i]
        val t = if (len > 0) ((meters - cumulative[i]) / len).coerceIn(0.0, 1.0) else 0.0
        val a = points[i]
        val b = points[i + 1]
        return LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
    }

    /** El trozo de la ruta entre dos distancias desde el inicio, con los extremos interpolados. */
    fun slice(from: Double, to: Double): List<LatLon> {
        val a = from.coerceIn(0.0, totalMeters)
        val b = to.coerceIn(a, totalMeters)
        val out = ArrayList<LatLon>()
        out.add(pointAt(a))
        if (points.size >= 2) {
            for (k in segmentAt(a) + 1..segmentAt(b)) {
                if (cumulative[k] > a && cumulative[k] < b) out.add(points[k])
            }
        }
        out.add(pointAt(b))
        return out
    }
}

/**
 * Una misión: un amigo y un sitio fijo (su casa, el bar de siempre…), creada desde la app.
 * En el mapa se ve como un icono redondo con su foto o su inicial, en el color elegido.
 */
data class Mission(
    val id: String,
    val friend: String,
    /** Nombre de la misión; si está vacío se usa el nombre del sitio. */
    val title: String,
    val place: Destination,
    val colorIndex: Int,
    /** Cuándo se guardó la foto (0 si no tiene): cambia al cambiar la foto y así se refresca el icono. */
    val photoStamp: Long = 0L,
    /** Qué hay que hacer, en tono de videojuego (se lee en la ficha de la misión). */
    val description: String = "",
    /** Cuándo se guardó la portada, la imagen grande de la ficha (0 si no tiene). */
    val coverStamp: Long = 0L,
) {
    val hasPhoto: Boolean get() = photoStamp > 0L

    val hasCover: Boolean get() = coverStamp > 0L

    val displayTitle: String get() = title.ifBlank { place.name }

    val initial: String
        get() = friend.trim().let { if (it.isEmpty()) "?" else String(Character.toChars(it.codePointAt(0))).uppercase() }

    val color: Int get() = colorOf(colorIndex)

    /** El destino al que lleva la misión. */
    fun destination(): Destination = Destination(displayTitle, place.address, place.lat, place.lon)

    companion object {
        /** Colores de los iconos de misión: amarillo, azul, verde, naranja, rosa, morado y celeste. */
        val COLORS = intArrayOf(
            0xFFFFC83D.toInt(),
            0xFF3D9BFF.toInt(),
            0xFF3DDC84.toInt(),
            0xFFFF8A3D.toInt(),
            0xFFFF4FAE.toInt(),
            0xFFA66BFF.toInt(),
            0xFF75AADB.toInt(),
        )

        fun colorOf(index: Int): Int = COLORS[Math.floorMod(index, COLORS.size)]
    }
}
