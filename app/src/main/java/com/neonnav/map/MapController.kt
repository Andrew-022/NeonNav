package com.neonnav.map

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.view.Choreographer
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import com.neonnav.geo.Geo
import com.neonnav.model.Bounds
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.Mission
import com.neonnav.model.ParkedCar
import com.neonnav.model.Route
import com.neonnav.nav.NavEngine
import com.neonnav.nav.PlacesStore
import com.neonnav.places.Area
import com.neonnav.places.Outline
import com.neonnav.places.Place
import com.neonnav.places.PlaceKind
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Pinta el estado de la navegación sobre un mapa MapLibre: estilo, ruta, destino, flecha del
 * jugador y cámara de seguimiento inclinada (como el minimapa del juego).
 * Se usa igual en el móvil y en la pantalla de Android Auto.
 */
class MapController(
    private val context: Context,
    private val map: MapLibreMap,
    private val view: View,
    private val isCar: Boolean,
) {
    private var style: Style? = null
    private var themeId: String? = null
    private var theme: MapTheme? = null
    private var state: NavEngine.State = NavEngine.State.Idle
    private var lastLocation: NavEngine.UserLocation? = null
    private var shownLat = Double.NaN
    private var shownLon = Double.NaN
    private var shownBearing = 0.0
    // Si la flecha va (o está yendo) a una posición pegada a la ruta.
    private var shownOnRoute = false

    // Lo último que se mandó a la capa de la flecha. Cada envío hace que MapLibre rehaga esa capa
    // y recoloque los nombres e iconos del mapa, así que solo se manda si algo ha cambiado (en
    // cada fotograma llegaba dos veces: de la animación y del movimiento de la cámara).
    private var sentLat = Double.NaN
    private var sentLon = Double.NaN
    private var sentBearing = Double.NaN
    private var animator: ValueAnimator? = null
    private var padding = IntArray(4)
    /** Lo que tapan los botones de la derecha: al encuadrar sitios o rutas, nada debe quedar debajo. */
    var fitInsetEnd = 0
    private var zoomOffset = 0.0
    private var smoothZoom = Double.NaN
    private var smoothZoomAt = 0L
    private var drawnRoute: Route? = null
    private var drawnSegment = -1
    private var fittedRoute: Route? = null
    private var missionList: List<Mission> = emptyList()
    private var savedHome: Destination? = null
    private var savedCar: ParkedCar? = null
    private var sideList: List<PlacesStore.Favorite> = emptyList()
    private val missionImages = mutableSetOf<String>()
    private var destroyed = false

    // Sitios: los resultados de una búsqueda por tipo (con su icono) y el de la ficha abierta.
    private var placeList: List<Place> = emptyList()
    private var selectedPlace: Place? = null

    // Ruta mientras se navega, que empieza en la flecha: un tramo cercano corto, que se repinta en
    // cada fotograma (con su degradado en los estilos con "route_fade"), y el resto, que empieza en
    // farStart. farCapsButt: las capas medio transparentes del resto acaban en recto, no redondas.
    private var farStart = Double.NaN
    private var nearHint = 0
    private var nearDrawn = false
    private var nearFrom = 0.0
    private var nearTo = 0.0
    private var lastStops: RouteOverlays.FadeStops? = null
    private var farCapsButt = false

    // Punto del destino pegado al borde cuando el destino no cabe en pantalla. Se pinta en
    // pantalla (una vista encima del mapa), por el borde de edgeAreas si se han dado o, si no,
    // de la zona que no tapan los paneles.
    private val edgeDot = EdgeDotView(context)
    private var edgeVisible = false
    private var edgeAreas: List<RectF>? = null

    // La N del norte, siempre en el mismo borde que el punto del destino, hacia donde queda el norte.
    private val northBadge = NorthBadgeView(context)
    private var northVisible = false
    private var northEnabled = true

    // La nieve de Navidad (Ajustes): copos y escarcha en los bordes, justo encima del dibujo del mapa.
    private val winter = WinterView(context, isCar)

    // El tramo cercano, el punto del borde y la N se recalculan como mucho una vez por fotograma.
    private var overlaysPending = false
    private val overlaysCallback = Choreographer.FrameCallback {
        overlaysPending = false
        if (!destroyed) {
            updateRouteNear()
            updateDestEdge()
            updateNorthEdge()
        }
    }

    var following = true
        private set
    var onFollowChanged: ((Boolean) -> Unit)? = null

    /** Al soltar el mapa tras moverlo con el dedo (para ofrecer "Buscar en esta zona"). */
    var onUserMoved: (() -> Unit)? = null
    private var movedByHand = false

    // La zona buscada (Telde, Vecindario…) y su contorno, si ya ha llegado.
    private var area: Area? = null
    private var areaOutline: Outline? = null

    init {
        // Para no gastar batería pintando más fotogramas de los que se ven (ver FollowPacing).
        (view as? MapView)?.setMaximumFps(FollowPacing.maxFps(isCar))
        map.uiSettings.isCompassEnabled = false
        map.uiSettings.isLogoEnabled = false
        map.uiSettings.isAttributionEnabled = !isCar
        map.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                setFollowing(false)
                movedByHand = true
            }
        }
        map.addOnCameraMoveListener {
            updatePlayer()
            requestOverlays()
            followSnow()
        }
        map.addOnCameraIdleListener {
            requestOverlays()
            followSnow()
            if (movedByHand) {
                movedByHand = false
                onUserMoved?.invoke()
            }
        }
        // La nieve, justo encima del dibujo del mapa (la vista donde MapLibre lo pinta): así quedan por
        // encima de ella los botones de MapLibre, la N y el punto del destino, que se ven siempre bien.
        (view as? ViewGroup)?.let { group ->
            val surface = (0 until group.childCount).firstOrNull { group.getChildAt(it).let { c -> c is SurfaceView || c is TextureView } }
            group.addView(
                winter,
                if (surface != null) surface + 1 else group.childCount,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        // La N, antes que el punto del destino: si coinciden (destino al norte), el punto queda encima.
        northBadge.visibility = View.INVISIBLE
        (view as? ViewGroup)?.addView(northBadge, FrameLayout.LayoutParams(northBadge.sizePx, northBadge.sizePx))
        edgeDot.visibility = View.INVISIBLE
        (view as? ViewGroup)?.addView(edgeDot, FrameLayout.LayoutParams(edgeDot.sizePx, edgeDot.sizePx))
        if (!isCar) {
            // Como en el juego: al tocarlo se enseña lo que queda hasta el destino.
            edgeDot.setOnClickListener { showDestination() }
        }
    }

    /**
     * Hay que llamarlo justo antes de cerrar el MapView (al girar el móvil, al salir de la app o
     * al cerrarse la pantalla del coche). Para la animación de la flecha: si no, seguiría tocando
     * un mapa ya destruido durante casi un segundo y la app se cerraría de golpe.
     */
    fun destroy() {
        destroyed = true
        animator?.cancel()
        animator = null
        Choreographer.getInstance().removeFrameCallback(overlaysCallback)
        overlaysPending = false
        edgeDot.setOnClickListener(null)
        (view as? ViewGroup)?.removeView(edgeDot)
        (view as? ViewGroup)?.removeView(northBadge)
        (view as? ViewGroup)?.removeView(winter)
        style = null
        onFollowChanged = null
        onUserMoved = null
    }

    /**
     * El estilo, solo si se puede usar. MapLibre invalida el anterior en cuanto se pide otro
     * (cambio de colores) o se cierra el mapa, y usarlo entonces lanza una excepción.
     */
    private fun liveStyle(): Style? = style?.takeIf { !destroyed && it.isFullyLoaded }

    fun applyTheme(theme: MapTheme) {
        if (destroyed || theme.id == themeId) return
        themeId = theme.id
        this.theme = theme
        style = null
        edgeDot.setColors(theme.color("dest"), theme.colorOrNull("dest_stroke") ?: android.graphics.Color.TRANSPARENT)
        map.setStyle(Style.Builder().fromJson(MapThemes.styleJson(context, theme))) { loaded ->
            if (destroyed || themeId != theme.id) return@setStyle
            loaded.addImage("player-arrow", MapIcons.playerArrow(context, theme))
            loaded.addImage("peak", MapIcons.peak(context, theme))
            loaded.addImage("blip-fuel", MapIcons.blip(context, MapIcons.Blip.FUEL))
            loaded.addImage("blip-hospital", MapIcons.blip(context, MapIcons.Blip.HOSPITAL))
            loaded.addImage("blip-police", MapIcons.blip(context, MapIcons.Blip.POLICE))
            addPlaceImages(loaded, theme)
            loaded.addImage("side-mission", MapIcons.sideMissionBlip(context, theme))
            style = loaded
            missionImages.clear()
            drawMissions(loaded)
            drawSaved(loaded)
            drawSideMissions(loaded)
            drawRadars(loaded, theme)
            AreaLayer.draw(loaded, context, theme, area, areaOutline)
            drawPlaces(loaded)
            drawnRoute = null
            drawnSegment = -1
            farStart = Double.NaN
            nearDrawn = false
            lastStops = null
            farCapsButt = false
            render(state)
            sentLat = Double.NaN
            updatePlayer()
        }
    }

    fun render(newState: NavEngine.State) {
        val previous = state
        state = newState
        val s = liveStyle() ?: return
        val routeSource = s.getSourceAs<GeoJsonSource>("route") ?: return
        val destSource = s.getSourceAs<GeoJsonSource>("dest") ?: return
        if (newState !is NavEngine.State.Navigating) clearNear(s)
        setFarCaps(s, butt = newState is NavEngine.State.Navigating)
        updatePoiVisibility(s)
        when (newState) {
            is NavEngine.State.Idle -> {
                routeSource.setGeoJson(empty())
                destSource.setGeoJson(empty())
                drawnRoute = null
                fittedRoute = null
                if (previous !is NavEngine.State.Idle) recenter()
            }
            is NavEngine.State.Preview -> {
                destSource.setGeoJson(pointFeature(newState.destination.lat, newState.destination.lon))
                val route = newState.route
                if (route == null) {
                    routeSource.setGeoJson(empty())
                    drawnRoute = null
                    if (previous !is NavEngine.State.Preview || previous.destination != newState.destination) {
                        showPoint(newState.destination.lat, newState.destination.lon)
                    }
                } else {
                    if (drawnRoute !== route) {
                        routeSource.setGeoJson(lineFeature(route.points))
                        drawnRoute = route
                        drawnSegment = 0
                    }
                    if (fittedRoute !== route) {
                        fittedRoute = route
                        fitRoute(route)
                    }
                }
            }
            is NavEngine.State.Navigating -> {
                destSource.setGeoJson(pointFeature(newState.destination.lat, newState.destination.lon))
                val route = newState.route
                val segment = newState.progress.segment.coerceIn(0, route.points.size - 2)
                if (drawnRoute !== route) {
                    drawnRoute = route
                    drawnSegment = -1
                    farStart = Double.NaN
                    lastStops = null
                    nearHint = segment
                }
                // Hasta saber dónde va la flecha, lo que queda de ruta desde el último punto que pasaste;
                // luego la ruta empieza en la flecha, y la lleva updateRouteNear().
                if (farStart.isNaN() && segment != drawnSegment) {
                    routeSource.setGeoJson(lineFeature(route.points.subList(segment, route.points.size)))
                    drawnSegment = segment
                }
                if (previous !is NavEngine.State.Navigating) {
                    zoomOffset = 0.0
                    setFollowing(true)
                    moveFollowCamera(animated = true)
                }
            }
            is NavEngine.State.Arrived -> {
                routeSource.setGeoJson(empty())
                destSource.setGeoJson(pointFeature(newState.destination.lat, newState.destination.lon))
                drawnRoute = null
            }
        }
        requestOverlays()
    }

    /**
     * Nueva posición GPS: se anima suavemente la flecha (y la cámara si está siguiendo), a un paso cada
     * FollowPacing.stepMs como mucho. Si estás parado y solo es el baile del GPS, no se mueve nada; pero
     * al empezar o acabar una ruta sí, para que la flecha se pegue a la línea o se suelte de ella.
     */
    fun onLocation(loc: NavEngine.UserLocation) {
        if (destroyed) return
        lastLocation = loc
        if (!shownLat.isNaN() && loc.onRoute == shownOnRoute &&
            FollowPacing.isJitter(
                loc.speed, Geo.distance(shownLat, shownLon, loc.lat, loc.lon), loc.accuracy, shownBearing, loc.bearing,
            )
        ) {
            return
        }
        shownOnRoute = loc.onRoute
        animator?.cancel()
        if (shownLat.isNaN() || Geo.distance(shownLat, shownLon, loc.lat, loc.lon) > 300.0) {
            shownLat = loc.lat
            shownLon = loc.lon
            shownBearing = loc.bearing
            if (following) moveFollowCamera(animated = false)
            updatePlayer()
            requestOverlays()
            return
        }
        val fromLat = shownLat
        val fromLon = shownLon
        val fromBearing = shownBearing
        val stepMs = FollowPacing.stepMs(isCar)
        var steppedAt = 0L
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                if (destroyed) return@addUpdateListener
                val t = (a.animatedValue as Float).toDouble()
                // Los fotogramas de en medio que sobran se saltan; el último no, para acabar donde dice el GPS.
                val now = AnimationUtils.currentAnimationTimeMillis()
                if (t < 1.0 && now - steppedAt < stepMs) return@addUpdateListener
                steppedAt = now
                shownLat = fromLat + (loc.lat - fromLat) * t
                shownLon = fromLon + (loc.lon - fromLon) * t
                shownBearing = Geo.lerpAngle(fromBearing, loc.bearing, t)
                if (following) moveFollowCamera(animated = false)
                updatePlayer()
                requestOverlays()
            }
            start()
        }
    }

    /**
     * Rectángulos (en píxeles del mapa) por cuyo borde se mueve el punto del destino (su unión).
     * null = la zona que no tapan los paneles (setViewportPadding).
     */
    fun setEdgeAreas(areas: List<RectF>?) {
        if (areas == edgeAreas) return
        edgeAreas = areas?.map { RectF(it) }
        requestOverlays()
    }

    fun setAttributionMargins(left: Int, bottom: Int) {
        if (!isCar) map.uiSettings.setAttributionMargins(left, 0, 0, bottom)
    }

    fun setViewportPadding(left: Int, top: Int, right: Int, bottom: Int) {
        val changed = padding[0] != left || padding[1] != top || padding[2] != right || padding[3] != bottom
        padding = intArrayOf(left, top, right, bottom)
        if (changed && following) moveFollowCamera(animated = false)
        if (changed) requestOverlays()
    }

    fun recenter() {
        zoomOffset = 0.0
        setFollowing(true)
        moveFollowCamera(animated = true)
    }

    fun stopFollowing() = setFollowing(false)

    fun zoomBy(delta: Double) {
        if (following) {
            zoomOffset = (zoomOffset + delta).coerceIn(-5.0, 3.0)
            moveFollowCamera(animated = true)
        } else {
            map.animateCamera(CameraUpdateFactory.zoomBy(delta), 300)
        }
    }

    /** Desplazamiento desde la pantalla del coche (distancias en píxeles). */
    fun scrollBy(distanceX: Float, distanceY: Float) {
        setFollowing(false)
        map.scrollBy(-distanceX, -distanceY)
    }

    fun scaleBy(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (scaleFactor <= 0f) return
        val delta = ln(scaleFactor.toDouble()) / ln(2.0)
        if (focusX < 0 || focusY < 0) {
            zoomBy(delta)
        } else {
            setFollowing(false)
            map.moveCamera(CameraUpdateFactory.zoomBy(delta, android.graphics.Point(focusX.toInt(), focusY.toInt())))
        }
    }

    private fun setFollowing(value: Boolean) {
        if (following != value) {
            following = value
            onFollowChanged?.invoke(value)
        }
    }

    private fun moveFollowCamera(animated: Boolean) {
        if (shownLat.isNaN()) return
        val navigating = state is NavEngine.State.Navigating
        val speed = lastLocation?.speed ?: 0.0
        val baseZoom = if (navigating) {
            when {
                speed > 27 -> 15.3
                speed > 17 -> 15.9
                speed > 9 -> 16.5
                else -> 17.0
            }
        } else {
            16.3
        }
        val targetZoom = baseZoom + zoomOffset
        val now = SystemClock.uptimeMillis()
        smoothZoom = if (smoothZoom.isNaN() || animated) targetZoom else FollowPacing.easeZoom(smoothZoom, targetZoom, now - smoothZoomAt)
        smoothZoomAt = now
        val h = view.height.toDouble()
        val usable = (h - padding[1] - padding[3]).coerceAtLeast(1.0)
        // Empujamos la flecha hacia abajo para ver más carretera por delante.
        val top = padding[1] + usable * (if (navigating) 0.42 else 0.28)
        val camera = CameraPosition.Builder()
            .target(LatLng(shownLat, shownLon))
            .zoom(smoothZoom)
            .bearing(shownBearing)
            .tilt(if (navigating) 58.0 else 45.0)
            .padding(padding[0].toDouble(), top, padding[2].toDouble(), padding[3].toDouble())
            .build()
        if (animated) {
            map.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 700)
        } else {
            map.moveCamera(CameraUpdateFactory.newCameraPosition(camera))
        }
    }

    private fun fitRoute(route: Route) = fitPoints(route.points)

    private fun fitPoints(points: List<LatLon>, maxZoom: Double = MAX_FIT_ZOOM) {
        setFollowing(false)
        val builder = LatLngBounds.Builder()
        points.forEach { builder.include(LatLng(it.lat, it.lon)) }
        val bounds = try {
            builder.build()
        } catch (e: Exception) {
            return
        }
        val margin = (56 * context.resources.displayMetrics.density).toInt()
        val pad = intArrayOf(padding[0] + margin, padding[1] + margin, max(padding[2] + margin, fitInsetEnd), padding[3] + margin)
        // Con paneles muy altos (o el móvil en horizontal) no quedaría hueco: se encogen los márgenes.
        squeeze(pad, 0, 2, view.width)
        squeeze(pad, 1, 3, view.height)
        val fitted = map.getCameraForLatLngBounds(bounds, pad, 0.0, 0.0) ?: return
        // Puntos muy juntos (un sitio y su aparcamiento) no deben acercar el mapa hasta las baldosas.
        val top = min(maxZoom, MAX_FIT_ZOOM)
        val camera = if (fitted.zoom > top) CameraPosition.Builder(fitted).zoom(top).build() else fitted
        map.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 900)
    }

    /** Si los márgenes [a] y [b] de [pad] dejan menos de un cuarto de [size], los encoge en proporción. */
    private fun squeeze(pad: IntArray, a: Int, b: Int, size: Int) {
        val max = size * 3 / 4
        val total = pad[a] + pad[b]
        if (size <= 0 || total <= max) return
        pad[a] = pad[a] * max / total
        pad[b] = pad[b] * max / total
    }

    private fun showPoint(lat: Double, lon: Double, zoom: Double = 15.5) {
        setFollowing(false)
        val camera = CameraPosition.Builder()
            .target(LatLng(lat, lon))
            .zoom(zoom)
            .tilt(0.0)
            .bearing(0.0)
            .padding(padding[0].toDouble(), padding[1].toDouble(), padding[2].toDouble(), padding[3].toDouble())
            .build()
        map.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 800)
    }

    /** La flecha se orienta respecto a la pantalla: rumbo menos el giro de la cámara. */
    private fun updatePlayer() {
        if (shownLat.isNaN()) return
        val source = liveStyle()?.getSourceAs<GeoJsonSource>("player") ?: return
        val relative = ((shownBearing - map.cameraPosition.bearing) % 360.0 + 360.0) % 360.0
        if (shownLat == sentLat && shownLon == sentLon && abs(relative - sentBearing) < 0.05) return
        sentLat = shownLat
        sentLon = shownLon
        sentBearing = relative
        val feature = Feature.fromGeometry(Point.fromLngLat(shownLon, shownLat))
        feature.addNumberProperty("bearing", relative)
        source.setGeoJson(feature)
    }

    /** Iconos de las misiones en el mapa (se repintan cuando se crean, editan o borran). */
    fun setMissions(list: List<Mission>) {
        missionList = list
        liveStyle()?.let {
            drawMissions(it)
            drawSideMissions(it)
        }
    }

    private fun drawMissions(s: Style) {
        val wanted = missionList.map { "mission-${it.id}" }.toSet()
        (missionImages - wanted).forEach { s.removeImage(it) }
        missionList.forEach { m -> s.addImage("mission-${m.id}", MapIcons.missionBlip(context, m, NavEngine.missions.photo(m))) }
        missionImages.clear()
        missionImages += wanted
        val features = missionList.map { m ->
            Feature.fromGeometry(Point.fromLngLat(m.place.lon, m.place.lat)).also {
                it.addStringProperty("id", m.id)
                it.addStringProperty("friend", m.friend)
            }
        }
        s.getSourceAs<GeoJsonSource>("missions")?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    // ------------------------------------------------------------------- Casa y coche aparcado

    /** Los sitios propios del mapa: la casa y el coche aparcado (null: no se pinta). */
    fun setSavedSpots(home: Destination?, car: ParkedCar?) {
        if (home == savedHome && car == savedCar) return
        savedHome = home
        savedCar = car
        liveStyle()?.let {
            drawSaved(it)
            drawSideMissions(it)
        }
    }

    private fun drawSaved(s: Style) {
        val features = listOfNotNull(
            savedHome?.let { savedFeature(it.lat, it.lon, PlaceKind.HOME) },
            savedCar?.let { savedFeature(it.lat, it.lon, PlaceKind.CAR) },
        )
        s.getSourceAs<GeoJsonSource>("saved")?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun savedFeature(lat: Double, lon: Double, kind: PlaceKind): Feature =
        Feature.fromGeometry(Point.fromLngLat(lon, lat)).also {
            it.addStringProperty("icon", kind.icon)
            it.addStringProperty("kind", kind.name)
        }

    /** La casa o el coche bajo el dedo (PlaceKind.HOME o PlaceKind.CAR), si hay alguno. */
    fun savedSpotAt(point: LatLng): PlaceKind? {
        if (liveStyle() == null) return null
        val p = map.projection.toScreenLocation(point)
        val r = 24 * context.resources.displayMetrics.density
        val hits = map.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), "saved-spots")
        val name = hits.firstOrNull()?.getStringProperty("kind") ?: return null
        return PlaceKind.entries.firstOrNull { it.name == name }
    }

    // ------------------------------------------------- Misiones secundarias (los sitios favoritos)

    /** Las misiones secundarias: los favoritos, con su estrella (ver PlacesStore.favoritesFlow). */
    fun setSideMissions(list: List<PlacesStore.Favorite>) {
        if (list == sideList) return
        sideList = list
        liveStyle()?.let { drawSideMissions(it) }
    }

    private fun drawSideMissions(s: Style) {
        val features = sideList.mapNotNull { f ->
            val d = f.destination ?: return@mapNotNull null
            // En el sitio de una misión o de la casa ya está su icono.
            if (NavEngine.missions.at(d) != null || savedHome?.sameSpot(d) == true) return@mapNotNull null
            Feature.fromGeometry(Point.fromLngLat(d.lon, d.lat)).also {
                it.addStringProperty("key", sideKey(f))
                it.addStringProperty("name", d.name)
            }
        }
        s.getSourceAs<GeoJsonSource>("side-missions")?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun sideKey(f: PlacesStore.Favorite): String = f.gid ?: f.osm ?: "${f.lat},${f.lon}"

    /** La misión secundaria cuyo icono está en ese punto (para tocarla en el mapa), si la hay. */
    fun sideMissionAt(point: LatLng): PlacesStore.Favorite? {
        if (liveStyle() == null) return null
        val p = map.projection.toScreenLocation(point)
        val r = 20 * context.resources.displayMetrics.density
        val hits = map.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), "side-mission-blips")
        val key = hits.firstOrNull()?.getStringProperty("key") ?: return null
        return sideList.firstOrNull { sideKey(it) == key }
    }

    // ------------------------------------------------------------------------------ Radares

    /** Pinta los radares en cuanto se han leído (al arrancar llegan después que el mapa). */
    fun showRadars() {
        val s = liveStyle() ?: return
        theme?.let { drawRadars(s, it) }
    }

    /**
     * Los radares fijos y de tramo (NavEngine.radars), cada uno con su límite. Se ven desde lejos
     * (zoom 10) y siempre, también navegando, por encima de los sitios del mapa.
     */
    private fun drawRadars(s: Style, theme: MapTheme) {
        val radars = NavEngine.radars
        if (radars.isEmpty() || s.getSource(RADAR_SOURCE) != null) return
        // (Fuente y capa se crean aquí y no en map_style_template.json: solo existen si hay radares.)
        radars.map { it.limit }.distinct().forEach { s.addImage(RadarIcons.imageId(it), RadarIcons.bitmap(context, theme, it)) }
        val features = radars.map { r ->
            Feature.fromGeometry(Point.fromLngLat(r.lon, r.lat)).also { it.addStringProperty("icon", RadarIcons.imageId(r.limit)) }
        }
        s.addSource(GeoJsonSource(RADAR_SOURCE, FeatureCollection.fromFeatures(features)))
        val layer = SymbolLayer(RADAR_LAYER, RADAR_SOURCE).withProperties(
            PropertyFactory.iconImage(Expression.get("icon")),
            PropertyFactory.iconSize(
                Expression.interpolate(
                    Expression.linear(), Expression.zoom(),
                    Expression.stop(10, 0.7), Expression.stop(13, 0.85), Expression.stop(16, 1.0),
                ),
            ),
            PropertyFactory.iconAllowOverlap(true),
        )
        layer.minZoom = 10f
        if (s.getLayer("dest-halo") != null) s.addLayerBelow(layer, "dest-halo") else s.addLayer(layer)
    }

    // ------------------------------------------------------------------------------- Sitios

    /** Un icono por tipo de sitio, y el de cada clase de la capa "poi" del mapa (poi-restaurant…). */
    private fun addPlaceImages(s: Style, theme: MapTheme) {
        val byKind = PlaceKind.entries.associateWith { PlaceIcons.bitmap(context, theme, it) }
        byKind.forEach { (kind, bmp) -> s.addImage(kind.icon, bmp) }
        PlaceKind.TILE_CLASSES.forEach { cls -> s.addImage("poi-$cls", byKind.getValue(PlaceKind.fromTileClass(cls, null))) }
        // Las gasolineras, hospitales y comisarías del mapa, con el mismo estilo que el resto de
        // sitios (en Vice '86 se quedan sus círculos de colores de siempre).
        if (PlaceIcons.style(theme) != PlaceIcons.Style.BLIP) {
            s.addImage("blip-fuel", byKind.getValue(PlaceKind.FUEL))
            s.addImage("blip-hospital", byKind.getValue(PlaceKind.HOSPITAL))
            s.addImage("blip-police", byKind.getValue(PlaceKind.POLICE))
        }
    }

    /** Resultados de una búsqueda por tipo (vacío para quitarlos). */
    fun setPlaces(list: List<Place>) {
        placeList = list
        liveStyle()?.let { drawPlaces(it) }
    }

    /** El sitio de la ficha abierta, marcado con un aro (null para quitarlo). */
    fun setSelectedPlace(place: Place?) {
        selectedPlace = place
        liveStyle()?.let { drawPlaces(it) }
    }

    private fun drawPlaces(s: Style) {
        val features = placeList.mapIndexed { i, p ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).also {
                it.addStringProperty("key", p.key)
                // Los de Google, sin nombre: de ellos solo se puede poner en el mapa la posición.
                it.addStringProperty("name", if (p.googleId != null) "" else p.name)
                it.addStringProperty("icon", p.kind.icon)
                it.addNumberProperty("order", i)
            }
        }
        s.getSourceAs<GeoJsonSource>("places")?.setGeoJson(FeatureCollection.fromFeatures(features))
        updatePoiVisibility(s)
        val sel = selectedPlace
        s.getSourceAs<GeoJsonSource>("place-selected")?.setGeoJson(if (sel == null) empty() else FeatureCollection.fromFeature(pointFeature(sel.lat, sel.lon)))
    }

    /**
     * Los sitios del propio mapa se esconden conduciendo (solo quedan gasolineras, hospitales…:
     * el resto distrae) y mientras hay resultados de una búsqueda, para que estos se vean bien.
     */
    private fun updatePoiVisibility(s: Style) {
        val hide = state is NavEngine.State.Navigating || placeList.isNotEmpty()
        s.getLayer("poi-places")?.setProperties(PropertyFactory.visibility(if (hide) Property.NONE else Property.VISIBLE))
    }

    /**
     * El sitio cuyo icono está en ese punto, si lo hay: primero los resultados de la búsqueda y
     * luego los sitios del propio mapa (restaurantes, tiendas, gasolineras, aeropuertos…).
     */
    fun placeAt(point: LatLng): Place? {
        if (liveStyle() == null) return null
        val p = map.projection.toScreenLocation(point)
        val r = 22 * context.resources.displayMetrics.density
        val box = RectF(p.x - r, p.y - r, p.x + r, p.y + r)
        nearest(map.queryRenderedFeatures(box, "place-results"), p)?.let { f ->
            val key = if (f.hasProperty("key")) f.getStringProperty("key") else null
            placeList.firstOrNull { it.key == key }?.let { return it }
        }
        // Los aeropuertos vienen de otra capa de las teselas, con sus propias clases ("international"…).
        val airports = map.queryRenderedFeatures(box, "poi-airports")
        val f = nearest(map.queryRenderedFeatures(box, "poi-places", "poi-blips") + airports, p) ?: return null
        val g = f.geometry() as? Point ?: return null
        val cls = if (f.hasProperty("class")) f.getStringProperty("class") else null
        val subclass = if (f.hasProperty("subclass")) f.getStringProperty("subclass") else null
        val kind = if (f in airports) PlaceKind.AIRPORT else PlaceKind.fromTileClass(cls, subclass)
        val name = (if (f.hasProperty("name")) f.getStringProperty("name") else null) ?: kind.label
        return Place.fromTile(f.id()?.toLongOrNull(), name, kind, g.latitude(), g.longitude())
    }

    private fun nearest(features: List<Feature>, p: PointF): Feature? = features.minByOrNull { f ->
        val g = f.geometry() as? Point ?: return@minByOrNull Float.MAX_VALUE
        val s = map.projection.toScreenLocation(LatLng(g.latitude(), g.longitude()))
        hypot(s.x - p.x, s.y - p.y)
    }

    /**
     * Lo que se ve del mapa, sin lo que tapan los paneles, como caja. Con el mapa inclinado lo que se
     * ve es un trapecio y la caja lo contiene; [isOnScreen] dice si un punto se ve de verdad.
     */
    fun visibleBounds(topInset: Int = padding[1], bottomInset: Int = padding[3]): Bounds? {
        val left = padding[0].toFloat()
        val top = topInset.toFloat()
        val right = view.width - padding[2].toFloat()
        val bottom = view.height - bottomInset.toFloat()
        if (right - left < 40f || bottom - top < 40f) return null
        val proj = map.projection
        val corners = listOf(PointF(left, top), PointF(right, top), PointF(left, bottom), PointF(right, bottom))
            .map { proj.fromScreenLocation(it) }
            .filter { !it.latitude.isNaN() && !it.longitude.isNaN() }
            .map { LatLon(it.latitude, it.longitude) }
        if (corners.size < 4) return null
        return Bounds.of(corners)
    }

    /** Si el punto se ve en el mapa (y no debajo de un panel); los márgenes de arriba y abajo, como en [visibleBounds]. */
    fun isOnScreen(p: LatLon, topInset: Int = padding[1], bottomInset: Int = padding[3]): Boolean {
        val s = map.projection.toScreenLocation(LatLng(p.lat, p.lon))
        return s.x >= padding[0] && s.x <= view.width - padding[2] && s.y >= topInset && s.y <= view.height - bottomInset
    }

    // ------------------------------------------------------------------------- Zona buscada

    /** La zona buscada con su contorno (o solo su chincheta, si aún no ha llegado o no tiene). null la quita. */
    fun setArea(area: Area?, outline: Outline?) {
        this.area = area
        areaOutline = outline
        val t = theme ?: return
        liveStyle()?.let { AreaLayer.draw(it, context, t, area, outline) }
    }

    /** Lleva el mapa a la zona: entera si se sabe lo que ocupa; si es solo un punto, a su zoom. */
    fun showArea(area: Area, outline: Outline?) {
        val box = outline?.bounds ?: area.bounds
        if (box != null && box.north - box.south > 1e-4 && box.east - box.west > 1e-4) {
            fitPoints(listOf(LatLon(box.south, box.west), LatLon(box.north, box.east)))
        } else {
            showPoint(area.lat, area.lon, area.kind.zoom)
        }
    }

    /**
     * Dónde buscar "cerca": junto a la flecha si el mapa la sigue; si no, lo que se está viendo.
     * Devuelve el centro y un radio en metros.
     */
    fun searchArea(): Pair<LatLon, Double>? {
        val here = lastLocation
        if (following && here != null) return LatLon(here.lat, here.lon) to 1500.0
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f) return null
        val proj = map.projection
        val cx = (padding[0] + (w - padding[2])) / 2f
        val cy = (padding[1] + (h - padding[3])) / 2f
        val c = proj.fromScreenLocation(PointF(cx, cy))
        val edge = proj.fromScreenLocation(PointF(padding[0].toFloat(), cy))
        val center = LatLon(c.latitude, c.longitude)
        return center to Geo.distance(center, LatLon(edge.latitude, edge.longitude)).coerceAtLeast(800.0)
    }

    /** Encuadra los resultados (y, si se da, la posición del usuario). */
    fun showPlaces(list: List<Place>, include: LatLon?) {
        val points = list.take(15).map { it.latLon } + listOfNotNull(include)
        when {
            points.isEmpty() -> Unit
            points.size == 1 -> showPoint(points[0].lat, points[0].lon)
            else -> fitPoints(points)
        }
    }

    /**
     * Los resultados que estaban en pantalla al buscar. Si se ven todos, el mapa no se mueve (como en
     * Google Maps); si la lista de abajo tapa alguno, se aleja o se desplaza lo justo para que se vean,
     * sin acercarse.
     */
    fun revealPlaces(list: List<Place>) {
        val points = list.map { it.latLon }
        if (points.size < 2) return
        // Un punto pegado al borde de la lista tendría el icono medio tapado: cuenta como tapado.
        val margin = (20 * context.resources.displayMetrics.density).toInt()
        if (points.all { isOnScreen(it, padding[1] + margin, padding[3] + margin) }) return
        fitPoints(points, maxZoom = map.cameraPosition.zoom)
    }

    /** Lleva la cámara a un sitio sin alejarla (para abrir su ficha). */
    fun focusPlace(place: Place) {
        setFollowing(false)
        val cam = map.cameraPosition
        val camera = CameraPosition.Builder()
            .target(LatLng(place.lat, place.lon))
            .zoom(max(cam.zoom, 16.0))
            .tilt(cam.tilt)
            .bearing(cam.bearing)
            .padding(padding[0].toDouble(), padding[1].toDouble(), padding[2].toDouble(), padding[3].toDouble())
            .build()
        map.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 600)
    }

    /**
     * Lleva la cámara a un punto (deja de seguir la flecha). [flat]: vista desde arriba y con el
     * norte hacia arriba, para colocar algo con precisión.
     */
    fun focusPoint(lat: Double, lon: Double, minZoom: Double = 16.0, flat: Boolean = false) {
        setFollowing(false)
        val cam = map.cameraPosition
        val camera = CameraPosition.Builder()
            .target(LatLng(lat, lon))
            .zoom(if (flat) max(cam.zoom, minZoom).coerceAtMost(18.0) else max(cam.zoom, minZoom))
            .tilt(if (flat) 0.0 else cam.tilt)
            .bearing(if (flat) 0.0 else cam.bearing)
            .padding(padding[0].toDouble(), padding[1].toDouble(), padding[2].toDouble(), padding[3].toDouble())
            .build()
        map.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 600)
    }

    /** Coordenadas del punto (x, y) de la vista del mapa. */
    fun latLonAt(x: Float, y: Float): LatLon {
        val p = map.projection.fromScreenLocation(PointF(x, y))
        return LatLon(p.latitude, p.longitude)
    }

    /** La misión cuyo icono está en ese punto (para tocarla en el mapa), si la hay. */
    fun missionAt(point: LatLng): Mission? {
        if (liveStyle() == null) return null
        val p = map.projection.toScreenLocation(point)
        val r = 26 * context.resources.displayMetrics.density
        val hits = map.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), "mission-blips")
        val id = hits.firstOrNull()?.getStringProperty("id") ?: return null
        return missionList.firstOrNull { it.id == id }
    }

    // ------------------------------------------------- Ruta desde la flecha y punto del borde

    private fun requestOverlays() {
        if (destroyed || overlaysPending) return
        overlaysPending = true
        Choreographer.getInstance().postFrameCallback(overlaysCallback)
    }

    private fun clearNear(s: Style) {
        if (nearDrawn) s.getSourceAs<GeoJsonSource>("route-near")?.setGeoJson(empty())
        nearDrawn = false
        farStart = Double.NaN
        lastStops = null
    }

    /**
     * Mientras se navega, la ruta empieza en la flecha: lo ya recorrido no se pinta, tampoco en
     * medio de una recta larga. El tramo cercano (de la flecha a farStart) se repinta cada vez que
     * la flecha avanza medio metro (menos no se nota: queda debajo de la flecha); el resto solo
     * cuando el cercano se queda corto o demasiado largo, porque puede tener miles de puntos.
     *
     * En los estilos con "route_fade", como en el minimapa de GTA VI, el tramo cercano además es
     * transparente junto a la flecha y se va haciendo opaco unos metros por delante.
     */
    private fun updateRouteNear() {
        val st = state as? NavEngine.State.Navigating ?: return
        val th = theme ?: return
        if (shownLat.isNaN() || view.width == 0) return
        val s = liveStyle() ?: return
        val route = st.route
        if (route.points.size < 2 || drawnRoute !== route) return
        val far = s.getSourceAs<GeoJsonSource>("route") ?: return
        val near = s.getSourceAs<GeoJsonSource>("route-near") ?: return

        // Dónde va la flecha sobre la ruta (metros desde el inicio).
        val at = LatLon(shownLat, shownLon)
        var proj = Geo.nearestOnRoute(route.points, at, nearHint - 5, nearHint + 120) ?: return
        if (proj.distance > 60.0) {
            val seg = st.progress.segment
            Geo.nearestOnRoute(route.points, at, seg - 5, seg + 120)?.let { if (it.distance < proj.distance) proj = it }
        }
        nearHint = proj.segment
        val c = route.cumulative
        val along = c[proj.segment] + proj.t * (c[proj.segment + 1] - c[proj.segment])

        // Las medidas del degradado van en pantalla: se pasan a metros según el zoom y la inclinación.
        val pxPerMeter = pxPerMeter(route, along) ?: return
        val density = view.resources.displayMetrics.density
        val clearM = RouteOverlays.FADE_CLEAR_DP * density / pxPerMeter
        val solidM = RouteOverlays.FADE_SOLID_DP * density / pxPerMeter

        val total = route.totalMeters
        val nearLen = farStart - along
        if (farStart.isNaN() || nearLen < solidM || nearLen > solidM * 3 + 80.0) {
            val j = min(total, along + solidM * 1.3 + 15.0)
            if (farStart.isNaN() || abs(j - farStart) > 0.5) {
                farStart = j
                if (total - j > 0.5) far.setGeoJson(lineFeature(route.slice(j, total))) else far.setGeoJson(empty())
                drawnSegment = -1
            }
        }
        val len = farStart - along
        if (len < 0.5) {
            if (nearDrawn) near.setGeoJson(empty())
            nearDrawn = false
            return
        }
        if (!nearDrawn || abs(along - nearFrom) >= NEAR_STEP_M || nearTo != farStart) {
            near.setGeoJson(lineFeature(route.slice(along, farStart)))
            nearFrom = along
            nearTo = farStart
            nearDrawn = true
        }
        // Sin "route_fade", el tramo cercano se queda del color de la ruta (el del estilo base).
        if (th.routeFade) setNearGradient(s, th, RouteOverlays.fadeStops(nearTo - nearFrom, clearM, solidM))
    }

    /**
     * Mientras se navega, las capas medio transparentes del resto de la ruta (el brillo y el centro
     * de Vice '86) acaban en recto donde empieza ese resto; fuera de la navegación, redondas, como
     * en el estilo. Ver [RouteOverlays.SEE_THROUGH_ROUTE_LAYERS].
     */
    private fun setFarCaps(s: Style, butt: Boolean) {
        if (butt == farCapsButt) return
        farCapsButt = butt
        val cap = if (butt) Property.LINE_CAP_BUTT else Property.LINE_CAP_ROUND
        for (layerId in RouteOverlays.SEE_THROUGH_ROUTE_LAYERS) {
            s.getLayerAs<LineLayer>(layerId)?.setProperties(PropertyFactory.lineCap(cap))
        }
    }

    /** Píxeles de pantalla por metro de ruta junto a la flecha (con la cámara tal y como está). */
    private fun pxPerMeter(route: Route, along: Double): Double? {
        val other = if (along + 25.0 <= route.totalMeters) along + 25.0 else along - 25.0
        if (other < 0.0) return null
        val a = route.pointAt(along)
        val b = route.pointAt(other)
        val meters = Geo.distance(a, b)
        if (meters < 1.0) return null
        val pa = map.projection.toScreenLocation(LatLng(a.lat, a.lon))
        val pb = map.projection.toScreenLocation(LatLng(b.lat, b.lon))
        val px = hypot((pb.x - pa.x).toDouble(), (pb.y - pa.y).toDouble())
        return if (px.isFinite() && px > 0.01) px / meters else null
    }

    private fun setNearGradient(s: Style, th: MapTheme, stops: RouteOverlays.FadeStops) {
        val last = lastStops
        if (last != null && abs(last.clear - stops.clear) < 0.002 && abs(last.solid - stops.solid) < 0.002) return
        lastStops = stops
        for ((layerId, key) in NEAR_LAYERS) {
            val color = th.colors[key] ?: continue
            s.getLayerAs<LineLayer>(layerId)?.setProperties(PropertyFactory.lineGradient(fadeGradient(color, stops)))
        }
    }

    /** Transparente hasta stops.clear y del color del tema desde stops.solid. */
    private fun fadeGradient(color: String, stops: RouteOverlays.FadeStops): Expression {
        val clear = Expression.toColor(Expression.literal(RouteOverlays.transparent(color)))
        val solid = Expression.toColor(Expression.literal(color))
        val list = ArrayList<Expression.Stop>(4)
        list += Expression.stop(0, clear)
        if (stops.clear > 0.0) list += Expression.stop(stops.clear, clear)
        list += Expression.stop(stops.solid, solid)
        if (stops.solid < 1.0) list += Expression.stop(1, solid)
        return Expression.interpolate(Expression.linear(), Expression.lineProgress(), *list.toTypedArray())
    }

    /** Coloca (o esconde) el punto del destino en el borde del mapa. */
    private fun updateDestEdge() {
        val spot = if (liveStyle() != null) edgeSpot() else null
        if (spot == null) {
            if (edgeVisible) edgeDot.visibility = View.INVISIBLE
            edgeVisible = false
            return
        }
        edgeDot.moveCenterTo(spot.x, spot.y)
        if (!edgeVisible) edgeDot.visibility = View.VISIBLE
        edgeVisible = true
    }

    /**
     * Dónde va el punto del destino (en píxeles del mapa): en el borde de la zona libre, en la
     * línea recta de la flecha al destino, como el minimapa del juego. null si el destino se ve.
     */
    private fun edgeSpot(): RouteOverlays.ScreenPoint? {
        val dest = when (val st = state) {
            is NavEngine.State.Preview -> st.destination
            is NavEngine.State.Navigating -> st.destination
            else -> null
        } ?: return null
        val frames = edgeFrames()
        val inset = edgeInset()
        if (!roomOnEdge(frames, inset)) return null
        val (from, origin) = edgeOrigin(frames) ?: return null
        if (Geo.distance(from, dest.latLon) < 1.0) return null
        val probe = edgeProbe(from, origin, Geo.bearing(from, dest.latLon)) { RouteOverlays.towards(from, dest.latLon, it) }
        return RouteOverlays.destinationSpot(frames, inset, origin, probe, toScreen(dest.latLon))
    }

    /** La N del norte en el borde, sí o no (se quita en Ajustes). */
    fun setNorthEnabled(on: Boolean) {
        if (northEnabled == on) return
        northEnabled = on
        requestOverlays()
    }

    /** Los copos de nieve de Navidad, sí o no (Ajustes); también nieva conduciendo. */
    fun setSnow(on: Boolean) {
        winter.snow = on
    }

    /** La escarcha de Navidad en los bordes del mapa, sí o no (Ajustes). */
    fun setFrost(on: Boolean) {
        winter.frost = on
    }

    /** Dónde van la nieve y la escarcha (px de la vista del mapa); null = en todo el mapa. Ver [WinterView.area]. */
    fun setWinterArea(area: RectF?) {
        winter.area = area
    }

    // Los copos van con el mapa: el suelo que había bajo tres puntos de donde nieva (el centro, a la derecha
    // y abajo) la última vez que se movió, y esos tres puntos (centro y lado de la cruz, px de la vista).
    private var snowGround: Array<LatLng>? = null
    private var snowCx = 0f
    private var snowCy = 0f
    private var snowU = 0f

    /**
     * Mueve los copos con el mapa (al arrastrarlo, girarlo o acercarlo, y al avanzar conduciendo): mira dónde
     * ha quedado ahora el suelo que había bajo la cruz la última vez. Solo mientras se ven copos: si no, no
     * gasta nada. Si lo mueve un dedo, se repintan con cada paso del mapa; si no, a su ritmo (ver
     * [WinterView.moveWithMap]).
     */
    private fun followSnow() {
        val cross = winter.followPoints()
        if (cross == null) {
            snowGround = null
            return
        }
        val projection = map.projection
        snowGround?.let { ground ->
            val p0 = projection.toScreenLocation(ground[0])
            val p1 = projection.toScreenLocation(ground[1])
            val p2 = projection.toScreenLocation(ground[2])
            winter.moveWithMap(snowCx, snowCy, snowU, p0.x, p0.y, p1.x, p1.y, p2.x, p2.y, redraw = movedByHand)
        }
        snowCx = cross[0]
        snowCy = cross[1]
        snowU = cross[2]
        snowGround = arrayOf(
            projection.fromScreenLocation(PointF(snowCx, snowCy)),
            projection.fromScreenLocation(PointF(snowCx + snowU, snowCy)),
            projection.fromScreenLocation(PointF(snowCx, snowCy + snowU)),
        )
    }

    /** Coloca (o esconde, si aún no hay mapa o se ha quitado en Ajustes) la N del norte en el borde del mapa. */
    private fun updateNorthEdge() {
        val spot = if (northEnabled && liveStyle() != null) northSpot() else null
        if (spot == null) {
            if (northVisible) northBadge.visibility = View.INVISIBLE
            northVisible = false
            return
        }
        northBadge.moveCenterTo(spot.x, spot.y)
        if (!northVisible) northBadge.visibility = View.VISIBLE
        northVisible = true
    }

    /** Dónde va la N: en el borde de la zona libre, en la recta que sale de la flecha hacia el norte. */
    private fun northSpot(): RouteOverlays.ScreenPoint? {
        val frames = edgeFrames()
        val inset = edgeInset()
        if (!roomOnEdge(frames, inset)) return null
        val (from, origin) = edgeOrigin(frames) ?: return null
        val probe = edgeProbe(from, origin, 0.0) { RouteOverlays.northOf(from, it) }
        return RouteOverlays.northSpot(frames, inset, origin, probe)
    }

    /** Hueco entre el borde de la zona libre y el centro del punto del destino o de la N. */
    private fun edgeInset() = RouteOverlays.EDGE_INSET_DP * view.resources.displayMetrics.density

    /** Hay alguna zona en la que cabe el punto (o la N) por su borde. */
    private fun roomOnEdge(frames: List<RouteOverlays.Frame>, inset: Float) =
        frames.any { it.right - it.left >= 4 * inset && it.bottom - it.top >= 4 * inset }

    private fun toScreen(p: LatLon): RouteOverlays.ScreenPoint {
        val q = map.projection.toScreenLocation(LatLng(p.lat, p.lon))
        return RouteOverlays.ScreenPoint(q.x, q.y)
    }

    /**
     * De dónde salen las rectas hacia el destino y hacia el norte: la flecha si se ve; si no (mapa
     * movido con el dedo), el centro de la cámara. El sitio y su punto en pantalla.
     */
    private fun edgeOrigin(frames: List<RouteOverlays.Frame>): Pair<LatLon, RouteOverlays.ScreenPoint>? {
        if (!shownLat.isNaN()) {
            val player = LatLon(shownLat, shownLon)
            val p = toScreen(player)
            if (p.x.isFinite() && p.y.isFinite() && frames.any { it.contains(p) }) return player to p
        }
        val target = map.cameraPosition.target ?: return null
        val from = LatLon(target.latitude, target.longitude)
        return from to toScreen(from)
    }

    /**
     * Un punto en pantalla unos metros por la recta que sale de [from] ([origin] en pantalla):
     * [ahead] da el sitio a tantos metros. Ese punto siempre está delante de la cámara, así que da
     * bien la dirección aunque lo que se busca quede detrás o casi en el horizonte. Si no sirve (el
     * mapa muy alejado), la da el rumbo [bearing] respecto al giro de la cámara.
     */
    private fun edgeProbe(
        from: LatLon,
        origin: RouteOverlays.ScreenPoint,
        bearing: Double,
        ahead: (Double) -> LatLon,
    ): RouteOverlays.ScreenPoint {
        val metersPerPx = map.projection.getMetersPerPixelAtLatitude(from.lat)
        val probeMeters = (metersPerPx * RouteOverlays.EDGE_PROBE_DP * view.resources.displayMetrics.density).coerceIn(1.0, 5000.0)
        val probe = toScreen(ahead(probeMeters))
        if (probe.x.isFinite() && probe.y.isFinite() && hypot(probe.x - origin.x, probe.y - origin.y) >= 0.5f) return probe
        return RouteOverlays.towardsBearing(origin, bearing, map.cameraPosition.bearing)
    }

    /** Zonas por cuyo borde se mueve el punto: las que se hayan dado o la que no tapan los paneles. */
    private fun edgeFrames(): List<RouteOverlays.Frame> {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f) return emptyList()
        val given = edgeAreas.orEmpty().mapNotNull { a ->
            val l = a.left.coerceIn(0f, w)
            val t = a.top.coerceIn(0f, h)
            val r = a.right.coerceIn(0f, w)
            val b = a.bottom.coerceIn(0f, h)
            if (r > l && b > t) RouteOverlays.Frame(l, t, r, b) else null
        }
        if (given.isNotEmpty()) return given
        return listOf(RouteOverlays.Frame(padding[0].toFloat(), padding[1].toFloat(), w - padding[2], h - padding[3]))
    }

    /** Lleva la cámara a lo que queda de ruta hasta el destino (o al destino, si aún no hay ruta). */
    fun showDestination() {
        when (val st = state) {
            is NavEngine.State.Preview -> {
                val route = st.route
                if (route != null) fitRoute(route) else showPoint(st.destination.lat, st.destination.lon)
            }
            is NavEngine.State.Navigating -> {
                val pts = ArrayList<LatLon>()
                if (!shownLat.isNaN()) pts += LatLon(shownLat, shownLon)
                val seg = st.progress.segment.coerceIn(0, st.route.points.size - 1)
                pts += st.route.points.subList(seg, st.route.points.size)
                fitPoints(pts)
            }
            else -> Unit
        }
    }

    private fun empty(): FeatureCollection = FeatureCollection.fromFeatures(emptyList<Feature>())

    private fun pointFeature(lat: Double, lon: Double): Feature = Feature.fromGeometry(Point.fromLngLat(lon, lat))

    private fun lineFeature(points: List<LatLon>): Feature =
        Feature.fromGeometry(LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) }))

    private companion object {
        /** Capas del tramo cercano y el color del tema de cada una. */
        val NEAR_LAYERS = listOf(
            "route-near-glow" to "route_glow",
            "route-near-casing" to "route_casing",
            "route-near-line" to "route",
            "route-near-core" to "route_core",
        )

        /** Cada cuántos metros que avanza la flecha se repinta el tramo cercano de la ruta. */
        const val NEAR_STEP_M = 0.5

        /** Fuente y capa de los radares. */
        const val RADAR_SOURCE = "radars"
        const val RADAR_LAYER = "radar-icons"

        // Lo más cerca que llega el mapa al encuadrar varios puntos (calles y portales a la vista).
        const val MAX_FIT_ZOOM = 16.5
    }
}
