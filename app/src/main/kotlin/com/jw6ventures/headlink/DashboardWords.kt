package com.jw6ventures.headlink

import java.util.EnumMap
import java.util.Locale

/**
 * Every fixed word the dashboard draws on the head unit, by key: the closed set of them. The
 * English is in `res/values/strings_dashboard.xml` and nowhere in Kotlin (docs/dashboard.md,
 * "Wording"). [placeholders] is how many figures or names go into the entry's pattern.
 */
enum class DashboardWord(val placeholders: Int = 0) {
    // Units and formatted figures. Each argument is the figure, already rounded.
    NO_FIGURE,
    PERCENT(placeholders = 1),
    SPEED_MPH(placeholders = 1),
    SPEED_KMH(placeholders = 1),
    DISTANCE_FEET(placeholders = 1),
    DISTANCE_MILES(placeholders = 1),
    DISTANCE_METRES(placeholders = 1),
    DISTANCE_KILOMETRES(placeholders = 1),
    DURATION_UNDER_A_MINUTE,
    DURATION_MINUTES(placeholders = 1),
    DURATION_HOURS(placeholders = 1),
    DURATION_HOURS_MINUTES(placeholders = 2),
    TRAFFIC_DELAY(placeholders = 1),
    ALTERNATIVE_LONGER(placeholders = 1),
    ALTERNATIVE_SHORTER(placeholders = 1),
    ALTERNATIVE_SAME,

    // The header.
    COMPASS_N,
    COMPASS_NE,
    COMPASS_E,
    COMPASS_SE,
    COMPASS_S,
    COMPASS_SW,
    COMPASS_W,
    COMPASS_NW,
    HEADING(placeholders = 2),
    NETWORK_WIFI,

    // The speed limit badge's two words, a line each, drawn as on a US road sign.
    SIGN_SPEED,
    SIGN_LIMIT,

    // The tiles' labels, drawn with the first letter in capitals.
    TILE_FAVORITES,
    TILE_NOTIFICATIONS,
    TILE_WEATHER,
    TILE_WEATHER_ALERT,
    TILE_DRIVE,
    TILE_INCOMING_CALL,
    TILE_CALLING,
    TILE_CALL,
    TILE_CALL_ON_HOLD,
    TILE_CALL_ENDED,
    TILE_GAS,
    TILE_FOOD,
    TILE_SHOP,
    TILE_PLACE,
    TILE_PLACES,
    TILE_PLACES_AHEAD(placeholders = 1),

    // The favourites and notification tiles, and the notification card.
    FAVORITES_EMPTY,
    FAVORITES_EMPTY_HINT,
    NOTIFICATIONS_EMPTY,
    NOTIFICATIONS_PAUSED,
    NOTIFICATION_BACK,
    NOTIFICATION_DISMISS,
    NOTIFICATION_REPLY,

    // Calls and the keypad. The last three are drawn where a caller's name would be.
    CALL_ANSWER,
    CALL_DECLINE,
    CALL_HANG_UP,
    CALL_MUTE,
    CALL_MUTED,
    CALL_KEYPAD,
    CALL_MINIMISE,
    CLOSE,
    CANCEL,
    CALLER_UNKNOWN,
    CALLER_PRIVATE,
    CALLER_PAYPHONE,

    // The turn card with no maneuver to show.
    TURN_FINDING,
    TURN_NO_ROUTE,
    TURN_NO_MAP,
    TURN_TRACK_ONLY,
    TURN_REROUTING,
    TURN_ARRIVED,

    // The trip panel. TRIP_ARRIVE_TRAFFIC's argument is TRAFFIC_DELAY, drawn in its own colour.
    TRIP_ENDED,
    TRIP_REROUTING,
    TRIP_NO_MAP,
    TRIP_TRACK_ONLY,
    TRIP_FINDING,
    TRIP_ARRIVE,
    TRIP_ARRIVE_TRAFFIC(placeholders = 1),
    TRIP_ARRIVED,
    TRIP_END_ROUTE,
    TRIP_END_ROUTE_FIRST_LINE,
    TRIP_END_ROUTE_SECOND_LINE,
    ROUTES_FINDING,
    ROUTES_PICK,
    ROUTES_NONE,

    // The offer of a faster way round. A reason's argument is the road's name.
    OFFER_FASTER(placeholders = 1),
    OFFER_TAKE,
    OFFER_KEEP,
    OFFER_TRAFFIC_AHEAD,
    OFFER_QUEUE(placeholders = 1),
    OFFER_TRAFFIC(placeholders = 1),
    OFFER_CLOSED(placeholders = 1),

    // The media pane. A playback state is drawn only when the player names no track.
    MEDIA_NONE,
    MEDIA_NO_ACCESS,
    MEDIA_STOPPED,
    MEDIA_PLAYING,
    MEDIA_PAUSED,
    MEDIA_ERROR,
    MEDIA_UNKNOWN,
    MEDIA_PLAYERS,
    MEDIA_PLAYERS_EMPTY,
    MEDIA_PLAYERS_HINT,
    MEDIA_NOTHING_PLAYING,
    MEDIA_RESUME,
    MEDIA_STARTING,
    MEDIA_RESUME_FAILED,

    /** The last media button pressed and how many have been, where a track names no artist. */
    MEDIA_LAST_BUTTON(placeholders = 2),
    BUTTON_PLAY_PAUSE,
    BUTTON_PLAY,
    BUTTON_PAUSE,
    BUTTON_STOP,
    BUTTON_NEXT,
    BUTTON_PREVIOUS,
    BUTTON_REWIND,
    BUTTON_FAST_FORWARD,

    // The drive tile's rows.
    DRIVE_TIME,
    DRIVE_DISTANCE,
    DRIVE_AVERAGE,
    DRIVE_ALTITUDE,
    DRIVE_GEAR,

    // Places: what one is, for a card and for a place with no name, and the card's own words.
    PLACE_GAS_STATION,
    PLACE_RESTAURANT,
    PLACE_FAST_FOOD,
    PLACE_CAFE,
    PLACE_FOOD_COURT,
    PLACE_FOOD,
    PLACE_SHOP,
    PLACE_OTHER,
    PLACE_OPEN,
    PLACE_CLOSED,
    PLACE_OPEN_ALL_DAY,
    PLACE_GO,
    PLACE_ADD_STOP,
    PLACE_REPLACE_STOP,

    // The places found ahead on the route: distance, minutes of detour, side of the road.
    AHEAD_DETAIL(placeholders = 3),
    AHEAD_LEFT,
    AHEAD_RIGHT,
    AHEAD_NONE_WITHIN(placeholders = 1),
    AHEAD_NONE_BEFORE_DESTINATION,
    AHEAD_NO_DETOUR,

    // Weather. TEMPERATURE_OTHER's second argument is the provider's own unit.
    WEATHER_OFF,
    WEATHER_NOT_INSTALLED,
    WEATHER_NO_PERMISSION,
    WEATHER_WRONG_PROVIDER,
    WEATHER_UNSUPPORTED(placeholders = 1),
    WEATHER_NO_LOCATIONS,
    WEATHER_UNREADABLE,
    WEATHER_NOT_READ,
    WEATHER_UPDATED(placeholders = 2),
    WEATHER_UNNAMED_PLACE,
    WEATHER_OLD,
    WEATHER_FAR(placeholders = 1),
    AGE_UNKNOWN,
    AGE_JUST_NOW,
    AGE_MINUTES(placeholders = 1),
    AGE_HOURS(placeholders = 1),
    TEMPERATURE(placeholders = 1),
    TEMPERATURE_FAHRENHEIT(placeholders = 1),
    TEMPERATURE_CELSIUS(placeholders = 1),
    TEMPERATURE_KELVIN(placeholders = 1),
    TEMPERATURE_OTHER(placeholders = 2),
    WEATHER_FEELS(placeholders = 1),
    WEATHER_HIGH_LOW(placeholders = 2),
    WEATHER_HIGH(placeholders = 1),
    WEATHER_LOW(placeholders = 1),
    WEATHER_ALERT,
    WEATHER_ALERT_UNTIL(placeholders = 1),
    WEATHER_ALERTS_MORE(placeholders = 1),
    ALERT_MINOR,
    ALERT_MODERATE,
    ALERT_SEVERE,
    ALERT_EXTREME,
}

/**
 * The dashboard's wording: an entry for every [DashboardWord], immutable, built once and handed
 * to whatever puts words on the dashboard. Pure JVM: the app builds it from its resources
 * ([dashboardWords]) and the host tests from the same XML file.
 *
 * [entry] is asked for every key here, and an entry that is missing or whose placeholders are
 * not exactly `%1$s` to `%n$s` throws here, when the table is built, so it can never fail
 * while a frame is drawn.
 */
class DashboardWords(entry: (DashboardWord) -> String?) {

    private val entries = EnumMap<DashboardWord, String>(DashboardWord::class.java).apply {
        for (word in DashboardWord.entries) put(word, checked(word, entry(word)))
    }

    /** The text of a [word] that takes no figure or name. */
    operator fun get(word: DashboardWord): String {
        require(word.placeholders == 0) { "$word is a pattern: use format" }
        return entries.getValue(word)
    }

    /** The pattern of [word] with [parts] in it, in the pattern's order. */
    fun format(word: DashboardWord, vararg parts: Any): String {
        require(word.placeholders > 0 && parts.size == word.placeholders) { "$word takes ${word.placeholders} parts, not ${parts.size}" }
        return String.format(Locale.ROOT, entries.getValue(word), *parts)
    }

    private companion object {
        /** A placeholder, or anything else a formatter would act on. */
        val SPECIFIER = Regex("%(?:(\\d+)\\\$s|%|)")

        fun checked(word: DashboardWord, text: String?): String {
            requireNotNull(text) { "no dashboard wording for $word" }
            // A word with no placeholders is drawn as it is written, percent signs and all.
            if (word.placeholders == 0) return text
            val found = SPECIFIER.findAll(text).filter { it.value != "%%" }.map { it.groupValues[1].toIntOrNull() }.toSet()
            require(found == (1..word.placeholders).toSet()) { "the placeholders of $word are wrong: $text" }
            return text
        }
    }
}
