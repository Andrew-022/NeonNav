package com.neonnav.map

import com.neonnav.geo.Sun
import com.neonnav.model.LatLon
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * El estilo automático del botón de capas: GTA VI de día y GTA VI Noche de noche. Cambia al salir y
 * al ponerse el sol donde estás. No es un tema de themes.json: elige uno de esos dos.
 */
object AutoTheme {
    /** Lo que se guarda al elegirlo. */
    const val ID = "gta6_auto"
    const val DAY = "gta6"
    const val NIGHT = "gta6_night"
    const val NAME = "GTA VI automático"

    /** Dónde se mira el sol mientras no se sabe dónde estás: el centro de Gran Canaria. */
    val FALLBACK = LatLon(27.96, -15.59)

    private val clock = DateTimeFormatter.ofPattern("HH:mm")

    /** Los estilos del botón de capas: los de themes.json, con el automático justo detrás de GTA VI Noche. */
    fun choices(themeIds: List<String>): List<String> {
        if (DAY !in themeIds || NIGHT !in themeIds) return themeIds
        return themeIds.toMutableList().apply { add(indexOf(NIGHT) + 1, ID) }
    }

    /** El que sigue a [current] al pulsar el botón de capas (el primero, si [current] no está). */
    fun next(themeIds: List<String>, current: String): String {
        val list = choices(themeIds)
        return list[(list.indexOf(current) + 1).mod(list.size)]
    }

    /** El tema que se pinta con [choice] elegido: ese mismo, o con el automático, el de día o el de noche. */
    fun effective(choice: String, epochMillis: Long, where: LatLon?): String {
        if (choice != ID) return choice
        val p = where ?: FALLBACK
        return if (Sun.isDay(epochMillis, p.lat, p.lon)) DAY else NIGHT
    }

    /** Lo que se enseña al elegirlo: «GTA VI automático · pasa a noche a las 18:07», con la hora de [zone]. */
    fun label(epochMillis: Long, where: LatLon?, zone: ZoneId = ZoneId.systemDefault()): String {
        val p = where ?: FALLBACK
        val change = Sun.nextChange(epochMillis, p.lat, p.lon) ?: return NAME
        val time = clock.format(Instant.ofEpochMilli(change).atZone(zone))
        val to = if (Sun.isDay(epochMillis, p.lat, p.lon)) "noche" else "día"
        return "$NAME · pasa a $to a las $time"
    }
}
