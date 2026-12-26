package com.neonnav.debug

import android.app.Presentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.neonnav.car.CarMapRenderer
import com.neonnav.map.HealthBars
import com.neonnav.map.HealthBarsView
import com.neonnav.map.MapController
import com.neonnav.nav.AppSettings
import com.neonnav.nav.NavEngine
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import java.io.File

/**
 * Pantalla de coche simulada (solo versión de pruebas). Dibuja el mapa igual que CarMapRenderer
 * (pantalla virtual + Presentation + MapView con isCar = true) en una superficie sin Android
 * Auto, y cada segundo y medio guarda lo que se ve en files/carsim.png, con las tarjetas de
 * Android Auto pintadas encima en gris para ver qué tapan.
 *
 * Extras (todo en píxeles de la superficie): w, h, dpi, visible="l,t,r,b",
 * cards="l,t,r,b;l,t,r,b" y screen=ancho que se ve (lo de la derecha queda bajo otra ventana).
 * Por defecto, la pantalla dividida de la Desktop Head Unit a 720p.
 */
class CarSurfaceSimActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var mapView: MapView? = null
    private var controller: MapController? = null
    private var bars: HealthBarsView? = null
    private var barsWanted = false
    private var latest: Image? = null
    private var edgeAreas: List<RectF> = emptyList()
    private var w = 1190
    private var h = 700
    private var dpi = 160
    private var screen = 770
    // Zona visible que dio Android Auto en la pantalla dividida (deducida de una captura real:
    // la flecha en x=391 y el punto antiguo pegado a su borde izquierdo, en x=343+17).
    private var visible = Rect(343, 230, 439, 700)
    private var cards = listOf(Rect(13, 18, 330, 202), Rect(13, 597, 330, 682))

    private val snapshot = object : Runnable {
        override fun run() {
            save()
            handler.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        w = intent.getIntExtra("w", w)
        h = intent.getIntExtra("h", h)
        screen = intent.getIntExtra("screen", screen)
        dpi = intent.getIntExtra("dpi", dpi)
        intent.getStringExtra("visible")?.let { rect(it) }?.let { visible = it }
        intent.getStringExtra("cards")?.let { s -> cards = s.split(";").mapNotNull { rect(it) } }
        setContentView(TextView(this).apply { text = "Coche simulado ${w}x$h, zona visible $visible" })

        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd ->
            rd.acquireLatestImage()?.let { img ->
                latest?.close()
                latest = img
            }
        }, handler)
        reader = r
        val vd = getSystemService(DisplayManager::class.java)
            .createVirtualDisplay("NeonNavCarSim", w, h, dpi, r.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
        display = vd
        MapLibre.getInstance(this)
        val pres = Presentation(this, vd.display)
        val options = MapLibreMapOptions.createFromAttributes(pres.context)
            .textureMode(true).compassEnabled(false).logoEnabled(false).attributionEnabled(false)
        val mv = MapView(pres.context, options)
        // Como en el coche: los fotogramas por segundo, en logcat (NeonNavFps, "coche").
        com.neonnav.map.FrameStats.attach(this, mv, "coche")
        val hb = HealthBarsView(pres.context).apply { isVisible = false }
        val root = FrameLayout(pres.context).apply {
            addView(mv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(hb, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        pres.setContentView(root)
        mv.onCreate(null)
        mv.onStart()
        mv.onResume()
        pres.show()
        presentation = pres
        mapView = mv
        bars = hb
        applyLayout()
        mv.getMapAsync { map ->
            val c = MapController(pres.context, map, mv, isCar = true)
            controller = c
            c.setMissions(NavEngine.missions.all())
            c.setSavedSpots(NavEngine.places.home.value, NavEngine.parkedNow())
            c.setNorthEnabled(AppSettings.northBadge.value)
            c.setSnow(AppSettings.christmasSnow.value)
            c.setFrost(AppSettings.christmasFrost.value)
            c.applyTheme(NavEngine.currentTheme())
            c.render(NavEngine.state.value)
            NavEngine.location.value?.let { c.onLocation(it) }
            applyLayout()
        }
        lifecycleScope.launch { NavEngine.state.collect { controller?.render(it) } }
        lifecycleScope.launch { NavEngine.location.filterNotNull().collect { controller?.onLocation(it) } }
        lifecycleScope.launch { NavEngine.radarList.collect { controller?.showRadars() } }
        lifecycleScope.launch { NavEngine.parkedVehicles.collect { controller?.setSavedSpots(NavEngine.places.home.value, it) } }
        lifecycleScope.launch { NavEngine.themeId.collect { controller?.applyTheme(NavEngine.currentTheme()) } }
        lifecycleScope.launch { AppSettings.northBadge.on.collect { controller?.setNorthEnabled(it) } }
        lifecycleScope.launch { AppSettings.christmasSnow.on.collect { controller?.setSnow(it) } }
        lifecycleScope.launch { AppSettings.christmasFrost.on.collect { controller?.setFrost(it) } }
        lifecycleScope.launch {
            combine(AppSettings.healthBars.on, NavEngine.themeId) { on, theme -> HealthBars.shownWith(theme, on) }
                .collect { wanted ->
                    barsWanted = wanted
                    applyLayout()
                }
        }
        handler.postDelayed(snapshot, 1500)
    }

    /** Igual que CarMapRenderer.applyPadding. */
    private fun applyLayout() {
        val layout = CarMapRenderer.carLayout(w, h, visible, dpi, barsWanted, screen.toFloat())
        bars?.let { v ->
            v.band = layout.band?.let { RectF(it.left, it.top, it.right, it.bottom) }
            v.isVisible = layout.band != null
        }
        edgeAreas = layout.frames.map { RectF(it.left, it.top, it.right, it.bottom) }
        val c = controller ?: return
        c.setViewportPadding(visible.left, visible.top, w - visible.right, layout.bottomCover)
        c.setEdgeAreas(edgeAreas)
        c.setWinterArea(RectF(0f, 0f, screen.toFloat(), h.toFloat()))
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        controller?.destroy()
        controller = null
        mapView?.let { runCatching { it.onPause(); it.onStop(); it.onDestroy() } }
        presentation?.let { runCatching { it.dismiss() } }
        display?.release()
        latest?.close()
        reader?.close()
        super.onDestroy()
    }

    private fun rect(s: String): Rect? {
        val n = s.split(",").mapNotNull { it.trim().toIntOrNull() }
        return if (n.size == 4) Rect(n[0], n[1], n[2], n[3]) else null
    }

    /** Lo que se ve en el coche: el mapa, con las tarjetas y la otra ventana encima. */
    private fun save() {
        val img = latest ?: return
        val plane = img.planes[0]
        val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        padded.copyPixelsFromBuffer(plane.buffer)
        val out = Bitmap.createBitmap(padded, 0, 0, w, h).copy(Bitmap.Config.ARGB_8888, true)
        padded.recycle()
        val canvas = Canvas(out)
        val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 32, 33, 36) }
        for (c in cards) canvas.drawRoundRect(RectF(c), 16f, 16f, card)
        if (screen < w) canvas.drawRect(screen.toFloat(), 0f, w.toFloat(), h.toFloat(), Paint().apply { color = Color.BLACK })
        val area = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = Color.argb(160, 0, 200, 255)
        }
        canvas.drawRect(RectF(visible), area)
        val edge = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = Color.argb(200, 255, 140, 0)
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f, 5f), 0f)
        }
        for (a in edgeAreas) canvas.drawRect(a, edge)
        // Se escribe aparte y se renombra, para no leer nunca una imagen a medias.
        val dir = getExternalFilesDir(null)
        val tmp = File(dir, "carsim.tmp")
        tmp.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        tmp.renameTo(File(dir, "carsim.png"))
        out.recycle()
    }
}
