package com.neonnav.places

import java.text.Normalizer

/**
 * Lo que se puede buscar por tipo ("comida", "gasolineras"…).
 *
 * [phrases] son las palabras con las que se le pide a Nominatim (en inglés: así reconoce el tipo
 * de sitio y no busca por nombre), [tags] las etiquetas de OpenStreetMap que se aceptan en lo que
 * devuelve y [keywords] las palabras en español con las que se pide en el buscador.
 */
data class PlaceCategory(
    val id: String,
    val title: String,
    val kind: PlaceKind,
    val phrases: List<String>,
    val tags: Set<String>,
    val keywords: List<String>,
) {
    /** Si un resultado de Nominatim (category=type, por ejemplo amenity=restaurant) es de esta categoría. */
    fun accepts(category: String, type: String): Boolean = "$category=$type" in tags || "$category=*" in tags
}

object PlaceCategories {
    val all: List<PlaceCategory> = listOf(
        PlaceCategory(
            "food", "Comida", PlaceKind.RESTAURANT, listOf("restaurant", "fast food"),
            setOf("amenity=restaurant", "amenity=fast_food", "amenity=food_court"),
            listOf("comida", "comer", "restaurante", "restaurantes", "almorzar", "almuerzo", "cenar", "cena", "donde comer"),
        ),
        PlaceCategory(
            "fast_food", "Comida rápida", PlaceKind.FAST_FOOD, listOf("fast food"),
            setOf("amenity=fast_food"),
            listOf("comida rapida", "hamburguesa", "hamburguesas", "hamburgueseria", "burger", "pizza", "pizzas", "pizzeria", "kebab"),
        ),
        PlaceCategory(
            "cafe", "Cafeterías", PlaceKind.CAFE, listOf("cafe"),
            setOf("amenity=cafe"),
            listOf("cafe", "cafes", "cafeteria", "cafeterias", "desayuno", "desayunar", "merendar", "merienda"),
        ),
        PlaceCategory(
            "bar", "Bares", PlaceKind.BAR, listOf("bar", "pub"),
            setOf("amenity=bar", "amenity=pub", "amenity=biergarten", "amenity=nightclub"),
            listOf("bar", "bares", "copas", "copa", "pub", "pubs", "cerveza", "discoteca"),
        ),
        PlaceCategory(
            "bakery", "Panaderías", PlaceKind.BAKERY, listOf("bakery"),
            setOf("shop=bakery", "shop=pastry", "shop=confectionery"),
            listOf("panaderia", "panaderias", "pan", "pasteleria", "pastelerias", "dulceria"),
        ),
        PlaceCategory(
            "ice_cream", "Heladerías", PlaceKind.ICE_CREAM, listOf("ice cream"),
            setOf("amenity=ice_cream", "shop=ice_cream"),
            listOf("helado", "helados", "heladeria", "heladerias"),
        ),
        PlaceCategory(
            "supermarket", "Supermercados", PlaceKind.SUPERMARKET, listOf("supermarket", "convenience store"),
            setOf("shop=supermarket", "shop=convenience", "shop=greengrocer"),
            listOf("supermercado", "supermercados", "super", "compra", "hacer la compra", "alimentacion", "tienda de comida"),
        ),
        PlaceCategory(
            "pharmacy", "Farmacias", PlaceKind.PHARMACY, listOf("pharmacy"),
            setOf("amenity=pharmacy", "healthcare=pharmacy"),
            listOf("farmacia", "farmacias", "farmacia de guardia"),
        ),
        PlaceCategory(
            "fuel", "Gasolineras", PlaceKind.FUEL, listOf("fuel"),
            setOf("amenity=fuel"),
            listOf("gasolinera", "gasolineras", "gasolina", "gasoil", "diesel", "combustible", "repostar"),
        ),
        PlaceCategory(
            "parking", "Aparcamiento", PlaceKind.PARKING, listOf("parking"),
            setOf("amenity=parking"),
            listOf("parking", "parkings", "aparcamiento", "aparcamientos", "aparcar", "estacionamiento", "aparcar el coche"),
        ),
        PlaceCategory(
            "money", "Cajeros", PlaceKind.BANK, listOf("atm", "bank"),
            setOf("amenity=atm", "amenity=bank"),
            listOf("cajero", "cajeros", "banco", "bancos", "sacar dinero", "dinero"),
        ),
        PlaceCategory(
            "hotel", "Hoteles", PlaceKind.HOTEL, listOf("hotel", "hostel", "guest house"),
            setOf("tourism=hotel", "tourism=hostel", "tourism=guest_house", "tourism=motel", "tourism=apartment"),
            listOf("hotel", "hoteles", "hostal", "hostales", "alojamiento", "dormir", "apartamentos"),
        ),
        PlaceCategory(
            "beach", "Playas", PlaceKind.BEACH, listOf("beach"),
            setOf("natural=beach", "leisure=beach_resort"),
            listOf("playa", "playas"),
        ),
        PlaceCategory(
            "health", "Hospitales", PlaceKind.HOSPITAL, listOf("hospital", "doctors"),
            setOf("amenity=hospital", "amenity=clinic", "amenity=doctors", "healthcare=*"),
            listOf("hospital", "hospitales", "urgencias", "medico", "medicos", "centro de salud", "clinica", "ambulatorio"),
        ),
        PlaceCategory(
            "sights", "Qué ver", PlaceKind.SIGHT, listOf("viewpoint", "museum", "attraction"),
            setOf("tourism=viewpoint", "tourism=museum", "tourism=attraction", "tourism=gallery", "historic=*"),
            listOf("que ver", "turismo", "mirador", "miradores", "museo", "museos", "monumento", "monumentos", "visitar"),
        ),
    )

    /** Las que salen como botones rápidos (en el móvil, bajo el buscador; en el coche, en la lista). */
    val quick: List<PlaceCategory> = listOf("food", "cafe", "fuel", "supermarket", "pharmacy", "parking", "bar", "beach", "sights", "money", "hotel")
        .map { id -> all.first { it.id == id } }

    fun byId(id: String): PlaceCategory? = all.firstOrNull { it.id == id }

    /** Palabras que no cambian lo que se busca ("farmacias cerca de aquí" = "farmacias"). */
    private val FILLER = setOf(
        "cerca", "de", "del", "mi", "aqui", "por", "la", "el", "los", "las", "un", "una", "unos", "unas", "zona",
        "mas", "cercana", "cercano", "cercanas", "cercanos", "abierto", "abierta", "abiertos", "abiertas", "ahora",
        "hay", "algun", "alguna", "donde", "para", "a", "en", "y", "me", "quiero", "busca", "buscar",
    )

    /**
     * La categoría que pide el texto, si lo que se ha escrito es solo eso ("comida",
     * "gasolineras cerca", "una farmacia"…). Con más palabras (un nombre: "Pizza Hut") no.
     */
    fun exact(text: String): PlaceCategory? {
        val words = normalize(text).split(' ').filter { it.isNotEmpty() }
        val core = words.filterNot { it in FILLER }.joinToString(" ")
        if (core.isEmpty()) return null
        // Primero la frase entera ("comida rapida" antes que "comida"); luego sin la ese final.
        val phrase = normalize(text)
        all.firstOrNull { c -> c.keywords.any { it == phrase } }?.let { return it }
        return all.firstOrNull { c -> c.keywords.any { it == core || it == core.removeSuffix("s") } }
    }

    /**
     * La categoría que aparece en el texto, aunque haya más palabras ("pizza hut" → comida
     * rápida). Sirve para proponerla arriba de los resultados, no para buscar sin preguntar.
     */
    fun mentioned(text: String): PlaceCategory? {
        exact(text)?.let { return it }
        val n = " " + normalize(text) + " "
        if (n.isBlank()) return null
        var best: PlaceCategory? = null
        var bestLen = 0
        for (c in all) {
            for (k in c.keywords) {
                if (k.length > bestLen && n.contains(" $k ")) {
                    best = c
                    bestLen = k.length
                }
            }
        }
        return best
    }

    /** Minúsculas, sin tildes ni signos y con un solo espacio entre palabras. */
    fun normalize(text: String): String {
        val noAccents = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return noAccents.replace(Regex("[^a-z0-9ñ ]"), " ").replace(Regex("\\s+"), " ").trim()
    }
}
