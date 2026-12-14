package com.neonnav.places

import java.time.LocalDateTime

/**
 * Horarios de OpenStreetMap ("Mo-Fr 09:00-14:00,17:00-20:00; Sa 10:00-14:00; Su off").
 *
 * Entiende lo habitual (días, tramos de horas, "off", "24/7" y tramos que pasan de medianoche)
 * para decir si un sitio está abierto ahora. Si el horario lleva algo más (meses, festivos
 * concretos, "sunrise"…) no se arriesga: [status] da null y la ficha enseña el horario tal cual.
 */
object OpeningHours {
    sealed interface Status {
        /** Abierto; [closes] es la hora de cierre ("22:00") o null si no cierra (24 horas). */
        data class Open(val closes: String?) : Status

        /** Cerrado; [opens] es cuándo abre ("a las 17:00", "el lunes a las 09:00") o null si no se sabe. */
        data class Closed(val opens: String?) : Status
    }

    private val DAYS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
    private val DAY_NAMES = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
    private val SHORT = mapOf(
        "Mo" to "lun", "Tu" to "mar", "We" to "mié", "Th" to "jue", "Fr" to "vie", "Sa" to "sáb", "Su" to "dom",
        "PH" to "festivos", "SH" to "vacaciones escolares",
    )
    private val TIME_RANGE = Regex("^(\\d{1,2}):(\\d{2})-(\\d{1,2}):(\\d{2})$")
    private val DAY_TOKEN = Regex("^(Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)(-(Mo|Tu|We|Th|Fr|Sa|Su))?$")

    /** Tramos de cada día de la semana (0 = lunes), en minutos desde las 00:00; el final puede pasar de 1440. */
    fun parse(spec: String): List<List<IntRange>>? {
        val text = spec.trim()
        if (text.isEmpty()) return null
        val week = MutableList(7) { emptyList<IntRange>() }
        if (text == "24/7") return MutableList(7) { listOf(0 until 1440) }
        for (rawRule in text.split(';', '|').map { it.trim() }.filter { it.isNotEmpty() }) {
            val rule = rawRule.replace(Regex(",\\s+"), ",")
            val firstSpace = rule.indexOf(' ')
            val head = if (firstSpace > 0) rule.substring(0, firstSpace) else rule
            val days: Set<Int>
            val rest: String
            if (head.first().isDigit()) {
                days = (0..6).toSet()
                rest = rule
            } else {
                days = parseDays(head) ?: return null
                rest = if (firstSpace > 0) rule.substring(firstSpace + 1).trim() else ""
            }
            val ranges: List<IntRange> = when {
                rest.equals("off", ignoreCase = true) || rest.equals("closed", ignoreCase = true) -> emptyList()
                rest == "24/7" || rest == "00:00-24:00" -> listOf(0 until 1440)
                rest.isEmpty() -> return null
                else -> rest.split(',').map { parseRange(it.trim()) ?: return null }
            }
            for (d in days) week[d] = ranges
        }
        return week
    }

    /** Lunes-viernes, "Mo,We,Fr", "Sa-Su"… Los festivos (PH) se ignoran: no se sabe cuándo caen. */
    private fun parseDays(token: String): Set<Int>? {
        val out = mutableSetOf<Int>()
        var any = false
        for (part in token.split(',')) {
            val m = DAY_TOKEN.matchEntire(part) ?: return null
            any = true
            val a = DAYS.indexOf(m.groupValues[1])
            if (a < 0) continue // PH / SH
            val b = m.groupValues[3].takeIf { it.isNotEmpty() }?.let { DAYS.indexOf(it) } ?: a
            var d = a
            while (true) {
                out += d
                if (d == b) break
                d = (d + 1) % 7
            }
        }
        return if (any) out else null
    }

    private fun parseRange(text: String): IntRange? {
        val m = TIME_RANGE.matchEntire(text) ?: return null
        val (h1, m1, h2, m2) = m.destructured
        val start = h1.toInt() * 60 + m1.toInt()
        var end = h2.toInt() * 60 + m2.toInt()
        if (start >= 1440 || end > 1440 + 12 * 60) return null
        if (end <= start) end += 1440 // pasa de medianoche
        return start until end
    }

    /** Si está abierto en [now], y cuándo cierra o abre. null si no se entiende el horario. */
    fun status(spec: String, now: LocalDateTime): Status? {
        val week = parse(spec) ?: return null
        if (week.all { it.isEmpty() }) return null
        if (week.all { it == listOf(0 until 1440) }) return Status.Open(null)
        val day = now.dayOfWeek.value - 1
        val minute = now.hour * 60 + now.minute
        // Abierto por un tramo de hoy o por uno de ayer que pasa de medianoche.
        val current = week[day].firstOrNull { minute in it }
            ?: week[(day + 6) % 7].firstOrNull { it.last >= 1440 && minute + 1440 in it }?.let { (it.first - 1440)..(it.last - 1440) }
        if (current != null) return Status.Open(clock(current.last + 1))
        // Cerrado: el próximo tramo que empiece, de hoy en adelante.
        for (offset in 0..7) {
            val d = (day + offset) % 7
            val next = week[d].filter { offset > 0 || it.first > minute }.minByOrNull { it.first } ?: continue
            val at = "a las ${clock(next.first)}"
            return Status.Closed(
                when (offset) {
                    0 -> at
                    1 -> "mañana $at"
                    else -> "el ${DAY_NAMES[d]} $at"
                },
            )
        }
        return Status.Closed(null)
    }

    private fun clock(minutes: Int): String {
        val m = Math.floorMod(minutes, 1440)
        return String.format(java.util.Locale.ROOT, "%02d:%02d", m / 60, m % 60)
    }

    /** El horario en español para enseñarlo: "lun-vie 09:00-14:00 · sáb cerrado". */
    fun pretty(spec: String): String {
        if (spec.trim() == "24/7") return "Abierto 24 horas"
        return spec.split(';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ") { rule ->
            rule.replace(Regex("\\b(Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)\\b")) { SHORT[it.value] ?: it.value }
                .replace(Regex("\\boff\\b|\\bclosed\\b", RegexOption.IGNORE_CASE), "cerrado")
                .replace(Regex(",(?=\\d)"), ", ")
        }
    }
}
