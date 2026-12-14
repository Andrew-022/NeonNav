package com.neonnav.map

import kotlin.math.max
import kotlin.math.min

/**
 * Las barras de vida, blindaje y estamina del radar de GTA V (verde, azul y amarilla), bajo el mapa
 * del coche con ese estilo. Las medidas y los colores salen de una captura del juego: una franja
 * oscura y, dentro, la verde de media anchura y la azul y la amarilla de un cuarto cada una, con un
 * hueco entre ellas. Son rectángulos de colores dibujados aquí, no gráficos del juego.
 */
object HealthBars {
    /** El estilo con el que salen (themes.json). */
    const val THEME_ID = "gta5"

    /**
     * Alto de toda la franja, margen de la franja alrededor de las barras y hueco entre ellas (dp).
     * En la captura, la barra mide algo más de la mitad de la franja, y el margen y el hueco, unos
     * dos quintos de la barra.
     */
    const val BAND_DP = 18f
    const val PAD_DP = 4f
    const val GAP_DP = 4f

    /** Colores medidos de la captura: vida, blindaje y estamina; la franja, negra al 60 %. */
    const val GREEN = 0xFF5AA956.toInt()
    const val BLUE = 0xFF4899BF.toInt()
    const val YELLOW = 0xFFC49E37.toInt()
    const val BAND = 0x99000000.toInt()

    /** Las tres barras, de izquierda a derecha: su color y lo que ocupan del ancho (sin los huecos). */
    val COLORS = intArrayOf(GREEN, BLUE, YELLOW)
    private val SHARES = floatArrayOf(0.5f, 0.25f, 0.25f)

    /** Salen con el tema [themeId] pintado si están activadas ([on], en Ajustes): solo con GTA V. */
    fun shownWith(themeId: String, on: Boolean): Boolean = on && themeId == THEME_ID

    data class Span(val left: Float, val right: Float)

    /** Dónde va cada barra entre [left] y [right], con [gap] entre una y otra. Vacío si no caben. */
    fun segments(left: Float, right: Float, gap: Float): List<Span> {
        val room = right - left - gap * (SHARES.size - 1)
        if (room <= 0f) return emptyList()
        val spans = ArrayList<Span>(SHARES.size)
        var x = left
        for (i in SHARES.indices) {
            val end = if (i == SHARES.lastIndex) right else x + room * SHARES[i]
            spans += Span(x, end)
            x = end + gap
        }
        return spans
    }

    /**
     * La franja en el coche: de [height] de alto, por todo el borde de abajo de lo que se ve del mapa,
     * desde la izquierda de la pantalla hasta [right] (ver [mapRight]), y encima de lo que tape abajo
     * Android Auto ([frames], las zonas de RouteOverlays.carEdgeFrames). Sus tarjetas y botones dejan
     * libre un margen abajo, así que pasa por debajo de ellos. null si no hay sitio.
     */
    fun carBand(frames: List<RouteOverlays.Frame>, height: Float, right: Float): RouteOverlays.Frame? {
        if (frames.isEmpty() || height <= 0f) return null
        val bottom = frames.maxOf { it.bottom }
        val band = RouteOverlays.Frame(0f, bottom - height, right, bottom)
        return band.takeIf { it.right > it.left && it.top > frames.minOf { f -> f.top } }
    }

    /**
     * Lo que pueden quitar por la derecha a la zona visible los botones del mapa de Android Auto (los
     * de centrar y el zoom, que salen unos segundos al tocar el mapa), con su margen: 84 dp y 16 de
     * margen en la pantalla de coche del PC. Con la pantalla dividida, la tarjeta de al lado es más ancha.
     */
    const val CAR_BUTTONS_DP = 120f

    /**
     * Hasta dónde se ve el mapa del coche por la derecha. A pantalla completa la zona visible llega
     * casi al borde, o hasta los botones del mapa ([buttons] o menos), y se ve hasta el borde ([width]).
     * Con la pantalla dividida (la música u otras tarjetas a la derecha), Android Auto no lo dice: la
     * zona visible acaba un margen ([extra]) antes, o en los botones mientras se ven. Así que se queda
     * con lo más a la derecha que se ha visto desde que se dividió la pantalla ([previous]; 0 = nada
     * aún), y las barras no encogen a cada toque ni se meten bajo la tarjeta de al lado.
     */
    fun mapRight(previous: Float, width: Float, visibleRight: Float, buttons: Float, extra: Float): Float {
        if (visibleRight >= width - buttons) return width
        val seen = min(width, visibleRight + extra)
        return if (previous <= 0f || previous >= width) seen else max(previous, seen)
    }

    /** Las zonas sin lo que tapa [band], para que la N y el punto del destino queden encima de ella. */
    fun above(frames: List<RouteOverlays.Frame>, band: RouteOverlays.Frame): List<RouteOverlays.Frame> =
        frames.mapNotNull { f ->
            when {
                f.bottom <= band.top || f.right <= band.left || f.left >= band.right -> f
                f.top < band.top -> f.copy(bottom = band.top)
                else -> null
            }
        }
}
