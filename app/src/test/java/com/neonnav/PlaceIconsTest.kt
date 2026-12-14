package com.neonnav

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.neonnav.map.MapThemes
import com.neonnav.map.PlaceIcons
import com.neonnav.places.PlaceKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Iconos de sitios: uno por tipo y estilo, y que de verdad se dibuja algo en cada uno. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceIconsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun everyKindHasItsOwnDrawing() {
        val json = JSONObject(app.assets.open("place_glyphs.json").bufferedReader().use { it.readText() })
        val glyphs = json.getJSONObject("glyphs")
        val tiles = json.getJSONObject("tile")
        for (kind in PlaceKind.entries) {
            assertTrue(kind.name, glyphs.has(kind.name))
            assertTrue(kind.name, tiles.has(kind.name))
        }
        // Además de los tipos de sitio, el radar (RadarIcons), que no es un sitio.
        val extra = setOf("RADAR")
        assertTrue(extra.all { glyphs.has(it) && tiles.has(it) })
        assertEquals(PlaceKind.entries.size + extra.size, glyphs.length())
        // Borde rojo: urgencias, actividades y radares, como en la referencia (y ningún nombre mal escrito).
        val red = json.getJSONArray("red").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals(listOf("HOSPITAL", "GOLF", "TENNIS", "AIRPORT", "RADAR"), red)
        red.filter { it !in extra }.forEach { PlaceKind.valueOf(it) }
    }

    @Test
    fun eachThemeHasItsIconStyle() {
        val styles = MapThemes.all(app).associate { it.id to PlaceIcons.style(it) }
        assertEquals(
            mapOf(
                "gta6" to PlaceIcons.Style.TILE,
                "gta6_night" to PlaceIcons.Style.TILE,
                "gta5" to PlaceIcons.Style.OUTLINE,
                "vice" to PlaceIcons.Style.BLIP,
            ),
            styles,
        )
    }

    @Test
    fun iconsAreDrawn() {
        val themes = listOf("gta6", "gta5", "vice").map { MapThemes.byId(app, it) }
        val kinds = PlaceKind.entries
        val first = PlaceIcons.bitmap(app, themes[0], kinds[0])
        val size = first.width
        val expected = Math.round(28 * app.resources.displayMetrics.density)
        assertEquals(expected, size)
        // Hoja con todos (filas = estilos) para mirarla a ojo: app/build/reports/place-icons.png
        val sheet = Bitmap.createBitmap(size * kinds.size, size * themes.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        val backgrounds = listOf("#b0b4bd", "#2e2c2b", "#1c1236")
        themes.forEachIndexed { row, theme ->
            canvas.save()
            canvas.clipRect(0, row * size, sheet.width, (row + 1) * size)
            canvas.drawColor(Color.parseColor(backgrounds[row]))
            canvas.restore()
            kinds.forEachIndexed { col, kind ->
                val bmp = PlaceIcons.bitmap(app, theme, kind)
                assertEquals(size, bmp.height)
                // El centro del icono no puede quedar vacío (salvo en el contorno, donde puede caer en un hueco).
                val opaque = (0 until size * size).count { Color.alpha(bmp.getPixel(it % size, it / size)) > 200 }
                assertTrue("${theme.id} ${kind.name}: casi vacío ($opaque)", opaque > size * size / 12)
                canvas.drawBitmap(bmp, (col * size).toFloat(), (row * size).toFloat(), null)
            }
        }
        val out = File("build/reports/place-icons.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
