package com.neonnav

import com.neonnav.geo.Sun
import com.neonnav.map.AutoTheme
import com.neonnav.model.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * El sol (salida, puesta y altura) y el estilo automático, que pasa de GTA VI a GTA VI Noche al
 * ponerse el sol. Las horas de referencia son las de la NOAA (con su propio método de cálculo).
 */
class AutoThemeTest {

    private val lasPalmas = LatLon(28.1235, -15.4363)
    private val madrid = LatLon(40.4168, -3.7038)
    private val tromso = LatLon(69.65, 18.96)
    private val canary = ZoneId.of("Atlantic/Canary")
    private val ids = listOf("gta6", "gta6_night", "gta5", "vice")

    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()

    /** [actual] está a menos de 3 minutos de [expectedIso]. */
    private fun assertNear(expectedIso: String, actual: Long?) {
        assertNotNull("No hay salida ni puesta", actual)
        val diffMin = abs(actual!! - at(expectedIso)) / 60_000.0
        assertTrue("${Instant.ofEpochMilli(actual)} está a $diffMin min de $expectedIso", diffMin < 3.0)
    }

    @Test
    fun sunriseAndSunsetMatchTheNoaaTimes() {
        // Las Palmas, 14 de diciembre de 2026: sale a las 07:45 y se pone a las 18:08 (hora canaria = UTC).
        assertNear("2026-12-14T07:44:54Z", Sun.nextChange(at("2026-12-14T03:00:00Z"), lasPalmas.lat, lasPalmas.lon))
        assertNear("2026-12-14T18:07:47Z", Sun.nextChange(at("2026-12-14T16:30:00Z"), lasPalmas.lat, lasPalmas.lon))
        // Y de noche, la próxima es la salida del día siguiente.
        assertNear("2026-12-15T07:45:30Z", Sun.nextChange(at("2026-12-14T20:00:00Z"), lasPalmas.lat, lasPalmas.lon))
        // En verano, con los días largos.
        assertNear("2026-06-21T06:05:09Z", Sun.nextChange(at("2026-06-21T02:00:00Z"), lasPalmas.lat, lasPalmas.lon))
        assertNear("2026-06-21T20:01:01Z", Sun.nextChange(at("2026-06-21T12:00:00Z"), lasPalmas.lat, lasPalmas.lon))
        // Madrid: más al norte y al este, en invierno se hace de noche mucho antes.
        assertNear("2026-12-14T16:49:06Z", Sun.nextChange(at("2026-12-14T12:00:00Z"), madrid.lat, madrid.lon))
    }

    @Test
    fun altitudeAtNoonAndMidnight() {
        // Mediodía solar en Las Palmas el 14 de diciembre (12:57 UTC): 90 - 28,1 - 23,2 = 38,7 grados.
        assertEquals(38.7, Sun.altitude(at("2026-12-14T12:57:00Z"), lasPalmas.lat, lasPalmas.lon), 0.3)
        assertTrue(Sun.altitude(at("2026-12-15T00:57:00Z"), lasPalmas.lat, lasPalmas.lon) < -60)
        assertTrue(Sun.isDay(at("2026-12-14T12:00:00Z"), lasPalmas.lat, lasPalmas.lon))
        assertFalse(Sun.isDay(at("2026-12-14T22:00:00Z"), lasPalmas.lat, lasPalmas.lon))
    }

    @Test
    fun polarNightHasNoSunrise() {
        // Tromsø en diciembre: ni sale el sol (la app se queda en el estilo de noche).
        assertFalse(Sun.isDay(at("2026-12-14T11:00:00Z"), tromso.lat, tromso.lon))
        assertNull(Sun.nextChange(at("2026-12-14T11:00:00Z"), tromso.lat, tromso.lon))
        assertEquals("gta6_night", AutoTheme.effective(AutoTheme.ID, at("2026-12-14T11:00:00Z"), tromso))
        assertEquals("GTA VI automático", AutoTheme.label(at("2026-12-14T11:00:00Z"), tromso, canary))
    }

    @Test
    fun layersButtonGoesThroughTheAutomaticStyleAfterTheNightOne() {
        assertEquals(listOf("gta6", "gta6_night", "gta6_auto", "gta5", "vice"), AutoTheme.choices(ids))
        assertEquals("gta6_night", AutoTheme.next(ids, "gta6"))
        assertEquals("gta6_auto", AutoTheme.next(ids, "gta6_night"))
        assertEquals("gta5", AutoTheme.next(ids, "gta6_auto"))
        assertEquals("gta6", AutoTheme.next(ids, "vice"))
        // Algo guardado que ya no existe: vuelve al primero.
        assertEquals("gta6", AutoTheme.next(ids, "antiguo"))
        // Sin los dos estilos de GTA VI no hay automático.
        assertEquals(listOf("gta5", "vice"), AutoTheme.choices(listOf("gta5", "vice")))
    }

    @Test
    fun automaticStylePicksDayOrNightBySun() {
        assertEquals("gta6", AutoTheme.effective(AutoTheme.ID, at("2026-12-14T16:30:00Z"), lasPalmas))
        assertEquals("gta6_night", AutoTheme.effective(AutoTheme.ID, at("2026-12-14T18:30:00Z"), lasPalmas))
        assertEquals("gta6_night", AutoTheme.effective(AutoTheme.ID, at("2026-12-15T06:00:00Z"), lasPalmas))
        // A la misma hora (17:30 UTC) en Madrid ya es de noche y en Las Palmas aún no.
        assertEquals("gta6_night", AutoTheme.effective(AutoTheme.ID, at("2026-12-14T17:30:00Z"), madrid))
        assertEquals("gta6", AutoTheme.effective(AutoTheme.ID, at("2026-12-14T17:30:00Z"), lasPalmas))
        // Sin ubicación se mira el sol de Gran Canaria.
        assertEquals("gta6", AutoTheme.effective(AutoTheme.ID, at("2026-12-14T12:00:00Z"), null))
        assertEquals("gta6_night", AutoTheme.effective(AutoTheme.ID, at("2026-12-14T23:00:00Z"), null))
        // Los demás estilos se pintan tal cual, sea la hora que sea.
        assertEquals("gta5", AutoTheme.effective("gta5", at("2026-12-14T23:00:00Z"), lasPalmas))
        assertEquals("gta6", AutoTheme.effective("gta6", at("2026-12-14T23:00:00Z"), lasPalmas))
    }

    @Test
    fun labelSaysWhenItChanges() {
        assertEquals("GTA VI automático · pasa a noche a las 18:07", AutoTheme.label(at("2026-12-14T16:30:00Z"), lasPalmas, canary))
        assertEquals("GTA VI automático · pasa a día a las 07:45", AutoTheme.label(at("2026-12-14T20:00:00Z"), lasPalmas, canary))
        // En verano, la hora canaria es UTC+1.
        assertEquals("GTA VI automático · pasa a noche a las 21:01", AutoTheme.label(at("2026-06-21T12:00:00Z"), lasPalmas, canary))
    }
}
