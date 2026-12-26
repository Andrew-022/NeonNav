package com.neonnav.car

import android.content.Intent
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.neonnav.App
import com.neonnav.nav.NavEngine
import com.neonnav.util.GeoUri

/** Una sesión por cada conexión con el coche: se acaba al desconectar Android Auto (al apagar el coche). */
class NavSession : Session() {

    init {
        // Al desconectar, donde esté el móvil es donde se queda aparcado el coche.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) = NavEngine.carConnected()
            override fun onDestroy(owner: LifecycleOwner) = NavEngine.carDisconnected()
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        App.refreshGoogleFavorites(carContext)
        val renderer = CarMapRenderer(carContext, lifecycle)
        CarNavigationBridge(carContext, lifecycle)
        RadarCarAlerts(carContext, lifecycle)

        val main = MainCarScreen(carContext, renderer)
        val screenManager = carContext.getCarService(ScreenManager::class.java)
        if (!NavEngine.hasLocationPermission()) {
            screenManager.push(main)
            return PermissionCarScreen(carContext)
        }
        val extra = screenForIntent(intent) ?: return main
        screenManager.push(main)
        return extra
    }

    override fun onNewIntent(intent: Intent) {
        val screen = screenForIntent(intent) ?: return
        val screenManager = carContext.getCarService(ScreenManager::class.java)
        screenManager.popToRoot()
        screenManager.push(screen)
    }

    /** "Navegar a..." desde el Asistente de Google o desde otra app del coche. */
    private fun screenForIntent(intent: Intent): Screen? {
        if (intent.action != CarContext.ACTION_NAVIGATE) return null
        return when (val target = GeoUri.parse(intent.data)) {
            is GeoUri.Target.Coords -> {
                NavEngine.preview(target.destination)
                RoutePreviewCarScreen(carContext)
            }
            is GeoUri.Target.Query -> SearchCarScreen(carContext, target.text)
            null -> null
        }
    }
}
