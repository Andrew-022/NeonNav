package com.neonnav.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.lifecycleScope
import com.neonnav.R
import com.neonnav.model.Destination
import com.neonnav.nav.NavEngine
import com.neonnav.net.PhotonGeocoder
import com.neonnav.places.PlaceCategories
import com.neonnav.places.PlaceCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Búsqueda de destinos en el coche (teclado con el coche parado, o por voz). Sin texto, enseña
 * los tipos de sitio para buscar cerca con un toque (comida, gasolineras…); y si lo que se
 * escribe es uno de ellos ("gasolinera"), lo propone arriba de los resultados.
 */
class SearchCarScreen(carContext: CarContext, private val initialQuery: String?) : Screen(carContext) {

    private var query = initialQuery.orEmpty()
    private var results: List<Destination> = emptyList()
    private var message: String? = null
    private var loading = false
    private var searchJob: Job? = null

    init {
        if (!initialQuery.isNullOrBlank()) search(initialQuery, immediate = true)
    }

    override fun onGetTemplate(): Template {
        val builder = SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) = search(searchText, immediate = false)

            override fun onSearchSubmitted(searchText: String) = search(searchText, immediate = true)
        })
            .setHeaderAction(Action.BACK)
            .setSearchHint("¿A dónde vamos?")
            .setShowKeyboardByDefault(query.isEmpty())
        if (query.isNotEmpty()) builder.setInitialSearchText(query)
        if (loading) {
            builder.setLoading(true)
        } else {
            val list = ItemList.Builder()
            if (results.isEmpty() && query.trim().length < 2) {
                val limit = runCatching {
                    carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
                }.getOrDefault(6).coerceIn(2, 20)
                PlaceCategories.quick.take(limit).forEach { list.addItem(categoryRow(it)) }
            } else {
                PlaceCategories.mentioned(query)?.let { list.addItem(categoryRow(it)) }
            }
            if (results.isEmpty()) list.setNoItemsMessage(message ?: "Escribe o dicta un destino")
            results.forEach { d ->
                val row = Row.Builder()
                    .setTitle(d.name)
                    .setImage(CarNav.icon(carContext, R.drawable.ic_place))
                    .setOnClickListener { choose(d) }
                if (d.address.isNotBlank()) row.addText(d.address)
                list.addItem(row.build())
            }
            builder.setItemList(list.build())
        }
        return builder.build()
    }

    private fun search(text: String, immediate: Boolean) {
        query = text
        searchJob?.cancel()
        val q = text.trim()
        if (q.length < 2) {
            results = emptyList()
            message = null
            loading = false
            invalidate()
            return
        }
        searchJob = lifecycleScope.launch {
            if (immediate) {
                if (results.isEmpty()) {
                    loading = true
                    invalidate()
                }
            } else {
                delay(600)
            }
            try {
                results = PhotonGeocoder.search(q, NavEngine.currentLatLon(), limit = 6)
                message = if (results.isEmpty()) "Sin resultados para \"$q\"" else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results = emptyList()
                message = "No se pudo buscar. ¿Hay conexión?"
            } finally {
                loading = false
            }
            invalidate()
        }
    }

    private fun categoryRow(category: PlaceCategory): Row = Row.Builder()
        .setTitle("${category.title} cerca")
        .setImage(NearbyCarScreen.icon(carContext, category.kind))
        .setOnClickListener { screenManager.push(NearbyCarScreen(carContext, category)) }
        .build()

    private fun choose(d: Destination) {
        NavEngine.preview(d)
        screenManager.push(RoutePreviewCarScreen(carContext))
    }
}
