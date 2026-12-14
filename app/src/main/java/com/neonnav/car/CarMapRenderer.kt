package com.neonnav.car

import android.app.Presentation
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.neonnav.map.MapController
import com.neonnav.map.RouteOverlays
import com.neonnav.nav.NavEngine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView

/**
 * Dibuja el mapa en la pantalla del coche. Android Auto nos da una "Surface"; creamos sobre ella
 * una pantalla virtual y mostramos ahí un MapView normal de MapLibre con el mismo estilo que el móvil.
 */
class CarMapRenderer(private val carContext: CarContext, lifecycle: Lifecycle) : DefaultLifecycleObserver {

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var mapView: MapView? = null
    private var controller: MapController? = null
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
            launch { NavEngine.themeId.collect { controller?.applyTheme(NavEngine.currentTheme()) } }
            launch { NavEngine.missions.missions.collect { controller?.setMissions(it) } }
            launch { NavEngine.places.favoritesFlow.collect { controller?.setSideMissions(it) } }
            // En el coche solo la casa: el coche aparcado no se pinta mientras vas en él.
            launch { NavEngine.places.home.collect { controller?.setSavedSpots(it, null) } }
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

            val pres = Presentation(carContext, display.display)
            val options = MapLibreMapOptions.createFromAttributes(pres.context)
                .textureMode(true)
                .compassEnabled(false)
                .logoEnabled(false)
                .attributionEnabled(false)
            val mv = MapView(pres.context, options)
            com.neonnav.map.FrameStats.attach(carContext, mv, "coche")
            pres.setContentView(mv)
            mv.onCreate(null)
            mv.onStart()
            mv.onResume()
            pres.show()
            presentation = pres
            mapView = mv

            mv.getMapAsync { map ->
                if (mapView !== mv) return@getMapAsync
                val c = MapController(pres.context, map, mv, isCar = true)
                controller = c
                c.setMissions(NavEngine.missions.all())
                c.setSavedSpots(NavEngine.places.home.value, null)
                c.setSideMissions(NavEngine.places.favoritesFlow.value)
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
        presentation?.let { runCatching { it.dismiss() } }
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
    }

    /** La parte del mapa que no tapan las tarjetas de Android Auto. */
    private fun applyPadding() {
        val c = controller ?: return
        val area = visibleArea ?: return
        if (surfaceWidth == 0 || area.isEmpty) return
        c.setViewportPadding(
            area.left.coerceAtLeast(0),
            area.top.coerceAtLeast(0),
            (surfaceWidth - area.right).coerceAtLeast(0),
            (surfaceHeight - area.bottom).coerceAtLeast(0),
        )
        c.setEdgeAreas(edgeAreas(surfaceWidth, surfaceHeight, area, surfaceDpi))
    }

    companion object {
        /**
         * Por dónde va el punto del destino en el coche: el borde de lo que se ve de la pantalla,
         * salvo donde hay tarjetas de Android Auto (ver RouteOverlays.carEdgeFrames).
         */
        fun edgeAreas(width: Int, height: Int, visible: Rect, dpi: Int): List<RectF> {
            val px = dpi / 160f
            return RouteOverlays.carEdgeFrames(
                width.toFloat(), height.toFloat(),
                visible.left.toFloat(), visible.top.toFloat(), visible.right.toFloat(), visible.bottom.toFloat(),
                snap = RouteOverlays.CAR_EDGE_SNAP_DP * px,
                extra = RouteOverlays.CAR_EDGE_EXTRA_DP * px,
                tripCard = RouteOverlays.CAR_TRIP_CARD_DP * px,
            ).map { RectF(it.left, it.top, it.right, it.bottom) }
        }

        private const val TAG = "CarMapRenderer"
    }
}
