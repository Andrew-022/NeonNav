package com.neonnav.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Indicaciones por voz en español. Usa el canal de "guía de navegación", así que en el coche
 * baja el volumen de la música mientras habla y suena por los altavoces del vehículo.
 */
class Voice(context: Context) : TextToSpeech.OnInitListener {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    /** El motor de voz de Android, desde [prepare]. */
    private var tts: TextToSpeech? = null

    @Volatile
    private var ready = false
    private var counter = 0
    var muted = false

    /**
     * Arranca el motor de voz, si no lo está ya. Tarda un momento: se pide al abrir la app o NeonNav en el
     * coche, antes de tener nada que decir. Cuando Android la despierta por un Bluetooth no hace falta.
     */
    fun prepare() {
        if (tts == null) tts = TextToSpeech(appContext, this)
    }

    override fun onInit(status: Int) {
        val tts = tts
        if (status != TextToSpeech.SUCCESS || tts == null) return
        val result = tts.setLanguage(Locale.forLanguageTag("es-ES"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.forLanguageTag("es"))
        }
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                if (!tts.isSpeaking) audioManager.abandonAudioFocusRequest(focusRequest)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                audioManager.abandonAudioFocusRequest(focusRequest)
            }
        })
        ready = true
    }

    fun speak(text: String, interrupt: Boolean = false) {
        val tts = tts
        if (tts == null || !ready || muted || text.isBlank()) return
        audioManager.requestAudioFocus(focusRequest)
        val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        tts.speak(text, mode, null, "neonnav-${counter++}")
    }

    fun stop() {
        if (ready) tts?.stop()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
