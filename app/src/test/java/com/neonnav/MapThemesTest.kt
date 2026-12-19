package com.neonnav

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.neonnav.map.MapThemes
import com.neonnav.map.RouteOverlays
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.floor

/** Los temas de assets/themes.json tienen que generar estilos completos y válidos para MapLibre. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MapThemesTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun everyThemeFillsEveryColorOfTheTemplate() {
        val themes = MapThemes.all(app)
        assertEquals(listOf("gta6", "gta6_night", "gta5", "vice"), themes.map { it.id })
        for (theme in themes) {
            val json = MapThemes.styleJson(app, theme)
            assertFalse("${theme.id}: quedan colores sin rellenar", Regex("\\{\\{\\w+\\}\\}").containsMatchIn(json))
            val style = JSONObject(json)
            assertEquals(8, style.getInt("version"))
            assertTrue(style.getJSONArray("layers").length() > 30)
        }
    }

    @Test
    fun onlyGtaViDayBringsItsOwnLight() {
        val day = JSONObject(MapThemes.styleJson(app, MapThemes.byId(app, "gta6"))).getJSONObject("light")
        assertEquals(0.25, day.getDouble("intensity"), 1e-9)
        assertEquals("viewport", day.getString("anchor"))
        // El resto, con la luz por defecto de MapLibre (como hasta ahora).
        for (id in listOf("gta6_night", "gta5", "vice")) {
            assertNull(id, MapThemes.byId(app, id).light)
            assertFalse(id, JSONObject(MapThemes.styleJson(app, MapThemes.byId(app, id))).has("light"))
        }
    }

    @Test
    fun onlyGtaViThemesFadeTheRouteNextToTheArrow() {
        val fading = MapThemes.all(app).filter { it.routeFade }.map { it.id }
        assertEquals(listOf("gta6", "gta6_night"), fading)
        for (theme in MapThemes.all(app)) {
            val style = JSONObject(MapThemes.styleJson(app, theme))
            // El degradado usa ["line-progress"], que necesita lineMetrics en su fuente.
            assertTrue(style.getJSONObject("sources").getJSONObject("route-near").getBoolean("lineMetrics"))
            val layers = style.getJSONArray("layers")
            val ids = (0 until layers.length()).map { layers.getJSONObject(it).getString("id") }
            // Cada capa cercana va justo encima de su gemela lejana, para que no se monten en la unión.
            for (name in listOf("glow", "casing", "line", "core")) {
                assertEquals(ids.indexOf("route-$name") + 1, ids.indexOf("route-near-$name"))
            }
            // El punto del destino en el borde se pinta en pantalla (EdgeDotView), no en el estilo.
            assertTrue("dest-edge" !in ids)
        }
    }

    /**
     * Mientras se navega, el mapa pasa a acabar en recto las capas medio transparentes del resto de
     * la ruta (para que no se vea una mancha más clara donde empieza): tienen que ser justo esas, y
     * en el estilo, redondas como las demás, que es como vuelven fuera de la navegación.
     */
    @Test
    fun theSeeThroughRouteLayersAreTheOnesThatEndSquareWhileNavigating() {
        for (theme in MapThemes.all(app)) {
            val layers = JSONObject(MapThemes.styleJson(app, theme)).getJSONArray("layers")
            val far = (0 until layers.length()).map { layers.getJSONObject(it) }.filter { it.optString("source") == "route" }
            val seeThrough = far.filter { it.getJSONObject("paint").optDouble("line-opacity", 1.0) < 1.0 }.map { it.getString("id") }
            assertEquals(theme.id, RouteOverlays.SEE_THROUGH_ROUTE_LAYERS, seeThrough)
            for (layer in far) assertEquals(layer.getString("id"), "round", layer.getJSONObject("layout").getString("line-cap"))
        }
    }

    /**
     * MapLibre pinta aparte cada valor distinto de symbol-sort-key que hay en una tesela. Con
     * ["get", "rank"] eran más de 400 en el centro de Las Palmas y el mapa bajaba a 2 fotogramas
     * por segundo; por eso las capas del mapa base ordenan por unos pocos niveles.
     */
    @Test
    fun mapLayersSortByAFewLevelsOnly() {
        for (theme in MapThemes.all(app)) {
            val layers = JSONObject(MapThemes.styleJson(app, theme)).getJSONArray("layers")
            val sorted = (0 until layers.length()).map { layers.getJSONObject(it) }
                .filter { it.optString("source") == "omt" && it.optJSONObject("layout")?.has("symbol-sort-key") == true }
                .associate { it.getString("id") to it.getJSONObject("layout").get("symbol-sort-key") }
            assertEquals(setOf("mountain-peak", "poi-places"), sorted.keys)
            for ((id, key) in sorted) {
                val levels = (0..4000).map { n -> sortKey(key, mapOf("rank" to n, "ele" to n)) }.toSet()
                assertTrue("${theme.id} $id: ${levels.size} niveles", levels.size in 2..10)
            }
            // Siguen ganando el hueco los sitios principales de cada zona y los picos más altos.
            val poi = sorted.getValue("poi-places")
            assertTrue(sortKey(poi, mapOf("rank" to 1)) < sortKey(poi, mapOf("rank" to 200)))
            val peak = sorted.getValue("mountain-peak")
            assertTrue(sortKey(peak, mapOf("ele" to 1949)) < sortKey(peak, mapOf("ele" to 300)))
        }
    }

    /** Lo justo de las expresiones de MapLibre para calcular los symbol-sort-key del estilo. */
    private fun sortKey(e: Any?, props: Map<String, Number>): Double = when (e) {
        is Number -> e.toDouble()
        is JSONArray -> when (e.getString(0)) {
            "get" -> props[e.getString(1)]?.toDouble() ?: Double.NaN
            "coalesce" -> (1 until e.length()).map { sortKey(e.get(it), props) }.firstOrNull { !it.isNaN() } ?: Double.NaN
            "*" -> (1 until e.length()).fold(1.0) { acc, i -> acc * sortKey(e.get(i), props) }
            "/" -> sortKey(e.get(1), props) / sortKey(e.get(2), props)
            "floor" -> floor(sortKey(e.get(1), props))
            "step" -> {
                val input = sortKey(e.get(1), props)
                var out = sortKey(e.get(2), props)
                for (i in 3 until e.length() step 2) if (input >= e.getDouble(i)) out = sortKey(e.get(i + 1), props)
                out
            }
            else -> error("Expresión no prevista: ${e.getString(0)}")
        }
        else -> error("Valor no previsto: $e")
    }

    @Test
    fun viceKeepsItsRouteAndGtaRoutesUseTheGameColors() {
        val vice = MapThemes.byId(app, "vice").colors
        assertEquals("rgba(0,0,0,0)", vice["route_casing"])
        assertEquals("#ffffff", vice["dest_stroke"])
        assertEquals("#f575b6", MapThemes.byId(app, "gta6").colors["route"])
        assertEquals("#f575b6", MapThemes.byId(app, "gta6_night").colors["route"])
        assertEquals("#9e4af6", MapThemes.byId(app, "gta5").colors["route"])
    }
}
