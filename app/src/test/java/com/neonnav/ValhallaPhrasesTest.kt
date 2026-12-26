package com.neonnav

import android.app.Application
import com.neonnav.model.LatLon
import com.neonnav.model.Route
import com.neonnav.net.ValhallaPhrases
import com.neonnav.net.ValhallaPhrases.Fork
import com.neonnav.net.ValhallaRouter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToLong

/** Cómo se dicen las indicaciones: el número de la salida delante, de tú, y en una autopista nada de girar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ValhallaPhrasesTest {

    private fun say(text: String, fork: Fork? = null, next: Fork? = null) = ValhallaPhrases.say(text, fork, next)

    @Test
    fun atARoundaboutTheNumberGoesBeforeTheExit() {
        val ordinals = listOf("primera", "segunda", "tercera", "cuarta", "quinta", "sexta", "séptima", "octava", "novena", "décima")
        ordinals.forEachIndexed { i, ordinal ->
            assertEquals("En la rotonda, toma la $ordinal salida.", say("Haga la rotonda y tome la salida ${i + 1}.º."))
        }
        mapOf(
            "Haga la rotonda y tome la salida 2.º hacia Avenida de Cristóbal Colón, GC-510." to
                "En la rotonda, toma la segunda salida hacia Avenida de Cristóbal Colón, GC-510.",
            "Haga la rotonda y tome la salida 1.º hacia Crta. de la Costa/GC-2. Continúe en GC-2." to
                "En la rotonda, toma la primera salida hacia Crta. de la Costa/GC-2. Continúa por la GC-2.",
            "Haga la rotonda y tome la salida 3.º en dirección a GC-20." to
                "En la rotonda, toma la tercera salida en dirección a la GC-20.",
            "Haga la rotonda y tome la salida hacia Calle Mayor." to "En la rotonda, toma la salida hacia Calle Mayor.",
            // El nombre de la rotonda no se dice: taparía en el cartel qué salida es.
            "Incorpórese a Plaza Doctor Santiago Barry Hernández y tome la salida 2.º hacia Avenida Juan Carlos I." to
                "En la rotonda, toma la segunda salida hacia Avenida Juan Carlos I.",
            "Haga la rotonda y tome la salida 11.º." to "En la rotonda, toma la 11.ª salida.",
            "Haga la rotonda." to "Entra en la rotonda.",
            "Salga de la rotonda hacia GC-510." to "Sal de la rotonda hacia la GC-510.",
        ).forEach { (before, after) -> assertEquals(after, say(before)) }
    }

    /** La bifurcación de la GC-23 de Las Palmas: el servidor dice «Gire a la izquierda para permanecer en GC-23». */
    @Test
    fun theRealForkThatSaidToTurnNowSaysWhichLane() {
        val fork = ValhallaRouter.parse(resource("valhalla_gc23.json")).maneuvers[1]
        val expected = "Mantente en el carril izquierdo para seguir por la GC-23."
        assertEquals(listOf(expected, expected, expected), listOf(fork.instruction, fork.verbalAlert, fork.verbalPre))
        assertEquals("La flecha tampoco es la de girar", KEEP_LEFT, fork.type)
    }

    /** Camino de Gáldar, esa GC-23 deja de ser autopista a los pocos metros: la bifurcación es la misma. */
    @Test
    fun itIsStillAForkWhereTheMotorwayEnds() {
        val motorway = m(1, "Continúe.", motorway = true, road = "GC-23")
        val same = route(gentle, motorway, m(15, "Gire a la izquierda para permanecer en GC-23.", road = "GC-23")).maneuvers[1]
        assertEquals("Mantente a la izquierda para seguir por la GC-23.", same.instruction)
        assertEquals(KEEP_LEFT, same.type)
        // Hacia otra calle puede ser un giro de verdad, con la esquina en curva.
        val street = route(gentle, motorway, m(15, "Gire a la izquierda hacia Calle Mayor.", road = "Calle Mayor")).maneuvers[1]
        assertEquals("Gira a la izquierda hacia Calle Mayor.", street.instruction)
        assertEquals(15, street.type)
    }

    @Test
    fun onAMotorwayItTalksAboutLanes() {
        mapOf(
            m(23, "Manténgase a la derecha para tomar la GC-3 en dirección a Tafira/Gáldar.", motorway = true) to
                "Mantente en el carril derecho para tomar la GC-3 en dirección a Tafira/Gáldar.",
            m(24, "Manténgase a la izquierda para permanecer en GC-3.", motorway = true) to
                "Mantente en el carril izquierdo para seguir por la GC-3.",
            m(23, "Manténgase a la derecha en la bifurcación.", motorway = true) to "Mantente en el carril derecho en la bifurcación.",
            m(9, "Siga por la derecha en dirección a San Cristóbal.") to "Mantente en el carril derecho en dirección a San Cristóbal.",
            m(10, "Gire a la derecha hacia GC-31.", motorway = true) to "Mantente en el carril derecho hacia la GC-31.",
        ).forEach { (maneuver, after) ->
            val said = route(gentle, m(1, "Continúe.", motorway = true), maneuver).maneuvers[1]
            assertEquals(after, said.instruction)
            assertEquals(after, if (maneuver.getInt("type") == 24) KEEP_LEFT else KEEP_RIGHT, said.type)
        }
    }

    /** Al salir de la autopista a una calle, una esquina es un giro aunque los dos tramos lleven algo de autopista. */
    @Test
    fun aCornerIsStillATurn() {
        val turn = route(corner, m(1, "Continúe.", motorway = true), m(10, "Gire a la derecha hacia Avenida de América.", motorway = true))
        assertEquals("Gira a la derecha hacia Avenida de América.", turn.maneuvers[1].instruction)
        assertEquals(10, turn.maneuvers[1].type)
        // Y sin autopista de por medio, un ramal en curva también se dice como siempre.
        val street = route(gentle, m(1, "Continúe."), m(15, "Gire a la izquierda."), m(16, "Siga por la izquierda."))
        assertEquals(listOf("Gira a la izquierda.", "Sigue por la izquierda."), street.maneuvers.drop(1).map { it.instruction })
        assertEquals(listOf(15, 16), street.maneuvers.drop(1).map { it.type })
    }

    /** En una carretera de doble sentido (la GC-200), el carril izquierdo es el de los que vienen de frente. */
    @Test
    fun itNeverSendsYouToTheLeftLaneOfAnOrdinaryRoad() {
        val left = m(24, "Manténgase a la izquierda para permanecer en GC-200.")
        for (before in listOf(false, true)) {
            val said = route(gentle, m(1, "Continúe.", motorway = before), left).maneuvers[1].instruction
            assertEquals("Mantente a la izquierda para seguir por la GC-200.", said)
        }
        // Tampoco si la autopista empieza más adelante.
        val entering = route(gentle, m(1, "Continúe."), m(24, "Manténgase a la izquierda para tomar GC-1.", motorway = true))
        assertEquals("Mantente a la izquierda para tomar la GC-1.", entering.maneuvers[1].instruction)
    }

    @Test
    fun goingStraightOnAtAFork() {
        mapOf(
            "Manténgase a la recto en la bifurcación." to "En la bifurcación, sigue recto.",
            "Manténgase a la recto para permanecer en GC-1 en dirección a Telde." to
                "En la bifurcación, sigue recto por la GC-1 en dirección a Telde.",
            "Manténgase a la recto para tomar GC-3." to "En la bifurcación, sigue recto para tomar la GC-3.",
        ).forEach { (before, after) ->
            val said = route(gentle, m(1, "Continúe.", motorway = true), m(22, before, motorway = true)).maneuvers[1]
            assertEquals(after, said.instruction)
            assertEquals(22, said.type)
        }
    }

    @Test
    fun everythingElseIsSaidLikeAFriendWould() {
        mapOf(
            "Conduzca hacia el sur por GC-1." to "Conduce hacia el sur por la GC-1.",
            "Continúe durante 800 metros." to "Continúa durante 800 metros.",
            "Continúe en Calle Mayor durante 1 kilómetro." to "Continúa por Calle Mayor durante 1 kilómetro.",
            "Gire a la izquierda hacia Calle Nueva/GC-21. Continúe en GC-21." to
                "Gira a la izquierda hacia Calle Nueva/GC-21. Continúa por la GC-21.",
            "Gire completamente a la derecha para permanecer en Calle Mayor." to
                "Gira completamente a la derecha para seguir por Calle Mayor.",
            "Haga un cambio de sentido a la izquierda en Calle Mayor." to "Haz un cambio de sentido a la izquierda en Calle Mayor.",
            "Tome la salida 48 en dirección a Sonnenland, El Tablero." to "Toma la salida 48 en dirección a Sonnenland, El Tablero.",
            "Tome la salida 16B hacia GC-20 en dirección a Arucas/Firgas." to "Toma la salida 16B hacia la GC-20 en dirección a Arucas/Firgas.",
            "Tome la salida GC-2." to "Toma la salida a la GC-2.",
            // «Vía de salida» lo dice también al entrar en una autopista.
            "Tome la vía de salida GC-3." to "Toma el desvío a la GC-3.",
            "Tome la vía de salida A-2 a la izquierda." to "Toma el desvío de la izquierda a la A-2.",
            "Gire a la derecha para tomar la vía de salida en dirección a Telde." to "Gira a la derecha para tomar el desvío en dirección a Telde.",
            "Siga recto para tomar la vía de salida GC-2." to "Sigue recto para tomar el desvío a la GC-2.",
            "Incorpórese a la derecha a GC-1." to "Incorpórate por la derecha a la GC-1.",
            // El artículo de las carreteras, el servidor lo pone también delante de una calle.
            "Manténgase a la derecha para tomar la Calle Mayor en dirección a Telde." to
                "Mantente a la derecha para tomar Calle Mayor en dirección a Telde.",
            "Ha llegado a su destino." to "Has llegado a tu destino.",
            "Llegará a su destino." to "Llegarás a tu destino.",
            "Su destino está a la izquierda." to "Tu destino está a la izquierda.",
            // Lo que no conoce lo deja como está.
            "GC-1 se convierte en GC-200." to "GC-1 se convierte en GC-200.",
            "Tuerza por aquí." to "Tuerza por aquí.",
            "" to "",
        ).forEach { (before, after) -> assertEquals(after, say(before)) }
    }

    /** El servidor junta dos maniobras seguidas en una frase; cada mitad se dice según lo que es. */
    @Test
    fun twoManeuversInOnePhrase() {
        assertEquals(
            "Gira a la derecha. Luego, en la rotonda, toma la segunda salida hacia Calle Mayor.",
            say("Gire a la derecha. Después Haga la rotonda y tome la salida 2.º hacia Calle Mayor."),
        )
        assertEquals(
            "Toma la salida a la izquierda. Luego, en 100 metros, mantente en el carril izquierdo para tomar la GC-3.",
            say("Tome la salida a la izquierda. Después, en 100 metros, Manténgase a la izquierda para tomar GC-3.", next = Fork.LANE),
        )
    }

    @Test
    fun theRecordedRoutesHaveNoFormalPhrasesLeft() {
        val formal = Regex("""(?<!\p{L})(Gire|[Tt]ome|Manténgase|Siga|Continúe|Haga|Salga|Incorpórese|Conduzca|[Ss]u destino|Llegará|permanecer)(?!\p{L})|\d\.[ºª]""")
        for (file in listOf("valhalla_gran_canaria.json", "valhalla_madrid.json")) {
            ValhallaRouter.parse(resource(file)).maneuvers
                .flatMap { listOfNotNull(it.instruction, it.verbalAlert, it.verbalPre, it.verbalPost) }
                .forEach { assertFalse(it, formal.containsMatchIn(it)) }
        }
    }

    private fun resource(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    // Un ramal que se separa poco a poco, y una esquina.
    private val gentle = listOf(LatLon(28.0, -15.4), LatLon(28.001, -15.4), LatLon(28.002, -15.3997), LatLon(28.003, -15.3994))
    private val corner = listOf(LatLon(28.0, -15.4), LatLon(28.001, -15.4), LatLon(28.001, -15.399))

    /** Una maniobra como la da el servidor; [motorway], si lleva algún tramo de autopista; [road], por dónde sigue. */
    private fun m(type: Int, text: String, motorway: Boolean = false, road: String? = null): JSONObject =
        JSONObject().put("type", type).put("instruction", text).apply {
            if (motorway) put("highway", true)
            if (road != null) put("street_names", JSONArray(listOf(road)))
        }

    /** La respuesta del servidor con estas maniobras, una en cada punto de [shape]. */
    private fun route(shape: List<LatLon>, vararg maneuvers: JSONObject): Route {
        maneuvers.forEachIndexed { i, m -> m.put("begin_shape_index", i).put("end_shape_index", i + 1) }
        val leg = JSONObject().put("shape", encode(shape)).put("maneuvers", JSONArray(maneuvers.toList()))
        val trip = JSONObject().put("legs", JSONArray().put(leg)).put("summary", JSONObject().put("length", 0.3).put("time", 20))
        return ValhallaRouter.parse(JSONObject().put("trip", trip).toString())
    }

    private fun encode(points: List<LatLon>): String = buildString {
        var previous = 0L to 0L
        for (p in points) {
            val now = (p.lat * 1e6).roundToLong() to (p.lon * 1e6).roundToLong()
            for (delta in listOf(now.first - previous.first, now.second - previous.second)) {
                var v = if (delta < 0) (delta shl 1).inv() else delta shl 1
                while (v >= 0x20) {
                    append(((v and 0x1f or 0x20) + 63).toInt().toChar())
                    v = v shr 5
                }
                append((v + 63).toInt().toChar())
            }
            previous = now
        }
    }

    private companion object {
        const val KEEP_RIGHT = 23
        const val KEEP_LEFT = 24
    }
}
