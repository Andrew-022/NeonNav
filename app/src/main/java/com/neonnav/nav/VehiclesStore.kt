package com.neonnav.nav

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.neonnav.model.Destination
import com.neonnav.model.ParkedCar
import com.neonnav.model.Vehicle
import com.neonnav.places.PlaceKind
import com.neonnav.util.Format
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Un vehículo aparcado, como sale en el mapa y en las listas: el coche de Android Auto ([CAR]) u otro.
 * [maybeMoved]: puede que ya no esté ahí (ver Vehicle).
 */
data class ParkedVehicle(val key: String, val kind: PlaceKind, val name: String, val spot: ParkedCar, val maybeMoved: Boolean = false) {

    /** Para ir hasta él: "Tu moto", "Aparcada hoy a las 18:42". */
    fun destination(now: Long = System.currentTimeMillis()): Destination = Destination(name, line(now), spot.lat, spot.lon)

    /** "Aparcada hoy a las 18:42" o, si puede que ya no esté ahí, "Vista por última vez hoy a las 18:42". */
    fun line(now: Long = System.currentTimeMillis()): String {
        val moto = kind == PlaceKind.MOTO
        val what = if (maybeMoved) (if (moto) "Vista por última vez" else "Visto por última vez") else (if (moto) "Aparcada" else "Aparcado")
        return "$what ${Format.dayAndTime(spot.savedAt, now)}"
    }

    companion object {
        /** La clave del coche de Android Auto; la de los demás es su id. */
        const val CAR = "car"

        fun of(v: Vehicle): ParkedVehicle? =
            v.parked?.takeIf { v.ride == null }?.let { ParkedVehicle(v.id, placeKind(v.kind), v.displayName, it, v.maybeMoved) }

        private fun placeKind(kind: Vehicle.Kind): PlaceKind = if (kind == Vehicle.Kind.MOTO) PlaceKind.MOTO else PlaceKind.CAR
    }
}

/**
 * Los otros vehículos (Ajustes, «Vehículos») y dónde está aparcado cada uno. Van en las preferencias de
 * los sitios, como el coche: así el paso de datos por cable (DataImport) también se los lleva.
 */
class VehiclesStore(context: Context) {
    private val prefs = context.getSharedPreferences("places", Context.MODE_PRIVATE)

    /** Cuántas veces ha arrancado el móvil: un viaje de antes de reiniciarlo ya no vale. */
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private val _all = MutableStateFlow(read())
    val all: StateFlow<List<Vehicle>> = _all.asStateFlow()

    /** Si vas ahora mismo en alguno. */
    val riding: Boolean get() = _all.value.any { it.ride != null }

    fun get(id: String): Vehicle? = _all.value.firstOrNull { it.id == id }

    fun byAddress(address: String): Vehicle? = _all.value.firstOrNull { it.address.equals(address, ignoreCase = true) }

    /** Añade un vehículo nuevo y lo devuelve. */
    fun add(kind: Vehicle.Kind, name: String, address: String, device: String): Vehicle {
        val v = Vehicle(UUID.randomUUID().toString(), kind, name.trim(), address, device)
        write(_all.value + v)
        return v
    }

    /** Cambia el vehículo [id], si sigue estando. */
    fun update(id: String, change: (Vehicle) -> Vehicle) {
        write(_all.value.map { if (it.id == id) change(it) else it })
    }

    fun delete(id: String) = write(_all.value.filterNot { it.id == id })

    /** Vas en él desde ahora. */
    fun startRide(id: String) = update(id) { it.copy(ride = Vehicle.Ride(SystemClock.elapsedRealtime(), boot)) }

    private fun read(): List<Vehicle> {
        val arr = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { o -> runCatching { fromJson(o) }.getOrNull() } }
    }

    private fun fromJson(o: JSONObject): Vehicle {
        val saved = o.optJSONObject("ride")?.let { Vehicle.Ride(it.getLong("since"), it.getInt("boot")) }
        // Un viaje a medias de antes de reiniciar el móvil (o de hace muchas horas: se perdió la
        // desconexión): ya no vas en él, y no se sabe dónde quedó.
        val ride = saved?.takeIf { it.boot == boot && SystemClock.elapsedRealtime() - it.since in 0..RIDE_MAX_MS }
        val lost = saved != null && ride == null
        return Vehicle(
            id = o.getString("id"),
            kind = Vehicle.Kind.valueOf(o.getString("kind")),
            name = o.optString("name"),
            address = o.getString("address"),
            device = o.optString("device"),
            parked = o.optJSONObject("parked")?.let { ParkedCar(it.getDouble("lat"), it.getDouble("lon"), it.getLong("at")) },
            maybeMoved = lost || o.optBoolean("maybeMoved"),
            ride = ride,
        )
    }

    /** Se escribe en el momento ([commit]): al bajarte, la app puede cerrarse enseguida. */
    private fun write(list: List<Vehicle>) {
        val arr = JSONArray()
        list.forEach { v ->
            val o = JSONObject().put("id", v.id).put("kind", v.kind.name).put("name", v.name).put("address", v.address).put("device", v.device)
            v.parked?.let { o.put("parked", JSONObject().put("lat", it.lat).put("lon", it.lon).put("at", it.savedAt)) }
            if (v.maybeMoved) o.put("maybeMoved", true)
            v.ride?.let { o.put("ride", JSONObject().put("since", it.since).put("boot", it.boot)) }
            arr.put(o)
        }
        prefs.edit().putString(KEY, arr.toString()).commit()
        _all.value = list
    }

    private companion object {
        const val KEY = "vehicles"

        /** Un viaje de más de 12 horas no es un viaje: se perdió el aviso de la desconexión. */
        const val RIDE_MAX_MS = 12 * 60 * 60_000L
    }
}
