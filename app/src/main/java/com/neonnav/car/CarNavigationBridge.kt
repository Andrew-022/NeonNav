package com.neonnav.car

import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.ScreenManager
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Trip
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.neonnav.nav.NavEngine
import com.neonnav.util.Format
import kotlinx.coroutines.launch
import androidx.car.app.navigation.model.Destination as CarDestination

/**
 * Avisa a Android Auto de cuándo estamos guiando (para que otras apps de navegación se callen,
 * y para el cuadro de instrumentos / HUD de los coches que lo soportan).
 */
class CarNavigationBridge(private val carContext: CarContext, lifecycle: Lifecycle) : DefaultLifecycleObserver {

    private val navigationManager = carContext.getCarService(NavigationManager::class.java)
    private var navigating = false
    private var lastTripKey = ""

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        navigationManager.setNavigationManagerCallback(object : NavigationManagerCallback {
            override fun onStopNavigation() {
                NavEngine.stopNavigation()
            }

            override fun onAutoDriveEnabled() {
                CarToast.makeText(carContext, "La conducción simulada no está disponible", CarToast.LENGTH_LONG).show()
            }
        })
        owner.lifecycleScope.launch { NavEngine.state.collect { onState(it) } }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        if (navigating) {
            runCatching { navigationManager.navigationEnded() }
            navigating = false
        }
        runCatching { navigationManager.clearNavigationManagerCallback() }
    }

    private fun onState(st: NavEngine.State) {
        val nowNavigating = st is NavEngine.State.Navigating
        if (nowNavigating && !navigating) {
            navigating = try {
                navigationManager.navigationStarted()
                true
            } catch (e: Exception) {
                Log.w(TAG, "navigationStarted", e)
                false
            }
            lastTripKey = ""
            // Que se vea el guiado aunque estuviéramos en un menú.
            runCatching { carContext.getCarService(ScreenManager::class.java).popToRoot() }
        } else if (!nowNavigating && navigating) {
            runCatching { navigationManager.navigationEnded() }
            navigating = false
        }
        if (st is NavEngine.State.Navigating && navigating) updateTrip(st)
    }

    private fun updateTrip(st: NavEngine.State.Navigating) {
        val p = st.progress
        val maneuver = st.route.maneuvers.getOrNull(p.maneuverIndex) ?: return
        val key = "${p.maneuverIndex}|${Format.distance(p.distanceToManeuver)}|${(p.timeRemaining / 60).toInt()}|${st.rerouting}"
        if (key == lastTripKey) return
        lastTripKey = key
        try {
            val trip = Trip.Builder()
            if (st.rerouting) {
                trip.setLoading(true)
            } else {
                val share = if (p.distanceRemaining > 1.0) (p.distanceToManeuver / p.distanceRemaining).coerceIn(0.0, 1.0) else 0.0
                trip.addStep(CarNav.step(carContext, maneuver), CarNav.travelEstimate(p.distanceToManeuver, p.timeRemaining * share))
                val dest = CarDestination.Builder().setName(st.destination.name)
                if (st.destination.address.isNotBlank()) dest.setAddress(st.destination.address)
                trip.addDestination(dest.build(), CarNav.travelEstimate(p.distanceRemaining, p.timeRemaining))
                st.route.maneuvers.getOrNull(p.maneuverIndex - 1)?.streetNames?.firstOrNull()?.let { trip.setCurrentRoad(it) }
            }
            navigationManager.updateTrip(trip.build())
        } catch (e: Exception) {
            Log.w(TAG, "updateTrip", e)
        }
    }

    private companion object {
        const val TAG = "CarNavigationBridge"
    }
}
