package com.neonnav.nav

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.os.SystemClock
import androidx.annotation.RawRes
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import com.neonnav.R
import com.neonnav.geo.Geo
import com.neonnav.map.AutoTheme
import com.neonnav.map.MapTheme
import com.neonnav.map.MapThemes
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.ParkedCar
import com.neonnav.model.Route
import com.neonnav.net.ValhallaRouter
import com.neonnav.places.PlaceKind
import com.neonnav.radar.Radar
import com.neonnav.radar.RadarWatch
import com.neonnav.radar.Radars
import com.neonnav.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.max
import kotlin.math.min

/**
 * Cerebro de la app: destino, ruta, progreso, desvíos y voz.
 * Lo comparten el móvil y Android Auto: lo que hagas en uno se refleja en el otro.
 */
object NavEngine {

    sealed interface State {
        data object Idle : State
        data class Preview(val destination: Destination, val route: Route?, val loading: Boolean, val error: String?) : State
        data class Navigating(val destination: Destination, val route: Route, val progress: Progress, val rerouting: Boolean) : State
        data class Arrived(val destination: Destination) : State
    }

    data class Progress(
        /** Índice (en route.maneuvers) de la próxima maniobra. */
        val maneuverIndex: Int,
        val distanceToManeuver: Double,
        val distanceRemaining: Double,
        val timeRemaining: Double,
        /** Segmento de la geometría de la ruta en el que estamos. */
        val segment: Int,
    )

    data class UserLocation(
        val lat: Double,
        val lon: Double,
        val bearing: Double,
        val speed: Double,
        val accuracy: Double,
        val onRoute: Boolean,
        /** Momento de la lectura GPS (reloj elapsedRealtimeNanos). */
        val timeNanos: Long,
    ) {
        /** Una posición de hace más de 2 minutos no sirve para calcular rutas. */
        fun isFresh(): Boolean = (SystemClock.elapsedRealtimeNanos() - timeNanos) in 0..MAX_AGE_NANOS
    }

    private const val MAX_AGE_NANOS = 120_000_000_000L

    /** Hasta qué antigüedad la última posición vale como "aquí se ha aparcado" (10 min: garajes sin cobertura). */
    private const val PARKED_MAX_AGE_NANOS = 600_000_000_000L

    /** Sin el GPS puesto, la última posición solo dice dónde está el móvil si es de hace unos segundos. */
    private const val JUST_NOW_NANOS = 5_000_000_000L

    /**
     * Guiando, una posición que puede fallar más de estos metros no vale: es de las antenas o de las wifis, lo
     * que da el móvil cuando se queda sin GPS (en un túnel, o por el ahorro de batería: ver [BatterySaver]).
     */
    private const val GUIDE_ACCURACY_M = 50f

    /** Cuando pasa este tiempo (ms) sin ninguna buena, se da el GPS por perdido. */
    private const val GPS_LOST_MS = 15_000L
    private const val GPS_CHECK_MS = 5_000L

    private const val NO_GPS_SPEECH =
        "Sin GPS: el ahorro de batería lo apaga con la pantalla apagada. Quítalo para que pueda guiarte."

    private val DESTINATION_TYPES = setOf(4, 5, 6)
    private const val ROUNDABOUT_ENTER = 26
    private const val ROUNDABOUT_EXIT = 27

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    lateinit var places: PlacesStore
        private set
    lateinit var missions: MissionsStore
        private set

    /** Los otros vehículos: la moto u otro coche (Ajustes, «Vehículos»). */
    lateinit var vehicles: VehiclesStore
        private set
    private lateinit var voice: Voice
    private lateinit var locationSource: LocationSource
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _location = MutableStateFlow<UserLocation?>(null)
    val location: StateFlow<UserLocation?> = _location.asStateFlow()

    private val _gpsLost = MutableStateFlow(false)

    /** Con una ruta puesta, hace un rato que no llega ninguna posición buena: lo que se ve de la ruta es de antes. */
    val gpsLost: StateFlow<Boolean> = _gpsLost.asStateFlow()
    private var lastGpsAt = 0L

    /** Cada cuánto mira el sol el estilo automático. */
    private const val AUTO_THEME_CHECK_MS = 30_000L

    private val _themeChoice = MutableStateFlow("gta6")

    /** Lo elegido con el botón de capas: un tema de themes.json o el automático ([AutoTheme.ID]). */
    val themeChoice: StateFlow<String> = _themeChoice.asStateFlow()

    private val _themeId = MutableStateFlow("gta6")

    /** El tema que se pinta ahora: el elegido o, con el automático, el de día o el de noche. */
    val themeId: StateFlow<String> = _themeId.asStateFlow()

    /** Con el automático: vuelve a mirar el sol cada poco, por si ha salido o se ha puesto. */
    private var autoThemeJob: Job? = null

    /** El automático ya miró el sol donde estás (y no en Gran Canaria, a falta de ubicación). */
    private var autoThemeHadLocation = false

    /** Hora actual (las pruebas la cambian para probar el día y la noche). */
    @VisibleForTesting
    internal var clock: () -> Long = System::currentTimeMillis

    private val _sound = MutableStateFlow(SoundMode.ALL)

    /** Lo que se oye: todo, solo los radares o nada (el altavoz del mapa y el del coche). */
    val sound: StateFlow<SoundMode> = _sound.asStateFlow()

    private val _inCar = MutableStateFlow(false)

    /** NeonNav está abierto en la pantalla del coche (mientras tanto el coche aparcado no se pinta: vas en él). */
    val inCar: StateFlow<Boolean> = _inCar.asStateFlow()

    /**
     * Los vehículos aparcados que se enseñan, el coche de Android Auto primero. El que llevas ahora mismo
     * no sale: vas en él.
     */
    val parkedVehicles: Flow<List<ParkedVehicle>>
        get() = combine(places.parkedCar, vehicles.all, inCar) { _, _, _ -> parkedNow() }.distinctUntilChanged()

    private val _rawFixes = MutableSharedFlow<Location>(extraBufferCapacity = 8)

    /** Las posiciones tal y como llegan (sin pegarlas a la ruta), para apuntar dónde queda un vehículo. */
    internal val rawFixes: SharedFlow<Location> = _rawFixes.asSharedFlow()

    private val _radars = MutableStateFlow<List<Radar>>(emptyList())

    /**
     * Los radares fijos y de tramo que se pintan en el mapa y de los que se avisa (assets/radars.json).
     * Son los de toda España: se leen en segundo plano al arrancar (unas décimas de segundo), y hasta
     * entonces la lista está vacía.
     */
    val radarList: StateFlow<List<Radar>> = _radars.asStateFlow()

    /** Los radares de ahora (ver [radarList]). */
    val radars: List<Radar> get() = _radars.value

    @Volatile
    private var radarWatch = RadarWatch(emptyList())
    private var radarLoad: Job? = null

    private val _radar = MutableStateFlow<RadarWatch.Warning?>(null)

    /** El aviso de radar de ahora, o null si no hay ninguno. */
    val radar: StateFlow<RadarWatch.Warning?> = _radar.asStateFlow()

    private val _radarEvents = MutableSharedFlow<RadarWatch.Event>(extraBufferCapacity = 4)

    /** Los momentos de los radares (empieza un aviso, se acaba un tramo), para la pantalla del coche. */
    val radarEvents: SharedFlow<RadarWatch.Event> = _radarEvents.asSharedFlow()

    private val locationClients = mutableSetOf<String>()
    private var carSessions = 0
    private var tripStartNanos = 0L
    private var routeJob: Job? = null
    private var arrivalJob: Job? = null
    private var forgottenJob: Job? = null
    private var gpsJob: Job? = null

    /** Para acabar sola una ruta que se ha quedado puesta sin querer. */
    @VisibleForTesting
    internal val forgotten = ForgottenRoute()

    /** Cada cuánto (ms) se mira si la ruta se ha quedado olvidada. */
    @VisibleForTesting
    internal var forgottenCheckMs = 60_000L
    private var lastRaw: Location? = null
    private var lastSpeed = 0.0
    private var bearingAnchor: LatLon? = null
    private var lastBearing = 0.0
    private var offRouteStrikes = 0
    private var lastRerouteAt = 0L
    private var searchFrom = 0
    private var announcedFar = -1
    private var announcedNear = -1

    fun init(context: Context) {
        app = context.applicationContext
        prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        AppSettings.init(app)
        BatterySaver.init(app)
        places = PlacesStore(app)
        vehicles = VehiclesStore(app)
        VehicleTracker.init(app)
        missions = MissionsStore(app)
        voice = Voice(app)
        lastRaw = null
        locationSource = LocationSource(app) { onRawLocation(it) }
        _themeChoice.value = prefs.getString("theme", "gta6") ?: "gta6"
        refreshTheme()
        _sound.value = savedSound()
        voice.muted = _sound.value == SoundMode.SILENT
        radarLoad?.cancel()
        radarLoad = null
    }

    /**
     * Lo que hace falta al tener NeonNav delante, en el móvil o en el coche, y no cuando Android la despierta
     * un momento por un Bluetooth: la voz (en silencio, tampoco) y los radares.
     */
    private fun getReady() {
        if (_sound.value != SoundMode.SILENT) voice.prepare()
        loadRadars()
    }

    /** Lee la lista de radares, una sola vez (son más de dos mil: en segundo plano). */
    private fun loadRadars() {
        if (radarLoad != null) return
        radarLoad = scope.launch(Dispatchers.Default) {
            val list = Radars.load(app)
            radarWatch = RadarWatch(list)
            _radars.value = list
        }
    }

    /** Para las pruebas automáticas: lee los radares y espera a que estén. */
    @VisibleForTesting
    internal fun awaitRadars() {
        loadRadars()
        runBlocking { radarLoad?.join() }
    }

    /** Para las pruebas automáticas: recibe todo lo que se dice por voz. */
    @VisibleForTesting
    internal var onSpeak: ((String) -> Unit)? = null

    /** Y los avisos sonoros (R.raw). */
    @VisibleForTesting
    internal var onSound: ((Int) -> Unit)? = null

    @VisibleForTesting
    internal fun setStateForTest(state: State) {
        _state.value = state
    }

    /** Lo de la ruta: se dice solo con las indicaciones completas. */
    private fun say(text: String, interrupt: Boolean = false) {
        if (_sound.value != SoundMode.ALL) return
        onSpeak?.invoke(text)
        voice.speak(text, interrupt)
    }

    /** Lo que se oye también con «Solo radares», como los propios radares de la ruta: el aviso [sound] y, detrás, [text]. */
    private fun alert(@RawRes sound: Int?, text: String?) {
        if (_sound.value == SoundMode.SILENT) return
        sound?.let { onSound?.invoke(it) }
        text?.let { onSpeak?.invoke(it) }
        if (sound != null) voice.alert(sound, text) else if (text != null) voice.speak(text)
    }

    // ---------------------------------------------------------------- Ajustes

    fun currentTheme(): MapTheme = MapThemes.byId(app, _themeId.value)

    /**
     * Pasa al siguiente estilo del botón de capas (con el automático detrás de GTA VI Noche) y
     * devuelve lo que hay que enseñar: su nombre o, con el automático, cuándo cambia.
     */
    fun cycleTheme(): String {
        val next = AutoTheme.next(MapThemes.all(app).map { it.id }, _themeChoice.value)
        _themeChoice.value = next
        prefs.edit().putString("theme", next).apply()
        refreshTheme()
        return themeLabel()
    }

    /** Cómo se llama lo elegido: el nombre del tema o, con el automático, cuándo pasa al otro. */
    fun themeLabel(): String =
        if (_themeChoice.value == AutoTheme.ID) AutoTheme.label(clock(), here()) else currentTheme().name

    /** Pone el tema que toca pintar, y con el automático, mira el sol cada [AUTO_THEME_CHECK_MS]. */
    private fun refreshTheme() {
        if (_themeChoice.value != AutoTheme.ID) {
            autoThemeJob?.cancel()
            autoThemeJob = null
            _themeId.value = MapThemes.byId(app, _themeChoice.value).id
            return
        }
        checkAutoTheme()
        if (autoThemeJob?.isActive != true) {
            autoThemeJob = scope.launch {
                while (true) {
                    delay(AUTO_THEME_CHECK_MS)
                    checkAutoTheme()
                }
            }
        }
    }

    /** Con el automático: el tema de día o el de noche, según el sol donde estás ahora. */
    @VisibleForTesting
    internal fun checkAutoTheme() {
        if (_themeChoice.value != AutoTheme.ID) return
        val where = here()
        autoThemeHadLocation = where != null
        _themeId.value = AutoTheme.effective(AutoTheme.ID, clock(), where)
    }

    private fun here(): LatLon? = _location.value?.let { LatLon(it.lat, it.lon) }

    fun setSound(mode: SoundMode) {
        _sound.value = mode
        voice.muted = mode == SoundMode.SILENT
        if (mode != SoundMode.SILENT) voice.prepare()
        // Si ahora se oye menos, lo que se estaba diciendo se corta.
        if (mode != SoundMode.ALL) voice.stop()
        prefs.edit().putString("sound", mode.name).remove("muted").apply()
    }

    /** Lo que se eligió. Hasta la 1.0.41 solo había voz o silencio ("muted"). */
    private fun savedSound(): SoundMode {
        val name = prefs.getString("sound", null)
        return SoundMode.entries.firstOrNull { it.name == name }
            ?: if (prefs.getBoolean("muted", false)) SoundMode.SILENT else SoundMode.ALL
    }

    /** Hace sonar el aviso de radar, para saber cómo es y a qué volumen está. */
    fun sampleRadarSound() = alert(R.raw.radar_ahead, null)

    /**
     * Apuntar o no dónde se queda el coche (Ajustes). Al desactivarlo también se olvida el que
     * hubiera: deja de apuntarse dónde lo dejas, así que en adelante sería un sitio viejo. Devuelve
     * si había uno.
     */
    fun setParkedCarSaving(on: Boolean): Boolean {
        AppSettings.parkedCar.set(on)
        if (on || places.parkedCar.value == null) return false
        places.setParkedCar(null)
        return true
    }

    // ---------------------------------------------------------------- Ubicación

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Cada pantalla que muestra el mapa pide la ubicación con una etiqueta y la suelta al irse. */
    fun acquireLocation(tag: String) {
        locationClients += tag
        refreshLocationUpdates()
    }

    fun releaseLocation(tag: String) {
        locationClients -= tag
        refreshLocationUpdates()
    }

    fun onPermissionsChanged() = refreshLocationUpdates()

    /** NeonNav está en pantalla (AppVisibility). */
    internal fun onAppVisible() {
        getReady()
        BatterySaver.refresh()
        VehicleTracker.onAppVisible()
    }

    /** Ya se ha dicho que el ahorro de batería deja la ruta sin GPS, y no has vuelto a desbloquear el móvil. */
    private var noGpsSaid = false

    /**
     * Se ha apagado la pantalla. Si con ella el ahorro de batería apaga el GPS de una ruta, se dice en el momento,
     * con el móvil todavía en la mano. Con «Solo radares» también: sin GPS no suenan.
     */
    internal fun onScreenOff() {
        if (_state.value !is State.Navigating || noGpsSaid || !BatterySaver.refresh()) return
        noGpsSaid = true
        alert(null, NO_GPS_SPEECH)
    }

    /**
     * Se ha desbloqueado el móvil: si se vuelve a bloquear sin arreglarlo, se dice otra vez. Que la pantalla se
     * encienda un momento, como al llegar un mensaje, no cuenta: en marcha sonaría a cada rato.
     */
    internal fun onUnlocked() {
        noGpsSaid = false
    }

    private fun refreshLocationUpdates() {
        val needed = locationClients.isNotEmpty() || _state.value is State.Navigating
        if (needed && hasLocationPermission()) locationSource.start() else if (!needed) locationSource.stop()
    }

    fun currentLatLon(): LatLon? = _location.value?.takeIf { it.isFresh() }?.let { LatLon(it.lat, it.lon) }

    private fun freshRaw(): Location? =
        lastRaw?.takeIf { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) in 0..MAX_AGE_NANOS }

    private fun currentHeading(): Double? = if (lastSpeed > 2.0) lastBearing else null

    /** La velocidad (m/s) según la última posición, o null si no hay una reciente. */
    fun currentSpeed(): Double? = freshRaw()?.let { lastSpeed }

    @VisibleForTesting
    internal fun onRawLocation(loc: Location) {
        val p = LatLon(loc.latitude, loc.longitude)
        if (_state.value is State.Navigating && isRough(loc)) {
            // Para guiar es peor que nada: falla cientos de metros, así que parecería que te has salido de la
            // ruta y se recalcularía desde donde no estás. Se espera a la siguiente buena.
            lastRaw = loc
            _rawFixes.tryEmit(loc)
            forgotten.moved(p, SystemClock.elapsedRealtime(), doubt = 2.0 * loc.accuracy)
            return
        }
        val prev = lastRaw?.takeUnless { isRough(it) }
        var speed = if (loc.hasSpeed()) loc.speed.toDouble() else -1.0
        if (speed < 0) {
            speed = 0.0
            if (prev != null) {
                val dt = (loc.elapsedRealtimeNanos - prev.elapsedRealtimeNanos) / 1e9
                if (dt in 0.2..10.0) speed = Geo.distance(prev.latitude, prev.longitude, p.lat, p.lon) / dt
            }
        }
        if (loc.hasBearing() && speed > 1.5) {
            lastBearing = loc.bearing.toDouble()
            bearingAnchor = p
        } else {
            val anchor = bearingAnchor
            if (anchor == null) {
                bearingAnchor = p
            } else if (Geo.distance(anchor, p) > 8.0) {
                lastBearing = Geo.bearing(anchor, p)
                bearingAnchor = p
            }
        }
        lastRaw = loc
        _rawFixes.tryEmit(loc)
        lastSpeed = speed
        val accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 20.0
        val st = _state.value
        if (st is State.Navigating) {
            gpsWorks()
            forgotten.moved(p, SystemClock.elapsedRealtime())
            updateNavigation(st, p, speed, accuracy, loc.elapsedRealtimeNanos)
        } else {
            _location.value = UserLocation(p.lat, p.lon, lastBearing, speed, accuracy, onRoute = false, loc.elapsedRealtimeNanos)
        }
        checkRadars(loc.elapsedRealtimeNanos)
        // El automático miró el sol de Gran Canaria a falta de ubicación: ahora, el de donde estás.
        if (!autoThemeHadLocation) checkAutoTheme()
    }

    private fun isRough(loc: Location) = loc.hasAccuracy() && loc.accuracy > GUIDE_ACCURACY_M

    private fun gpsWorks() {
        lastGpsAt = SystemClock.elapsedRealtime()
        _gpsLost.value = false
    }

    /** Durante la ruta, mira de vez en cuando si siguen llegando posiciones buenas. */
    private fun watchGps() {
        gpsJob?.cancel()
        gpsWorks()
        gpsJob = scope.launch {
            while (true) {
                delay(GPS_CHECK_MS)
                if (SystemClock.elapsedRealtime() - lastGpsAt >= GPS_LOST_MS) _gpsLost.value = true
            }
        }
    }

    /**
     * Los radares, con la posición que se acaba de enseñar (pegada a la ruta si se navega). Solo suenan con
     * una ruta puesta; sin ella se ven, en el mapa y en la tarjeta, pero en silencio.
     */
    private fun checkRadars(timeNanos: Long) {
        val u = _location.value?.takeIf { it.timeNanos == timeNanos } ?: return
        val out = radarWatch.update(u.lat, u.lon, u.bearing, u.speed, timeNanos / 1_000_000)
        _radar.value = out.warning
        out.event?.let { _radarEvents.tryEmit(it) }
        if (_state.value !is State.Navigating) return
        val sound = when (out.event) {
            is RadarWatch.Event.Ahead -> R.raw.radar_ahead
            is RadarWatch.Event.Near -> R.raw.radar_near
            else -> null
        }
        alert(sound, out.speech)
    }

    // ---------------------------------------------------------------- El coche

    /**
     * Empieza una sesión en la pantalla del coche. La ubicación sigue activa hasta que se
     * desconecte (aunque en el coche se vea otra app), para saber dónde se queda aparcado.
     */
    fun carConnected() {
        getReady()
        if (carSessions++ == 0) tripStartNanos = SystemClock.elapsedRealtimeNanos()
        _inCar.value = true
        BatterySaver.refresh()
        acquireLocation("car")
    }

    /** Se ha desconectado Android Auto (lo normal: se ha apagado el coche). Ahí se queda aparcado. */
    fun carDisconnected() {
        carSessions = (carSessions - 1).coerceAtLeast(0)
        if (carSessions > 0) return
        // (Si en Ajustes se ha quitado "Guardar dónde aparcas", no se apunta nada.)
        if (AppSettings.parkedCar.value) {
            val now = SystemClock.elapsedRealtimeNanos()
            places.setParkedCar(parkedAfterTrip(places.parkedCar.value, lastRaw, tripStartNanos, now, System.currentTimeMillis()))
        }
        _inCar.value = false
        BatterySaver.refresh()
        releaseLocation("car")
    }

    /**
     * Dónde queda el coche al acabar un viaje:
     * - con una posición reciente, ahí (aunque sea de hace unos minutos: en un garaje se pierde la señal);
     * - si solo hay una vieja pero llegó durante el viaje, el coche se ha movido y no se sabe a dónde: ninguno;
     * - si en todo el viaje no llegó ninguna, no se sabe nada nuevo: el de antes.
     */
    @VisibleForTesting
    internal fun parkedAfterTrip(previous: ParkedCar?, fix: Location?, tripStart: Long, now: Long, nowMillis: Long): ParkedCar? {
        val fixTime = fix?.elapsedRealtimeNanos ?: return previous
        return when {
            now - fixTime in 0..PARKED_MAX_AGE_NANOS -> ParkedCar(fix.latitude, fix.longitude, nowMillis)
            fixTime >= tripStart -> null
            else -> previous
        }
    }

    // ---------------------------------------------------------------- Los vehículos aparcados

    /** Los de [parkedVehicles], ahora. */
    fun parkedNow(): List<ParkedVehicle> {
        val car = places.parkedCar.value.takeUnless { _inCar.value }
        return listOfNotNull(car?.let { ParkedVehicle(ParkedVehicle.CAR, PlaceKind.CAR, PlacesStore.CAR_NAME, it) }) +
            vehicles.all.value.mapNotNull { ParkedVehicle.of(it) }
    }

    /** El vehículo aparcado al que lleva [d], si es uno de ellos. */
    fun parkedAt(d: Destination): ParkedVehicle? = parkedNow().firstOrNull { it.name == d.name && it.destination().sameSpot(d) }

    /** Olvida dónde está aparcado, hasta la próxima vez que te bajes de él. */
    fun forgetParked(p: ParkedVehicle) {
        if (p.key == ParkedVehicle.CAR) places.setParkedCar(null) else vehicles.update(p.key) { it.copy(parked = null, maybeMoved = false) }
    }

    /**
     * La última posición, si dice dónde está el móvil ahora: la de hace unos segundos o, con el GPS puesto
     * desde antes, también la de hace unos minutos (en un garaje se pierde la señal). Si el GPS falta por el
     * ahorro de batería, no: en esos minutos has seguido en marcha.
     */
    internal fun knownFix(): Location? {
        val fix = lastRaw ?: return null
        val tracked = locationSource.running && fix.elapsedRealtimeNanos >= locationSource.startedNanos && !BatterySaver.cuttingNow
        val age = SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos
        return fix.takeIf { age in 0..(if (tracked) PARKED_MAX_AGE_NANOS else JUST_NOW_NANOS) }
    }

    /** Si ahora se puede leer la ubicación: Android no deja con la app cerrada del todo. */
    internal fun canLocate(): Boolean =
        hasLocationPermission() && (locationSource.running || NavigationService.running || AppVisibility.visible)

    // ---------------------------------------------------------------- Rutas

    fun preview(dest: Destination) {
        routeJob?.cancel()
        arrivalJob?.cancel()
        val wasNavigating = _state.value is State.Navigating
        _state.value = State.Preview(dest, route = null, loading = true, error = null)
        if (wasNavigating) endNavigationSideEffects()
        BatterySaver.refresh()
        acquireLocation("preview")
        routeJob = scope.launch {
            try {
                val from = currentLatLon()
                    ?: withTimeoutOrNull(20_000) { _location.filterNotNull().first { it.isFresh() } }?.let { LatLon(it.lat, it.lon) }
                if (from == null) {
                    val msg = if (hasLocationPermission()) "Todavía no tengo tu ubicación GPS" else "Falta el permiso de ubicación"
                    updatePreview(dest) { it.copy(loading = false, error = msg) }
                    return@launch
                }
                val route = ValhallaRouter.route(from, dest.latLon, currentHeading())
                updatePreview(dest) { it.copy(route = route, loading = false, error = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updatePreview(dest) { it.copy(loading = false, error = friendlyError(e)) }
            } finally {
                releaseLocation("preview")
            }
        }
    }

    fun cancelPreview() {
        if (_state.value is State.Preview) {
            routeJob?.cancel()
            _state.value = State.Idle
        }
    }

    fun startNavigation() {
        val st = _state.value as? State.Preview ?: return
        val route = st.route ?: return
        arrivalJob?.cancel()
        // Las misiones y los vehículos aparcados ya tienen su propio apartado: no se repiten en
        // "recientes" (y el sitio de un vehículo, además, deja de valer la próxima vez que se aparca).
        if (missions.at(st.destination) == null && parkedAt(st.destination) == null) places.addRecent(st.destination)
        resetTracking()
        lastRerouteAt = 0L
        _state.value = State.Navigating(st.destination, route, computeProgress(route, 0.0, 0), rerouting = false)
        refreshLocationUpdates()
        BatterySaver.refresh()
        noGpsSaid = false
        NavigationService.start(app)
        watchForgotten()
        watchGps()
        say(route.maneuvers.firstOrNull()?.verbalPre ?: "Iniciando ruta.", interrupt = true)
        freshRaw()?.let { onRawLocation(it) }
    }

    /**
     * Mira de vez en cuando si la ruta se ha quedado puesta sin querer (20 minutos sin moverte y sin ir en
     * el coche ni en otro vehículo: ForgottenRoute) y, si es así, la acaba y lo dice.
     */
    private fun watchForgotten() {
        forgottenJob?.cancel()
        forgotten.reset(SystemClock.elapsedRealtime())
        forgottenJob = scope.launch {
            while (_state.value is State.Navigating) {
                delay(forgottenCheckMs)
                if (_state.value !is State.Navigating) break
                if (forgotten.isForgotten(SystemClock.elapsedRealtime(), _inCar.value || vehicles.riding)) {
                    // (stopNavigation cancela esta tarea, pero lo que queda no espera: se dice igual.)
                    stopNavigation()
                    say(forgotten.farewell())
                    break
                }
            }
        }
    }

    fun stopNavigation() {
        routeJob?.cancel()
        arrivalJob?.cancel()
        val wasNavigating = _state.value is State.Navigating
        _state.value = State.Idle
        if (wasNavigating) voice.stop()
        endNavigationSideEffects()
    }

    private inline fun updatePreview(dest: Destination, change: (State.Preview) -> State.Preview) {
        val cur = _state.value
        if (cur is State.Preview && cur.destination == dest) _state.value = change(cur)
    }

    private fun friendlyError(e: Exception): String = when (e) {
        is UnknownHostException, is SocketTimeoutException -> "Sin conexión con el servidor de rutas"
        else -> e.message ?: "No se pudo calcular la ruta"
    }

    private fun endNavigationSideEffects() {
        forgottenJob?.cancel()
        gpsJob?.cancel()
        _gpsLost.value = false
        // (NavigationService se para solo: puede que siga haciendo falta, si vas en otro vehículo.)
        refreshLocationUpdates()
    }

    private fun resetTracking() {
        searchFrom = 0
        offRouteStrikes = 0
        announcedFar = -1
        announcedNear = -1
    }

    // ---------------------------------------------------------------- Seguimiento

    private fun updateNavigation(st: State.Navigating, p: LatLon, speed: Double, accuracy: Double, timeNanos: Long) {
        val route = st.route
        val lastSegment = route.points.size - 2
        var proj = Geo.nearestOnRoute(route.points, p, searchFrom - 2, searchFrom + 400) ?: return
        if (proj.distance > 60.0) {
            // Quizá nos hemos saltado un trozo (túnel, GPS perdido): buscamos en toda la ruta.
            Geo.nearestOnRoute(route.points, p, 0, lastSegment)?.let { if (it.distance < proj.distance - 5.0) proj = it }
        }
        val threshold = max(35.0, min(80.0, accuracy * 1.5))
        val onRoute = proj.distance <= threshold
        if (onRoute) {
            offRouteStrikes = 0
            searchFrom = proj.segment
        } else {
            offRouteStrikes++
        }

        val segStart = route.cumulative[proj.segment]
        val segEnd = route.cumulative[proj.segment + 1]
        val along = segStart + proj.t * (segEnd - segStart)
        val progress = computeProgress(route, along, proj.segment)

        // Pegamos la flecha a la carretera cuando vamos por la ruta, como en el juego.
        val shown = if (onRoute) proj.point else p
        val bearing = if (onRoute) Geo.bearing(proj.point, pointAt(route, along + 20.0)) else lastBearing
        _location.value = UserLocation(shown.lat, shown.lon, bearing, speed, accuracy, onRoute, timeNanos)

        val previousIndex = st.progress.maneuverIndex
        _state.value = st.copy(progress = progress)
        announce(route, progress, previousIndex, speed)

        val toDestination = Geo.distance(p, st.destination.latLon)
        if ((onRoute && progress.distanceRemaining < 25.0) || toDestination < 25.0) {
            arrive(st)
            return
        }
        if (!onRoute && offRouteStrikes >= 3 && !st.rerouting &&
            SystemClock.elapsedRealtime() - lastRerouteAt > 10_000
        ) {
            reroute(p)
        }
    }

    private fun computeProgress(route: Route, along: Double, segment: Int): Progress {
        val ms = route.maneuvers
        var idx = ms.indexOfFirst { it.beginShapeIndex > 0 && route.metersAt(it.beginShapeIndex) > along + 3.0 }
        if (idx < 0) idx = ms.size - 1
        if (idx == 0) idx = min(1, ms.size - 1)
        val distToManeuver = max(0.0, route.metersAt(ms[idx].beginShapeIndex) - along)
        val remaining = max(0.0, route.totalMeters - along)
        val current = ms[max(0, idx - 1)]
        val curStart = route.metersAt(current.beginShapeIndex)
        val curEnd = route.metersAt(current.endShapeIndex)
        val curLen = curEnd - curStart
        var time = 0.0
        if (curLen > 1.0) time += current.timeSeconds * ((curEnd - along).coerceIn(0.0, curLen) / curLen)
        for (k in idx until ms.size) time += ms[k].timeSeconds
        return Progress(idx, distToManeuver, remaining, time, segment)
    }

    private fun pointAt(route: Route, meters: Double): LatLon = route.pointAt(meters)

    private fun announce(route: Route, p: Progress, previousIndex: Int, speed: Double) {
        val ms = route.maneuvers
        val idx = p.maneuverIndex
        if (idx > previousIndex && previousIndex >= 0) {
            val passed = ms[idx - 1]
            if (p.distanceToManeuver > 2000.0 && passed.verbalPost != null) say(passed.verbalPost)
        }
        val m = ms[idx]
        val prev = ms.getOrNull(idx - 1)
        // "Sal de la rotonda" ya va implícito en "toma la segunda salida": no saturamos con avisos.
        if (m.type == ROUNDABOUT_EXIT && prev?.type == ROUNDABOUT_ENTER && prev.roundaboutExitCount > 0) {
            announcedNear = idx
            announcedFar = idx
            return
        }
        val d = p.distanceToManeuver
        val near = max(45.0, speed * 6.0)
        val far = when {
            speed > 25 -> 1500.0
            speed > 16 -> 800.0
            speed > 8 -> 400.0
            else -> 250.0
        }
        if (announcedNear != idx && d <= near) {
            announcedNear = idx
            announcedFar = idx
            val base = m.verbalPre ?: m.instruction
            val next = ms.getOrNull(idx + 1)
            val gap = if (next != null) route.metersAt(next.beginShapeIndex) - route.metersAt(m.beginShapeIndex) else Double.MAX_VALUE
            val alreadyChained = base.contains("Después", ignoreCase = true) || base.contains("Luego", ignoreCase = true)
            val text = if (next != null && gap < 120.0 && next.type !in DESTINATION_TYPES && next.type != ROUNDABOUT_EXIT && !alreadyChained) {
                "$base Luego, ${Format.lowerFirst(next.verbalAlert ?: next.instruction)}"
            } else {
                base
            }
            say(text)
        } else if (announcedFar != idx && d <= far && d > near * 1.8) {
            announcedFar = idx
            val text = m.verbalAlert ?: m.verbalPre ?: m.instruction
            say("${Format.spokenDistance(d)}, ${Format.lowerFirst(text)}")
        }
    }

    private fun arrive(st: State.Navigating) {
        val lastIndex = st.route.maneuvers.lastIndex
        if (announcedNear != lastIndex) say(st.route.maneuvers.lastOrNull()?.verbalPre ?: "Has llegado a tu destino.")
        if (missions.at(st.destination) != null) {
            say("¡Misión completada!")
        } else if (places.isFavorite(st.destination)) {
            // Un favorito es una misión secundaria.
            say("¡Misión secundaria completada!")
        }
        routeJob?.cancel()
        _state.value = State.Arrived(st.destination)
        endNavigationSideEffects()
        arrivalJob?.cancel()
        arrivalJob = scope.launch {
            delay(15_000)
            if (_state.value is State.Arrived) _state.value = State.Idle
        }
    }

    private fun reroute(from: LatLon) {
        val st = _state.value as? State.Navigating ?: return
        lastRerouteAt = SystemClock.elapsedRealtime()
        _state.value = st.copy(rerouting = true)
        say("Recalculando.", interrupt = true)
        routeJob?.cancel()
        routeJob = scope.launch {
            try {
                val route = ValhallaRouter.route(from, st.destination.latLon, currentHeading())
                val cur = _state.value as? State.Navigating ?: return@launch
                resetTracking()
                _state.value = State.Navigating(cur.destination, route, computeProgress(route, 0.0, 0), rerouting = false)
                freshRaw()?.let { onRawLocation(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val cur = _state.value as? State.Navigating ?: return@launch
                _state.value = cur.copy(rerouting = false)
            }
        }
    }
}
