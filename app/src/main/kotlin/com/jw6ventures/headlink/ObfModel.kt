package com.jw6ventures.headlink

/**
 * P11's contract types (docs/navigation.md): what the OBF reader hands to search, the map's
 * POI markers and search ahead. Pure JVM. The reader ([ObfFile], [ObfLibrary]) produces
 * these; nothing here knows the file format.
 *
 * Names and labels in these types are places James typed or drove near: phone only, never
 * the report or the event log.
 */

/** One of the three map buttons. */
enum class PoiKind(val label: String) {
    /** `transportation` / `fuel` only; EV charging is left out. */
    GAS("gas"),

    /** `sustenance`: restaurant, fast_food, cafe, food_court, barbecue. */
    FOOD("food"),

    /** Every `shop` subcategory. */
    SHOP("shop"),
}

/** A point of interest read from a file's POI section. */
class ObfPoi(
    /** OSM-derived id as the file stores it; stable within one file version. */
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    /** The local name, or "" when the place has none. */
    val name: String,
    val nameEn: String?,
    /** The file's own category and subcategory keys, e.g. `sustenance` / `fast_food`. */
    val category: String,
    val subcategory: String,
    val kind: PoiKind?,
    val brand: String?,
    val openingHours: String?,
    /** The file it came from, by display name (`Us_texas_austin_northamerica.obf`). */
    val file: String,
)

enum class CityType { CITY, VILLAGE, POSTCODE }

/** A city, town, village or postcode from a file's address section. [handle] is the reader's own. */
class ObfCity(
    val name: String,
    val nameEn: String?,
    val type: CityType,
    val latitude: Double,
    val longitude: Double,
    val file: String,
    val handle: Long,
)

/** A street in one city. Long streets may appear more than once under one name. */
class ObfStreet(
    val name: String,
    val nameEn: String?,
    val latitude: Double,
    val longitude: Double,
    val city: ObfCity,
    val handle: Long,
)

/**
 * A house number on a street. With [interpolation] other than [Interpolation.NONE] this is
 * a range from [number] at ([latitude], [longitude]) to [number2] at ([latitude2], [longitude2]).
 */
class ObfBuilding(
    val number: String,
    val latitude: Double,
    val longitude: Double,
    val number2: String?,
    val latitude2: Double?,
    val longitude2: Double?,
    val interpolation: Interpolation,
    /** Positive step for [Interpolation.STEP], else 0. */
    val step: Int,
    val postcode: String?,
)

enum class Interpolation { NONE, ALL, EVEN, ODD, ALPHABETIC, STEP }

/** A box in degrees, south < north, west < east (no antimeridian here: Texas). */
data class GeoBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    fun contains(latitude: Double, longitude: Double): Boolean =
        latitude in south..north && longitude in west..east

    fun intersects(other: GeoBox): Boolean =
        south <= other.north && other.south <= north && west <= other.east && other.west <= east
}

/** What one search suggestion is. The last two are the driver's own places, not the map's. */
enum class SuggestionKind { EXACT, INTERPOLATED, CLOSEST, STREET, CITY, POSTCODE, POI, FAVORITE, RECENT }

/** How well a result answers what was asked. Anything but [DIRECT] must say so wherever it is shown or spoken. */
enum class MatchQuality {
    /** The name, and the house number when one was given, as asked. */
    DIRECT,

    /** The number isn't in the map; the position is worked out from the numbers around it. */
    ESTIMATED,

    /** The number isn't on the street; this is the nearest one that is. */
    NEAREST_NUMBER,

    /** The map has no house numbers on the street; this is the street itself. */
    STREET_ONLY,

    /** Nothing has the name asked for; this one is spelled most like it. */
    SIMILAR_NAME,
}

class Suggestion @JvmOverloads constructor(
    /** One line, as shown: "123 Main Street, Austin". Always the place itself, never what it stands in for. */
    val label: String,
    /** A second line, may be empty: the neighbourhood, the ZIP, what a place is. */
    val detail: String,
    val latitude: Double,
    val longitude: Double,
    val kind: SuggestionKind,
    val file: String,
    val match: MatchQuality = MatchQuality.DIRECT,
    /** What was asked for and not found, for the call-out ("1101 Congress Avenue"); "" on a direct match. */
    val asked: String = "",
    /** Why this isn't a direct match, one sentence; "" on a direct match. */
    val reason: String = "",
    /** Metres from the search point (along the route for a search along it), or null with no point. */
    val metres: Double? = null,
    /** The map's own place, for its category and opening hours; null for anything else. */
    val poi: ObfPoi? = null,
) {
    val isDirect: Boolean get() = match == MatchQuality.DIRECT

    /** This result [metres] from the search point. */
    fun measured(metres: Double) = Suggestion(label, detail, latitude, longitude, kind, file, match, asked, reason, metres, poi)
}

/** Takes each place of a file in turn ([ObfSource.places]). */
fun interface PlaceVisitor {
    fun visit(poi: ObfPoi)
}

/**
 * The reader's surface, one per open file. Implemented by [ObfFile]; tests and the search
 * engine may use a fake. Every call may throw [java.io.IOException] (a short read, a file
 * replaced mid-read); callers count and drop rather than crash.
 */
interface ObfSource {
    /** Tells one version of a file from any other: the same each time an unchanged file is opened. */
    val version: String

    /** Display name of the file. */
    val name: String

    /** The union of the file's address and POI sections' bounds, or null if it has neither. */
    val bounds: GeoBox?

    /** Every city, village and postcode in the address section. Cached after the first call. */
    fun cities(): List<ObfCity>

    /** The streets of one city or postcode. Cached per city. */
    fun streets(city: ObfCity): List<ObfStreet>

    /** The house numbers of one street. */
    fun buildings(street: ObfStreet): List<ObfBuilding>

    /**
     * POIs of [kinds] in [box], at most [limit] per kind, nearest ([centreLat], [centreLon])
     * first.
     */
    fun pois(
        box: GeoBox,
        kinds: Set<PoiKind>,
        limit: Int,
        centreLat: Double,
        centreLon: Double,
    ): List<ObfPoi>

    /**
     * Every place in the file that has a name or is one of the [PoiKind]s, in file order. A
     * place under several categories is visited once for each, under one id.
     */
    fun places(visitor: PlaceVisitor)
}
