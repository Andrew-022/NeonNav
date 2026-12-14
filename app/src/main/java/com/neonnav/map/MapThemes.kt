package com.neonnav.map

import android.content.Context
import android.graphics.Color
import org.json.JSONObject

/** Paleta de un estilo de mapa (ver assets/themes.json). */
data class MapTheme(
    val id: String,
    val name: String,
    val colors: Map<String, String>,
    /**
     * Luz que ilumina los edificios 3D: el objeto "light" de un estilo de MapLibre, en JSON.
     * null = la luz por defecto de MapLibre.
     */
    val light: String? = null,
    /** La ruta se difumina junto a la flecha, como en el minimapa de GTA VI ("route_fade" en themes.json). */
    val routeFade: Boolean = false,
    /** Cómo se dibujan los iconos de sitios: "tile", "outline" o "blip" (ver PlaceIcons). */
    val placeIcons: String = "blip",
) {
    fun color(key: String): Int = parse(colors[key]) ?: Color.WHITE

    /** null si la paleta dice "none" (p. ej. flecha sin círculo de fondo). */
    fun colorOrNull(key: String): Int? = colors[key]?.takeIf { it != "none" }?.let { parse(it) }

    private fun parse(value: String?): Int? = try {
        if (value == null) null else Color.parseColor(value)
    } catch (e: IllegalArgumentException) {
        null
    }
}

/**
 * Carga la plantilla del estilo (assets/map_style_template.json) y la rellena con los colores
 * de cada tema. Para crear un estilo nuevo basta con añadir otra paleta en themes.json.
 */
object MapThemes {
    @Volatile
    private var themes: List<MapTheme>? = null

    @Volatile
    private var template: String? = null

    fun all(context: Context): List<MapTheme> = themes ?: load(context).also { themes = it }

    fun byId(context: Context, id: String): MapTheme = all(context).let { list -> list.firstOrNull { it.id == id } ?: list.first() }

    fun styleJson(context: Context, theme: MapTheme): String {
        var json = template ?: context.assets.open("map_style_template.json").bufferedReader().use { it.readText() }
            .also { template = it }
        for ((key, value) in theme.colors) json = json.replace("{{$key}}", value)
        // La luz es un objeto, no un color: va como primera clave del estilo.
        theme.light?.let { light ->
            val start = json.indexOf('{') + 1
            json = json.substring(0, start) + "\"light\":" + light + "," + json.substring(start)
        }
        return json
    }

    private fun load(context: Context): List<MapTheme> {
        val text = context.assets.open("themes.json").bufferedReader().use { it.readText() }
        val arr = JSONObject(text).getJSONArray("themes")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val c = o.getJSONObject("colors")
            val colors = LinkedHashMap<String, String>()
            c.keys().forEach { k -> colors[k] = c.getString(k) }
            MapTheme(
                o.getString("id"),
                o.getString("name"),
                colors,
                o.optJSONObject("light")?.toString(),
                o.optBoolean("route_fade", false),
                o.optString("place_icons", "blip"),
            )
        }
    }
}
