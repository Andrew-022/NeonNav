package com.neonnav

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.neonnav.map.MapIcons
import com.neonnav.map.MapThemes
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

/**
 * MapLibre calcula el tamaño de cada icono con la densidad que lleva el bitmap. Los iconos
 * se pintan para el móvil (480 dpi, como muchos móviles) y para la pantalla del coche (160 dpi en el
 * DHU): cada bitmap tiene que llevar la densidad de su pantalla o en el coche salen 3 veces
 * más pequeños.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MapIconsTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private fun screen(dpi: Int): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { densityDpi = dpi })

    private fun assertIcon(bmp: Bitmap, dpi: Int, widthDp: Int) {
        assertEquals("densidad", dpi, bmp.density)
        assertEquals("ancho", (widthDp * dpi / 160f).roundToInt(), bmp.width)
        // Lo que ve MapLibre: ancho / (densidad / 160) = tamaño en dp, igual en cualquier pantalla.
        assertEquals("tamaño en dp", widthDp.toFloat(), bmp.width / (bmp.density / 160f), 0.5f)
    }

    @Test
    fun iconsCarryTheDensityOfTheScreenTheyAreDrawnFor() {
        val theme = MapThemes.byId(app, "gta6")
        for (dpi in listOf(160, 213, 480)) {
            val ctx = screen(dpi)
            assertEquals(dpi, ctx.resources.displayMetrics.densityDpi)
            assertIcon(MapIcons.playerArrow(ctx, theme), dpi, 44)
            assertIcon(MapIcons.peak(ctx, theme), dpi, 16)
            MapIcons.Blip.entries.forEach { assertIcon(MapIcons.blip(ctx, it), dpi, 30) }
            assertIcon(MapIcons.sideMissionBlip(ctx, theme), dpi, 30)
        }
    }
}
