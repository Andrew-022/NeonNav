package com.neonnav.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.neonnav.geo.Geo
import com.neonnav.map.PlaceIcons
import com.neonnav.model.LatLon
import com.neonnav.nav.NavEngine
import com.neonnav.places.OpeningHours
import com.neonnav.places.Place
import com.neonnav.places.PlaceCategory
import com.neonnav.places.PlaceKind
import com.neonnav.places.PlaceSearch
import com.neonnav.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime

/** Sitios de un tipo cerca del coche ("Comida cerca", "Gasolineras cerca"…), del más cercano al más lejano. */
class NearbyCarScreen(carContext: CarContext, private val category: PlaceCategory) : Screen(carContext) {

    private var places: List<Place>? = null
    private var here: LatLon? = null
    private var error: String? = null

    init {
        // Busca al abrirse la pantalla (y se cancela si se cierra antes de terminar).
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                lifecycleScope.launch { load() }
            }
        })
    }

    override fun onGetTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setTitle("${category.title} cerca")
            .setHeaderAction(Action.BACK)
        val list = places
        if (list == null && error == null) return builder.setLoading(true).build()
        val limit = runCatching {
            carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(6).coerceIn(2, 20)
        val items = ItemList.Builder()
        if (list.isNullOrEmpty()) items.setNoItemsMessage(error ?: "No hay ${category.title.lowercase()} por aquí")
        list.orEmpty().take(limit).forEach { place ->
            val row = Row.Builder()
                .setTitle(place.name)
                .setImage(icon(carContext, place.kind))
                .addText(line(place))
                .setOnClickListener {
                    NavEngine.preview(place.toDestination())
                    screenManager.push(RoutePreviewCarScreen(carContext))
                }
            if (place.address.isNotBlank()) row.addText(place.address)
            items.addItem(row.build())
        }
        return builder.setSingleList(items.build()).build()
    }

    /** "350 m · Restaurante · Abierto". */
    private fun line(place: Place): String {
        val parts = mutableListOf<String>()
        here?.let { parts += Format.distance(Geo.distance(it, place.latLon)) }
        parts += place.subtitle
        when (place.openingHours?.let { OpeningHours.status(it, LocalDateTime.now()) }) {
            is OpeningHours.Status.Open -> parts += "Abierto"
            is OpeningHours.Status.Closed -> parts += "Cerrado"
            null -> Unit
        }
        return parts.joinToString(" · ")
    }

    private suspend fun load() {
        try {
            val loc = NavEngine.currentLatLon()
                ?: withTimeoutOrNull(10_000) { NavEngine.location.filterNotNull().first { it.isFresh() } }?.let { LatLon(it.lat, it.lon) }
            if (loc == null) {
                error = "Todavía no tengo tu ubicación GPS"
            } else {
                here = loc
                places = PlaceSearch.nearby(category, loc, 2500.0).sortedBy { Geo.distance(loc, it.latLon) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "No se pudo buscar. ¿Hay conexión?"
        }
        invalidate()
    }

    companion object {
        /** El icono del tipo de sitio, como en el mapa. */
        fun icon(context: CarContext, kind: PlaceKind): CarIcon =
            CarIcon.Builder(IconCompat.createWithBitmap(PlaceIcons.bitmap(context, NavEngine.currentTheme(), kind))).build()
    }
}
