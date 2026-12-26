package com.neonnav.nav

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.neonnav.MainActivity
import com.neonnav.R
import com.neonnav.model.Vehicle

/**
 * Los avisos de los otros vehículos: «¿Has dejado aquí la moto?», para apuntarla con un toque cuando
 * NeonNav estaba cerrado, y que ya está apuntada. (Lo de «Vas en la moto» lo pone NavigationService.)
 */
object VehicleNotifications {
    /** Suena y sale arriba: hay que tocarlo estando todavía junto a la moto. */
    private const val ASK_CHANNEL = "aparcar"

    /** Sin sonido: que vas en ella y que ya está apuntada. */
    const val QUIET_CHANNEL = "vehiculos"

    private const val ID = 43

    /** Pasada media hora ya no estás donde la dejaste: el aviso se quita solo. */
    private const val ASK_TIMEOUT_MS = 30 * 60_000L
    private const val DONE_TIMEOUT_MS = 5 * 60_000L

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(ASK_CHANNEL, "¿Dónde has aparcado?", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Al bajarte de la moto o del otro coche, si no se ha podido apuntar solo dónde queda"
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(QUIET_CHANNEL, "Otros vehículos", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Mientras vas en la moto o en el otro coche, y cuando queda apuntado"
                setShowBadge(false)
            },
        )
    }

    /** «¿Has dejado aquí la moto?»: con tocarlo queda apuntada donde está el móvil. [retry]: antes no se ha podido ver dónde. */
    fun ask(context: Context, v: Vehicle, retry: Boolean = false) {
        val here = parkHere(context, v)
        val title = if (retry) "No he podido ver dónde está ${v.inSentence}" else "¿Has dejado aquí ${v.inSentence}?"
        val text = if (retry) "Toca para volver a intentarlo, mejor al aire libre." else "Toca para apuntar dónde está."
        post(
            context, v,
            builder(context, v, ASK_CHANNEL, title, text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(here)
                .addAction(0, "Está aquí", here)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(ASK_TIMEOUT_MS),
        )
    }

    /** Ya está apuntada: al tocarlo se abre el mapa. */
    fun parked(context: Context, v: Vehicle) {
        val spot = v.parked ?: return
        val see = if (v.kind == Vehicle.Kind.MOTO) "verla" else "verlo"
        val line = ParkedVehicle.parkedLine(ParkedVehicle.placeKind(v.kind), spot)
        post(
            context, v,
            builder(context, v, QUIET_CHANNEL, v.displayName, line, "$line. Toca para $see en el mapa.")
                .setContentIntent(openApp(context))
                .setTimeoutAfter(DONE_TIMEOUT_MS),
        )
    }

    /** Se ha tocado el aviso, pero sin permiso de ubicación no hay nada que hacer: al tocar este, se abre la app, que lo pide. */
    fun noPermission(context: Context, v: Vehicle) {
        post(
            context, v,
            builder(context, v, QUIET_CHANNEL, "Falta el permiso de ubicación", "Toca para abrir NeonNav y darlo: sin él no sé dónde está ${v.inSentence}.")
                .setContentIntent(openApp(context)),
        )
    }

    fun cancel(context: Context, vehicleId: String) =
        context.getSystemService(NotificationManager::class.java).cancel(vehicleId, ID)

    fun icon(kind: Vehicle.Kind): Int = if (kind == Vehicle.Kind.MOTO) R.drawable.ic_moto else R.drawable.ic_car

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun parkHere(context: Context, v: Vehicle): PendingIntent = PendingIntent.getForegroundService(
        context, v.id.hashCode(), NavigationService.parkIntent(context, v.id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** [full]: el texto con el aviso desplegado, si dice algo más. */
    private fun builder(context: Context, v: Vehicle, channel: String, title: String, text: String, full: String = text) =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon(v.kind))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(full))
            .setAutoCancel(true)

    private fun post(context: Context, v: Vehicle, n: NotificationCompat.Builder) {
        ensureChannels(context)
        context.getSystemService(NotificationManager::class.java).notify(v.id, ID, n.build())
    }
}
