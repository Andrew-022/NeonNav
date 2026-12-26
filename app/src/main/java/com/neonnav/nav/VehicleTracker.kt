package com.neonnav.nav

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.os.SystemClock
import androidx.core.content.ContextCompat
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
 * Bajarse de los otros vehículos: se desconecta su dispositivo Bluetooth, y donde está el móvil en ese
 * momento es donde queda aparcado.
 *
 * Android avisa de que se desconecta también con NeonNav cerrado, y para eso lo despierta un momento
 * (VehicleReceiver). De que se conecta no hace falta enterarse, y despertarlo gasta: solo se mira con NeonNav
 * abierto, para saber que vas en él ([onAppVisible]). No se busca ni se pregunta nada cada cierto tiempo.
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

    /** Los dos enlaces de un mismo dispositivo se cortan con pocos segundos de diferencia: es la misma parada. */
    private const val SAME_STOP_MS = 30_000L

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

    /** Cuándo te bajaste de cada uno (reloj elapsedRealtime), desde que NeonNav está en marcha. */
    private val lastStop = mutableMapOf<String, Long>()

    /** Si está puesto el aviso de las conexiones ([listen]). */
    private var listening = false

    private val _locating = MutableStateFlow<Set<String>>(emptySet())

    /** Los vehículos de los que se está buscando ahora mismo dónde han quedado. */
    val locating: StateFlow<Set<String>> = _locating.asStateFlow()

    private val vehicles get() = NavEngine.vehicles

    internal fun init(context: Context) {
        app = context.applicationContext
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        lastStop.clear()
        listening = false
        _locating.value = emptySet()
    }

    /** Se ha conectado el Bluetooth de [address], con NeonNav en marcha: si es de un vehículo, te has subido. */
    fun connected(address: String) {
        val v = vehicles.byAddress(address) ?: return
        // A una app parada en segundo plano, Android le guarda los avisos: puede ser uno viejo.
        if (v.ride != null || isConnected(address) == false) return
        gotOn(v)
        if (AppVisibility.visible) stayForTheRide()
    }

    private fun gotOn(v: Vehicle) {
        forget(v.id)
        vehicles.startRide(v.id)
    }

    /**
     * Se ha desconectado: te has bajado, y ahí se queda aparcado. Un casco puede tener dos enlaces a la vez, el
     * normal (el [audio]) y el de bajo consumo (la app del fabricante): si se corta el segundo y sigue el
     * primero, todavía vas en ella.
     */
    fun disconnected(address: String, audio: Boolean) {
        val v = vehicles.byAddress(address) ?: return
        if (!audio && isConnected(address) == true) return
        val now = SystemClock.elapsedRealtime()
        // Ya te habías bajado: es el otro enlace, que tarda un poco más en cortarse.
        if (v.ride == null && lastStop[v.id]?.let { now - it < SAME_STOP_MS } == true) return
        lastStop[v.id] = now
        gotOff(v)
    }

    /**
     * Se ha apagado el Bluetooth del móvil: el dispositivo ya no está conectado, pero de eso Android no
     * manda el aviso de siempre. Solo se sabe con NeonNav en primer plano (NavigationService); si no, se
     * pone al día al abrirlo.
     */
    fun bluetoothOff() = vehicles.all.value.filter { it.ride != null }.forEach { gotOff(it) }

    private fun gotOff(v: Vehicle) {
        // Si la última posición es buena y de ahora mismo, ahí. Si no, se busca otra y esa queda por si no llega.
        val known = knownFix()
        if (known != null && (good(known) || !NavEngine.canLocate())) {
            park(v.id, known)
            return
        }
        // Mientras no se sepa dónde ha quedado, vale lo último que se supo, diciendo que puede no estar ahí:
        // también se apaga y se enciende un casco en casa, con la moto en su sitio.
        vehicles.update(v.id) { it.copy(ride = null, maybeMoved = true) }
        if (NavEngine.canLocate()) {
            locate(v.id, known) { VehicleNotifications.ask(app, v) }
        } else {
            VehicleNotifications.ask(app, v)
        }
    }

    /** NeonNav está en pantalla. */
    fun onAppVisible() {
        wakeOnlyIfNeeded()
        listen()
        catchUp()
        stayForTheRide()
    }

    /** Con la app cerrada, Android solo la despierta por un Bluetooth si hay algún vehículo que apuntar. */
    private fun wakeOnlyIfNeeded() {
        val receiver = ComponentName(app, VehicleReceiver::class.java)
        // (En el manifiesto está apagado.)
        val state = if (vehicles.all.value.isEmpty()) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val pm = app.packageManager
        if (pm.getComponentEnabledSetting(receiver) != state) pm.setComponentEnabledSetting(receiver, state, PackageManager.DONT_KILL_APP)
    }

    /** Mientras NeonNav siga en marcha, también se entera de que te subes: por ejemplo, si te pones el casco después de abrirlo. */
    private fun listen() {
        if (listening || vehicles.all.value.isEmpty()) return
        listening = true
        // «Exported»: el aviso no lo manda el sistema en sí, sino la app de Bluetooth de Android.
        ContextCompat.registerReceiver(app, VehicleReceiver(), IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED), ContextCompat.RECEIVER_EXPORTED)
    }

    /**
     * Si vas en uno de los vehículos, desde ahora el servicio sigue en primer plano hasta que te bajes, y
     * entonces podrá leer la ubicación aunque hayas cerrado NeonNav. Solo se puede con la app en pantalla.
     */
    private fun stayForTheRide() {
        if (vehicles.riding && !NavigationService.running && NavEngine.hasLocationPermission()) NavigationService.start(app)
    }

    /**
     * Mira cómo está cada uno de verdad: con NeonNav cerrado no se sabe que te has subido, y si Android lo
     * había forzado a cerrar, tampoco que te has bajado.
     */
    private fun catchUp() {
        for (v in vehicles.all.value) {
            val connected = isConnected(v.address) ?: continue
            if (connected && v.ride == null) gotOn(v)
            // Te bajaste sin que se supiera: a saber dónde.
            if (!connected && v.ride != null) vehicles.update(v.id) { it.copy(ride = null, maybeMoved = true) }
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
        vehicles.update(id) {
            it.copy(ride = null, parked = ParkedCar(at.latitude, at.longitude, System.currentTimeMillis()), maybeMoved = false)
        }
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
