package com.neonnav

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.text.InputType
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.libraries.places.api.net.SearchByTextRequest
import com.google.android.libraries.places.api.net.SearchNearbyRequest
import com.google.android.libraries.places.widget.PlaceDetailsCompactFragment
import com.google.android.libraries.places.widget.PlaceLoadListener
import com.google.android.libraries.places.widget.PlaceSearchFragment
import com.google.android.libraries.places.widget.PlaceSearchFragmentListener
import com.google.android.libraries.places.widget.model.Orientation
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.neonnav.databinding.ActivityMainBinding
import com.neonnav.databinding.ItemPlaceBinding
import com.neonnav.geo.Geo
import com.neonnav.map.MapController
import com.neonnav.map.MapTheme
import com.neonnav.map.PlaceIcons
import com.neonnav.map.RouteOverlays
import com.neonnav.missions.MissionsUi
import com.neonnav.model.Bounds
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.nav.AppSettings
import com.neonnav.nav.BatterySaver
import com.neonnav.nav.ManeuverIcons
import com.neonnav.nav.NavEngine
import com.neonnav.nav.SoundMode
import com.neonnav.nav.PlacesStore
import com.neonnav.net.PhotonGeocoder
import com.neonnav.places.Area
import com.neonnav.places.Areas
import com.neonnav.places.OpeningHours
import com.neonnav.places.Outline
import com.neonnav.places.GooglePlaceSheet
import com.neonnav.places.GooglePlaces
import com.neonnav.places.Place
import com.neonnav.places.PlaceCategories
import com.neonnav.places.PlaceCategory
import com.neonnav.places.PlaceKind
import com.neonnav.places.PlaceSearch
import com.neonnav.util.Format
import com.neonnav.util.GeoUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import java.time.LocalDateTime
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.google.android.libraries.places.api.model.Place as GooglePlace

/** Etiqueta de logcat de las fichas de Google. */
private const val GOOGLE_TAG = "NeonNavGoogle"

/** Pantalla del móvil: mapa a pantalla completa con buscador y paneles tipo HUD. */
class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private var mapController: MapController? = null
    private var searchJob: Job? = null
    private var suppressWatcher = false

    /** Se ha tocado "Añadir casa": el sitio que se elija en el buscador será la casa. */
    private var choosingHome = false
    private var lastState: NavEngine.State? = null
    private var accent = Color.parseColor("#FF4FAE")
    private var cardColor = Color.parseColor("#E6111317")

    // Sitios: los de la última búsqueda, por tipo ("Comida") o por nombre ("spar"), que están en el
    // mapa y en la lista de abajo; y el de la ficha abierta.
    private var placeResults: List<Place> = emptyList()
    private var placeCategory: PlaceCategory? = null
    private var placeQuery: String? = null
    private var placeCenter: LatLon? = null
    // Si son de la zona que se veía o, como ahí no había, los más cercanos.
    private var placeInView = true
    // Con resultados puestos se ha movido el mapa con el dedo: botón "Buscar en esta zona".
    private var searchAreaWanted = false
    private lateinit var resultsBehavior: BottomSheetBehavior<android.widget.LinearLayout>
    // Resultados que hay que encuadrar en el mapa en cuanto la lista de abajo se quede quieta.
    private var pendingFit: List<Place>? = null
    /** Los de [pendingFit] estaban en pantalla al buscar: el mapa solo se mueve si la lista tapa alguno. */
    private var pendingFitInView = false
    private var openedPlace: Place? = null

    /** El sitio de cuya ficha salió la ruta ("Cómo llegar"): su tipo y su número, por si se guarda con la estrella. */
    private var routedPlace: Place? = null
    private var placeJob: Job? = null

    // La zona buscada (Telde, Vecindario, Gran Canaria…): su ficha, su contorno (si ya llegó) y su petición.
    private var openedArea: Area? = null
    private var openedOutline: Outline? = null
    private var areaJob: Job? = null

    // Ficha de Google del sitio abierto (si hay clave): su búsqueda, su identificador y si ya se ve.
    private var googleJob: Job? = null
    private var googlePlaceId: String? = null
    private var googleShown = false

    /**
     * Una búsqueda que enseña la lista de Google: [title] para la cabecera; [pinName] y [pinKind] para
     * sus puntos del mapa (lo que se buscó: "Spar", "Gasolinera"; nada de Google); la petición; si
     * busca solo en la zona que se ve ([inView]: el mapa solo se mueve si la lista tapa alguno); y [fallback], lo
     * siguiente si Google falla o no encuentra nada (sus más cercanos, o lo de OpenStreetMap).
     */
    private class GoogleSearch(
        val title: String,
        val pinName: String,
        val pinKind: PlaceKind,
        val request: Any,
        val inView: Boolean,
        val fallback: () -> Unit,
    )

    /** Dónde buscar: la zona que se ve ([bounds]) y si un punto se ve de verdad en el mapa ([onScreen]). */
    private class SearchView(val bounds: Bounds, val onScreen: (LatLon) -> Boolean)

    /** Una fila del desplegable del buscador: un destino (con estrella si es favorito) o una zona. */
    private class SearchRow(val dest: Destination, val favorite: Boolean = false, val area: Area? = null)

    // La búsqueda cuya lista de Google está en el panel de abajo (si hay clave).
    private var googleSearch: GoogleSearch? = null

    // Misiones: panel, ficha, editor y "misión completada" (ver MissionsUi).
    private lateinit var missionsUi: MissionsUi
    private lateinit var soundMenu: SoundMenu

    /** Galería del sistema para las fotos de las misiones (no pide permisos). */
    private val imagePicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) missionsUi.onImagePicked(uri)
    }

    private val missionsHost = object : MissionsUi.Host {
        override val map: MapController? get() = mapController

        override fun closeOthers() {
            searchJob?.cancel()
            b.searchProgress.isVisible = false
            closePlace()
            closeSearch()
        }

        override fun panelsChanged() {
            updateChips()
            updateMapPadding()
        }

        override fun go(dest: Destination) = selectDestination(dest)

        override fun pickImage() {
            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        override fun openFavorite(f: PlacesStore.Favorite) = showFavorite(f)
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            NavEngine.onPermissionsChanged()
            if (!NavEngine.hasLocationPermission()) {
                toast("Sin permiso de ubicación no puedo guiarte")
            }
        }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (missionsUi.handleBack()) return
            when {
                b.placeCard.isVisible -> closePlace()
                b.resultsContainer.isVisible || b.searchInput.hasFocus() -> closeSearch()
                // Con la lista de resultados abajo, "atrás" quita la búsqueda (como la X).
                b.resultsHost.isVisible -> clearSearch()
                NavEngine.state.value is NavEngine.State.Preview -> NavEngine.cancelPreview()
                // Durante la navegación "atrás" no la corta: la app sigue guiando en segundo plano.
                NavEngine.state.value is NavEngine.State.Navigating -> moveTaskToBack(true)
                else -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        // Fichas de Google: solo si al compilar se puso una clave. Antes de super, que al volver a crear la
        // pantalla trae las que hubiera.
        GooglePlaces.init(this)
        App.refreshGoogleFavorites(this)
        MapLibre.getInstance(this)
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Tras girar la pantalla la tarjeta del sitio y los resultados no vuelven, así que sus piezas
        // de Google (ficha y lista) tampoco.
        if (savedInstanceState != null) {
            for (id in listOf(R.id.googlePlace, R.id.googleResults)) {
                supportFragmentManager.findFragmentById(id)?.let {
                    supportFragmentManager.beginTransaction().remove(it).commitNow()
                }
            }
        }
        missionsUi = MissionsUi(this, b, missionsHost)

        ViewCompat.setOnApplyWindowInsetsListener(b.overlay) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, max(bars.bottom, ime.bottom))
            insets
        }
        b.overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateMapPadding() }

        b.mapView.onCreate(savedInstanceState)
        // El mapa coge el foco al buscar con Intro. Si esa tecla llega de un teclado físico, Android
        // pinta sobre la vista con el foco un velo claro, y aclaraba el mapa entero (con un marco más
        // oscuro en los bordes al abrir una ficha). El mapa se maneja tocando: sin velo.
        b.mapView.defaultFocusHighlightEnabled = false
        com.neonnav.map.FrameStats.attach(this, b.mapView, "movil")
        b.mapView.getMapAsync { map ->
            // Para MapLibre, Intro es "acercar" si el mapa tiene el foco. Al buscar con Intro se cierra
            // el buscador y el foco pasa al mapa, que recibía la tecla al soltarse: se acercaba y dejaba
            // de seguirte. Aquí el mapa se maneja tocando, así que esas teclas no le llegan.
            b.mapView.setOnKeyListener { _, keyCode, _ ->
                keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
            }
            val controller = MapController(this, map, b.mapView, isCar = false)
            mapController = controller
            controller.onFollowChanged = { following -> b.btnRecenter.alpha = if (following) 0.6f else 1f }
            // Con resultados en el mapa, al moverlo con el dedo sale "Buscar en esta zona" (como en Google Maps).
            controller.onUserMoved = {
                if (hasPlaceResults() && !searchAreaWanted) {
                    searchAreaWanted = true
                    updateChips()
                }
            }
            b.btnRecenter.alpha = if (controller.following) 0.6f else 1f
            controller.applyTheme(NavEngine.currentTheme())
            controller.setMissions(NavEngine.missions.all())
            controller.setSavedSpots(NavEngine.places.home.value, NavEngine.parkedNow())
            controller.setSideMissions(NavEngine.places.favoritesFlow.value)
            controller.setNorthEnabled(AppSettings.northBadge.value)
            controller.setSnow(AppSettings.christmasSnow.value)
            controller.setFrost(AppSettings.christmasFrost.value)
            controller.render(NavEngine.state.value)
            NavEngine.location.value?.let { controller.onLocation(it) }
            map.addOnMapLongClickListener { latLng ->
                onMapLongPress(latLng)
                true
            }
            map.addOnMapClickListener { latLng ->
                // (El punto rosa del borde se toca solo: es una vista encima del mapa.)
                // Eligiendo el sitio de una misión, tocar el mapa no abre nada.
                if (missionsUi.fullScreen) return@addOnMapClickListener false
                val idle = NavEngine.state.value is NavEngine.State.Idle
                val spot = if (idle) controller.savedSpotAt(latLng) else null
                val mission = if (idle && spot == null) controller.missionAt(latLng) else null
                val side = if (idle && spot == null && mission == null) controller.sideMissionAt(latLng) else null
                val place = if (idle && spot == null && mission == null && side == null) controller.placeAt(latLng) else null
                when {
                    spot != null -> {
                        goToSpot(spot)
                        true
                    }
                    mission != null -> {
                        missionsUi.open(mission)
                        true
                    }
                    side != null -> {
                        showFavorite(side)
                        true
                    }
                    place != null -> {
                        openPlace(place)
                        true
                    }
                    missionsUi.cardOpen || missionsUi.drawerOpen -> {
                        missionsUi.closeCard()
                        missionsUi.closeDrawer()
                        true
                    }
                    b.placeCard.isVisible -> {
                        closePlace()
                        true
                    }
                    b.resultsContainer.isVisible || b.searchInput.hasFocus() -> {
                        closeSearch()
                        false
                    }
                    else -> false
                }
            }
            updateMapPadding()
        }

        setupSearch()
        setupButtons()
        setupPlaces()
        missionsUi.setup()
        applyHudTheme(NavEngine.currentTheme())
        onBackPressedDispatcher.addCallback(this, backCallback)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { NavEngine.state.collect { renderState(it) } }
                launch { NavEngine.location.filterNotNull().collect { mapController?.onLocation(it) } }
                launch { NavEngine.radarList.collect { mapController?.showRadars() } }
                launch { NavEngine.gpsLost.collect { (NavEngine.state.value as? NavEngine.State.Navigating)?.let(::bindBanner) } }
                launch { combine(BatterySaver.cutsGps, NavEngine.inCar) { _, _ -> }.collect { updateSaverNotice() } }
                launch {
                    NavEngine.missions.missions.collect { list ->
                        mapController?.setMissions(list)
                        missionsUi.onMissionsChanged(list)
                        // Si el destino de la ruta acaba de hacerse misión (o dejar de serlo), su panel lo refleja.
                        rebindPanel()
                    }
                }
                // Las misiones secundarias (los favoritos), en el mapa en cuanto se guardan o se quitan.
                launch { NavEngine.places.favoritesFlow.collect { mapController?.setSideMissions(it) } }
                // La N del norte, si no se ha quitado en Ajustes (también al volver de allí).
                launch { AppSettings.northBadge.on.collect { mapController?.setNorthEnabled(it) } }
                // La nieve y la escarcha de Navidad, igual.
                launch { AppSettings.christmasSnow.on.collect { mapController?.setSnow(it) } }
                launch { AppSettings.christmasFrost.on.collect { mapController?.setFrost(it) } }
                launch {
                    // La casa y los vehículos aparcados (menos el que llevas ahora).
                    combine(NavEngine.places.home, NavEngine.parkedVehicles) { home, parked -> home to parked }.collect { (home, parked) ->
                        mapController?.setSavedSpots(home, parked)
                        rebindPanel()
                    }
                }
                launch {
                    NavEngine.themeId.collect {
                        val theme = NavEngine.currentTheme()
                        mapController?.applyTheme(theme)
                        applyHudTheme(theme)
                    }
                }
                launch {
                    NavEngine.sound.collect { mode ->
                        b.btnSound.setImageResource(mode.icon)
                        b.btnSound.contentDescription = getString(R.string.sound, mode.title)
                    }
                }
            }
        }

        if (savedInstanceState == null) {
            requestNeededPermissions()
            handleIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    // El GPS, solo mientras la app está delante (desde Android 10, con la pantalla dividida también lo
    // está): si se abre con el móvil bloqueado y se queda detrás de la pantalla de bloqueo, arrancada pero
    // sin verse, no lo usa. Al navegar, NavEngine lo sigue usando igualmente.
    private val gpsWhileResumed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** El ahorro de batería también se quita y se pone desde la cortina, sin salir de aquí. */
    private val saverChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            BatterySaver.refresh()
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, saverChanges, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        // La nieve y la escarcha salen y se van solas con la Navidad, aunque la app siga abierta de un día para otro.
        AppSettings.refreshSeason()
        b.mapView.onStart()
        if (!gpsWhileResumed) NavEngine.acquireLocation("phone")
    }

    override fun onResume() {
        super.onResume()
        b.mapView.onResume()
        if (gpsWhileResumed) NavEngine.acquireLocation("phone")
    }

    override fun onPause() {
        if (gpsWhileResumed) NavEngine.releaseLocation("phone")
        b.mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        unregisterReceiver(saverChanges)
        soundMenu.close()
        if (!gpsWhileResumed) NavEngine.releaseLocation("phone")
        b.mapView.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        b.mapView.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        b.mapView.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        // Primero el controlador (para su animación) y después el mapa.
        mapController?.destroy()
        mapController = null
        b.mapView.onDestroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Permisos e intents

    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (!NavEngine.hasLocationPermission()) {
            needed += Manifest.permission.ACCESS_FINE_LOCATION
            needed += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
    }

    /** Enlaces "geo:" de otras apps (compartir ubicación, contactos, WhatsApp...). */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        when (val target = GeoUri.parse(intent.data)) {
            is GeoUri.Target.Coords -> selectDestination(target.destination)
            is GeoUri.Target.Query -> {
                setSearchText(target.text)
                searchJob?.cancel()
                searchJob = lifecycleScope.launch { runSearch(target.text, autoPickFirst = true) }
            }
            null -> Unit
        }
    }

    // ---------------------------------------------------------------- Búsqueda

    private fun setupSearch() {
        b.searchInput.doAfterTextChanged { text ->
            if (suppressWatcher) return@doAfterTextChanged
            val q = text?.toString()?.trim().orEmpty()
            b.btnClearSearch.isVisible = q.isNotEmpty()
            // Al escribir otra cosa, fuera los resultados de la búsqueda anterior.
            if (hasPlaceResults() && q != resultsLabel()) clearPlaces()
            searchJob?.cancel()
            if (q.length < 2) {
                b.searchProgress.isVisible = false
                if (b.searchInput.hasFocus()) showSaved() else hideResults()
                return@doAfterTextChanged
            }
            searchJob = lifecycleScope.launch {
                delay(450)
                runSearch(q, autoPickFirst = false)
            }
        }
        b.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val q = b.searchInput.text?.toString()?.trim().orEmpty()
                val category = PlaceCategories.exact(q)
                if (category != null) {
                    searchCategory(category)
                } else if (q.isNotEmpty() && !choosingHome) {
                    // Una zona (municipio, pueblo, isla…) o todos los sitios con ese nombre en la que se ve.
                    searchText(q)
                } else if (q.isNotEmpty()) {
                    searchJob?.cancel()
                    searchJob = lifecycleScope.launch { runSearch(q, autoPickFirst = false) }
                }
                hideKeyboard()
                true
            } else {
                false
            }
        }
        b.searchInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                missionsUi.closeCard()
                missionsUi.closeDrawer()
            } else {
                stopChoosingHome()
            }
            if (hasFocus && b.searchInput.text.isNullOrBlank()) showSaved()
            updateChips()
        }
        b.btnClearSearch.setOnClickListener { clearSearch() }
    }

    /** La X del buscador (y la de la lista de resultados): fuera la búsqueda, sus sitios y su ruta. */
    private fun clearSearch() {
        searchJob?.cancel()
        b.searchProgress.isVisible = false
        clearPlaces()
        closePlace()
        setSearchText("")
        if (NavEngine.state.value is NavEngine.State.Preview) NavEngine.cancelPreview()
        if (b.searchInput.hasFocus()) showSaved() else hideResults()
    }

    /**
     * Las sugerencias mientras se escribe (Photon). Con [nearbyRow], arriba va la fila para ver en
     * el mapa todos los sitios de la zona que se llaman así.
     */
    private suspend fun runSearch(query: String, autoPickFirst: Boolean, nearbyRow: Boolean = true) {
        b.searchProgress.isVisible = true
        try {
            // "comida", "gasolinera"…: arriba, el botón para buscar ese tipo de sitio en la zona.
            val category = if (autoPickFirst) null else PlaceCategories.mentioned(query)
            // Antes lo de la zona que se ve (sin mapa todavía, lo de alrededor de ti).
            val near = searchView()?.bounds?.center ?: NavEngine.currentLatLon()
            val hits = suggestions(query, near, limit = if (category != null) 5 else 6)
            val named = query.takeIf { nearbyRow && category == null && !choosingHome }
            if (autoPickFirst && hits.isNotEmpty()) {
                selectDestination(hits.first().destination)
            } else if (hits.isEmpty() && category == null) {
                showMessage("Sin resultados para \"$query\"")
            } else {
                // La zona que es justo lo escrito ("telde", "las palmas"), la primera de todas.
                val area = if (choosingHome) null else pickArea(query, hits, near)
                val rows = hits.map { SearchRow(it.destination, area = it.area) }
                val first = rows.firstOrNull { area != null && it.area?.key == area.key }
                showRows(rows.filter { it !== first }, category, nameQuery = named, first = first)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showMessage("No se pudo buscar. ¿Hay conexión a internet?")
        } finally {
            b.searchProgress.isVisible = false
        }
    }

    /**
     * Las sugerencias de Photon para lo escrito, las de cerca de [near] antes. Con "provincia de…",
     * "isla de…" se pide también sin esas palabras (ver [Areas.queries]).
     */
    private suspend fun suggestions(query: String, near: LatLon?, limit: Int): List<PhotonGeocoder.Hit> =
        Areas.queries(query)
            .flatMap { PhotonGeocoder.searchHits(it, near, limit) }
            .distinctBy { it.area?.key ?: "${it.destination.name}@${it.destination.lat},${it.destination.lon}" }

    /** La zona que es justo lo escrito, si la hay entre [hits] (ver [Areas.pick]). */
    private fun pickArea(query: String, hits: List<PhotonGeocoder.Hit>, near: LatLon?): Area? =
        Areas.pick(query, hits.mapNotNull { it.area }, near, best = hits.firstOrNull()?.area)

    /** Si lo escrito es una zona (reutiliza las sugerencias que ya llegaron al escribir). */
    private suspend fun findArea(query: String, near: LatLon?): Area? =
        pickArea(query, suggestions(query, near, limit = 6), near)

    /** Casa, vehículos aparcados, favoritos y recientes cuando el buscador está vacío. */
    private fun showSaved() {
        if (choosingHome) {
            showMessage("Escribe la dirección de tu casa y elígela en la lista. También puedes mantener pulsado el mapa sobre ella y tocar la casa del panel.")
            return
        }
        // Siete filas como mucho: la casa (o "Añadir casa"), los vehículos aparcados, y favoritos y recientes.
        val room = (6 - NavEngine.parkedNow().size).coerceAtLeast(2)
        val favorites = NavEngine.places.favorites().take(min(4, room))
        val recents = NavEngine.places.recents().filterNot { r -> favorites.any { it.sameSpot(r) } }
        val rows = favorites.map { SearchRow(it, favorite = true) } + recents.take(room - favorites.size).map { SearchRow(it) }
        showRows(rows, withSpots = true)
    }

    private fun showRows(
        rows: List<SearchRow>,
        category: PlaceCategory? = null,
        withSpots: Boolean = false,
        nameQuery: String? = null,
        first: SearchRow? = null,
    ) {
        val container = b.resultsContainer
        container.removeAllViews()
        if (withSpots) addSpotRows(container)
        first?.let { addRow(container, it) }
        if (nameQuery != null) {
            addIconRow(container, R.drawable.ic_search, "Buscar «$nameQuery» en esta zona", "Los que se ven en el mapa") {
                searchNamed(nameQuery)
            }
        }
        if (category != null) {
            val row = ItemPlaceBinding.inflate(layoutInflater, container, false)
            row.title.text = "${category.title} en esta zona"
            row.subtitle.text = "Los que se ven en el mapa"
            setKindIcon(row.icon, category.kind)
            row.root.setOnClickListener { searchCategory(category) }
            container.addView(row.root)
        }
        rows.forEach { addRow(container, it) }
        container.isVisible = true
        updateChips()
    }

    /** Una sugerencia, un favorito o un reciente. Una zona se abre con su contorno (eligiendo casa, no). */
    private fun addRow(container: ViewGroup, r: SearchRow) {
        val row = ItemPlaceBinding.inflate(layoutInflater, container, false)
        row.title.text = r.dest.name
        row.subtitle.text = r.dest.address
        row.subtitle.isVisible = r.dest.address.isNotBlank()
        row.icon.setImageResource(
            when {
                r.area != null -> R.drawable.ic_area
                r.favorite -> R.drawable.ic_star
                else -> R.drawable.ic_place
            },
        )
        row.icon.imageTintList = ColorStateList.valueOf(accent)
        row.root.setOnClickListener {
            val area = r.area
            if (area != null && !choosingHome) showArea(area) else selectDestination(r.dest)
        }
        container.addView(row.root)
    }

    /** Arriba de la lista: la casa (o "Añadir casa") y los vehículos aparcados. */
    private fun addSpotRows(container: ViewGroup) {
        val home = NavEngine.places.home.value
        if (home != null) {
            addIconRow(container, R.drawable.ic_home, home.name, home.address) { selectDestination(home) }
        } else {
            addIconRow(container, R.drawable.ic_home_border, "Añadir casa", "Para verla en el mapa e ir con un toque") { startChoosingHome() }
        }
        for (p in NavEngine.parkedNow()) {
            val spot = p.destination()
            addIconRow(container, if (p.kind == PlaceKind.MOTO) R.drawable.ic_moto else R.drawable.ic_car, spot.name, spot.address) { selectDestination(spot) }
        }
    }

    private fun addIconRow(container: ViewGroup, icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
        val row = ItemPlaceBinding.inflate(layoutInflater, container, false)
        row.title.text = title
        row.subtitle.text = subtitle
        row.subtitle.isVisible = subtitle.isNotBlank()
        row.icon.setImageResource(icon)
        row.icon.imageTintList = ColorStateList.valueOf(accent)
        row.root.setOnClickListener { onClick() }
        container.addView(row.root)
    }

    private fun showMessage(text: String) {
        val container = b.resultsContainer
        container.removeAllViews()
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#CCFFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            val pad = dp(12)
            setPadding(0, pad, 0, pad)
        }
        container.addView(tv)
        container.isVisible = true
        updateChips()
    }

    private fun hideResults() {
        b.resultsContainer.removeAllViews()
        b.resultsContainer.isVisible = false
        updateChips()
    }

    private fun closeSearch() {
        hideResults()
        hideKeyboard()
        b.searchInput.clearFocus()
    }

    private fun setSearchText(text: String) {
        suppressWatcher = true
        b.searchInput.setText(text)
        b.searchInput.setSelection(text.length)
        suppressWatcher = false
        b.btnClearSearch.isVisible = text.isNotEmpty()
    }

    private fun selectDestination(dest: Destination) {
        // Elegido tras "Añadir casa": se guarda como casa y la ruta va ya a "Casa".
        val asHome = choosingHome
        stopChoosingHome()
        searchJob?.cancel()
        b.searchProgress.isVisible = false
        closeSearch()
        val target = if (asHome) {
            NavEngine.places.setHome(dest)
            toast("Casa guardada")
            NavEngine.places.home.value ?: dest
        } else {
            dest
        }
        setSearchText(target.name)
        NavEngine.preview(target)
    }

    /** "Añadir casa": el buscador pasa a pedir la dirección de la casa. */
    private fun startChoosingHome() {
        choosingHome = true
        b.searchInput.setHint(R.string.home_search_hint)
        setSearchText("")
        b.searchInput.requestFocus()
        getSystemService(InputMethodManager::class.java)?.showSoftInput(b.searchInput, InputMethodManager.SHOW_IMPLICIT)
        showSaved()
    }

    private fun stopChoosingHome() {
        if (!choosingHome) return
        choosingHome = false
        b.searchInput.setHint(R.string.search_hint)
    }

    /** Tocar la casa o un vehículo aparcado en el mapa (ver MapController.savedSpotAt): la ruta hasta ahí. */
    private fun goToSpot(key: String) {
        val dest = if (key == PlacesStore.HOME_SPOT) {
            NavEngine.places.home.value
        } else {
            NavEngine.parkedNow().firstOrNull { it.key == key }?.destination()
        } ?: return
        selectDestination(dest)
    }

    /** Mantener pulsado el mapa: ruta hasta ese punto. */
    private fun onMapLongPress(latLng: LatLng) {
        if (NavEngine.state.value is NavEngine.State.Navigating || missionsUi.fullScreen) return
        closeSearch()
        val lat = latLng.latitude
        val lon = latLng.longitude
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            b.searchProgress.isVisible = true
            val named = try {
                withTimeoutOrNull(4000) { PhotonGeocoder.reverse(LatLon(lat, lon)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } finally {
                b.searchProgress.isVisible = false
            }
            val dest = Destination(
                name = named?.name ?: "Punto del mapa",
                address = named?.address?.takeIf { it.isNotBlank() } ?: GeoUri.coordsText(lat, lon),
                lat = lat,
                lon = lon,
            )
            setSearchText(dest.name)
            NavEngine.preview(dest)
        }
    }

    // ---------------------------------------------------------------- Sitios (comida, gasolineras…)

    private fun setupPlaces() {
        PlaceCategories.quick.forEach { category ->
            val chip = layoutInflater.inflate(R.layout.item_chip, b.chipsRow, false) as MaterialButton
            chip.text = category.title
            chip.tag = category
            chip.setOnClickListener { searchCategory(category) }
            b.chipsRow.addView(chip)
        }
        b.btnPlaceClose.setOnClickListener { closePlace() }
        // La estrella de la ficha: el sitio a favoritos, que son las misiones secundarias del panel de misiones.
        b.btnPlaceFavorite.setOnClickListener {
            val place = openedPlace ?: return@setOnClickListener
            toggleFavorite(place.toDestination(), place.kind, place.osmKey()) { openedPlace?.let { bindPlaceFavorite(it) } }
        }
        b.btnPlaceGo.setOnClickListener {
            // Una zona: la ruta a su centro.
            val dest = openedArea?.toDestination() ?: openedPlace?.toDestination() ?: return@setOnClickListener
            routedPlace = if (openedArea == null) openedPlace else null
            closePlace()
            selectDestination(dest)
        }
        b.btnSearchArea.setOnClickListener { searchThisArea() }
        b.btnPlaceCall.setOnClickListener {
            openedPlace?.phone?.let { open(Uri.parse("tel:" + it.replace(" ", "")), Intent.ACTION_DIAL) }
        }
        b.btnPlaceWeb.setOnClickListener { openedPlace?.website?.let { open(Uri.parse(it)) } }
        // Reseñas y fotos: la ficha completa de Google si hay clave; si no, Google Maps (OpenStreetMap no tiene).
        b.btnPlaceReviews.setOnClickListener { openedPlace?.let { openReviews(it) } }
        setupResultsList()
        updateChips()
    }

    /**
     * La lista de resultados de abajo: se arrastra (o se toca su cabecera) para recogerla, y entonces
     * solo queda la cabecera; abierta ocupa como mucho media pantalla y se desplaza por dentro.
     */
    private fun setupResultsList() {
        resultsBehavior = BottomSheetBehavior.from(b.resultsSheet)
        resultsBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(sheet: View, newState: Int) {
                // Quieta: el mapa (y sus botones) se ajustan a lo que tapa, y se encuadran los resultados nuevos.
                if (newState == BottomSheetBehavior.STATE_EXPANDED || newState == BottomSheetBehavior.STATE_COLLAPSED) {
                    updateMapPadding()
                    fitPendingResults()
                }
            }

            override fun onSlide(sheet: View, slideOffset: Float) = Unit
        })
        b.resultsHeader.setOnClickListener {
            resultsBehavior.state = if (resultsBehavior.state == BottomSheetBehavior.STATE_EXPANDED) {
                BottomSheetBehavior.STATE_COLLAPSED
            } else {
                BottomSheetBehavior.STATE_EXPANDED
            }
        }
        b.btnResultsClose.setOnClickListener { clearSearch() }
        b.resultsHeader.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (resultsBehavior.peekHeight != v.bottom) v.post { resultsBehavior.peekHeight = v.bottom }
        }
        // Al girar la pantalla, el alto máximo se recalcula.
        b.overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val max = resultsMaxHeight()
            if (max > 0 && resultsBehavior.maxHeight != max) {
                resultsBehavior.maxHeight = max
                b.overlay.post { b.resultsSheet.requestLayout() }
            }
        }
    }

    /**
     * Dónde buscar, como en Google Maps: lo que se ve del mapa, debajo del buscador y sin los paneles
     * de abajo (el teclado y la ficha no cuentan: se van al buscar). Sin mapa todavía, 1,5 km
     * alrededor de ti.
     */
    private fun searchView(): SearchView? {
        val controller = mapController
        if (controller != null && b.overlay.height > 0) {
            val top = topCover() + dp(8)
            val bottom = bottomCover(forSearch = true) + dp(8)
            controller.visibleBounds(top, bottom)?.let { box ->
                return SearchView(box) { p -> controller.isOnScreen(p, top, bottom) }
            }
        }
        val here = NavEngine.currentLatLon() ?: return null
        val box = Bounds.around(here, 1500.0)
        return SearchView(box, box::contains)
    }

    /**
     * Pulsar Buscar con un texto: si es una zona (municipio, pueblo, barrio, isla, provincia…), la
     * zona con su contorno; si no, todos los sitios que se llaman así en la zona que se ve.
     */
    private fun searchText(query: String) {
        // Lo que se ve ahora, antes de que se vaya el teclado.
        val view = searchView()
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            b.searchProgress.isVisible = true
            val area = try {
                withTimeoutOrNull(5000) { findArea(query, view?.bounds?.center ?: NavEngine.currentLatLon()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } finally {
                b.searchProgress.isVisible = false
            }
            if (area != null) showArea(area) else searchNamed(query, view)
        }
    }

    /** "Buscar en esta zona": la misma búsqueda otra vez, en lo que se ve ahora. */
    private fun searchThisArea() {
        val view = searchView() ?: return
        val category = placeCategory
        val query = placeQuery
        when {
            category != null -> searchCategory(category, view)
            query != null -> searchNamed(query, view)
        }
    }

    /** Busca sitios de ese tipo en la zona que se ve; si allí no hay ninguno, los más cercanos. */
    private fun searchCategory(category: PlaceCategory, view: SearchView? = searchView()) {
        if (view == null) {
            toast("Todavía no sé dónde buscar")
            return
        }
        searchJob?.cancel()
        missionsUi.closeCard()
        missionsUi.closeDrawer()
        closePlace()
        closeSearch()
        setSearchText(category.title)
        val request = GooglePlaces.categoryRequestIn(category, view.bounds)
        if (request != null && GooglePlaces.usableNow(NavEngine.currentSpeed())) {
            val center = view.bounds.center
            // Si en la zona Google no tiene ninguno: sus más cercanos (y si tampoco, OpenStreetMap).
            val nearest = {
                val wide = GooglePlaces.nearbyRequest(GooglePlaces.typesFor(category).orEmpty(), center, view.bounds.halfWidthMeters)
                val search = GoogleSearch(category.title, category.kind.label, category.kind, wide, inView = false) {
                    searchCategoryOsm(category, view)
                }
                showGoogleResults(search, category, null, center)
            }
            val search = GoogleSearch(category.title, category.kind.label, category.kind, request, inView = true, fallback = nearest)
            showGoogleResults(search, category, null, center)
        } else {
            searchCategoryOsm(category, view)
        }
    }

    /** Los sitios de ese tipo en OpenStreetMap (sin clave de Google, yendo en coche o si Google falla). */
    private fun searchCategoryOsm(category: PlaceCategory, view: SearchView) {
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            b.searchProgress.isVisible = true
            try {
                val found = PlaceSearch.nearbyIn(category, view.bounds, view.onScreen)
                if (found.places.isEmpty()) {
                    clearPlaces()
                    showMessage("No hay ${category.title.lowercase()} por esta zona")
                } else {
                    showPlaceResults(sortedFor(found.places, view), category, null, view.bounds.center, found.inView)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("No se pudo buscar. ¿Hay conexión a internet?")
            } finally {
                b.searchProgress.isVisible = false
            }
        }
    }

    /**
     * Todos los sitios que se llaman así ("sakura") en la zona que se ve: en el mapa y en la lista de
     * abajo, sin mover el mapa (salvo lo justo si la lista tapa alguno), como en Google Maps. Si
     * allí no hay ninguno, los más cercanos (y el
     * mapa va a ellos); si tampoco, las sugerencias de siempre (sitios más lejanos, ciudades…).
     */
    private fun searchNamed(query: String, view: SearchView? = searchView()) {
        if (view == null) {
            toast("Todavía no sé dónde buscar")
            return
        }
        searchJob?.cancel()
        missionsUi.closeCard()
        missionsUi.closeDrawer()
        closePlace()
        closeSearch()
        setSearchText(query)
        if (GooglePlaces.usableNow(NavEngine.currentSpeed())) {
            val title = query.replaceFirstChar { it.titlecase() }
            val center = view.bounds.center
            // Si en la zona Google no tiene ninguno: sus más cercanos (y si tampoco, OpenStreetMap).
            val nearest = {
                val wide = GooglePlaces.textRequest(query, center, view.bounds.halfWidthMeters)
                val search = GoogleSearch(title, title, PlaceKind.OTHER, wide, inView = false) { searchNamedOsm(query, view) }
                showGoogleResults(search, null, query, center)
            }
            val search = GoogleSearch(title, title, PlaceKind.OTHER, GooglePlaces.textRequestIn(query, view.bounds), inView = true, fallback = nearest)
            showGoogleResults(search, null, query, center)
        } else {
            searchNamedOsm(query, view)
        }
    }

    /** Los sitios con ese nombre en OpenStreetMap (sin clave de Google, yendo en coche o si Google falla). */
    private fun searchNamedOsm(query: String, view: SearchView) {
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            b.searchProgress.isVisible = true
            try {
                val found = PlaceSearch.namedIn(query, view.bounds, view.onScreen)
                if (found.places.isEmpty()) {
                    clearPlaces()
                    runSearch(query, autoPickFirst = false, nearbyRow = false)
                } else {
                    showPlaceResults(sortedFor(found.places, view), null, query, view.bounds.center, found.inView)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("No se pudo buscar. ¿Hay conexión a internet?")
            } finally {
                b.searchProgress.isVisible = false
            }
        }
    }

    /** Del más cercano al más lejano: a ti si estás en la zona que se ve; si no, a su centro. */
    private fun sortedFor(list: List<Place>, view: SearchView): List<Place> {
        val from = NavEngine.currentLatLon()?.takeIf { view.bounds.contains(it) } ?: view.bounds.center
        return list.sortedBy { Geo.distance(from, it.latLon) }
    }

    /**
     * Los resultados de una búsqueda, por tipo o por nombre: todos en el mapa y en la lista de abajo.
     * Si son de la zona que se ve ([inView]), el mapa se queda como está; si no, va a ellos.
     */
    private fun showPlaceResults(list: List<Place>, category: PlaceCategory?, query: String?, center: LatLon, inView: Boolean) {
        removeGoogleList()
        placeResults = list
        placeCategory = category
        placeQuery = query
        placeCenter = center
        placeInView = inView
        searchAreaWanted = false
        mapController?.setPlaces(list)
        fillResultsList(list)
        // Su alto máximo, antes de que aparezca: si no, la primera vez sale a pantalla completa.
        resultsMaxHeight().takeIf { it > 0 }?.let { resultsBehavior.maxHeight = it }
        resultsBehavior.state = BottomSheetBehavior.STATE_EXPANDED
        updateChips()
        when {
            list.size == 1 -> {
                // Uno solo: su ficha directamente (al cerrarla queda la lista con él).
                pendingFit = null
                openPlace(list.first())
            }
            else -> {
                // Se encuadran con la lista ya colocada, para que queden todos por encima de ella. Si
                // estaban en pantalla al buscar, el mapa solo se mueve si la lista tapa alguno.
                pendingFit = list
                pendingFitInView = inView
                b.overlay.doOnNextLayout { b.overlay.post { fitPendingResults() } }
            }
        }
    }

    /** Encuadra en el mapa los resultados recién buscados, si la lista de abajo ya está quieta. */
    private fun fitPendingResults() {
        val list = pendingFit ?: return
        val state = resultsBehavior.state
        // Si aún se mueve, ya lo hará el aviso de que ha parado (ver setupResultsList).
        if (state == BottomSheetBehavior.STATE_SETTLING || state == BottomSheetBehavior.STATE_DRAGGING) return
        pendingFit = null
        if (placeResults !== list) return
        updateMapPadding()
        if (pendingFitInView) mapController?.revealPlaces(list) else mapController?.showPlaces(list, null)
    }

    /** Media pantalla, sin contar las barras del sistema ni el teclado. */
    private fun resultsMaxHeight(): Int {
        val bars = ViewCompat.getRootWindowInsets(b.overlay)?.getInsets(WindowInsetsCompat.Type.systemBars())
        val usable = b.overlay.height - (bars?.top ?: b.overlay.paddingTop) - (bars?.bottom ?: 0) - dp(12)
        return (usable * 0.5f).roundToInt()
    }

    /** La lista de abajo: todos los resultados, del más cercano al más lejano, con su dirección. */
    private fun fillResultsList(list: List<Place>) {
        val from = NavEngine.currentLatLon() ?: placeCenter
        b.resultsTitle.text = placeCategory?.title ?: placeQuery?.replaceFirstChar { it.titlecase() }.orEmpty()
        b.resultsCount.text = countText(list.size, placeInView)
        val container = b.resultsList
        container.removeAllViews()
        list.forEach { place ->
            val row = ItemPlaceBinding.inflate(layoutInflater, container, false)
            row.title.text = place.name
            row.subtitle.maxLines = 2
            row.subtitle.text = listOf(placeLine(place, from, withStatus = true), place.address)
                .filter { it.isNotBlank() }
                .joinToString("\n")
            setKindIcon(row.icon, place.kind)
            row.root.setOnClickListener { openPlace(place) }
            container.addView(row.root)
        }
        b.resultsScroll.scrollTo(0, 0)
    }

    /** "3 sitios en esta zona" o, si en ella no había ninguno, "Ninguno a la vista · los 3 más cercanos". */
    private fun countText(n: Int, inView: Boolean): String = when {
        inView -> (if (n == 1) "1 sitio" else "$n sitios") + " en esta zona"
        n == 1 -> "Ninguno a la vista · el más cercano"
        else -> "Ninguno a la vista · los $n más cercanos"
    }

    /** Lo que se buscó: el tipo ("Comida") o el nombre ("spar"). */
    private fun resultsLabel(): String? = placeCategory?.title ?: placeQuery

    /** "Restaurante · italiana · 350 m · Abierto". */
    private fun placeLine(place: Place, from: LatLon?, withStatus: Boolean): String {
        val parts = mutableListOf(place.subtitle)
        from?.let { parts += Format.distance(Geo.distance(it, place.latLon)) }
        if (withStatus) {
            when (place.openingHours?.let { OpeningHours.status(it, LocalDateTime.now()) }) {
                is OpeningHours.Status.Open -> parts += "Abierto"
                is OpeningHours.Status.Closed -> parts += "Cerrado"
                null -> Unit
            }
        }
        return parts.joinToString(" · ")
    }

    /** El icono del tipo de sitio, con el estilo del tema (se marca para redibujarlo si cambia el tema). */
    private fun setKindIcon(view: android.widget.ImageView, kind: com.neonnav.places.PlaceKind, theme: MapTheme = NavEngine.currentTheme()) {
        view.tag = kind
        view.imageTintList = null
        view.setImageBitmap(PlaceIcons.bitmap(this, theme, kind))
    }

    /** Abre la ficha de un sitio y, si hace falta, pide sus datos (horario, teléfono, web…). */
    private fun openPlace(place: Place) {
        if (NavEngine.state.value !is NavEngine.State.Idle) return
        clearArea()
        searchJob?.cancel()
        b.searchProgress.isVisible = false
        missionsUi.closeCard()
        missionsUi.closeDrawer()
        hideResults()
        hideKeyboard()
        b.searchInput.clearFocus()
        openedPlace = place
        resetGooglePlace()
        mapController?.setSelectedPlace(place)
        mapController?.focusPlace(place)
        val googleId = place.googleId
        if (googleId != null) {
            // Un resultado de la lista de Google: su ficha es la de Google.
            placeJob?.cancel()
            val usable = GooglePlaces.usableNow(NavEngine.currentSpeed())
            bindGoogleResult(place, loading = usable)
            b.placeCard.isVisible = true
            updateChips()
            updateMapPadding()
            refocusAfterCardLayout(place)
            if (usable) showGooglePlace(googleId)
            return
        }
        val needsDetails = !place.detailed && place.osmId != null
        bindPlace(place, loading = needsDetails)
        b.placeCard.isVisible = true
        updateChips()
        updateMapPadding()
        loadGooglePlace(place)
        placeJob?.cancel()
        if (needsDetails) {
            placeJob = lifecycleScope.launch {
                val full = try {
                    PlaceSearch.details(place)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (openedPlace?.key != place.key) return@launch
                if (full != null) openedPlace = full
                bindPlace(full ?: place, loading = false)
            }
        }
    }

    private fun bindPlace(place: Place, loading: Boolean) {
        b.placeName.text = place.name
        b.placeKind.text = placeLine(place, NavEngine.currentLatLon(), withStatus = false)
        setKindIcon(b.placeIcon, place.kind)
        val hours = place.openingHours
        val status = hours?.let { OpeningHours.status(it, LocalDateTime.now()) }
        when (status) {
            is OpeningHours.Status.Open -> {
                b.placeStatus.text = "Abierto ahora" + (status.closes?.let { " · cierra a las $it" } ?: " · 24 horas")
                b.placeStatus.setTextColor(Color.parseColor("#5BE38F"))
            }
            is OpeningHours.Status.Closed -> {
                b.placeStatus.text = "Cerrado" + (status.opens?.let { " · abre $it" } ?: "")
                b.placeStatus.setTextColor(Color.parseColor("#FF7A7A"))
            }
            null -> b.placeStatus.text = ""
        }
        // Si se ve la ficha de Google, el horario y la dirección son los suyos.
        b.placeStatus.isVisible = status != null && !googleShown
        b.placeHours.text = hours?.let { "Horario: " + OpeningHours.pretty(it) }.orEmpty()
        b.placeHours.isVisible = hours != null && !googleShown
        b.placeAddress.text = place.address
        b.placeAddress.isVisible = place.address.isNotBlank() && !googleShown
        b.placeLoading.isVisible = loading
        b.btnPlaceCall.isVisible = place.phone != null
        b.btnPlaceWeb.isVisible = place.website != null
        b.btnPlaceReviews.isVisible = true
        bindPlaceFavorite(place)
    }

    /**
     * La cabecera de un resultado de Google: lo que se buscó y a qué distancia está. Nada de Google:
     * su nombre, foto, horario, dirección y teléfono van en su ficha, debajo.
     */
    private fun bindGoogleResult(place: Place, loading: Boolean) {
        b.placeName.text = place.name
        b.placeKind.text = NavEngine.currentLatLon()?.let { Format.distance(Geo.distance(it, place.latLon)) }.orEmpty()
        setKindIcon(b.placeIcon, place.kind)
        b.placeStatus.isVisible = false
        b.placeHours.isVisible = false
        b.placeAddress.isVisible = false
        b.placeLoading.isVisible = loading
        b.btnPlaceCall.isVisible = false
        b.btnPlaceWeb.isVisible = false
        b.btnPlaceReviews.isVisible = true
        bindPlaceFavorite(place)
    }

    /** La estrella de la ficha: rellena si el sitio ya es una misión secundaria (un favorito). */
    private fun bindPlaceFavorite(place: Place) {
        val favorite = NavEngine.places.isFavorite(place.toDestination(), place.osmKey())
        b.btnPlaceFavorite.isVisible = true
        b.btnPlaceFavorite.setImageResource(if (favorite) R.drawable.ic_star else R.drawable.ic_star_border)
        b.btnPlaceFavorite.contentDescription = getString(if (favorite) R.string.side_mission_remove else R.string.side_mission_add)
    }

    /** El número de OpenStreetMap del sitio ("N123"), si lo tiene (ver [PlacesStore.Favorite.osm]). */
    private fun Place.osmKey(): String? = if (googleId == null && osmType != null && osmId != null) "$osmType$osmId" else null

    /**
     * La estrella (de la ficha de un sitio o del panel de la ruta): guarda el sitio en favoritos, que
     * salen en el panel de misiones como misiones secundarias, o lo quita. A uno de Google hay que
     * ponerle nombre: sus normas no dejan guardar el suyo. [changed] dice cómo ha quedado.
     */
    private fun toggleFavorite(dest: Destination, kind: PlaceKind? = null, osm: String? = null, changed: (Boolean) -> Unit) {
        val places = NavEngine.places
        fun toggle(d: Destination) {
            val favorite = places.toggleFavorite(d, kind?.takeIf { it != PlaceKind.OTHER }?.name, osm)
            toast(getString(if (favorite) R.string.side_mission_added else R.string.side_mission_removed))
            changed(favorite)
        }
        if (dest.googlePlaceId == null || places.isFavorite(dest)) {
            toggle(dest)
        } else {
            askFavoriteName(dest.name) { name -> toggle(dest.copy(name = name)) }
        }
    }

    /** El nombre de un favorito de Google: empieza con lo que se buscó, y se puede cambiar. */
    private fun askFavoriteName(suggested: String, onName: (String) -> Unit) {
        val input = TextInputEditText(this).apply {
            setText(suggested)
            setSelectAllOnFocus(true)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val field = TextInputLayout(this).apply {
            hint = getString(R.string.side_mission_name)
            addView(input)
        }
        val frame = FrameLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(field)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.side_mission_name_title)
            .setMessage(R.string.side_mission_name_why)
            .setView(frame)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                input.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(onName)
            }
            .show()
        val ok = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        ok?.setTextColor(accent)
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(accent)
        ok?.isEnabled = suggested.isNotBlank()
        input.doAfterTextChanged { ok?.isEnabled = !it.isNullOrBlank() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE && ok?.isEnabled == true) {
                ok.performClick()
                true
            } else {
                false
            }
        }
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }

    /** Una misión secundaria (un favorito) del panel de misiones: su ficha, como la de cualquier sitio. */
    private fun showFavorite(f: PlacesStore.Favorite) {
        val d = f.destination ?: return
        val kind = f.kind?.let { k -> runCatching { PlaceKind.valueOf(k) }.getOrNull() } ?: PlaceKind.OTHER
        val type = f.osm?.firstOrNull()?.takeIf { it == 'N' || it == 'W' || it == 'R' }
        val id = f.osm?.drop(1)?.toLongOrNull()
        val known = type != null && id != null
        openPlace(
            Place(
                name = d.name,
                lat = d.lat,
                lon = d.lon,
                kind = kind,
                osmType = if (known) type else null,
                osmId = if (known) id else null,
                address = d.address,
                // Con su número de OpenStreetMap se piden su horario, teléfono y web, como al tocarlo en el mapa.
                detailed = !known,
                googleId = d.googlePlaceId,
            ),
        )
    }

    /** Cierra la ficha del sitio. Si venía de una búsqueda, vuelve su lista (ver [updateChips]). */
    private fun closePlace() {
        placeJob?.cancel()
        resetGooglePlace()
        clearArea()
        if (!b.placeCard.isVisible && openedPlace == null) return
        openedPlace = null
        b.placeCard.isVisible = false
        mapController?.setSelectedPlace(null)
        updateChips()
        updateMapPadding()
    }

    // ---------------------------------------------------------------- Zonas (municipios, pueblos, islas…)

    /**
     * Una zona, como en Google Maps: el mapa va a ella, su contorno se resalta y abajo sale su ficha
     * con "Cómo llegar". Las que en OpenStreetMap son solo un punto (Vecindario, Maspalomas) llevan
     * solo la chincheta.
     */
    private fun showArea(area: Area) {
        when (NavEngine.state.value) {
            is NavEngine.State.Preview -> NavEngine.cancelPreview()
            NavEngine.State.Idle -> Unit
            else -> return
        }
        searchJob?.cancel()
        b.searchProgress.isVisible = false
        missionsUi.closeCard()
        missionsUi.closeDrawer()
        closePlace()
        clearPlaces()
        closeSearch()
        setSearchText(area.name)
        openedArea = area
        openedOutline = null
        mapController?.setArea(area, null)
        bindArea(area)
        b.placeCard.isVisible = true
        updateChips()
        updateMapPadding()
        fitAreaAfterLayout(area)
        if (!area.hasOutline) return
        areaJob = lifecycleScope.launch {
            val outline = try {
                Areas.outline(area)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (openedArea?.key != area.key) return@launch
            b.placeLoading.isVisible = false
            if (outline == null) return@launch
            openedOutline = outline
            mapController?.setArea(area, outline)
            // Si Photon no decía lo que ocupa, ahora se sabe.
            if (area.bounds == null) mapController?.showArea(area, outline)
        }
    }

    /** La ficha de una zona: qué es y dónde está, y "Cómo llegar" (a su centro). */
    private fun bindArea(area: Area) {
        b.placeName.text = area.name
        b.placeKind.text = area.subtitle
        b.placeIcon.tag = null
        b.placeIcon.setImageResource(R.drawable.ic_area)
        b.placeIcon.imageTintList = ColorStateList.valueOf(accent)
        b.placeStatus.isVisible = false
        b.placeHours.isVisible = false
        b.placeAddress.isVisible = false
        b.placeLoading.isVisible = area.hasOutline
        b.btnPlaceCall.isVisible = false
        b.btnPlaceWeb.isVisible = false
        b.btnPlaceReviews.isVisible = false
        b.btnPlaceFavorite.isVisible = false
    }

    /** En cuanto la ficha se coloque (y se sepa cuánto tapa), el mapa a la zona, por encima de ella. */
    private fun fitAreaAfterLayout(area: Area) {
        b.placeCard.doOnLayout {
            if (openedArea?.key != area.key) return@doOnLayout
            updateMapPadding()
            mapController?.showArea(area, openedOutline)
        }
    }

    /** Quita la zona buscada: su contorno del mapa y, si sigue escrito, su nombre del buscador. */
    private fun clearArea() {
        val area = openedArea ?: return
        areaJob?.cancel()
        areaJob = null
        openedArea = null
        openedOutline = null
        mapController?.setArea(null, null)
        b.placeLoading.isVisible = false
        if (b.searchInput.text?.toString() == area.name) setSearchText("")
    }

    // ---------------------------------------------------------------- Fichas de Google (opcionales)

    /**
     * Busca el sitio en Google y, si está, pone su ficha pequeña en la tarjeta: foto, valoración, tipo,
     * precio, si está abierto y dirección. Sin clave, sin conexión o yendo en coche, la tarjeta se queda
     * como siempre, con los datos de OpenStreetMap.
     */
    private fun loadGooglePlace(place: Place) {
        if (!GooglePlaces.usableNow(NavEngine.currentSpeed())) return
        googleJob = lifecycleScope.launch {
            val id = try {
                GooglePlaces.placeIdFor(place)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(GOOGLE_TAG, "No se pudo buscar el sitio en Google: ${e.message}")
                null
            }
            if (id == null || openedPlace?.key != place.key) return@launch
            showGooglePlace(id)
        }
    }

    /**
     * En cuanto la ficha se coloque (al aparecer, o al crecer con la de Google), el sitio otra vez en
     * el centro de lo que se ve por encima de ella: al llevar la cámara aún no se sabía su alto.
     */
    private fun refocusAfterCardLayout(place: Place) {
        b.placeCard.doOnNextLayout {
            if (openedPlace?.key == place.key && b.placeCard.isVisible) {
                updateMapPadding()
                mapController?.focusPlace(place)
            }
        }
    }

    private fun showGooglePlace(placeId: String) {
        googlePlaceId = placeId
        val fragment = PlaceDetailsCompactFragment.newInstance(
            PlaceDetailsCompactFragment.ALL_CONTENT,
            Orientation.HORIZONTAL,
            GooglePlaces.themeFor(accent),
        )
        fragment.setPlaceLoadListener(object : PlaceLoadListener {
            override fun onSuccess(place: GooglePlace) {
                if (googlePlaceId != placeId) return
                googleShown = true
                b.googlePlace.isVisible = true
                b.placeStatus.isVisible = false
                b.placeHours.isVisible = false
                b.placeAddress.isVisible = false
                if (openedPlace?.googleId != null) b.placeLoading.isVisible = false
                updateMapPadding()
                openedPlace?.let { refocusAfterCardLayout(it) }
            }

            override fun onFailure(e: Exception) {
                Log.w(GOOGLE_TAG, "No se pudo cargar la ficha de Google: ${e.message}")
                // Fuera de la llamada del propio fragmento, que es el que se quita.
                b.googlePlace.post {
                    if (googlePlaceId != placeId) return@post
                    resetGooglePlace()
                    openedPlace?.let {
                        if (it.googleId != null) bindGoogleResult(it, loading = false) else bindPlace(it, loading = b.placeLoading.isVisible)
                    }
                    updateMapPadding()
                }
            }
        })
        supportFragmentManager.beginTransaction().replace(R.id.googlePlace, fragment).commitNowAllowingStateLoss()
        // Una sola carga por sitio abierto: cada una cuenta para la cuota gratuita de Google.
        b.googlePlace.post { if (googlePlaceId == placeId) fragment.loadWithPlaceId(placeId) }
    }

    /** Quita la ficha de Google de la tarjeta (y para su búsqueda si aún no había terminado). */
    private fun resetGooglePlace() {
        googleJob?.cancel()
        googleJob = null
        googlePlaceId = null
        googleShown = false
        b.googlePlace.isVisible = false
        supportFragmentManager.findFragmentById(R.id.googlePlace)?.let {
            supportFragmentManager.beginTransaction().remove(it).commitNowAllowingStateLoss()
        }
    }

    /** Reseñas: la ficha completa de Google si se puede; si no, el sitio en Google Maps. */
    private fun openReviews(place: Place) {
        val id = googlePlaceId
        if (id != null && googleShown && GooglePlaces.usableNow(NavEngine.currentSpeed())) {
            if (supportFragmentManager.findFragmentByTag(GooglePlaceSheet.TAG) == null) {
                GooglePlaceSheet.newInstance(id, GooglePlaces.themeFor(accent), ColorUtils.setAlphaComponent(cardColor, 0xFF))
                    .show(supportFragmentManager, GooglePlaceSheet.TAG)
            }
        } else {
            open(Uri.parse(place.googleMapsUrl()))
        }
    }

    // ---------------------------------------------------------------- Lista de resultados de Google (opcional)

    /**
     * Los resultados en la lista de Google: la pinta Google (nombre, dirección, valoración, si está
     * abierto…) en el panel de abajo, y en el mapa va un punto sin nombre por sitio. Sus normas no
     * dejan poner junto a nuestro mapa nada suyo salvo la posición y el identificador.
     */
    private fun showGoogleResults(search: GoogleSearch, category: PlaceCategory?, query: String?, center: LatLon) {
        clearPlaces()
        googleSearch = search
        placeCategory = category
        placeQuery = query
        placeCenter = center
        placeInView = search.inView
        b.resultsTitle.text = search.title
        b.resultsCount.text = "Buscando en Google…"
        b.resultsScroll.isVisible = false
        b.googleResults.isVisible = true
        val list = GooglePlaces.resultsList(accent)
        list.registerListener(object : PlaceSearchFragmentListener {
            override fun onLoad(places: List<GooglePlace>) = onGoogleResults(search, places)

            override fun onRequestError(e: Exception) {
                Log.w(GOOGLE_TAG, "No se pudo cargar la lista de Google: ${e.message}")
                // Fuera de la llamada de la propia lista, que es la que se quita.
                b.googleResults.post { useOsmInstead(search) }
            }

            override fun onPlaceSelected(place: GooglePlace) {
                place.id?.let { openGoogleResult(search, it) }
            }
        })
        supportFragmentManager.beginTransaction().replace(R.id.googleResults, list).commitNowAllowingStateLoss()
        // Su alto máximo, antes de que aparezca: si no, la primera vez sale a pantalla completa.
        resultsMaxHeight().takeIf { it > 0 }?.let { resultsBehavior.maxHeight = it }
        resultsBehavior.state = BottomSheetBehavior.STATE_EXPANDED
        updateChips()
        b.searchProgress.isVisible = true
        // Una sola búsqueda por lista: cada una cuenta para la cuota gratuita de Google.
        b.googleResults.post {
            if (googleSearch !== search) return@post
            when (val r = search.request) {
                is SearchByTextRequest -> list.configureFromSearchByTextRequest(r)
                is SearchNearbyRequest -> list.configureFromSearchNearbyRequest(r)
            }
        }
    }

    /**
     * Ha llegado la lista de Google: un punto sin nombre en el mapa por cada sitio, en su mismo
     * orden. Cada sitio llega ya con su posición (la lista la pide junto al identificador).
     */
    private fun onGoogleResults(search: GoogleSearch, places: List<GooglePlace>) {
        if (googleSearch !== search) return
        b.searchProgress.isVisible = false
        val pins = places.mapNotNull { p ->
            val id = p.id ?: return@mapNotNull null
            val at = p.location ?: return@mapNotNull null
            Place(search.pinName, at.latitude, at.longitude, search.pinKind, googleId = id)
        }
        if (BuildConfig.DEBUG) Log.d(GOOGLE_TAG, "Lista de Google: ${places.size} sitios, ${pins.size} con posición")
        if (pins.isEmpty()) {
            // Google no tiene nada: lo de OpenStreetMap (o, si tampoco, las sugerencias de siempre).
            b.googleResults.post { useOsmInstead(search) }
            return
        }
        b.resultsCount.text = countText(places.size, search.inView)
        placeResults = pins
        mapController?.setPlaces(pins)
        updateChips()
        if (pins.size == 1) {
            // Uno solo: su ficha directamente, como con OpenStreetMap.
            openPlace(pins.first())
        } else {
            // Se encuadran con la lista ya llena y colocada (crece al llegar las filas), para que
            // queden todos por encima de ella; y si no se vuelve a colocar, al poco igualmente. Si
            // estaban en pantalla al buscar, el mapa solo se mueve si la lista tapa alguno.
            pendingFit = pins
            pendingFitInView = search.inView
            b.overlay.doOnNextLayout { b.overlay.post { fitPendingResults() } }
            b.overlay.postDelayed({ fitPendingResults() }, 700)
        }
    }

    /** Tocar una fila de la lista de Google: la ficha de su sitio. */
    private fun openGoogleResult(search: GoogleSearch, googleId: String) {
        if (googleSearch !== search) return
        val pin = placeResults.firstOrNull { it.googleId == googleId }
        if (pin != null) openPlace(pin) else toast("Google no dice dónde está ese sitio")
    }

    /** Google ha fallado o no tiene nada: la misma búsqueda en OpenStreetMap, como sin clave. */
    private fun useOsmInstead(search: GoogleSearch) {
        if (googleSearch !== search) return
        b.searchProgress.isVisible = false
        clearPlaces()
        search.fallback()
    }

    /** Quita la lista de Google del panel de abajo (vuelve a estar el sitio de la de OpenStreetMap). */
    private fun removeGoogleList() {
        googleSearch = null
        supportFragmentManager.findFragmentById(R.id.googleResults)?.let { f ->
            (f as? PlaceSearchFragment)?.unregisterListener()
            supportFragmentManager.beginTransaction().remove(f).commitNowAllowingStateLoss()
        }
        b.googleResults.isVisible = false
        b.resultsScroll.isVisible = true
    }

    /** Si hay resultados de una búsqueda: los de OpenStreetMap o la lista de Google (aunque aún no tenga puntos). */
    private fun hasPlaceResults(): Boolean = placeResults.isNotEmpty() || googleSearch != null

    private fun clearPlaces() {
        removeGoogleList()
        placeResults = emptyList()
        placeCategory = null
        placeQuery = null
        pendingFit = null
        searchAreaWanted = false
        mapController?.setPlaces(emptyList())
        b.resultsList.removeAllViews()
        updateChips()
    }

    /**
     * Los botones de tipos de sitio, la lista de resultados de abajo y la pestaña de misiones, solo
     * con el mapa libre (sin ruta, ficha, desplegable, teclado ni paneles de misiones). La pestaña,
     * además, solo sin lista de resultados.
     */
    private fun updateChips() {
        val free = NavEngine.state.value is NavEngine.State.Idle &&
            !b.placeCard.isVisible && !b.resultsContainer.isVisible && !b.searchInput.hasFocus() && !missionsUi.busy
        b.chipsScroll.isVisible = free
        b.resultsHost.isVisible = free && hasPlaceResults()
        b.btnSearchArea.isVisible = free && hasPlaceResults() && searchAreaWanted
        b.missionTab.isVisible = free && !hasPlaceResults()
        // Con el desplegable del buscador abierto, los botones de la derecha se apartan (si no,
        // quedan encima de sus filas). Si las misiones los han quitado, no se tocan.
        if (b.sideButtons.visibility != View.GONE) b.sideButtons.isInvisible = b.resultsContainer.isVisible
    }

    private fun open(uri: Uri, action: String = Intent.ACTION_VIEW) {
        try {
            startActivity(Intent(action, uri))
        } catch (e: ActivityNotFoundException) {
            toast("No hay ninguna app para abrirlo")
        }
    }

    // ---------------------------------------------------------------- Botones

    private fun setupButtons() {
        b.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        b.panelSaver.setOnClickListener { openBatterySaver() }
        b.btnTheme.setOnClickListener {
            toast("Estilo: ${NavEngine.cycleTheme()}")
        }
        soundMenu = SoundMenu(b.btnSound) { mode ->
            NavEngine.setSound(mode)
            toast(mode.title)
            // Para saber cómo suena, y a qué volumen, sin esperar a un radar.
            if (mode == SoundMode.RADARS) NavEngine.sampleRadarSound()
        }
        b.btnSound.setOnClickListener { soundMenu.show(NavEngine.sound.value, accent, cardColor) }
        b.btnRecenter.setOnClickListener {
            if (NavEngine.location.value == null) {
                toast(if (NavEngine.hasLocationPermission()) "Buscando señal GPS…" else "Falta el permiso de ubicación")
                if (!NavEngine.hasLocationPermission()) requestNeededPermissions()
            }
            mapController?.recenter()
        }
        b.btnPrimary.setOnClickListener {
            when (val st = NavEngine.state.value) {
                is NavEngine.State.Preview -> when {
                    st.route != null -> NavEngine.startNavigation()
                    st.error != null -> NavEngine.preview(st.destination)
                }
                is NavEngine.State.Arrived -> NavEngine.stopNavigation()
                else -> Unit
            }
        }
        b.btnSecondary.setOnClickListener {
            when (NavEngine.state.value) {
                is NavEngine.State.Preview -> NavEngine.cancelPreview()
                is NavEngine.State.Navigating, is NavEngine.State.Arrived -> NavEngine.stopNavigation()
                NavEngine.State.Idle -> Unit
            }
        }
        b.btnFavorite.setOnClickListener {
            val dest = currentDestination() ?: return@setOnClickListener
            val from = routedFrom(dest)
            toggleFavorite(dest, from?.kind, from?.osmKey()) { updateFavoriteIcon(it) }
        }
        // La bandera: convierte el destino en una misión (o edita la que ya hay ahí).
        b.btnMission.setOnClickListener { currentDestination()?.let { missionsUi.onFlagPressed(it) } }
        b.btnHome.setOnClickListener { currentDestination()?.let { onHomePressed(it) } }
        b.btnForgetCar.setOnClickListener {
            val parked = currentDestination()?.let { NavEngine.parkedAt(it) } ?: return@setOnClickListener
            val vehicle = NavEngine.vehicles.get(parked.key)
            confirm(
                title = "¿Olvidar dónde está ${vehicle?.inSentence ?: "el coche"}?",
                message = "Se quitará del mapa hasta la próxima vez que " +
                    if (vehicle == null) "se desconecte Android Auto." else "se desconecte «${vehicle.device}».",
                action = "Olvidar",
                destructive = true,
            ) {
                NavEngine.forgetParked(parked)
                if (NavEngine.state.value is NavEngine.State.Preview) NavEngine.cancelPreview()
                toast(if (parked.kind == PlaceKind.MOTO) "Olvidada" else "Olvidado")
            }
        }
    }

    /** La casa del panel: guarda el destino como casa, la cambia o la quita. */
    private fun onHomePressed(dest: Destination) {
        val places = NavEngine.places
        when {
            places.isHome(dest) -> confirm(
                title = "¿Quitar tu casa?",
                message = "Dejará de salir en el mapa. Puedes volver a guardarla cuando quieras.",
                action = "Quitar",
                destructive = true,
            ) {
                places.setHome(null)
                toast("Casa quitada")
            }
            places.home.value != null -> confirm(
                title = "¿Cambiar tu casa?",
                message = "Tu casa pasará a ser «${dest.name}».",
                action = "Cambiar",
            ) {
                places.setHome(dest)
                toast("Casa cambiada")
            }
            else -> {
                places.setHome(dest)
                toast("Guardada como tu casa")
            }
        }
    }

    private fun confirm(title: String, message: String, action: String, destructive: Boolean = false, onYes: () -> Unit) {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(action) { _, _ -> onYes() }
            .show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(if (destructive) Color.parseColor("#FF7A7A") else accent)
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(accent)
    }

    private fun currentDestination(): Destination? = when (val st = NavEngine.state.value) {
        is NavEngine.State.Preview -> st.destination
        is NavEngine.State.Navigating -> st.destination
        is NavEngine.State.Arrived -> st.destination
        NavEngine.State.Idle -> null
    }

    private fun updateFavoriteIcon(favorite: Boolean) {
        b.btnFavorite.setImageResource(if (favorite) R.drawable.ic_star else R.drawable.ic_star_border)
        b.btnFavorite.contentDescription = getString(if (favorite) R.string.side_mission_remove else R.string.side_mission_add)
    }

    /** El sitio de cuya ficha salió la ruta a [dest], si es esa (ver [routedPlace]). */
    private fun routedFrom(dest: Destination): Place? = routedPlace?.takeIf { it.toDestination().sameSpot(dest) }

    private fun isFavoriteDestination(dest: Destination): Boolean = NavEngine.places.isFavorite(dest, routedFrom(dest)?.osmKey())

    // ---------------------------------------------------------------- Estado

    private fun renderState(st: NavEngine.State) {
        val previous = lastState
        lastState = st
        mapController?.render(st)
        // Al quitar una ruta el mapa vuelve a ti; si es que se acaba de abrir una zona, a la zona.
        if (st is NavEngine.State.Idle && previous != null && previous !is NavEngine.State.Idle) {
            openedArea?.let { mapController?.showArea(it, openedOutline) }
        }
        val navigating = st is NavEngine.State.Navigating
        b.banner.isVisible = navigating
        b.searchCard.isVisible = !navigating
        if (st !is NavEngine.State.Idle) closePlace()
        if (navigating && hasPlaceResults()) clearPlaces()
        updateChips()
        if (navigating) {
            if (b.resultsContainer.isVisible) hideResults()
            hideKeyboard()
        }
        if (navigating) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        when (st) {
            NavEngine.State.Idle -> {
                b.bottomPanel.isVisible = false
                // Si siguen en el mapa los sitios de una búsqueda, el buscador vuelve a decirlo (y a tener la X).
                if (previous != null && previous !is NavEngine.State.Idle) {
                    setSearchText(if (hasPlaceResults()) resultsLabel().orEmpty() else openedArea?.name.orEmpty())
                }
            }
            is NavEngine.State.Preview -> bindPreviewPanel(st)
            is NavEngine.State.Navigating -> {
                val p = st.progress
                bindBanner(st)
                b.bottomPanel.isVisible = true
                b.panelTitle.text = "${Format.duration(p.timeRemaining)} · ${Format.distance(p.distanceRemaining)}"
                b.panelSubtitle.text = "Llegada ${Format.clock(p.timeRemaining)} · ${st.destination.name}"
                b.btnPrimary.isVisible = false
                b.btnSecondary.isVisible = true
                b.btnSecondary.text = "Salir"
                b.btnFavorite.isVisible = false
                // Al empezar, el panel se ensancha (sin la casa, la bandera ni la estrella).
                if (previous !is NavEngine.State.Navigating) remeasurePanelTexts()
            }
            is NavEngine.State.Arrived -> bindArrivedPanel(st)
        }
        updateSaverNotice()
        updateMapPadding()
        missionsUi.onStateChanged(st)
        updateSpotButtons()
    }

    /** El cartel con la próxima maniobra. Sin GPS, la distancia que se sabía ya no vale. */
    private fun bindBanner(st: NavEngine.State.Navigating) {
        val p = st.progress
        val m = st.route.maneuvers.getOrNull(p.maneuverIndex)
        b.bannerIcon.setImageResource(ManeuverIcons.forType(m?.type ?: 8))
        b.bannerDistance.text = if (NavEngine.gpsLost.value) getString(R.string.no_gps) else Format.distance(p.distanceToManeuver)
        b.bannerText.text = if (st.rerouting) "Recalculando ruta…" else m?.instruction.orEmpty()
    }

    /** Antes de salir y durante la ruta, si con la pantalla apagada se va a quedar sin GPS. En el coche no pasa. */
    private fun updateSaverNotice() {
        val st = NavEngine.state.value
        val routing = st is NavEngine.State.Preview || st is NavEngine.State.Navigating
        b.panelSaver.isVisible = routing && BatterySaver.cutsGps.value && !NavEngine.inCar.value
    }

    /** En una ventana aparte: si a los ajustes del móvil les pasa algo, que no se lleven NeonNav por delante. */
    private fun openBatterySaver() {
        try {
            startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Vuelve a pintar el panel de la ruta (si su destino cambia de misión, casa o vehículo aparcado). */
    private fun rebindPanel() {
        when (val st = NavEngine.state.value) {
            is NavEngine.State.Preview -> bindPreviewPanel(st)
            is NavEngine.State.Arrived -> bindArrivedPanel(st)
            else -> updateSpotButtons()
        }
    }

    /**
     * Los botones del panel según el destino: la casa (rellena si es tu casa) y, si es un vehículo
     * aparcado, solo la papelera para olvidar dónde está (sin estrella ni bandera).
     */
    private fun updateSpotButtons() {
        val dest = when (val st = NavEngine.state.value) {
            is NavEngine.State.Preview -> st.destination
            is NavEngine.State.Arrived -> st.destination
            else -> null
        }
        val places = NavEngine.places
        val parked = dest != null && NavEngine.parkedAt(dest) != null
        b.btnForgetCar.isVisible = parked
        // Un resultado de Google no puede ser la casa: no se puede guardar (ver Destination.googlePlaceId).
        b.btnHome.isVisible = dest != null && !parked && dest.saveable
        if (parked) {
            b.btnFavorite.isVisible = false
            b.btnMission.isVisible = false
        } else if (dest != null) {
            val home = places.isHome(dest)
            b.btnHome.setImageResource(if (home) R.drawable.ic_home else R.drawable.ic_home_border)
            b.btnHome.contentDescription = if (home) "Quitar casa" else getString(R.string.home_set)
        }
    }

    /** El panel de la ruta antes de salir (también se repinta si su destino pasa a ser una misión). */
    private fun bindPreviewPanel(st: NavEngine.State.Preview) {
        val mission = NavEngine.missions.at(st.destination)
        b.bottomPanel.isVisible = true
        b.panelTitle.text = mission?.displayTitle ?: st.destination.name
        val route = st.route
        val line = when {
            st.loading -> "Calculando ruta…"
            st.error != null -> st.error
            route != null -> "${Format.duration(route.durationSeconds)} · ${Format.distance(route.lengthMeters)} · " +
                "llegada ${Format.clock(route.durationSeconds)}"
            else -> st.destination.address
        }
        // A casa de un amigo: su nombre delante, como en el coche.
        b.panelSubtitle.text = if (mission != null && mission.friend.isNotBlank()) "${mission.friend} · $line" else line
        b.btnPrimary.isVisible = true
        b.btnPrimary.text = when {
            st.error != null -> "Reintentar"
            mission != null -> getString(R.string.mission_start)
            else -> getString(R.string.start)
        }
        b.btnPrimary.isEnabled = route != null || st.error != null
        b.btnPrimary.alpha = if (b.btnPrimary.isEnabled) 1f else 0.5f
        b.btnSecondary.isVisible = true
        b.btnSecondary.text = getString(R.string.cancel)
        // También los de Google: se guardan con el nombre que se les ponga (ver toggleFavorite).
        b.btnFavorite.isVisible = true
        updateFavoriteIcon(isFavoriteDestination(st.destination))
        updateSpotButtons()
        remeasurePanelTexts()
    }

    /**
     * Los textos del panel cambian a la vez que los botones de al lado (y con ellos su ancho). Si al
     * cambiarlos cabían en el ancho de antes, Android no vuelve a medirlos y puede usar la medida que
     * guardó con ese mismo ancho para otros textos: se cortaba "¡Misión completada!" en "¡Misión".
     */
    private fun remeasurePanelTexts(titleLines: Int = 2) {
        b.panelTitle.maxLines = titleLines
        b.panelTitle.requestLayout()
        b.panelSubtitle.requestLayout()
    }

    /** El panel al llegar: "¡Misión completada!" si era la casa de un amigo. */
    private fun bindArrivedPanel(st: NavEngine.State.Arrived) {
        val mission = NavEngine.missions.at(st.destination)
        b.bottomPanel.isVisible = true
        // Un favorito es una misión secundaria.
        b.panelTitle.text = when {
            mission != null -> getString(R.string.mission_done_short)
            isFavoriteDestination(st.destination) -> getString(R.string.side_mission_done)
            else -> "Has llegado"
        }
        b.panelSubtitle.text = mission?.let { m ->
            listOf(m.displayTitle, m.friend).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        } ?: st.destination.name
        b.btnPrimary.isVisible = true
        b.btnPrimary.isEnabled = true
        b.btnPrimary.alpha = 1f
        b.btnPrimary.text = "OK"
        b.btnSecondary.isVisible = false
        b.btnFavorite.isVisible = true
        updateFavoriteIcon(isFavoriteDestination(st.destination))
        updateSpotButtons()
        // Hasta tres líneas: en pantallas estrechas "¡Misión secundaria completada!" no cabe en dos junto a los botones.
        remeasurePanelTexts(titleLines = 3)
    }

    /** Zona del mapa que no tapan los paneles, para centrar la flecha y encuadrar rutas. */
    private fun updateMapPadding() {
        val controller = mapController ?: return
        val overlay = b.overlay
        if (overlay.height == 0) return
        val top = topCover()
        val bottom = bottomCover(forSearch = false)
        controller.setViewportPadding(overlay.paddingLeft, top + dp(8), overlay.paddingRight, bottom + dp(8))
        // Al encuadrar resultados o rutas, que ninguno quede debajo de los botones de la derecha.
        controller.fitInsetEnd = if (b.sideButtons.width > 0) overlay.width - b.sideButtons.left + dp(16) else 0
        // La "i" de créditos del mapa, justo encima de la barra de gestos o del panel inferior.
        controller.setAttributionMargins(overlay.paddingLeft + dp(10), bottom + dp(4))
        // Los botones de la derecha van centrados en vertical. Si la ficha de abajo sube tanto que los
        // taparía (pasa en pantallas estrechas con la ficha de Google), se suben para quedar encima.
        val side = b.sideButtons
        if (side.height > 0) {
            val overlap = side.bottom + dp(8) - (overlay.height - bottom)
            val room = max(0, side.top - top - dp(8))
            side.translationY = -overlap.coerceIn(0, room).toFloat()
        }
        controller.setEdgeAreas(phoneEdgeAreas(top, bottom))
    }

    /**
     * Zonas por cuyo borde van la bola del destino y la N: lo que no tapan los paneles ([top] y
     * [bottom], lo que tapan arriba y abajo), sin meterse detrás de los botones de la derecha, de
     * la pestaña de misiones, del aviso del radar ni de «Buscar en esta zona».
     */
    private fun phoneEdgeAreas(top: Int, bottom: Int): List<RectF>? {
        val overlay = b.overlay
        if (overlay.width == 0 || overlay.height == 0) return null
        var edgeTop = top
        if (b.topArea.isVisible) {
            if (b.radarBanner.isVisible) edgeTop = max(edgeTop, b.topArea.top + b.radarBanner.bottom)
            if (b.btnSearchArea.isVisible) edgeTop = max(edgeTop, b.topArea.top + b.btnSearchArea.bottom)
        }
        val free = RouteOverlays.Frame(
            overlay.paddingLeft.toFloat(),
            (edgeTop + dp(8)).toFloat(),
            (overlay.width - overlay.paddingRight).toFloat(),
            (overlay.height - bottom - dp(8)).toFloat(),
        )
        if (free.right - free.left < dp(120) || free.bottom - free.top < dp(120)) return null
        fun cover(v: View) =
            if (v.isVisible && v.width > 0 && v.height > 0) RouteOverlays.Frame(v.x, v.y, v.x + v.width, v.y + v.height) else null
        val inset = RouteOverlays.EDGE_INSET_DP * resources.displayMetrics.density
        return RouteOverlays.phoneEdgeFrames(free, cover(b.missionTab), cover(b.sideButtons), gap = inset, inset = inset)
            .map { RectF(it.left, it.top, it.right, it.bottom) }
    }

    /** Lo que tapan arriba el banner, el buscador y los botones de tipos de sitio. */
    private fun topCover(): Int {
        var top = b.overlay.paddingTop
        // (Mientras se elige el sitio de una misión, la parte de arriba está escondida entera.)
        if (b.topArea.isVisible) {
            if (b.banner.isVisible) top = max(top, b.topArea.top + b.banner.bottom)
            if (b.searchCard.isVisible) top = max(top, b.topArea.top + b.searchCard.bottom)
            if (b.chipsScroll.isVisible) top = max(top, b.topArea.top + b.chipsScroll.bottom)
        }
        return top
    }

    /**
     * Lo que tapan abajo el panel de la ruta, la ficha, la lista de resultados o la tarjeta de misión
     * y, sin ninguno, la barra del sistema y el teclado. [forSearch]: lo que tapará al buscar (la
     * ficha y el teclado se van).
     */
    private fun bottomCover(forSearch: Boolean): Int {
        val overlay = b.overlay
        val missionCard = b.missionCard.root
        return when {
            b.bottomPanel.isVisible && b.bottomPanel.height > 0 -> overlay.height - b.bottomPanel.top
            !forSearch && b.placeCard.isVisible && b.placeCard.height > 0 -> overlay.height - b.placeCard.top
            b.resultsHost.isVisible && b.resultsSheet.height > 0 -> overlay.height - (b.resultsHost.top + b.resultsSheet.top)
            missionCard.isVisible && missionCard.height > 0 -> overlay.height - missionCard.top
            !forSearch -> overlay.paddingBottom
            else -> ViewCompat.getRootWindowInsets(overlay)?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom
                ?: overlay.paddingBottom
        }
    }

    /** Colores de los paneles a juego con el estilo del mapa. */
    private fun applyHudTheme(theme: MapTheme) {
        accent = theme.color("accent")
        cardColor = ColorUtils.setAlphaComponent(theme.color("card"), 0xEB)
        val stroke = Color.argb(0x33, 255, 255, 255)
        fun card() = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(cardColor)
            setStroke(max(1, dp(1)), stroke)
        }
        fun round() = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(cardColor)
            setStroke(max(1, dp(1)), stroke)
        }
        listOf<View>(b.banner, b.searchCard, b.resultsContainer, b.bottomPanel, b.placeCard).forEach { it.background = card() }
        // La lista de resultados, casi opaca: es mucho texto encima de un mapa lleno de nombres.
        b.resultsSheet.background = card().apply { setColor(ColorUtils.setAlphaComponent(cardColor, 0xF7)) }
        listOf<View>(b.btnSettings, b.btnTheme, b.btnSound, b.btnRecenter).forEach { it.background = round() }
        val accentList = ColorStateList.valueOf(accent)
        b.btnPrimary.backgroundTintList = accentList
        // Texto negro sobre acentos claros (el rosa de GTA VI, el de Vice '86); blanco sobre los oscuros (el morado de GTA V).
        b.btnPrimary.setTextColor(if (ColorUtils.calculateLuminance(accent) > 0.25) Color.BLACK else Color.WHITE)
        b.btnFavorite.imageTintList = accentList
        b.btnPlaceFavorite.imageTintList = accentList
        b.btnHome.imageTintList = accentList
        b.btnForgetCar.imageTintList = accentList
        b.btnPlaceGo.backgroundTintList = accentList
        b.btnPlaceGo.setTextColor(if (ColorUtils.calculateLuminance(accent) > 0.25) Color.BLACK else Color.WHITE)
        b.placeLoading.indeterminateTintList = accentList
        val chipBg = ColorStateList.valueOf(cardColor)
        for (i in 0 until b.chipsRow.childCount) {
            val chip = b.chipsRow.getChildAt(i) as? MaterialButton ?: continue
            chip.backgroundTintList = chipBg
            (chip.tag as? PlaceCategory)?.let { c ->
                chip.icon = BitmapDrawable(resources, PlaceIcons.bitmap(this, theme, c.kind))
                chip.iconTint = null
            }
        }
        openedPlace?.let { setKindIcon(b.placeIcon, it.kind, theme) }
        if (openedArea != null) b.placeIcon.imageTintList = accentList
        b.btnSearchArea.backgroundTintList = chipBg
        b.btnSearchArea.iconTint = accentList
        missionsUi.applyTheme(accent, cardColor)
        b.searchIcon.imageTintList = accentList
        b.searchProgress.indeterminateTintList = accentList
        for (container in listOf(b.resultsContainer, b.resultsList)) {
            for (i in 0 until container.childCount) {
                val icon = container.getChildAt(i).findViewById<View>(R.id.icon) as? android.widget.ImageView ?: continue
                // Los iconos de sitios se redibujan con el estilo nuevo; los demás (chinchetas) se tiñen.
                val kind = icon.tag as? com.neonnav.places.PlaceKind
                if (kind != null) setKindIcon(icon, kind, theme) else icon.imageTintList = accentList
            }
        }
    }

    // ---------------------------------------------------------------- Utilidades

    private fun hideKeyboard() {
        WindowCompat.getInsetsController(window, b.searchInput).hide(WindowInsetsCompat.Type.ime())
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
