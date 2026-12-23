package com.neonnav

import android.app.Application
import android.content.Context
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.neonnav.map.Winter
import com.neonnav.map.WinterView
import com.neonnav.nav.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** La nieve y la escarcha de Navidad: cuándo salen, cuándo nieva, cómo caen los copos y dónde va la escarcha. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WinterTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val realToday = AppSettings.today
    private val prefs get() = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @After
    fun tearDown() {
        AppSettings.today = realToday
        prefs.edit().remove("christmas_snow").remove("christmas_frost").commit()
        AppSettings.init(app)
    }

    /** Como al abrir la app ese día. */
    private fun openOn(year: Int, month: Int, day: Int) {
        AppSettings.today = { LocalDate.of(year, month, day) }
        AppSettings.init(app)
    }

    @Test
    fun christmasIsFromTheFirstOfDecemberToEpiphany() {
        assertFalse(Winter.isChristmas(LocalDate.of(2026, 11, 30)))
        assertTrue(Winter.isChristmas(LocalDate.of(2026, 12, 1)))
        assertTrue(Winter.isChristmas(LocalDate.of(2026, 12, 25)))
        assertTrue(Winter.isChristmas(LocalDate.of(2027, 1, 1)))
        assertTrue(Winter.isChristmas(LocalDate.of(2027, 1, 6)))
        assertFalse(Winter.isChristmas(LocalDate.of(2027, 1, 7)))
        assertFalse(Winter.isChristmas(LocalDate.of(2027, 7, 15)))
    }

    @Test
    fun itComesAloneAtChristmasAndTurnedOffItComesBackTheNextOne() {
        val snow = AppSettings.christmasSnow
        openOn(2026, 12, 23)
        assertTrue(snow.value)
        // No se guarda nada: va con la temporada.
        assertFalse(prefs.contains("christmas_snow"))

        snow.set(false)
        assertFalse(snow.on.value)
        openOn(2026, 12, 26)
        assertFalse(snow.value)
        // Tras Reyes ya coincide con la temporada: lo elegido se olvida...
        openOn(2027, 1, 7)
        assertFalse(snow.value)
        assertFalse(prefs.contains("christmas_snow"))
        // ...y la Navidad siguiente vuelve sola.
        openOn(2027, 12, 1)
        assertTrue(snow.value)
    }

    @Test
    fun turnedOnInSummerItGoesAwayAloneAfterEpiphany() {
        val snow = AppSettings.christmasSnow
        openOn(2027, 7, 15)
        assertFalse(snow.value)
        snow.set(true)
        assertTrue(prefs.getBoolean("christmas_snow", false))
        openOn(2027, 11, 30)
        assertTrue(snow.value)
        openOn(2027, 12, 1)
        assertTrue(snow.value)
        assertFalse(prefs.contains("christmas_snow"))
        openOn(2028, 1, 7)
        assertFalse(snow.value)
    }

    @Test
    fun withTheAppOpenFromOneDayToTheNextItNoticesTheNewDay() {
        val snow = AppSettings.christmasSnow
        openOn(2027, 1, 6)
        assertTrue(snow.on.value)
        AppSettings.today = { LocalDate.of(2027, 1, 7) }
        snow.refresh()
        assertFalse(snow.on.value)
    }

    @Test
    fun theSnowAndTheFrostGoOnAndOffApart() {
        val snow = AppSettings.christmasSnow
        val frost = AppSettings.christmasFrost
        openOn(2026, 12, 23)
        assertTrue(snow.value)
        assertTrue(frost.value)

        // Sin copos, la escarcha se queda; y solo se guarda lo quitado.
        snow.set(false)
        assertTrue(frost.on.value)
        assertFalse(prefs.getBoolean("christmas_snow", true))
        assertFalse(prefs.contains("christmas_frost"))
        openOn(2026, 12, 24)
        assertFalse(snow.value)
        assertTrue(frost.value)

        // Al revés: copos sin escarcha.
        snow.set(true)
        frost.set(false)
        assertFalse(prefs.contains("christmas_snow"))
        assertFalse(prefs.getBoolean("christmas_frost", true))
        openOn(2026, 12, 25)
        assertTrue(snow.value)
        assertFalse(frost.value)
        // Fuera de Navidad se van los dos solos, y la siguiente vuelven los dos.
        openOn(2027, 1, 7)
        assertFalse(snow.value)
        assertFalse(frost.value)
        openOn(2027, 12, 1)
        assertTrue(snow.value)
        assertTrue(frost.value)

        // En el mapa: nieva con los copos puestos, haya escarcha o no; y yendo en coche, no.
        val view = WinterView(app, isCar = false)
        view.frost = true
        assertFalse(view.snowing)
        view.snow = true
        assertTrue(view.snowing)
        view.frost = false
        assertTrue(view.snowing)
        view.onSpeed(13.9)
        assertFalse(view.snowing)
    }

    @Test
    fun itStopsSnowingWhileDrivingAndSnowsAgainWhenStopped() {
        val phone = Winter.SnowGate.phone()
        // Sin velocidad conocida, nieva; andando y corriendo, también.
        assertTrue(phone.snowing)
        assertTrue(phone.update(1.4, 0))
        assertTrue(phone.update(3.0, 1_000))
        // En coche a 50 km/h, no; despacio, sigue sin nevar.
        assertFalse(phone.update(13.9, 2_000))
        assertFalse(phone.update(3.0, 3_000))
        // Parado vuelve a nevar, tras 2 s.
        assertFalse(phone.update(0.0, 4_000))
        assertFalse(phone.update(0.0, 5_000))
        assertTrue(phone.update(0.0, 6_000))

        // En el coche, a 11 km/h ya no nieva, y vuelve a nevar tras 5 s parado del todo.
        val car = Winter.SnowGate.car()
        assertFalse(car.update(3.0, 0))
        assertFalse(car.update(0.5, 1_000))
        // Se mueve un poco (como en un atasco): la espera empieza de nuevo.
        assertFalse(car.update(1.5, 3_000))
        assertFalse(car.update(0.0, 4_000))
        assertFalse(car.update(0.0, 8_000))
        assertTrue(car.update(0.0, 9_000))
    }

    @Test
    fun theFlakesFillTheScreenAndKeepFalling() {
        // Un móvil de 1080 x 2400 px a 2,625 px por dp: unos 80 copos.
        val unit = 2.625f
        assertEquals(84, Winter.flakeCount(1080f, 2400f, unit))
        assertEquals(Winter.MIN_FLAKES, Winter.flakeCount(100f, 100f, 1f))
        assertEquals(Winter.MAX_FLAKES, Winter.flakeCount(4000f, 4000f, 1f))

        val snow = Winter.Snowfall()
        snow.resize(1080f, 2400f, unit)
        assertEquals(84, snow.flakes.size)
        // Repartidos por toda la pantalla desde el principio (no empiezan todos arriba).
        assertTrue(snow.flakes.count { it.y > 1200f } > 20)
        // Unos pocos, los más cercanos, son estrellas.
        val stars = snow.flakes.count { it.crystal }
        assertTrue(stars in 1 until snow.flakes.size / 4)

        val before = snow.flakes.map { it.y }
        snow.step(0.5f)
        // Todos han bajado (o han vuelto a empezar por arriba).
        snow.flakes.forEachIndexed { i, f -> assertTrue(f.y > before[i] || f.y < 0f) }

        // Un minuto de nieve: siguen todos, alrededor de la pantalla.
        repeat(1800) { snow.step(1 / 30f) }
        assertEquals(84, snow.flakes.size)
        for (f in snow.flakes) {
            val margin = f.radius * 2 + f.swayAmp
            assertTrue(f.x >= -margin - 1f && f.x <= 1080f + margin + 1f)
            assertTrue(f.y >= -f.radius * 2 - 40f * unit - 1f && f.y <= 2400f + f.radius * 2 + 1f)
        }
    }

    @Test
    fun theFlakesMoveWithTheMap() {
        val unit = 2.625f
        val w = 1080f
        val h = 2400f
        val snow = Winter.Snowfall()
        snow.resize(w, h, unit)
        val n = snow.flakes.size
        val cx = w / 2
        val cy = h / 2
        val u = 270f
        // Mueve el mapa: lo arrastra (dx, dy), lo acerca (scale) y lo gira (turn) alrededor del centro.
        fun move(dx: Float = 0f, dy: Float = 0f, scale: Float = 1f, turn: Double = 0.0) {
            val cs = cos(turn).toFloat() * scale
            val sn = sin(turn).toFloat() * scale
            snow.moveWithGround(cx, cy, u, cx + dx, cy + dy, cx + dx + u * cs, cy + dy + u * sn, cx + dx - u * sn, cy + dy + u * cs)
        }
        fun allInside() = snow.flakes.all { f ->
            val margin = f.radius * 2 + f.swayAmp
            f.x >= -margin - 0.01f && f.x <= w + margin + 0.01f &&
                f.y >= -(f.radius * 2 + 40f * unit) - 0.01f && f.y <= h + f.radius * 2 + 0.01f
        }

        // Arrastrar 60 px a la derecha: los lejanos se mueven como el suelo y los cercanos algo más; los que se
        // salen por la derecha vuelven a entrar por la izquierda, a la misma altura, sin aparecer de golpe.
        val before = snow.flakes.map { it.x to it.y }
        move(dx = 60f)
        var wrapped = 0
        snow.flakes.forEachIndexed { i, f ->
            val (x, y) = before[i]
            assertEquals(y, f.y, 0.01f)
            val moved = f.x - x
            if (moved < 0f) wrapped++ else assertEquals(60f * (1f + Winter.PAN_DEPTH * f.near), moved, 0.01f)
        }
        assertTrue("$wrapped vuelven a entrar", wrapped in 1 until n / 4)
        assertEquals(n, snow.flakes.size)
        assertTrue(allInside())
        assertTrue(snow.flakes.all { it.appear == 1f })

        // Girar un cuarto de vuelta, poco a poco: siguen todos dentro.
        repeat(18) { move(turn = PI / 36) }
        assertTrue(allInside())

        // Alejar mucho (a la mitad): no se amontonan en el centro; siguen por toda la pantalla.
        repeat(30) { move(scale = 0.5f.pow(1f / 30)) }
        val outer = snow.flakes.count { abs(it.x - cx) > w * 0.3f || abs(it.y - cy) > h * 0.3f }
        assertTrue("$outer de $n por fuera del centro", outer > n * 0.4f)
        assertTrue(allInside())

        // Acercar mucho (al doble): los que se salen reaparecen dentro, poco a poco.
        repeat(30) { move(scale = 2f.pow(1f / 30)) }
        assertTrue(allInside())
        val middle = snow.flakes.count { abs(it.x - cx) < w * 0.3f && abs(it.y - cy) < h * 0.3f }
        assertTrue("$middle de $n en el centro", middle > n * 0.15f)
        assertTrue(snow.flakes.any { it.appear < 1f })
        snow.step(Winter.APPEAR_S)
        assertTrue(snow.flakes.all { it.appear == 1f })

        // Datos sin sentido (los tres puntos en el mismo sitio, o sin número): no se mueven.
        val still = snow.flakes.map { it.x to it.y }
        snow.moveWithGround(cx, cy, u, cx, cy, cx, cy, cx, cy)
        snow.moveWithGround(cx, cy, u, Float.NaN, cy, cx + u, cy, cx, cy + u)
        assertEquals(still, snow.flakes.map { it.x to it.y })
    }

    @Test
    fun theFrostCoversTheEdgesAndLeavesTheMiddleClear() {
        val w = 1080f
        val h = 2400f
        val unit = 2.625f
        val depth = Winter.frostDepth(w, h, unit, isCar = false)
        assertEquals(Winter.PHONE_FROST_DP * unit, depth, 0.01f)
        // En el coche llega menos; y nunca más del 16 % del lado corto.
        assertEquals(Winter.CAR_FROST_DP, Winter.frostDepth(800f, 480f, 1f, isCar = true), 0.01f)
        assertEquals(0.16f * 300f, Winter.frostDepth(300f, 600f, 2f, isCar = false), 0.01f)

        // Pegado al borde, todo; en el centro, nada; en la esquina llega más lejos que en el medio de un lado.
        assertEquals(1f, Winter.frostCover(0f, depth, 0.5f), 1e-6f)
        assertEquals(0f, Winter.frostCover(Winter.edgeDistance(w / 2, h / 2, w, h), depth, 1f), 1e-6f)
        val side = Winter.edgeDistance(depth * 0.8f, h / 2, w, h)
        val corner = Winter.edgeDistance(depth * 0.8f, depth * 0.8f, w, h)
        assertTrue(corner < side)
        assertTrue(Winter.frostCover(corner, depth, 0.5f) > Winter.frostCover(side, depth, 0.5f))

        // Los cristales: muchos, y todos cerca de los bordes.
        var count = 0
        var deepest = 0f
        Winter.frostCrystals(w, h, depth, unit, Winter.Noise(1712), { x0, y0, x1, y1, level, alpha ->
            count++
            assertTrue(level in 0..2)
            assertTrue(alpha > 0f && alpha <= 1f)
            deepest = max(deepest, min(min(x0, w - x0), min(y0, h - y0)))
            deepest = max(deepest, min(min(x1, w - x1), min(y1, h - y1)))
        })
        assertTrue("$count trazos", count > 2000)
        assertTrue("llegan a ${deepest / depth} veces el fondo", deepest < depth * 2.2f)
    }

    @Test
    fun thePaintedFrostIsWhiteAtTheEdgesAndClearInTheMiddle() {
        val frost = WinterView.paintFrost(540, 1200, 1.3125f, isCar = false)

        // El velo es pequeño (se estira al pintarlo): 180 celdas por el lado corto.
        val haze = frost.haze
        assertEquals(180, haze.width)
        assertEquals(400, haze.height)
        assertEquals(0, Color.alpha(haze.getPixel(90, 200)))
        val corner = haze.getPixel(0, 0)
        assertTrue(Color.alpha(corner) > 60)
        assertTrue(Color.blue(corner) >= Color.red(corner))

        // Los cristales, a tamaño real: en la franja de arriba muchos, en el centro ninguno.
        val crystals = frost.crystals
        assertEquals(540, crystals.width)
        assertEquals(1200, crystals.height)
        var band = 0
        for (y in 0 until 30) for (x in 0 until 540) if (Color.alpha(crystals.getPixel(x, y)) > 0) band++
        assertTrue("$band px en la franja de arriba", band > 1500)
        for (y in 400 until 800 step 4) for (x in 170 until 370 step 4) assertEquals(0, Color.alpha(crystals.getPixel(x, y)))
    }
}
