package com.neonnav.car

import android.util.Log
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.model.Alert
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.neonnav.map.RadarIcons
import com.neonnav.nav.NavEngine
import com.neonnav.radar.Radar
import com.neonnav.radar.RadarWatch
import com.neonnav.util.Format
import kotlinx.coroutines.launch

/**
 * Los avisos de radar en la pantalla del coche: una tarjeta de Android Auto (Alert) durante unos
 * segundos al empezar cada aviso y al acabar un tramo. Los radares se ven además en el mapa del coche,
 * y la voz los dice igual que en el móvil. Con un Android Auto antiguo (sin Alert) sale como aviso corto.
 */
class RadarCarAlerts(private val carContext: CarContext, lifecycle: Lifecycle) : DefaultLifecycleObserver {

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        owner.lifecycleScope.launch { NavEngine.radarEvents.collect { show(it) } }
    }

    private fun show(event: RadarWatch.Event) {
        val t = texts(event)
        try {
            if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_5) {
                val alert = Alert.Builder(ALERT_ID, CarText.create(t.title), DURATION_MS)
                    .setSubtitle(CarText.create(t.subtitle))
                    .setIcon(CarIcon.Builder(IconCompat.createWithBitmap(RadarIcons.sign(t.limit, ICON_PX))).build())
                    .build()
                carContext.getCarService(AppManager::class.java).showAlert(alert)
            } else {
                CarToast.makeText(carContext, "${t.title} · ${t.subtitle}", CarToast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo enseñar el aviso de radar", e)
        }
    }

    internal data class Texts(val title: String, val subtitle: String, val limit: Int?)

    companion object {
        private const val TAG = "RadarCarAlerts"
        private const val ALERT_ID = 86
        private const val DURATION_MS = 8_000L
        private const val ICON_PX = 128

        /** Lo que pone la tarjeta: "Radar · 100 km/h" / "A 450 m · GC-1 · km 15,3". */
        internal fun texts(e: RadarWatch.Event): Texts = when (e) {
            is RadarWatch.Event.Ahead -> {
                val what = if (e.radar.kind == Radar.Kind.SECTION_START) "Radar de tramo" else "Radar"
                Texts(what + (e.radar.limit?.let { " · $it km/h" } ?: ""), "A ${Format.distance(e.distance)} · ${e.radar.label}", e.radar.limit)
            }
            is RadarWatch.Event.SectionEnd ->
                Texts("Fin del tramo", e.averageKmh?.let { "Tu media: $it km/h" } ?: e.radar.label, e.radar.limit)
        }
    }
}
