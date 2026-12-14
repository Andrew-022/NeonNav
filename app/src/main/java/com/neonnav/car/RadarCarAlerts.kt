package com.neonnav.car

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.model.Alert
import androidx.car.app.model.AlertCallback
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
import com.neonnav.radar.RadarWatch
import kotlinx.coroutines.launch

/**
 * Los avisos de radar en la pantalla del coche: una tarjeta de Android Auto (Alert) desde que
 * empieza el aviso hasta pasar el radar, con los metros bajando como en el móvil, y otra unos
 * segundos al acabar un tramo (RadarAlertPlan decide cuándo). Los radares se ven además en el mapa
 * del coche, y la voz los dice igual que en el móvil. Con un Android Auto antiguo (sin Alert) sale
 * un aviso corto al empezar, sin metros que bajen.
 */
class RadarCarAlerts(private val carContext: CarContext, lifecycle: Lifecycle) : DefaultLifecycleObserver {

    private val plan = RadarAlertPlan()
    private val main = Handler(Looper.getMainLooper())

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        owner.lifecycleScope.launch { NavEngine.radar.collect { w -> plan.onWarning(w)?.let(::run) } }
        owner.lifecycleScope.launch {
            NavEngine.radarEvents.collect { e -> if (e is RadarWatch.Event.SectionEnd) run(plan.onSectionEnd(e)) }
        }
    }

    private fun run(command: RadarAlertPlan.Command) {
        try {
            val alerts = carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_5
            when (command) {
                is RadarAlertPlan.Command.Show -> when {
                    alerts -> appManager().showAlert(alert(command))
                    command.fresh -> CarToast.makeText(carContext, "${command.texts.title} · ${command.texts.subtitle}", CarToast.LENGTH_LONG).show()
                }
                RadarAlertPlan.Command.Dismiss -> if (alerts) appManager().dismissAlert(ALERT_ID)
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo enseñar o quitar el aviso de radar", e)
        }
    }

    private fun appManager(): AppManager = carContext.getCarService(AppManager::class.java)

    private fun alert(c: RadarAlertPlan.Command.Show): Alert {
        val duration = if (c.untilPassed) Alert.DURATION_SHOW_INDEFINITELY.toLong() else DURATION_MS
        return Alert.Builder(ALERT_ID, CarText.create(c.texts.title), duration)
            .setSubtitle(CarText.create(c.texts.subtitle))
            .setIcon(CarIcon.Builder(IconCompat.createWithBitmap(RadarIcons.sign(c.texts.limit, ICON_PX))).build())
            .setCallback(object : AlertCallback {
                override fun onCancel(reason: Int) = closed(c.seq, reason != AlertCallback.REASON_TIMEOUT)
                override fun onDismiss() = closed(c.seq, false)
            })
            .build()
    }

    /** Por si Android Auto avisa desde otro hilo: el plan solo se toca en el principal. */
    private fun closed(seq: Int, byDriver: Boolean) {
        main.post { plan.onClosed(seq, byDriver) }
    }

    companion object {
        private const val TAG = "RadarCarAlerts"
        private const val ALERT_ID = 86

        /** Lo que dura «Fin del tramo». */
        private const val DURATION_MS = 8_000L
        private const val ICON_PX = 128
    }
}
