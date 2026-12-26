package com.neonnav

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.neonnav.nav.AppVisibility
import com.neonnav.nav.NavEngine
import com.neonnav.places.GooglePlaces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Los datos de otra instalación pasados por cable, si los hay: antes de abrir nada de lo guardado.
        DataImport.run(this)
        // La app siempre va en oscuro; así las fichas de Google (que siguen el modo del sistema) también.
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        MapLibre.getInstance(this)
        NavEngine.init(this)
        registerActivityLifecycleCallbacks(AppVisibility)
        // Las misiones que trae la versión de pruebas (seed.json, si lo hay; la de Google Play no lo lleva):
        // solo la primera vez, o sus fotos si llegan después.
        NavEngine.missions.applyBundledSeed()
        // Fichas de Google: solo si al compilar se puso una clave.
        GooglePlaces.init(this)
        // Los favoritos de Google: su posición se pide otra vez antes de que pasen los 30 días que
        // sus normas dejan guardarla (sin conexión, se intenta la próxima vez).
        if (GooglePlaces.configured && NavEngine.places.googleFavoritesNeedRefresh()) {
            CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                NavEngine.places.refreshGoogleFavorites { GooglePlaces.locationOf(it) }
            }
        }
    }
}
