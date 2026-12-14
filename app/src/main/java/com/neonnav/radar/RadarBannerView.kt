package com.neonnav.radar

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.neonnav.R
import com.neonnav.map.RadarIcons
import com.neonnav.nav.NavEngine
import com.neonnav.util.Format
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * La tarjeta del aviso de radar en el móvil, debajo de las indicaciones: la señal con el límite, la
 * distancia y la carretera. Dentro de un tramo, la velocidad media y lo que queda. En rojo si vas
 * por encima del límite. Se conecta sola a NavEngine.radar mientras está en pantalla.
 */
class RadarBannerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private val sign = ImageView(context)
    private val title = TextView(context, null, 0, R.style.HudBig)
    private val subtitle = TextView(context, null, 0, R.style.HudText)
    private val normalColor = title.currentTextColor
    private var signLimit: Int? = NO_SIGN
    private var job: Job? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        sign.contentDescription = null
        addView(sign, LayoutParams(dp(SIGN_DP), dp(SIGN_DP)))
        val texts = LinearLayout(context).apply { orientation = VERTICAL }
        texts.addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        texts.addView(subtitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val owner = findViewTreeLifecycleOwner() ?: return
        job?.cancel()
        job = owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) { NavEngine.radar.collect { show(it) } }
        }
    }

    override fun onDetachedFromWindow() {
        job?.cancel()
        job = null
        super.onDetachedFromWindow()
    }

    fun show(w: RadarWatch.Warning?) {
        if (w == null) {
            visibility = GONE
            return
        }
        val r = w.radar
        if (signLimit != r.limit) {
            sign.setImageBitmap(RadarIcons.sign(r.limit, dp(SIGN_DP)))
            signLimit = r.limit
        }
        if (w.inSection) {
            title.text = w.averageKmh?.let { "Media $it km/h" } ?: "Tramo"
            subtitle.text = "Radar de tramo · quedan ${Format.distance(w.distance)}"
        } else {
            title.text = Format.distance(w.distance)
            subtitle.text = (if (r.kind == Radar.Kind.SECTION_START) "Radar de tramo · " else "Radar · ") + r.label
        }
        title.setTextColor(if (w.over) OVER_COLOR else normalColor)
        visibility = VISIBLE
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val SIGN_DP = 52
        const val NO_SIGN = -1
        val OVER_COLOR = Color.parseColor("#ff5252")
    }
}
