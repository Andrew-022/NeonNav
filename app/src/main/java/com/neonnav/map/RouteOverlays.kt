package com.neonnav.map

import com.neonnav.geo.Geo
import com.neonnav.model.LatLon
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Cuentas de los dos detalles del minimapa de GTA VI, separadas del mapa para poder probarlas:
 * la ruta que se difumina junto a la flecha y el punto del destino pegado al borde.
 */
object RouteOverlays {
    /**
     * Medidas del difuminado en pantalla (dp a lo largo de la ruta, desde el centro de la flecha),
     * sacadas de las capturas del juego: transparente hasta el borde del círculo de la flecha y
     * opaca a unas cuatro veces su radio. El círculo de nuestra flecha mide 18,5 dp de radio.
     */
    const val FADE_CLEAR_DP = 15f
    const val FADE_SOLID_DP = 78f

    /**
     * Capas del resto de la ruta (fuente "route", lo que va tras el tramo cercano) que se pintan
     * medio transparentes. Mientras se navega acaban en recto: donde empieza ese resto, su punta
     * redonda se montaría sobre el tramo cercano y allí se vería más clara.
     */
    val SEE_THROUGH_ROUTE_LAYERS = listOf("route-glow", "route-core")

    /** Hueco entre el punto del destino y el borde de la zona libre del mapa (radio + aro + margen). */
    const val EDGE_INSET_DP = 17f

    /** El punto del borde: radio y aro (como el punto del destino del mapa) y zona para tocarlo. */
    const val EDGE_DOT_RADIUS_DP = 9f
    const val EDGE_DOT_RING_DP = 2.5f
    const val EDGE_DOT_TOUCH_DP = 44f

    /** Distancia en pantalla a la que se mira la línea recta hacia el destino para sacar su dirección. */
    const val EDGE_PROBE_DP = 40f

    /**
     * La N del norte en el borde: radio (el del punto del destino con su aro, como en el minimapa
     * del juego, donde miden lo mismo) y tamaño de la letra (su alto es el 40 % del círculo).
     */
    const val NORTH_RADIUS_DP = EDGE_DOT_RADIUS_DP + EDGE_DOT_RING_DP
    const val NORTH_TEXT_DP = 13f

    private const val METERS_PER_DEG_LAT = 111_320.0

    /** Paradas del degradado del tramo cercano, en fracción de su largo (para ["line-progress"]). */
    data class FadeStops(val clear: Double, val solid: Double)

    /**
     * El tramo cercano mide [nearMeters]; la ruta es transparente hasta [clearMeters] y opaca
     * desde [solidMeters]. Devuelve paradas siempre crecientes y dentro de 0..1.
     */
    fun fadeStops(nearMeters: Double, clearMeters: Double, solidMeters: Double): FadeStops {
        if (nearMeters <= 0.0) return FadeStops(0.0, 1.0)
        val clear = (clearMeters / nearMeters).coerceIn(0.0, 0.98)
        val solid = (solidMeters / nearMeters).coerceIn(clear + 0.01, 1.0)
        return FadeStops(clear, solid)
    }

    /**
     * El mismo color, pero transparente ("rgba(r,g,b,0)"). El degradado va de este al color
     * del tema: si fuera desde negro transparente, los tonos intermedios saldrían oscuros en
     * los renderizadores que mezclan sin premultiplicar.
     */
    fun transparent(css: String): String {
        val c = css.trim().lowercase()
        val rgb = runCatching {
            when {
                c.startsWith("#") && (c.length == 7 || c.length == 9) -> listOf(1, 3, 5).map { c.substring(it, it + 2).toInt(16) }
                c.startsWith("#") && (c.length == 4 || c.length == 5) -> listOf(1, 2, 3).map { c.substring(it, it + 1).repeat(2).toInt(16) }
                c.startsWith("rgb") -> c.substringAfter("(").substringBefore(")").split(",").take(3)
                    .map { it.trim().toDouble().toInt().coerceIn(0, 255) }
                else -> null
            }
        }.getOrNull()
        return if (rgb == null || rgb.size < 3) "rgba(0,0,0,0)" else "rgba(${rgb[0]},${rgb[1]},${rgb[2]},0)"
    }

    data class ScreenPoint(val x: Float, val y: Float)

    /** Rectángulo de pantalla (en píxeles) donde puede ir el punto del destino. */
    data class Frame(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun contains(p: ScreenPoint) = p.x in left..right && p.y in top..bottom
    }

    /** Hueco máximo (dp) entre la zona libre del coche y el borde que se considera solo un margen. */
    const val CAR_EDGE_SNAP_DP = 48f

    /** Margen de más en los bordes del coche que se deducen (Android Auto no los da). */
    const val CAR_EDGE_EXTRA_DP = 12f

    /** Alto que se reserva abajo a la izquierda para la tarjeta del viaje (llegada, km). */
    const val CAR_TRIP_CARD_DP = 110f

    /**
     * Zonas del coche por cuyo borde va el punto del destino (su unión).
     *
     * Android Auto da una zona visible (left..bottom) centrada en lo que se ve de la pantalla,
     * para que la flecha quede en medio: con las tarjetas a la izquierda, deja el mismo hueco a la
     * derecha aunque allí haya mapa, y también deja fuera la franja de arriba entera aunque la
     * tarjeta de las indicaciones solo tape la izquierda. Así que lo que se ve de la pantalla se
     * deduce de su centro (y llega hasta el borde de la superficie, [width] x [height]); a la
     * derecha de las tarjetas se llega arriba y abajo, y entre ellas, hasta el borde de la
     * izquierda (sin la tarjeta del viaje, abajo, que la zona visible no cuenta). Los huecos de
     * menos de [snap] son solo márgenes.
     */
    fun carEdgeFrames(
        width: Float, height: Float,
        left: Float, top: Float, right: Float, bottom: Float,
        snap: Float, extra: Float, tripCard: Float,
    ): List<Frame> {
        val cx = (left + right) / 2f
        var x0 = max(0f, 2 * cx - width)
        var x1 = min(width, 2 * cx)
        if (x0 > 0f) x0 = min(left, x0 + extra)
        if (x1 < width) x1 = max(right, x1 - extra)
        val t = if (top <= snap) 0f else top
        val atBottom = height - bottom <= snap
        val b = if (atBottom) height else bottom
        if (left - x0 <= snap) return listOf(Frame(x0, t, x1, b))
        // Tarjetas a la izquierda: a su derecha, de arriba abajo; entre ellas, hasta el borde.
        val frames = mutableListOf(Frame(left, 0f, x1, b))
        val between = if (atBottom) b - tripCard else b
        if (between > t) frames += Frame(x0, t, x1, between)
        return frames
    }

    /**
     * Un punto a [meters] de [from] por la línea recta del mapa hacia [to] (o [to] si está más
     * cerca). La recta del mapa es recta en Mercator, que es lo que se ve en pantalla.
     */
    fun towards(from: LatLon, to: LatLon, meters: Double): LatLon {
        val d = Geo.distance(from, to)
        if (d <= meters || d < 1e-6) return to
        val f = meters / d
        val y = mercatorY(from.lat) + (mercatorY(to.lat) - mercatorY(from.lat)) * f
        return LatLon(Math.toDegrees(2 * atan(exp(y)) - PI / 2), from.lon + (to.lon - from.lon) * f)
    }

    private fun mercatorY(lat: Double) = ln(tan(PI / 4 + Math.toRadians(lat) / 2))

    /** Un punto a [meters] al norte de [from], por su meridiano (que en el mapa es una recta). */
    fun northOf(from: LatLon, meters: Double): LatLon =
        LatLon(min(from.lat + meters / METERS_PER_DEG_LAT, 89.9), from.lon)

    /**
     * Un punto a [length] píxeles de [origin] hacia el rumbo [bearing] (grados, 0 = norte), con el
     * mapa girado [cameraBearing] grados. Da la dirección cuando proyectar unos metros no sirve
     * (con el mapa muy alejado).
     */
    fun towardsBearing(origin: ScreenPoint, bearing: Double, cameraBearing: Double, length: Float = 40f): ScreenPoint {
        val rel = Math.toRadians(bearing - cameraBearing)
        return ScreenPoint(origin.x + length * sin(rel).toFloat(), origin.y - length * cos(rel).toFloat())
    }

    /**
     * Dónde va la N del norte: en el borde de [frames] (menos [inset]), en la recta que sale de
     * [origin] (la flecha) hacia el norte y pasa por [probe]. Como el punto del destino, pero no se
     * esconde nunca: siempre está en el borde.
     */
    fun northSpot(frames: List<Frame>, inset: Float, origin: ScreenPoint, probe: ScreenPoint): ScreenPoint? =
        destinationSpot(frames, inset, origin, probe, dest = null)

    /**
     * Zonas del móvil por cuyo borde van el punto del destino y la N (su unión): [free], lo que no
     * tapan los paneles, salvo los tramos del borde izquierdo y del derecho que tapan [left] y
     * [right] (la pestaña de misiones y los botones de la derecha; null si no se ven), con [gap] de
     * margen. Allí, el punto se corre por el borde hasta donde no tapa nada. [inset] es el hueco al
     * borde de [destinationSpot].
     */
    fun phoneEdgeFrames(free: Frame, left: Frame?, right: Frame?, gap: Float, inset: Float): List<Frame> {
        // Todo menos las líneas de los lados: lo que se ve, y los bordes de arriba y de abajo.
        val frames = mutableListOf(Frame(free.left + 1f, free.top, free.right - 1f, free.bottom))
        // Los lados, por tramos (lo de encima y lo de debajo de lo que los tapa), en tiras estrechas
        // que solo tocan su borde. Cada tira sobresale [inset] porque destinationSpot se lo quita.
        val strip = 2 * inset + 1f
        fun side(x0: Float, x1: Float, block: Frame?) {
            val top = free.top + inset
            val bottom = free.bottom - inset
            val spans = if (block == null) listOf(top to bottom) else listOf(top to block.top - gap, block.bottom + gap to bottom)
            for ((y0, y1) in spans) if (y1 >= y0) frames += Frame(x0, y0 - inset, x1, y1 + inset)
        }
        side(free.left, free.left + strip, left)
        side(free.right - strip, free.right, right)
        return frames
    }

    /**
     * Dónde va el punto del destino, como el minimapa de GTA: en el borde de [frame] (menos
     * [inset]), en la línea recta que sale de la flecha hacia el destino. null si el destino se ve.
     *
     * [origin] es la flecha en pantalla, [probe] un punto a pocos metros de ella por esa recta y
     * [dest] el destino en pantalla (null si no se puede proyectar). La dirección sale siempre de
     * [probe]: el destino puede quedar detrás de la cámara, y entonces su proyección sale en
     * espejo, al otro lado de la pantalla. Por eso solo se da por visible si está del mismo lado.
     */
    fun destinationSpot(frame: Frame, inset: Float, origin: ScreenPoint, probe: ScreenPoint, dest: ScreenPoint?): ScreenPoint? =
        destinationSpot(listOf(frame), inset, origin, probe, dest)

    /**
     * Igual, con la zona hecha de varios rectángulos (el coche, con sus tarjetas): el punto va al
     * borde de lo que se ve, y si allí hay una tarjeta, se corre por el borde hasta donde no la hay.
     */
    fun destinationSpot(frames: List<Frame>, inset: Float, origin: ScreenPoint, probe: ScreenPoint, dest: ScreenPoint?): ScreenPoint? {
        if (frames.isEmpty()) return null
        val dx = probe.x - origin.x
        val dy = probe.y - origin.y
        if (!dx.isFinite() || !dy.isFinite() || hypot(dx, dy) < 1e-3f) return null
        if (dest != null && dest.x.isFinite() && dest.y.isFinite()) {
            val ahead = (dest.x - origin.x) * dx + (dest.y - origin.y) * dy > 0f
            if (ahead && frames.any { it.contains(dest) }) return null
        }
        val outer = Frame(frames.minOf { it.left }, frames.minOf { it.top }, frames.maxOf { it.right }, frames.maxOf { it.bottom })
        val p = edgePoint(outer.left + inset, outer.top + inset, outer.right - inset, outer.bottom - inset, origin.x, origin.y, dx, dy)
            ?: return null
        return if (frames.size == 1) p else nearestFreeEdgePoint(frames, inset, outer, p)
    }

    /**
     * El punto del borde de [outer] (menos [inset]) más cercano a [p] que no tapa ninguna
     * tarjeta, es decir, que queda dentro de alguna de [frames] (menos [inset]). [p] si ya lo está.
     */
    fun nearestFreeEdgePoint(frames: List<Frame>, inset: Float, outer: Frame, p: ScreenPoint): ScreenPoint {
        val l = outer.left + inset
        val t = outer.top + inset
        val r = outer.right - inset
        val b = outer.bottom - inset
        val free = frames.map { Frame(it.left + inset, it.top + inset, it.right - inset, it.bottom - inset) }
            .filter { it.right >= it.left && it.bottom >= it.top }
        if (free.isEmpty() || free.any { it.contains(p) }) return p
        var best = p
        var bestDist = Float.MAX_VALUE
        fun consider(x: Float, y: Float) {
            val d = hypot(x - p.x, y - p.y)
            if (d < bestDist) {
                bestDist = d
                best = ScreenPoint(x, y)
            }
        }
        for (f in free) {
            if (l in f.left..f.right) consider(l, p.y.coerceIn(f.top, f.bottom))
            if (r in f.left..f.right) consider(r, p.y.coerceIn(f.top, f.bottom))
            if (t in f.top..f.bottom) consider(p.x.coerceIn(f.left, f.right), t)
            if (b in f.top..f.bottom) consider(p.x.coerceIn(f.left, f.right), b)
        }
        return best
    }

    /**
     * Dónde va el punto del destino cuando no cabe en pantalla: en el borde del rectángulo
     * (left, top, right, bottom), siguiendo la dirección (dx, dy) desde (ox, oy), como el
     * minimapa del juego. null si el rectángulo o la dirección no sirven.
     */
    fun edgePoint(
        left: Float, top: Float, right: Float, bottom: Float,
        ox: Float, oy: Float, dx: Float, dy: Float,
    ): ScreenPoint? {
        if (right <= left || bottom <= top) return null
        val len = hypot(dx, dy)
        if (len < 1e-4f || len.isNaN()) return null
        val ux = dx / len
        val uy = dy / len
        val cx = ox.coerceIn(left, right)
        val cy = oy.coerceIn(top, bottom)
        var k = Float.MAX_VALUE
        if (ux > 1e-6f) k = min(k, (right - cx) / ux) else if (ux < -1e-6f) k = min(k, (left - cx) / ux)
        if (uy > 1e-6f) k = min(k, (bottom - cy) / uy) else if (uy < -1e-6f) k = min(k, (top - cy) / uy)
        if (k == Float.MAX_VALUE) return null
        return ScreenPoint((cx + ux * k).coerceIn(left, right), (cy + uy * k).coerceIn(top, bottom))
    }
}
