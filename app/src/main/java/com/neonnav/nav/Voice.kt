package com.neonnav.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.annotation.RawRes
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Indicaciones por voz en español, y los avisos sonoros de los radares. Usa el canal de "guía de
 * navegación", así que en el coche baja el volumen de la música mientras habla (o suena un aviso) y
 * se oye por los altavoces del vehículo.
 */
class Voice(context: Context) : TextToSpeech.OnInitListener {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val soundAttributes = AudioAttributes.Builder(attributes)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    /** El motor de voz de Android, desde [prepare]. */
    private var tts: TextToSpeech? = null

    @Volatile
    private var ready = false
    private var counter = 0

    /** Los avisos que están sonando ahora (la voz avisa de que ha acabado desde otro hilo). */
    private val sounds = CopyOnWriteArraySet<MediaPlayer>()

    /** No se oye nada: ni la voz ni los avisos. */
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

            override fun onDone(utteranceId: String?) = releaseFocus()

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = releaseFocus()
        })
        ready = true
    }

    /** Dice [text] detrás de lo que se esté diciendo o, con [interrupt], en su lugar. Devuelve si se va a oír. */
    fun speak(text: String, interrupt: Boolean = false): Boolean {
        val tts = tts
        if (tts == null || !ready || muted || text.isBlank()) return false
        audioManager.requestAudioFocus(focusRequest)
        val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val queued = tts.speak(text, mode, null, "neonnav-${counter++}") == TextToSpeech.SUCCESS
        if (!queued) releaseFocus()
        return queued
    }

    /** Hace sonar el aviso [sound] al momento, aunque se esté diciendo algo, y detrás dice [text]. */
    fun alert(@RawRes sound: Int, text: String? = null) {
        if (muted) return
        val player = MediaPlayer.create(appContext, sound, soundAttributes, audioManager.generateAudioSessionId())
        if (player == null) {
            // Sin sonido, que no falte la frase.
            text?.let { speak(it) }
            return
        }
        sounds += player
        audioManager.requestAudioFocus(focusRequest)
        player.setOnCompletionListener {
            sounds -= it
            it.release()
            // Con una frase detrás, la música sigue baja hasta que acabe de decirla.
            if (text == null || !speak(text)) releaseFocus()
        }
        player.start()
    }

    fun stop() {
        if (ready) tts?.stop()
        sounds.forEach { it.release() }
        sounds.clear()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    /** La música vuelve a su volumen, si ya no queda nada sonando. */
    private fun releaseFocus() {
        if (sounds.isEmpty() && tts?.isSpeaking != true) audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
