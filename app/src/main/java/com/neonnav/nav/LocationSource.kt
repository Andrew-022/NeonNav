package com.neonnav.nav

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * GPS del móvil (proveedor "fused" de Google Play Services), una posición por segundo. Solo mientras se
 * ve un mapa (la app en pantalla o el coche conectado) o se navega: NavEngine.acquireLocation.
 */
class LocationSource(context: Context, private val onLocation: (Location) -> Unit) {
    private val client by lazy { LocationServices.getFusedLocationProviderClient(context.applicationContext) }
    // Tampoco más de una por segundo si otra app pide el GPS más a menudo: cada posición mueve la flecha.
    private val request by lazy {
        LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(1000L)
            .build()
    }
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let(onLocation)
        }
    }

    var running = false
        private set

    /** Desde cuándo está puesto (reloj elapsedRealtimeNanos). */
    var startedNanos = 0L
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        try {
            client.lastLocation.addOnSuccessListener { loc -> if (loc != null) onLocation(loc) }
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            running = true
            startedNanos = SystemClock.elapsedRealtimeNanos()
        } catch (e: SecurityException) {
            Log.w("LocationSource", "Sin permiso de ubicación", e)
        }
    }

    fun stop() {
        if (!running) return
        running = false
        client.removeLocationUpdates(callback)
    }
}
