package com.neonnav.car

import android.app.Presentation
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.core.view.isVisible
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.neonnav.map.HealthBars
import com.neonnav.map.HealthBarsView
import com.neonnav.map.MapController
import com.neonnav.map.RouteOverlays
import com.neonnav.nav.AppSettings
import com.neonnav.nav.NavEngine
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Dibuja el mapa en la pantalla del coche. Android Auto nos da una "Surface"; creamos sobre ella
 * una pantalla virtual y mostramos ahí un MapView normal de MapLibre con el mismo estilo que el móvil.
 */
class CarMapRenderer(private val carContext: CarContext, lifecycle: Lifecycle) : DefaultLifecycleObserver {

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var mapView: MapView? = null
    private var controller: MapController? = null
    private var bars: HealthBarsView? = null

    /** Las barras de vida, blindaje y estamina bajo el mapa: con GTA V, si no se han quitado en Ajustes. */
    private var barsWanted = false

    // Hasta dónde se ve el mapa por la derecha (HealthBars.mapRight; 0 = aún no se sabe).
    private var mapRight = 0f
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var surfaceDpi = 160
    private var visibleArea: Rect? = null
    private var stableArea: Rect? = null

    private val surfaceCallback = object : SurfaceCallback {
        override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) = createMap(surfaceContainer)

        override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) = destroyMap()

        override fun onVisibleAreaChanged(visibleArea: Rect) {
            this@CarMapRenderer.visibleArea = Rect(visibleArea)
            Log.i(TAG, "Zona visible $visibleArea en ${surfaceWidth}x$surfaceHeight")
            applyPadding()
        }

        override fun onStableAreaChanged(stableArea: Rect) {
            this@CarMapRenderer.stableArea = Rect(stableArea)
            Log.i(TAG, "Zona estable $stableArea en ${surfaceWidth}x$surfaceHeight")
        }

        override fun onScroll(distanceX: Float, distanceY: Float) {
            controller?.scrollBy(distanceX, distanceY)
        }

        override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
            controller?.scaleBy(focusX, focusY, scaleFactor)
        }
    }

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(surfaceCallback)
        owner.lifecycleScope.launch {
            launch { NavEngine.state.collect { controller?.render(it) } }
            launch { NavEngine.location.filterNotNull().collect { controller?.onLocation(it) } }
            launch { NavEngine.radarList.collect { controller?.showRadars() } }
            launch { NavEngine.themeId.collect { controller?.applyTheme(NavEngine.currentTheme()) } }
            launch { NavEngine.missions.missions.collect { controller?.setMissions(it) } }
            launch { NavEngine.places.favoritesFlow.collect { controller?.setSideMissions(it) } }
            // La casa y los otros vehículos aparcados (el coche no: vas en él).
            launch {
                combine(NavEngine.places.home, NavEngine.parkedVehicles) { home, parked -> home to parked }
                    .collect { (home, parked) -> controller?.setSavedSpots(home, parked) }
            }
            launch { AppSettings.northBadge.on.collect { controller?.setNorthEnabled(it) } }
            // La nieve y la escarcha de Navidad, también mientras conduces.
            launch { AppSettings.christmasSnow.on.collect { controller?.setSnow(it) } }
            launch { AppSettings.christmasFrost.on.collect { controller?.setFrost(it) } }
            launch {
                combine(AppSettings.healthBars.on, NavEngine.themeId) { on, theme -> HealthBars.shownWith(theme, on) }
                    .collect { wanted ->
                        barsWanted = wanted
                        applyPadding()
                    }
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        runCatching { carContext.getCarService(AppManager::class.java).setSurfaceCallback(null) }
        destroyMap()
    }

    fun recenter() {
        controller?.recenter()
    }

    fun zoomBy(delta: Double) {
        controller?.zoomBy(delta)
    }

    private fun createMap(container: SurfaceContainer) {
        destroyMap()
        val surface = container.surface ?: return
        if (container.width <= 0 || container.height <= 0) return
        try {
            val displayManager = carContext.getSystemService(DisplayManager::class.java)
            val display = displayManager.createVirtualDisplay(
                "NeonNavCarMap",
                container.width,
                container.height,
                container.dpi,
                surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            ) ?: return
            virtualDisplay = display
            surfaceWidth = container.width
            surfaceHeight = container.height
            surfaceDpi = container.dpi
            Log.i(TAG, "Superficie ${container.width}x${container.height} a ${container.dpi} dpi")

            MapLibre.getInstance(carContext)
            val pres = Presentation(carContext, display.display)
            val options = MapLibreMapOptions.createFromAttributes(pres.context)
                .textureMode(true)
                .compassEnabled(false)
                .logoEnabled(false)
                .attributionEnabled(false)
            val mv = MapView(pres.context, options)
            com.neonnav.map.FrameStats.attach(carContext, mv, "coche")
            // Encima del mapa, las barras de GTA V (solo se ven con ese estilo).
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
            applyPadding()

            mv.getMapAsync { map ->
                if (mapView !== mv) return@getMapAsync
                val c = MapController(pres.context, map, mv, isCar = true)
                controller = c
                c.setMissions(NavEngine.missions.all())
                c.setSavedSpots(NavEngine.places.home.value, NavEngine.parkedNow())
                c.setSideMissions(NavEngine.places.favoritesFlow.value)
                c.setNorthEnabled(AppSettings.northBadge.value)
                AppSettings.refreshSeason()
                c.setSnow(AppSettings.christmasSnow.value)
                c.setFrost(AppSettings.christmasFrost.value)
                c.applyTheme(NavEngine.currentTheme())
                c.render(NavEngine.state.value)
                NavEngine.location.value?.let { c.onLocation(it) }
                applyPadding()
            }
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo crear el mapa del coche", e)
            destroyMap()
        }
    }

    private fun destroyMap() {
        // Primero el controlador (para su animación) y después el mapa.
        controller?.destroy()
        controller = null
        mapView?.let { mv ->
            runCatching {
                mv.onPause()
                mv.onStop()
                mv.onDestroy()
            }
        }
        mapView = null
        bars = null
        mapRight = 0f
        presentation?.let { runCatching { it.dismiss() } }
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
    }

    /**
     * La parte del mapa que no tapan las tarjetas de Android Auto ni, con GTA V, sus barras; por
     * dónde van la N y el punto del destino, y dónde van las barras.
     */
    private fun applyPadding() {
        val area = visibleArea
        if (area == null || surfaceWidth == 0 || area.isEmpty) {
            bars?.isVisible = false
            return
        }
        val px = surfaceDpi / 160f
        mapRight = HealthBars.mapRight(
            mapRight, surfaceWidth.toFloat(), area.right.toFloat(),
            buttons = HealthBars.CAR_BUTTONS_DP * px, extra = RouteOverlays.CAR_EDGE_EXTRA_DP * px,
        )
        val layout = carLayout(surfaceWidth, surfaceHeight, area, surfaceDpi, barsWanted, mapRight)
        bars?.let { v ->
            v.band = layout.band?.let { RectF(it.left, it.top, it.right, it.bottom) }
            v.isVisible = layout.band != null
        }
        val c = controller ?: return
        c.setViewportPadding(
            area.left.coerceAtLeast(0),
            area.top.coerceAtLeast(0),
            (surfaceWidth - area.right).coerceAtLeast(0),
            layout.bottomCover,
        )
        c.setEdgeAreas(layout.frames.map { RectF(it.left, it.top, it.right, it.bottom) })
        // La nieve y la escarcha, en lo que se ve del mapa (con la pantalla dividida, hasta la tarjeta de al lado).
        c.setWinterArea(RectF(0f, 0f, mapRight, surfaceHeight.toFloat()))
    }

    companion object {
        /** Cómo queda la pantalla del coche (ver [carLayout]). */
        data class Layout(val frames: List<RouteOverlays.Frame>, val band: RouteOverlays.Frame?, val bottomCover: Int)

        /**
         * Cómo queda la pantalla del coche:
         * - [Layout.frames]: por dónde van la N y el punto del destino, el borde de lo que se ve de la
         *   pantalla salvo donde hay tarjetas de Android Auto (ver RouteOverlays.carEdgeFrames);
         * - [Layout.band]: con [bars], la franja de las barras de GTA V por todo el borde de abajo, hasta
         *   [mapRight] (HealthBars.mapRight), bajo las tarjetas y los botones de Android Auto (la N y el
         *   punto quedan encima); null sin barras;
         * - [Layout.bottomCover]: lo que no se ve del mapa por abajo (lo de debajo de la zona visible y las barras).
         */
        fun carLayout(width: Int, height: Int, visible: Rect, dpi: Int, bars: Boolean, mapRight: Float = width.toFloat()): Layout {
            val px = dpi / 160f
            val frames = RouteOverlays.carEdgeFrames(
                width.toFloat(), height.toFloat(),
                visible.left.toFloat(), visible.top.toFloat(), visible.right.toFloat(), visible.bottom.toFloat(),
                snap = RouteOverlays.CAR_EDGE_SNAP_DP * px,
                extra = RouteOverlays.CAR_EDGE_EXTRA_DP * px,
                tripCard = RouteOverlays.CAR_TRIP_CARD_DP * px,
            )
            val below = (height - visible.bottom).coerceAtLeast(0)
            val band = (if (bars) HealthBars.carBand(frames, HealthBars.BAND_DP * px, mapRight) else null)
                ?: return Layout(frames, null, below)
            return Layout(HealthBars.above(frames, band), band, max(below, (height - band.top).roundToInt()))
        }

        private const val TAG = "CarMapRenderer"
    }
}
