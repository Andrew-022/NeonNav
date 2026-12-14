package com.neonnav.nav

import com.neonnav.R

/** Icono de flecha para cada tipo de maniobra de Valhalla. */
object ManeuverIcons {
    fun forType(type: Int): Int = when (type) {
        4, 5, 6 -> R.drawable.ic_man_destination
        9, 18, 20, 23 -> R.drawable.ic_man_slight_right
        16, 19, 21, 24 -> R.drawable.ic_man_slight_left
        10 -> R.drawable.ic_man_right
        15 -> R.drawable.ic_man_left
        11 -> R.drawable.ic_man_sharp_right
        14 -> R.drawable.ic_man_sharp_left
        12 -> R.drawable.ic_man_uturn_right
        13 -> R.drawable.ic_man_uturn
        25, 37, 38 -> R.drawable.ic_man_merge
        26, 27 -> R.drawable.ic_man_roundabout
        else -> R.drawable.ic_man_straight
    }
}
