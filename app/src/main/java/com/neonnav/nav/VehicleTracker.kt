package com.neonnav.nav

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.location.Location
import android.os.SystemClock
import com.neonnav.model.ParkedCar
import com.neonnav.model.Vehicle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Subirse y bajarse de los otros vehículos: se conecta o se desconecta su dispositivo Bluetooth
 * (VehicleReceiver). Al bajarte se apunta dónde está el móvil, que es donde queda aparcado.
 *
 * Con la app cerrada Android no deja leer la ubicación: haría falta el permiso de ubicación «todo el
 * tiempo», que Google Play solo admite con una declaración aparte y su revisión. Por eso:
 * - si NeonNav se abre en algún momento del viaje (o se navega), su servicio sigue en primer plano, sin
 *   usar el GPS, hasta que te bajas, y entonces se apunta solo ([onAppVisible]);
 * - si no, al bajarte sale un aviso, y con tocarlo queda apuntado: tocar un aviso sí da derecho a leer
 *   la ubicación en ese momento ([parkHere]).
 *
 * Todo pasa en el hilo principal.
 */
object VehicleTracker {

    // Un casco puede tener dos enlaces Bluetooth a la vez: el normal (el audio) y el de bajo consumo (la
    // app del fabricante). Te has bajado cuando no queda ninguno.
    const val LINK_CLASSIC = 1
    const val LINK_LE = 2

    /** Está conectado, pero no se sabe por cuál: te has bajado en cuanto se desconecte uno. */
    private const val LINK_UNKNOWN = 0

    /** Tras un viaje más corto que esto, si no se sabe dónde ha quedado, vale donde estaba: el casco se encendió sin más. */
    internal const val SHORT_RIDE_MS = 2 * 60_000L

    /** Cuánto se busca la posición al bajarte. */
    private const val LOCATE_MS = 25_000L

    /** Con esta precisión (m) la posición ya vale; si no llega, la mejor que haya, hasta [WORST_ACCURACY_M]. */
    private const val GOOD_ACCURACY_M = 20f
    private const val WORST_ACCURACY_M = 100f

    /** Una posición de ahora mismo. Con pocos segundos más, en marcha, ya son decenas de metros. */
    private const val FRESH_NANOS = 3_000_000_000L

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<String, Job>()

    private val _locating = MutableStateFlow<Set<String>>(emptySet())

    /** Los vehículos de los que se está buscando ahora mismo dónde han quedado. */
    val locating: StateFlow<Set<String>> = _locating.asStateFlow()

    private val vehicles get() = NavEngine.vehicles

    internal fun init(context: Context) {
        app = context.applicationContext
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _locating.value = emptySet()
    }

    /** Se ha conectado el Bluetooth de [address]: si es de un vehículo, te has subido. */
    fun connected(address: String, link: Int) {
        val v = vehicles.byAddress(address) ?: return
        gotOn(v, link)
        if (AppVisibility.visible) stayForTheRide()
    }

    private fun gotOn(v: Vehicle, link: Int) {
        forget(v.id)
        vehicles.startRide(v.id, link)
    }

    /** Se ha desconectado: te has bajado, y ahí se queda aparcado. */
    fun disconnected(address: String, link: Int) {
        val v = vehicles.byAddress(address) ?: return
        val ride = v.ride
        val left = (ride?.links ?: 0) and link.inv()
        if (ride != null && left != 0) {
            vehicles.update(v.id) { it.copy(ride = ride.copy(links = left)) }
            return
        }
        gotOff(v)
    }

    /**
     * Se ha apagado el Bluetooth del móvil: el dispositivo ya no está conectado, pero de eso Android no
     * manda el aviso de siempre. Solo se sabe con NeonNav en primer plano (NavigationService); si no, se
     * pone al día al abrirlo.
     */
    fun bluetoothOff() = vehicles.all.value.filter { it.ride != null }.forEach { gotOff(it) }

    private fun gotOff(v: Vehicle) {
        val ride = v.ride
        // Si la última posición es buena y de ahora mismo, ahí. Si no, se busca otra y esa queda por si no llega.
        val known = knownFix()
        if (known != null && (good(known) || !NavEngine.canLocate())) {
            park(v.id, known)
            return
        }
        // Mientras no se sepa dónde ha quedado, nada; salvo si el viaje no ha dado para moverlo.
        val short = ride != null && SystemClock.elapsedRealtime() - ride.since < SHORT_RIDE_MS
        vehicles.update(v.id) { it.copy(ride = null, parked = it.parked.takeIf { short }) }
        if (NavEngine.canLocate()) {
            locate(v.id, known) { VehicleNotifications.ask(app, v) }
        } else {
            VehicleNotifications.ask(app, v)
        }
    }

    /** NeonNav está en pantalla. */
    fun onAppVisible() {
        catchUp()
        stayForTheRide()
    }

    /**
     * Si vas en uno de los vehículos, desde ahora el servicio sigue en primer plano hasta que te bajes, y
     * entonces podrá leer la ubicación aunque hayas cerrado NeonNav. Solo se puede con la app en pantalla.
     */
    private fun stayForTheRide() {
        if (vehicles.riding && !NavigationService.running && NavEngine.hasLocationPermission()) NavigationService.start(app)
    }

    /**
     * Mira cómo está cada uno de verdad, por si un aviso no ha llegado: Android no los manda a una app
     * forzada a cerrar, y al añadir un vehículo su dispositivo puede estar ya conectado.
     */
    private fun catchUp() {
        for (v in vehicles.all.value) {
            val connected = isConnected(v.address) ?: continue
            if (connected && v.ride == null) gotOn(v, LINK_UNKNOWN)
            // Te bajaste sin que se supiera: a saber dónde, y donde estaba antes de ese viaje ya no vale.
            if (!connected && v.ride != null) vehicles.update(v.id) { it.copy(ride = null, parked = null) }
        }
    }

    /**
     * Si el dispositivo está conectado ahora mismo, o null si no se puede saber. Android tiene el método
     * (BluetoothDevice.isConnected) pero no lo documenta: si un día deja de estar, todo sigue por los avisos.
     */
    private fun isConnected(address: String): Boolean? = runCatching {
        val device = app.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address)
        BluetoothDevice::class.java.getMethod("isConnected").invoke(device) as Boolean
    }.getOrNull()

    /**
     * Apunta el vehículo donde está el móvil ahora: se ha tocado el aviso, o «Está aquí» en Ajustes.
     * [failed]: no se ha podido ver dónde (de serie, vuelve a salir el aviso).
     */
    fun parkHere(id: String, failed: () -> Unit = { vehicles.get(id)?.let { VehicleNotifications.ask(app, it, retry = true) } }) {
        if (vehicles.get(id) == null) return
        val known = knownFix()
        if (known != null && good(known)) park(id, known) else locate(id, known, failed)
    }

    /** Te has vuelto a subir, o se ha borrado el vehículo: fuera su aviso y su búsqueda. */
    fun forget(id: String) {
        stopLocating(id)
        VehicleNotifications.cancel(app, id)
    }

    private fun park(id: String, at: Location) {
        vehicles.update(id) { it.copy(ride = null, parked = ParkedCar(at.latitude, at.longitude, System.currentTimeMillis())) }
        val v = vehicles.get(id) ?: return
        // En pantalla ya se ve en el mapa: el aviso, solo con la app cerrada.
        if (AppVisibility.visible) VehicleNotifications.cancel(app, id) else VehicleNotifications.parked(app, v)
    }

    /** Busca la posición un rato y apunta ahí el vehículo; si no llega ninguna, vale [fallback]. */
    private fun locate(id: String, fallback: Location?, failed: () -> Unit) {
        jobs.remove(id)?.cancel()
        _locating.value += id
        val tag = "vehicle-$id"
        jobs[id] = scope.launch {
            var best: Location? = null
            NavEngine.acquireLocation(tag)
            try {
                withTimeoutOrNull(LOCATE_MS) {
                    NavEngine.rawFixes.first { fix ->
                        if (fresh(fix) && usable(fix) && fix.accuracy <= (best?.accuracy ?: WORST_ACCURACY_M)) best = fix
                        good(fix)
                    }
                }
            } finally {
                NavEngine.releaseLocation(tag)
            }
            val at = best ?: fallback
            if (at != null) park(id, at) else failed()
            jobs.remove(id)
            _locating.value -= id
        }
    }

    private fun stopLocating(id: String) {
        jobs.remove(id)?.cancel()
        _locating.value -= id
    }

    private fun knownFix(): Location? = NavEngine.knownFix()?.takeIf { usable(it) }

    private fun fresh(fix: Location): Boolean = SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos in 0..FRESH_NANOS

    /** Con el permiso de ubicación aproximada, por ejemplo, la posición puede fallar un par de kilómetros: no sirve. */
    private fun usable(fix: Location): Boolean = fix.hasAccuracy() && fix.accuracy <= WORST_ACCURACY_M

    private fun good(fix: Location): Boolean = fresh(fix) && fix.hasAccuracy() && fix.accuracy <= GOOD_ACCURACY_M
}
