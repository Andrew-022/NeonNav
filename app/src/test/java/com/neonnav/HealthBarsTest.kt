package com.neonnav

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.neonnav.car.CarMapRenderer
import com.neonnav.map.HealthBars
import com.neonnav.map.HealthBarsView
import com.neonnav.map.MapThemes
import com.neonnav.map.RouteOverlays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Las barras de vida, blindaje y estamina de GTA V bajo el mapa del coche. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HealthBarsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun frame(l: Float, t: Float, r: Float, b: Float) = RouteOverlays.Frame(l, t, r, b)

    @Test
    fun onlyWithTheGtaVStyleAndIfTheyAreOn() {
        assertEquals("GTA V", MapThemes.byId(app, HealthBars.THEME_ID).name)
        assertTrue(HealthBars.shownWith("gta5", on = true))
        assertFalse(HealthBars.shownWith("gta5", on = false))
        for (other in listOf("gta6", "gta6_night", "vice")) assertFalse(HealthBars.shownWith(other, on = true))
    }

    @Test
    fun greenTakesHalfAndBlueAndYellowAQuarterEach() {
        // 400 px para las barras (408 menos dos huecos de 4): 200, 100 y 100.
        val s = HealthBars.segments(0f, 408f, 4f)
        assertEquals(listOf(HealthBars.Span(0f, 200f), HealthBars.Span(204f, 304f), HealthBars.Span(308f, 408f)), s)
        assertTrue(HealthBars.segments(0f, 6f, 4f).isEmpty())
    }

    @Test
    fun theBandRunsAlongTheBottomOfWhatShowsOfTheMap() {
        // Pantalla del coche del PC (ver RouteOverlaysTest), a pantalla dividida y sin navegar: se ven 770 px.
        val browsing = listOf(frame(0f, 0f, 770f, 700f))
        assertEquals(frame(0f, 682f, 770f, 700f), HealthBars.carBand(browsing, 18f))
        // Navegando, con las tarjetas a la izquierda: a la derecha de la del viaje, que llega abajo.
        val navigating = listOf(frame(343f, 0f, 770f, 700f), frame(0f, 230f, 770f, 590f))
        val band = HealthBars.carBand(navigating, 18f)!!
        assertEquals(frame(343f, 682f, 770f, 700f), band)
        // La N y el punto del destino quedan encima de la franja; entre las tarjetas no cambia nada.
        assertEquals(listOf(frame(343f, 0f, 770f, 682f), frame(0f, 230f, 770f, 590f)), HealthBars.above(navigating, band))
        assertNull(HealthBars.carBand(emptyList(), 18f))
    }

    @Test
    fun theCarMakesRoomForTheBarsOnlyWithThem() {
        val visible = Rect(343, 230, 439, 700)
        val off = CarMapRenderer.carLayout(1190, 700, visible, 160, bars = false)
        assertNull(off.band)
        assertEquals(0, off.bottomCover)
        assertEquals(RouteOverlays.carEdgeFrames(1190f, 700f, 343f, 230f, 439f, 700f, 48f, 12f, 110f), off.frames)

        val on = CarMapRenderer.carLayout(1190, 700, visible, 160, bars = true)
        assertEquals(frame(343f, 682f, 770f, 700f), on.band)
        assertEquals(18, on.bottomCover)
        assertEquals(682f, on.frames.maxOf { it.bottom }, 1e-3f)

        // 18 dp: a doble densidad, el doble de alta.
        val dense = CarMapRenderer.carLayout(1190, 700, visible, 320, bars = true).band!!
        assertEquals(36f, dense.bottom - dense.top, 1e-3f)

        // Si Android Auto tapa algo abajo, la franja va justo encima, y el mapa se aparta de las dos cosas.
        val raised = CarMapRenderer.carLayout(1190, 700, Rect(0, 0, 770, 600), 160, bars = true)
        assertEquals(frame(0f, 582f, 770f, 600f), raised.band)
        assertEquals(118, raised.bottomCover)
    }

    @Test
    fun theViewDrawsTheBandAndTheThreeBars() {
        val w = 408
        val h = 18
        val view = HealthBarsView(app)
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val mid = h / 2
        // Franja oscura de 4 px alrededor de las barras.
        assertEquals(HealthBars.BAND, bmp.getPixel(w / 2, 1))
        assertEquals(HealthBars.BAND, bmp.getPixel(1, mid))
        assertEquals(HealthBars.BAND, bmp.getPixel(w / 2, h - 2))
        // Barras de 4 a 404 px: 392 sin los huecos, así que verde hasta 200, azul de 204 a 302 y amarilla de 306.
        assertEquals(HealthBars.GREEN, bmp.getPixel(100, mid))
        assertEquals(HealthBars.BAND, bmp.getPixel(202, mid))
        assertEquals(HealthBars.BLUE, bmp.getPixel(250, mid))
        assertEquals(HealthBars.BAND, bmp.getPixel(304, mid))
        assertEquals(HealthBars.YELLOW, bmp.getPixel(360, mid))
    }
}
