package com.neonnav.places

/** Tipo de sitio: decide su icono en el mapa y cómo se llama en la ficha. */
enum class PlaceKind(val label: String) {
    RESTAURANT("Restaurante"),
    FAST_FOOD("Comida rápida"),
    CAFE("Cafetería"),
    BAR("Bar"),
    BAKERY("Panadería"),
    ICE_CREAM("Heladería"),
    SUPERMARKET("Supermercado"),
    SHOP("Tienda"),
    CLOTHES("Tienda de ropa"),
    PHARMACY("Farmacia"),
    HOSPITAL("Hospital"),
    HEALTH("Salud"),
    FUEL("Gasolinera"),
    PARKING("Aparcamiento"),
    BANK("Banco"),
    HOTEL("Alojamiento"),
    BEACH("Playa"),
    SIGHT("Lugar de interés"),
    POLICE("Policía"),
    HAIRDRESSER("Peluquería"),
    GYM("Gimnasio"),
    SHOES("Zapatería"),
    ELECTRONICS("Electrónica y música"),
    TATTOO("Tatuajes"),
    PERFUME("Perfumería"),
    LIQUOR("Vinos y licores"),
    BILLIARDS("Billar"),
    PORT("Puerto"),
    GOLF("Golf"),
    TENNIS("Tenis"),
    AIRPORT("Aeropuerto"),

    // Los sitios propios: tu casa y donde se quedaron aparcados el coche y la moto.
    HOME("Casa"),
    CAR("Tu coche"),
    MOTO("Tu moto"),

    OTHER("Sitio");

    /** Nombre del icono en el estilo del mapa. */
    val icon: String get() = "place-" + name.lowercase()

    companion object {
        /** El tipo según las etiquetas de OpenStreetMap (amenity=restaurant, shop=bakery…). */
        fun fromTags(tags: Map<String, String>): PlaceKind {
            if (tags["aeroway"] == "aerodrome") return AIRPORT
            // "sport" puede llevar varios deportes: "tennis;padel".
            val sports = tags["sport"]?.split(';')?.map { it.trim() }.orEmpty()
            if ("billiards" in sports) return BILLIARDS
            tags["amenity"]?.let { a -> fromAmenity(a)?.let { return it } }
            tags["shop"]?.let { s -> return fromShop(s) }
            tags["tourism"]?.let { t -> fromTourism(t)?.let { return it } }
            if (tags["natural"] == "beach" || tags["leisure"] == "beach_resort") return BEACH
            when (tags["leisure"]) {
                "golf_course", "miniature_golf" -> return GOLF
                "marina" -> return PORT
                "fitness_centre", "sports_centre", "pitch", "sports_hall" -> {
                    if (sports.any { it in RACKET_SPORTS }) return TENNIS
                    if ("golf" in sports) return GOLF
                    if (tags["leisure"] != "pitch") return GYM
                }
            }
            when (tags["healthcare"]) {
                null -> Unit
                "pharmacy" -> return PHARMACY
                "hospital" -> return HOSPITAL
                else -> return HEALTH
            }
            if (tags["historic"] != null) return SIGHT
            return OTHER
        }

        private fun fromAmenity(a: String): PlaceKind? = when (a) {
            "restaurant", "food_court" -> RESTAURANT
            "fast_food" -> FAST_FOOD
            "cafe" -> CAFE
            "bar", "pub", "biergarten", "nightclub" -> BAR
            "ice_cream" -> ICE_CREAM
            "pharmacy" -> PHARMACY
            "hospital" -> HOSPITAL
            "clinic", "doctors", "dentist" -> HEALTH
            "fuel" -> FUEL
            "parking" -> PARKING
            "ferry_terminal" -> PORT
            "bank", "atm", "bureau_de_change" -> BANK
            "police" -> POLICE
            "cinema", "theatre", "arts_centre", "place_of_worship" -> SIGHT
            else -> null
        }

        private fun fromShop(s: String): PlaceKind = when (s) {
            "supermarket", "convenience", "greengrocer", "grocery", "butcher", "deli", "frozen_food" -> SUPERMARKET
            "bakery", "pastry", "confectionery" -> BAKERY
            "ice_cream" -> ICE_CREAM
            "clothes", "fashion", "boutique", "fashion_accessories" -> CLOTHES
            "shoes" -> SHOES
            in ELECTRONICS_SHOPS -> ELECTRONICS
            "tattoo" -> TATTOO
            in PERFUME_SHOPS -> PERFUME
            "alcohol", "wine", "beverages" -> LIQUOR
            "hairdresser", "beauty" -> HAIRDRESSER
            "chemist" -> PHARMACY
            else -> SHOP
        }

        /** Tiendas (shop=…) que llevan el icono de los cascos. */
        private val ELECTRONICS_SHOPS = setOf("electronics", "computer", "mobile_phone", "hifi", "video_games", "music", "musical_instrument")

        /** Tiendas (shop=…) que llevan el del frasco de perfume. */
        private val PERFUME_SHOPS = setOf("perfumery", "perfume", "cosmetics")

        /** Deportes de raqueta: llevan la pelota de tenis. */
        private val RACKET_SPORTS = setOf("tennis", "padel", "squash", "racquet")

        private fun fromTourism(t: String): PlaceKind? = when (t) {
            "hotel", "hostel", "guest_house", "motel", "apartment", "chalet", "camp_site", "caravan_site" -> HOTEL
            "museum", "attraction", "viewpoint", "gallery", "artwork", "zoo", "aquarium", "theme_park" -> SIGHT
            else -> null
        }

        /** El tipo según la clase de la capa "poi" de las teselas del mapa (OpenMapTiles). */
        fun fromTileClass(cls: String?, subclass: String?): PlaceKind = when (cls) {
            "restaurant" -> RESTAURANT
            "fast_food" -> FAST_FOOD
            "cafe" -> CAFE
            "bar", "beer" -> BAR
            "bakery" -> BAKERY
            "ice_cream" -> ICE_CREAM
            "grocery" -> SUPERMARKET
            // Las tiendas vienen todas como "shop"; la subclase dice cuál es. El estilo del mapa
            // (map_style_template.json, capa poi-places) elige el icono igual: si cambia aquí,
            // cambia allí (PlacesTest lo comprueba).
            "shop" -> when (subclass) {
                "supermarket", "convenience" -> SUPERMARKET
                "shoes" -> SHOES
                in ELECTRONICS_SHOPS -> ELECTRONICS
                "tattoo" -> TATTOO
                in PERFUME_SHOPS -> PERFUME
                "beauty" -> HAIRDRESSER
                else -> SHOP
            }
            "clothing_store" -> CLOTHES
            "alcohol_shop" -> LIQUOR
            "music", "electronics" -> ELECTRONICS
            "car", "bicycle", "motor", "jewelry", "florist", "furniture", "hardware",
            "books", "gift", "optician", "toys", "pet", "stationery", "laundry" -> SHOP
            "pharmacy" -> PHARMACY
            "hospital" -> HOSPITAL
            "doctors", "dentist", "veterinary" -> HEALTH
            "fuel" -> FUEL
            "parking" -> PARKING
            "bank", "atm" -> BANK
            "lodging", "campsite" -> HOTEL
            "museum", "attraction", "art_gallery", "castle", "monument", "theatre", "cinema",
            "place_of_worship", "zoo", "aquarium", "stadium" -> SIGHT
            "police" -> POLICE
            "hairdresser" -> HAIRDRESSER
            "sports_centre", "fitness" -> GYM
            "golf" -> GOLF
            "harbor", "ferry_terminal" -> PORT
            "tennis" -> TENNIS
            "pitch" -> if (subclass in RACKET_SPORTS) TENNIS else OTHER
            else -> OTHER
        }

        /**
         * Clases de la capa "poi" que se pintan como sitios (negocios y sitios que visitar). Se
         * dejan fuera las que solo ensucian el mapa: paradas de guagua, verjas, depósitos… De las
         * canchas ("pitch") solo salen las de tenis, pádel y squash con nombre.
         */
        val TILE_CLASSES: List<String> = listOf(
            "restaurant", "fast_food", "cafe", "bar", "beer", "bakery", "ice_cream", "grocery", "shop",
            "clothing_store", "alcohol_shop", "car", "bicycle", "motor", "music", "jewelry", "florist",
            "furniture", "hardware", "electronics", "books", "gift", "optician", "toys", "pet", "stationery",
            "laundry", "pharmacy", "doctors", "dentist", "veterinary", "parking", "bank", "atm", "lodging",
            "campsite", "museum", "attraction", "art_gallery", "castle", "monument", "theatre", "cinema",
            "place_of_worship", "zoo", "aquarium", "stadium", "hairdresser", "sports_centre", "fitness",
            "library", "post", "town_hall", "golf", "harbor", "ferry_terminal", "tennis", "pitch",
        )

        /** Subclases de "pitch" que se pintan (el resto de canchas no). */
        val TILE_PITCHES: List<String> = RACKET_SPORTS.toList()
    }
}
