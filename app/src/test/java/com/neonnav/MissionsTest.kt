package com.neonnav

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.neonnav.map.MapIcons
import com.neonnav.model.Destination
import com.neonnav.model.Mission
import com.neonnav.nav.MissionsStore
import com.neonnav.util.Images
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * Misiones: se guardan con sus textos e imágenes, y las que trae la app se ponen una sola vez.
 * Todas las imágenes de estas pruebas son colores lisos generados aquí (nunca fotos de nadie).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MissionsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun synthetic(w: Int, h: Int, color: Int = Color.MAGENTA): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun jpeg(w: Int, h: Int, color: Int): ByteArray =
        ByteArrayOutputStream().also { synthetic(w, h, color).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()

    private val place = Destination("Casa de Ana", "Calle de Prueba, 1", 28.1, -15.43)

    private val seed = """
        [{"id":"ana","friend":"Ana","title":"Operación Prueba","description":"Texto de la misión.",
          "name":"Casa de Ana","address":"Calle de Prueba, 1","lat":28.1,"lon":-15.43,"color":2,
          "photo":"missions/ana.jpg","cover":"missions/ana_portada.jpg"}]
    """.trimIndent()

    /** Las imágenes que "trae la app" en estas pruebas. */
    private val bundled = mapOf(
        "missions/ana.jpg" to jpeg(500, 500, Color.RED),
        "missions/ana_portada.jpg" to jpeg(400, 700, Color.BLUE),
    )
    private val withImages: (String) -> InputStream? = { path -> bundled[path]?.let { ByteArrayInputStream(it) } }
    private val noImages: (String) -> InputStream? = { null }

    @Test
    fun saveAndReadBack_keepsTextsPhotoAndCover() {
        val store = MissionsStore(app)
        store.save(
            Mission("m1", "Ana", "Operación Prueba", place, 6, description = "Pasa a buscarla."),
            newPhoto = synthetic(384, 384),
            newCover = synthetic(600, 1000, Color.CYAN),
        )

        // Lo mismo que al volver a abrir la app.
        val again = MissionsStore(app)
        val m = again.get("m1")!!
        assertEquals("Pasa a buscarla.", m.description)
        assertEquals("Operación Prueba", m.displayTitle)
        assertEquals(0xFF75AADB.toInt(), m.color)
        assertTrue(m.hasPhoto && m.hasCover)
        assertEquals(384, again.photo(m)!!.width)
        again.cover(m)!!.let {
            assertEquals(600, it.width)
            assertEquals(1000, it.height)
        }

        // Un destino a unos metros es esa misión; a 200 m, no.
        assertEquals("m1", again.at(28.1002, -15.43)?.id)
        assertNull(again.at(28.102, -15.43))

        // Quitar la portada deja la foto.
        val noCover = again.save(m, removeCover = true)
        assertFalse(noCover.hasCover)
        assertNull(again.cover(noCover))
        assertNotNull(again.photo(noCover))
        assertFalse(File(app.filesDir, "missions/m1-cover.jpg").exists())

        again.delete("m1")
        assertTrue(again.all().isEmpty())
        assertFalse(File(app.filesDir, "missions/m1.jpg").exists())
    }

    @Test
    fun seed_createsTheMissionOnce_andNeverBringsBackADeletedOne() {
        val store = MissionsStore(app)
        assertTrue(store.applySeed(seed, withImages) > 0)
        val m = store.get("ana")!!
        assertEquals("Ana", m.friend)
        assertEquals("Texto de la misión.", m.description)
        assertEquals(2, m.colorIndex)
        assertTrue(m.hasPhoto && m.hasCover)
        // La foto del icono, recortada en cuadrado; la portada, entera.
        store.photo(m)!!.let {
            assertEquals(384, it.width)
            assertEquals(384, it.height)
        }
        store.cover(m)!!.let {
            assertEquals(400, it.width)
            assertEquals(700, it.height)
        }

        // Al abrir la app otra vez no cambia nada.
        assertEquals(0, MissionsStore(app).applySeed(seed, withImages))
        assertEquals(1, MissionsStore(app).all().size)

        // Si la borras, no vuelve.
        store.delete("ana")
        val reopened = MissionsStore(app)
        assertEquals(0, reopened.applySeed(seed, withImages))
        assertTrue(reopened.all().isEmpty())
    }

    @Test
    fun seed_addsImagesThatArriveLater_butNotOnesYouRemoved() {
        val store = MissionsStore(app)
        assertEquals(1, store.applySeed(seed, noImages))
        assertFalse(store.get("ana")!!.hasPhoto)

        // Una versión nueva de la app ya trae las imágenes: se ponen.
        assertTrue(store.applySeed(seed, withImages) > 0)
        val m = store.get("ana")!!
        assertTrue(m.hasPhoto && m.hasCover)

        // Si quitas la foto a mano, no vuelve a aparecer.
        store.save(m, removePhoto = true)
        assertEquals(0, store.applySeed(seed, withImages))
        assertFalse(store.get("ana")!!.hasPhoto)
        assertTrue(store.get("ana")!!.hasCover)
    }

    @Test
    fun seed_keepsAPhotoYouAlreadyChose() {
        val store = MissionsStore(app)
        store.applySeed(seed, noImages)
        val mine = store.save(store.get("ana")!!, newPhoto = synthetic(384, 384, Color.GREEN))

        store.applySeed(seed, withImages)
        val after = store.get("ana")!!
        assertEquals(mine.photoStamp, after.photoStamp)
        // La portada sí se pone: no tenías ninguna.
        assertTrue(after.hasCover)
    }

    @Test
    fun bundledSeed_isValid() {
        // Solo el texto: las imágenes que trae la app no se usan en las pruebas. El archivo es
        // personal y no está en GitHub: en una copia descargada de allí no hay nada que comprobar, y
        // la app empieza sin misiones (applyBundledSeed devuelve 0).
        val json = runCatching { app.assets.open(MissionsStore.SEED_ASSET).bufferedReader().use { it.readText() } }.getOrNull()
        assumeTrue("Sin ${MissionsStore.SEED_ASSET} (copia de GitHub)", json != null)
        val count = JSONArray(json!!).length()
        assertTrue(count >= 1)
        val store = MissionsStore(app)
        assertEquals(count, store.applySeed(json, noImages))
        store.all().forEach { m ->
            assertTrue(m.friend.isNotBlank())
            assertTrue(m.title.isNotBlank())
            assertTrue(m.description.isNotBlank())
            assertTrue(m.place.name.isNotBlank())
            assertTrue(m.colorIndex in Mission.COLORS.indices)
            // En Gran Canaria.
            assertTrue(m.place.lat in 27.7..28.2)
            assertTrue(m.place.lon in -15.9..-15.3)
            assertFalse(m.hasPhoto || m.hasCover)
        }
    }

    @Test
    fun images_cropsForTheIconAndTheCover() {
        val tall = synthetic(600, 1000)
        Images.square(tall, 200).let {
            assertEquals(200, it.width)
            assertEquals(200, it.height)
        }
        // La franja de la ficha: proporción panorámica sacada de una imagen vertical.
        val strip = Images.cropToAspect(tall, 2f, bias = 0.3f)
        assertEquals(600, strip.width)
        assertEquals(2f, strip.width.toFloat() / strip.height, 0.02f)
        // "fit" reduce las grandes y deja como están las pequeñas.
        Images.fit(synthetic(3000, 1500), 1024).let {
            assertEquals(1024, it.width)
            assertEquals(512, it.height)
        }
        assertEquals(300, Images.fit(synthetic(300, 200), 1024).width)
    }

    @Test
    fun missionIcon_withAndWithoutPhoto() {
        val m = Mission("m1", "Ana", "", place, 6)
        val density = app.resources.displayMetrics.density
        for (photo in listOf(null, synthetic(384, 384, Color.GREEN))) {
            val icon = MapIcons.missionBlip(app, m, photo, 46)
            assertEquals(Math.round(46 * density), icon.width)
            // El aro, del color de la misión.
            val ring = icon.getPixel(icon.width / 2, Math.round(icon.height * 0.5f - icon.height * 0.43f))
            assertEquals(Color.red(m.color), Color.red(ring), 30)
            assertEquals(Color.blue(m.color), Color.blue(ring), 30)
        }
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("esperado $expected ± $tolerance, salió $actual", kotlin.math.abs(expected - actual) <= tolerance)
}
