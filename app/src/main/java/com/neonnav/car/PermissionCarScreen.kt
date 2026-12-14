package com.neonnav.car

import android.Manifest
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Template
import com.neonnav.nav.NavEngine

/** Se muestra si aún no se ha dado permiso de ubicación en el móvil. */
class PermissionCarScreen(carContext: CarContext) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val grant = Action.Builder()
            .setTitle("Dar permiso")
            .setBackgroundColor(CarColor.PRIMARY)
            .setOnClickListener(
                ParkedOnlyOnClickListener.create {
                    carContext.requestPermissions(
                        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    ) { _, _ ->
                        NavEngine.onPermissionsChanged()
                        if (NavEngine.hasLocationPermission()) {
                            finish()
                        } else {
                            CarToast.makeText(carContext, "Sin ubicación no puedo guiarte", CarToast.LENGTH_LONG).show()
                        }
                    }
                },
            )
            .build()
        return MessageTemplate.Builder(
            "Para guiarte necesito tu ubicación. Con el coche parado, pulsa el botón y acepta el permiso en el móvil.",
        )
            .setTitle("Permiso de ubicación")
            .setHeaderAction(Action.APP_ICON)
            .addAction(grant)
            .build()
    }
}
