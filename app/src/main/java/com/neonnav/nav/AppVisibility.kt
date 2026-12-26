package com.neonnav.nav

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** Si NeonNav está en pantalla, con cualquiera de sus pantallas (App la registra al arrancar). */
object AppVisibility : Application.ActivityLifecycleCallbacks {
    private var resumed = 0

    val visible: Boolean get() = resumed > 0

    override fun onActivityResumed(activity: Activity) {
        resumed++
        NavEngine.onAppVisible()
    }

    override fun onActivityPaused(activity: Activity) {
        resumed = (resumed - 1).coerceAtLeast(0)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
