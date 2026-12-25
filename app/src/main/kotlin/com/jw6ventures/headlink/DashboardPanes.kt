package com.jw6ventures.headlink

/**
 * What one of the two tiles beside the map holds, chosen on the phone (docs/dashboard.md,
 * "Tiles"). [key] is what [AppSettings] stores; [label] is the settings screen's.
 */
enum class TileContent(val key: String, val label: String) {
    /** The saved places; the trip panel for as long as a route exists. */
    FAVORITES("favorites", "Favorites and trip"),
    NOTIFICATIONS("notifications", "Notifications"),
    WEATHER("weather", "Weather"),
    DRIVE("drive", "Drive details"),
    NOTHING("nothing", "Nothing"),
    ;

    companion object {
        val LABELS: List<String> = entries.map { it.label }

        /** The content a stored [key] names, or [default] for none or one this build does not know. */
        fun of(key: String?, default: TileContent): TileContent = entries.firstOrNull { it.key == key } ?: default
    }
}

/** How much of the width under the header the map takes. */
enum class MapShare(val key: String, val label: String, private val sixths: Int) {
    THIRD("third", "A third", 2),
    HALF("half", "Half", 3),
    TWO_THIRDS("two-thirds", "Two thirds", 4),
    ;

    /** The map's part of [available] pixels. */
    fun of(available: Int): Int = available * sixths / 6

    /** One step more, as a route gives the map; two thirds stays. */
    fun next(): MapShare = entries.getOrElse(ordinal + 1) { this }

    companion object {
        val DEFAULT = HALF
        val LABELS: List<String> = entries.map { it.label }

        fun of(key: String?): MapShare = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/**
 * Settings → Dashboard panes: what the tiles hold, the map's share, and a switch for each thing the
 * panes do by themselves (docs/dashboard.md, "Panes that move by themselves").
 */
data class PaneSettings(
    val left: TileContent = TileContent.FAVORITES,
    val right: TileContent = TileContent.NOTIFICATIONS,
    val mapShare: MapShare = MapShare.DEFAULT,
    /** With nothing playing or paused, the media pane becomes a strip. */
    val shrinkIdleMedia: Boolean = true,
    /** A tile with nothing to show gives its place to its neighbour. */
    val hideEmptyTiles: Boolean = true,
    /** The map takes one step more while a route exists. */
    val growMapOnRoute: Boolean = true,
    /** A call opens a pop-up over the side beside the map. */
    val callPopup: Boolean = true,
) {
    companion object {
        /**
         * Today's arrangement with nothing moving by itself: what a dashboard built without
         * the saved settings has, as [AdaptiveZoomSettings.OFF] is its zoom.
         */
        @JvmField
        val STILL = PaneSettings(shrinkIdleMedia = false, hideEmptyTiles = false, growMapOnRoute = false, callPopup = false)
    }
}

/** A pane the driver can expand from the car, one at a time. */
enum class Pane(val key: String) {
    MAP("map"),
    MEDIA("media"),

    /** The favourites, or the trip panel in their place. */
    TRIP("trip"),
}

/** What a tile shows this moment. [card] is one that takes a tile over until it is dealt with. */
enum class TileView(val key: String, val card: FlexSource? = null) {
    FAVORITES("favorites"),
    TRIP("trip"),
    NOTIFICATIONS("notifications"),
    WEATHER("weather"),
    DRIVE("drive"),
    CALL_CARD("call-card", FlexSource.CALL),
    POI_CARD("poi-card", FlexSource.POI),
    WEATHER_CARD("weather-card", FlexSource.WEATHER),
    ALERT_CARD("alert-card", FlexSource.WEATHER_ALERT),

    /** One tapped notification, only ever in the place of the list it was tapped in. */
    NOTIFICATION_CARD("notification-card", FlexSource.NOTIFICATION_CARD),
    ;

    companion object {
        /** The card [source] is drawn as, or null for what is not one. */
        fun card(source: FlexSource): TileView? = entries.firstOrNull { it.card == source }
    }
}

/** The shape the media pane has. */
enum class MediaForm(val key: String) {
    /** The upper half of the side, as it has always been. */
    FULL("full"),

    /** Idle: one header tall, with Resume. */
    STRIP("strip"),

    /** Text over the transport buttons and no art, where a narrow side holds two tiles as well. */
    COMPACT("compact"),

    /** The whole side, because neither tile has anything to show. */
    WHOLE("whole"),

    /** The whole side, because the driver asked: the player list comes with it. */
    EXPANDED("expanded"),
    HIDDEN("hidden"),
}

/**
 * Which panes are on the screen and what each holds, with no pixels: [PaneRules.arrange]
 * decides it and [DashboardLayout] places it.
 */
data class Arrangement(
    val share: MapShare = MapShare.DEFAULT,
    val media: MediaForm = MediaForm.FULL,
    /** Left and right; null where nothing is shown and the neighbour has the room. */
    val tiles: List<TileView?> = listOf(TileView.FAVORITES, TileView.NOTIFICATIONS),
    val expanded: Pane? = null,
    /** The pop-ups over the side, drawn in this order. */
    val callPopup: Boolean = false,
    val keypad: Boolean = false,
    val voicePanel: Boolean = false,
) {
    val popup: Boolean get() = callPopup || keypad || voicePanel

    /** Two thirds leaves a side too narrow for two tiles beside each other: they are stacked. */
    val stacked: Boolean get() = share == MapShare.TWO_THIRDS

    /** The tile holding one of [views], or -1. */
    fun indexOf(vararg views: TileView): Int = tiles.indexOfFirst { it != null && it in views }

    /** The tile a card has taken, or -1. */
    val cardIndex: Int get() = tiles.indexOfFirst { it?.card != null }

    val card: FlexSource? get() = tiles.getOrNull(cardIndex)?.card

    fun shows(view: TileView): Boolean = view in tiles
}

/** What [PaneRules.arrange] decides from. */
data class PaneState(
    val settings: PaneSettings,
    val route: Boolean = false,
    val favoritesEmpty: Boolean = false,
    /** None, or held back by Ⓟ. */
    val notificationsEmpty: Boolean = false,
    /** Nothing playing or paused, for [PaneRules.IDLE_MS]. */
    val mediaIdle: Boolean = false,
    /** What wants a tile until it is dealt with, or null. */
    val card: TileView? = null,
    /** The pane the driver expanded, or null; also null while a newer card holds it off. */
    val expanded: Pane? = null,
    val callPopup: Boolean = false,
    val keypad: Boolean = false,
    val voicePanel: Boolean = false,
)

/** The rules for which panes are shown, pure and with no geometry (docs/dashboard.md, "Panes"). */
object PaneRules {
    /** How long the media pane is idle before it shrinks, so a gap between tracks moves nothing. */
    const val IDLE_MS = 5_000L

    /** A target that has just appeared or moved takes no press for this long. */
    const val PRESS_GUARD_MS = 300L

    @JvmStatic
    fun arrange(state: PaneState): Arrangement {
        val grown = if (state.route && state.settings.growMapOnRoute) state.settings.mapShare.next() else state.settings.mapShare
        val popup = state.callPopup || state.keypad || state.voicePanel
        // The keypad's keys and the pop-ups' buttons keep the size they have at half share, so
        // the map gives up what is over half while one is open.
        val share = if (popup) minOf(grown, MapShare.HALF) else grown
        val base = baseTiles(state)
        if (!popup) expanded(state, share)?.let { return it }
        return place(state, share, withCard(base, state.card))
            .copy(callPopup = state.callPopup, keypad = state.keypad, voicePanel = state.voicePanel)
    }

    /** What the settings put in each tile now, with the trip panel in and empty ones out. */
    private fun baseTiles(state: PaneState): List<TileView?> {
        val left = view(state.settings.left, state)
        // The same choice twice is shown once, across the row.
        val right = if (state.settings.right == state.settings.left) null else view(state.settings.right, state)
        val tiles = listOf(left, right)
        if (!state.route || TileView.TRIP in tiles) return tiles
        // End route is never hidden: with no favourites tile the trip takes the left one, and
        // what was there moves over if the right is free.
        return listOf(TileView.TRIP, right ?: left)
    }

    private fun view(content: TileContent, state: PaneState): TileView? {
        val hide = state.settings.hideEmptyTiles
        return when (content) {
            TileContent.FAVORITES -> when {
                state.route -> TileView.TRIP
                hide && state.favoritesEmpty -> null
                else -> TileView.FAVORITES
            }
            TileContent.NOTIFICATIONS -> TileView.NOTIFICATIONS.takeUnless { hide && state.notificationsEmpty }
            TileContent.WEATHER -> TileView.WEATHER
            TileContent.DRIVE -> TileView.DRIVE
            TileContent.NOTHING -> null
        }
    }

    /**
     * [card] over a free tile if there is one, else the right one, but never over the trip
     * panel. A notification's card takes its list's tile, and with no list there is none. The
     * weather view takes the Weather tile where there is one, so the weather is never there twice.
     */
    private fun withCard(tiles: List<TileView?>, card: TileView?): List<TileView?> {
        if (card == null) return tiles
        val index = when {
            card == TileView.NOTIFICATION_CARD -> tiles.indexOf(TileView.NOTIFICATIONS)
            card == TileView.WEATHER_CARD && TileView.WEATHER in tiles -> tiles.indexOf(TileView.WEATHER)
            tiles[1] == null -> 1
            tiles[0] == null -> 0
            tiles[1] == TileView.TRIP -> 0
            else -> 1
        }
        return tiles.mapIndexed { i, view -> if (i == index) card else view }
    }

    private fun expanded(state: PaneState, share: MapShare): Arrangement? = when (state.expanded) {
        null -> null
        Pane.MAP -> Arrangement(share, MediaForm.HIDDEN, listOf(null, null), Pane.MAP)
        Pane.MEDIA -> Arrangement(share, MediaForm.EXPANDED, listOf(null, null), Pane.MEDIA)
        Pane.TRIP -> {
            val chosen = state.settings.left == TileContent.FAVORITES || state.settings.right == TileContent.FAVORITES
            val view = if (state.route) TileView.TRIP else TileView.FAVORITES.takeIf { chosen }
            // Over the whole side, so which of the two tiles it is no longer matters.
            view?.let { Arrangement(share, MediaForm.HIDDEN, listOf(it, null), Pane.TRIP) }
        }
    }

    /** The media pane's shape beside [tiles], and what a stacked side has no room for left out. */
    private fun place(state: PaneState, share: MapShare, tiles: List<TileView?>): Arrangement {
        if (tiles.all { it == null }) return Arrangement(share, MediaForm.WHOLE, tiles)
        val media = if (state.mediaIdle && state.settings.shrinkIdleMedia) MediaForm.STRIP else MediaForm.FULL
        if (share != MapShare.TWO_THIRDS || tiles.any { it == null }) return Arrangement(share, media, tiles)
        val card = tiles.indexOfFirst { it?.card != null }
        return when {
            card < 0 -> Arrangement(share, if (media == MediaForm.STRIP) media else MediaForm.COMPACT, tiles)
            // A card's buttons keep their size on a narrow side only with half its height. The
            // trip panel must stay, so there the media pane waits; otherwise the other tile does.
            TileView.TRIP in tiles -> Arrangement(share, MediaForm.HIDDEN, tiles)
            else -> Arrangement(share, media, tiles.mapIndexed { i, view -> view.takeIf { i == card } })
        }
    }
}

/**
 * Keeps a press aimed at the old layout off whatever has just taken its place: a part of the
 * screen that appeared or moved less than [guardMillis] ago takes none.
 *
 * Pure JVM and not thread safe: [Dashboard] calls it under its lock.
 */
class PressGuard(private val guardMillis: Long) {
    /** One pressable part of the screen: where it is, and [key], which changes with what it holds. */
    data class Region(val name: String, val box: Box, val key: String = "")

    private var since: Map<Region, Long>? = null

    /** What can be pressed from [nowMillis] on. The first set is there from the start, so it is not held back. */
    fun show(regions: List<Region>, nowMillis: Long) {
        val before = since
        since = regions.associateWith { region ->
            when {
                before == null -> Long.MIN_VALUE
                else -> before[region] ?: nowMillis
            }
        }
    }

    fun blocks(px: Int, py: Int, nowMillis: Long): Boolean =
        since.orEmpty().any { (region, from) ->
            from != Long.MIN_VALUE && region.box.contains(px, py) && nowMillis - from in 0 until guardMillis
        }
}
