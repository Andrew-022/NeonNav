package com.neonnav.nav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.neonnav.MainActivity
import com.neonnav.R
import com.neonnav.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano mientras se navega: mantiene vivo el GPS con la pantalla
 * del móvil apagada o con la app solo en Android Auto.
 */
class NavigationService : Service() {

    private var scope: CoroutineScope? = null
    private var lastText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notification = build("NeonNav", "Navegando…")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo pasar a primer plano", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (scope == null) {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            scope = s
            s.launch {
                NavEngine.state.collect { st ->
                    if (st is NavEngine.State.Navigating) {
                        val p = st.progress
                        val text = "${Format.distance(p.distanceRemaining)} · llegada ${Format.clock(p.timeRemaining)}"
                        if (text != lastText) {
                            lastText = text
                            getSystemService(NotificationManager::class.java)
                                .notify(NOTIFICATION_ID, build(st.destination.name, text))
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    private fun ensureChannel() {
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
    }

    private fun build(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Para acabar la ruta desde la notificación, sin abrir la app (por si se ha quedado puesta).
        val end = PendingIntent.getBroadcast(
            this, 1,
            Intent(this, EndRouteReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Con el móvil bloqueado y el contenido sensible oculto (ajuste de Android), la distancia y la
        // llegada sin el nombre del destino, que puede ser la casa de alguien.
        val locked = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nav)
            .setContentTitle("NeonNav")
            .setContentText(text)
            .build()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nav)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(locked)
            .setContentIntent(open)
            .addAction(0, "Terminar", end)
            .build()
    }

    companion object {
        private const val TAG = "NavigationService"
        private const val CHANNEL_ID = "ruta"
        private const val OLD_CHANNEL_ID = "navigation"
        private const val NOTIFICATION_ID = 42

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, NavigationService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo iniciar el servicio de navegación", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NavigationService::class.java))
        }
    }
}
