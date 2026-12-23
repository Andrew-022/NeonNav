package com.neonnav.map

import java.time.LocalDate
import java.time.Month
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * La nieve de Navidad de los mapas (la pinta WinterView): cuándo sale sola, cuándo nieva (no
 * mientras conduces), cómo caen los copos y la forma de la escarcha de los bordes. Es dibujo propio,
 * hecho con números al azar de semilla fija: para un mismo tamaño de pantalla sale siempre igual.
 */
object Winter {

    /** Navidad: del 1 de diciembre al 6 de enero (Reyes), los dos incluidos. */
    fun isChristmas(date: LocalDate): Boolean =
        date.month == Month.DECEMBER || (date.month == Month.JANUARY && date.dayOfMonth <= 6)

    // ------------------------------------------------------------------ Cuándo nieva

    /**
     * Si nieva: no mientras vas en coche, para no distraer (la escarcha sí se queda). Deja de nevar
     * en cuanto vas a más de [stopAbove] m/s y vuelve cuando llevas [resumeAfterMs] ms por debajo de
     * [resumeBelow]. Sin velocidad conocida, nieva.
     */
    class SnowGate(private val stopAbove: Double, private val resumeBelow: Double, private val resumeAfterMs: Long) {
        var snowing = true
            private set
        private var slowSince = NEVER

        /** Llega la velocidad [speed] (m/s) en el momento [nowMs]. Devuelve si nieva. */
        fun update(speed: Double, nowMs: Long): Boolean {
            when {
                speed > stopAbove -> {
                    snowing = false
                    slowSince = NEVER
                }
                speed < resumeBelow -> if (!snowing) {
                    if (slowSince == NEVER) slowSince = nowMs
                    if (nowMs - slowSince >= resumeAfterMs) snowing = true
                }
                // Entre las dos: sigue como estaba, pero la espera para volver a nevar empieza de nuevo.
                else -> slowSince = NEVER
            }
            return snowing
        }

        companion object {
            private const val NEVER = Long.MIN_VALUE

            /** En el móvil nieva también andando o corriendo; a más de ~14 km/h deja de nevar. */
            fun phone() = SnowGate(stopAbove = 4.0, resumeBelow = 2.5, resumeAfterMs = 2_000)

            /** En el coche solo nieva parado: a más de ~9 km/h deja de nevar, y vuelve tras 5 s quieto. */
            fun car() = SnowGate(stopAbove = 2.5, resumeBelow = 1.0, resumeAfterMs = 5_000)
        }
    }

    // ------------------------------------------------------------------ Los copos

    /** Un copo. Medidas en px y segundos. */
    class Flake {
        var x = 0f
        var y = 0f

        /** Radio del copo. */
        var radius = 0f

        /** Lo que baja por segundo. */
        var fall = 0f
        var swayAmp = 0f
        var swayRate = 0f
        var phase = 0f

        /** De 0 (lejos: pequeño, lento y tenue) a 1 (cerca). */
        var near = 0f
        var alpha = 0f

        /** Con forma de estrella de seis puntas (los más cercanos), girando despacio. */
        var crystal = false
        var angle = 0f
        var spin = 0f

        /** Cuánto se ve ya, de 0 a 1: los que vuelven a entrar al mover el mapa aparecen poco a poco. */
        var appear = 1f

        /** Dónde se dibuja: con el vaivén de lado a lado. */
        fun drawX(time: Float): Float = x + swayAmp * sin(swayRate * time + phase)
    }

    /**
     * Copos que caen sobre una pantalla: los mueve [step]; al salir por abajo vuelven a caer desde arriba. Y
     * van con el mapa: [moveWithGround] los mueve cuando se arrastra, se gira o se acerca.
     */
    class Snowfall(seed: Int = 1225) {
        private val random = Random(seed)
        val flakes = ArrayList<Flake>()

        /** Segundos de nieve (para el vaivén y el viento). */
        var time = 0f
            private set
        private var width = 0f
        private var height = 0f
        private var unit = 1f

        /** Para una pantalla de [width] x [height] px con [unit] px por dp: los copos, ya repartidos por toda ella. */
        fun resize(width: Float, height: Float, unit: Float) {
            if (width == this.width && height == this.height && unit == this.unit) return
            this.width = width
            this.height = height
            this.unit = unit
            flakes.clear()
            repeat(flakeCount(width, height, unit)) { flakes.add(Flake().also { spawn(it, anywhere = true) }) }
        }

        fun step(dt: Float) {
            if (width <= 0f || height <= 0f) return
            time += dt
            val wind = windAt(time) * unit
            for (f in flakes) {
                f.y += f.fall * dt
                f.x += wind * (0.4f + 0.6f * f.near) * dt
                f.angle += f.spin * dt
                if (f.appear < 1f) f.appear = min(1f, f.appear + dt / APPEAR_S)
                val margin = f.radius * 2 + f.swayAmp
                when {
                    f.y - f.radius * 2 > height -> spawn(f, anywhere = false)
                    f.x < -margin -> f.x += width + 2 * margin
                    f.x > width + margin -> f.x -= width + 2 * margin
                }
            }
        }

        private fun spawn(f: Flake, anywhere: Boolean) {
            // Más copos lejanos que cercanos.
            val near = random.nextFloat().pow(1.7f)
            f.near = near
            f.crystal = near > CRYSTAL_NEAR
            val size = if (f.crystal) {
                lerp(4.5f, 6.5f, random.nextFloat())
            } else {
                lerp(1.4f, 3.4f, near) * lerp(0.85f, 1.15f, random.nextFloat())
            }
            f.radius = size * unit
            f.fall = lerp(24f, 80f, near) * lerp(0.85f, 1.15f, random.nextFloat()) * unit
            f.swayAmp = lerp(3f, 12f, random.nextFloat()) * unit
            f.swayRate = lerp(0.5f, 1.4f, random.nextFloat())
            f.phase = random.nextFloat() * 2f * PI.toFloat()
            f.alpha = lerp(0.55f, 0.95f, near)
            f.angle = random.nextFloat() * 60f
            f.spin = lerp(-30f, 30f, random.nextFloat())
            f.appear = 1f
            f.x = random.nextFloat() * width
            f.y = if (anywhere) random.nextFloat() * height else -f.radius * 2 - random.nextFloat() * SPAWN_ABOVE_DP * unit
        }

        /**
         * El mapa se ha movido: lo que había en ([cx], [cy]) está ahora en ([x0], [y0]), y lo que había [u] px
         * a la derecha y [u] px más abajo, en ([x1], [y1]) y ([x2], [y2]) (px de esta pantalla). Con eso se sabe
         * cuánto se ha arrastrado, girado y acercado, y los copos se mueven con él: los lejanos, como el suelo;
         * los cercanos, algo más, como lo que está más cerca de quien mira.
         *
         * Para que no se queden huecos: al arrastrar o girar, los que se salen vuelven a entrar por el otro
         * lado, por donde aparece mapa nuevo; al acercar, los que se salen reaparecen por cualquier sitio, poco
         * a poco; y al alejar, como se juntan hacia el centro, algunos pasan a los bordes que se quedan vacíos.
         */
        fun moveWithGround(cx: Float, cy: Float, u: Float, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float) {
            if (width <= 0f || height <= 0f || !(u > 0f)) return
            // Cómo se ha deformado el suelo: las columnas (a, c) y (b, d) son a dónde han ido los dos lados de la cruz.
            val a = (x1 - x0) / u
            val c = (y1 - y0) / u
            val b = (x2 - x0) / u
            val d = (y2 - y0) / u
            val det = a * d - b * c
            val dx = x0 - cx
            val dy = y0 - cy
            // Sin sentido (puntos en el horizonte, o un salto imposible de un fotograma a otro): no se mueven.
            if (!det.isFinite() || !dx.isFinite() || !dy.isFinite() || abs(det) !in MIN_GROUND_DET..MAX_GROUND_DET) return
            val scale = sqrt(abs(det))
            for (f in flakes) {
                val zoom = scale.pow(ZOOM_DEPTH * f.near)
                val pan = 1f + PAN_DEPTH * f.near
                val rx = f.x - cx
                val ry = f.y - cy
                var nx = cx + zoom * (a * rx + b * ry) + pan * dx
                var ny = cy + zoom * (c * rx + d * ry) + pan * dy
                // Lo que crece esta capa de copos (en superficie): más de 1 al acercar, menos al alejar.
                var grow = abs(det) * zoom * zoom
                if (abs(grow - 1f) < GROW_DEAD) grow = 1f
                val margin = f.radius * 2 + f.swayAmp
                val left = -margin
                val right = width + margin
                val top = -(f.radius * 2 + SPAWN_ABOVE_DP * unit)
                val bottom = height + f.radius * 2
                val out = nx < left || nx > right || ny < top || ny > bottom
                when {
                    out && grow > 1f -> {
                        nx = random.nextFloat() * width
                        ny = random.nextFloat() * height
                        f.appear = 0f
                    }
                    out -> {
                        nx = wrap(nx, left, right)
                        ny = wrap(ny, top, bottom)
                    }
                    grow < 1f && random.nextFloat() < 1f - grow -> {
                        uncovered(cx, cy, a, b, c, d, det, zoom, pan * dx, pan * dy)
                        nx = spot[0]
                        ny = spot[1]
                        f.appear = 0f
                    }
                }
                f.x = nx
                f.y = ny
            }
        }

        private val spot = FloatArray(2)

        /**
         * En [spot], un sitio al azar de lo que el mapa acaba de destapar al alejarse (lo que antes quedaba fuera
         * de la pantalla) para una capa de copos que se ha deformado con ([a], [b], [c], [d]) (de determinante
         * [det]) por [zoom] y desplazado ([dx], [dy]); si no se encuentra, uno cualquiera.
         */
        private fun uncovered(cx: Float, cy: Float, a: Float, b: Float, c: Float, d: Float, det: Float, zoom: Float, dx: Float, dy: Float) {
            // El inverso de lo que se ha movido la capa: de dónde viene lo que ahora está en (px, py).
            val inv = 1f / (det * zoom)
            repeat(UNCOVER_TRIES) {
                val px = random.nextFloat() * width
                val py = random.nextFloat() * height
                val ex = px - cx - dx
                val ey = py - cy - dy
                val qx = cx + inv * (d * ex - b * ey)
                val qy = cy + inv * (-c * ex + a * ey)
                if (qx < 0f || qx > width || qy < 0f || qy > height) {
                    spot[0] = px
                    spot[1] = py
                    return
                }
            }
            spot[0] = random.nextFloat() * width
            spot[1] = random.nextFloat() * height
        }

        /** [v] dentro de [lo]..[hi], dando la vuelta: lo que sale por un lado entra por el otro. */
        private fun wrap(v: Float, lo: Float, hi: Float): Float {
            val span = hi - lo
            if (span <= 0f) return v
            var r = (v - lo) % span
            if (r < 0f) r += span
            return lo + r
        }
    }

    /** Cuántos copos: uno por cada [DP2_PER_FLAKE] dp² de pantalla, entre [MIN_FLAKES] y [MAX_FLAKES]. */
    fun flakeCount(width: Float, height: Float, unit: Float): Int {
        if (width <= 0f || height <= 0f || unit <= 0f) return 0
        return ((width / unit) * (height / unit) / DP2_PER_FLAKE).roundToInt().coerceIn(MIN_FLAKES, MAX_FLAKES)
    }

    /** Un viento suave que cambia despacio, en dp/s (positivo, hacia la derecha). */
    fun windAt(time: Float): Float = 7f * sin(time * 0.11f) + 3f * sin(time * 0.37f + 1.3f)

    // ------------------------------------------------------------------ La escarcha

    /** Hasta dónde llega la escarcha por el medio de cada borde, en px (en las esquinas, más). */
    fun frostDepth(width: Float, height: Float, unit: Float, isCar: Boolean): Float =
        min((if (isCar) CAR_FROST_DP else PHONE_FROST_DP) * unit, min(width, height) * MAX_FROST_SHARE)

    /**
     * La distancia "suave" de (x, y) al borde de la pantalla: la de verdad por el medio de los lados,
     * y menos en las esquinas (en la diagonal, un 30 % menos), que es donde más hiela.
     */
    fun edgeDistance(x: Float, y: Float, width: Float, height: Float): Float {
        val dx = min(x, width - x)
        val dy = min(y, height - y)
        if (dx <= 0f || dy <= 0f) return 0f
        return 1f / sqrt(1f / (dx * dx) + 1f / (dy * dy))
    }

    /**
     * Cuánto cubre la escarcha un punto a [distance] del borde ([edgeDistance]): 1 pegado al borde y
     * 0 a partir de [depth] por algo entre 0,55 y 1,45, según [noise] (de 0 a 1): así no es un marco recto.
     */
    fun frostCover(distance: Float, depth: Float, noise: Float): Float =
        1f - smoothstep(0f, depth * frostReach(noise), distance)

    /** Lo que se alarga o se encoge la escarcha donde el ruido vale [noise]. */
    fun frostReach(noise: Float): Float = 0.55f + 0.9f * noise

    /** El ruido de la escarcha en (x, y), ya repartido de 0 a 1, en una pantalla de lado corto [short]. */
    fun frostNoise(noise: Noise, x: Float, y: Float, short: Float): Float =
        smoothstep(0.25f, 0.75f, noise.fbm(x / short * NOISE_SCALE, y / short * NOISE_SCALE))

    /** Ruido suave de 0 a 1 (ruido de valores, tres octavas) para que la escarcha tenga un borde irregular. */
    class Noise(seed: Int) {
        private val perm = IntArray(512)

        init {
            val p = (0 until 256).shuffled(Random(seed))
            for (i in 0 until 512) perm[i] = p[i and 255]
        }

        private fun corner(ix: Int, iy: Int): Float = perm[perm[ix and 255] + (iy and 255)] / 255f

        fun value(x: Float, y: Float): Float {
            val fx = floor(x)
            val fy = floor(y)
            val ix = fx.toInt()
            val iy = fy.toInt()
            val tx = x - fx
            val ty = y - fy
            val sx = tx * tx * (3 - 2 * tx)
            val sy = ty * ty * (3 - 2 * ty)
            val top = lerp(corner(ix, iy), corner(ix + 1, iy), sx)
            val bottom = lerp(corner(ix, iy + 1), corner(ix + 1, iy + 1), sx)
            return lerp(top, bottom, sy)
        }

        fun fbm(x: Float, y: Float): Float =
            (value(x, y) * 4f + value(x * 2.03f + 17f, y * 2.03f + 31f) * 2f + value(x * 4.1f + 5f, y * 4.1f + 11f)) / 7f
    }

    /** Recibe los trazos de los cristales: una línea de grosor [level] (0 tallo, 1 rama, 2 ramita) y opacidad [alpha]. */
    fun interface StrokeSink {
        fun line(x0: Float, y0: Float, x1: Float, y1: Float, level: Int, alpha: Float)
    }

    /**
     * Los cristales de hielo de la escarcha: helechos como plumas que crecen desde los bordes hacia
     * dentro (más largos cerca de las esquinas y donde la escarcha llega más lejos), con ramas a 60°
     * como el hielo de verdad, y estrellitas de hielo entre ellos, más juntas pegadas al borde.
     * [depth] como en [frostDepth]; [unit], los px de un dp.
     */
    fun frostCrystals(width: Float, height: Float, depth: Float, unit: Float, noise: Noise, sink: StrokeSink, seed: Int = 61) {
        if (width <= 0f || height <= 0f || depth <= 0f || unit <= 0f) return
        val random = Random(seed)
        val short = min(width, height)
        val spacing = FERN_SPACING_DP * unit
        // Los cuatro bordes: principio (x, y), dirección a lo largo, dirección hacia dentro y largo.
        val edges = arrayOf(
            floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, width),
            floatArrayOf(0f, height, 1f, 0f, 0f, -1f, width),
            floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f, height),
            floatArrayOf(width, 0f, 0f, 1f, -1f, 0f, height),
        )
        for (e in edges) {
            val length = e[6]
            val inward = atan2(e[5], e[4])
            var t = random.nextFloat() * spacing
            while (t < length) {
                val sx = e[0] + e[2] * t
                val sy = e[1] + e[3] * t
                // 1 en la esquina, 0 lejos de ella.
                val corner = 1f - (min(t, length - t) / (depth * 2.5f)).coerceIn(0f, 1f)
                val n = frostNoise(noise, sx, sy, short)
                val len = depth * (0.3f + 0.9f * n) * (1f + 0.35f * corner) * lerp(0.75f, 1.1f, random.nextFloat())
                fern(sink, random, sx, sy, inward + lerp(-0.6f, 0.6f, random.nextFloat()), len, unit, 0)
                t += spacing * lerp(0.6f, 1.4f, random.nextFloat()) * (1f - 0.4f * corner)
            }
        }
        // Estrellitas de hielo: muchas pegadas al borde y menos hacia dentro.
        val stars = (2 * (width + height) / (STAR_SPACING_DP * unit)).roundToInt()
        repeat(stars) {
            val e = edges[random.nextInt(edges.size)]
            val t = random.nextFloat() * e[6]
            val sx = e[0] + e[2] * t
            val sy = e[1] + e[3] * t
            val depthHere = depth * frostReach(frostNoise(noise, sx, sy, short))
            val inset = depthHere * 0.85f * random.nextFloat().pow(1.6f)
            val x = sx + e[4] * inset
            val y = sy + e[5] * inset
            val arm = lerp(1.2f, 3.2f, random.nextFloat()) * unit
            val turn = random.nextFloat() * PI.toFloat()
            val alpha = lerp(0.3f, 0.65f, random.nextFloat()) * (1f - 0.7f * inset / depthHere)
            for (k in 0 until 3) {
                val a = turn + k * BRANCH_ANGLE
                sink.line(x - cos(a) * arm, y - sin(a) * arm, x + cos(a) * arm, y + sin(a) * arm, 2, alpha)
            }
        }
    }

    /**
     * Un helecho de hielo como una pluma: un tallo que se curva un poco y echa ramas a los dos lados a
     * 60°, cada vez más cortas hacia la punta; las ramas echan ramitas igual.
     */
    private fun fern(sink: StrokeSink, random: Random, x0: Float, y0: Float, angle0: Float, length: Float, unit: Float, level: Int) {
        if (length < 1.5f * unit) return
        val step = FERN_STEP_DP[level] * unit
        val alpha = FERN_ALPHA[level]
        val bend = lerp(-0.035f, 0.035f, random.nextFloat())
        var x = x0
        var y = y0
        var angle = angle0
        var walked = 0f
        var nextBranch = step * lerp(0.6f, 1.4f, random.nextFloat())
        while (walked < length) {
            val seg = min(step, length - walked)
            angle += bend + lerp(-0.05f, 0.05f, random.nextFloat())
            val nx = x + cos(angle) * seg
            val ny = y + sin(angle) * seg
            sink.line(x, y, nx, ny, level, alpha * (1f - 0.6f * walked / length))
            walked += seg
            x = nx
            y = ny
            if (level < 2 && walked >= nextBranch && walked < length * 0.94f) {
                // Lo que queda hasta la punta: las ramas, cada vez más cortas.
                val rest = (1f - walked / length).pow(0.8f)
                val branch = length * FERN_BRANCH[level] * rest * lerp(0.7f, 1.05f, random.nextFloat())
                for (side in SIDES) {
                    val turn = side * (BRANCH_ANGLE + lerp(-0.12f, 0.12f, random.nextFloat()))
                    fern(sink, random, x, y, angle + turn, branch * lerp(0.8f, 1f, random.nextFloat()), unit, level + 1)
                }
                nextBranch = walked + step * lerp(0.9f, 1.5f, random.nextFloat())
            }
        }
    }

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /** Un copo por cada tantos dp² de pantalla (en el móvil salen unos 80). */
    const val DP2_PER_FLAKE = 4500f
    const val MIN_FLAKES = 12
    const val MAX_FLAKES = 160

    /** Hasta dónde llega la escarcha por el medio de los bordes: en el coche, menos, para que se vea más mapa. */
    const val PHONE_FROST_DP = 50f
    const val CAR_FROST_DP = 34f

    /** Y nunca más de esta parte del lado corto de la pantalla. */
    const val MAX_FROST_SHARE = 0.16f

    private const val CRYSTAL_NEAR = 0.78f

    /** Cuánto más rápido que el suelo se mueven al arrastrar el mapa los copos más cercanos (los lejanos, igual). */
    const val PAN_DEPTH = 0.35f

    /** Y cuánto más se abren o se juntan al acercar o alejar (como potencia del zoom). */
    const val ZOOM_DEPTH = 0.6f

    /** Segundos que tarda en verse del todo un copo que vuelve a entrar al mover el mapa. */
    const val APPEAR_S = 0.4f

    /** Hasta cuánto por encima de la pantalla nacen los copos que van a entrar cayendo, en dp. */
    private const val SPAWN_ABOVE_DP = 40f
    private const val MIN_GROUND_DET = 0.05f
    private const val MAX_GROUND_DET = 20f
    private const val GROW_DEAD = 0.002f
    private const val UNCOVER_TRIES = 64
    private const val NOISE_SCALE = 4f
    private const val FERN_SPACING_DP = 34f
    private const val STAR_SPACING_DP = 15f

    /** Tallo, ramas y ramitas: cada cuánto se tuercen (dp), cuánto se ven y lo largas que salen sus ramas. */
    private val FERN_STEP_DP = floatArrayOf(3f, 2.2f, 1.6f)
    private val FERN_ALPHA = floatArrayOf(0.75f, 0.5f, 0.35f)
    private val FERN_BRANCH = floatArrayOf(0.3f, 0.38f)
    private val SIDES = floatArrayOf(-1f, 1f)
    private const val BRANCH_ANGLE = (PI / 3).toFloat()
}
