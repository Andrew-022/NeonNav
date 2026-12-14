package com.neonnav.debug

import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentContainerView
import com.google.android.libraries.places.widget.PlaceDetailsCompactFragment
import com.google.android.libraries.places.widget.PlaceLoadListener
import com.google.android.libraries.places.widget.model.Orientation
import com.google.android.material.button.MaterialButton
import com.neonnav.R
import com.neonnav.places.GooglePlaceSheet
import com.neonnav.places.GooglePlaces
import com.google.android.libraries.places.api.model.Place as GooglePlace

/**
 * Solo en la versión de pruebas: las dos fichas de Google de un sitio con los colores de la app, para
 * revisarlas sin buscar nada en el mapa.
 *
 *   adb shell am start -n com.neonnav/.debug.GoogleCardDebugActivity --es place_id <id> --es style purple
 *
 * style: pink (GTA VI), purple (GTA V) o cyan (Vice '86). Sin place_id usa el de ejemplo de la
 * documentación de Google.
 */
class GoogleCardDebugActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val placeId = intent.getStringExtra("place_id") ?: "ChIJN1t_tDeuEmsRUsoyG83frY4"
        val theme = when (intent.getStringExtra("style")) {
            "purple" -> R.style.NeonPlaces_Purple
            "cyan" -> R.style.NeonPlaces_Cyan
            else -> R.style.NeonPlaces_Pink
        }
        val background = Color.parseColor("#14161A")
        val pad = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16f, resources.displayMetrics).toInt()
        val status = TextView(this).apply { setTextColor(Color.WHITE) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(background)
            setPadding(pad, pad, pad, pad)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(pad, pad + bars.top, pad, pad + bars.bottom)
            insets
        }
        root.addView(status)
        val box = FragmentContainerView(this).apply { id = R.id.googlePlaceDebug }
        root.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(MaterialButton(this).apply {
            text = "Ficha completa"
            setOnClickListener {
                GooglePlaceSheet.newInstance(placeId, theme, background).show(supportFragmentManager, GooglePlaceSheet.TAG)
            }
        })
        setContentView(root)

        if (!GooglePlaces.configured) {
            status.text = "Sin clave de Google (NEONNAV_PLACES_API_KEY)"
            return
        }
        status.text = "Cargando $placeId…"
        val compact = supportFragmentManager.findFragmentById(R.id.googlePlaceDebug) as? PlaceDetailsCompactFragment
            ?: PlaceDetailsCompactFragment.newInstance(PlaceDetailsCompactFragment.ALL_CONTENT, Orientation.HORIZONTAL, theme).also {
                supportFragmentManager.beginTransaction().replace(R.id.googlePlaceDebug, it).commitNow()
            }
        compact.setPlaceLoadListener(object : PlaceLoadListener {
            override fun onSuccess(place: GooglePlace) {
                status.text = "Cargada: ${place.displayName}"
            }

            override fun onFailure(e: Exception) {
                status.text = "Error: ${e.message}"
            }
        })
        box.post { compact.loadWithPlaceId(placeId) }
    }
}
