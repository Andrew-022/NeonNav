package com.neonnav.car

import android.graphics.Bitmap
import androidx.car.app.CarContext
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.OnClickListener
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.core.graphics.drawable.IconCompat
import com.neonnav.map.MapIcons
import com.neonnav.model.Mission
import com.neonnav.nav.ManeuverIcons
import com.neonnav.nav.NavEngine
import com.neonnav.util.Format
import java.util.TimeZone
import kotlin.math.roundToLong
import com.neonnav.model.Maneuver as NavManeuver

/** Traducción de nuestras rutas (Valhalla) a los modelos de Android Auto. */
object CarNav {

    fun icon(context: CarContext, res: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(context, res)).build()

    /** Una imagen ya pintada (el icono de una misión, con la foto del amigo). */
    fun bitmapIcon(bitmap: Bitmap): CarIcon = CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()

    /** El icono redondo de una misión, como en el mapa. */
    fun missionIcon(context: CarContext, m: Mission, sizeDp: Int = 64): CarIcon =
        bitmapIcon(MapIcons.missionBlip(context, m, NavEngine.missions.photo(m), sizeDp))

    fun iconAction(context: CarContext, res: Int, listener: OnClickListener): Action =
        Action.Builder().setIcon(icon(context, res)).setOnClickListener(listener).build()

    fun titledAction(title: String, listener: OnClickListener, context: CarContext? = null, res: Int = 0): Action {
        val b = Action.Builder().setTitle(title).setOnClickListener(listener)
        if (context != null && res != 0) b.setIcon(icon(context, res))
        return b.build()
    }

    fun distance(meters: Double): Distance {
        val m = meters.coerceAtLeast(0.0)
        return when {
            m < 950 -> Distance.create(Format.roundMeters(m).toDouble(), Distance.UNIT_METERS)
            m < 10_000 -> Distance.create(m / 1000.0, Distance.UNIT_KILOMETERS_P1)
            else -> Distance.create(m / 1000.0, Distance.UNIT_KILOMETERS)
        }
    }

    fun travelEstimate(meters: Double, seconds: Double): TravelEstimate {
        val secs = seconds.coerceAtLeast(0.0)
        val arrival = DateTimeWithZone.create(System.currentTimeMillis() + (secs * 1000).toLong(), TimeZone.getDefault())
        return TravelEstimate.Builder(distance(meters), arrival)
            .setRemainingTimeSeconds(secs.roundToLong())
            .build()
    }

    /** Tipos de maniobra de Valhalla → tipos de Android Auto (en España las rotondas giran a izquierdas: CCW). */
    fun maneuverType(m: NavManeuver): Int = when (m.type) {
        1, 2, 3 -> Maneuver.TYPE_DEPART
        4 -> Maneuver.TYPE_DESTINATION
        5 -> Maneuver.TYPE_DESTINATION_RIGHT
        6 -> Maneuver.TYPE_DESTINATION_LEFT
        7 -> Maneuver.TYPE_NAME_CHANGE
        8, 17, 22, 29 -> Maneuver.TYPE_STRAIGHT
        9 -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
        10 -> Maneuver.TYPE_TURN_NORMAL_RIGHT
        11 -> Maneuver.TYPE_TURN_SHARP_RIGHT
        12 -> Maneuver.TYPE_U_TURN_RIGHT
        13 -> Maneuver.TYPE_U_TURN_LEFT
        14 -> Maneuver.TYPE_TURN_SHARP_LEFT
        15 -> Maneuver.TYPE_TURN_NORMAL_LEFT
        16 -> Maneuver.TYPE_TURN_SLIGHT_LEFT
        18 -> Maneuver.TYPE_ON_RAMP_SLIGHT_RIGHT
        19 -> Maneuver.TYPE_ON_RAMP_SLIGHT_LEFT
        20 -> Maneuver.TYPE_OFF_RAMP_SLIGHT_RIGHT
        21 -> Maneuver.TYPE_OFF_RAMP_SLIGHT_LEFT
        23 -> Maneuver.TYPE_KEEP_RIGHT
        24 -> Maneuver.TYPE_KEEP_LEFT
        25 -> Maneuver.TYPE_MERGE_SIDE_UNSPECIFIED
        26 -> if (m.roundaboutExitCount > 0) Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW else Maneuver.TYPE_ROUNDABOUT_ENTER_CCW
        27 -> Maneuver.TYPE_ROUNDABOUT_EXIT_CCW
        28 -> Maneuver.TYPE_FERRY_BOAT
        37 -> Maneuver.TYPE_MERGE_RIGHT
        38 -> Maneuver.TYPE_MERGE_LEFT
        else -> Maneuver.TYPE_UNKNOWN
    }

    fun maneuver(context: CarContext, m: NavManeuver): Maneuver {
        val type = maneuverType(m)
        val b = Maneuver.Builder(type).setIcon(icon(context, ManeuverIcons.forType(m.type)))
        if (type == Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW) b.setRoundaboutExitNumber(m.roundaboutExitCount)
        return b.build()
    }

    fun step(context: CarContext, m: NavManeuver): Step {
        val cue = m.instruction.ifBlank { "Continúe" }
        val b = Step.Builder(cue).setManeuver(maneuver(context, m))
        m.streetNames.firstOrNull()?.takeIf { it.isNotBlank() }?.let { b.setRoad(it) }
        return b.build()
    }
}
