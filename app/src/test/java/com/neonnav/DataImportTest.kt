package com.neonnav

import android.app.Application
import android.content.Context
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment
import java.io.File

/** Pasar los datos de otra instalación por cable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DataImportTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun File.put(path: String, text: String) = resolve(path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test
    fun copiesOnlyNeonNavDataAndReplacesWhatWasThere() {
        val source = tmp.newFolder("importar")
        val data = tmp.newFolder("datos")
        val files = data.resolve("files")
        source.put("shared_prefs/places.xml", "<map><string name=\"home\">casa</string></map>")
        source.put("shared_prefs/missions.xml", "<map />")
        source.put("shared_prefs/otra_app.xml", "<map />")
        source.put("files/missions/m1.jpg", "foto")
        source.put("files/missions/.oculto", "x")
        source.put("files/otra/cosa.txt", "x")
        data.put("shared_prefs/places.xml", "<map />")
        data.put("shared_prefs/places.xml.bak", "<map />")

        assertEquals(3, DataImport.copyInto(source, data, files))
        assertEquals("<map><string name=\"home\">casa</string></map>", data.resolve("shared_prefs/places.xml").readText())
        assertFalse("La copia de seguridad vieja mandaría sobre la nueva", data.resolve("shared_prefs/places.xml.bak").exists())
        assertTrue(data.resolve("shared_prefs/missions.xml").isFile)
        assertFalse(data.resolve("shared_prefs/otra_app.xml").exists())
        assertEquals("foto", files.resolve("missions/m1.jpg").readText())
        assertFalse(files.resolve("missions/.oculto").exists())
        assertFalse(files.resolve("otra").exists())
    }

    @Test
    fun takesTheDataFromTheAppFolderOnceAndDeletesIt() {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.getExternalFilesDir(null), DataImport.FOLDER)
        source.put("shared_prefs/settings.xml", "<map />")

        assertEquals(1, DataImport.run(context))
        assertFalse("La carpeta se borra al acabar", source.exists())
        assertTrue(File(context.dataDir, "shared_prefs/settings.xml").isFile)
        assertEquals("Sin carpeta no hace nada", 0, DataImport.run(context))
    }
}
