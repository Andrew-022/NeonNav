package com.neonnav.car

import com.neonnav.radar.Radar
import com.neonnav.radar.RadarWatch
import com.neonnav.util.Format

/**
 * Cuándo sale, cambia y se quita la tarjeta de radar de la pantalla del coche. No depende de
 * Android: RadarCarAlerts hace lo que dice y RadarTest lo prueba con viajes inventados.
 *
 * - Al empezar el aviso de un radar sale la tarjeta, y se queda hasta pasarlo, como en el móvil.
 * - Los metros bajan igual que en el móvil: cuando cambia el texto (de 100 en 100 m, de 50 en 50
 *   y en los últimos 100 m de 10 en 10) se vuelve a mandar con el mismo número, y Android Auto
 *   cambia la vieja por la nueva.
 * - Si el conductor la cierra, o la pantalla del coche no puede enseñarla, ese radar ya no la saca.
 * - Dentro de un tramo no hay tarjeta; al acabarlo sale «Fin del tramo» unos segundos.
 */
class RadarAlertPlan {

    data class Texts(val title: String, val subtitle: String, val limit: Int?)

    sealed interface Command {
        /**
         * Enseñar la tarjeta, o cambiar por esta la que haya. [untilPassed]: se queda hasta pasar
         * el radar, sin cuenta atrás. [fresh]: empieza un aviso (no es solo que bajan los metros).
         * [seq]: su número, para saber de qué tarjeta habla Android Auto al quitarla.
         */
        data class Show(val texts: Texts, val untilPassed: Boolean, val fresh: Boolean, val seq: Int) : Command

        /** Quitar la tarjeta del radar (si ya no está, no pasa nada). */
        data object Dismiss : Command
    }

    /** El radar de la tarjeta que hay puesta (o que se cerró), hasta que se acaba su aviso. */
    private var tracked: String? = null
    private var shownSubtitle: String? = null
    private var firstSeq = 0
    private var seq = 0
    private var closed = false

    /** Con cada aviso del motor (NavEngine.radar): null cuando no hay ninguno. */
    fun onWarning(w: RadarWatch.Warning?): Command? {
        val warning = w?.takeUnless { it.inSection }
        if (warning == null) {
            val had = tracked != null
            forget()
            return if (had) Command.Dismiss else null
        }
        val texts = approach(warning.radar, warning.distance)
        val fresh = warning.radar.id != tracked
        if (fresh) {
            tracked = warning.radar.id
            closed = false
            firstSeq = seq + 1
        } else if (closed || texts.subtitle == shownSubtitle) {
            return null
        }
        shownSubtitle = texts.subtitle
        return Command.Show(texts, untilPassed = true, fresh = fresh, seq = ++seq)
    }

    /** Al acabar un tramo: «Fin del tramo», con la media si la hay. */
    fun onSectionEnd(e: RadarWatch.Event.SectionEnd): Command {
        forget()
        val texts = Texts("Fin del tramo", e.averageKmh?.let { "Tu media: $it km/h" } ?: e.radar.label, e.radar.limit)
        return Command.Show(texts, untilPassed = false, fresh = true, seq = ++seq)
    }

    /**
     * Android Auto ha quitado la tarjeta [seq]. [byDriver]: la cerró el conductor o el coche no
     * puede enseñarla; si no, puede ser solo que la cambiamos por otra con menos metros, así que
     * únicamente cuenta si es la última que se mandó.
     */
    fun onClosed(seq: Int, byDriver: Boolean) {
        if (tracked == null) return
        if (seq == this.seq || (byDriver && seq >= firstSeq)) closed = true
    }

    private fun forget() {
        tracked = null
        shownSubtitle = null
        closed = false
    }

    companion object {
        /** Lo que pone al acercarte: «Radar · 80 km/h» / «A 350 m · Avenida Marítima · hacia el sur». */
        fun approach(r: Radar, distance: Double): Texts {
            val what = if (r.kind == Radar.Kind.SECTION_START) "Radar de tramo" else "Radar"
            return Texts(what + (r.limit?.let { " · $it km/h" } ?: ""), "A ${Format.distance(distance)} · ${r.label}", r.limit)
        }
    }
}
