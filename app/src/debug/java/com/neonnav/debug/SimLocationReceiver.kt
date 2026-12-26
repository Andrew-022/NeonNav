package com.neonnav.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.SystemClock
import android.util.Log
import com.neonnav.nav.LocationSource
import com.neonnav.nav.NavEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Solo en la versión de pruebas: posiciones simuladas para NeonNav mandadas desde el PC, para hacer
 * capturas en un móvil de verdad (el GPS simulado del sistema no llega a la ubicación de Google que
 * usa la app). Mientras dura, NeonNav no escucha el GPS de verdad. Solo lo puede mandar adb, que
 * tiene el permiso DUMP:
 *
 *     adb shell am broadcast -n com.neonnav.dev/com.neonnav.debug.SimLocationReceiver --ed lat 28.1 --ed lon -15.4 --ef speed 15 --ef bearing 150
 *     adb shell am broadcast -n com.neonnav.dev/com.neonnav.debug.SimLocationReceiver --ez stop true
 *
 * Desde la primera, lo que se oye (frases y avisos de radar) sale también en logcat, como NeonNavVoz.
 *
 * También, para probar sin esperar 20 minutos que una ruta olvidada se acaba sola (mirando cada 10 s):
 *
 *     adb shell am broadcast -n com.neonnav.dev/com.neonnav.debug.SimLocationReceiver --el olvido_s 60
 *
 * Y para ver qué tal llega el GPS de verdad (con la pantalla apagada, con el ahorro de batería…): apunta en
 * logcat, como NeonNavGps, la precisión de cada posición y cuánto ha pasado desde la anterior, nunca dónde es:
 *
 *     adb shell am broadcast -n com.neonnav.dev/com.neonnav.debug.SimLocationReceiver --ez registro true
 *
 * Con una posición simulada, `--ef precision 300` la hace imprecisa, como las de las antenas de telefonía.
 */
class SimLocationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        NavEngine.onSpeak = { Log.i("NeonNavVoz", it) }
        NavEngine.onSound = { Log.i("NeonNavVoz", "sonido: ${context.resources.getResourceEntryName(it)}") }
        if (intent.hasExtra("olvido_s")) {
            NavEngine.forgotten.limitMs = intent.getLongExtra("olvido_s", 1200L) * 1000L
            NavEngine.forgottenCheckMs = 10_000L
        }
        if (intent.getBooleanExtra("registro", false)) logFixes()
        if (intent.getBooleanExtra("stop", false)) {
            restoreGps()
            return
        }
        val lat = intent.getDoubleExtra("lat", Double.NaN)
        val lon = intent.getDoubleExtra("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return
        muteGps(context)
        val location = Location("sim").apply {
            latitude = lat
            longitude = lon
            accuracy = intent.getFloatExtra("precision", 3f)
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            if (intent.hasExtra("speed")) speed = intent.getFloatExtra("speed", 0f)
            if (intent.hasExtra("bearing")) bearing = intent.getFloatExtra("bearing", 0f)
        }
        NavEngine.onRawLocation(location)
    }

    private companion object {
        private var log: Job? = null

        fun logFixes() {
            if (log != null) return
            var last = 0L
            log = CoroutineScope(Dispatchers.Main).launch {
                NavEngine.rawFixes.collect {
                    val now = SystemClock.elapsedRealtime()
                    val gap = if (last == 0L) 0.0 else (now - last) / 1000.0
                    val age = (now - it.elapsedRealtimeNanos / 1_000_000) / 1000.0
                    last = now
                    Log.i("NeonNavGps", "precisión %.0f m, %.1f s después de la anterior, con %.1f s de edad".format(it.accuracy, gap, age))
                }
            }
        }

        /** El GPS de verdad de NeonNav, guardado mientras se simula. */
        var realSource: LocationSource? = null
        val sourceField = NavEngine::class.java.getDeclaredField("locationSource").apply { isAccessible = true }

        /** Cambia el GPS de NeonNav por uno que no avisa de nada. */
        fun muteGps(context: Context) {
            if (realSource != null) return
            val real = sourceField.get(NavEngine) as LocationSource
            real.stop()
            realSource = real
            sourceField.set(NavEngine, LocationSource(context) { })
        }

        /** Vuelve a poner el GPS de verdad. */
        fun restoreGps() {
            val real = realSource ?: return
            (sourceField.get(NavEngine) as LocationSource).stop()
            sourceField.set(NavEngine, real)
            realSource = null
            NavEngine.onPermissionsChanged()
        }
    }
}
