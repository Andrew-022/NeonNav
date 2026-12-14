package com.neonnav.nav

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Looper
import android.util.Log
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/** GPS del móvil (proveedor "fused" de Google Play Services), una posición por segundo. */
class LocationSource(context: Context, private val onLocation: (Location) -> Unit) {
    private val client = LocationServices.getFusedLocationProviderClient(context.applicationContext)
    private val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
        .setMinUpdateIntervalMillis(500L)
        .build()
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let(onLocation)
        }
    }

    var running = false
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        try {
            client.lastLocation.addOnSuccessListener { loc -> if (loc != null) onLocation(loc) }
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            running = true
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
