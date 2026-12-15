package com.neonnav

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.neonnav.nav.NavEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** El estilo automático en la app: el botón de capas llega a él, cambia solo con el sol y se recuerda. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutoThemeEngineTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    // A las 13:00 UTC es de día y a las 22:00 de noche en Canarias (y en toda España).
    private val noon = Instant.parse("2026-12-14T13:00:00Z").toEpochMilli()
    private val night = Instant.parse("2026-12-14T22:00:00Z").toEpochMilli()

    @Before
    fun setUp() {
        NavEngine.init(app)
        NavEngine.awaitRadars()
        NavEngine.clock = { noon }
    }

    @After
    fun tearDown() {
        NavEngine.clock = System::currentTimeMillis
    }

    @Test
    fun layersButtonGoesThroughTheAutomaticStyle() {
        assertEquals("gta6", NavEngine.themeId.value)
        assertEquals("GTA VI Noche", NavEngine.cycleTheme())
        assertEquals("gta6_night", NavEngine.themeId.value)

        // El automático, de día: se pinta GTA VI y dice cuándo pasa a noche.
        val label = NavEngine.cycleTheme()
        assertTrue(label, label.startsWith("GTA VI automático · pasa a noche a las "))
        assertEquals("gta6_auto", NavEngine.themeChoice.value)
        assertEquals("gta6", NavEngine.themeId.value)

        // Se pone el sol: pasa solo a GTA VI Noche.
        NavEngine.clock = { night }
        NavEngine.checkAutoTheme()
        assertEquals("gta6_night", NavEngine.themeId.value)
        assertTrue(NavEngine.themeLabel().startsWith("GTA VI automático · pasa a día a las "))

        // Al abrir de nuevo la app sigue en automático, con el tema de la hora que es.
        NavEngine.init(app)
        NavEngine.awaitRadars()
        assertEquals("gta6_auto", NavEngine.themeChoice.value)
        assertEquals("gta6_night", NavEngine.themeId.value)
        NavEngine.clock = { noon }
        NavEngine.checkAutoTheme()
        assertEquals("gta6", NavEngine.themeId.value)

        // Lo siguiente es GTA V, que ya no cambia con la hora.
        assertEquals("GTA V", NavEngine.cycleTheme())
        assertEquals("gta5", NavEngine.themeId.value)
        NavEngine.clock = { night }
        NavEngine.checkAutoTheme()
        assertEquals("gta5", NavEngine.themeId.value)
    }
}
