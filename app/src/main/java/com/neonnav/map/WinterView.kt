package com.neonnav.map

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * La Navidad de Ajustes encima del mapa: copos que caen ([snow]) y se mueven con el mapa ([moveWithMap]),
 * y escarcha con cristales de hielo en los bordes ([frost]), como un cristal helado, que se queda quieta en
 * la pantalla; cada cosa se pone y se quita por separado. Va
 * justo encima del dibujo del mapa y debajo de la N, del punto del destino y de los botones (la pone
 * MapController). No se puede tocar: los toques pasan al mapa. Mientras conduces no nieva (ver
 * [Winter.SnowGate]); la escarcha se queda.
 *
 * Para gastar poca batería: la escarcha se pinta una vez (en otro hilo) y luego solo se copia; los
 * copos se mueven a 30 fotogramas por segundo (20 en el coche o con el ahorro de batería) y solo
 * mientras se ven; sin copos no se repinta nada. Con las animaciones del sistema quitadas no nieva.
 */
@SuppressLint("ViewConstructor")
class WinterView(context: Context, private val isCar: Boolean) : View(context) {
    private val unit = resources.displayMetrics.density
    private val snowfall = Winter.Snowfall()
    private val gate = if (isCar) Winter.SnowGate.car() else Winter.SnowGate.phone()
    private val power = context.getSystemService(PowerManager::class.java)

    private var frostImage: FrostImage? = null
    private var frostSize = 0L
    private var frostWanted = 0L
    private var frostAlpha = 0f
    private var snowAlpha = 0f

    private val hazePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val crystalPaint = Paint().apply { color = CRYSTAL_COLOR }
    private val flakePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    // La parte de la vista donde van (ver [area]), en px.
    private val bounds = Rect()
    private var softFlake: Bitmap? = null
    private var crystalFlake: Bitmap? = null

    private var looping = false
    private var lastFrame = 0L
    private var shown = false
    private var powerSave = false
    private var powerCheckedAt = Long.MIN_VALUE
    private val frameRunnable = Runnable { frame() }

    /** Los copos (Ajustes): al ponerlos o quitarlos, empieza o deja de nevar poco a poco. */
    var snow = false
        set(value) {
            if (field == value) return
            field = value
            kick()
        }

    /** La escarcha de los bordes (Ajustes): al ponerla o quitarla, aparece o se va poco a poco. */
    var frost = false
        set(value) {
            if (field == value) return
            field = value
            if (value) makeFrost()
            kick()
        }

    /**
     * Dónde van la nieve y la escarcha, en px de la vista; null = en toda. En el coche, con la pantalla
     * dividida, lo de la derecha del mapa queda bajo la tarjeta de al lado y no se ve: ahí acaba la
     * escarcha del borde derecho (la pone CarMapRenderer, como las barras de GTA V).
     */
    var area: RectF? = null
        set(value) {
            if (field == value) return
            field = value?.let { RectF(it) }
            updateBounds()
        }

    /** Si ahora mismo nieva (copos puestos, sin ir en coche y con las animaciones del sistema). */
    val snowing: Boolean get() = snow && gate.snowing && ValueAnimator.areAnimatorsEnabled()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    // La cruz que MapController sigue para mover los copos con el mapa (ver followPoints).
    private val cross = FloatArray(3)

    /**
     * Si los copos tienen que seguir al mapa ahora (se ven, o empiezan a verse): entonces, el centro de donde
     * nieva y el tamaño de la cruz que MapController sigue por el mapa (x, y, lado; px de la vista). Si no, null.
     */
    fun followPoints(): FloatArray? {
        if (bounds.isEmpty || !isAttachedToWindow || !(snowAlpha > 0f || snowing)) return null
        cross[0] = bounds.exactCenterX()
        cross[1] = bounds.exactCenterY()
        cross[2] = min(bounds.width(), bounds.height()) / 4f
        return cross
    }

    /**
     * El mapa se ha movido (lo dice MapController): lo que había en ([cx], [cy]) está ahora en ([x0], [y0]), y
     * lo que había [u] px a la derecha y [u] px más abajo, en ([x1], [y1]) y ([x2], [y2]); px de la vista. Los
     * copos se mueven con él, al momento (no esperan al siguiente fotograma de la nieve).
     */
    fun moveWithMap(cx: Float, cy: Float, u: Float, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float) {
        val ox = bounds.left.toFloat()
        val oy = bounds.top.toFloat()
        snowfall.moveWithGround(cx - ox, cy - oy, u, x0 - ox, y0 - oy, x1 - ox, y1 - oy, x2 - ox, y2 - oy)
        if (snowAlpha > 0f) invalidate()
    }

    /** La velocidad de ahora (m/s): yendo en coche deja de nevar. */
    fun onSpeed(speed: Double) {
        val was = gate.snowing
        if (gate.update(speed, SystemClock.uptimeMillis()) != was) kick()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateBounds()
    }

    /** Coloca la nieve y la escarcha en la vista entera o en [area]. */
    private fun updateBounds() {
        val a = area
        if (a == null) {
            bounds.set(0, 0, width, height)
        } else {
            bounds.set(
                max(0, a.left.roundToInt()), max(0, a.top.roundToInt()),
                min(width, a.right.roundToInt()), min(height, a.bottom.roundToInt()),
            )
        }
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            bounds.setEmpty()
        } else {
            snowfall.resize(bounds.width().toFloat(), bounds.height().toFloat(), unit)
        }
        if (sizeKey(bounds.width(), bounds.height()) != frostSize) {
            // La de antes no vale para este tamaño (al girar el móvil): se hace otra y aparece poco a poco.
            frostImage = null
            frostSize = 0L
            frostAlpha = 0f
        }
        if (frost) makeFrost()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (frost) makeFrost()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(frameRunnable)
        looping = false
        // Fuera de la pantalla no hace falta: se suelta la memoria (y lo que se esté pintando se tira).
        frostImage = null
        frostSize = 0L
        frostWanted = 0L
        frostAlpha = 0f
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        shown = isVisible
        if (isVisible) kick()
    }

    /** Pinta la escarcha para el tamaño de ahora, en otro hilo, si no está ya hecha o haciéndose. */
    private fun makeFrost() {
        val w = bounds.width()
        val h = bounds.height()
        if (w <= 0 || h <= 0 || !isAttachedToWindow) return
        val key = sizeKey(w, h)
        if (key == frostSize || key == frostWanted) return
        frostWanted = key
        val unit = unit
        val car = isCar
        worker.execute {
            val image = try {
                paintFrost(w, h, unit, car)
            } catch (e: Throwable) {
                Log.w(TAG, "No se pudo pintar la escarcha", e)
                null
            }
            post {
                if (frostWanted != key) return@post
                frostWanted = 0L
                if (image == null) return@post
                frostImage = image
                frostSize = key
                kick()
            }
        }
    }

    /** Arranca los fotogramas si hay algo que mover y se ve. */
    private fun kick() {
        if (looping || !shown || !isAttachedToWindow) return
        looping = true
        lastFrame = SystemClock.uptimeMillis()
        postOnAnimation(frameRunnable)
    }

    private fun frame() {
        looping = false
        if (!isAttachedToWindow) return
        val now = SystemClock.uptimeMillis()
        val dt = (now - lastFrame).coerceIn(0L, 100L) / 1000f
        lastFrame = now
        val frostTarget = if (frost && frostImage != null) 1f else 0f
        frostAlpha = approach(frostAlpha, frostTarget, dt / FROST_FADE_S)
        val snowTarget = if (snowing) 1f else 0f
        snowAlpha = approach(snowAlpha, snowTarget, dt / (if (snowTarget > snowAlpha) SNOW_IN_S else SNOW_OUT_S))
        if (snowAlpha > 0f) snowfall.step(dt)
        if (!frost && frostAlpha == 0f && frostImage != null) {
            // Quitada en Ajustes y ya desaparecida: se suelta la memoria (si se vuelve a poner, se pinta otra vez).
            frostImage = null
            frostSize = 0L
        }
        invalidate()
        val busy = frostAlpha != frostTarget || snowAlpha > 0f || snowTarget > 0f
        if (busy && shown) {
            looping = true
            postOnAnimationDelayed(frameRunnable, frameDelayMs(now))
        }
    }

    /**
     * Cuánto esperar al siguiente fotograma. Algo menos de 1/30 s (o 1/20 s): el fotograma sale con el
     * siguiente refresco de la pantalla tras la espera, y con 33 ms justos se pasaba al de después (20 por
     * segundo en vez de 30 a 60 Hz).
     */
    private fun frameDelayMs(now: Long): Long {
        if (now - powerCheckedAt > 3_000) {
            powerCheckedAt = now
            powerSave = power?.isPowerSaveMode == true
        }
        return if (isCar || powerSave) 45L else 28L
    }

    override fun onDraw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val f = frostImage
        if (f != null && frostAlpha > 0f) {
            hazePaint.alpha = (frostAlpha * 255).roundToInt()
            box.set(bounds)
            canvas.drawBitmap(f.haze, null, box, hazePaint)
            crystalPaint.alpha = (frostAlpha * CRYSTAL_ALPHA * 255).roundToInt()
            canvas.drawBitmap(f.crystals, bounds.left.toFloat(), bounds.top.toFloat(), crystalPaint)
        }
        if (snowAlpha > 0f) {
            canvas.save()
            canvas.clipRect(bounds)
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            drawSnow(canvas)
            canvas.restore()
        }
    }

    /** Los copos: primero los redondos y encima las estrellas (los más cercanos). */
    private fun drawSnow(canvas: Canvas) {
        val soft = softFlake ?: softFlakeSprite().also { softFlake = it }
        val star = crystalFlake ?: crystalFlakeSprite().also { crystalFlake = it }
        val t = snowfall.time
        for (pass in 0..1) {
            for (fl in snowfall.flakes) {
                if (fl.crystal != (pass == 1)) continue
                val x = fl.drawX(t)
                val y = fl.y
                flakePaint.alpha = (fl.alpha * fl.appear * snowAlpha * 255).roundToInt()
                if (fl.crystal) {
                    val r = fl.radius
                    box.set(x - r, y - r, x + r, y + r)
                    canvas.save()
                    canvas.rotate(fl.angle, x, y)
                    canvas.drawBitmap(star, null, box, flakePaint)
                    canvas.restore()
                } else {
                    // El borde del copo se difumina: el dibujo es algo más grande que el copo.
                    val r = fl.radius * 1.7f
                    box.set(x - r, y - r, x + r, y + r)
                    canvas.drawBitmap(soft, null, box, flakePaint)
                }
            }
        }
    }

    /** La escarcha ya pintada: [haze], el velo (pequeño: se estira a toda la vista) y [crystals], la máscara de los cristales. */
    class FrostImage(val haze: Bitmap, val crystals: Bitmap)

    /** Va guardando líneas (x0, y0, x1, y1) para pintarlas todas de una vez. */
    private class Lines {
        var data = FloatArray(256)
        var size = 0

        fun add(x0: Float, y0: Float, x1: Float, y1: Float) {
            if (size + 4 > data.size) data = data.copyOf(data.size * 2)
            data[size++] = x0
            data[size++] = y0
            data[size++] = x1
            data[size++] = y1
        }
    }

    companion object {
        private const val TAG = "WinterView"

        /** Lo que tarda en aparecer o irse la escarcha, y en empezar o dejar de nevar. */
        private const val FROST_FADE_S = 0.8f
        private const val SNOW_IN_S = 1.5f
        private const val SNOW_OUT_S = 0.6f

        /** Celdas del velo por el lado corto (se estira con suavizado: es difuso). */
        private const val HAZE_CELLS = 180f

        /** Lo más opaco del velo blanco (pegado al borde) y del tinte azul frío que llega más adentro. */
        private const val HAZE_ALPHA = 0.38f
        private const val CHILL_ALPHA = 0.07f
        private val FAINT = intArrayOf(0xB0, 0xE2, 0xFF)
        private val DENSE = intArrayOf(0xF4, 0xFB, 0xFF)
        private val CHILL = intArrayOf(0x8F, 0xD3, 0xFF)

        private val CRYSTAL_COLOR = Color.rgb(0xEA, 0xF8, 0xFF)
        private const val CRYSTAL_ALPHA = 0.65f

        /** Grosor de tallos, ramas y ramitas, en dp. */
        private val STROKE_DP = floatArrayOf(0.9f, 0.6f, 0.5f)
        private const val ALPHA_STEPS = 8
        private const val NOISE_SEED = 1712

        /** Un solo hilo, con poca prioridad, para pintar la escarcha sin parar la pantalla. */
        private val worker: ExecutorService by lazy {
            Executors.newSingleThreadExecutor { r ->
                Thread(r, "NeonNavEscarcha").apply {
                    isDaemon = true
                    priority = Thread.MIN_PRIORITY
                }
            }
        }

        private fun sizeKey(w: Int, h: Int): Long = (w.toLong() shl 32) or h.toLong()

        private fun approach(value: Float, target: Float, step: Float): Float =
            if (value < target) min(target, value + step) else max(target, value - step)

        /**
         * La escarcha de una vista de [width] x [height] px ([unit] px por dp): el velo blanco azulado,
         * más denso en los bordes y las esquinas y con el borde irregular, y los cristales de hielo.
         * Tarda un poco (decenas de milisegundos): mejor fuera del hilo principal.
         */
        fun paintFrost(width: Int, height: Int, unit: Float, isCar: Boolean): FrostImage {
            val w = width.toFloat()
            val h = height.toFloat()
            val depth = Winter.frostDepth(w, h, unit, isCar)
            val noise = Winter.Noise(NOISE_SEED)
            val short = min(w, h)

            val cell = max(1f, short / HAZE_CELLS)
            val hw = ceil(w / cell).toInt().coerceAtLeast(1)
            val hh = ceil(h / cell).toInt().coerceAtLeast(1)
            val pixels = IntArray(hw * hh)
            for (j in 0 until hh) {
                val y = (j + 0.5f) * h / hh
                for (i in 0 until hw) {
                    val x = (i + 0.5f) * w / hw
                    val d = Winter.edgeDistance(x, y, w, h)
                    if (d > depth * 3f) continue
                    val n = Winter.frostNoise(noise, x, y, short)
                    val cover = Winter.frostCover(d, depth, n)
                    // Grano fino: la escarcha no es lisa.
                    val grain = Winter.lerp(0.7f, 1f, noise.value(x / short * 30f, y / short * 30f))
                    val frost = cover.pow(1.5f) * HAZE_ALPHA * grain
                    val chill = (1f - Winter.smoothstep(0f, depth * 2.4f, d)) * CHILL_ALPHA
                    pixels[j * hw + i] = over(cover, frost, chill)
                }
            }
            val haze = Bitmap.createBitmap(pixels, hw, hh, Bitmap.Config.ARGB_8888)

            // Los cristales, a tamaño real (con su color al pintarlos: aquí solo cuánto tapan).
            val crystals = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
            val groups = HashMap<Int, Lines>()
            Winter.frostCrystals(w, h, depth, unit, noise, { x0, y0, x1, y1, level, alpha ->
                val q = (alpha.coerceIn(0f, 1f) * (ALPHA_STEPS - 1)).roundToInt()
                groups.getOrPut(level * ALPHA_STEPS + q) { Lines() }.add(x0, y0, x1, y1)
            })
            val canvas = Canvas(crystals)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            for ((key, lines) in groups) {
                paint.strokeWidth = STROKE_DP[key / ALPHA_STEPS] * unit
                paint.alpha = ((key % ALPHA_STEPS) * 255f / (ALPHA_STEPS - 1)).roundToInt()
                canvas.drawLines(lines.data, 0, lines.size, paint)
            }
            return FrostImage(haze, crystals)
        }

        /** El velo en un punto: blanco [frost] (más azulado donde cubre poco, según [cover]) sobre el tinte frío [chill]. */
        private fun over(cover: Float, frost: Float, chill: Float): Int {
            val a = frost + chill * (1f - frost)
            if (a < 0.004f) return 0
            fun channel(i: Int): Int {
                val top = Winter.lerp(FAINT[i].toFloat(), DENSE[i].toFloat(), cover)
                return ((top * frost + CHILL[i] * chill * (1f - frost)) / a).roundToInt().coerceIn(0, 255)
            }
            return Color.argb((a * 255).roundToInt().coerceIn(0, 255), channel(0), channel(1), channel(2))
        }

        /** Un copo redondo de borde difuso. */
        private fun softFlakeSprite(): Bitmap {
            val size = 32
            val c = size / 2f
            return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        c, c, c,
                        intArrayOf(Color.WHITE, Color.argb(0xCC, 255, 255, 255), Color.argb(0x40, 0xE6, 0xF5, 0xFF), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.35f, 0.65f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                }
                Canvas(bmp).drawCircle(c, c, c, paint)
            }
        }

        /** Un copo con forma de estrella de seis puntas, cada una con dos pares de ramitas. */
        private fun crystalFlakeSprite(): Bitmap {
            val size = 64
            val c = size / 2f
            val arm = size * 0.44f
            return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
                val canvas = Canvas(bmp)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = size * 0.06f
                }
                for (k in 0 until 6) {
                    val a = k * PI / 3
                    canvas.drawLine(c, c, c + (cos(a) * arm).toFloat(), c + (sin(a) * arm).toFloat(), paint)
                    for ((at, len) in listOf(0.5 to 0.3, 0.75 to 0.2)) {
                        val bx = c + cos(a) * arm * at
                        val by = c + sin(a) * arm * at
                        for (s in intArrayOf(-1, 1)) {
                            val ba = a + s * PI / 3
                            canvas.drawLine(
                                bx.toFloat(), by.toFloat(),
                                (bx + cos(ba) * arm * len).toFloat(), (by + sin(ba) * arm * len).toFloat(),
                                paint,
                            )
                        }
                    }
                }
                paint.style = Paint.Style.FILL
                canvas.drawCircle(c, c, size * 0.07f, paint)
            }
        }
    }
}
