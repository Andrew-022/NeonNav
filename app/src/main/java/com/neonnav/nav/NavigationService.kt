package com.neonnav.nav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.neonnav.R
import com.neonnav.model.Vehicle
import com.neonnav.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano mientras se navega: mantiene vivo el GPS con la pantalla del móvil apagada o
 * con la app solo en Android Auto. También mientras vas en otro vehículo (sin usar el GPS) y mientras se
 * busca dónde ha quedado al bajarte: ver VehicleTracker.
 *
 * Se para solo en cuanto no hace falta para nada de eso.
 */
class NavigationService : Service() {

    private var scope: CoroutineScope? = null
    private var lastStartId = 0
    private var shown: Content? = null

    /**
     * Lo que dice la notificación: la ruta o, con [vehicle], lo de ese vehículo. [noGps]: el ahorro de batería
     * deja la ruta sin GPS con la pantalla apagada, y eso va lo primero.
     */
    private data class Content(val title: String, val text: String, val vehicle: Vehicle.Kind? = null, val noGps: Boolean = false)

    private val bluetoothChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_OFF) VehicleTracker.bluetoothOff()
        }
    }

    /** La pantalla y el ahorro de batería, que pueden dejar la ruta sin GPS. */
    private val powerChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> NavEngine.onScreenOff()
                Intent.ACTION_USER_PRESENT -> NavEngine.onUnlocked()
                else -> BatterySaver.refresh()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val power = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        // También «exported»: que se ha desbloqueado lo dice la interfaz de Android, que es otra app. Estos avisos
        // solo los puede mandar Android.
        ContextCompat.registerReceiver(this, powerChanges, power, ContextCompat.RECEIVER_EXPORTED)
        // «Exported»: el aviso no lo manda el sistema en sí, sino la app de Bluetooth de Android.
        ContextCompat.registerReceiver(this, bluetoothChanges, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        ensureChannels()
        // Se ha tocado «¿Has dejado aquí la moto?».
        val park = intent?.takeIf { it.action == ACTION_PARK }?.getStringExtra(EXTRA_VEHICLE)?.let { NavEngine.vehicles.get(it) }
        park?.let { VehicleNotifications.cancel(this, it.id) }
        val content = wanted() ?: park?.let { locating(it) } ?: Content("NeonNav", "Navegando…")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, build(content), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, build(content))
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo pasar a primer plano", e)
            park?.let { VehicleNotifications.noPermission(this, it) }
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        shown = content
        park?.let { VehicleTracker.parkHere(it.id) }
        if (scope == null) {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            scope = s
            s.launch {
                combine(NavEngine.state, NavEngine.vehicles.all, VehicleTracker.locating, BatterySaver.cutsGps, NavEngine.inCar) { _, _, _, _, _ -> }
                    .collect { refresh() }
            }
        }
        refresh()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        unregisterReceiver(bluetoothChanges)
        unregisterReceiver(powerChanges)
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    /** Pone la notificación al día o, si ya no se navega ni se va en ningún vehículo, para el servicio. */
    private fun refresh() {
        val content = wanted()
        if (content == null) {
            // (Con el número del último arranque: si acaban de pedir otro, ese sigue.)
            stopSelf(lastStartId)
        } else if (content != shown) {
            shown = content
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(content))
        }
    }

    /** Lo que toca enseñar ahora, o null si el servicio no hace falta. */
    private fun wanted(): Content? {
        val st = NavEngine.state.value
        if (st is NavEngine.State.Navigating) {
            val p = st.progress
            return Content(
                st.destination.name,
                "${Format.distance(p.distanceRemaining)} · llegada ${Format.clock(p.timeRemaining)}",
                noGps = BatterySaver.cutsGps.value && !NavEngine.inCar.value,
            )
        }
        val vehicles = NavEngine.vehicles.all.value
        vehicles.firstOrNull { it.id in VehicleTracker.locating.value }?.let { return locating(it) }
        return vehicles.firstOrNull { it.ride != null }?.let { v ->
            val it = if (v.kind == Vehicle.Kind.MOTO) "la" else "lo"
            Content("Vas en ${v.inSentence}", "Al bajarte apuntaré dónde $it dejas.", v.kind)
        }
    }

    private fun locating(v: Vehicle) = Content("Apuntando dónde está ${v.inSentence}…", "Buscando tu posición", v.kind)

    private fun ensureChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        // El canal de antes era de importancia baja: en la cortina salía plegado entre los silenciosos,
        // sin el botón Terminar a la vista, y una ruta puesta pasaba desapercibida. Android no deja subir
        // la importancia de un canal ya creado, así que va en uno nuevo (sin sonido ni vibración).
        nm.deleteNotificationChannel(OLD_CHANNEL_ID)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Navegación", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "La ruta en curso, con el botón Terminar"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
        VehicleNotifications.ensureChannels(this)
    }

    private fun build(c: Content): Notification {
        val vehicle = c.vehicle
        if (vehicle != null) {
            return NotificationCompat.Builder(this, VehicleNotifications.QUIET_CHANNEL)
                .setSmallIcon(VehicleNotifications.icon(vehicle))
                .setContentTitle(c.title)
                .setContentText(c.text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(VehicleNotifications.openApp(this))
                .build()
        }
        // Para acabar la ruta desde la notificación, sin abrir la app (por si se ha quedado puesta).
        val end = PendingIntent.getBroadcast(
            this, 1,
            Intent(this, EndRouteReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Con el móvil bloqueado y el contenido sensible oculto (ajuste de Android), la distancia y la
        // llegada sin el nombre del destino, que puede ser la casa de alguien.
        val text = if (c.noGps) getString(R.string.saver_notification) else c.text
        val locked = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nav)
            .setContentTitle("NeonNav")
            .setContentText(text)
            .build()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nav)
            .setContentTitle(c.title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(locked)
            .setContentIntent(VehicleNotifications.openApp(this))
            .addAction(0, "Terminar", end)
            .apply {
                if (c.noGps) {
                    setStyle(NotificationCompat.BigTextStyle().bigText("$text\n${c.text}"))
                    val settings = Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addAction(0, getString(R.string.saver_off), PendingIntent.getActivity(this@NavigationService, 2, settings, PendingIntent.FLAG_IMMUTABLE))
                }
            }
            .build()
    }

    companion object {
        private const val TAG = "NavigationService"
        private const val CHANNEL_ID = "ruta"
        private const val OLD_CHANNEL_ID = "navigation"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_PARK = "com.neonnav.PARK"
        private const val EXTRA_VEHICLE = "vehicle"

        /** Está en primer plano: mientras tanto se puede leer la ubicación aunque la app no se vea. */
        var running = false
            private set

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, NavigationService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo iniciar el servicio de navegación", e)
            }
        }

        /** Apuntar el vehículo [id] donde está el móvil (lo manda el aviso al tocarlo). */
        fun parkIntent(context: Context, id: String): Intent =
            Intent(context, NavigationService::class.java)
                .setAction(ACTION_PARK)
                .setData(Uri.fromParts("neonnav", "vehicle/$id", null))
                .putExtra(EXTRA_VEHICLE, id)
    }
}
