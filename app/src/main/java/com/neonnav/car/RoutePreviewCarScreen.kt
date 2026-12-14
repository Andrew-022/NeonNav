package com.neonnav.car

import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.DurationSpan
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.neonnav.nav.NavEngine
import com.neonnav.util.Format
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/** Vista previa de la ruta en el coche, con el botón "Iniciar". */
class RoutePreviewCarScreen(carContext: CarContext) : Screen(carContext) {

    private var started = false
    private var renderedSignature: String? = null

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                NavEngine.state.collect { st ->
                    when (st) {
                        is NavEngine.State.Preview -> if (signature(st) != renderedSignature) invalidate()
                        is NavEngine.State.Navigating -> {
                            started = true
                            screenManager.popToRoot()
                        }
                        else -> finish()
                    }
                }
            }
        }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                // Volver atrás sin arrancar descarta la ruta.
                if (!started) NavEngine.cancelPreview()
            }
        })
    }

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val st = NavEngine.state.value as? NavEngine.State.Preview
        renderedSignature = st?.let { signature(it) }
        val route = st?.route
        // A casa de un amigo: el título de su misión en vez del nombre del sitio.
        val mission = st?.let { NavEngine.missions.at(it.destination) }
        val name = mission?.displayTitle ?: st?.destination?.name
        if (st == null || st.loading || (route == null && st.error == null)) {
            return RoutePreviewNavigationTemplate.Builder()
                .setTitle(name ?: "Ruta")
                .setHeaderAction(Action.BACK)
                .setLoading(true)
                .build()
        }
        if (route == null) {
            return MessageTemplate.Builder(st.error ?: "No se pudo calcular la ruta")
                .setTitle(name ?: st.destination.name)
                .setHeaderAction(Action.BACK)
                .addAction(CarNav.titledAction("Reintentar", { NavEngine.preview(st.destination) }))
                .build()
        }

        // "12 min · 8,4 km": el coche formatea la duración y la distancia a su manera.
        val title = SpannableString("  ·  ")
        title.setSpan(DurationSpan.create(route.durationSeconds.roundToLong()), 0, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        title.setSpan(DistanceSpan.create(CarNav.distance(route.lengthMeters)), 4, 5, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        val who = mission?.friend?.takeIf { it.isNotBlank() } ?: st.destination.name
        val row = Row.Builder()
            .setTitle(title)
            .addText("Llegada ${Format.clock(route.durationSeconds)} · $who")
            .build()
        val list = ItemList.Builder()
            .addItem(row)
            .setSelectedIndex(0)
            .setOnSelectedListener { }
            .build()

        return RoutePreviewNavigationTemplate.Builder()
            .setTitle(name ?: st.destination.name)
            .setHeaderAction(Action.BACK)
            .setNavigateAction(
                CarNav.titledAction(if (mission != null) "Iniciar misión" else "Iniciar", {
                    started = true
                    NavEngine.startNavigation()
                    screenManager.popToRoot()
                }),
            )
            .setItemList(list)
            .build()
    }

    private fun signature(st: NavEngine.State.Preview): String =
        "${st.destination}|${st.loading}|${st.error}|${st.route?.durationSeconds}"
}
