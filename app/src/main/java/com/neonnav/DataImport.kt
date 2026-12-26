package com.neonnav

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Pasar los datos de otra instalación de NeonNav por cable (sección 9 del LEEME).
 *
 * Si al arrancar encuentra la carpeta `importar` en la carpeta de la app del almacenamiento
 * compartido (`Android/data/<paquete>/files/importar`), copia lo que traiga y la borra:
 * - `shared_prefs/missions.xml`, `places.xml` y `settings.xml`: misiones, sitios (casa, coche
 *   aparcado, otros vehículos, favoritos) y ajustes. Sustituyen a los que hubiera.
 * - `files/missions/…`: las fotos de las misiones.
 *
 * Lo demás lo ignora. Ahí solo puede dejar archivos el cable (adb): las demás apps no tienen acceso.
 */
object DataImport {
    const val FOLDER = "importar"
    private const val TAG = "DataImport"
    private val PREFS = setOf("missions.xml", "places.xml", "settings.xml")

    /** Hay que llamarlo antes de abrir esas preferencias. Devuelve cuántos archivos ha copiado. */
    fun run(context: Context): Int {
        val source = context.getExternalFilesDir(null)?.resolve(FOLDER)?.takeIf { it.isDirectory } ?: return 0
        return try {
            copyInto(source, context.dataDir, context.filesDir).also {
                source.deleteRecursively()
                Log.i(TAG, "Datos pasados: $it archivos")
            }
        } catch (e: Exception) {
            // La carpeta se queda, para volver a intentarlo en el próximo arranque.
            Log.w(TAG, "No se pudieron pasar los datos", e)
            0
        }
    }

    internal fun copyInto(source: File, dataDir: File, filesDir: File): Int {
        var copied = 0
        source.resolve("shared_prefs").listFiles { f -> f.isFile && f.name in PREFS }?.forEach { f ->
            // Si quedara una copia de seguridad de esas preferencias, Android la usaría en vez de la nueva.
            dataDir.resolve("shared_prefs/${f.name}.bak").delete()
            f.copyTo(dataDir.resolve("shared_prefs/${f.name}"), overwrite = true)
            copied++
        }
        source.resolve("files/missions").listFiles { f -> f.isFile && !f.name.startsWith(".") }?.forEach { f ->
            f.copyTo(filesDir.resolve("missions/${f.name}"), overwrite = true)
            copied++
        }
        return copied
    }
}
