package com.neonnav.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SectionedItemList
import androidx.car.app.model.Template
import com.neonnav.R
import com.neonnav.geo.Geo
import com.neonnav.model.Destination
import com.neonnav.model.Mission
import com.neonnav.nav.NavEngine
import com.neonnav.nav.ParkedVehicle
import com.neonnav.places.PlaceKind
import com.neonnav.util.Format
import kotlin.math.max

/** Casa, los otros vehículos aparcados, misiones, favoritos y destinos recientes (los mismos que en el móvil). */
class PlacesCarScreen(carContext: CarContext) : Screen(carContext) {

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val maxItems = runCatching {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(6).coerceIn(2, 12)
        // La casa y los otros vehículos aparcados (el coche no: vas en él), arriba del todo y fuera de las demás listas.
        val home = NavEngine.places.home.value
        val parked = NavEngine.parkedNow().take(2)
        val limit = (maxItems - parked.size - (if (home != null) 1 else 0)).coerceAtLeast(1)
        val here = NavEngine.currentLatLon()
        val allMissions = NavEngine.missions.all().let { all ->
            if (here == null) all else all.sortedBy { Geo.distance(here, it.place.latLon) }
        }
        // Un favorito en el sitio de una misión ya sale como misión.
        val allFavorites = NavEngine.places.favorites()
            .filterNot { NavEngine.missions.at(it) != null || home?.sameSpot(it) == true }
        val allRecents = NavEngine.places.recents()
            .filterNot { r -> allFavorites.any { it.sameSpot(r) } || NavEngine.missions.at(r) != null || home?.sameSpot(r) == true }
        // Las misiones primero, pero sin quitarles todo el sitio a favoritos y recientes.
        val missions = allMissions.take(if (allFavorites.isEmpty() && allRecents.isEmpty()) limit else max(1, limit / 2))
        val favorites = allFavorites.take(limit - missions.size)
        val recents = allRecents.take((limit - missions.size - favorites.size).coerceAtLeast(0))

        val builder = ListTemplate.Builder()
            .setTitle(if (missions.isEmpty()) "Mis sitios" else "Misiones y sitios")
            .setHeaderAction(Action.BACK)
        if (home == null && parked.isEmpty() && missions.isEmpty() && favorites.isEmpty() && recents.isEmpty()) {
            builder.setSingleList(
                ItemList.Builder()
                    .setNoItemsMessage("Aún no hay sitios. Guarda tu casa, marca favoritos con la estrella o crea misiones en el móvil.")
                    .build(),
            )
        } else {
            if (home != null) builder.addSectionedList(SectionedItemList.create(list(listOf(home), R.drawable.ic_home), "Casa"))
            if (parked.isNotEmpty()) builder.addSectionedList(SectionedItemList.create(parkedList(parked), "Vehículos"))
            if (missions.isNotEmpty()) builder.addSectionedList(SectionedItemList.create(missionList(missions), "Misiones"))
            // Los favoritos son las misiones secundarias, como en el panel de misiones del móvil.
            if (favorites.isNotEmpty()) builder.addSectionedList(SectionedItemList.create(list(favorites, R.drawable.ic_star), "Misiones secundarias"))
            if (recents.isNotEmpty()) builder.addSectionedList(SectionedItemList.create(list(recents, R.drawable.ic_place), "Recientes"))
        }
        return builder.build()
    }

    private fun missionList(items: List<Mission>): ItemList {
        val here = NavEngine.currentLatLon()
        val list = ItemList.Builder()
        items.forEach { m ->
            val line = listOfNotNull(
                m.friend.takeIf { it.isNotBlank() },
                here?.let { Format.distance(Geo.distance(it, m.place.latLon)) },
            ).joinToString(" · ")
            val row = Row.Builder()
                .setTitle(m.displayTitle)
                .setImage(CarNav.missionIcon(carContext, m))
                .setOnClickListener { go(m.destination()) }
            if (line.isNotBlank()) row.addText(line)
            list.addItem(row.build())
        }
        return list.build()
    }

    /** La moto, "Aparcada hoy a las 18:42". */
    private fun parkedList(items: List<ParkedVehicle>): ItemList {
        val list = ItemList.Builder()
        items.forEach { list.addItem(row(it.destination(), if (it.kind == PlaceKind.MOTO) R.drawable.ic_moto else R.drawable.ic_car)) }
        return list.build()
    }

    private fun list(items: List<Destination>, icon: Int): ItemList {
        val list = ItemList.Builder()
        items.forEach { list.addItem(row(it, icon)) }
        return list.build()
    }

    private fun row(d: Destination, icon: Int): Row {
        val row = Row.Builder()
            .setTitle(d.name)
            .setImage(CarNav.icon(carContext, icon))
            .setOnClickListener { go(d) }
        if (d.address.isNotBlank()) row.addText(d.address)
        return row.build()
    }

    private fun go(d: Destination) {
        NavEngine.preview(d)
        screenManager.push(RoutePreviewCarScreen(carContext))
    }
}
