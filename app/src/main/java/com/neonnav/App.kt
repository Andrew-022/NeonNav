package com.neonnav

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.neonnav.nav.AppVisibility
import com.neonnav.nav.NavEngine
import com.neonnav.places.GooglePlaces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Lo justo para arrancar. Android también despierta la app un momento, sin abrirla, cuando se desconecta un
 * Bluetooth (VehicleReceiver): lo que pesa se prepara al abrirla de verdad. El motor del mapa, donde se crea
 * cada mapa; los radares y la voz, en NavEngine; y Google, en MainActivity.
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Los datos de otra instalación pasados por cable, si los hay: antes de abrir nada de lo guardado.
        DataImport.run(this)
        // La app siempre va en oscuro; así las fichas de Google (que siguen el modo del sistema) también.
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        NavEngine.init(this)
        registerActivityLifecycleCallbacks(AppVisibility)
        // Las misiones que trae la versión de pruebas (seed.json, si lo hay; la de Google Play no lo lleva):
        // solo la primera vez, o sus fotos si llegan después.
        NavEngine.missions.applyBundledSeed()
    }

    companion object {
        private var favoritesDone = false

        /**
         * Los favoritos de Google: su posición se pide otra vez antes de que pasen los 30 días que sus normas
         * dejan guardarla (sin conexión, se intenta la próxima vez). Al abrir NeonNav en el móvil o en el coche.
         */
        fun refreshGoogleFavorites(context: Context) {
            if (favoritesDone || !GooglePlaces.configured || !NavEngine.places.googleFavoritesNeedRefresh()) return
            favoritesDone = true
            GooglePlaces.init(context)
            CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                NavEngine.places.refreshGoogleFavorites { GooglePlaces.locationOf(it) }
            }
        }
    }
}
