package com.neonnav.car

import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.neonnav.R
import com.neonnav.nav.NavEngine
import com.neonnav.nav.SoundMode
import com.neonnav.util.Format
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Pantalla principal en el coche: mapa a pantalla completa + tarjeta de guiado. */
class MainCarScreen(carContext: CarContext, private val renderer: CarMapRenderer) : Screen(carContext) {

    private var renderedSignature: String? = null

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(NavEngine.state, NavEngine.themeId, NavEngine.sound) { st, theme, sound -> signature(st, theme, sound) }
                    .collect { sig -> if (sig != renderedSignature) invalidate() }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val st = NavEngine.state.value
        renderedSignature = signature(st, NavEngine.themeId.value, NavEngine.sound.value)
        return try {
            buildTemplate(st)
        } catch (e: Exception) {
            // Nunca dejar el coche sin pantalla: si algo falla, mapa con lo mínimo.
            Log.e(TAG, "Error creando la plantilla", e)
            NavigationTemplate.Builder()
                .setActionStrip(ActionStrip.Builder().addAction(searchAction()).build())
                .setMapActionStrip(mapActionStrip())
                .build()
        }
    }

    internal fun buildTemplate(st: NavEngine.State): Template {
        val theme = NavEngine.currentTheme()
        val card = theme.color("card")
        val builder = NavigationTemplate.Builder()
            .setBackgroundColor(CarColor.createCustom(card, card))
            .setMapActionStrip(mapActionStrip())
            .setPanModeListener { }

        when (st) {
            NavEngine.State.Idle -> {
                builder.setActionStrip(
                    ActionStrip.Builder()
                        .addAction(searchAction())
                        .addAction(CarNav.iconAction(carContext, R.drawable.ic_star) { screenManager.push(PlacesCarScreen(carContext)) })
                        .addAction(themeAction())
                        .addAction(soundAction())
                        .build(),
                )
            }

            is NavEngine.State.Preview -> {
                val route = st.route
                val mission = NavEngine.missions.at(st.destination)
                val text = when {
                    st.loading -> "Calculando ruta…"
                    st.error != null -> st.error
                    route != null -> "${Format.duration(route.durationSeconds)} · ${Format.distance(route.lengthMeters)} · " +
                        "llegada ${Format.clock(route.durationSeconds)}"
                    else -> st.destination.address
                }
                // Una misión: su título, el amigo delante y su icono con la foto.
                builder.setNavigationInfo(
                    MessageInfo.Builder(mission?.displayTitle ?: st.destination.name)
                        .setText(if (mission != null && mission.friend.isNotBlank()) "${mission.friend} · $text" else text)
                        .setImage(if (mission != null) CarNav.missionIcon(carContext, mission) else CarNav.icon(carContext, R.drawable.ic_place))
                        .build(),
                )
                val actions = ActionStrip.Builder()
                if (route != null) {
                    actions.addAction(CarNav.titledAction(if (mission != null) "Iniciar misión" else "Iniciar", { NavEngine.startNavigation() }))
                } else if (st.error != null) {
                    actions.addAction(CarNav.titledAction("Reintentar", { NavEngine.preview(st.destination) }))
                }
                actions.addAction(CarNav.iconAction(carContext, R.drawable.ic_close) { NavEngine.cancelPreview() })
                builder.setActionStrip(actions.build())
            }

            is NavEngine.State.Navigating -> {
                val p = st.progress
                val ms = st.route.maneuvers
                val current = ms.getOrNull(p.maneuverIndex)
                val info = if (st.rerouting || current == null) {
                    RoutingInfo.Builder().setLoading(true).build()
                } else {
                    val routing = RoutingInfo.Builder()
                        .setCurrentStep(CarNav.step(carContext, current), CarNav.distance(p.distanceToManeuver))
                    ms.getOrNull(p.maneuverIndex + 1)?.let { routing.setNextStep(CarNav.step(carContext, it)) }
                    routing.build()
                }
                builder.setNavigationInfo(info)
                builder.setDestinationTravelEstimate(CarNav.travelEstimate(p.distanceRemaining, p.timeRemaining))
                builder.setActionStrip(
                    ActionStrip.Builder()
                        .addAction(CarNav.titledAction("Salir", { NavEngine.stopNavigation() }))
                        .addAction(soundAction())
                        .addAction(themeAction())
                        .build(),
                )
            }

            is NavEngine.State.Arrived -> {
                val mission = NavEngine.missions.at(st.destination)
                val info = if (mission != null) {
                    MessageInfo.Builder("¡Misión completada!")
                        .setText(listOf(mission.displayTitle, mission.friend).filter { it.isNotBlank() }.distinct().joinToString(" · "))
                        .setImage(CarNav.missionIcon(carContext, mission))
                } else if (NavEngine.places.isFavorite(st.destination)) {
                    // Un favorito es una misión secundaria.
                    MessageInfo.Builder("¡Misión secundaria completada!")
                        .setText(st.destination.name)
                        .setImage(CarNav.icon(carContext, R.drawable.ic_star))
                } else {
                    MessageInfo.Builder("Has llegado")
                        .setText(st.destination.name)
                        .setImage(CarNav.icon(carContext, R.drawable.ic_man_destination))
                }
                builder.setNavigationInfo(info.build())
                builder.setActionStrip(
                    ActionStrip.Builder()
                        .addAction(CarNav.titledAction("OK", { NavEngine.stopNavigation() }))
                        .build(),
                )
            }
        }
        return builder.build()
    }

    private fun searchAction(): Action =
        CarNav.titledAction("Buscar", { screenManager.push(SearchCarScreen(carContext, null)) }, carContext, R.drawable.ic_search)

    private fun themeAction(): Action = CarNav.iconAction(carContext, R.drawable.ic_layers) {
        CarToast.makeText(carContext, "Estilo: ${NavEngine.cycleTheme()}", CarToast.LENGTH_SHORT).show()
    }

    /** El altavoz: cada toque pasa de todo a solo radares, a silencio y otra vez a todo, y dice cuál queda. */
    private fun soundAction(): Action = CarNav.iconAction(carContext, NavEngine.sound.value.icon) {
        val mode = NavEngine.sound.value.next
        NavEngine.setSound(mode)
        CarToast.makeText(carContext, mode.title, CarToast.LENGTH_SHORT).show()
    }

    private fun mapActionStrip(): ActionStrip = ActionStrip.Builder()
        .addAction(Action.PAN)
        .addAction(CarNav.iconAction(carContext, R.drawable.ic_my_location) { renderer.recenter() })
        .addAction(CarNav.iconAction(carContext, R.drawable.ic_zoom_in) { renderer.zoomBy(1.0) })
        .addAction(CarNav.iconAction(carContext, R.drawable.ic_zoom_out) { renderer.zoomBy(-1.0) })
        .build()

    /** Solo se repinta la plantilla cuando cambia algo que se ve (no en cada posición GPS). */
    private fun signature(st: NavEngine.State, theme: String, sound: SoundMode): String {
        val base = when (st) {
            NavEngine.State.Idle -> "idle"
            is NavEngine.State.Preview ->
                "preview|${st.destination}|${st.loading}|${st.error}|${st.route?.durationSeconds}"
            is NavEngine.State.Navigating -> {
                val p = st.progress
                "nav|${p.maneuverIndex}|${Format.distance(p.distanceToManeuver)}|${(p.timeRemaining / 60).roundToInt()}|" +
                    "${Format.distance(p.distanceRemaining)}|${st.rerouting}|${st.route.lengthMeters}"
            }
            is NavEngine.State.Arrived -> "arrived|${st.destination}"
        }
        return "$base|$theme|$sound"
    }

    private companion object {
        const val TAG = "MainCarScreen"
    }
}
