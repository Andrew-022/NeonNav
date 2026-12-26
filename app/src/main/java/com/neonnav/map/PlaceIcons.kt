package com.neonnav.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.PathParser
import com.neonnav.places.PlaceKind
import org.json.JSONArray
import org.json.JSONObject
import java.util.EnumMap
import kotlin.math.roundToInt

/**
 * Iconos de los sitios del mapa (restaurantes, gasolineras, playas…), dibujados en código a
 * partir de assets/place_glyphs.json (dibujos propios, en una caja de 24×24). Cada tema elige
 * cómo se ven ("place_icons" en themes.json):
 * - "tile": casillas con fondo liso de color, borde fino gris (rojo en urgencias y actividades) y el
 *   dibujo grande y oscuro (GTA VI y GTA VI Noche);
 * - "outline": el dibujo en blanco con contorno negro, sin fondo (GTA V);
 * - "blip": círculo oscuro con aro y dibujo blancos, como los demás puntos de Vice '86.
 *
 * Tu casa, tu coche y tu moto, en GTA V y Vice '86, van con el color del estilo en vez de en blanco (como los
 * sitios propios del jugador en los juegos), para que no se confundan con los demás.
 *
 * preview/icons.html enseña los mismos dibujos en el navegador, para retocarlos sin compilar.
 */
object PlaceIcons {
    enum class Style { TILE, OUTLINE, BLIP }

    fun style(theme: MapTheme): Style = when (theme.placeIcons) {
        "tile" -> Style.TILE
        "outline" -> Style.OUTLINE
        else -> Style.BLIP
    }

    /** Tamaño del icono (dp); el dibujo se coloca en una cuadrícula de 32 × 32 dentro de él. */
    private const val SIZE_DP = 28f

    /** Los dibujos se construyen a 240 × 240 para que los trazos redondos no salgan poligonales. */
    private const val WORK = 10f

    private class Glyphs(val paths: Map<PlaceKind, Path>, val tile: Map<PlaceKind, Int>, val red: Set<PlaceKind>)

    @Volatile
    private var glyphs: Glyphs? = null
    private val cache = HashMap<String, Bitmap>()

    /** El icono de un tipo de sitio con el estilo del tema (se guarda: se pide muchas veces). */
    fun bitmap(context: Context, theme: MapTheme, kind: PlaceKind): Bitmap {
        val dm = context.resources.displayMetrics
        val own = kind == PlaceKind.HOME || kind == PlaceKind.CAR || kind == PlaceKind.MOTO
        val ink = if (own) theme.color("accent") else Color.WHITE
        val key = "${style(theme)}/${kind.name}/${dm.densityDpi}" + if (own) "/$ink" else ""
        synchronized(cache) { cache[key]?.let { return it } }
        val g = load(context)
        val bmp = render(context, theme, g.paths.getValue(kind), g.tile[kind] ?: DEFAULT_TILE, kind in g.red, ink)
        synchronized(cache) { cache[key] = bmp }
        return bmp
    }

    /**
     * Un dibujo de assets/place_glyphs.json que no es un tipo de sitio (el radar), con el estilo del
     * tema y el color de casilla y el borde rojo que tenga en ese archivo.
     */
    fun glyph(context: Context, theme: MapTheme, name: String): Bitmap {
        val dm = context.resources.displayMetrics
        val key = "${style(theme)}/glyph-$name/${dm.densityDpi}"
        synchronized(cache) { cache[key]?.let { return it } }
        val json = JSONObject(readJson(context))
        val path = build(json.getJSONObject("glyphs").getJSONArray(name))
        val tile = json.getJSONObject("tile").optString(name).takeIf { it.isNotEmpty() }?.let { Color.parseColor(it) } ?: DEFAULT_TILE
        val redArr = json.optJSONArray("red") ?: JSONArray()
        val red = (0 until redArr.length()).any { redArr.getString(it) == name }
        val bmp = render(context, theme, path, tile, red, Color.WHITE)
        synchronized(cache) { cache[key] = bmp }
        return bmp
    }

    private val DEFAULT_TILE = Color.parseColor("#d3d0d6")

    private fun render(context: Context, theme: MapTheme, glyph: Path, tile: Int, red: Boolean, ink: Int): Bitmap {
        val dm = context.resources.displayMetrics
        val size = (SIZE_DP * dm.density).roundToInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { density = dm.densityDpi }
        val c = Canvas(bmp)
        c.scale(size / 32f, size / 32f)
        when (style(theme)) {
            Style.TILE -> drawTile(c, glyph, tile, red)
            Style.OUTLINE -> drawOutline(c, glyph, ink)
            Style.BLIP -> drawBlip(c, glyph, ink)
        }
        return bmp
    }

    private fun readJson(context: Context): String =
        context.assets.open("place_glyphs.json").bufferedReader().use { it.readText() }

    /**
     * Casilla de GTA VI: fondo liso, borde fino (un 6 % del ancho), esquinas poco redondeadas y el
     * dibujo ocupando unas tres cuartas partes del interior. Debajo, una sombra muy suave para que se
     * despegue del mapa. Los números son los mismos que usa preview/icons.html.
     */
    private fun drawTile(c: Canvas, glyph: Path, fill: Int, red: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.argb(46, 0, 0, 0)
        c.drawRoundRect(RectF(1.75f, 2.35f, 30.25f, 30.85f), 5.25f, 5.25f, p)
        val tile = RectF(2.6f, 2.4f, 29.4f, 29.2f)
        p.color = fill
        c.drawRoundRect(tile, TILE_RADIUS, TILE_RADIUS, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.7f
        p.color = if (red) Color.parseColor("#da6664") else Color.parseColor("#504f53")
        c.drawRoundRect(tile, TILE_RADIUS, TILE_RADIUS, p)
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#333334")
        c.drawPath(placed(glyph, 16f - 12 * TILE_GLYPH, 15.8f - 12 * TILE_GLYPH, TILE_GLYPH), p)
    }

    private const val TILE_RADIUS = 4.4f

    /** Escala del dibujo en la casilla (1 = 24 de ancho en la cuadrícula de 32). */
    private const val TILE_GLYPH = 1.067f

    /** Estilo GTA V: dibujo blanco (o [ink]) con contorno negro y una sombra suave debajo. */
    private fun drawOutline(c: Canvas, glyph: Path, ink: Int) {
        val scale = 1.05f
        val shape = placed(glyph, 3.4f, 3.4f, scale)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = 2 * 1.7f * scale
        // La sombra es el contorno, más abajo (con relleno, para que no quede hueca).
        c.save()
        c.translate(0f, scale)
        p.style = Paint.Style.FILL_AND_STROKE
        p.color = Color.argb(90, 0, 0, 0)
        c.drawPath(shape, p)
        c.restore()
        p.color = Color.parseColor("#121212")
        c.drawPath(shape, p)
        p.style = Paint.Style.FILL
        p.color = ink
        c.drawPath(shape, p)
    }

    /** Vice '86: círculo oscuro con aro y dibujo blancos (o [ink]), como sus gasolineras y hospitales. */
    private fun drawBlip(c: Canvas, glyph: Path, ink: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.argb(90, 0, 0, 0)
        c.drawCircle(16f, 17f, 14.1f, p)
        p.color = Color.parseColor("#2a2e33")
        c.drawCircle(16f, 16f, 13.4f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.9f
        p.color = ink
        c.drawCircle(16f, 16f, 13.4f, p)
        p.style = Paint.Style.FILL
        c.drawPath(placed(glyph, 8.8f, 8.8f, 0.6f), p)
    }

    /** El dibujo (hecho a 240 × 240) llevado a (x, y) de la cuadrícula de 32, con [scale] (1 = 24 de ancho). */
    private fun placed(glyph: Path, x: Float, y: Float, scale: Float): Path = Path(glyph).apply {
        transform(
            Matrix().apply {
                setScale(scale / WORK, scale / WORK)
                postTranslate(x, y)
            },
        )
    }

    private fun load(context: Context): Glyphs {
        glyphs?.let { return it }
        val json = JSONObject(readJson(context))
        val defs = json.getJSONObject("glyphs")
        val paths = EnumMap<PlaceKind, Path>(PlaceKind::class.java)
        for (kind in PlaceKind.entries) paths[kind] = build(defs.optJSONArray(kind.name) ?: defs.getJSONArray(PlaceKind.OTHER.name))
        val tiles = json.getJSONObject("tile")
        val tile = EnumMap<PlaceKind, Int>(PlaceKind::class.java)
        for (kind in PlaceKind.entries) tiles.optString(kind.name).takeIf { it.isNotEmpty() }?.let { tile[kind] = Color.parseColor(it) }
        val redArr = json.optJSONArray("red") ?: JSONArray()
        val red = (0 until redArr.length()).mapNotNull { i -> PlaceKind.entries.firstOrNull { it.name == redArr.getString(i) } }.toSet()
        return Glyphs(paths, tile, red).also { glyphs = it }
    }

    /** Une los pasos de un dibujo: "add" y "line" suman, "cut" y "cutline" restan, en orden. */
    private fun build(steps: JSONArray): Path {
        val out = Path()
        val work = Matrix().apply { setScale(WORK, WORK) }
        val stroke = Paint().apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (i in 0 until steps.length()) {
            val step = steps.getJSONArray(i)
            val op = step.getString(0)
            val path = PathParser.createPathFromPathData(step.getString(1)).apply { transform(work) }
            val shape = if (op == "line" || op == "cutline") {
                stroke.strokeWidth = step.getDouble(2).toFloat() * WORK
                Path().also { stroke.getFillPath(path, it) }
            } else {
                path
            }
            out.op(shape, if (op.startsWith("cut")) Path.Op.DIFFERENCE else Path.Op.UNION)
        }
        return out
    }
}
