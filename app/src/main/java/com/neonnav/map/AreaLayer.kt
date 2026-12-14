package com.neonnav.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.neonnav.places.Area
import com.neonnav.places.Outline
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * La zona buscada (Telde, Vecindario, Gran Canaria…) en el mapa, como en Google Maps: su contorno
 * con una raya discontinua del color del estilo, un velo muy suave por dentro y una chincheta en su
 * centro. Va encima de los edificios y debajo de la ruta y de los nombres. Las zonas que en
 * OpenStreetMap son solo un punto llevan solo la chincheta.
 */
internal object AreaLayer {
    private const val SOURCE = "area"
    private const val FILL = "area-fill"
    private const val CASING = "area-casing"
    private const val LINE = "area-line"
    private const val PIN = "area-pin"
    private const val PIN_IMAGE = "area-pin"

    /** Pinta [area] con su [outline] (o la quita si [area] es null). Crea las capas la primera vez en cada estilo. */
    fun draw(s: Style, context: Context, theme: MapTheme, area: Area?, outline: Outline?) {
        if (s.getSource(SOURCE) == null) {
            if (area == null) return
            add(s, context, theme)
        }
        s.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(geoJson(area, outline))
    }

    /** El contorno (si lo hay) y la chincheta, como FeatureCollection; "part" dice qué es cada cosa. */
    fun geoJson(area: Area?, outline: Outline?): String {
        if (area == null) return """{"type":"FeatureCollection","features":[]}"""
        val features = mutableListOf<String>()
        if (outline != null) features += """{"type":"Feature","properties":{"part":"outline"},"geometry":${outline.geometry}}"""
        features += """{"type":"Feature","properties":{"part":"pin"},"geometry":{"type":"Point","coordinates":[${area.lon},${area.lat}]}}"""
        return """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
    }

    private fun add(s: Style, context: Context, theme: MapTheme) {
        val color = theme.color("accent")
        s.addImage(PIN_IMAGE, pin(context, color))
        s.addSource(GeoJsonSource(SOURCE))
        val outlineOnly = Expression.eq(Expression.get("part"), Expression.literal("outline"))
        val fill = FillLayer(FILL, SOURCE)
            .withProperties(PropertyFactory.fillColor(color), PropertyFactory.fillOpacity(0.10f))
            .withFilter(outlineOnly)
        val casing = LineLayer(CASING, SOURCE)
            .withProperties(
                PropertyFactory.lineColor(Color.BLACK),
                PropertyFactory.lineOpacity(0.35f),
                PropertyFactory.lineWidth(5f),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
            .withFilter(outlineOnly)
        val line = LineLayer(LINE, SOURCE)
            .withProperties(
                PropertyFactory.lineColor(color),
                PropertyFactory.lineWidth(2.5f),
                PropertyFactory.lineDasharray(arrayOf(2f, 1.6f)),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
            .withFilter(outlineOnly)
        val pin = SymbolLayer(PIN, SOURCE)
            .withProperties(
                PropertyFactory.iconImage(PIN_IMAGE),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            )
            .withFilter(Expression.eq(Expression.get("part"), Expression.literal("pin")))
        below(s, fill, "route-glow")
        below(s, casing, "route-glow")
        below(s, line, "route-glow")
        below(s, pin, "dest-halo")
    }

    private fun below(s: Style, layer: Layer, id: String) {
        if (s.getLayer(id) != null) s.addLayerBelow(layer, id) else s.addLayer(layer)
    }

    /** Una chincheta del color [color] con borde oscuro y un punto blanco (28 × 38 dp). */
    fun pin(context: Context, color: Int): Bitmap {
        val d = context.resources.displayMetrics.density
        val w = (28 * d).roundToInt()
        val h = (38 * d).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val r = 11.5f * d
        val cx = w / 2f
        val cy = r + 2f * d
        val tipY = h - 2f * d
        // La punta se une al círculo por sus tangentes.
        val phi = acos(r / (tipY - cy))
        val shape = Path().apply {
            addCircle(cx, cy, r, Path.Direction.CW)
            val tip = Path().apply {
                moveTo(cx, tipY)
                lineTo(cx - r * sin(phi), cy + r * cos(phi))
                lineTo(cx + r * sin(phi), cy + r * cos(phi))
                close()
            }
            op(tip, Path.Op.UNION)
        }
        canvas.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        canvas.drawPath(
            shape,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.6f * d
                this.color = Color.argb(0xCC, 0x14, 0x14, 0x18)
            },
        )
        canvas.drawCircle(cx, cy, 4.2f * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE })
        bmp.density = context.resources.displayMetrics.densityDpi
        return bmp
    }
}
