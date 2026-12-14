package com.neonnav.places

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentContainerView
import com.google.android.libraries.places.widget.PlaceDetailsFragment
import com.google.android.libraries.places.widget.PlaceLoadListener
import com.google.android.libraries.places.widget.model.Orientation
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.neonnav.R
import kotlin.math.roundToInt
import com.google.android.libraries.places.api.model.Place as GooglePlace

/**
 * La ficha completa de Google de un sitio (fotos, reseñas, horario, teléfono, web…) en una hoja que
 * sube desde abajo. La abre el botón Reseñas de la tarjeta del sitio. Se cierra deslizándola hacia
 * abajo, tocando fuera o con Atrás.
 */
class GooglePlaceSheet : BottomSheetDialogFragment() {

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val args = requireArguments()
        val radius = dp(18).toFloat()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.82f).roundToInt())
            background = GradientDrawable().apply {
                setColor(args.getInt(ARG_BACKGROUND))
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
                setStroke(1.coerceAtLeast(dp(1) / 2), Color.argb(0x33, 255, 255, 255))
            }
        }
        // Asa de arrastre, como en las hojas de Google Maps.
        root.addView(FrameLayout(ctx).apply {
            addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(Color.argb(0x66, 255, 255, 255))
                }
            }, FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(22)))
        root.addView(FragmentContainerView(ctx).apply {
            id = R.id.googlePlaceFull
            setPadding(dp(8), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            v.setPadding(0, 0, 0, insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val args = requireArguments()
        val placeId = args.getString(ARG_PLACE_ID)
        if (placeId == null) {
            dismissAllowingStateLoss()
            return
        }
        val details = childFragmentManager.findFragmentById(R.id.googlePlaceFull) as? PlaceDetailsFragment
            ?: PlaceDetailsFragment.newInstance(CONTENT, Orientation.VERTICAL, args.getInt(ARG_THEME)).also {
                childFragmentManager.beginTransaction().replace(R.id.googlePlaceFull, it).commitNow()
            }
        details.setPlaceLoadListener(object : PlaceLoadListener {
            override fun onSuccess(place: GooglePlace) = Unit

            override fun onFailure(e: Exception) {
                if (!isAdded) return
                Toast.makeText(requireContext(), "No se pudo cargar la ficha de Google", Toast.LENGTH_SHORT).show()
                dismissAllowingStateLoss()
            }
        })
        // Una sola carga por apertura (cada una cuenta para la cuota de Google). Tras girar la pantalla la
        // ficha vuelve vacía, así que entonces se carga otra vez.
        view.post { if (isAdded) details.loadWithPlaceId(placeId) }
    }

    override fun onStart() {
        super.onStart()
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        // El fondo, con sus esquinas, lo pone la vista; el de la hoja de Material sobra.
        dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val TAG = "google_place"
        private const val ARG_PLACE_ID = "place_id"
        private const val ARG_THEME = "theme"
        private const val ARG_BACKGROUND = "background"

        /** Todo lo que sabe enseñar la ficha, menos el Plus Code, que aquí no aporta nada. */
        private val CONTENT = PlaceDetailsFragment.ALL_CONTENT.filter { it != PlaceDetailsFragment.Content.PLUS_CODE }

        fun newInstance(placeId: String, theme: Int, background: Int) = GooglePlaceSheet().apply {
            arguments = bundleOf(ARG_PLACE_ID to placeId, ARG_THEME to theme, ARG_BACKGROUND to background)
        }
    }
}
