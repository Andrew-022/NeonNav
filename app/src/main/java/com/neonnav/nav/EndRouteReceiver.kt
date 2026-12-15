package com.neonnav.nav

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** El botón «Terminar» de la notificación de la ruta. */
class EndRouteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        NavEngine.stopNavigation()
    }
}
