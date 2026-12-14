package com.neonnav.util

import android.net.Uri
import com.neonnav.model.Destination
import java.util.Locale

/** Interpreta enlaces "geo:" (compartir ubicación, Asistente, Android Auto...). */
object GeoUri {
    sealed interface Target {
        data class Coords(val destination: Destination) : Target
        data class Query(val text: String) : Target
    }

    private val COORDS_IN_QUERY = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*(?:\((.*)\))?\s*$""")

    fun parse(uri: Uri?): Target? {
        if (uri == null || uri.scheme != "geo") return null
        val ssp = uri.schemeSpecificPart ?: return null
        val coordsPart = ssp.substringBefore('?')
        val query = ssp.substringAfter('?', "")
            .split('&')
            .firstOrNull { it.startsWith("q=") }
            ?.removePrefix("q=")
            ?.replace('+', ' ')
            ?.trim()
            .orEmpty()

        COORDS_IN_QUERY.find(query)?.let { m ->
            val (lat, lon, label) = m.destructured
            val la = lat.toDoubleOrNull()
            val lo = lon.toDoubleOrNull()
            if (la != null && lo != null) {
                return Target.Coords(Destination(label.ifBlank { "Destino" }, coordsText(la, lo), la, lo))
            }
        }
        if (query.isNotBlank()) return Target.Query(query)

        val parts = coordsPart.split(',', ';')
        val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
        val lon = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
        if (lat != null && lon != null && !(lat == 0.0 && lon == 0.0)) {
            return Target.Coords(Destination("Destino", coordsText(lat, lon), lat, lon))
        }
        return null
    }

    fun coordsText(lat: Double, lon: Double): String = String.format(Locale.US, "%.5f, %.5f", lat, lon)
}
