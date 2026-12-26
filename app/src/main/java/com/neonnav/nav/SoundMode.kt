package com.neonnav.nav

import androidx.annotation.DrawableRes
import com.neonnav.R

/**
 * Lo que se oye, como en Google Maps. Se elige con el altavoz del mapa, en el móvil o en el coche; lo
 * que se ve (las indicaciones, la tarjeta del radar) sale igual con los tres.
 */
enum class SoundMode(val title: String, @DrawableRes val icon: Int) {
    ALL("Indicaciones completas", R.drawable.ic_volume_on),

    /** Los avisos de radar, con su sonido y su frase. De la ruta no se dice nada. */
    RADARS("Solo radares", R.drawable.ic_sound_radars),

    SILENT("En silencio", R.drawable.ic_volume_off),
    ;

    /** El que le sigue: el altavoz del coche los va pasando, para no tener que mirar la pantalla. */
    val next: SoundMode get() = entries[(ordinal + 1) % entries.size]
}
