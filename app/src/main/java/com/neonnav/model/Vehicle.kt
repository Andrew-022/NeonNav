package com.neonnav.model

/**
 * Otro vehículo, además del coche con Android Auto: una moto u otro coche (Ajustes, «Vehículos»). Vas en él
 * mientras está conectado su dispositivo Bluetooth (el casco, el manos libres…), y te has bajado cuando se
 * desconecta.
 */
data class Vehicle(
    val id: String,
    val kind: Kind,
    /** El nombre que le pone el usuario; vacío, el de su tipo ([displayName]). */
    val name: String,
    /** La dirección Bluetooth del dispositivo, por la que se le reconoce, y su nombre, para enseñarlo. */
    val address: String,
    val device: String,
    /** Dónde está aparcado, si se sabe. */
    val parked: ParkedCar? = null,
    /** Te has bajado después y no se sabe dónde: puede que ya no esté en [parked]. */
    val maybeMoved: Boolean = false,
    /** El viaje de ahora, si vas en él. */
    val ride: Ride? = null,
) {
    enum class Kind { MOTO, CAR }

    /** Vas en él, al menos desde [since] (reloj elapsedRealtime, en ms), en el arranque [boot] del móvil. */
    data class Ride(val since: Long, val boot: Int)

    val displayName: String get() = name.ifBlank { defaultName(kind) }

    /** Cómo se le llama en mitad de una frase: "la moto", "el coche" o, si tiene nombre, "«Vespa»". */
    val inSentence: String
        get() = when {
            name.isNotBlank() -> "«$name»"
            kind == Kind.MOTO -> "la moto"
            else -> "el coche"
        }

    companion object {
        fun defaultName(kind: Kind): String = if (kind == Kind.MOTO) "Tu moto" else "Tu otro coche"
    }
}
