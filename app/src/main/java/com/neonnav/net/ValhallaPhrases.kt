package com.neonnav.net

import com.neonnav.util.Format

/**
 * Las indicaciones de Valhalla, dichas como las diría alguien sentado a tu lado. El servidor las da de usted, con el
 * ordinal detrás («tome la salida 2.º», que la voz lee «salida segunda»), y en una bifurcación de autopista puede
 * decir «gire» o «manténgase a la recto».
 *
 * Solo cambia la forma de decirlo: los nombres y los carteles se quedan como vienen, porque algunos no están en
 * ningún otro sitio de la respuesta. Un texto que no se reconozca sale tal cual.
 */
internal object ValhallaPhrases {

    /** Un desvío en el que no se gira: hay que ir por un lado. */
    enum class Fork {
        /** En una autopista: «mantente en el carril izquierdo». */
        LANE,

        /** En otra vía, «mantente a la izquierda»: si es de doble sentido, el carril izquierdo es el contrario. */
        SIDE,
    }

    private val ORDINALS =
        listOf("primera", "segunda", "tercera", "cuarta", "quinta", "sexta", "séptima", "octava", "novena", "décima")

    /** El nombre de una carretera (GC-1, A-2, Ma-19, E 90), que en una frase lleva «la» delante. */
    private const val ROAD = """(?:[A-Z][A-Za-z]{0,2}-\d|E \d)"""

    private val NEXT_CUE = Regex("""^(.+?\.) Después,? (en [^,]+, )?(.+)$""")
    private val ROUNDABOUT = Regex("""^(?:Haga la rotonda|Incorpórese a (.+?)) y tome la salida(?: (\d+)\.[ºª])?""")
    private val NAMED_ROUNDABOUT = Regex("""^(?:rotonda|glorieta)\b""", RegexOption.IGNORE_CASE)
    private val STRAIGHT_ON = Regex("""^Manténgase a la recto(?: en la bifurcación)?""")
    private val TO_ONE_SIDE = Regex("""^(Manténgase a|Siga por|Gire(?: completamente)? a) la (derecha|izquierda)""")

    /** Un ramal, con el cartel y el lado si los trae. De las salidas, solo las que llevan a una carretera sin decir su número. */
    private val RAMP = Regex(
        """\b([Tt]om(?:ar|a)) la (vía de salida|salida(?= $ROAD))(?: (?!a la |en dirección )(.+?))?""" +
            """(?: a la (derecha|izquierda))?(?= en dirección a |\.$)""",
    )
    private val WRONG_ARTICLE = Regex("""\bpara tomar la (?!salida\b|vía\b|$ROAD)""")
    private val MISSING_ARTICLE = Regex("""\b(tomar|por|hacia|a) (?=$ROAD)""")

    /** El principio de las demás frases, de usted a tú. Vale la primera que coincida. */
    private val OPENINGS = listOf(
        Regex("""^Haga la rotonda""") to "Entra en la rotonda",
        Regex("""^Haga """) to "Haz ",
        Regex("""^Incorpórese a la (derecha|izquierda)""") to "Incorpórate por la $1",
        Regex("""^Incorpórese""") to "Incorpórate",
        Regex("""^Tome """) to "Toma ",
        Regex("""^Siga """) to "Sigue ",
        Regex("""^Salga """) to "Sal ",
        Regex("""^Conduzca """) to "Conduce ",
        Regex("""^Diríjase """) to "Dirígete ",
        Regex("""^Continúe(?: en)? (?=dirección )""") to "Continúa en ",
        Regex("""^Continúe en """) to "Continúa por ",
        Regex("""^Continúe""") to "Continúa",
        Regex("""^Ha llegado a su destino""") to "Has llegado a tu destino",
        Regex("""^Ha llegado """) to "Has llegado ",
        Regex("""^Llegará a su destino""") to "Llegarás a tu destino",
        Regex("""^Llegará """) to "Llegarás ",
        Regex("""^Su destino""") to "Tu destino",
    )

    /**
     * La frase [text] de una maniobra, ya cambiada. [fork], si es una bifurcación; [nextFork], si lo es la siguiente,
     * porque una frase puede llevar las dos («Gire a la derecha. Después Manténgase a la izquierda»).
     */
    fun say(text: String, fork: Fork?, nextFork: Fork? = null): String {
        val both = NEXT_CUE.find(text) ?: return one(text, fork)
        val (now, distance, next) = both.destructured
        return "${one(now, fork)} Luego, $distance${Format.lowerFirst(one(next, nextFork))}"
    }

    private fun one(text: String, fork: Fork?): String = opening(text, fork)
        .replace(RAMP, ::ramp)
        .replace(" para permanecer en ", " para seguir por ")
        .replace(" y permanecer en ", " y seguir por ")
        .replace(". Continúe en ", ". Continúa por ")
        .replace(WRONG_ARTICLE, "para tomar ")
        .replace(MISSING_ARTICLE, "$1 la ")

    private fun opening(text: String, fork: Fork?): String {
        ROUNDABOUT.find(text)?.let { return roundabout(it) + text.substring(it.range.last + 1) }
        STRAIGHT_ON.find(text)?.let {
            return "En la bifurcación, sigue recto" + text.substring(it.range.last + 1).replace(" para permanecer en ", " por ")
        }
        TO_ONE_SIDE.find(text)?.let { return side(it, fork) + text.substring(it.range.last + 1) }
        val (formal, informal) = OPENINGS.firstOrNull { it.first.containsMatchIn(text) } ?: return text
        return formal.replaceFirst(text, informal)
    }

    /** «En la rotonda, toma la segunda salida». */
    private fun roundabout(m: MatchResult): String {
        val (name, number) = m.destructured
        val where = when {
            name.isEmpty() -> "la rotonda"
            NAMED_ROUNDABOUT.containsMatchIn(name) -> "la $name"
            else -> "la rotonda $name"
        }
        val which = number.toIntOrNull()?.let { n -> (ORDINALS.getOrNull(n - 1) ?: "$n.ª") + " " }.orEmpty()
        return "En $where, toma la ${which}salida"
    }

    private fun side(m: MatchResult, fork: Fork?): String {
        val (verb, side) = m.destructured
        return when {
            fork == Fork.LANE -> "Mantente en el carril ${if (side == "derecha") "derecho" else "izquierdo"}"
            fork == Fork.SIDE || verb.startsWith("Manténgase") -> "Mantente a la $side"
            verb.startsWith("Siga") -> "Sigue por la $side"
            else -> verb.replace("Gire", "Gira") + " la $side"
        }
    }

    /**
     * «Vía de salida» es cualquier ramal, también el de entrada a una autopista: «toma el desvío a la GC-3». Con lado,
     * «toma el desvío de la izquierda a la A-2».
     */
    private fun ramp(m: MatchResult): String {
        val (verb, what, sign, side) = m.destructured
        return "$verb ${if (what == "salida") "la salida" else "el desvío"}" +
            (if (side.isEmpty()) "" else " de la $side") + (if (sign.isEmpty()) "" else " a $sign")
    }
}
