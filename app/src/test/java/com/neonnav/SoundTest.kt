package com.neonnav

import android.app.Application
import android.content.Context
import android.graphics.Color
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.car.app.OnDoneCallback
import androidx.car.app.model.Action
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.testing.TestAppManager
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.neonnav.car.CarMapRenderer
import com.neonnav.car.MainCarScreen
import com.neonnav.geo.Geo
import com.neonnav.model.Destination
import com.neonnav.model.LatLon
import com.neonnav.model.Maneuver
import com.neonnav.model.Route
import com.neonnav.nav.NavEngine
import com.neonnav.nav.SoundMode
import com.neonnav.nav.Voice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowTextToSpeech
import java.time.Duration

/** Lo que se oye: los avisos sonoros de los radares y el altavoz (todo, solo radares o silencio). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SoundTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val looper = shadowOf(Looper.getMainLooper())
    private val spoken = mutableListOf<String>()
    private val sounds = mutableListOf<String>()

    @Before
    fun setUp() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(SOUND_MS, 0) }
        start()
    }

    @After
    fun tearDown() {
        NavEngine.onSpeak = null
        NavEngine.onSound = null
        NavEngine.setStateForTest(NavEngine.State.Idle)
    }

    /** Como al abrir la app. */
    private fun start() {
        NavEngine.init(app)
        NavEngine.awaitRadars()
        NavEngine.onSpeak = { spoken += it }
        NavEngine.onSound = { sounds += app.resources.getResourceEntryName(it) }
    }

    // ------------------------------------------------------------------ Los tres modos

    @Test
    fun eachModeLetsItsOwnBeHeard() {
        listen(SoundMode.ALL)
        assertEquals(listOf("radar_ahead", "radar_near"), sounds)
        assertEquals(spoken.toString(), "Iniciando ruta.", spoken.first())
        assertEquals(spoken.toString(), 1, spoken.count { it.startsWith("Radar a ") })

        listen(SoundMode.RADARS)
        assertEquals(listOf("radar_ahead", "radar_near"), sounds)
        assertTrue("De la ruta, nada: $spoken", spoken.single().startsWith("Radar a ") && spoken.single().endsWith("límite 100."))

        listen(SoundMode.SILENT)
        assertEquals(emptyList<String>(), sounds + spoken)
    }

    @Test
    fun withoutARouteRadarsAreSeenButNotHeard() {
        for (mode in SoundMode.entries) {
            assertTrue("La tarjeta sale igual", listen(mode, withRoute = false))
            assertEquals(mode.title, emptyList<String>(), sounds + spoken)
        }
        // El de muestra, al elegir «Solo radares» en el menú, sí: es para saber cómo suena.
        NavEngine.setSound(SoundMode.RADARS)
        NavEngine.sampleRadarSound()
        assertEquals(listOf("radar_ahead"), sounds)
    }

    @Test
    fun theChoiceIsKept() {
        assertEquals(SoundMode.ALL, NavEngine.sound.value)
        for (mode in listOf(SoundMode.RADARS, SoundMode.SILENT, SoundMode.ALL)) {
            NavEngine.setSound(mode)
            start()
            assertEquals(mode, NavEngine.sound.value)
        }
    }

    @Test
    fun whoHadTheVoiceMutedStaysInSilence() {
        prefs.edit().remove("sound").putBoolean("muted", true).commit()
        start()
        assertEquals(SoundMode.SILENT, NavEngine.sound.value)
        // Lo viejo deja de contar en cuanto se elige algo.
        NavEngine.setSound(SoundMode.ALL)
        assertFalse(prefs.contains("muted"))
        start()
        assertEquals(SoundMode.ALL, NavEngine.sound.value)
        // Algo que no se entiende (un modo que ya no existe) no deja la app muda.
        prefs.edit().putString("sound", "OTRO").commit()
        start()
        assertEquals(SoundMode.ALL, NavEngine.sound.value)
    }

    // ------------------------------------------------------------------ El sonido y, detrás, la frase

    @Test
    fun thePhraseComesAfterTheSoundAndTheMusicWaits() {
        val players = mutableListOf<MediaPlayer>()
        ShadowMediaPlayer.setCreateListener { player, _ -> players += player }
        val (voice, tts) = voice()
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))

        voice.alert(R.raw.radar_ahead, "Radar a 500 metros, límite 100.")
        val player = players.single()
        assertTrue(player.isPlaying)
        // Por el canal de las indicaciones: en el coche baja la música y sale por sus altavoces.
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, audio.lastAudioFocusRequest.audioFocusRequest.audioAttributes.usage)
        assertNull("Todavía no se dice nada", tts.lastSpokenText)
        while (tts.lastSpokenText == null) looper.runOneTask()
        assertEquals("Radar a 500 metros, límite 100.", tts.lastSpokenText)
        assertNull("La música sigue baja entre el sonido y la frase", audio.lastAbandonedAudioFocusRequest)
        looper.idle()
        assertNotNull("Y vuelve al acabar", audio.lastAbandonedAudioFocusRequest)

        // Uno sin frase la suelta al acabar de sonar.
        voice.alert(R.raw.radar_near)
        assertEquals(2, players.size)
        looper.idleFor(Duration.ofMillis(SOUND_MS + 50L))
        assertEquals(1, tts.spokenTextList.size)
    }

    /** No arranca hasta que se vaya a oír algo: ni al despertarla Android por un Bluetooth ni en silencio. */
    @Test
    fun theVoiceEngineOnlyStartsWhenItIsNeeded() {
        NavEngine.init(app)
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        NavEngine.setSound(SoundMode.SILENT)
        NavEngine.onAppVisible()
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        NavEngine.setSound(SoundMode.RADARS)
        assertNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
    }

    @Test
    fun silenceCutsWhatIsSounding() {
        val (voice, tts) = voice()
        voice.alert(R.raw.radar_ahead, "Radar a 500 metros.")
        voice.muted = true
        voice.stop()
        looper.idleFor(Duration.ofSeconds(5))
        assertNull("La frase que iba detrás tampoco se dice", tts.lastSpokenText)
        voice.alert(R.raw.radar_near, "Radar a 100 metros.")
        looper.idleFor(Duration.ofSeconds(5))
        assertNull(tts.lastSpokenText)
    }

    // ------------------------------------------------------------------ Los botones

    @Test
    fun theCarSpeakerGoesThroughTheThree() {
        val carContext = TestCarContext.createCarContext(app)
        val owner = object : LifecycleOwner {
            override val lifecycle: Lifecycle = LifecycleRegistry(this)
        }
        val screen = MainCarScreen(carContext, CarMapRenderer(carContext, owner.lifecycle))
        fun speaker(st: NavEngine.State): Action = (screen.buildTemplate(st) as NavigationTemplate).actionStrip!!.actions
            .single { a -> SoundMode.entries.any { it.icon == a.icon?.icon?.resId } }

        val seen = mutableListOf(speaker(NavEngine.State.Idle).icon!!.icon!!.resId)
        repeat(3) {
            speaker(NavEngine.State.Idle).onClickDelegate!!.sendClick(object : OnDoneCallback {})
            looper.idle()
            seen += speaker(navigating()).icon!!.icon!!.resId
        }
        assertEquals(listOf(R.drawable.ic_volume_on, R.drawable.ic_sound_radars, R.drawable.ic_volume_off, R.drawable.ic_volume_on), seen)
        val toasts = carContext.getCarService(TestAppManager::class.java).toastsShown.map { it.toString() }
        assertEquals(listOf("Solo radares", "En silencio", "Indicaciones completas"), toasts)
    }

    @Test
    fun thePhoneMenuShowsTheThreeAndMarksTheOneInUse() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val button = View(activity)
        activity.setContentView(FrameLayout(activity).apply { addView(button, 100, 100) })
        looper.idle()
        val picked = mutableListOf<SoundMode>()
        val menu = SoundMenu(button) { picked += it }
        menu.show(SoundMode.RADARS, Color.CYAN, Color.DKGRAY)
        val popup = shadowOf(app).latestPopupWindow
        assertTrue(popup.isShowing)
        val rows = (popup.contentView as ViewGroup).let { v -> (0 until v.childCount).map { v.getChildAt(it) as TextView } }
        assertEquals(listOf("Indicaciones completas", "Solo radares", "En silencio"), rows.map { it.text.toString() })
        assertEquals(listOf(false, true, false), rows.map { it.isSelected })
        rows[2].performClick()
        assertEquals(listOf(SoundMode.SILENT), picked)
        assertFalse("Se cierra al elegir", popup.isShowing)
        // Al salir de la app con él abierto, también.
        menu.show(SoundMode.SILENT, Color.CYAN, Color.DKGRAY)
        val again = shadowOf(app).latestPopupWindow
        assertTrue(again.isShowing)
        menu.close()
        assertFalse(again.isShowing)
    }

    // ------------------------------------------------------------------ Ayudas

    /**
     * Con [mode] puesto se pasa por un radar de verdad (GC-1, km 15,3, hacia Las Palmas), con una ruta que va
     * por ahí o, sin [withRoute], habiéndola terminado antes. Devuelve si se ha visto el aviso en pantalla.
     */
    private fun listen(mode: SoundMode, withRoute: Boolean = true): Boolean {
        NavEngine.setSound(mode)
        start()
        spoken.clear()
        sounds.clear()
        val radar = NavEngine.radars.first { it.label == "GC-1 · km 15,3" }
        // A tantos metros del radar, por su carretera (rumbo 10°): un grado de latitud son 111 km.
        fun at(meters: Double) = LatLon(
            radar.lat + meters * Math.cos(Math.toRadians(10.0)) / 111_195.0,
            radar.lon + meters * Math.sin(Math.toRadians(10.0)) / (111_195.0 * Math.cos(Math.toRadians(radar.lat))),
        )
        val end = at(9000.0)
        val route = Route(
            listOf(at(-1000.0), end),
            listOf(
                Maneuver(1, "Sigue", null, null, null, emptyList(), 0, 1, 10_000.0, 370.0, 0),
                Maneuver(4, "Has llegado", null, null, null, emptyList(), 1, 1, 0.0, 0.0, 0),
            ),
            10_000.0, 370.0,
        )
        NavEngine.setStateForTest(NavEngine.State.Preview(Destination("Las Palmas", "", end.lat, end.lon), route, loading = false, error = null))
        NavEngine.startNavigation()
        if (!withRoute) {
            NavEngine.stopNavigation()
            spoken.clear()
        }
        var seen = false
        val t0 = SystemClock.elapsedRealtimeNanos()
        for (s in 0..45) {
            val p = at(-1000.0 + 27.0 * s)
            NavEngine.onRawLocation(
                Location("gps").apply {
                    latitude = p.lat
                    longitude = p.lon
                    bearing = 10f
                    speed = 27f
                    accuracy = 5f
                    elapsedRealtimeNanos = t0 + s * 1_000_000_000L
                    time = System.currentTimeMillis()
                },
            )
            if (NavEngine.radar.value != null) seen = true
        }
        NavEngine.stopNavigation()
        return seen
    }

    private fun navigating(): NavEngine.State.Navigating {
        val from = LatLon(28.1408, -15.4307)
        val to = Destination("Plaza de la Feria", "", 28.1135, -15.4196)
        val meters = Geo.distance(from, to.latLon)
        val route = Route(listOf(from, to.latLon), listOf(Maneuver(1, "Sigue", null, null, null, emptyList(), 0, 1, meters, 300.0, 0)), meters, 300.0)
        return NavEngine.State.Navigating(to, route, NavEngine.Progress(0, meters, meters, 300.0, 0), rerouting = false)
    }

    /** Una voz con el motor de Android ya arrancado. */
    private fun voice(): Pair<Voice, ShadowTextToSpeech> {
        val voice = Voice(app)
        voice.prepare()
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(TextToSpeech.SUCCESS)
        return voice to tts
    }

    private companion object {
        const val SOUND_MS = 850
    }
}
