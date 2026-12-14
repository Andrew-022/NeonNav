package com.neonnav.map

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import org.maplibre.android.maps.MapView
import kotlin.math.max

/**
 * Solo en las versiones de prueba (no en la que se instala para usar): cada 2 segundos escribe
 * en el registro del sistema (logcat, etiqueta "NeonNavFps") cuántos fotogramas por segundo pinta
 * el mapa y cuánto tarda en preparar cada uno (media y peor). Sirve para medir si va fluido.
 *
 *   adb logcat -s NeonNavFps
 */
class FrameStats private constructor(private val name: String) : MapView.OnDidFinishRenderingFrameListener {
    private var start = 0L
    private var frames = 0
    private var encodeSum = 0.0
    private var encodeMax = 0.0
    private var renderSum = 0.0

    override fun onDidFinishRenderingFrame(fully: Boolean, frameEncodingTime: Double, frameRenderingTime: Double) {
        val now = SystemClock.elapsedRealtime()
        if (start == 0L) start = now
        frames++
        encodeSum += frameEncodingTime
        encodeMax = max(encodeMax, frameEncodingTime)
        renderSum += frameRenderingTime
        val elapsed = now - start
        if (elapsed >= 2000) {
            Log.i(
                TAG,
                "%s fps=%.1f prepara=%.1fms peor=%.1fms dibuja=%.1fms".format(
                    name,
                    frames * 1000.0 / elapsed,
                    encodeSum / frames * 1000,
                    encodeMax * 1000,
                    renderSum / frames * 1000,
                ),
            )
            start = now
            frames = 0
            encodeSum = 0.0
            encodeMax = 0.0
            renderSum = 0.0
        }
    }

    companion object {
        private const val TAG = "NeonNavFps"

        /** Lo engancha al mapa si la app es una versión de prueba; si no, no hace nada. */
        fun attach(context: Context, mapView: MapView, name: String) {
            if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
            mapView.addOnDidFinishRenderingFrameListener(FrameStats(name))
        }
    }
}
