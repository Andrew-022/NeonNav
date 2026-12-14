package com.neonnav.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object Format {
    private val ES: Locale = Locale.forLanguageTag("es-ES")

    fun roundMeters(m: Double): Int = when {
        m < 100 -> (m / 10).roundToInt() * 10
        m < 500 -> (m / 50).roundToInt() * 50
        else -> (m / 100).roundToInt() * 100
    }

    /** "300 m", "1,5 km", "23 km" */
    fun distance(m: Double): String = when {
        m < 950 -> "${roundMeters(m)} m"
        m < 10_000 -> String.format(ES, "%.1f km", m / 1000.0)
        else -> "${(m / 1000.0).roundToInt()} km"
    }

    /** Distancia para la voz: "En 300 metros", "En kilómetro y medio"... */
    fun spokenDistance(m: Double): String {
        if (m < 950) return "En ${roundMeters(m)} metros"
        val km = (m / 100.0).roundToInt() / 10.0
        return when {
            km == 1.0 -> "En un kilómetro"
            km == 1.5 -> "En kilómetro y medio"
            km % 1.0 == 0.0 -> "En ${km.toInt()} kilómetros"
            else -> "En ${String.format(ES, "%.1f", km)} kilómetros"
        }
    }

    /** "12 min", "1 h 5 min" */
    fun duration(seconds: Double): String {
        val min = (seconds / 60.0).roundToInt().coerceAtLeast(1)
        return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
    }

    /** Hora de llegada estimada, "18:42". */
    fun clock(secondsFromNow: Double): String =
        SimpleDateFormat("HH:mm", ES).format(Date(System.currentTimeMillis() + (secondsFromNow * 1000).toLong()))

    /** "hoy a las 18:42", "ayer a la 1:05", "el 3 de diciembre a las 9:30". */
    fun dayAndTime(millis: Long, now: Long = System.currentTimeMillis()): String {
        val at = Calendar.getInstance().apply { timeInMillis = millis }
        val time = SimpleDateFormat("H:mm", ES).format(Date(millis))
        val hour = if (at.get(Calendar.HOUR_OF_DAY) == 1) "a la $time" else "a las $time"
        // Días de calendario entre los dos (redondeado: con el cambio de hora un día tiene 23 o 25 horas).
        val days = Math.round((startOfDay(now) - startOfDay(millis)) / 86_400_000.0)
        return when (days) {
            0L -> "hoy $hour"
            1L -> "ayer $hour"
            else -> "el ${SimpleDateFormat("d 'de' MMMM", ES).format(Date(millis))} $hour"
        }
    }

    private fun startOfDay(millis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun lowerFirst(s: String): String =
        if (s.isEmpty()) s else s.substring(0, 1).lowercase(ES) + s.substring(1)
}
