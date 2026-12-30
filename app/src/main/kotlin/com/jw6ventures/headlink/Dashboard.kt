package com.jw6ventures.headlink

import java.time.ZoneId

/** A rectangle in video frame coordinates. Plain JVM, so tools/jni-host-test can check it. */
data class Box(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
    val centerX: Int get() = x + width / 2
    val centerY: Int get() = y + height / 2

    fun contains(px: Int, py: Int): Boolean = px >= x && px < right && py >= y && py < bottom

    fun overlaps(other: Box): Boolean = x < other.right && other.x < right && y < other.bottom && other.y < bottom
}

/**
 * A live alternative as the dashboard knows it: which one, where its bubble goes, what it
 * says, and its line, which Routes frames the map on (null frames the bubble alone).
 */
data class AlternativeMark @JvmOverloads constructor(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val label: String,
    val route: Route? = null,
)

/** What moves with the map on one frame, in drawing order. */
private class MovingBubbles(val alternatives: List<AlternativeBubble>, val voicePins: List<VoicePinView>)

/** An alternative's bubble on this frame: where, what it says, and whether a finger is on it. */
data class AlternativeBubble(val id: Long, val box: Box, val label: String, val pressed: Boolean)

/**
 * The offer as the divided turn card draws it (P9.6, docs/navigation.md): "Faster: −7 min",
 * the reason, and which of Take and Keep a finger is on. Words only, so the chrome repaints
 * when what it says changes and not when the traffic loop republishes the same offer.
 */
data class OfferCard(val id: Long, val label: String, val reason: String, val pressed: String?)

/** Take or Keep pressed on offer [id] (P9.6): [take] is Take. */
data class OfferAnswer(val id: Long, val take: Boolean)

/** Where the last Home Assistant press stands: none, waiting for the server, or its answer. */
enum class HomeAssistantState { IDLE, SENDING, OK, FAILED }

/** The Home Assistant bubble on this frame: whether a finger is on it, and [state]. */
data class HomeAssistantButton(val pressed: Boolean, val state: HomeAssistantState)

/** The voice assistant's mic bubble on this frame: whether a finger is on it, and whether a conversation is open. */
data class VoiceButton(val pressed: Boolean, val active: Boolean)

/**
 * The voice assistant's conversation panel on this frame: what it shows, the row a finger
 * is on (-1 for none), and the button a finger is on ("primary" or "cancel"), or null.
 */
data class VoicePanelView(val content: VoicePanelContent, val pressedRow: Int, val pressedButton: String?)

/**
 * One of the panel's numbered pins on this frame: its index in [VoicePanelContent.pins],
 * where its bubble goes, its number, and whether a finger is on it.
 */
data class VoicePinView(val index: Int, val box: Box, val label: String, val pressed: Boolean)

/**
 * How the turn card divides while a faster way round is offered (P9.6). The choice was left
 * to lab renders at the truck's pane size, so both are built.
 */
enum class OfferLayout(val key: String) {
    /** The turn card as it always is, with the offer in a band of its own beneath it. */
    STACKED("stacked"),

    /** One card: the turn at the left, two fifths wide, the offer at the right. */
    SIDE_BY_SIDE("side-by-side"),
}

/**
 * Layout of the projected dashboard inside the video content rectangle (spec §8.2): a
 * status header across the top, an owned map at one side below it, and beside the map the
 * media pane over two tiles. How wide the map is, what the tiles hold and which panes are
 * there at all is the [arrangement]'s to say. The turn card lies across the top of the map
 * during a route.
 *
 * The map side is configurable because which side falls to hand depends on the vehicle,
 * and getting it wrong is only discoverable from the driver's seat — the same reason
 * `scene_area` is a setting rather than a constant.
 */
class DashboardLayout @JvmOverloads constructor(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val mapOnLeft: Boolean,
    /** How the turn card divides for an offer (P9.6); [defaultOfferLayout] unless a test asks. */
    val offerLayout: OfferLayout = defaultOfferLayout,
    /** Which panes are shown and what each holds; [PaneBoxes] says where that puts them. */
    val arrangement: Arrangement = Arrangement(),
    /** Whether the turn card has its lane row, which makes it taller ([laneRowHeight]). */
    val laneRow: Boolean = false,
    /** The smallest text drawn in it, as a share of [height]. Moves no pane and no target. */
    val textFloor: TextFloor = TextFloor.DEFAULT,
) {
    /** Every size the drawing gives its text, held to [textFloor]. */
    val text: TextSize.Scale = TextSize.Scale(height, textFloor)

    val margin: Int = maxOf(2, width / 96)

    /** Tall enough for two lines of status at 1080p, and proportional below that. */
    val header: Int = maxOf(24, height / 9)

    private val bodyY: Int = y + header
    private val bodyHeight: Int = height - header

    val paneHeight: Int = bodyHeight - 2 * margin

    /** The sizes at half share, which no arrangement goes under. */
    private val measures = PaneMeasures(width, height, margin, header)

    /** The map over everything under the header, by the driver's own button. */
    private val mapAlone: Boolean = arrangement.expanded == Pane.MAP

    private val mapWidth: Int = if (mapAlone) width - 2 * margin else arrangement.share.of(measures.available)

    /** What is left beside the map: the media pane and the tiles, and the pop-ups over them. */
    private val side: Box = run {
        val w = if (arrangement.share == MapShare.HALF) measures.halfWidth else measures.available - arrangement.share.of(measures.available)
        val left = if (mapOnLeft) x + width - margin - w else x + margin
        Box(left, bodyY + margin, if (mapAlone) 0 else w, if (mapAlone) 0 else paneHeight)
    }

    /** The width of the side beside the map. */
    val paneWidth: Int get() = side.width

    val map: Box = Box(
        if (mapOnLeft || mapAlone) x + margin else side.right + margin,
        bodyY + margin,
        // A pixel the halves leave over goes to the map, so the two always meet the margins.
        if (mapAlone) mapWidth else width - 3 * margin - side.width,
        paneHeight,
    )

    private val panes = PaneBoxes(measures, side, arrangement)

    /**
     * Now playing, across the full width of the side the map does not occupy.
     *
     * It takes the whole top row rather than one tile of four because it is the only
     * tile with something to show at a glance — cover art, a title and three targets
     * a driver has to hit without looking. A quarter of the half-screen made the
     * transport buttons smaller than a fingertip deserves at arm's length.
     */
    val media: Box = panes.media

    /** The two tiles, left then right in the settings' order; one not shown has no size. */
    val tiles: List<Box> = panes.tiles

    private val mediaBoxes = MediaBoxes(measures, media, arrangement.media)

    /**
     * Square cover art at the left of the media pane.
     *
     * Capped at a third of the pane width as well as its height: sized on height alone
     * it took nearly half the pane, which left the title truncated and squeezed the
     * three transport buttons into the remainder. The art is the least important thing
     * here — it is the only element a driver never needs to read. A pane that has the whole
     * side has room for it larger ([MediaBoxes]).
     */
    val albumArt: Box = mediaBoxes.art

    /** The media pane's title, artist, album and player. */
    val mediaText: Box = mediaBoxes.text

    /**
     * Diameter of the floating map controls.
     *
     * Sized against the pane rather than the frame, and generously: these are pressed
     * from the driver's seat, at arm's length, in a moving vehicle. A control small
     * enough to look tidy on a phone is one a driver has to aim at. The same at every map
     * share, so the bubbles are neither smaller on a narrow map nor move under a learned finger.
     */
    val bubbleSize: Int = measures.bubble

    /**
     * The floating controls in the map pane's bottom-left corner, stacked upwards from
     * index 0: recentre nearest the corner, the compass above it.
     *
     * The bottom-left corner because the map's other two occupied corners are taken —
     * the ODbL attribution and, since P7.2, the zoom stack sit bottom-right, and the top
     * is kept for the turn card — and because the bottom of the pane is
     * the part of it a driver is least often reading: what matters on a map that is
     * following the vehicle is ahead of the marker, not behind it.
     */
    fun mapBubble(index: Int): Box {
        val bottom = map.bottom - margin - index * (bubbleSize + margin)
        return Box(map.x + margin, bottom - bubbleSize, bubbleSize, bubbleSize)
    }

    /**
     * The floating map control at a point, or null.
     *
     * Square targets for round bubbles: a finger aimed at the middle of one can land in
     * the corner of its box, and refusing that press because the drawing is a circle
     * would make the control harder to hit than it looks. The gaps between them are a
     * whole margin wide, so a square target cannot reach its neighbour.
     */
    fun hitMapBubble(px: Int, py: Int): String? =
        MAP_ACTIONS.indices.firstOrNull { mapBubble(it).contains(px, py) }?.let { MAP_ACTIONS[it] }

    /**
     * Text size of the ODbL credit in the map pane's bottom-right corner. Here rather than
     * in the drawing because the zoom bubbles stack above it, and the two must agree.
     */
    val attributionTextSize: Int = maxOf(10, map.height / 40)

    /**
     * The top of the credit's backing plate. Its width depends on the font, so only its
     * height is laid out; it runs leftwards from the pane's right edge, under the zoom
     * stack and clear of the bottom-left one.
     */
    val attributionTop: Int = map.bottom - margin / 2 - attributionTextSize

    /** Under half the width, the map's controls and credits no longer fit beside each other everywhere. */
    private val mapNarrow: Boolean = map.width < measures.halfWidth

    private val trafficCreditPad: Int = maxOf(1, attributionTextSize * 3 / 10)
    private val trafficCreditHeight: Int = attributionTextSize + 2 * trafficCreditPad

    /** What the zoom stack stands above: the credit, and on a narrow map the traffic credit over it. */
    private val creditsTop: Int = attributionTop - if (mapNarrow) trafficCreditHeight else 0

    /**
     * The zoom bubbles (P7.2), + above −, in the pane's bottom-right corner
     * above the credit: index 0 is + and 1 is −, in [ZOOM_ACTIONS] order.
     *
     * The bottom-right because four bubbles in the one
     * bottom-left stack would climb more than half the pane, and the top of the pane is
     * kept for the turn card. The same size and spacing as the left stack, so a finger
     * that has learned one knows the other.
     */
    fun zoomBubble(index: Int): Box {
        val fromBottom = ZOOM_ACTIONS.size - 1 - index
        val bottom = creditsTop - margin - fromBottom * (bubbleSize + margin)
        return Box(map.right - margin - bubbleSize, bottom - bubbleSize, bubbleSize, bubbleSize)
    }

    /**
     * A live alternative's "+6 min" bubble centred on ([x], [y]), kept inside the map pane:
     * as tall as three quarters of a map bubble, wide enough for "+12 min", and never
     * smaller than a finger.
     */
    fun alternativeBubble(x: Int, y: Int): Box {
        val height = maxOf(24, bubbleSize * 3 / 4)
        val width = height * 5 / 2
        val left = (x - width / 2).coerceIn(map.x, maxOf(map.x, map.right - width))
        val top = (y - height / 2).coerceIn(map.y, maxOf(map.y, map.bottom - height))
        return Box(left, top, width, height)
    }

    /**
     * Expands the map to everything under the header and puts it back: a bubble like the
     * others at the top of the zoom stack, where it stays whatever the map's width.
     */
    val mapExpand: Box = run {
        val zoomIn = zoomBubble(0)
        Box(zoomIn.x, zoomIn.y - margin - bubbleSize, bubbleSize, bubbleSize)
    }

    /** The zoom action at a point, or null. Square targets, as [hitMapBubble] explains. */
    fun hitZoomBubble(px: Int, py: Int): String? =
        ZOOM_ACTIONS.indices.firstOrNull { zoomBubble(it).contains(px, py) }?.let { ZOOM_ACTIONS[it] }

    /**
     * The Home Assistant button where the header has no room for it (James, 28 October
     * 2026): a bubble like the others, a margin right of recentre along the map pane's
     * bottom edge, clear of the compass column's Gas, Food and Shop and of both credits. On a
     * map narrower than half the width the ODbL credit reaches under it, so it stands above that.
     */
    val homeAssistantBubble: Box = run {
        val recentre = mapBubble(0)
        val y = if (mapNarrow) zoomBubble(ZOOM_ACTIONS.size - 1).y else recentre.y
        Box(recentre.right + margin, y, bubbleSize, bubbleSize)
    }

    /**
     * The battery at the header's right edge: a glyph that fills with the level, then the
     * percentage. Reserved at a fixed width so "100%" fits and the things to its left do
     * not move as the level changes.
     */
    val headerBattery: Box = run {
        val w = header * 13 / 10
        Box(x + width - margin - w, y, w, header)
    }

    /**
     * Cell signal, left of the battery: four bars for the primary SIM with its network
     * type beside them, and a row of dots under the bars for each other SIM.
     */
    val headerSignal: Box = run {
        val w = header * 11 / 10
        Box(headerBattery.x - margin - w, y, w, header)
    }

    /**
     * The header's touch targets (P7.3), left of the signal, in
     * [HEADER_ACTIONS] order from the left: Ⓟ, then ☀/☾.
     *
     * Header-height squares, because the header is as tall as a target can be without
     * taking room from the panes, and a margin apart, so a square target cannot reach its
     * neighbour. They run to the top of the content rectangle: a finger reaching up
     * lands on the edge of the picture first.
     */
    fun headerIcon(index: Int): Box {
        val fromRight = HEADER_ACTIONS.size - 1 - index
        val right = headerSignal.x - margin - fromRight * (header + margin)
        return Box(right - header, y, header, header)
    }

    /** The header action at a point, or null. */
    fun hitHeaderIcon(px: Int, py: Int): String? =
        HEADER_ACTIONS.indices.firstOrNull { headerIcon(it).contains(px, py) }?.let { HEADER_ACTIONS[it] }

    /**
     * How far right the header's text may run: the clock, speed and compass stop a margin
     * short of the first icon. The turn line that used to fill the rest is on the turn
     * card since P7.4, and the room it leaves stays empty.
     */
    val headerTextRight: Int get() = headerIcon(0).x - margin

    /**
     * P10: the weather item (docs/dashboard.md), a margin left of Ⓟ: full header height,
     * like the icons, and a fixed 2.2 headers wide, so the clock and the speed never move as
     * the temperature changes. The glyph and the text sit half a margin in from each other
     * and the box's edge: with whole margins, "-12°C" did not fit by the generous
     * [EM_PER_CHARACTER] estimate, and a wider box left Ford's 726x480 header too little
     * room for the clock, speed and bearing (WeatherTest). Drawn, and a target, only while
     * Show weather is on.
     */
    val headerWeather: Box = run {
        val w = header * 22 / 10
        val right = headerIcon(0).x - margin
        Box(right - w, y, w, header)
    }

    /** How far right the header's text may run: short of the weather item while it is shown. */
    fun headerTextRight(weather: Boolean): Int = if (weather) headerWeather.x - margin else headerTextRight

    /**
     * The Home Assistant button in the header, a header-height square a margin left of the
     * weather item, or of Ⓟ while weather is off: "near the weather button" (James).
     */
    fun headerHomeAssistant(weather: Boolean): Box {
        val right = (if (weather) headerWeather.x else headerIcon(0).x) - margin
        return Box(right - header, y, header, header)
    }

    /**
     * Whether the header has room for the button with the weather shown: the clock, the
     * speed, the compass and the bearing still fit left of it, by the generous
     * [EM_PER_CHARACTER] estimate WeatherTest holds the weather item to. True at 1080p and
     * 800x480; false at Ford's 726x480, whose header has a few pixels to spare, so there the
     * button is [homeAssistantBubble] instead. Decided once for the layout, weather shown or
     * not, so the button never moves between the header and the map mid-drive.
     */
    val homeAssistantInHeader: Boolean = run {
        val big = header * 0.52f
        val small = header * 0.24f
        val text = margin + EM_PER_CHARACTER * big * 5 + 2 * margin + EM_PER_CHARACTER * big * 7 + 2 * margin + big +
            EM_PER_CHARACTER * small * 8
        x + text <= headerHomeAssistant(true).x - margin
    }

    /** Where the Home Assistant button is: in the header when it fits, else the map bubble. */
    fun homeAssistant(weather: Boolean): Box = if (homeAssistantInHeader) headerHomeAssistant(weather) else homeAssistantBubble

    /** Whether a point is on the Home Assistant button. Square, as [hitMapBubble] explains. */
    fun hitHomeAssistant(px: Int, py: Int, weather: Boolean): Boolean = homeAssistant(weather).contains(px, py)

    /** How far right the header's text may run with the weather item and the Home Assistant button as shown. */
    fun headerTextRight(weather: Boolean, homeAssistant: Boolean): Int =
        if (homeAssistant && homeAssistantInHeader) headerHomeAssistant(weather).x - margin else headerTextRight(weather)

    /**
     * The voice assistant's mic bubble (spec §2.1 as amended 30 November 2026): a bubble
     * like the others, at the top of the bottom-left stack, a margin above the compass.
     * Not along the pane's bottom edge beside recentre or the Home Assistant bubble: at
     * Ford's 726x480 a third bubble there reaches the traffic credit (DashboardVoiceTest).
     * Gas, Food and Shop stop a margin above it ([poiColumnFits]).
     */
    val voiceBubble: Box = mapBubble(MAP_ACTIONS.size)

    /** Whether a point is on the weather item. It cannot reach Ⓟ: a margin lies between them. */
    fun hitHeaderWeather(px: Int, py: Int): Boolean = headerWeather.contains(px, py)

    /** The weather item's condition glyph, a square at its left, and its temperature's text size. */
    val headerWeatherGlyph: Int = header * 6 / 10
    val headerWeatherTextSize: Float = header * 0.42f

    /**
     * The temperature as the item has room for it: [full], "78°F", else [short],
     * "78°". Judged by [EM_PER_CHARACTER], a generous width, so what is chosen here fits
     * whatever the font; the drawing still cuts rather than overruns.
     */
    fun headerWeatherText(full: String, short: String): String {
        val room = headerWeather.width - headerWeatherGlyph - margin
        return if (EM_PER_CHARACTER * headerWeatherTextSize * full.length <= room) full else short
    }

    /** The tile at a point in frame coordinates, or -1. */
    fun hitTile(px: Int, py: Int): Int = tiles.indexOfFirst { it.contains(px, py) }

    /**
     * The strip across the top of a tile that carries its label; the tile's content
     * starts under it. As tall as at half share however tall the tile is, so the height a
     * tile gains goes to its content.
     */
    fun tileTitleHeight(tile: Box): Int = minOf(measures.tileStrip, tile.height / 4)

    /** The tallest a line of the large media pane's text is, however much room there is. */
    val tileLineHeight: Float = measures.rowHeight / 6f

    /** What a tile has for its content, under its label. */
    private fun tileContent(tile: Box): Box {
        val top = tile.y + tileTitleHeight(tile)
        return Box(tile.x + margin, top, maxOf(0, tile.width - 2 * margin), maxOf(0, tile.bottom - margin - top))
    }

    private fun tileOf(vararg views: TileView): Box? = tiles.getOrNull(arrangement.indexOf(*views))

    /** The tile with the favourites, or the trip panel in their place; no size with neither. */
    val favoritesTile: Box = tileOf(TileView.FAVORITES, TileView.TRIP) ?: Box(side.x, side.y, 0, 0)

    private val tripAlone: Boolean = arrangement.expanded == Pane.TRIP

    /**
     * The favourites' label strip, which is also the button that expands them: at least a map
     * bubble tall together with the margin above the tile.
     */
    private val favoritesStrip: Int = if (favoritesTile.height > 0) maxOf(tileTitleHeight(favoritesTile), bubbleSize - margin) else 0

    /**
     * The scrolling list inside the favorites tile, under its label and inset by the
     * margin, so a row's edge never touches the tile's.
     */
    val favoritesList: Box = run {
        val tile = favoritesTile
        val top = tile.y + favoritesStrip
        // What the strip takes to be a full target comes off the inset under the list, not the rows.
        val inset = maxOf(margin / 2, margin - (favoritesStrip - tileTitleHeight(tile)))
        Box(tile.x + margin, top, maxOf(0, tile.width - 2 * margin), maxOf(0, tile.bottom - inset - top))
    }

    /**
     * Height of one favorite row: at half share [FAVORITE_ROWS] of them fill the list exactly,
     * and a taller list holds as many more as keep that height, sharing what is left over.
     * Expanded by the driver, the rows are a quarter taller as well.
     *
     * Three rather than four or five, for the reason the media buttons are as big as
     * they are: a row is pressed from the driver's seat in a moving vehicle, and the
     * list scrolls, so showing fewer at once costs a swipe where a smaller target would
     * cost a miss.
     */
    val favoriteRowHeight: Int = rowHeight(favoritesList, if (tripAlone) measures.favoriteRow * 5 / 4 else measures.favoriteRow)

    /**
     * What the text of a row [height] tall is sized by. Only a wider list has larger text than
     * at half share, where rows are [least] tall: in one that is just taller, larger names
     * would only be cut sooner.
     */
    private fun rowTextHeight(height: Int, least: Int, list: Box): Float =
        minOf(height.toFloat(), least * maxOf(1f, list.width.toFloat() / measures.tileListWidth))

    /** Rows at least [least] tall that fill [list] exactly. */
    private fun rowHeight(list: Box, least: Int): Int = maxOf(1, list.height / maxOf(1, list.height / least))

    /**
     * How far a finger may wander before a press on a favorite becomes a scroll of the
     * list instead: a fifth of a row, so a tap that lands and lifts with a little shake
     * is still a tap.
     */
    val favoriteSlop: Int = maxOf(4, favoriteRowHeight / 5)

    /** What a favourite's name is sized by: its row at half share, and no more than its own. */
    val favoriteTextHeight: Float = rowTextHeight(favoriteRowHeight, measures.favoriteRow, favoritesList)

    /** The row for favorite [index] with the list scrolled [scroll] pixels up. */
    fun favoriteRow(index: Int, scroll: Int): Box = listRow(favoritesList, favoriteRowHeight, index, scroll)

    /**
     * The favorite under a point with the list of [count] entries scrolled [scroll]
     * pixels up, or -1: outside the list, or on the empty space past its last entry.
     */
    fun hitFavorite(px: Int, py: Int, scroll: Int, count: Int): Int =
        hitListRow(favoritesList, favoriteRowHeight, px, py, scroll, count)

    /** The furthest the list of [count] entries can scroll: zero while they all fit. */
    fun favoritesMaxScroll(count: Int): Int = listMaxScroll(favoritesList, favoriteRowHeight, count)

    /**
     * Row [index] of a scrolling list in [list] with rows [rowHeight] tall, scrolled [scroll]
     * pixels up. The favourites (P6.6) and the notifications (P7.8) are both this shape, so
     * the arithmetic is written once.
     */
    fun listRow(list: Box, rowHeight: Int, index: Int, scroll: Int): Box =
        Box(list.x, list.y + index * rowHeight - scroll, list.width, rowHeight)

    /** The row of [count] under a point, or -1: outside [list], or past its last row. */
    fun hitListRow(list: Box, rowHeight: Int, px: Int, py: Int, scroll: Int, count: Int): Int {
        if (!list.contains(px, py)) return -1
        val index = (py - list.y + scroll) / rowHeight
        return if (index in 0 until count) index else -1
    }

    /** The furthest a list of [count] rows can scroll: zero while they all fit. */
    fun listMaxScroll(list: Box, rowHeight: Int, count: Int): Int = maxOf(0, count * rowHeight - list.height)

    // --- P7.8, P7.9: the flex tile ---------------------------------------

    /**
     * The tile a card has taken over (a call, a place, the weather view or an alert), or the
     * right one while none has.
     */
    val flexTile: Box = tiles.getOrNull(arrangement.cardIndex) ?: tiles[FLEX_TILE]

    private val notificationsTile: Box = tileOf(TileView.NOTIFICATIONS) ?: flexTile

    /**
     * The notification list, placed in its tile as the favourites are in theirs. In a tile
     * too short for a label over a whole row, as beside a trip panel on a narrow side, the
     * label goes and the row stays.
     */
    val notificationsList: Box = run {
        val tile = notificationsTile
        val strip = minOf(tileTitleHeight(tile), tile.height - margin - measures.notificationRow)
        val labelled = strip >= measures.tileStrip / 2
        val top = tile.y + if (labelled) strip else margin / 2
        val bottom = tile.bottom - if (labelled) margin else margin / 2
        Box(tile.x + margin, top, maxOf(0, tile.width - 2 * margin), maxOf(0, bottom - top))
    }

    /** Where the tapped weather view and an alert are drawn, in [flexTile]. */
    val cardContent: Box = tileContent(flexTile)

    /** The permanent weather tile's view and the drive details, each under its label. */
    val weatherContent: Box = shortContent(tileOf(TileView.WEATHER))
    val driveContent: Box = shortContent(tileOf(TileView.DRIVE))

    /** [tileContent], or all of a tile too short to carry a label as well. */
    private fun shortContent(tile: Box?): Box = when {
        tile == null -> Box(side.x, side.y, 0, 0)
        tile.height >= measures.rowHeight * 3 / 5 -> tileContent(tile)
        else -> Box(tile.x + margin, tile.y + margin / 2, maxOf(0, tile.width - 2 * margin), maxOf(0, tile.height - margin))
    }

    /** Whether [content] left room for its tile's label. */
    fun labelled(tile: Box, content: Box): Boolean = content.y - tile.y > margin

    /**
     * Height of one notification row: [NOTIFICATION_ROWS] fill the list at half share. Two rather than
     * the favourites' three, because a row carries two lines — who and which app, large,
     * then a line of the text, small — and three would bring the small line under 12 px at
     * 800x480. It scrolls like the favourites, so fewer at once costs a swipe, not a miss.
     */
    val notificationRowHeight: Int = rowHeight(notificationsList, measures.notificationRow)

    /** As [favoriteTextHeight]. */
    val notificationTextHeight: Float = rowTextHeight(notificationRowHeight, measures.notificationRow, notificationsList)

    /** Notification rows in view at once. */
    val notificationRowsShown: Int = notificationsList.height / notificationRowHeight

    /** A fifth of a row, as [favoriteSlop] is. */
    val notificationSlop: Int = maxOf(4, notificationRowHeight / 5)

    fun notificationRow(index: Int, scroll: Int): Box = listRow(notificationsList, notificationRowHeight, index, scroll)

    fun hitNotification(px: Int, py: Int, scroll: Int, count: Int): Int =
        hitListRow(notificationsList, notificationRowHeight, px, py, scroll, count)

    fun notificationsMaxScroll(count: Int): Int = listMaxScroll(notificationsList, notificationRowHeight, count)

    /** The caller's name on the call card, under the tile's label strip. */
    val callName: Box = run {
        val tile = flexTile
        Box(tile.x + margin, tile.y + tileTitleHeight(tile), maxOf(0, tile.width - 2 * margin), tile.height / 5)
    }

    /** A connected call's running duration, under the name. */
    val callDuration: Box = Box(callName.x, callName.bottom, callName.width, flexTile.height / 9)

    /**
     * Answer (index 0) and Decline (1) while ringing: each half the tile's width and the
     * full height under the name. The biggest targets the tile can give: a
     * ringing call wants a decision now, from the driver's seat, at arm's length.
     */
    fun ringButton(index: Int): Box {
        val tile = flexTile
        val top = callName.bottom + margin
        val w = maxOf(0, (tile.width - 3 * margin) / 2)
        return Box(tile.x + margin + index * (w + margin), top, w, maxOf(0, tile.bottom - margin - top))
    }

    /**
     * Button [index] of [count] in a connected call's row under the duration: Mute, Keypad
     * and Hang up with full controls, or Hang up alone across the row.
     */
    fun callRowButton(index: Int, count: Int): Box {
        val tile = flexTile
        val top = callDuration.bottom + margin
        val n = maxOf(1, count)
        val w = maxOf(0, (tile.width - (n + 1) * margin) / n)
        return Box(tile.x + margin + index * (w + margin), top, w, maxOf(0, tile.bottom - margin - top))
    }

    /** Where button [index] of [actions] ([FlexRules.actions]) is drawn and hit. */
    fun callActionBox(actions: List<String>, index: Int): Box =
        if (actions == FlexRules.RING_ACTIONS) ringButton(index) else callRowButton(index, actions.size)

    /** Where the notification card's text goes: from under the label down to its buttons. */
    val notificationCardText: Box = run {
        val top = notificationsList.y
        Box(notificationsList.x, top, notificationsList.width, maxOf(0, callRowButton(0, 1).y - margin - top))
    }

    /** The notification card's button at a point, of those [actions] it shows, or null: the call row's boxes. */
    fun hitNotificationCardAction(px: Int, py: Int, actions: List<String>): String? =
        actions.indices.firstOrNull { callRowButton(it, actions.size).contains(px, py) }?.let { actions[it] }

    /** The call action at a point, of those [actions] the card shows, or null. */
    fun hitCallAction(px: Int, py: Int, actions: List<String>): String? =
        actions.indices.firstOrNull { callActionBox(actions, it).contains(px, py) }?.let { actions[it] }

    /**
     * The minimised call card above its buttons, which opens the pop-up again. The buttons
     * keep their own presses ([hitCallAction] is asked first).
     */
    fun hitCallCard(px: Int, py: Int): Boolean = flexTile.contains(px, py)

    /** The call pop-up, over the same side as the keypad. */
    val callPopup: CallPopupBoxes = CallPopupBoxes(margin, side, maxOf(bubbleSize, side.height / 8))

    /** The pop-up's action at a point, of those [actions] it shows, [MINIMISE], or null. */
    fun hitCallPopup(px: Int, py: Int, actions: List<String>): String? = when {
        callPopup.minimise.contains(px, py) -> MINIMISE
        else -> actions.indices.firstOrNull { callPopup.button(it, actions.size).contains(px, py) }?.let { actions[it] }
    }

    /**
     * The keypad (P7.9): a pop-up over the whole half the map does not occupy —
     * the media pane and both tiles — so the map stays in view. Inside the tile, which is
     * about 455 px square at 1080p, twelve keys would be about 140 × 100 px; over the half
     * they are about 290 × 180.
     */
    val keypad: Box = side

    /** The strip along the keypad's top: the call's keys so far, then Close at its right. */
    private val keypadStripHeight: Int = keypad.height / 8

    /**
     * Close, at the right of the top strip: a quarter of the keypad's width, so it is a
     * target of its own and not something a finger reaching for 3 lands on.
     */
    val keypadClose: Box = run {
        val w = keypad.width / 4
        Box(keypad.right - margin - w, keypad.y + margin, w, keypadStripHeight)
    }

    /** The echo of this call's keys, left of Close. Drawn only; not a target. */
    val keypadEcho: Box = Box(
        keypad.x + margin,
        keypad.y + margin,
        maxOf(0, keypadClose.x - margin - keypad.x - margin),
        keypadStripHeight,
    )

    /** Key [index] of [FlexRules.KEYPAD_KEYS]: three columns, four rows, under the strip. */
    fun keypadKey(index: Int): Box {
        val top = keypadEcho.bottom + margin
        val w = maxOf(0, (keypad.width - 4 * margin) / 3)
        val h = maxOf(0, (keypad.bottom - margin - top - 3 * margin) / 4)
        val column = index % 3
        val row = index / 3
        return Box(keypad.x + margin + column * (w + margin), top + row * (h + margin), w, h)
    }

    /** The keypad key under a point, as an index into [FlexRules.KEYPAD_KEYS], or -1. */
    fun hitKeypadKey(px: Int, py: Int): Int =
        FlexRules.KEYPAD_KEYS.indices.firstOrNull { keypadKey(it).contains(px, py) } ?: -1

    // --- The voice assistant's conversation panel -------------------------------------

    /**
     * The voice assistant's conversation panel: over the same half as the keypad, so the
     * map and the numbered pins on it stay in view beside the pick list.
     */
    val voicePanel: Box get() = keypad

    /** The panel's title, across its top. */
    val voicePanelTitle: Box =
        Box(keypad.x + margin, keypad.y + margin, maxOf(0, keypad.width - 2 * margin), keypad.height / 8)

    /** "Listening…" and the like, under the title. */
    val voicePanelStatus: Box =
        Box(voicePanelTitle.x, voicePanelTitle.bottom, voicePanelTitle.width, keypad.height / 14)

    /**
     * The panel's buttons across its bottom, in [VOICE_PANEL_ACTIONS] order: index 0 the
     * primary (Send, Go, Done), 1 Cancel. Each half the panel and a map bubble tall, or a
     * sixth of the panel if that is less.
     */
    fun voicePanelButton(index: Int): Box {
        val panel = voicePanel
        val h = minOf(bubbleSize, panel.height / 6)
        val w = maxOf(0, (panel.width - 3 * margin) / 2)
        return Box(panel.x + margin + index * (w + margin), panel.bottom - margin - h, w, h)
    }

    /** Where the message or the pick list goes: between the status line and the buttons. */
    val voicePanelBody: Box = run {
        val top = voicePanelStatus.bottom + margin
        Box(voicePanelTitle.x, top, voicePanelTitle.width, maxOf(0, voicePanelButton(0).y - margin - top))
    }

    /**
     * Row [index] of [count] in the pick list: the body shared equally among at most five,
     * and never more than a third of it, so one or two rows keep a list row's size.
     */
    fun voicePanelRow(index: Int, count: Int): Box {
        val h = voicePanelBody.height / count.coerceIn(VOICE_PANEL_MIN_SLOTS, VOICE_PANEL_ROWS)
        return Box(voicePanelBody.x, voicePanelBody.y + index * h, voicePanelBody.width, h)
    }

    /** The panel button at a point, of [VOICE_PANEL_ACTIONS], or null. */
    fun hitVoicePanelButton(px: Int, py: Int): String? =
        VOICE_PANEL_ACTIONS.indices.firstOrNull { voicePanelButton(it).contains(px, py) }?.let { VOICE_PANEL_ACTIONS[it] }

    /** The pick-list row at a point of [count], or -1. */
    fun hitVoicePanelRow(px: Int, py: Int, count: Int): Int =
        (0 until minOf(count, VOICE_PANEL_ROWS)).firstOrNull { voicePanelRow(it, count).contains(px, py) } ?: -1

    /** A numbered voice pin centred on ([x], [y]): the same bubble as a live alternative's. */
    fun voicePin(x: Int, y: Int): Box = alternativeBubble(x, y)

    /**
     * The three transport buttons across the lower part of the media pane, right of the
     * cover art where the pane is as wide as at half share and under it where it is
     * narrower. The text above them is not a target.
     */
    fun mediaButton(index: Int): Box = mediaBoxes.button(index)

    /** Where the now-playing text goes: right of the art, above the buttons. */
    fun mediaTextX(): Int = mediaText.x

    fun mediaTextWidth(): Int = mediaText.width

    /**
     * The progress row: elapsed time, bar, track length, in the gap between the text
     * and the transport buttons. Not a target; seeking is the rewind and
     * fast-forward the head unit's own buttons already send.
     */
    val mediaProgress: Box = mediaBoxes.progress

    /**
     * Expands the media pane over both tiles and puts it back. The cover art is the button,
     * so the text and the transport buttons keep their room; the strip has a square at its
     * right, and the pane with no art its text, up to the header. Null for the idle player
     * list at its normal size, whose rows are targets from edge to edge.
     */
    fun mediaExpand(idle: Boolean): Box? = when (arrangement.media) {
        MediaForm.HIDDEN -> null
        MediaForm.STRIP -> Box(media.right - media.height, media.y, media.height, media.height)
        MediaForm.COMPACT -> Box(media.x, media.y - margin, media.width, mediaButton(0).y - media.y + margin).takeUnless { idle }
        MediaForm.EXPANDED -> if (idle) Box(media.x, media.y - margin, media.width, playersStrip + margin) else albumArt
        MediaForm.FULL, MediaForm.WHOLE -> albumArt.takeUnless { idle }
    }

    /** The label strip of the expanded pane while idle, which is its button too. */
    private val playersStrip: Int = maxOf(measures.tileStrip, bubbleSize - margin)

    /** The strip's Resume: all of it but the expand button. */
    val stripResume: Box = Box(media.x, media.y, maxOf(0, media.width - media.height - margin), media.height)

    /** The expanded pane's list of player apps, which scrolls: under the buttons, or all of an idle pane. */
    fun playersList(idle: Boolean): Box =
        if (!idle) {
            mediaBoxes.players
        } else {
            val top = media.y + playersStrip
            Box(media.x + margin, top, maxOf(0, media.width - 2 * margin), maxOf(0, media.bottom - margin - top))
        }

    fun playersRowHeight(idle: Boolean): Int = rowHeight(playersList(idle), if (idle) measures.playerRow else MediaBoxes.listRow(measures))

    fun playersMaxScroll(idle: Boolean, count: Int): Int = listMaxScroll(playersList(idle), playersRowHeight(idle), count)

    /** The transport action at a point, or null. */
    fun hitMedia(px: Int, py: Int): String? =
        MEDIA_ACTIONS.indices.firstOrNull { mediaButton(it).contains(px, py) }?.let { MEDIA_ACTIONS[it] }

    /**
     * The turn card (P7.4), across the top of the map pane and inset by the
     * margin like the floating controls.
     *
     * A fifth of the pane: tall enough for the distance in type a driver reads at arm's
     * length (about 90 px at 1080p, 40 at 800x480) over the street name, and short enough
     * that with the marker moved down under it ([markerBelow]) most of the road ahead
     * still shows. Full width, because the street name is the longest thing on it and is
     * truncated only when it has to be. With a [laneRow] it is that much taller, and what
     * it says stays where it was, in [turnWords].
     */
    val turnWords: Box = Box(map.x + margin, map.y + margin, maxOf(0, map.width - 2 * margin), maxOf(24, map.height / 5))

    /** The height of the lane row under [turnWords]: enough for an arrow a glance can tell from its neighbour. */
    private val laneRowHeight: Int = turnWords.height / 2

    /** What the lane row adds to the card now. */
    private val laneRowShown: Int = if (laneRow) laneRowHeight else 0

    /** The whole card: [turnWords], and the lane row under it when there is one. */
    val turnCard: Box = turnWords.copy(height = turnWords.height + laneRowShown)

    /** The maneuver icon's square at the card's left, inset by half a margin. */
    val turnIcon: Box = run {
        val inset = maxOf(1, margin / 2)
        val side = maxOf(0, turnWords.height - 2 * inset)
        Box(turnWords.x + inset, turnWords.y + inset, side, side)
    }

    /**
     * How far under the pane's centre the followed position is drawn while the card
     * shows: half the height the card takes from the top, so the marker sits in the middle
     * of the map left uncovered rather than a card's height closer to its top.
     */
    val markerBelow: Int = (turnCard.bottom - map.y) / 2

    /**
     * The trip panel's bottom row: End route, Routes and the voice toggle, left to right, a
     * margin apart, each the height of a media button (or what the tile leaves).
     *
     * **Routes and the toggle are two sevenths of the row each, End route the rest.** The row
     * inside the tile is only about two media buttons wide (375 px at 1080p, 144 at Ford's
     * 726x480), and End route is to stay the widest target there (James, 25 November 2026:
     * "End route should still be the biggest button"), so the two others are narrower than
     * they are tall: 41x95 at 726x480 beside End route's 62. Their glyphs are drawn to their
     * width; End route's words go on two lines ([endRouteTextSize]).
     */
    private val tripRowHeight: Int = minOf(measures.transportHeight, maxOf(0, favoritesTile.height - 3 * margin))

    private val tripRowNarrow: Int = minOf(tripRowHeight, maxOf(0, favoritesTile.width - 4 * margin) * 2 / 7)

    /** The voice-guidance toggle (P8.2): at the right end of the trip panel's bottom row. */
    val voiceToggle: Box = run {
        val tile = favoritesTile
        Box(tile.right - margin - tripRowNarrow, tile.bottom - margin - tripRowHeight, tripRowNarrow, tripRowHeight)
    }

    /**
     * Routes: a margin left of [voiceToggle], its size. Frames the map on the rest of the
     * route and the other ways to the destination, each with a "+N min" bubble to take it
     * (docs/dashboard.md, "Favourites tile and trip panel").
     */
    val routesButton: Box = run {
        val x = if (voiceToggle.width > 0) voiceToggle.x - margin - tripRowNarrow else voiceToggle.x
        Box(x, voiceToggle.y, tripRowNarrow, tripRowHeight)
    }

    /**
     * End route (P7.4): along the bottom of the trip panel, which takes the
     * favourites tile's place during a trip. **The height of a media button**: it is the
     * only way to cancel a route from the car, and it is the fix for a
     * mistaken favourite, so it is the biggest target on the panel. It stops a margin
     * short of [routesButton].
     */
    val endRoute: Box = run {
        val tile = favoritesTile
        val right = if (routesButton.width > 0) routesButton.x - margin else tile.right - margin
        Box(tile.x + margin, voiceToggle.y, maxOf(0, right - tile.x - margin), voiceToggle.height)
    }

    private val endRouteOneLineSize: Float = minOf(endRoute.height * 0.28f, (endRoute.width - 2f * margin) / 5f)

    private val endRouteTwoLineSize: Float = minOf(endRoute.height * 0.26f, (endRoute.width - margin) / 3.2f)

    /**
     * "End" over "route", in bold, or "End route" on one line: whichever is larger, both to
     * the button's width. On one line the words came to 10 px at 726x480 once Routes took
     * its share of the row; on two they are 17. About 2.9 em for "route" in bold, 3.2
     * allowed, with half a margin each side; 4.5 em for "End route", 5 allowed, with a margin.
     */
    val endRouteTextSize: Float = maxOf(endRouteTwoLineSize, endRouteOneLineSize)

    /** Whether "End route" is drawn on two lines ([endRouteTextSize]). */
    val endRouteTwoLines: Boolean = endRouteTwoLineSize >= endRouteOneLineSize

    /** Whether a point is on End route. */
    fun hitEndRoute(px: Int, py: Int): Boolean = endRoute.contains(px, py)

    /** Whether a point is on Routes. */
    fun hitRoutes(px: Int, py: Int): Boolean = routesButton.contains(px, py)

    /** Whether a point is on the voice toggle. */
    fun hitVoiceToggle(px: Int, py: Int): Boolean = voiceToggle.contains(px, py)

    /**
     * The trip panel's top row, above the later maneuvers: the arrival time at the left,
     * the time and distance remaining at the right. A little over half of what End route
     * leaves, because the arrival time is the one number on the panel read most. In a tile
     * too short for the later maneuvers as well it has all of it; a taller one gives them more.
     */
    val tripSummary: Box = run {
        val tile = favoritesTile
        val top = tile.y + margin
        val room = maxOf(0, endRoute.y - margin - top)
        val share = room * 11 / 20
        val h = if (share < measures.tripShortSummary) room else minOf(share, measures.tripSummary * 3 / 2)
        Box(tile.x + margin, top, maxOf(0, tile.width - 2 * margin), h)
    }

    /** What the later maneuvers have, between the summary and End route. */
    private val tripLaterRoom: Int = maxOf(0, endRoute.y - margin - tripSummary.bottom)

    private val tripLaterRows: Int =
        if (tripLaterRoom < measures.tripLater / 2) 0 else maxOf(1, tripLaterRoom / (if (tripAlone) measures.tripLater * 5 / 4 else measures.tripLater))

    /** One across with its words beside it while the panel is expanded, else two. */
    private val tripLaterColumns: Int = if (tripAlone) 1 else RouteFollower.LATER_STEPS

    /** How many later maneuvers the panel has room for: two at half share. */
    val tripLaterCount: Int = minOf(tripLaterRows * tripLaterColumns, RouteFollower.LATER_STEPS_MOST)

    /**
     * Expands the favourites or the trip panel over the media pane and the other tile, and
     * puts it back: the label strip with the margin above it, or the trip's summary, each the
     * tile's whole width. Null with neither shown.
     */
    fun tripExpand(trip: Boolean): Box? {
        val tile = favoritesTile
        return when {
            tile.height <= 0 -> null
            trip -> Box(tile.x, tile.y, tile.width, tripSummary.bottom - tile.y)
            else -> Box(tile.x, tile.y - margin, tile.width, favoritesStrip + margin)
        }
    }

    /**
     * The later maneuvers after the current one, side by side in rows
     * between the summary and End route, in route order from the left.
     */
    fun tripLater(index: Int): Box {
        val width = maxOf(0, (tripSummary.width - (tripLaterColumns - 1) * margin) / tripLaterColumns)
        val h = tripLaterRoom / maxOf(1, tripLaterRows)
        return Box(
            tripSummary.x + index % tripLaterColumns * (width + margin),
            tripSummary.bottom + index / tripLaterColumns * h,
            width,
            h,
        )
    }

    /** Player rows in the idle pane at once: [PLAYER_ROWS], more when it has the whole side, one where it is shorter. */
    val playerRows: Int =
        if (media.height < measures.rowHeight) 1 else maxOf(PLAYER_ROWS, (media.height - margin) / (measures.playerRow + margin))

    /**
     * The idle media pane's one line of help (P7.5), along its bottom: shown
     * only without notification access, and small, because it is no longer the headline.
     */
    val playerHint: Box = run {
        val h = maxOf(10, minOf(media.height, measures.rowHeight) / 10)
        Box(media.x + margin, media.bottom - margin - h, maxOf(0, media.width - 2 * margin), h)
    }

    /**
     * Row [index] of the idle media pane's player list, with room left for [playerHint]
     * when [hint] says it is drawn.
     *
     * [PLAYER_ROWS] of them fill the pane: at the media buttons' height a pane holds one
     * row and a sliver (205 px buttons in a 410 px pane at 1080p), and one player is not a
     * list. Two rows come to 95% of a media button's height without the hint and 84% with
     * it, still bigger than a favourites row, for the same reason as those: it is pressed
     * from the driver's seat. Full width, because the cover art has nothing to show here.
     */
    fun playerRow(index: Int, hint: Boolean): Box {
        val top = media.y + margin
        val bottom = if (hint) playerHint.y else media.bottom - margin
        val h = maxOf(0, (bottom - top - (playerRows - 1) * margin) / playerRows)
        return Box(media.x + margin, top + index * (h + margin), maxOf(0, media.width - 2 * margin), h)
    }

    /**
     * The Resume button drawn at a row's right. The whole row is the target: a row does
     * one thing, and a driver aiming at the app's name should not miss.
     */
    fun resumeButton(row: Box): Box {
        val w = row.width * 3 / 8
        return Box(row.right - w, row.y, w, row.height)
    }

    /** The player row under a point, of [count] listed, or -1. */
    fun hitPlayer(px: Int, py: Int, count: Int, hint: Boolean): Int =
        (0 until minOf(count, playerRows)).firstOrNull { playerRow(it, hint).contains(px, py) } ?: -1

    // --- P9: live traffic (docs/navigation.md) ----------------------------------

    /**
     * "Traffic © HERE" (P9.3, HERE's terms, clause 6.4 a): a line above the ODbL credit, in the
     * same size and on the same kind of plate, ending a margin short of the − bubble.
     *
     * Not beside the ODbL credit on its own line: at 726x480 the two together are wider
     * than the room between the corner stacks. Not above it at the pane's edge either, where
     * the zoom stack is. Here it is clear of both stacks, of the turn card and of the offer,
     * at every display the project renders (DashboardTrafficTest). The width is estimated at
     * [EM_PER_CHARACTER]; the drawing measures the real text and right-aligns it inside.
     */
    val trafficAttribution: Box = run {
        val w = (EM_PER_CHARACTER * attributionTextSize * TRAFFIC_ATTRIBUTION.length).toInt() + 2 * trafficCreditPad
        // A narrow map has no room for it between the corner stacks: there it is under the
        // zoom stack, straight on top of the ODbL credit ([creditsTop]).
        val right = if (mapNarrow) map.right - margin + trafficCreditPad else zoomBubble(ZOOM_ACTIONS.size - 1).x - margin
        val bottom = attributionTop - if (mapNarrow) 0 else maxOf(1, margin / 2)
        Box(right - w, bottom - trafficCreditHeight, w, trafficCreditHeight)
    }

    /**
     * Text size of the trip panel's "+7 min traffic" (P9.4), on the caption line
     * above the arrival time: the caption's own 0.22 of the summary, brought down if need be
     * so "+12 min traffic" fits beside a six-character time remaining. The drawing measures
     * the real text and leaves "arrive ·" in front of it only where that fits too.
     */
    val tripTrafficTextSize: Float = run {
        val h = tripSummary.height
        val room = tripSummary.width - margin - 6 * EM_PER_CHARACTER * 0.3f * h
        minOf(0.22f * h, room / (EM_PER_CHARACTER * TRAFFIC_LABEL_CHARACTERS))
    }

    /**
     * The turn card while an offer is up (P9.6): the whole plate, taller
     * than [turnCard], whose part [offerTurn] keeps the next turn and part [offerPart] holds
     * the offer. Stacked, the turn part *is* [turnCard], so guidance does not move at all;
     * the offer band under it is three quarters of [turnWords]' height, and never less than a
     * map bubble with a margin round it, so Take and Keep are at least a bubble tall.
     * Side by side, the card grows until the offer's two lines and a bubble-tall row of
     * buttons fit in three fifths of its width. A lane row makes any of them its own height
     * taller, and the offer's part no larger.
     */
    val offerCard: Box = run {
        val h = turnWords.height
        val tall = when {
            offerButtonsUnder -> h + bubbleSize + margin
            offerLayout == OfferLayout.STACKED -> h + maxOf(bubbleSize + 2 * margin, h * 3 / 4)
            else -> maxOf(h, margin + h / 2 + bubbleSize + margin)
        }
        Box(turnCard.x, turnCard.y, turnCard.width, tall + laneRowShown)
    }

    /**
     * On a map narrower than half the width, Take and Keep beside the turn would be narrower
     * than they are there, so they go under it and the offer's words across the whole card,
     * whichever way [offerLayout] divides it otherwise.
     */
    private val offerButtonsUnder: Boolean get() = mapNarrow

    /** The height the turn and the offer's words share when they are beside each other, over any lane row. */
    private val offerTop: Int get() = if (offerButtonsUnder) turnWords.height else offerCard.height - laneRowShown

    /** The next turn's part of the divided card, less any lane row: its icon, distance and street. */
    val offerTurnWords: Box =
        if (offerTurnWhole()) turnWords else Box(offerCard.x, offerCard.y, offerCard.width * 2 / 5, offerTop)

    /** The next turn's part of the divided card. */
    val offerTurn: Box = offerTurnWords.copy(height = offerTurnWords.height + laneRowShown)

    private fun offerTurnWhole(): Boolean = offerLayout == OfferLayout.STACKED && !offerButtonsUnder

    /**
     * The maneuver icon in [offerTurn]: [turnIcon] stacked; side by side, a square across
     * the part's top, three fifths of the card tall at most, with the distance under it.
     */
    val offerTurnIcon: Box = if (offerTurnWhole()) {
        turnIcon
    } else {
        val inset = maxOf(1, margin / 2)
        val side = maxOf(0, minOf(offerTurn.width - 2 * inset, offerTurnWords.height * 3 / 5))
        Box(offerTurn.x + (offerTurn.width - side) / 2, offerTurn.y + inset, side, side)
    }

    /**
     * Whether the divided card still has room for the street (the street name is
     * dropped if there is no room). Stacked it keeps its whole line; side by side the turn
     * part is two fifths of a card whose width the icon already takes most of.
     */
    val offerTurnStreet: Boolean = offerTurnWhole()

    /** The offer's part of the divided card. */
    val offerPart: Box = if (offerTurnWhole()) {
        Box(offerCard.x, turnCard.bottom, offerCard.width, offerCard.bottom - turnCard.bottom)
    } else {
        Box(offerTurn.right, offerCard.y, offerCard.right - offerTurn.right, offerTop)
    }

    /**
     * Take (index 0) and Keep (1), in [OFFER_ACTIONS] order, left to right at the offer's
     * right (stacked) or across its bottom (side by side), or across the whole card's bottom
     * on a narrow map. Each at least a map bubble tall and half as wide again, the size a
     * head-unit target has had since P5.5, and a margin apart, so a square target cannot
     * reach its neighbour.
     */
    fun offerButton(index: Int): Box {
        val part = offerPart
        if (offerTurnWhole()) {
            val h = maxOf(0, part.height - 2 * margin)
            val w = maxOf(bubbleSize * 3 / 2, part.width / 5)
            val fromRight = OFFER_ACTIONS.size - 1 - index
            return Box(part.right - margin - w - fromRight * (w + margin), part.y + margin, w, h)
        }
        val row = if (offerButtonsUnder) offerCard else part
        val w = maxOf(0, (row.width - 3 * margin) / 2)
        return Box(row.x + margin + index * (w + margin), row.bottom - margin - bubbleSize, w, bubbleSize)
    }

    /** Where "Faster: −7 min" and the reason go: the offer's part, less its buttons. */
    val offerText: Box = run {
        val part = offerPart
        val inset = maxOf(1, margin / 2)
        if (offerTurnWhole()) {
            Box(part.x + margin, part.y + inset, maxOf(0, offerButton(0).x - margin - part.x - margin), maxOf(0, part.height - 2 * inset))
        } else {
            Box(part.x + margin, part.y + inset, maxOf(0, part.width - 2 * margin), maxOf(0, offerButton(0).y - inset - part.y - inset))
        }
    }

    /**
     * Whether a row of [count] lanes fits the turn card, or the turn's part of the divided
     * card while an [offer] is up, with no lane narrower than [LANE_MIN_WIDTH_PERCENT] of the
     * row's height. More lanes than that get no row at all, never arrows too small to read.
     */
    fun laneRowFits(count: Int, offer: Boolean): Boolean =
        count > 0 && laneRowWidth(offer) / count >= laneRowHeight * LANE_MIN_WIDTH_PERCENT / 100

    private fun laneRowWidth(offer: Boolean): Int = (if (offer) offerTurn else turnCard).width - 2 * margin

    /**
     * Lane [index] of [count], from the left, in the lane row: an equal share of the row, and
     * no wider than it is half again as high, the lanes together in the row's middle.
     */
    fun laneCell(index: Int, count: Int, offer: Boolean): Box {
        val card = if (offer) offerTurn else turnCard
        val width = minOf(laneRowWidth(offer) / count, laneRowHeight * 3 / 2)
        val inset = maxOf(1, margin / 2)
        return Box(card.centerX - width * count / 2 + index * width, card.bottom - laneRowHeight, width, laneRowHeight - inset)
    }

    /** The offer's action at a point, "take" or "keep", or null. */
    fun hitOfferButton(px: Int, py: Int): String? =
        OFFER_ACTIONS.indices.firstOrNull { offerButton(it).contains(px, py) }?.let { OFFER_ACTIONS[it] }

    /**
     * Where the map frames both routes while an offer is up: the pane under the
     * divided card, inset by a margin, so neither route is hidden behind the card.
     */
    val offerView: Box = run {
        val top = offerCard.bottom + margin
        Box(map.x + margin, top, maxOf(0, map.width - 2 * margin), maxOf(0, map.bottom - margin - top))
    }

    /**
     * Where the map frames the route and its alternatives while Routes is open: the pane
     * under the turn card, inset by a margin, as [offerView] is under the divided card.
     */
    val routesView: Box = run {
        val top = turnCard.bottom + margin
        Box(map.x + margin, top, maxOf(0, map.width - 2 * margin), maxOf(0, map.bottom - margin - top))
    }

    // --- P11.5: POI buttons, markers and the card (docs/navigation.md) --------------

    /**
     * Where the Gas, Food and Shop column's top edge goes: a margin into the map pane, or a
     * margin under the turn card or the divided card while one is drawn. The column runs
     * down the pane's left edge (James, 3 October 2026: "move the bubbles to the left side
     * and make it the icons instead of words"), above the recentre and compass bubbles in
     * the bottom-left corner; the cards own the top during a route, so it starts under them.
     */
    fun poiButtonsTop(turnCard: Boolean, offer: Boolean): Int = when {
        offer -> offerCard.bottom + margin
        turnCard -> this.turnCard.bottom + margin
        else -> map.y + margin
    }

    /**
     * Button [index] of [PoiRules.ORDER] with the column's top at [top]: a round map bubble
     * holding the kind's marker icon, a margin in from the pane's left edge and a margin
     * apart, in the left bubbles' own column so the left edge reads as one stack. Where they do
     * not fit there they are a row, and under the tallest card, an offer with a lane row, that
     * would reach into the bottom-left stack: they go beside it, as a row where the map is wide
     * enough for one between its stacks, else two abreast and the third under the first.
     */
    fun poiButton(index: Int, top: Int): Box {
        val step = bubbleSize + margin
        val left = map.x + margin
        return when {
            poiColumnFits(top) -> Box(left, top + index * step, bubbleSize, bubbleSize)
            top + bubbleSize <= leftStackTop() -> Box(left + index * step, top, bubbleSize, bubbleSize)
            mapNarrow -> Box(left + (1 + index % 2) * step, top + index / 2 * step, bubbleSize, bubbleSize)
            else -> Box(left + (1 + index) * step, top, bubbleSize, bubbleSize)
        }
    }

    /**
     * Everything that has a fixed place over the map under the cards, with the POI buttons at
     * [poiTop]: the buttons and bubbles, whether or not a setting shows them all, and both credits.
     */
    fun mapControls(poiTop: Int): List<Box> =
        PoiRules.ORDER.indices.map { poiButton(it, poiTop) } +
            MAP_ACTIONS.indices.map(::mapBubble) +
            ZOOM_ACTIONS.indices.map(::zoomBubble) +
            listOf(voiceBubble, homeAssistantBubble, mapExpand, trafficAttribution, Box(map.x, attributionTop, map.width, map.bottom - attributionTop))

    /**
     * Whether the column fits between [top] and the voice assistant's mic bubble, at the top
     * of the bottom-left stack, with a margin to spare. Under a card at 800x480 and 1080p it
     * does not, and the three sit side by side from the left edge instead, still under the card.
     */
    private fun poiColumnFits(top: Int): Boolean {
        val n = PoiRules.ORDER.size
        val bottom = top + n * bubbleSize + (n - 1) * margin
        return bottom + margin <= leftStackTop()
    }

    /** [voiceBubble]'s top, computed here so the order the layout's vals are built in never matters. */
    private fun leftStackTop(): Int = mapBubble(MAP_ACTIONS.size).y

    /** The button at a point with the column at [top], or null. Square targets, a margin apart. */
    fun hitPoiButton(px: Int, py: Int, top: Int): PoiKind? =
        PoiRules.ORDER.indices.firstOrNull { poiButton(it, top).contains(px, py) }?.let { PoiRules.ORDER[it] }

    /** The box round all of them with their top at [top], for the press guard, the report and the lab's pixel check. */
    fun poiButtonRow(top: Int): Box {
        val buttons = PoiRules.ORDER.indices.map { poiButton(it, top) }
        val x = buttons.minOf { it.x }
        val y = buttons.minOf { it.y }
        return Box(x, y, buttons.maxOf { it.right } - x, buttons.maxOf { it.bottom } - y)
    }

    /** A marker's drawn diameter: two thirds of a map bubble, so many fit without hiding the roads. */
    val poiMarkerSize: Int = maxOf(16, bubbleSize * 2 / 3)

    /**
     * How far from a marker's centre a press still lands on it: half a bubble, larger than
     * the drawing for the reason the bubbles' targets are square (a finger at arm's length).
     */
    val poiHitRadius: Int = maxOf(poiMarkerSize / 2, bubbleSize / 2)

    /**
     * The card's two buttons (index 0 the primary, Go or Add stop; 1 Close) across the flex
     * tile's bottom, each half the tile and a map bubble tall, or a quarter of the tile if
     * that is less.
     */
    fun poiCardButton(index: Int): Box {
        val tile = flexTile
        val h = minOf(bubbleSize, tile.height / 4)
        val w = maxOf(0, (tile.width - 3 * margin) / 2)
        return Box(tile.x + margin + index * (w + margin), tile.bottom - margin - h, w, h)
    }

    /** The card's places, between the label strip and the buttons. */
    val poiCardList: Box = run {
        val tile = flexTile
        val top = tile.y + tileTitleHeight(tile)
        Box(tile.x + margin, top, maxOf(0, tile.width - 2 * margin), maxOf(0, poiCardButton(0).y - margin - top))
    }

    /** Row [index] of [count] places on the card: the list shared equally. */
    fun poiCardRow(index: Int, count: Int): Box {
        val h = poiCardList.height / maxOf(1, count)
        return Box(poiCardList.x, poiCardList.y + index * h, poiCardList.width, h)
    }

    /**
     * How many of [count] places the card shows: as many as have both their lines at the
     * smallest text size with a line's height of air between one place and the next, so two
     * at 480 lines. The first places are the ones kept.
     */
    fun poiPlacesShown(count: Int): Int {
        val room = ((poiCardList.height / text.least + 1) / POI_LINES_A_PLACE).toInt()
        return minOf(count, maxOf(1, room))
    }

    /** The card button at a point, [POI_CARD_ACTIONS], or null. */
    fun hitPoiCardButton(px: Int, py: Int): String? =
        POI_CARD_ACTIONS.indices.firstOrNull { poiCardButton(it).contains(px, py) }?.let { POI_CARD_ACTIONS[it] }

    /** The place row at a point of [count], or -1. */
    fun hitPoiCardRow(px: Int, py: Int, count: Int): Int =
        (0 until count).firstOrNull { poiCardRow(it, count).contains(px, py) } ?: -1

    /**
     * Text size for the empty favourites tile's two lines (P7.5), sized so the
     * longer one fits the list's width rather than being cut off, as "none saved — add
     * places o…" was at 800x480. [EM_PER_CHARACTER] is a generous estimate of a character's
     * width; the drawing measures the real text and shrinks further if it has to.
     */
    val emptyFavoritesTextSize: Float = run {
        val room = if (favoritesList.width > 0) favoritesList.width else (measures.halfWidth - margin) / 2 - 2 * margin
        minOf(measures.rowHeight / 11f, room / (EM_PER_CHARACTER * EMPTY_FAVORITES_CHARACTERS))
    }

    /** The same rectangle with its panes as [next] has them. */
    fun arranged(next: Arrangement): DashboardLayout =
        if (next == arrangement) this else rebuilt(arrangement = next)

    /** The same panes, with the map on the left or on the right. */
    fun withMapSide(left: Boolean): DashboardLayout =
        if (left == mapOnLeft) this else rebuilt(mapOnLeft = left)

    /** The same panes, with the turn card's lane row [shown] or not. */
    fun withLaneRow(shown: Boolean): DashboardLayout =
        if (shown == laneRow) this else rebuilt(laneRow = shown)

    /** The same panes, with no text smaller than [floor]. */
    fun withTextFloor(floor: TextFloor): DashboardLayout =
        if (floor == textFloor) this else rebuilt(textFloor = floor)

    private fun rebuilt(
        mapOnLeft: Boolean = this.mapOnLeft,
        arrangement: Arrangement = this.arrangement,
        laneRow: Boolean = this.laneRow,
        textFloor: TextFloor = this.textFloor,
    ) = DashboardLayout(x, y, width, height, mapOnLeft, offerLayout, arrangement, laneRow, textFloor)

    override fun toString(): String =
        "content=$x,$y+${width}x$height header=$header margin=$margin map_on_left=$mapOnLeft " +
            "map=${map.x},${map.y}+${map.width}x${map.height} bubble=$bubbleSize " +
            "media=${media.x}:${media.y}+${media.width}x${media.height} " +
            "art=${albumArt.width}x${albumArt.height} " +
            "tiles=" + tiles.joinToString(",") { "${it.x}:${it.y}+${it.width}x${it.height}" } +
            " offer=${offerLayout.key} share=${arrangement.share.key} media_form=${arrangement.media.key}" +
            " tile_views=" + arrangement.tiles.joinToString(",") { it?.key ?: "-" } +
            " expanded=${arrangement.expanded?.key ?: "-"}"

    companion object {
        /** The configurable tiles under the media pane; media is not one of them. */
        const val TILES = 2

        /** Left to right, matching the drawn order. */
        val MEDIA_ACTIONS = listOf("previous", "play-pause", "next")

        /** The floating map controls, bottom upwards, matching the drawn order. */
        val MAP_ACTIONS = listOf("recentre", "compass")

        /** The bottom-right stack, top downwards: + above −. */
        val ZOOM_ACTIONS = listOf("zoom-in", "zoom-out")

        /** The header's touch targets, left to right: the notification pause, day/night. */
        val HEADER_ACTIONS = listOf("pause", "day-night")

        /** The tile that lists the saved places, [Favorite]s, unless the settings say otherwise. */
        const val FAVORITES_TILE = 0

        /** The call pop-up's own button, back to the normal view with the call as a card. */
        const val MINIMISE = "minimise"

        /** Rows the favorites list shows at once at half share; more than that scrolls. */
        const val FAVORITE_ROWS = 3

        /**
         * The second tile: notifications and, unless [Arrangement.cardIndex] says otherwise,
         * the cards that take a tile over.
         */
        const val FLEX_TILE = 1

        /** Notification rows the flex tile shows at once; see [notificationRowHeight]. */
        const val NOTIFICATION_ROWS = 2

        /** Player rows in the idle media pane (P7.5); see [playerRow]. */
        const val PLAYER_ROWS = 2

        /**
         * The room the empty favourites tile's longer line is sized for, in characters: that of
         * "Add them on the phone". The drawing shrinks a line that needs more.
         */
        const val EMPTY_FAVORITES_CHARACTERS = 21

        /** A generous width of one character, in ems, for sizing text that must not be cut. */
        const val EM_PER_CHARACTER = 0.62f

        /** The divided card's targets, left to right (P9.6). */
        val OFFER_ACTIONS = listOf("take", "keep")

        /** P11.5: the POI card's buttons, left to right: Go (or Add stop), then Close. */
        val POI_CARD_ACTIONS = listOf("primary", "close")

        /** The voice panel's buttons, left to right: the primary (Send, Go, Done), then Cancel. */
        val VOICE_PANEL_ACTIONS = listOf("primary", "cancel")

        /** The most rows the voice panel's pick list shows. */
        const val VOICE_PANEL_ROWS = 5

        /** The fewest slots the pick list's body is divided into, however few rows it has. */
        const val VOICE_PANEL_MIN_SLOTS = 3

        /** A place on the POI card is its name, its detail and the air under them. */
        private const val POI_LINES_A_PLACE = 3

        /** The longest traffic credit (P9.3), which its box is sized for; [TrafficDisplay.LONGEST_ATTRIBUTION]. */
        const val TRAFFIC_ATTRIBUTION = TrafficDisplay.LONGEST_ATTRIBUTION

        /** "+12 min traffic": the longest delay label [tripTrafficTextSize] is sized for. */
        const val TRAFFIC_LABEL_CHARACTERS = 15

        /**
         * Which way the card divides in layouts made from now on (P9.6). It was left
         * to the lab's renders; side by side is the default because it fits the truck's
         * panes better. At 726x480 it takes 99 px of the 413 px pane where stacked takes 143,
         * leaving 293 px of map under the card for the two routes against 249, and its Take
         * and Keep are 91x44 against 67x47. It is also the earlier design's own description, "the
         * next turn keeps the left part". What it costs is the street name and a smaller icon (59
         * px against 76); stacked keeps the turn exactly as it is. Setting this before
         * projection starts renders stacked instead, for the lab to show James both.
         */
        @JvmStatic
        @Volatile
        var defaultOfferLayout: OfferLayout = OfferLayout.SIDE_BY_SIDE

        /** The narrowest a lane is drawn, as a share of the lane row's height, chosen from renders (docs/dashboard.md). */
        const val LANE_MIN_WIDTH_PERCENT = 60
    }
}

/**
 * What the phone itself knows, none of which comes from the head unit.
 *
 * `@JvmOverloads` so the Java host tests that build one positionally keep compiling as
 * fields with defaults are added (P7.3 added two).
 */
data class PhoneSnapshot @JvmOverloads constructor(
    /** 0..100, or -1 when unread. */
    val batteryPercent: Int = -1,
    val charging: Boolean = false,
    /** 0..4 bars, or -1 when unread. */
    val signalBars: Int = -1,
    /** `lte`, `nr`, `wifi`, `none`, or `-`. */
    val network: String = "-",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val bearingDegrees: Double? = null,
    val speedMetresPerSecond: Double? = null,
    val accuracyMetres: Float? = null,
    /** Whether location was asked for at all; false means the permission is not held. */
    val locationEnabled: Boolean = false,
    /**
     * P7.3: one level per additional SIM, up to [SimSignal.MAX_SECONDARY],
     * each 0..4 or -1 for a hollow row (inactive, out of service, unread). Empty on a
     * single-SIM phone or without `READ_PHONE_STATE`. [signalBars] stays the primary's.
     */
    val secondarySignalBars: List<Int> = emptyList(),
    /**
     * The primary SIM's network type for beside its bars: `5G`, `LTE`, `H+`, `H`, `3G`,
     * `E`, `2G`, or `-` (SimSignal.networkLabel). [network] still says whether the phone
     * is on wifi, which the header shows instead when it is.
     */
    val cellNetworkType: String = "-",
) {
    /** Whether [other] holds this one's location fix, whatever else changed. */
    fun sameFix(other: PhoneSnapshot): Boolean =
        latitude == other.latitude && longitude == other.longitude && bearingDegrees == other.bearingDegrees &&
            speedMetresPerSecond == other.speedMetresPerSecond && accuracyMetres == other.accuracyMetres
}

/**
 * How the header spells a speed: what to multiply the metres per second every source
 * reports by, and the patterns the result goes into. [label] is what the settings store and
 * the report names, so it is not the dashboard's wording.
 *
 * A setting rather than a constant because the unit belongs to the driver, not to the
 * vehicle or the head unit — nothing on the wire says which one is read — and because an
 * unlabelled or mislabelled number on a dashboard is read as authoritative. [MPH] is
 * first because it is the default the settings screen opens on.
 */
enum class SpeedUnit(
    val label: String,
    val perMetrePerSecond: Double,
    /** How the dashboard writes a speed, and a short and a long distance, in this unit. */
    val speedPattern: DashboardWord,
    val shortPattern: DashboardWord,
    val longPattern: DashboardWord,
    private val metresPerShort: Double,
    private val metresPerLong: Double,
) {
    MPH("mph", 2.2369362920544, DashboardWord.SPEED_MPH, DashboardWord.DISTANCE_FEET, DashboardWord.DISTANCE_MILES, 0.3048, 1609.344),
    KMH("km/h", 3.6, DashboardWord.SPEED_KMH, DashboardWord.DISTANCE_METRES, DashboardWord.DISTANCE_KILOMETRES, 1.0, 1000.0),
    ;

    /**
     * The header's speed text, rounded to whole units.
     *
     * A null speed still draws its unit: an em dash beside "mph" says the source has
     * not reported one, where a bare dash would look like a drawing that failed.
     */
    fun format(metresPerSecond: Double?, words: DashboardWords): String =
        words.format(speedPattern, metresPerSecond?.let(::whole) ?: words[DashboardWord.NO_FIGURE])

    /** A speed as the whole number [format] draws, which is what the speed limit is compared with. */
    fun whole(metresPerSecond: Double): Long = Math.round(metresPerSecond * perMetrePerSecond)

    /**
     * A distance in the system this speed unit belongs to: feet then miles beside mph,
     * metres then kilometres beside km/h. Short distances go in steps of 50 and long ones
     * in tenths, and whole units from ten up, so the text changes about as often as a
     * driver can read it rather than on every fix.
     */
    fun distance(metres: Double, words: DashboardWords): String {
        val m = if (metres.isFinite()) metres.coerceAtLeast(0.0) else 0.0
        val small = m / metresPerShort
        val large = m / metresPerLong
        return when {
            small < 1000.0 -> words.format(shortPattern, Math.round(small / 50.0) * 50)
            large < 10.0 -> words.format(longPattern, String.format(java.util.Locale.ROOT, "%.1f", large))
            else -> words.format(longPattern, Math.round(large))
        }
    }

    companion object {
        /** The choices in the order the settings screen offers them; the first is the default. */
        val LABELS: List<String> = entries.map { it.label }
    }
}

/** Which source the map is following. */
enum class PositionSource(val label: String) {
    VEHICLE("vehicle"),
    PHONE("phone"),
    NONE("none"),
}

/**
 * The turn card's content (P7.4), already in words, so the chrome repaints only
 * when what is drawn changes. [maneuver] and [exit] are the values the cluster is sent.
 */
data class TurnCard(
    val maneuver: Int,
    val exit: Int,
    /** "0.3 mi", or null while re-routing or arrived. */
    val distance: String?,
    /** The street turned onto; else the instruction; or `Rerouting…` / `You have arrived`. */
    val line: String,
    /** The lanes in the card's lane row, or null when it has none. */
    val lanes: List<Lane>? = null,
    /** A new route is being looked for ([TurnState.REROUTING]): [line] is drawn in the warning colour. */
    val rerouting: Boolean = false,
)

/**
 * How far into the track the media pane is, in whole seconds, so the chrome repaints
 * once a second while playing and not on every frame.
 */
data class MediaProgress(val elapsedSeconds: Int, val durationSeconds: Int) {
    /** 0 to 1 along the bar. */
    val fraction: Float
        get() = if (durationSeconds <= 0) 0f else (elapsedSeconds.toFloat() / durationSeconds).coerceIn(0f, 1f)

    val elapsed: String get() = clock(elapsedSeconds)
    val duration: String get() = clock(durationSeconds)

    companion object {
        /**
         * The progress to draw [nowMillis], or null when there is nothing honest to show:
         * no position, or no duration (a live stream or radio, where the session's
         * position counts up forever and a bar would be meaningless).
         *
         * [positionMs] is what the session said at [atMillis]. While [playing] it is
         * carried forward from there, because the phone reports about once a second and a
         * clock that jumps is worse than one that ticks.
         */
        @JvmStatic
        fun at(positionMs: Long, durationMs: Long, atMillis: Long, playing: Boolean, nowMillis: Long): MediaProgress? {
            if (positionMs < 0 || durationMs <= 0) return null
            val since = if (playing) (nowMillis - atMillis).coerceAtLeast(0L) else 0L
            val position = (positionMs + since).coerceIn(0L, durationMs)
            return MediaProgress((position / 1000L).toInt(), (durationMs / 1000L).toInt())
        }

        /** "3:07", or "1:02:07" past the hour. */
        @JvmStatic
        fun clock(seconds: Int): String {
            val s = seconds.coerceAtLeast(0)
            val h = s / 3600
            val m = (s % 3600) / 60
            val r = s % 60
            return if (h > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, r)
            else String.format(java.util.Locale.ROOT, "%d:%02d", m, r)
        }
    }
}

/** One maneuver on the trip panel: the cluster's values and the distance to it, in words. */
data class TripStep @JvmOverloads constructor(
    val maneuver: Int,
    val exit: Int,
    val distance: String,
    /** "Turn left", drawn where the expanded panel has room for words. */
    val instruction: String = "",
)

/**
 * The trip panel (P7.4), in the favourites tile's place for as long as a route
 * exists. Every figure is null when there is nothing honest to show (re-routing, or a
 * route with no fix on it yet); End route is drawn whatever they are.
 */
data class TripPanel(
    /** The clock time of arrival, "18:40" or "6:40 PM", or null. */
    val arrival: String?,
    /** Time remaining, "12 min", or null. */
    val remaining: String?,
    /** Distance remaining, "4.3 mi", or null. */
    val distance: String?,
    val later: List<TripStep>,
    val arrived: Boolean,
    val rerouting: Boolean,
    /** A destination with no route yet ([TurnState.searching]): no figures, End route still shown. */
    val searching: Boolean = false,
    /** Of [searching], the one no map covers ([TurnState.NO_MAP]): nothing is being looked for. */
    val noMap: Boolean = false,
    /** Of [searching], the one only a track reaches, with Allow tracks off ([TurnState.TRACK_ONLY]): nothing is being looked for. */
    val trackOnly: Boolean = false,
    /** A finger is on End route. */
    val endPressed: Boolean,
    /** Voice guidance is on (P8.2): the speaker glyph lit, else slashed. */
    val voiceOn: Boolean = true,
    /** Speech cannot happen now (no engine, no A2DP output): the glyph's warning mark. */
    val voiceWarning: Boolean = false,
    /** A finger is on the voice toggle. */
    val voicePressed: Boolean = false,
    /**
     * "+7 min traffic" (P9.4): the traffic delay already added into [remaining]
     * and [arrival], labelled; null when it rounds to under a minute or there is no figure.
     */
    val traffic: String? = null,
    /** Routes is open: its fork drawn lit, and the map framed on the route and its alternatives. */
    val routesOpen: Boolean = false,
    /** A finger is on Routes. */
    val routesPressed: Boolean = false,
    /** While Routes is open, what it found, in place of the later maneuvers; null while it is closed. */
    val routesStatus: String? = null,
    /** Routes found others: [routesStatus] asks for a pick, and is drawn in the accent. */
    val routesToPick: Boolean = false,
)

/**
 * The display choices a dashboard starts a session with (P7.2, P7.3, P7.6), read from
 * [AppSettings] when projection starts. Those a [DisplayChange] carries, changed on the phone
 * later, reach the running dashboard through [Dashboard.displayChanged]; [weather],
 * [alertLevel] and [homeAssistant] have calls of their own; the rest wait for the next session.
 *
 * Here rather than in [AttemptSettings] because two of them change on the dashboard
 * itself mid-session (☀/☾ and Ⓟ), and because a lab run builds its attempt from extras
 * and must not read the saved settings for it, while what the dashboard looks like is the
 * driver's in either case.
 */
data class DashboardChoices @JvmOverloads constructor(
    val markerColour: MarkerColour = MarkerColour.DEFAULT,
    val dayNight: DayNightMode = DayNightMode.DEFAULT,
    /** The header's second line of debug text. */
    val diagnostics: Boolean = false,
    /** Ⓟ as last left. */
    val notificationsPaused: Boolean = false,
    /**
     * The palette the last session ended in, or null when none has been recorded. What
     * Automatic draws until the head unit says anything (see [Dashboard.resolveNight]).
     */
    val rememberedNight: Boolean? = null,
    /** The trip panel's voice toggle as last left (P8.2); saved, so a muted route stays muted. */
    val voiceGuidance: Boolean = true,
    /** P10: Show weather: the header's weather item, its tapped view and alerts in the tile. */
    val weather: Boolean = false,
    /** P10: Alerts shown from: the lowest severity that takes the flex tile. */
    val alertLevel: AlertLevel = AlertLevel.DEFAULT,
    /** 12- or 24-hour: the header clock, the arrival time and the weather's times. */
    val clockFormat: ClockFormat = ClockFormat.DEFAULT,
    /** The Home Assistant button, shown while it is set up and on. */
    val homeAssistant: Boolean = false,
    /**
     * The follow view's zoom by speed (docs/dashboard.md, "Adaptive zoom"). Off here, on
     * in [SavedSettings]: a dashboard built without the saved settings keeps the fixed zoom
     * every test and lab run was written against.
     */
    val adaptiveZoom: AdaptiveZoomSettings = AdaptiveZoomSettings.OFF,
    /** The voice assistant's mic bubble, shown while Voice input is on. */
    val voiceInput: Boolean = false,
    /** The speed limit badge, and when the header's speed is tinted for being over it. */
    val speedLimit: SpeedLimitSettings = SpeedLimitSettings(),
    /**
     * What the tiles hold, the map's share and what the panes do by themselves. Still here
     * and moving in [SavedSettings], as [adaptiveZoom] is.
     */
    val panes: PaneSettings = PaneSettings.STILL,
    /**
     * How long a target that has just appeared or moved takes no press ([PressGuard]):
     * [PaneRules.PRESS_GUARD_MS] in the car. None here, with [panes] still, because the tests
     * written before it press what they have just put up, at one frozen instant.
     */
    val pressGuardMillis: Long = 0,
    /** Show lane guidance: the turn card's lane row near a maneuver that has lanes. */
    val laneGuidance: Boolean = true,
    /** The smallest text the dashboard draws. */
    val textFloor: TextFloor = TextFloor.DEFAULT,
)

/**
 * Where the dashboard hands a choice made on it, so it can outlive the session. Each is
 * called under the dashboard's lock, on the thread that delivered the touch or the head
 * unit's event, as the compass's orientation is: none may block.
 */
class DashboardSaves @JvmOverloads constructor(
    /** ☀/☾ moved to a new mode. */
    val dayNight: (DayNightMode) -> Unit = {},
    /** Ⓟ was pressed; the new value. */
    val notificationsPaused: (Boolean) -> Unit = {},
    /** The palette in use changed, for [DashboardChoices.rememberedNight] next session. */
    val resolvedNight: (Boolean) -> Unit = {},
)

/**
 * State of the projected dashboard. Pure JVM and thread safe: head-unit input and phone
 * updates arrive on other threads, and the renderer thread draws [Snapshot]s.
 */
class Dashboard @JvmOverloads constructor(
    layout: DashboardLayout,
    val token: String,
    private val zone: ZoneId,
    /** Every fixed word it draws or hands to the drawing. */
    private val words: DashboardWords,
    /** The unit speeds and distances start in; the operator's choice for this attempt. */
    speedUnit: SpeedUnit = SpeedUnit.MPH,
    /** Which way is up in the map pane when the session starts; the driver's last choice. */
    mapOrientation: MapOrientation = MapOrientation.NORTH_UP,
    /**
     * Told each time the compass bubble changes the orientation, so the choice can
     * outlive the session. Called under this object's lock: it must not block.
     */
    private val onMapOrientation: (MapOrientation) -> Unit = {},
    /** Marker colour, day/night, diagnostics and the pause, as the session starts. */
    choices: DashboardChoices = DashboardChoices(),
    /** Where ☀/☾, Ⓟ and the palette in use are handed for keeping. */
    private val saves: DashboardSaves = DashboardSaves(),
) {

    private val panes = choices.panes
    private var speedUnit = speedUnit

    /** The side the driver wants the map on and whether they want lanes: in force from the next [settle]. */
    private var mapOnLeft = layout.mapOnLeft
    private var laneGuidanceWanted = choices.laneGuidance

    /** The smallest text size the driver wants; in force from the next [settle] as well. */
    private var textFloor = choices.textFloor

    /** [laneGuidanceWanted] as last settled, so a row on show keeps its lanes while a finger holds it. */
    private var laneGuidance = laneGuidanceWanted

    /**
     * Where everything is now. Changes only between frames and never under a finger
     * ([settle]); a frame's own copy is [Snapshot.layout], which is what it is drawn with.
     */
    @Volatile
    var layout: DashboardLayout = layout.withTextFloor(choices.textFloor).arranged(PaneRules.arrange(PaneState(panes)))
        private set

    /** The head unit moved the content rectangle: the same panes in the new one, on the same sides, at once. */
    @Synchronized
    fun relayout(x: Int, y: Int, width: Int, height: Int) {
        adopt(
            DashboardLayout(x, y, width, height, layout.mapOnLeft, textFloor = layout.textFloor)
                .arranged(layout.arrangement).withLaneRow(layout.laneRow),
        )
    }

    /**
     * Display settings changed on the phone, in force from the next frame. What moves the
     * layout, the map's side, the lane row and the text size (which can change how many
     * places a card shows), waits for [settle], so never under a finger.
     * Day/night is as ☀/☾ would leave it, but neither saved again nor counted as a press.
     */
    @Synchronized
    fun displayChanged(change: DisplayChange) {
        change.speedUnit?.let { speedUnit = it }
        change.clockFormat?.let { clockFormat = it }
        change.mapOnLeft?.let { mapOnLeft = it }
        change.markerColour?.let { markerColour = it }
        change.adaptiveZoom?.let(adaptiveZoom::change)
        change.speedLimit?.let { speedLimitSettings = it }
        change.laneGuidance?.let { laneGuidanceWanted = it }
        change.textFloor?.let { textFloor = it }
        change.dayNight?.let {
            dayNight = it
            noteResolved()
        }
    }

    /** Immutable values for one drawn frame. */
    data class Snapshot(
        val frame: Long,
        /** The wording the drawing takes its own fixed words from: the dashboard's one table. */
        val words: DashboardWords,
        val clock: String,
        val vehicle: VehicleReading,
        val phone: PhoneSnapshot,
        val source: PositionSource,
        /** Degrees, from whichever source won, or null. */
        val bearing: Double?,
        /** Metres per second, from whichever source won, or null. */
        val speed: Double?,
        /**
         * The unit [speed] is drawn in. Carried per frame rather than read from a setting
         * at drawing time so the chrome comparison sees a unit change as a change.
         */
        val speedUnit: SpeedUnit,
        val nowPlaying: String?,
        /** Title alone, for the pane that has room for two lines. */
        val title: String?,
        val artist: String?,
        /**
         * Identity of the cover art the renderer holds, or null when there is none.
         *
         * The bitmap itself stays out of this type: [Dashboard] is pure JVM so the host
         * tests can check it without Android. What the snapshot needs is only enough to
         * notice the art *changed*, because that is what tells the renderer to repaint
         * the chrome.
         */
        val artKey: String?,
        val playing: Boolean,
        /** The bar under the artist, or null with no track length to measure against. */
        val mediaProgress: MediaProgress? = null,
        /** The last media button and how many there have been, drawn where a track names no artist. */
        val transport: String?,
        val restriction: String,
        val pressedTile: Int,
        val pressedMedia: String?,
        val pressedMapBubble: String?,
        val mapStatus: String,
        /** Which way is up in the map pane, and whether it is still on the vehicle. */
        val mapOrientation: MapOrientation,
        val mapFollowing: Boolean,
        /**
         * Degrees clockwise from north at the top of the pane, to the degree.
         *
         * Rounded because the chrome is only repainted when this snapshot differs from
         * the last one drawn, and a rotation carried to the float would repaint the
         * whole 1920x1080 bitmap on every hundredth of a degree of sensor noise.
         */
        val mapRotation: Int,
        /** Frame pixel the position source is drawn at, or null when it is off the pane. */
        val mapMarker: Pair<Int, Int>?,
        /** The live alternatives' bubbles in the pane this frame, drawn under the vehicle marker. */
        val alternativeBubbles: List<AlternativeBubble> = emptyList(),
        /**
         * Degrees clockwise from the top of the pane that the vehicle marker points, or
         * null to draw it as a dot: stopped, crawling, or with no bearing to point along.
         * Whole degrees for the same repaint reason as [mapRotation].
         */
        val mapArrow: Int?,
        val tileTaps: List<Int>,
        /** The saved places the favorites tile lists, in order. */
        val favorites: List<Favorite>,
        /** How far up the favorites list is scrolled, in pixels; zero while it all fits. */
        val favoritesScroll: Int,
        /** The favorite a finger is resting on, or -1. */
        val pressedFavorite: Int,
        /** Whether the first of [favorites] is the recent destination, drawn with a history icon. */
        val recentFavorite: Boolean = false,
        /**
         * The turn card over the map pane (P7.4), or null with nothing to show on it.
         * Already in words, like [mapRotation] is rounded, so it repaints the chrome only
         * when what it says changes.
         */
        val turnCard: TurnCard? = null,
        /** The trip panel, drawn in the favourites tile's place, or null with no route. */
        val trip: TripPanel? = null,
        /**
         * Whether to draw the night palette (P7.6): [DayNightMode.resolve] of the head
         * unit's `is_night`, as [resolveNight] settles it. The same value themes the map,
         * so chrome and map never disagree. [restriction] still carries the head unit's
         * own word, for the diagnostics line.
         */
        val night: Boolean = true,
        /** The ☀/☾ icon's mode; in Automatic it draws a small "A". */
        val dayNight: DayNightMode = DayNightMode.DEFAULT,
        /** The vehicle dot and arrow (P7.2). */
        val markerColour: MarkerColour = MarkerColour.DEFAULT,
        /** Whether the header draws its debug line. */
        val diagnostics: Boolean = false,
        /** Ⓟ: bold and in the accent colour while paused. */
        val notificationsPaused: Boolean = false,
        /** The header icon a finger is resting on, or null. */
        val pressedHeaderIcon: String? = null,
        /** The zoom bubble a finger is resting on, or null. */
        val pressedZoom: String? = null,
        /**
         * Whether a bearing or speed on show rests on a divisor no drive has confirmed
         * ([ScaleRule.confirmed]); the diagnostics line says "scale inferred".
         */
        val scaleInferred: Boolean = false,
        /** The player apps for the idle media pane (P7.5), most recent first. */
        val players: List<Player> = emptyList(),
        /**
         * Nothing is playing or paused with a session (P7.5): the media pane lists
         * [players] with Resume instead of the now-playing text and transport buttons.
         */
        val mediaIdle: Boolean = false,
        /** Notification access is held; without it the idle pane says, once and small, that more could be listed. */
        val mediaAccess: Boolean = true,
        /** The player row a finger is resting on, or -1. */
        val pressedPlayer: Int = -1,
        /** The [Player.key] a Resume is waiting on, drawn greyed; or null. */
        val resumePending: String? = null,
        /** The [Player.key] whose Resume just failed, drawn "couldn't resume" for a while; or null. */
        val resumeFailed: String? = null,
        // P7.8, P7.9: the flex tile and the keypad over the side the map does not take.
        /** What the flex tile shows ([FlexRules.source]). */
        val flex: FlexSource = FlexSource.EMPTY,
        /** Its label, which follows what it shows ([FlexRules.label]). */
        val flexLabel: String,
        /**
         * The notification rows, newest first; empty unless [flex] is
         * [FlexSource.NOTIFICATIONS]. Drawn and nowhere else: never logged or reported.
         */
        val notifications: List<DashNotification> = emptyList(),
        val notificationsScroll: Int = 0,
        /** The notification row a finger is resting on, or -1. */
        val pressedNotification: Int = -1,
        /** The tapped notification's card, while the flex tile shows it. Its words are drawn, never logged. */
        val notificationCard: NotificationCardView? = null,
        /** The key of the row just tapped to be read aloud, lit for a moment; or null. */
        val flashNotification: String? = null,
        /** The call the card draws, or [CallState.NONE]. [CallState.caller] is drawn, never logged. */
        val call: CallState = CallState.NONE,
        /** A connected call's running time, "12:05", or null ([FlexRules.duration]). */
        val callDuration: String? = null,
        /** The call card's buttons ([FlexRules.actions]). */
        val callActions: List<String> = emptyList(),
        /** The call button a finger is resting on, or null. */
        val pressedCallAction: String? = null,
        val keypadOpen: Boolean = false,
        /**
         * This call's keys, for the keypad's strip. **Digits are often PINs**: drawn there
         * and held nowhere else, never logged or reported.
         */
        val keypadEcho: String = "",
        /** The key a finger is on, as an index into [FlexRules.KEYPAD_KEYS], or -1. */
        val pressedKey: Int = -1,
        val pressedKeypadClose: Boolean = false,
        // P9: live traffic (docs/navigation.md, "Live traffic (HERE)").
        /** The traffic credit is owed ([TrafficDisplay.attributed]) and drawn in the map's corner. */
        val trafficAttributed: Boolean = false,
        /** The credit's words, "Traffic © HERE" and so on ([TrafficDisplay.attribution]). */
        val trafficCredit: String = "",
        /** A faster way round, dividing the turn card with Take and Keep; or null. */
        val offer: OfferCard? = null,
        /** P10: the header's weather item; null while Show weather is off. */
        val weatherHeader: WeatherHeader? = null,
        /** P10: the tapped weather view, while the flex tile shows it. */
        val weatherView: WeatherPanel? = null,
        /** P10: the weather alert, while the flex tile shows it. */
        val weatherAlert: WeatherAlertCard? = null,
        /** P11.5: the Gas, Food and Shop buttons along the top of the map pane. */
        val poiButtons: PoiButtons? = null,
        /** P11.5: the POI card, while the flex tile shows it. Names are drawn, never logged. */
        val poiCard: PoiCardView? = null,
        /** The Home Assistant bubble; null while it is not shown. */
        val homeAssistant: HomeAssistantButton? = null,
        /** The voice assistant's mic bubble; null while voice input is off. */
        val voiceButton: VoiceButton? = null,
        /** The voice assistant's conversation panel, while one is open. Its words are drawn, never logged. */
        val voicePanel: VoicePanelView? = null,
        /** The panel's numbered pins where the map puts them now; one off the pane is left out. */
        val voicePins: List<VoicePinView> = emptyList(),
        /** The limit of the stretch of route being driven, as a sign over the map pane; or null with none to show, or while an offer is up. */
        val speedLimit: SpeedLimitSign? = null,
        /** [speed] is over the limit by more than the driver's margin, whether or not [speedLimit] shows it: the header draws it in the warning colour. */
        val overLimit: Boolean = false,
        /** The layout this frame is drawn in. Compared by identity, so a new one repaints the chrome. */
        val layout: DashboardLayout,
        /** The album and the player app, or null where the player does not say. Drawn, never reported. */
        val album: String? = null,
        val playerApp: String? = null,
        /** How far up the expanded media pane's player list is scrolled. */
        val playersScroll: Int = 0,
        /** The drive so far, while a tile shows it. Drawn, never reported. */
        val drive: DrivePanel? = null,
        /** The expand button a finger is resting on, or null. */
        val pressedExpand: Pane? = null,
        /** The minimised call card opens the pop-up again when tapped. */
        val callReopens: Boolean = false,
    ) {
        /** Leaves out everything drawn from the phone's own data, in case a snapshot is ever printed. */
        override fun toString(): String = "Snapshot(frame=$frame flex=${flex.key} keypad=$keypadOpen)"
    }

    private var vehicle = VehicleReading()

    /**
     * What the drive so far has shown about the head unit's scales (P6.1).
     *
     * A bearing or a speed is read against every value this session has carried, not
     * only against itself: the lab's own track ends its run pointing north, where
     * `bearing=0` is 0 degrees at every candidate divisor and on its own says the head
     * unit sends whole degrees.
     */
    private var scales = ScaleEvidence()
    /**
     * How many vehicle events arrived. Without it, a header with no speed cannot be
     * told apart from a sensor channel that never delivered anything.
     */
    private var vehicleEvents = 0L
    private var phone = PhoneSnapshot()
    private var nowPlaying: String? = null

    /** A player has a track, or a state with a session: [nowPlaying] is not one of the two "no media" lines. */
    private var sessionShown = false
    private var title: String? = null
    private var artist: String? = null
    private var artKey: String? = null
    private var playing = false
    /** The session's position in ms as of [mediaPositionAt], or -1 with none. */
    private var mediaPositionMs = -1L
    private var mediaDurationMs = -1L
    private var mediaPositionAt = 0L
    /** Frames drawn with the progress bar, for the report. */
    private var mediaProgressFrames = 0L
    private var transports = 0L
    private var lastTransport = "-"
    private var restriction = "-"

    /**
     * What the head unit's NIGHT_DATA last said, or null until it says anything. Kept
     * apart from the resolved palette: null is "no signal yet", which is not day
     * (docs/dashboard.md, "Day and night" — reading it as day themed every night session's
     * map day and reloaded every tile a second later).
     */
    private var headUnitNight: Boolean? = null
    private var dayNight = choices.dayNight
    private val rememberedNight = choices.rememberedNight
    private var markerColour = choices.markerColour
    private var clockFormat = choices.clockFormat
    private val diagnostics = choices.diagnostics
    private var speedLimitSettings = choices.speedLimit
    private var notificationsPaused = choices.notificationsPaused

    /** The palette last handed to [DashboardSaves.resolvedNight], so a save is per change. */
    private var savedNight: Boolean? = choices.rememberedNight

    /** The palette in use, so [nightChanges] counts switches and not events. */
    private var shownNight: Boolean = resolveNight(dayNight, null, rememberedNight)
    private var nightChanges = 0L

    init {
        // A session in Day or Night, or the first one ever, starts in a palette nothing
        // has recorded yet; recording it now makes "the palette the last session ended
        // in" true from the first frame, not only after the first change.
        noteResolved()
    }

    private var nightEvents = 0L
    private var dayNightPresses = 0L
    private var pausePresses = 0L
    private var zoomPresses = 0L
    private var pressedHeaderIcon: String? = null
    private var pressedZoom: String? = null
    private var players: List<Player> = emptyList()
    private var frames = 0L
    private var touches = 0L
    private var mediaPresses = 0L
    private var pressedTile = -1
    private var album: String? = null
    private var playerApp: String? = null

    /** The expanded media pane's player list, scrolled and tapped as the favourites are. */
    private val playerList = TouchList()

    // Which panes are shown (docs/dashboard.md, "Panes that move by themselves").
    private val guard = PressGuard(choices.pressGuardMillis)

    /** A finger is on the glass: nothing moves until the last one lifts. */
    private var touching = false

    /** The gesture in flight came down on something that had just moved there, and does nothing. */
    private var guarded = false
    private var idleSince: Long? = null
    private var expanded: Pane? = null

    /** The card that was up when the driver expanded a pane over it; a newer one puts the pane back for as long as it is up. */
    private var expandedOver: String? = null

    /** The card there was when the panes last settled: one that comes under a finger is not on the screen yet. */
    private var settledCard: String? = null
    private var pressedExpand: Pane? = null
    private var callMinimised = false

    /** Calls the driver has been shown, counting one that starts during another, which [calls] does not. */
    private var callsShown = 0L

    /** Whether the finger on the glass came down on the call pop-up, which then owns it. */
    private var callGesture = false
    private var pressedCallCard = false
    private val drive = DriveDetails()

    /** The last reading as it was sent, and when one last gave a speed, for [drive]. */
    private var vehicleSent = VehicleReading()
    private var vehicleSpeedAt: Long? = null
    private var paneChanges = 0L
    private var guardedPresses = 0L
    private val expandPresses = IntArray(Pane.entries.size)
    private var callPopups = 0L
    private var callMinimises = 0L
    private var callReopens = 0L

    private var pressedMedia: String? = null
    private var pressedMapBubble: String? = null
    private var mapPresses = 0L

    /**
     * Whether the gesture in flight belongs to the map.
     *
     * Claimed on a press that is inside the pane and not on one of its floating
     * controls, so a finger that comes down on the recentre bubble and slides off it
     * does not drag the map out from under itself.
     */
    private var mapGesture = false

    /** Where the map pane is looking, and the gestures that move it. */
    private val mapControl = MapControl(mapOrientation)

    /** Which speed band's zoom the follow view is at; [mapCamera] feeds it. */
    private val adaptiveZoom = AdaptiveZoom(choices.adaptiveZoom)

    /**
     * Whether the marker is an arrow. Latched with hysteresis around [ARROW_ON_MPS] so
     * a vehicle creeping at the threshold does not flicker between arrow and dot.
     */
    private var moving = false
    private val tileTaps = IntArray(DashboardLayout.TILES)
    private var mapStatus = "starting"
    private var upcomingTurn: UpcomingTurn? = null

    /**
     * The limit of the road under the vehicle whatever the route ([SpeedLimitLookup.limit]),
     * asked once a frame; it must not block. Installed by [ProjectionService].
     */
    @Volatile
    var roadLimit: (() -> SpeedLimit?)? = null

    /** [roadLimit]'s answer for the frame on show, so the badge, the tint and a touch agree. */
    private var roadLimitShown: SpeedLimit? = null

    private var favorites: List<Favorite> = emptyList()
    private var recentFavorite = false
    private var favoritePick: Favorite? = null

    /**
     * The favourites' scroll and the finger on them. A press that came down in the list
     * either lifts on the row it pressed, which is a tap, or moves past
     * [DashboardLayout.favoriteSlop], which makes the rest of the gesture a scroll and
     * nothing else ([TouchList], shared with the notifications since P7.8).
     */
    private val favoriteList = TouchList()

    // P7.4: the trip. The route itself is [upcomingTurn]; these are how the panel was used.
    private var trips = 0L
    private var endRoutePresses = 0L
    private var pressedEndRoute = false
    private var endRouteRequested = false

    /** The live alternatives the map shows ([LiveAlternatives]), and the one a finger is on. */
    private var alternatives: List<AlternativeMark> = emptyList()
    private var pressedAlternative: Long? = null
    private var alternativePick: Long? = null
    private var alternativePresses = 0L
    /** Frames that drew at least one alternative's bubble: whether they were ever on the pane. */
    private var alternativeBubbleFrames = 0L

    /**
     * Routes on the trip panel: open while the map frames the route and its alternatives,
     * the open or close the caller has not yet taken ([takeRoutesRequest]), and whether the
     * alternatives asked for are still being looked for.
     */
    private var routesOpen = false
    private var pressedRoutes = false
    private var routesRequest: Boolean? = null
    private var routesFinding = false
    private var routesPresses = 0L
    private var routesFits = 0L

    // P8.2: the voice toggle beside End route, and whether speech can happen at all.
    private var voiceOn = choices.voiceGuidance
    private var voicePresses = 0L
    private var pressedVoice = false
    private var voiceRequested: Boolean? = null
    private var speechAvailable = false

    // P7.5: the idle media pane.
    private var mediaAccess = true
    private var pressedPlayer = -1
    private var resumePick: Player? = null
    private var resumePending: String? = null
    private var resumeFailed: String? = null
    private var resumeFailedUntil = 0L
    private var resumePresses = 0L
    private var resumePlayed = 0L
    private var resumeFailures = 0L
    private var playerRows = 0
    private var playerRowsMax = 0

    // P7.8: the flex tile's notifications, in memory for the session only.
    private var notifications: List<DashNotification> = emptyList()
    private val notificationList = TouchList()
    private var readPick: DashNotification? = null
    private var flashKey: String? = null
    private var flashUntil = 0L
    /** P8.1: the row being read aloud, lit for as long as [Speaker] says it is. */
    private var readingKey: String? = null
    private var notificationsShownMax = 0

    /** The card a tapped row opens, and what its Reply needs on the phone. */
    private val notificationCard = NotificationCard()
    private var replyConditions = ReplyConditions()
    private var notificationCardAction: NotificationCardAction? = null

    // P7.9: the call card and the keypad. Presses queue here for the service, in order,
    // because a keypad tap is a tone start then a tone stop.
    private var call: CallState = CallState.NONE
    private var calls = 0L
    private var pressedCallAction: String? = null
    private val callActions = ArrayList<CallAction>()
    private var answerPresses = 0L
    private var declinePresses = 0L
    private var hangUpPresses = 0L
    private var mutePresses = 0L
    private var keypadOpen = false

    /** This call's keys, drawn in the keypad's strip; cleared when the call ends. */
    private val keypadEcho = StringBuilder()

    /** Whether the finger on the glass came down on the open keypad, which then owns it. */
    private var keypadGesture = false
    private var pressedKey = -1
    private var toneOn = false
    private var pressedKeypadClose = false
    private var keypadOpens = 0L
    private var keypadCloses = 0L
    private var keypadAutoCloses = 0L
    private var keypadPresses = 0L

    // P9: live traffic (docs/navigation.md). The traffic loop publishes what to show;
    // these are what the dashboard made of it. Counts only in the report: never a place.
    private var trafficDisplay: TrafficDisplay = TrafficDisplay.EMPTY

    /** The route being followed, as the map draws it: where the offer's view starts from. */
    private var followedRoute: Route? = null

    /**
     * The offer Take or Keep answered, hidden from then on although the traffic loop has not
     * yet published a display without it, so the card becomes whole the moment it is pressed.
     */
    private var answeredOffer: Long? = null

    /**
     * The offer that came while a finger was down on a dashboard with a lane row, hidden until it
     * lifts: the row may not fit the divided card, and only [settle] can take it away. With no
     * row there is nothing to wait for, and an offer is put up at once.
     */
    private var waitingOffer: Long? = null
    private var pressedOffer: String? = null
    private var pressedOfferId = 0L
    private var offerAnswer: OfferAnswer? = null
    private var trafficDisplays = 0L
    private var attributedFrames = 0L
    private var offersShown = 0L
    private var offersTaken = 0L
    private var offersKept = 0L
    private var offersWithdrawn = 0L
    private var offerFits = 0L
    private var offerRefollows = 0L

    // The Home Assistant button: shown, pressed, a press waiting for the caller, and how
    // the last one ended, shown on the bubble until [homeAssistantUntil].
    private var homeAssistantOn = choices.homeAssistant
    private var pressedHomeAssistant = false
    private var homeAssistantRequested = false
    private var homeAssistantState = HomeAssistantState.IDLE
    private var homeAssistantUntil = 0L
    private var homeAssistantPresses = 0L
    private var homeAssistantOk = 0L
    private var homeAssistantFailed = 0L

    // The voice assistant (spec §2.1 as amended 30 November 2026): the mic bubble, the
    // conversation panel over the keypad's half and its numbered pins on the map. Taps queue
    // here for the service. Named voiceInput* where P8.2's voice toggle already has voice*.
    private var voiceInputOn = choices.voiceInput
    private var pressedVoiceInput = false
    private var voiceInputRequested = false
    private var voiceContent: VoicePanelContent? = null

    /** Whether the finger on the glass came down on the open panel, which then owns it. */
    private var voiceGesture = false
    private var pressedVoiceRow = -1
    private var pressedVoiceButton: String? = null
    private var pressedVoicePin = -1

    /** Whether the map is framed on the panel's pins, and so goes back when they go. */
    private var voiceFitted = false
    private var voiceAction: VoicePanelAction? = null
    private var voiceInputPresses = 0L
    private var voicePanelTaps = 0L
    private var voicePinTaps = 0L

    /** The most numbered voice pins drawn on the map pane in one frame, for the report. */
    private var voicePinsMax = 0

    // P10: weather (docs/dashboard.md, "Weather"). What the feed last read, held for drawing only;
    // the report counts how the item and the views were used, never what they said.
    private var weatherOn = choices.weather
    private var alertLevel = choices.alertLevel
    private var weatherState = WeatherState.NONE
    private var weatherOpen = false
    private var weatherOpenedAt = 0L
    private var pressedWeather = false
    /** The press on the header item came down during a call: it does nothing, and is counted. */
    private var pressedWeatherInCall = false
    /** Which weather source a finger came down on in the flex tile, or null. */
    private var pressedWeatherTile: FlexSource? = null
    private var pressedWeatherAlert: String? = null
    /** Alerts dismissed with a tap, for this session; an upgrade under a new id shows again. */
    private val dismissedAlerts = HashSet<String>()
    private val shownAlerts = HashSet<String>()
    private var lastNowMillis = 0L
    private var weatherOpens = 0L
    private var weatherClosesTap = 0L
    private var weatherClosesView = 0L
    private var weatherClosesTimeout = 0L
    private var weatherClosesCall = 0L
    private var weatherTapsInCall = 0L
    private var alertsDismissed = 0L
    private var weatherFar = false

    // P11.5: the POI buttons, the markers on the map and the card (docs/navigation.md).
    // Off when a projection starts and never saved. Places are drawn, never reported.
    private val poiKinds = LinkedHashSet<PoiKind>()
    private var pressedPoiButton: PoiKind? = null
    private val poiToggles = ArrayList<Pair<PoiKind, Boolean>>()
    private val poiButtonPresses = IntArray(PoiKind.entries.size)
    private var poiMarkers: List<ObfPoi> = emptyList()
    private var pressedPoiMarker: ObfPoi? = null
    private var poiDownX = 0
    private var poiDownY = 0
    private var poiDownAt = 0L
    private var poiCard: PoiCardContent? = null
    private var poiSelected = 0
    private var poiCardOpenedAt = 0L
    private var pressedPoiCardButton: String? = null
    private var pressedPoiRow = -1
    private var poiAction: PoiAction? = null
    private var poiTaps = 0L
    private var poiCardsShown = 0L
    private var poiPrimaryPresses = 0L
    private var poiClosePresses = 0L
    private var poiCardTimeouts = 0L
    private var poiCardClosesCall = 0L
    private var poiRowPicks = 0L
    private var poiMarkersMax = 0

    @Synchronized
    @JvmOverloads
    fun vehicle(reading: VehicleReading, nowMillis: Long = System.currentTimeMillis()) {
        vehicleEvents++
        // The head unit's last value of every field comes with each change of any of them, so a
        // new gear or satellite count says nothing about the speed. A new position does, with
        // the speed unchanged: that is a steady drive.
        val fresh = !reading.sameMotion(vehicleSent)
        vehicleSent = reading
        scales = scales.and(reading)
        vehicle = reading.at(scales)
        val speed = vehicle.speed()
        if (fresh && speed != null) {
            vehicleSpeedAt = nowMillis
            drive.advance(nowMillis, speed)
        }
    }

    /** A new battery or signal level comes with the last fix as well, so only a changed fix is a reading of the speed. */
    @Synchronized
    @JvmOverloads
    fun phone(snapshot: PhoneSnapshot, nowMillis: Long = System.currentTimeMillis()) {
        val fresh = !snapshot.sameFix(phone)
        phone = snapshot
        val vehicleSilent = vehicleSpeedAt?.let { nowMillis - it > DriveDetails.GAP_MS } ?: true
        val speed = snapshot.speedMetresPerSecond
        if (fresh && speed != null && vehicleSilent) drive.advance(nowMillis, speed)
    }

    @Synchronized
    fun mapStatus(status: String) {
        mapStatus = status
    }

    /**
     * What guidance says about the route (P7.4), for the turn card and the trip panel;
     * null when there is none, which gives the favourites back their tile. Their scroll
     * position is left alone throughout, so they come back where they were.
     */
    @Synchronized
    fun upcomingTurn(turn: UpcomingTurn?) {
        if (turn != null && upcomingTurn == null) {
            trips++
            // A finger resting on the favourites when the trip took their tile would
            // otherwise lift onto End route and be read as a tap on a place.
            favoriteList.cancel()
        }
        if (turn == null) {
            pressedEndRoute = false
            pressedVoice = false
            pressedRoutes = false
            if (routesOpen) closeRoutes()
        }
        upcomingTurn = turn
    }

    /**
     * P10: what the weather feed read last (docs/dashboard.md), whole, on every read; the
     * empty state when a projection ends or weather goes off. Main thread.
     */
    @Synchronized
    fun weather(state: WeatherState) {
        weatherState = state
    }

    /**
     * P10: Show weather or Alerts shown from changed mid-session (the lab, or the phone's
     * card). Off takes the item and both views away at once.
     */
    @Synchronized
    fun weatherChoices(on: Boolean, level: AlertLevel) {
        weatherOn = on
        alertLevel = level
        if (!on) {
            weatherOpen = false
            pressedWeather = false
            pressedWeatherInCall = false
            pressedWeatherTile = null
        }
    }

    /** P10: the weather view is open (for the lab and the tests). */
    @Synchronized
    fun weatherOpen(): Boolean = weatherOpen

    // --- P11.5: POI buttons, markers and the card ------------------------------------

    /** The buttons lit now, in [PoiRules.ORDER]. */
    @Synchronized
    fun poiKinds(): Set<PoiKind> = PoiRules.ORDER.filter { it in poiKinds }.toSet()

    /** Lights exactly [kinds] (the lab's LAB_POI at the start); not a press, not counted. */
    @Synchronized
    fun poiKinds(kinds: Set<PoiKind>) {
        poiKinds.clear()
        poiKinds.addAll(kinds)
    }

    /**
     * The buttons pressed since the last call, in order, each with the state it left
     * (true for lit), once. P11.5a's hook: a press that lights a button while following a
     * route is where search ahead starts.
     */
    @Synchronized
    fun takePoiToggles(): List<Pair<PoiKind, Boolean>> {
        if (poiToggles.isEmpty()) return emptyList()
        return poiToggles.toList().also { poiToggles.clear() }
    }

    /**
     * Where the pane is looking and which buttons are lit, for [PoiFeed.frame]: null until
     * a frame has been placed. Scene thread, after [mapCamera].
     */
    @Synchronized
    fun poiView(): PoiView? {
        val box = mapControl.visibleBox(layout.map) ?: return null
        val camera = mapControl.lastCamera() ?: return null
        return PoiView(poiKinds(), box, camera.latitude, camera.longitude, mapControl.zoomLevel(), mapControl.following)
    }

    /**
     * The markers [PoiFeed] published, as the map draws them (scene thread, when they
     * change): what a press is tested against. A card whose place is no longer among them
     * stays open; it names a place, not a marker.
     */
    @Synchronized
    fun pois(list: List<ObfPoi>) {
        poiMarkers = list
        poiMarkersMax = maxOf(poiMarkersMax, list.size)
        if (pressedPoiMarker != null && list.none { it === pressedPoiMarker }) pressedPoiMarker = null
    }

    /**
     * Opens the flex tile's POI card on [card], replacing any card, with its first place
     * chosen (P11.5a's hook for its list of stops with "Add stop"). At most
     * [PoiCardContent.MAX_ENTRIES] places are kept, and [DashboardLayout.poiPlacesShown] of them shown; an empty list closes the card. Closes
     * the weather view, as opening the weather view closes this.
     */
    @Synchronized
    @JvmOverloads
    fun showPoiCard(card: PoiCardContent, nowMillis: Long = System.currentTimeMillis()) {
        if (card.entries.isEmpty() && card.message == null) {
            closePoiCard()
            return
        }
        poiCard = PoiCardContent(card.label, card.entries.take(PoiCardContent.MAX_ENTRIES), card.primary, card.tag, card.message)
        poiSelected = 0
        poiCardOpenedAt = nowMillis
        pressedPoiCardButton = null
        pressedPoiRow = -1
        poiCardsShown++
        weatherOpen = false
        yieldNotificationCard(nowMillis)
    }

    /** Closes the POI card, if one is open. */
    @Synchronized
    fun closePoiCard() {
        poiCard = null
        pressedPoiCardButton = null
        pressedPoiRow = -1
    }

    /** The card open now (for the lab and the tests), or null. */
    @Synchronized
    fun poiCard(): PoiCardContent? = poiCard

    /** Go (or Add stop) pressed on the card since the last call, for its chosen place, once; or null. */
    @Synchronized
    fun takePoiAction(): PoiAction? = poiAction.also { poiAction = null }

    /** The marker under a point, the nearest within [DashboardLayout.poiHitRadius], or null. */
    private fun hitPoiMarker(px: Int, py: Int): ObfPoi? = hitPoiMarkers(px, py).firstOrNull()

    /**
     * Every marker within [DashboardLayout.poiHitRadius] of a point, nearest first. Markers
     * overlap — a fuel station and its own convenience shop are two places on one spot — and
     * which one VTM draws on top is its own business, so a tap on a pile lists the pile.
     * None through the speed limit badge, which hides them: that tap is the bare map's.
     */
    private fun hitPoiMarkers(px: Int, py: Int): List<ObfPoi> {
        if (poiMarkers.isEmpty() || speedLimitSign()?.box?.contains(px, py) == true) return emptyList()
        val r = layout.poiHitRadius.toLong()
        val hits = ArrayList<Pair<Long, ObfPoi>>()
        for (poi in poiMarkers) {
            val (x, y) = mapControl.marker(layout.map, poi.latitude to poi.longitude) ?: continue
            val dx = (x - px).toLong()
            val dy = (y - py).toLong()
            val d = dx * dx + dy * dy
            if (d <= r * r) hits += d to poi
        }
        return hits.sortedBy { it.first }.map { it.second }
    }

    /** The top edge now of what hangs from the pane's top: under the turn card or the divided card while either is drawn. */
    private fun belowCards(): Int = layout.poiButtonsTop(turnCard() != null, shownOffer() != null)

    /** The card as drawn this frame, with distances from the vehicle (else the map's centre). */
    private fun poiCardView(nowMillis: Long): PoiCardView? {
        val card = poiCard ?: return null
        val from = followPosition() ?: mapControl.lastCamera()?.let { it.latitude to it.longitude }
        val rows = card.entries.take(layout.poiPlacesShown(card.entries.size)).map { entry ->
            val poi = entry.poi
            val detail = entry.detail?.invoke(speedUnit) ?: buildString {
                append(PoiRules.drawnKind(poi, words))
                if (from != null) {
                    append(" · ")
                    append(speedUnit.distance(PoiRules.metres(from.first, from.second, poi.latitude, poi.longitude), words))
                }
            }
            val open = if (entry.openNow) PoiRules.openNow(poi.openingHours, nowMillis, zone) else null
            PoiRowView(PoiRules.drawnTitle(poi, words), detail, open?.let { words[it.word] }, poi.kind, open == OpenNow.CLOSED)
        }
        if (card.notice) return PoiCardView(emptyList(), 0, "", pressedPoiCardButton, -1, card.message?.invoke(speedUnit))
        return PoiCardView(rows, poiSelected, words[card.primary.word], pressedPoiCardButton, pressedPoiRow)
    }

    /**
     * The live alternatives to put bubbles on; empty takes them away. [finding] is whether
     * the ones Routes asked for are still being looked for ([LiveAlternatives.ask]). While
     * Routes is open and the map is still on its framing, the map frames them as they come.
     */
    @Synchronized
    @JvmOverloads
    fun alternatives(marks: List<AlternativeMark>, finding: Boolean = false) {
        alternatives = marks
        routesFinding = finding
        if (marks.none { it.id == pressedAlternative }) pressedAlternative = null
        if (routesOpen && mapControl.fitted) overview()
    }

    /**
     * Routes opened (true) or closed (false) since the last call, once, or null. The caller
     * asks [LiveAlternatives] for the alternatives, or lets them go, as it says.
     */
    @Synchronized
    fun takeRoutesRequest(): Boolean? = routesRequest.also { routesRequest = null }

    /** Whether Routes is open (for the lab and the tests). */
    @Synchronized
    fun routesOpen(): Boolean = routesOpen

    /**
     * Opens Routes: the map leaves the vehicle to frame the rest of the route and every
     * alternative on show, as it frames the offer's two routes, and keeps framing them as
     * they come ([alternatives]) until the driver moves it.
     */
    private fun openRoutes() {
        routesOpen = true
        routesRequest = true
        // None on show means a look is about to be asked for: "Finding routes…" from this
        // frame, not "No other routes" until the caller has asked.
        routesFinding = alternatives.isEmpty()
        if (overview()) routesFits++
    }

    /**
     * Closes Routes: back to the offer's view if one is up and the map is still framed,
     * else back on the vehicle at the zoom it had, unless the driver has moved the map.
     */
    private fun closeRoutes() {
        routesOpen = false
        pressedRoutes = false
        routesRequest = false
        if (shownOffer() != null && mapControl.fitted) overview() else mapControl.unfit()
    }

    /**
     * Frames what the map is showing of the trip: the rest of the followed route from the
     * vehicle, the vehicle, the offer's route while one is up, and every alternative while
     * Routes is open. Only from a map following the vehicle or still on a framing; one the
     * driver has moved stays where they put it. Under the divided card while an offer is
     * up, else under the turn card. Returns whether the camera changed.
     */
    private fun overview(): Boolean {
        if (!mapControl.following && !mapControl.fitted) return false
        val offer = shownOffer()
        val lats = ArrayList<DoubleArray>()
        val lons = ArrayList<DoubleArray>()
        val position = followPosition()
        followedRoute?.let { route ->
            val from = position?.let { TrafficLines.nearestIndex(route, it.first, it.second) } ?: 0
            lats += route.latitudes.copyOfRange(from, route.points)
            lons += route.longitudes.copyOfRange(from, route.points)
        }
        // The offer's route starts near the vehicle, as an alternative starts a little ahead.
        offer?.let {
            lats += it.route.latitudes
            lons += it.route.longitudes
        }
        if (routesOpen) {
            for (mark in alternatives) {
                val route = mark.route
                lats += route?.latitudes ?: doubleArrayOf(mark.latitude)
                lons += route?.longitudes ?: doubleArrayOf(mark.longitude)
            }
        }
        position?.let {
            lats += doubleArrayOf(it.first)
            lons += doubleArrayOf(it.second)
        }
        return mapControl.fit(lats, lons, layout.map, if (offer != null) layout.offerView else layout.routesView)
    }

    /** The alternative whose bubble was tapped since the last call, once, or null. The caller takes it. */
    @Synchronized
    fun takeAlternativePick(): Long? = alternativePick.also { alternativePick = null }

    /**
     * What the map shows of traffic now (P9.3, P9.4, P9.6), from the traffic loop, whole,
     * whenever the traffic, the delay or the offer changes. Main thread, through
     * [ProjectionPipeline.traffic]; the scene thread reads it back with [trafficDisplay].
     *
     * An offer arriving divides the turn card and, if the map is following the vehicle, fits
     * the map to both routes; with a lane row up and a finger down it waits for the lift. Its
     * going — withdrawn by the loop, replaced by another, or answered here — makes the card
     * whole and puts the map back on the vehicle, unless the driver has moved the map since
     * ([MapControl.fitted]). A map the driver had already moved when the offer came is left
     * where they put it.
     */
    @Synchronized
    fun traffic(display: TrafficDisplay) {
        trafficDisplays++
        val before = shownOffer()
        trafficDisplay = display
        if (display.offer?.id != answeredOffer) answeredOffer = null
        waitingOffer = display.offer?.id?.takeIf { touching && layout.laneRow && it != before?.id }
        val after = shownOffer()
        if (after?.id == before?.id) return
        if (before != null) {
            offersWithdrawn++
            endOffer()
        }
        if (after != null) beginOffer(after)
    }

    /** The traffic display the map draws from. Scene thread, each frame. */
    @Synchronized
    fun trafficDisplay(): TrafficDisplay = trafficDisplay

    /** The offer on show, not one answered or still waiting for a finger to lift: the one the map draws the proposal of. */
    @Synchronized
    fun shownOffer(): TrafficOffer? = trafficDisplay.offer?.takeIf { it.id != answeredOffer && it.id != waitingOffer }

    /**
     * The route the map is drawing ([Routing.line]), from the scene thread when it changes:
     * the offer's view frames the rest of it from the vehicle. A new route (a re-route, a
     * taken alternative) closes Routes: what it framed was the old one's.
     */
    @Synchronized
    fun followedRoute(route: Route?) {
        if (route !== followedRoute && routesOpen) closeRoutes()
        followedRoute = route
    }

    /** Take or Keep, pressed since the last call, once; or null. The caller takes it (P9.6). */
    @Synchronized
    fun takeOfferAnswer(): OfferAnswer? = offerAnswer.also { offerAnswer = null }

    private fun beginOffer(offer: TrafficOffer) {
        offersShown++
        pressedOffer = null
        // A finger already on the card came down on the whole turn card, and lifts on Take or
        // Keep: that must not answer an offer the driver had not seen when pressing.
        pressedOfferId = 0L
        if (overview()) offerFits++
    }

    /** The offer went: Routes' own framing if it is open, else back on the vehicle. */
    private fun endOffer() {
        pressedOffer = null
        if (routesOpen) {
            if (mapControl.fitted) overview()
        } else if (mapControl.unfit()) {
            offerRefollows++
        }
    }

    /**
     * The alternatives' bubbles and the voice pins, where the map puts them now: one off the
     * pane is not drawn and takes no press. Placed together, because one moved out from under
     * the speed limit badge must not land on another of either kind.
     */
    private fun movingBubbles(): MovingBubbles {
        val marks = alternatives.mapNotNull { mark ->
            mapControl.marker(layout.map, mark.latitude to mark.longitude)?.let { (x, y) -> mark to layout.alternativeBubble(x, y) }
        }
        val pins = voiceContent?.pins.orEmpty().withIndex().mapNotNull { pin ->
            mapControl.marker(layout.map, pin.value.latitude to pin.value.longitude)?.let { (x, y) -> pin to layout.voicePin(x, y) }
        }
        val places = clearOfBadge((marks + pins).map { it.second })
        return MovingBubbles(
            marks.zip(places).mapNotNull { (drawn, place) ->
                val mark = drawn.first
                place?.let { AlternativeBubble(mark.id, it, mark.label, mark.id == pressedAlternative) }
            },
            pins.zip(places.drop(marks.size)).mapNotNull { (drawn, place) ->
                val (index, pin) = drawn.first
                place?.let { VoicePinView(index, it, pin.label, index == pressedVoicePin) }
            },
        )
    }

    private fun clearOfBadge(bubbles: List<Box>): List<Box?> {
        val badge = speedLimitSign()?.box ?: return bubbles
        // The badge hangs under the cards, so what is level with it or lower is clear of them.
        val area = Box(layout.map.x, badge.y, layout.map.width, layout.map.bottom - badge.y)
        return BubblePlacement.clearOfBadge(bubbles, badge, layout.mapControls(badge.y), area, layout.margin)
    }

    /** The alternative whose bubble is at a point, the last drawn (topmost) first, or null. */
    private fun hitAlternative(px: Int, py: Int): Long? =
        movingBubbles().alternatives.lastOrNull { it.box.contains(px, py) }?.id

    /** The voice pin at a point, the last drawn (topmost) first, as its index, or -1. */
    private fun hitVoicePin(px: Int, py: Int): Int =
        movingBubbles().voicePins.lastOrNull { it.box.contains(px, py) }?.index ?: -1

    /** Whether a point is on the turn card, or on the divided card while an offer is up. */
    private fun onCard(px: Int, py: Int): Boolean =
        (turnCard() != null && layout.turnCard.contains(px, py)) || (shownOffer() != null && layout.offerCard.contains(px, py))

    /**
     * Whether End route was pressed since the last call (P7.4), once. The caller ends the
     * route through [Navigation.clear], the path the phone's Clear route button takes.
     */
    @Synchronized
    fun takeEndRoute(): Boolean = endRouteRequested.also { endRouteRequested = false }

    /**
     * The voice toggle's new state if it was pressed since the last call (P8.2), once; else
     * null. The caller saves it, tells [Speaker] and has [Guide] confirm it. Two presses
     * between calls hand over the state they left, and both are counted.
     */
    @Synchronized
    fun takeVoiceToggle(): Boolean? = voiceRequested.also { voiceRequested = null }

    /**
     * Voice guidance turned on or off from the phone (P8.3): drawn from the next frame and
     * reported as the final state, but not a press, and not handed back by
     * [takeVoiceToggle], since the phone has already saved it and told [Speaker].
     */
    @Synchronized
    fun voiceGuidance(on: Boolean) {
        voiceOn = on
    }

    /**
     * Whether speech can happen now ([Speaker.canSpeak]): without it the toggle is drawn
     * with its warning mark, whichever way it is set.
     */
    @Synchronized
    fun speechAvailable(available: Boolean) {
        speechAvailable = available
    }

    /**
     * Whether notification access is held (P7.5): without it the idle pane says the phone
     * could list more. Also taken from every now-playing update.
     */
    @Synchronized
    fun mediaAccess(access: Boolean) {
        mediaAccess = access
    }

    /** The player a completed press on a Resume row chose, once, or null (P7.5). */
    @Synchronized
    fun takeResumePick(): Player? = resumePick.also { resumePick = null }

    /**
     * The Home Assistant button shown or hidden mid-session, from the phone's settings. A
     * press already handed out still ends with [homeAssistantResult].
     */
    @Synchronized
    fun homeAssistantShown(on: Boolean) {
        homeAssistantOn = on
        if (!on) pressedHomeAssistant = false
    }

    /**
     * Whether the Home Assistant button was pressed since the last call, once. The caller
     * calls the service off the dashboard's threads and reports back through
     * [homeAssistantResult]; until then the bubble shows the press as sending and takes no
     * other, so a second tap cannot call the service twice.
     */
    @Synchronized
    fun takeHomeAssistantPress(): Boolean = homeAssistantRequested.also { homeAssistantRequested = false }

    /**
     * How the press ended: the bubble turns green or red for [HOME_ASSISTANT_RESULT_MS], so a
     * press that did nothing is never silent.
     */
    @Synchronized
    @JvmOverloads
    fun homeAssistantResult(ok: Boolean, nowMillis: Long = System.currentTimeMillis()) {
        if (ok) homeAssistantOk++ else homeAssistantFailed++
        homeAssistantState = if (ok) HomeAssistantState.OK else HomeAssistantState.FAILED
        homeAssistantUntil = nowMillis + HOME_ASSISTANT_RESULT_MS
    }

    /** The voice assistant's mic bubble shown or hidden mid-session. */
    @Synchronized
    fun voiceShown(on: Boolean) {
        voiceInputOn = on
        if (!on) pressedVoiceInput = false
    }

    /**
     * What the voice assistant's panel shows, or null to close it. Any press on the old
     * content is forgotten. New pins frame the map on them alone, without the vehicle, so a
     * town far away is shown on its own, whatever the camera was doing: the driver has just
     * asked. [MapControl.fit] never zooms in, so one pin, or pins close together, only
     * re-centre it. When the pins go, the map goes back as [closeRoutes] puts it back.
     */
    @Synchronized
    fun voicePanel(content: VoicePanelContent?) {
        val before = voiceContent?.pins.orEmpty()
        voiceContent = content
        pressedVoiceRow = -1
        pressedVoiceButton = null
        pressedVoicePin = -1
        val pins = content?.pins.orEmpty()
        if (pins.isNotEmpty() && pins != before) {
            voiceFitted = frameVoicePins() || voiceFitted
        } else if (pins.isEmpty() && voiceFitted) {
            voiceFitted = false
            if (routesOpen || shownOffer() != null) overview() else mapControl.unfit()
        }
    }

    /** Frames the map on the panel's pins; whether the camera changed. */
    private fun frameVoicePins(): Boolean {
        val pins = voiceContent?.pins.orEmpty()
        val lats = DoubleArray(pins.size) { pins[it].latitude }
        val lons = DoubleArray(pins.size) { pins[it].longitude }
        return mapControl.fit(listOf(lats), listOf(lons), layout.map, layout.routesView)
    }

    /** Whether the mic bubble was pressed since the last call, once. The caller starts or steps the conversation. */
    @Synchronized
    fun takeVoicePress(): Boolean = voiceInputRequested.also { voiceInputRequested = false }

    /** A tap on the voice panel or one of its pins since the last call, once, or null. */
    @Synchronized
    fun takeVoicePanelAction(): VoicePanelAction? = voiceAction.also { voiceAction = null }

    /**
     * How a Resume ended (P7.5). A played one simply stops being pending: the pane turns
     * into now-playing when the player's session says so. A failure says so on its row
     * for [RESUME_FAILED_MS], so a press that did nothing is never silent.
     */
    @Synchronized
    @JvmOverloads
    fun resumeResult(key: String, result: ResumeResult, nowMillis: Long = System.currentTimeMillis()) {
        if (resumePending == key) resumePending = null
        when (result) {
            ResumeResult.PLAYED_SESSION, ResumeResult.PLAYED_RECENT -> resumePlayed++
            else -> {
                resumeFailures++
                resumeFailed = key
                resumeFailedUntil = nowMillis + RESUME_FAILED_MS
            }
        }
    }

    /**
     * The saved places the favorites tile lists, under the [recent] destination unless it
     * is one of them ([Favorite.tile]), replacing whatever it listed. The scroll position is kept where it can be, so a place added from the phone while
     * projecting does not throw the list back to the top, and clamped where it cannot,
     * so a shortened list never shows an empty pane.
     */
    @Synchronized
    @JvmOverloads
    fun favorites(list: List<Favorite>, recent: Favorite? = null) {
        favorites = Favorite.tile(list, recent)
        recentFavorite = favorites.size > list.size
        favoriteList.replaced(layout.favoritesMaxScroll(favorites.size))
    }

    /** The favorite a completed tap on the tile chose, once, or null. */
    @Synchronized
    fun takeFavoritePick(): Favorite? = favoritePick.also { favoritePick = null }

    /**
     * The notifications the flex tile lists (P7.8), newest first, from [NotificationFeed];
     * replaces the list whole. A row gone from the phone is gone from the tile, because
     * the feed drops it and sends the rest. The scroll is kept where it can be, as the
     * favourites' is.
     */
    @Synchronized
    fun notifications(list: List<DashNotification>) {
        notifications = list
        notificationList.replaced(layout.notificationsMaxScroll(list.size))
        notificationCard.rows(list)
        if (flashKey != null && list.none { it.key == flashKey }) flashKey = null
    }

    /**
     * The notification being read aloud, or null (P8.1, docs/audio-and-speech.md): its row stays
     * lit while it is read, after the tap's own flash, and its card's time starts when the
     * read ends. From [Speaker], through the service.
     */
    @Synchronized
    @JvmOverloads
    fun reading(key: String?, nowMillis: Long = System.currentTimeMillis()) {
        readingKey = key
        notificationCard.reading(key, nowMillis)
    }

    /** What Reply on the notification card needs, as it is now; Reply is drawn only while it would work. */
    @Synchronized
    fun replyConditions(conditions: ReplyConditions) {
        replyConditions = conditions
    }

    /** Dismiss or Reply pressed on the notification card since the last call, once, or null. */
    @Synchronized
    fun takeNotificationCardAction(): NotificationCardAction? =
        notificationCardAction.also { notificationCardAction = null }

    /** The buttons the notification card shows now. */
    private fun notificationCardActions(): List<String> =
        FlexRules.cardActions(notificationCard.item?.let { FlexRules.canReply(replyConditions, it) } == true)

    /** What of the open notification card is at a point: a button, the rest of the tile, or null. */
    private fun hitNotificationCard(px: Int, py: Int): String? = when {
        flexSource() != FlexSource.NOTIFICATION_CARD || !layout.flexTile.contains(px, py) -> null
        else -> layout.hitNotificationCardAction(px, py, notificationCardActions()) ?: NotificationCard.BODY
    }

    /** Something else took the tile: the notification card closes, and does not come back after it. */
    private fun yieldNotificationCard(nowMillis: Long = lastNowMillis) {
        if (notificationCard.isOpen && cardSource(nowMillis) != FlexSource.NOTIFICATION_CARD) notificationCard.close()
    }

    /**
     * A finger lifted on the notification card. Back returns to the list and leaves a read
     * going; Dismiss takes the row away at once and tells the service; Reply hands over the
     * offer the card shows; elsewhere, a read of this notification stops.
     */
    private fun notificationCardUp(px: Int, py: Int) {
        val shown = notificationCard.item ?: return
        val beingRead = notificationCard.beingRead
        when (notificationCard.up(hitNotificationCard(px, py))) {
            FlexRules.CARD_DISMISS -> {
                notificationCardAction = NotificationCardAction.Dismiss(shown.key)
                notifications(notifications.filter { it.key != shown.key })
            }
            FlexRules.CARD_REPLY -> shown.replyRevision?.let {
                notificationCardAction = NotificationCardAction.Reply(Repliable(shown.key, shown.title, it))
            }
            // The second tap Speaker.read already answers by stopping.
            NotificationCard.BODY -> if (beingRead) readPick = shown
        }
    }

    /**
     * A notification row a completed tap chose to be read aloud, once, or null (P7.8).
     * The service hands it to [Speaker.read], which reads it, or stops it on a second tap.
     */
    @Synchronized
    fun takeReadAloud(): DashNotification? = readPick.also { readPick = null }

    /**
     * The call to draw (P7.9), from [CallControl] on every change.
     *
     * The keypad closes itself when the call can no longer take tones — it ended, went on
     * hold, or is on the notification route — and its echo is cleared when the call is
     * over, so the next call's strip starts empty. A tone still sounding is
     * stopped by [CallControl] itself when a call ends; a stop is queued here as well, for
     * a call put on hold under a finger.
     */
    @Synchronized
    fun call(state: CallState) {
        val was = call
        call = state
        // Minimised, or set aside under an expanded pane, for the rest of that call only.
        if (startsAnotherCall(was.phase, state.phase)) {
            callsShown++
            callMinimised = false
            // A finger on a call's button when another call comes was meant for the one before.
            pressedCallAction = null
            pressedCallCard = false
            if (panes.callPopup) callPopups++
        }
        if (was.phase == CallPhase.NONE && state.phase != CallPhase.NONE) {
            calls++
            // A finger on a notification when the call took the tile would otherwise
            // lift onto Answer or Decline and be read as a tap on a row.
            notificationList.cancel()
            pressedWeatherTile = null
            pressedWeatherAlert = null
            // P10: a call closes the weather view, which does not come back.
            if (weatherOpen) {
                weatherOpen = false
                weatherClosesCall++
            }
            // P11.5: and the POI card the same way.
            if (poiCard != null) {
                closePoiCard()
                poiCardClosesCall++
            }
            // Whether the call is on the pop-up or takes the tile.
            notificationCard.close()
        }
        if (keypadOpen && !state.canDial) {
            keypadAutoCloses++
            closeKeypad()
        }
        if (state.phase == CallPhase.NONE || state.phase == CallPhase.ENDED) keypadEcho.setLength(0)
        if (pressedCallAction != DashboardLayout.MINIMISE && pressedCallAction !in FlexRules.actions(state)) pressedCallAction = null
    }

    /** Whether a call going from [was] to [now] is a new one: the first, or one that rings or is dialled during another. */
    private fun startsAnotherCall(was: CallPhase, now: CallPhase): Boolean = when (now) {
        CallPhase.NONE -> false
        CallPhase.RINGING, CallPhase.DIALING -> was != now
        else -> was == CallPhase.NONE
    }

    /**
     * The call card's and the keypad's presses since the last call, in order, once
     * (P7.9). The service sends each to [CallControl]; nothing here touches a call.
     */
    @Synchronized
    fun takeCallActions(): List<CallAction> {
        if (callActions.isEmpty()) return emptyList()
        return callActions.toList().also { callActions.clear() }
    }

    /** Shuts the keypad, stopping any tone a finger on it had started. */
    private fun closeKeypad() {
        if (toneOn) callActions.add(CallAction(CallActionKind.KEY_UP))
        toneOn = false
        keypadOpen = false
        keypadGesture = false
        pressedKey = -1
        pressedKeypadClose = false
    }

    /** The map engine's real tile size, which the pan arithmetic scales pixels by. */
    @Synchronized
    fun mapTileSize(size: Int) {
        mapControl.useTileSize(size)
    }

    /**
     * The head unit's driving status and `is_night`, as the native session reported them.
     *
     * [restriction] keeps both words exactly as they came, for the diagnostics line and
     * the report, whatever the palette resolves to. Only `true` and `false` are a night
     * signal: the native side writes `-` for a field it has not been sent, and a driving
     * status arriving alone must not read as "day".
     */
    @Synchronized
    fun restriction(drivingStatus: String, nightValue: String) {
        restriction = "driving=$drivingStatus night=$nightValue"
        when (nightValue) {
            "true" -> headUnitNight = true
            "false" -> headUnitNight = false
            else -> return
        }
        nightEvents++
        noteResolved()
    }

    /**
     * Whether to draw night, for the chrome and the map alike (P7.6): the ☀/☾ mode over
     * the head unit's signal, as [resolveNight] settles it.
     */
    @Synchronized
    fun isNight(): Boolean = resolveNight(dayNight, headUnitNight, rememberedNight)

    /**
     * The player apps the idle media pane lists (P7.5), from [MediaPlayers]. Held for
     * the snapshot; drawn by dashboard part 2.
     */
    @Synchronized
    fun players(list: List<Player>) {
        players = list
        pressedPlayer = -1
        playerList.replaced(layout.playersMaxScroll(mediaIdle(), list.size))
    }

    /**
     * Whether the media pane lists players instead of now-playing (P7.5):
     * nothing is playing or paused with a session. A session that is paused still has its
     * title (or at least its state), and keeps the pane it had.
     */
    private fun mediaIdle(): Boolean = !sessionShown

    /**
     * Counts a palette switch, and hands a palette not yet saved to
     * [DashboardSaves.resolvedNight], once per change.
     */
    private fun noteResolved() {
        val night = resolveNight(dayNight, headUnitNight, rememberedNight)
        if (night != shownNight) {
            nightChanges++
            shownNight = night
        }
        if (night != savedNight) {
            savedNight = night
            saves.resolvedNight(night)
        }
    }

    @Synchronized
    fun transport(action: String) {
        transports++
        lastTransport = action
    }

    @JvmOverloads
    @Synchronized
    fun nowPlaying(
        access: Boolean,
        state: String,
        source: String,
        title: String,
        artist: String,
        artKey: String? = null,
        positionMs: Long = -1L,
        durationMs: Long = -1L,
        atMillis: Long = System.currentTimeMillis(),
        album: String = "",
    ) {
        playing = state == "playing"
        this.album = album.ifEmpty { null }
        playerApp = source.ifEmpty { null }
        mediaPositionMs = positionMs
        mediaDurationMs = durationMs
        mediaPositionAt = atMillis
        mediaAccess = access
        this.title = title.ifEmpty { null }
        this.artist = artist.ifEmpty { null }
        this.artKey = artKey
        val track = when {
            title.isNotEmpty() && artist.isNotEmpty() -> "$title — $artist"
            title.isNotEmpty() -> title
            source.isNotEmpty() -> source
            else -> ""
        }
        sessionShown = access && (track.isNotEmpty() || state != "stopped")
        nowPlaying = when {
            !access -> words[DashboardWord.MEDIA_NO_ACCESS]
            !sessionShown -> words[DashboardWord.MEDIA_NONE]
            track.isEmpty() -> PlaybackWords.of(state, words)
            else -> track
        }
    }

    /**
     * A head-unit touch in video frame coordinates, with every pointer the event
     * carried. Returns the transport action a completed press selected, so the caller
     * can dispatch it to whatever is playing.
     *
     * The buttons are all single-touch and read the first pointer; the map pane is the
     * one thing here that needs the rest of them, for the pinch and the twist.
     */
    @Synchronized
    @JvmOverloads
    fun touch(action: String, pointers: List<TouchPoint>, nowMillis: Long = System.currentTimeMillis()): String? {
        touches++
        return gesture(action, pointers, nowMillis)
    }

    /**
     * Ends the gesture in flight, if there is one, and nothing it had pressed acts. For when the
     * head unit takes the screen or gives it back: the lift may then never come, and the panes
     * would wait for it with a call ringing.
     */
    @Synchronized
    @JvmOverloads
    fun cancelTouch(nowMillis: Long = System.currentTimeMillis()) {
        if (touching) gesture("cancel", listOf(TouchPoint(0, 0, 0)), nowMillis)
    }

    private fun gesture(action: String, pointers: List<TouchPoint>, nowMillis: Long): String? {
        lastNowMillis = nowMillis
        val first = pointers.firstOrNull()
        if (action == "down") {
            // The first finger of a new gesture: whatever the last one left, if its lift was
            // lost with the screen, is over.
            touching = false
            guarded = false
            settle(nowMillis)
        }
        touching = action != "up" && action != "cancel"
        if (first == null) return null
        val px = first.x
        val py = first.y
        if (action == "down" && guard.blocks(px, py, nowMillis)) {
            guarded = true
            guardedPresses++
        }
        if (guarded) {
            // A press aimed at what was there before: all of the gesture is dropped, so a
            // drag that starts in it does not move the map either.
            guarded = touching
            return null
        }
        val shown = layout.arrangement
        // P7.9: the open keypad claims every finger that comes down on it, before the
        // player rows, End route and the favourites underneath can see the press, and
        // keeps it until the finger lifts: nothing under the keypad is a target.
        if (keypadGesture || (shown.keypad && keypadOpen && action == "down" && layout.keypad.contains(px, py))) {
            keypadTouch(action, px, py)
            return null
        }
        // The voice panel claims a finger that comes down on it the same way.
        if (voiceGesture || (shown.voicePanel && voiceContent != null && action == "down" && layout.voicePanel.contains(px, py))) {
            voicePanelTouch(action, px, py)
            return null
        }
        // And the call pop-up.
        if (callGesture || (shown.callPopup && action == "down" && layout.callPopup.box.contains(px, py))) {
            callPopupTouch(action, px, py)
            return null
        }
        var dispatch: String? = null
        when (action) {
            "down", "pointer-down" -> {
                val idle = mediaIdle()
                // A second finger landing on the open keypad, or the voice panel over the same
                // half, is not on what it covers.
                val covered = shown.popup && layout.keypad.contains(px, py)
                val held = action == "pointer-down" && guard.blocks(px, py, nowMillis)
                pressedTile = if (covered || held) -1 else layout.hitTile(px, py)
                // The transport buttons are not drawn while the pane lists players, so
                // they are not targets either; the rows are.
                pressedMedia = if (idle || covered || held) null else layout.hitMedia(px, py)
                if (action == "down") {
                    pressedExpand = hitExpand(px, py)
                    pressedMapBubble = layout.hitMapBubble(px, py)
                    pressedZoom = layout.hitZoomBubble(px, py)
                    // P9.6: the divided card and its two targets own every press on it.
                    val onCard = onCard(px, py)
                    val offer = shownOffer()
                    pressedOffer = if (offer != null) layout.hitOfferButton(px, py) else null
                    pressedOfferId = offer?.id ?: 0L
                    // P11.5: the Gas, Food and Shop buttons, as the bubbles are: over the map
                    // and everything drawn on it, and never a pan.
                    pressedPoiButton = if (pressedMapBubble == null && pressedZoom == null && !onCard) {
                        layout.hitPoiButton(px, py, belowCards())
                    } else {
                        null
                    }
                    // The Home Assistant bubble, as the other bubbles are: never a pan.
                    val onHomeAssistant = homeAssistantOn && !onCard && layout.hitHomeAssistant(px, py, weatherOn)
                    pressedHomeAssistant = onHomeAssistant && homeAssistantState != HomeAssistantState.SENDING
                    // The voice assistant's mic bubble, the same.
                    val onVoiceInput = voiceInputOn && !onCard && layout.voiceBubble.contains(px, py)
                    pressedVoiceInput = onVoiceInput
                    val onControl = pressedMapBubble != null || pressedZoom != null || onCard || pressedPoiButton != null ||
                        onHomeAssistant || onVoiceInput || pressedExpand == Pane.MAP
                    // A voice pin is drawn over the alternatives, so it wins; like them, it is
                    // never a pan.
                    pressedVoicePin = if (!onControl) hitVoicePin(px, py) else -1
                    // Under the map's own bubbles: a control drawn over an alternative wins,
                    // and so does the card over one that has slid under it.
                    pressedAlternative = if (!onControl && pressedVoicePin < 0) hitAlternative(px, py) else null
                    // P11.5: a marker under an alternative's bubble is under it in the picture too.
                    // The press stays the map's, so a drag that starts on a marker still pans.
                    pressedPoiMarker = if (!onControl && pressedAlternative == null && pressedVoicePin < 0) hitPoiMarker(px, py) else null
                    poiDownX = px
                    poiDownY = py
                    poiDownAt = nowMillis
                    pressedHeaderIcon = layout.hitHeaderIcon(px, py)
                    // P10: the weather item. During a call it does not light.
                    val onWeather = weatherOn && layout.hitHeaderWeather(px, py)
                    pressedWeatherInCall = onWeather && call.phase != CallPhase.NONE
                    pressedWeather = onWeather && !pressedWeatherInCall
                    pressedEndRoute = tripShown() && layout.hitEndRoute(px, py)
                    pressedRoutes = tripShown() && layout.hitRoutes(px, py)
                    pressedVoice = tripShown() && layout.hitVoiceToggle(px, py)
                    pressedPlayer = hitPlayer(px, py)
                    if (shown.media == MediaForm.EXPANDED && layout.playersList(idle).contains(px, py)) {
                        playerList.down(py, hitPlayersList(px, py))
                    }
                    // A finger on the turn card is on the card, not on the map under it.
                    mapGesture = !onControl && pressedAlternative == null && pressedVoicePin < 0
                    // The favourites are not drawn during a trip, so they take no presses.
                    if (shown.shows(TileView.FAVORITES) && layout.favoritesList.contains(px, py)) {
                        favoriteList.down(py, layout.hitFavorite(px, py, favoriteList.scroll, favorites.size))
                    }
                    // P7.8, P7.9: the flex tile's buttons or rows, whichever it shows.
                    val flex = shownCard()
                    pressedCallAction = if (flex == FlexSource.CALL) {
                        layout.hitCallAction(px, py, FlexRules.actions(call))
                    } else {
                        null
                    }
                    pressedCallCard = pressedCallAction == null && callReopens() && layout.hitCallCard(px, py)
                    if (notificationsShown() && layout.notificationsList.contains(px, py)) {
                        notificationList.down(py, layout.hitNotification(px, py, notificationList.scroll, notifications.size))
                    }
                    notificationCard.down(hitNotificationCard(px, py))
                    // P10: the weather view and the alert are each one target, the whole tile.
                    val weatherTile = (flex == FlexSource.WEATHER || flex == FlexSource.WEATHER_ALERT) &&
                        layout.flexTile.contains(px, py)
                    pressedWeatherTile = if (weatherTile) flex else null
                    pressedWeatherAlert = if (weatherTile && flex == FlexSource.WEATHER_ALERT) shownAlert(nowMillis)?.id else null
                    // P11.5: the POI card's two buttons and its rows.
                    val card = poiCard
                    if (flex == FlexSource.POI && card != null) {
                        // A notice has Close alone: the primary's place is not a button.
                        pressedPoiCardButton = layout.hitPoiCardButton(px, py)?.takeUnless { it == "primary" && card.notice }
                        pressedPoiRow = if (pressedPoiCardButton == null) layout.hitPoiCardRow(px, py, layout.poiPlacesShown(card.entries.size)) else -1
                        if (layout.flexTile.contains(px, py)) poiCardOpenedAt = nowMillis
                    } else {
                        pressedPoiCardButton = null
                        pressedPoiRow = -1
                    }
                }
            }
            "move" -> {
                favoriteList.move(py, layout.favoriteSlop, layout.favoritesMaxScroll(favorites.size))
                notificationList.move(py, layout.notificationSlop, layout.notificationsMaxScroll(notifications.size))
                val idle = mediaIdle()
                playerList.move(py, layout.favoriteSlop, layout.playersMaxScroll(idle, players.size))
            }
            "up" -> {
                val tile = layout.hitTile(px, py)
                val media = layout.hitMedia(px, py)
                val bubble = layout.hitMapBubble(px, py)
                val zoom = layout.hitZoomBubble(px, py)
                val icon = layout.hitHeaderIcon(px, py)
                val endRoute = tripShown() && layout.hitEndRoute(px, py)
                val routes = tripShown() && layout.hitRoutes(px, py)
                val voice = tripShown() && layout.hitVoiceToggle(px, py)
                val player = hitPlayer(px, py)
                val callAction = if (shownCard() == FlexSource.CALL) layout.hitCallAction(px, py, FlexRules.actions(call)) else null
                val homeAssistant = homeAssistantOn && !onCard(px, py) && layout.hitHomeAssistant(px, py, weatherOn)
                val voiceInput = voiceInputOn && !onCard(px, py) && layout.voiceBubble.contains(px, py)
                val onMapControl = bubble != null || zoom != null || homeAssistant || voiceInput || onCard(px, py) ||
                    hitExpand(px, py) == Pane.MAP
                val alternative = if (!onMapControl) hitAlternative(px, py) else null
                val voicePin = if (!onMapControl) hitVoicePin(px, py) else -1
                val wasHomeAssistant = pressedHomeAssistant
                pressedHomeAssistant = false
                if (homeAssistant && wasHomeAssistant && homeAssistantState != HomeAssistantState.SENDING) {
                    // Press and release on the bubble, as on every button. Sent by the caller
                    // through takeHomeAssistantPress(); shown as sending until it answers.
                    homeAssistantPresses++
                    homeAssistantRequested = true
                    homeAssistantState = HomeAssistantState.SENDING
                    homeAssistantUntil = nowMillis + HOME_ASSISTANT_SENDING_MS
                }
                val wasVoiceInput = pressedVoiceInput
                pressedVoiceInput = false
                if (voiceInput && wasVoiceInput) {
                    // The same rule; the caller starts or steps the conversation through takeVoicePress().
                    voiceInputPresses++
                    voiceInputRequested = true
                }
                val wasVoicePin = pressedVoicePin
                pressedVoicePin = -1
                if (voicePin >= 0 && voicePin == wasVoicePin) {
                    // A pin is its row on the panel: the caller takes it through takeVoicePanelAction().
                    voicePinTaps++
                    voiceAction = VoicePanelAction.Row(voicePin)
                }
                val offer = shownOffer()
                val offerHit = if (offer != null) layout.hitOfferButton(px, py) else null
                val wasOffer = pressedOffer
                pressedOffer = null
                if (offer != null && offerHit != null && offerHit == wasOffer && offer.id == pressedOfferId) {
                    // Press and release on the same target of the same offer. The card is
                    // made whole now; the caller follows the choice through takeOfferAnswer.
                    val take = offerHit == "take"
                    if (take) offersTaken++ else offersKept++
                    offerAnswer = OfferAnswer(offer.id, take)
                    answeredOffer = offer.id
                    // Taking it is a choice of route, as a bubble is: Routes closes with it.
                    if (take && routesOpen) {
                        routesOpen = false
                        routesRequest = false
                    }
                    endOffer()
                }
                val wasAlternative = pressedAlternative
                pressedAlternative = null
                if (alternative != null && alternative == wasAlternative) {
                    // Press and release on the same bubble, as on every button. A route
                    // chosen is what Routes was open for, so it closes and the map follows.
                    alternativePresses++
                    alternativePick = alternative
                    if (routesOpen) closeRoutes()
                }
                val wasEndRoute = pressedEndRoute
                val wasRoutes = pressedRoutes
                val wasVoice = pressedVoice
                val wasPlayer = pressedPlayer
                val wasCallAction = pressedCallAction
                pressedEndRoute = false
                pressedRoutes = false
                pressedVoice = false
                pressedPlayer = -1
                pressedCallAction = null
                if (endRoute && wasEndRoute) {
                    // Press and release on End route, as on every other button. Ended by the
                    // caller through Navigation.clear(); counted here, and nothing else.
                    endRoutePresses++
                    endRouteRequested = true
                }
                if (routes && wasRoutes) {
                    // The same rule. Opens or closes at once, so the map moves on this
                    // frame; the caller asks for the alternatives through takeRoutesRequest().
                    routesPresses++
                    if (routesOpen) closeRoutes() else openRoutes()
                }
                if (voice && wasVoice) {
                    // P8.2: the same rule. Flipped here so the next frame draws it; saved,
                    // spoken and stopped by the caller through takeVoiceToggle().
                    voicePresses++
                    voiceOn = !voiceOn
                    voiceRequested = voiceOn
                }
                if (player >= 0 && player == wasPlayer) resume(players[player])
                val listed = playerList.up(hitPlayersList(px, py))
                if (listed >= 0) resume(players[listed])
                val wasCallCard = pressedCallCard
                pressedCallCard = false
                if (callAction != null && callAction == wasCallAction) {
                    callPress(callAction)
                } else if (callAction == null && wasCallCard && callReopens() && layout.hitCallCard(px, py)) {
                    callReopens++
                    callMinimised = false
                }
                val wasExpand = pressedExpand
                pressedExpand = null
                if (wasExpand != null && hitExpand(px, py) == wasExpand) expandPress(wasExpand)
                poiUp(px, py, nowMillis)
                weatherUp(px, py, nowMillis)
                val wasTile = pressedTile
                val wasMedia = pressedMedia
                val wasBubble = pressedMapBubble
                val wasZoom = pressedZoom
                val wasIcon = pressedHeaderIcon
                pressedTile = -1
                pressedMedia = null
                pressedMapBubble = null
                pressedZoom = null
                pressedHeaderIcon = null
                if (zoom != null && zoom == wasZoom) {
                    // One level a press, and following is left as it was: zooming out to
                    // see the next junction must not cost a recentre press afterwards.
                    zoomPresses++
                    mapControl.zoomBy(if (zoom == "zoom-in") 1 else -1)
                }
                if (icon != null && icon == wasIcon) headerIcon(icon)
                // Press and release must land in the same tile, as on any button: a
                // drag that starts elsewhere and ends here is not a tap on it.
                if (tile >= 0 && tile == wasTile) tileTaps[tile]++
                if (bubble != null && bubble == wasBubble) {
                    mapPresses++
                    when (bubble) {
                        // The driver asked for the vehicle: Routes closes, as a choice would close it.
                        "recentre" -> {
                            if (routesOpen) closeRoutes()
                            mapControl.recentre()
                        }
                        "compass" -> {
                            mapControl.flipOrientation()
                            onMapOrientation(mapControl.orientation)
                        }
                    }
                }
                if (media != null && media == wasMedia) {
                    mediaPresses++
                    dispatch = media
                }
                // Press and release on the same row, as with every other button.
                val place = favoriteList.up(layout.hitFavorite(px, py, favoriteList.scroll, favorites.size))
                if (place >= 0) favoritePick = favorites[place]
                notificationCardUp(px, py)
                val row = notificationList.up(layout.hitNotification(px, py, notificationList.scroll, notifications.size))
                if (row >= 0) {
                    // P7.8: read aloud. The row flashes so the tap is seen to land; the
                    // service hands it to Speaker.read (P8.1), and [reading] keeps it lit. Its
                    // card opens whatever comes of the read.
                    val chosen = notifications[row]
                    readPick = chosen
                    flashKey = chosen.key
                    flashUntil = nowMillis + READ_FLASH_MS
                    notificationCard.open(chosen, readingKey, nowMillis)
                }
            }
            "cancel" -> {
                pressedEndRoute = false
                pressedRoutes = false
                pressedVoice = false
                pressedPlayer = -1
                pressedTile = -1
                pressedMedia = null
                pressedMapBubble = null
                pressedZoom = null
                pressedHeaderIcon = null
                pressedCallAction = null
                pressedAlternative = null
                pressedOffer = null
                pressedWeather = false
                pressedWeatherInCall = false
                pressedWeatherTile = null
                pressedWeatherAlert = null
                pressedPoiButton = null
                pressedPoiMarker = null
                pressedPoiCardButton = null
                pressedPoiRow = -1
                pressedHomeAssistant = false
                pressedVoiceInput = false
                pressedVoicePin = -1
                pressedExpand = null
                pressedCallCard = false
                playerList.cancel()
                favoriteList.cancel()
                notificationList.cancel()
                notificationCard.cancel()
            }
        }
        if (mapGesture) mapControl.touch(action, pointers, layout.map, nowMillis)
        if (action == "up" || action == "cancel") mapGesture = false
        return dispatch
    }

    /** Asks for [player] to be resumed, from any of the media pane's lists. */
    private fun resume(player: Player) {
        resumePresses++
        resumePick = player
        resumePending = player.key
        if (resumeFailed == player.key) resumeFailed = null
    }

    /**
     * The player under a point in the idle pane's own rows or the strip's Resume, or -1. The
     * expanded pane's list scrolls, so a press on it is [playerList]'s to follow.
     */
    private fun hitPlayer(px: Int, py: Int): Int = when {
        !mediaIdle() -> -1
        layout.arrangement.media == MediaForm.STRIP -> if (players.isNotEmpty() && layout.stripResume.contains(px, py)) 0 else -1
        layout.arrangement.media == MediaForm.EXPANDED -> -1
        else -> layout.hitPlayer(px, py, players.size, !mediaAccess)
    }

    private fun hitPlayersList(px: Int, py: Int): Int {
        if (layout.arrangement.media != MediaForm.EXPANDED) return -1
        val idle = mediaIdle()
        return layout.hitListRow(layout.playersList(idle), layout.playersRowHeight(idle), px, py, playerList.scroll, players.size)
    }

    // --- Which panes are shown ----------------------------------------------------------

    /**
     * Brings the panes up to date with what there is to show, unless a finger is on the glass:
     * then the change waits for the last one to lift, so nothing moves under it. Every frame
     * starts here ([mapCamera]) and so does every press, which must meet the panes as they are.
     */
    private fun settle(nowMillis: Long) {
        idleSince = if (mediaIdle()) idleSince ?: nowMillis else null
        if (touching) return
        val offerWaited = trafficDisplay.offer?.takeIf { it.id == waitingOffer && it.id != answeredOffer }
        waitingOffer = null
        laneGuidance = laneGuidanceWanted
        settledCard = cardKey(nowMillis)
        val next = PaneRules.arrange(
            PaneState(
                settings = panes,
                route = upcomingTurn != null,
                favoritesEmpty = favorites.isEmpty(),
                notificationsEmpty = notificationsPaused || notifications.isEmpty(),
                mediaIdle = idleSince?.let { nowMillis - it >= PaneRules.IDLE_MS } ?: false,
                card = wantedCard(nowMillis),
                expanded = expanded?.takeIf { settledCard == null || settledCard == expandedOver },
                callPopup = callPopupWanted(),
                keypad = keypadOpen,
                voicePanel = voiceContent != null,
            ),
        )
        // Its list has lost its place, to another card or the trip panel. Under a pane the driver
        // expanded it only waits, for its own time.
        if (next.expanded == null && !next.shows(TileView.NOTIFICATION_CARD)) notificationCard.close()
        if (next != layout.arrangement) paneChanges++
        val arranged = layout.arranged(next).withMapSide(mapOnLeft).withTextFloor(textFloor)
        val updated = arranged.withLaneRow(lanesFitting(arranged) != null)
        if (updated !== layout) adopt(updated)
        offerWaited?.let(::beginOffer)
        guard.show(pressRegions(nowMillis), nowMillis)
    }

    /** Takes [updated] as the layout, with every list's scroll and a framed map brought to its new size. */
    private fun adopt(updated: DashboardLayout) {
        // A framed map is framed under the turn card, so a taller card moves it as well.
        val mapMoved = updated.map != layout.map || updated.laneRow != layout.laneRow
        layout = updated
        poiCard?.let { poiSelected = minOf(poiSelected, maxOf(0, updated.poiPlacesShown(it.entries.size) - 1)) }
        favoriteList.replaced(updated.favoritesMaxScroll(favorites.size))
        notificationList.replaced(updated.notificationsMaxScroll(notifications.size))
        playerList.replaced(updated.playersMaxScroll(mediaIdle(), players.size))
        if (mapMoved && mapControl.fitted) {
            if (voiceFitted) frameVoicePins() else overview()
        }
    }

    /** What can be pressed now, for [PressGuard]: a pop-up covers the panes under it. */
    private fun pressRegions(nowMillis: Long): List<PressGuard.Region> {
        val shown = layout.arrangement
        val regions = ArrayList<PressGuard.Region>()
        regions += PressGuard.Region("map", layout.map)
        shownOffer()?.let { regions += PressGuard.Region("offer", layout.offerCard, "${it.id}") }
        regions += PressGuard.Region("poi-buttons", layout.poiButtonRow(belowCards()))
        when {
            shown.voicePanel -> regions += PressGuard.Region("voice", layout.voicePanel)
            shown.keypad -> regions += PressGuard.Region("keypad", layout.keypad)
            shown.callPopup -> regions += PressGuard.Region("call", layout.callPopup.box, FlexRules.actions(call).joinToString())
            else -> {
                regions += PressGuard.Region("map-expand", layout.mapExpand)
                regions += PressGuard.Region("media", layout.media, "${shown.media}${mediaIdle()}")
                shown.tiles.forEachIndexed { index, view ->
                    val key = when (view?.card) {
                        null -> ""
                        FlexSource.CALL -> FlexRules.actions(call).joinToString()
                        FlexSource.NOTIFICATION_CARD -> notificationCard.item?.key + notificationCardActions()
                        else -> cardKey(nowMillis).orEmpty()
                    }
                    if (view != null) regions += PressGuard.Region("tile", layout.tiles[index], "$view$key")
                }
            }
        }
        return regions
    }

    /** The card that has a claim on a tile now, highest first, or null. */
    private fun wantedCard(nowMillis: Long): TileView? = TileView.card(cardSource(nowMillis))

    /** [FlexRules.source] for what a tile's own content does not already show. */
    private fun cardSource(nowMillis: Long): FlexSource {
        // With the pop-up on, a call is on it until minimised, and one that has ended closes with it.
        val onTile = if (panes.callPopup && !callMinimised) CallState.NONE else call
        return FlexRules.source(
            onTile, notificationsPaused, notifications.size, weatherOn && weatherOpen,
            shownAlert(nowMillis) != null, poiCard != null, notificationCard.isOpen,
        )
    }

    /** Which card [wantedCard] is, so that a new one is told from the one the driver expanded a pane over. */
    private fun cardKey(nowMillis: Long): String? = when (wantedCard(nowMillis)) {
        TileView.CALL_CARD -> "call $callsShown"
        TileView.POI_CARD -> "poi $poiCardsShown"
        TileView.WEATHER_CARD -> "weather $weatherOpens"
        TileView.ALERT_CARD -> "alert ${shownAlert(nowMillis)?.id}"
        else -> null
    }

    private fun callPopupWanted(): Boolean =
        panes.callPopup && !callMinimised && call.phase != CallPhase.NONE && call.phase != CallPhase.ENDED

    /** The minimised card opens the pop-up again, while there is a call to show on it. */
    private fun callReopens(): Boolean =
        panes.callPopup && callMinimised && shownCard() == FlexSource.CALL && call.phase != CallPhase.ENDED && call.phase != CallPhase.NONE

    /** The card on a tile now, which a finger may be holding there after its reason has gone. */
    private fun shownCard(): FlexSource? = layout.arrangement.card

    private fun notificationsShown(): Boolean =
        layout.arrangement.shows(TileView.NOTIFICATIONS) && !notificationsPaused && notifications.isNotEmpty()

    private fun tripShown(): Boolean = upcomingTurn != null && layout.arrangement.shows(TileView.TRIP)

    /** The expand button at a point, by the pane it is on, or null. */
    private fun hitExpand(px: Int, py: Int): Pane? {
        // A pop-up shows the normal layout, so expanding anything would do nothing until it closed.
        if (layout.arrangement.popup) return null
        if (layout.mapExpand.contains(px, py)) return Pane.MAP
        return when {
            layout.mediaExpand(mediaIdle())?.contains(px, py) == true -> Pane.MEDIA
            layout.tripExpand(layout.arrangement.shows(TileView.TRIP))?.contains(px, py) == true -> Pane.TRIP
            else -> null
        }
    }

    /** Expands [pane], over the card the driver has seen if there is one, or puts it back. */
    private fun expandPress(pane: Pane) {
        expandPresses[pane.ordinal]++
        expanded = if (layout.arrangement.expanded == pane) null else pane
        expandedOver = settledCard
    }

    /**
     * A finger on the call pop-up, as on the voice panel: a button acts only on a press and
     * release on it, and nothing under the pop-up is a target.
     */
    private fun callPopupTouch(action: String, px: Int, py: Int) {
        val hit = layout.hitCallPopup(px, py, FlexRules.actions(call))
        when (action) {
            "down" -> {
                callGesture = true
                pressedCallAction = hit
            }
            "up", "cancel" -> {
                val was = pressedCallAction
                callGesture = false
                pressedCallAction = null
                if (action == "cancel" || hit == null || hit != was) return
                if (hit == DashboardLayout.MINIMISE) {
                    callMinimises++
                    callMinimised = true
                } else {
                    callPress(hit)
                }
            }
        }
    }

    /**
     * A finger on the open keypad (P7.9). The tone starts when a key is pressed and stops
     * when the finger lifts or the press is cancelled, wherever it has slid to, so a held
     * key is a held tone, as on a real keypad. The echo strip takes the key only on a
     * press and release on that same key, the rule every button here follows.
     */
    private fun keypadTouch(action: String, px: Int, py: Int) {
        when (action) {
            "down" -> {
                keypadGesture = true
                pressedKeypadClose = layout.keypadClose.contains(px, py)
                pressedKey = layout.hitKeypadKey(px, py)
                if (pressedKey >= 0) {
                    if (toneOn) callActions.add(CallAction(CallActionKind.KEY_UP))
                    callActions.add(CallAction(CallActionKind.KEY_DOWN, FlexRules.KEYPAD_KEYS[pressedKey]))
                    toneOn = true
                }
            }
            "up" -> {
                if (toneOn) callActions.add(CallAction(CallActionKind.KEY_UP))
                toneOn = false
                val key = layout.hitKeypadKey(px, py)
                if (pressedKey >= 0 && key == pressedKey) {
                    keypadPresses++
                    keypadEcho.append(FlexRules.KEYPAD_KEYS[key])
                    if (keypadEcho.length > ECHO_MAX) keypadEcho.delete(0, keypadEcho.length - ECHO_MAX)
                }
                val close = pressedKeypadClose && layout.keypadClose.contains(px, py)
                keypadGesture = false
                pressedKey = -1
                pressedKeypadClose = false
                if (close) {
                    keypadCloses++
                    closeKeypad()
                }
            }
            "cancel" -> {
                if (toneOn) callActions.add(CallAction(CallActionKind.KEY_UP))
                toneOn = false
                keypadGesture = false
                pressedKey = -1
                pressedKeypadClose = false
            }
        }
    }

    /**
     * A finger on the open voice panel, as on the keypad: a row or a button acts only on a
     * press and release on that same target, queued for [takeVoicePanelAction]. The primary
     * button is a target only while the panel shows one.
     */
    private fun voicePanelTouch(action: String, px: Int, py: Int) {
        val content = voiceContent
        when (action) {
            "down" -> {
                voiceGesture = true
                pressedVoiceButton = content?.let { voicePanelButtonAt(it, px, py) }
                pressedVoiceRow = if (content != null && pressedVoiceButton == null) {
                    layout.hitVoicePanelRow(px, py, content.rows.size)
                } else {
                    -1
                }
            }
            "up" -> {
                if (content != null) {
                    val button = voicePanelButtonAt(content, px, py)
                    val row = if (button == null) layout.hitVoicePanelRow(px, py, content.rows.size) else -1
                    if (button != null && button == pressedVoiceButton) {
                        voicePanelTaps++
                        voiceAction = if (button == "primary") VoicePanelAction.Primary else VoicePanelAction.Cancel
                    } else if (row >= 0 && row == pressedVoiceRow) {
                        voicePanelTaps++
                        voiceAction = VoicePanelAction.Row(row)
                    }
                }
                voiceGesture = false
                pressedVoiceRow = -1
                pressedVoiceButton = null
            }
            "cancel" -> {
                voiceGesture = false
                pressedVoiceRow = -1
                pressedVoiceButton = null
            }
        }
    }

    /** The panel button at a point, leaving out the primary while [content] has none. */
    private fun voicePanelButtonAt(content: VoicePanelContent, px: Int, py: Int): String? =
        layout.hitVoicePanelButton(px, py)?.takeUnless { it == "primary" && content.primary == null }

    /**
     * A completed press on the call card: queued for the service, which sends it to
     * [CallControl]. Mute asks for the opposite of what is drawn, and what is drawn comes
     * back from Telecom, so a mute pressed on the phone or the truck shows here too.
     */
    private fun callPress(action: String) {
        when (action) {
            "answer" -> {
                answerPresses++
                callActions.add(CallAction(CallActionKind.ANSWER))
            }
            "decline" -> {
                declinePresses++
                callActions.add(CallAction(CallActionKind.DECLINE))
            }
            "hang-up" -> {
                hangUpPresses++
                callActions.add(CallAction(CallActionKind.HANG_UP))
            }
            "mute" -> {
                mutePresses++
                callActions.add(CallAction(if (call.muted) CallActionKind.UNMUTE else CallActionKind.MUTE))
            }
            "keypad" -> if (call.canDial) {
                keypadOpens++
                keypadOpen = true
            }
        }
    }

    /**
     * P10: a finger lifted. Press and release on the same target, as for every button: the
     * header item opens or closes the view, except during a call, when it only counts; the
     * open view closes on a tap; the alert is dismissed for the session.
     */
    private fun weatherUp(px: Int, py: Int, nowMillis: Long) {
        val onWeather = weatherOn && layout.hitHeaderWeather(px, py)
        val wasWeather = pressedWeather
        val wasInCall = pressedWeatherInCall
        val wasTile = pressedWeatherTile
        val wasAlert = pressedWeatherAlert
        pressedWeather = false
        pressedWeatherInCall = false
        pressedWeatherTile = null
        pressedWeatherAlert = null
        if (onWeather && wasInCall) {
            weatherTapsInCall++
        } else if (onWeather && wasWeather) {
            if (call.phase != CallPhase.NONE) {
                weatherTapsInCall++
            } else if (weatherOpen) {
                weatherOpen = false
                weatherClosesTap++
            } else if (!layout.arrangement.shows(TileView.WEATHER) || layout.arrangement.popup) {
                // A Weather tile on the screen already shows it. One that is chosen but covered, by
                // the trip panel, a card, a pop-up or an expanded pane, does not.
                weatherOpen = true
                weatherOpenedAt = nowMillis
                weatherOpens++
                // P11.5: one tapped view at a time in the tile.
                closePoiCard()
                yieldNotificationCard(nowMillis)
            }
        }
        if (wasTile == null || !layout.flexTile.contains(px, py) || shownCard() != wasTile) return
        when (wasTile) {
            FlexSource.WEATHER -> {
                weatherOpen = false
                weatherClosesView++
            }
            FlexSource.WEATHER_ALERT -> {
                val shown = shownAlert(nowMillis)
                if (shown != null && shown.id == wasAlert) {
                    dismissedAlerts += shown.id
                    alertsDismissed++
                }
            }
            else -> Unit
        }
    }

    /**
     * P11.5: a finger lifted. Press and release on the same target, as for every button: a
     * POI button flips; a marker opens its card, if the press stayed put and was not a long
     * press (that stays the map's: a destination where the finger was); the card's Go or
     * Close, or a row, which chooses that place.
     */
    private fun poiUp(px: Int, py: Int, nowMillis: Long) {
        val wasButton = pressedPoiButton
        val wasMarker = pressedPoiMarker
        val wasCardButton = pressedPoiCardButton
        val wasRow = pressedPoiRow
        pressedPoiButton = null
        pressedPoiMarker = null
        pressedPoiCardButton = null
        pressedPoiRow = -1
        if (wasButton != null && layout.hitPoiButton(px, py, belowCards()) == wasButton) {
            poiButtonPresses[wasButton.ordinal]++
            val on = poiKinds.add(wasButton)
            if (!on) poiKinds.remove(wasButton)
            poiToggles += wasButton to on
        }
        if (wasMarker != null) {
            val still = Math.abs(px - poiDownX) <= POI_TAP_SLOP && Math.abs(py - poiDownY) <= POI_TAP_SLOP
            val pile = hitPoiMarkers(px, py)
            if (still && nowMillis - poiDownAt < MapControl.LONG_PRESS_MS && pile.firstOrNull() === wasMarker) {
                poiTaps++
                // One place, or up to three piled under the finger, nearest first.
                val places = pile.take(PoiCardContent.MAX_ENTRIES)
                val kinds = places.map { it.kind }.toSet()
                val label = words[if (kinds.size == 1) PoiRules.cardLabel(kinds.first()) else DashboardWord.TILE_PLACES]
                showPoiCard(PoiCardContent(label, places.map { PoiEntry(it) }), nowMillis)
            }
        }
        val card = poiCard ?: return
        if (shownCard() != FlexSource.POI) return
        val button = layout.hitPoiCardButton(px, py)
        if (button != null && button == wasCardButton) {
            when (button) {
                "primary" -> if (!card.notice) {
                    poiPrimaryPresses++
                    poiAction = PoiAction(card.entries[poiSelected.coerceIn(0, card.entries.size - 1)], card.primary, card.tag)
                    closePoiCard()
                }
                "close" -> {
                    poiClosePresses++
                    closePoiCard()
                }
            }
            return
        }
        val row = layout.hitPoiCardRow(px, py, layout.poiPlacesShown(card.entries.size))
        if (row >= 0 && row == wasRow) {
            poiRowPicks++
            poiSelected = row
        }
    }

    /** P10: the alert the tile would show now, or null. */
    private fun shownAlert(nowMillis: Long): WeatherAlert? {
        if (!weatherOn) return null
        val reading = weatherState.reading ?: return null
        return WeatherRules.qualifying(reading.data.alerts, nowMillis, alertLevel, dismissedAlerts).firstOrNull()
    }

    /** What the flex tile shows now: the card on it, else the notifications or their quiet state. */
    private fun flexSource(): FlexSource =
        shownCard() ?: if (notificationsPaused || notifications.isEmpty()) FlexSource.EMPTY else FlexSource.NOTIFICATIONS

    /** The single-pointer form, for a caller that has nothing to pinch with. */
    @Synchronized
    @JvmOverloads
    fun touch(action: String, px: Int, py: Int, nowMillis: Long = System.currentTimeMillis()): String? =
        touch(action, listOf(TouchPoint(0, px, py)), nowMillis)

    /**
     * A completed press on a header icon. Each hands its new value out to be saved, as
     * the compass does, so the choice carries into the next session and the phone's
     * settings screen shows it.
     */
    private fun headerIcon(action: String) {
        when (action) {
            "pause" -> {
                pausePresses++
                notificationsPaused = !notificationsPaused
                yieldNotificationCard()
                saves.notificationsPaused(notificationsPaused)
            }
            "day-night" -> {
                dayNightPresses++
                dayNight = dayNight.next()
                saves.dayNight(dayNight)
                noteResolved()
            }
        }
    }

    /** The place a long press on the map picked as a destination, once, or null. */
    @Synchronized
    fun takeMapPick(): Pair<Double, Double>? = mapControl.takePick()

    /** The vehicle's own fix, or null: where a route starts while projecting (P6.4). */
    @Synchronized
    fun vehiclePosition(): Pair<Double, Double>? = vehicle.position()

    /**
     * The speed spoken prompts are timed by (P8), metres a second: the head
     * unit's `car_speed`, else its `gps_speed`, each only at a scale the drive so far
     * supports ([ScaleEvidence]), else the phone's own, else null. Never reported.
     */
    @Synchronized
    fun guidanceSpeed(): Double? = vehicle.speed() ?: phone.speedMetresPerSecond

    /** The head unit's `car_speed` alone, metres a second at the scale the drive supports, or null. Never reported. */
    @Synchronized
    fun carSpeed(): Double? = vehicle.ownSpeed()

    /**
     * Resolves the position source and produces the next frame's values.
     *
     * The vehicle wins when it has a fix, because it needs no Android location
     * permission and is the source P5.2 measured; the phone is the fallback. Speed and
     * bearing are resolved independently of position: this head unit populates GPS but
     * its bearing scale is inferred rather than measured, so a phone bearing is
     * preferred over a vehicle bearing that no candidate scale could bring into range.
     */
    @Synchronized
    fun nextFrame(nowMillis: Long): Snapshot {
        frames++
        lastNowMillis = nowMillis
        roadLimitShown = roadLimit?.invoke()
        // P10: an untouched weather view closes by itself.
        if (weatherOpen && nowMillis - weatherOpenedAt >= WeatherRules.VIEW_TIMEOUT_MS) {
            weatherOpen = false
            weatherClosesTimeout++
        }
        // P11.5: an untouched POI card closes by itself, so it never hides the tile for a drive.
        if (poiCard != null && nowMillis - poiCardOpenedAt >= POI_CARD_TIMEOUT_MS) {
            closePoiCard()
            poiCardTimeouts++
        }
        notificationCard.tick(nowMillis)
        settle(nowMillis)
        val shownPanes = layout.arrangement
        val vehiclePosition = vehicle.position()
        val phonePosition = phone.latitude?.let { lat -> phone.longitude?.let { lat to it } }
        val source = when {
            vehiclePosition != null -> PositionSource.VEHICLE
            phonePosition != null -> PositionSource.PHONE
            else -> PositionSource.NONE
        }
        val bearing = resolvedBearing()
        val vehicleSpeed = (vehicle.carSpeed ?: vehicle.gpsSpeed)?.takeIf { it.validated }
        val speed = vehicleSpeed?.value ?: phone.speedMetresPerSecond
        moving = when {
            speed == null -> false
            moving -> speed >= ARROW_OFF_MPS
            else -> speed > ARROW_ON_MPS
        }
        // The bearing is against north and the pane's top is at the map's rotation, so
        // the arrow turns by the difference; in direction-of-travel-up that is straight up.
        val arrow = if (moving) bearing?.let { Math.round(wrapDegrees(it - mapControl.rotation)).toInt() } else null
        val idle = mediaIdle()
        if (resumeFailed != null && nowMillis >= resumeFailedUntil) resumeFailed = null
        // A result fades back to the plain bubble; a press never answered stops showing as sending.
        if (homeAssistantState != HomeAssistantState.IDLE && nowMillis >= homeAssistantUntil) {
            homeAssistantState = HomeAssistantState.IDLE
        }
        playerRows = when {
            !idle || shownPanes.media == MediaForm.HIDDEN -> 0
            shownPanes.media == MediaForm.STRIP -> minOf(players.size, 1)
            else -> minOf(players.size, layout.playerRows)
        }
        playerRowsMax = maxOf(playerRowsMax, playerRows)
        val flex = flexSource()
        val callShown = shownPanes.callPopup || flex == FlexSource.CALL
        if (flashKey != null && nowMillis >= flashUntil) flashKey = null
        val weatherFix = followPosition()
        val weatherView = if (shownPanes.shows(TileView.WEATHER) && !weatherOn) {
            WeatherPanel(status = words[DashboardWord.WEATHER_OFF], temperature = words[DashboardWord.NO_FIGURE])
        } else if (flex == FlexSource.WEATHER || shownPanes.shows(TileView.WEATHER)) {
            WeatherDisplay.panel(weatherState, words, nowMillis, weatherFix, zone, pressedWeatherTile == FlexSource.WEATHER, clockFormat)
        } else {
            null
        }
        val weatherAlert = if (flex == FlexSource.WEATHER_ALERT) {
            WeatherDisplay.alert(
                weatherState, words, nowMillis, weatherFix, zone, alertLevel, dismissedAlerts,
                pressedWeatherTile == FlexSource.WEATHER_ALERT, clockFormat,
            )?.also { shownAlerts += it.id }
        } else {
            null
        }
        if ((weatherView != null || weatherAlert != null) && weatherState.reading?.let { WeatherText.farKm(it.place, weatherFix) } != null) {
            weatherFar = true
        }
        val limit = speedLimit()
        val moving = movingBubbles()
        val shown = if (notificationsShown()) notifications else emptyList()
        notificationsShownMax = maxOf(notificationsShownMax, minOf(shown.size, layout.notificationRowsShown))
        return Snapshot(
            frame = frames,
            words = words,
            clock = clockFormat.clock(nowMillis, zone),
            vehicle = vehicle,
            phone = phone,
            source = source,
            bearing = bearing,
            speed = speed,
            speedUnit = speedUnit,
            nowPlaying = nowPlaying,
            title = title,
            artist = artist,
            artKey = artKey,
            playing = playing,
            mediaProgress = if (idle) null else MediaProgress.at(mediaPositionMs, mediaDurationMs, mediaPositionAt, playing, nowMillis)
                ?.also { mediaProgressFrames++ },
            transport = TransportWords.last(lastTransport, transports, words),
            restriction = restriction,
            pressedTile = pressedTile,
            pressedMedia = pressedMedia,
            pressedMapBubble = pressedMapBubble,
            mapStatus = mapStatus,
            mapOrientation = mapControl.orientation,
            mapFollowing = mapControl.following,
            mapRotation = Math.round(mapControl.rotation),
            mapMarker = mapControl.marker(layout.map, followPosition()),
            alternativeBubbles = moving.alternatives.also { if (it.isNotEmpty()) alternativeBubbleFrames++ },
            mapArrow = arrow,
            tileTaps = tileTaps.toList(),
            favorites = favorites,
            favoritesScroll = favoriteList.scroll,
            pressedFavorite = favoriteList.pressed,
            recentFavorite = recentFavorite,
            turnCard = turnCard(),
            trip = tripPanel(nowMillis),
            night = resolveNight(dayNight, headUnitNight, rememberedNight),
            dayNight = dayNight,
            markerColour = markerColour,
            diagnostics = diagnostics,
            notificationsPaused = notificationsPaused,
            pressedHeaderIcon = pressedHeaderIcon,
            pressedZoom = pressedZoom,
            scaleInferred = scaleInferred(vehicle),
            players = players,
            mediaIdle = idle,
            mediaAccess = mediaAccess,
            pressedPlayer = if (shownPanes.media == MediaForm.EXPANDED) playerList.pressed else pressedPlayer,
            resumePending = resumePending,
            resumeFailed = resumeFailed,
            flex = flex,
            flexLabel = poiCard?.label?.takeIf { flex == FlexSource.POI } ?: words[FlexRules.label(flex, call)],
            notifications = shown,
            notificationsScroll = notificationList.scroll,
            pressedNotification = notificationList.pressed,
            notificationCard = if (flex == FlexSource.NOTIFICATION_CARD) {
                notificationCard.item?.let { NotificationCardView(it, notificationCardActions(), notificationCard.pressed) }
            } else {
                null
            },
            flashNotification = flashKey ?: readingKey,
            call = if (callShown) call else CallState.NONE,
            callDuration = if (callShown) FlexRules.duration(call, nowMillis) else null,
            callActions = if (callShown) FlexRules.actions(call) else emptyList(),
            pressedCallAction = pressedCallAction,
            keypadOpen = keypadOpen && shownPanes.keypad,
            keypadEcho = keypadEcho.toString(),
            pressedKey = pressedKey,
            pressedKeypadClose = pressedKeypadClose,
            trafficAttributed = trafficDisplay.attributed.also { if (it) attributedFrames++ },
            trafficCredit = trafficDisplay.attribution,
            offer = shownOffer()?.let { OfferCard(it.id, it.label(words), it.reasonText(words), pressedOffer) },
            weatherHeader = if (weatherOn) {
                WeatherDisplay.header(weatherState, words, nowMillis, alertLevel, pressedWeather, layout::headerWeatherText)
            } else {
                null
            },
            weatherView = weatherView,
            weatherAlert = weatherAlert,
            poiButtons = PoiButtons(poiKinds(), pressedPoiButton, belowCards()),
            poiCard = if (flex == FlexSource.POI) poiCardView(nowMillis) else null,
            homeAssistant = if (homeAssistantOn) HomeAssistantButton(pressedHomeAssistant, homeAssistantState) else null,
            voiceButton = if (voiceInputOn) VoiceButton(pressedVoiceInput, voiceContent != null) else null,
            voicePanel = voiceContent?.takeIf { shownPanes.voicePanel }?.let { VoicePanelView(it, pressedVoiceRow, pressedVoiceButton) },
            voicePins = moving.voicePins.also { if (it.size > voicePinsMax) voicePinsMax = it.size },
            speedLimit = speedLimitSign(),
            overLimit = limit != null && speed != null && speedLimitSettings.margin.isOver(speedUnit.whole(speed), limit),
            layout = layout,
            album = album,
            playerApp = playerApp,
            playersScroll = playerList.scroll,
            drive = if (shownPanes.shows(TileView.DRIVE)) drive.panel(vehicle, speedUnit, words) else null,
            pressedExpand = pressedExpand,
            callReopens = callReopens(),
        )
    }

    /** The limit now, in the driver's unit: the route's own while the vehicle is on it, "none" included, else the road's. */
    private fun speedLimit(): Int? {
        if (!speedLimitSettings.shown) return null
        val turn = upcomingTurn
        val limit = if (turn != null && turn.onRoute) turn.limit else roadLimitShown
        return limit?.shownIn(speedUnit)
    }

    /** The badge to show now: none while an offer is up (James, 24 December 2026), though the header's tint goes on. */
    private fun speedLimitSign(): SpeedLimitSign? =
        if (shownOffer() != null) null else speedLimit()?.let { SpeedLimitSign.of(layout, it, speedUnit, belowCards(), words) }

    /** The position the map should follow, or null when nothing has a fix. */
    @Synchronized
    fun followPosition(): Pair<Double, Double>? =
        vehicle.position() ?: phone.latitude?.let { lat -> phone.longitude?.let { lat to it } }

    /**
     * Where to put the map for the next frame, or null when there is nothing to show.
     *
     * Called before [nextFrame] so the pane and the chrome drawn over it agree about
     * where the map is looking: the vehicle marker's pixel is worked out against the
     * camera this returns.
     */
    @Synchronized
    @JvmOverloads
    fun mapCamera(nowMillis: Long = System.currentTimeMillis()): MapCamera? {
        settle(nowMillis)
        // Adaptive zoom eases the scale first, so the camera and the marker under it agree.
        mapControl.adapt(adaptiveZoom.level(guidanceSpeed(), nowMillis), adaptiveZoom.settings.glideMillis.toLong(), nowMillis)
        return mapControl.camera(followPosition(), resolvedBearing(), if (turnCard() != null) layout.markerBelow else 0)
    }

    /**
     * The turn card for the route as guidance last described it (P7.4), or null: no
     * route, or a route with no fix on it yet, which has nothing honest to put on a card.
     */
    private fun turnCard(): TurnCard? {
        val turn = upcomingTurn ?: return null
        return when (turn.state) {
            TurnState.WAITING -> null
            // The street on its own line, and the instruction when the map
            // names none: "Turn left" says more than an empty line under a left arrow.
            TurnState.GUIDED -> TurnCard(
                turn.maneuver, turn.exit, turn.metres?.let { speedUnit.distance(it, words) }, turn.street ?: turn.text,
                // Only in the row the layout has made for them: under a finger that waits ([settle]).
                if (layout.laneRow) lanesFitting(layout) else null,
            )
            else -> TurnCard(
                turn.maneuver, turn.exit, null, turn.state.word?.let { words[it] }.orEmpty(), rerouting = turn.state == TurnState.REROUTING,
            )
        }
    }

    /** The lanes to show on the turn card in [on], or null: none near, the setting off, or too many to read. */
    private fun lanesFitting(on: DashboardLayout): List<Lane>? =
        upcomingTurn?.lanes?.takeIf { laneGuidance && on.laneRowFits(it.size, shownOffer() != null) }

    /**
     * The trip panel (P7.4), or null with no route. The arrival time is [nowMillis] plus
     * the router's own time to the destination from the last fix, so a parked vehicle's
     * arrival slips as the clock runs, as it should; all of it is in whole minutes and
     * rounded distances, so the chrome repaints about once a minute, not every frame.
     */
    private fun tripPanel(nowMillis: Long): TripPanel? {
        val turn = upcomingTurn ?: return null
        val arrived = turn.state == TurnState.ARRIVED
        val rerouting = turn.state == TurnState.REROUTING
        val searching = turn.state.searching
        val seconds = turn.destinationSeconds.takeUnless { arrived || rerouting || searching }
        val metres = turn.destinationMetres.takeUnless { arrived || rerouting || searching }
        return TripPanel(
            // Rounded to the nearest minute, as the time remaining is: truncated, the first
            // lab frame said "15:23" beside "9 min" at 15:15.
            arrival = seconds?.let {
                clockFormat.time(nowMillis + it.coerceAtLeast(0) * 1000L + 30_000L, zone)
            },
            remaining = seconds?.let { StatusText.duration(it, words) },
            distance = metres?.let { speedUnit.distance(it, words) },
            later = if (arrived || rerouting || searching) {
                emptyList()
            } else {
                turn.later.take(layout.tripLaterCount).map {
                    TripStep(it.maneuver.type, it.maneuver.exit, speedUnit.distance(it.metres, words), it.maneuver.instruction)
                }
            },
            arrived = arrived,
            rerouting = rerouting,
            searching = searching,
            noMap = turn.state == TurnState.NO_MAP,
            trackOnly = turn.state == TurnState.TRACK_ONLY,
            endPressed = pressedEndRoute,
            voiceOn = voiceOn,
            voiceWarning = !speechAvailable,
            voicePressed = pressedVoice,
            traffic = if (seconds == null) null else trafficDelayLabel(trafficDisplay.delaySeconds, words),
            routesOpen = routesOpen,
            routesPressed = pressedRoutes,
            routesStatus = when {
                !routesOpen -> null
                routesFinding -> words[DashboardWord.ROUTES_FINDING]
                alternatives.isNotEmpty() -> words[DashboardWord.ROUTES_PICK]
                else -> words[DashboardWord.ROUTES_NONE]
            },
            routesToPick = routesOpen && !routesFinding && alternatives.isNotEmpty(),
        )
    }

    /**
     * Direction of travel from whichever source is trusted, or null.
     *
     * The vehicle's own bearing wins when a candidate scale brought it into range; this
     * head unit populates the field but the scale behind it was inferred rather than
     * measured, so an unvalidated one gives way to the phone's.
     */
    @Synchronized
    private fun resolvedBearing(): Double? =
        vehicle.bearing?.takeIf { it.validated }?.value ?: phone.bearingDegrees

    /**
     * `key=value` lines for the session report (spec §10).
     *
     * No latitude or longitude, and no track text: position is vehicle-identifying and
     * the now-playing line is the operator's listening history. What is recorded is
     * which source won and whether its scale had to be inferred, because that is the
     * open question this slice exists to answer.
     */
    @Synchronized
    fun report(): String =
        "dashboard_token=$token\n" +
            "dashboard_layout=$layout\n" +
            "dashboard_frames=$frames dashboard_touches=$touches " +
            "dashboard_tile_taps=${tileTaps.joinToString(",")} " +
            "dashboard_media_presses=$mediaPresses dashboard_map_presses=$mapPresses " +
                "dashboard_alternative_presses=$alternativePresses dashboard_alternatives=${alternatives.size} " +
                "dashboard_alternative_bubble_frames=$alternativeBubbleFrames " +
            "dashboard_zoom_presses=$zoomPresses " +
            "dashboard_transport=$transports " +
            "dashboard_album_art=${artKey != null} " +
            "dashboard_last_transport=$lastTransport\n" +
            "dashboard_position_source=${
                (vehicle.position()?.let { PositionSource.VEHICLE }
                    ?: phone.latitude?.let { PositionSource.PHONE }
                    ?: PositionSource.NONE).label
            } " +
            "dashboard_vehicle_events=$vehicleEvents " +
            "dashboard_vehicle_fix=${vehicle.position() != null} " +
            "dashboard_phone_fix=${phone.latitude != null} " +
            "dashboard_phone_location_enabled=${phone.locationEnabled}\n" +
            "dashboard_bearing_divisor=${vehicle.bearing?.divisor ?: "-"} " +
            "dashboard_bearing_validated=${vehicle.bearing?.validated ?: "-"} " +
            "dashboard_car_speed_divisor=${vehicle.carSpeed?.divisor ?: "-"} " +
            "dashboard_car_speed_validated=${vehicle.carSpeed?.validated ?: "-"} " +
            "dashboard_speed_unit=${speedUnit.label} " +
            "dashboard_gear=${vehicle.gearName()} " +
            "dashboard_satellites=${vehicle.satellitesUsed ?: "-"}/${vehicle.satelliteCount ?: "-"}\n" +
            "dashboard_map=$mapStatus\n" +
            // P7.6: the head unit's own word, recorded as it came, beside what was drawn.
            "dashboard_day_night=${dayNight.key} " +
            "dashboard_night=${resolveNight(dayNight, headUnitNight, rememberedNight)} " +
            "dashboard_head_unit_night=${headUnitNight ?: "-"} " +
            "dashboard_remembered_night=${rememberedNight ?: "-"} " +
            "dashboard_night_events=$nightEvents dashboard_night_changes=$nightChanges " +
            "dashboard_day_night_presses=$dayNightPresses\n" +
            // P7.2, P7.3: the display choices, and the pause. Counts and names of
            // settings only.
            "dashboard_marker=${markerColour.key} dashboard_clock=${clockFormat.key} dashboard_text=${layout.textFloor.key} dashboard_diagnostics=$diagnostics " +
            "dashboard_notifications_paused=$notificationsPaused " +
            "dashboard_pause_presses=$pausePresses dashboard_players=${players.size}\n" +
            "dashboard_map_view=${mapControl.report()}\n" +
            // Adaptive zoom's choices and how often the band moved; never a speed.
            "dashboard_adaptive_zoom=${adaptiveZoom.settings.enabled} " +
            "dashboard_adaptive_zoom_levels=${adaptiveZoom.settings.levels.joinToString(",")} " +
            "dashboard_adaptive_zoom_out_s=${adaptiveZoom.settings.zoomOutSeconds} " +
            "dashboard_adaptive_zoom_in_s=${adaptiveZoom.settings.zoomInSeconds} " +
            "dashboard_adaptive_zoom_glide_ms=${adaptiveZoom.settings.glideMillis} " +
            "dashboard_adaptive_zoom_band_changes=${adaptiveZoom.changes}\n" +
            // How many places and how the tile was used; never which places.
            "dashboard_favorites=${favorites.size} dashboard_favorite_taps=${favoriteList.taps} " +
            "dashboard_favorite_scrolls=${favoriteList.scrolls}\n" +
            // P7.4: whether a trip is on and how End route was used; never where to.
            "dashboard_trip=${upcomingTurn != null} dashboard_trips=$trips " +
            // P9.4: the trip panel's time to the destination, traffic included, in seconds, so
            // the lab can set it beside the cluster's; a duration, never a place.
            "dashboard_trip_seconds=${upcomingTurn?.destinationSeconds ?: "-"} " +
            "dashboard_turn_card=${turnCard() != null} dashboard_end_route_presses=$endRoutePresses " +
            "dashboard_voice_toggle_presses=$voicePresses dashboard_voice_guidance=${if (voiceOn) "on" else "off"} " +
            "dashboard_routes_presses=$routesPresses dashboard_routes_open=$routesOpen dashboard_routes_fits=$routesFits\n" +
            // P7.5: how many players were offered and what Resume did; never which app.
            "dashboard_media_idle=${mediaIdle()} dashboard_media_access=$mediaAccess " +
            // Whether the progress bar was drawn; never the track or how far into it.
            "dashboard_media_progress_frames=$mediaProgressFrames " +
            "dashboard_player_rows=$playerRows dashboard_player_rows_max=$playerRowsMax " +
            "dashboard_resume_presses=$resumePresses dashboard_resume_played=$resumePlayed " +
            "dashboard_resume_failures=$resumeFailures\n" +
            // P7.8: what the flex tile showed and how its rows were used; never an app, a
            // sender or a word of text.
            "dashboard_flex=${flexSource().key} dashboard_notifications=${notifications.size} " +
            "dashboard_notification_rows_max=$notificationsShownMax " +
            "dashboard_notification_taps=${notificationList.taps} " +
            "dashboard_notification_scrolls=${notificationList.scrolls}\n" +
            notificationCard.report() + "\n" +
            // P7.9: how the call card and the keypad were used; never a caller, a number
            // or a key. The echo's length is not recorded either: it is a PIN's length.
            "dashboard_calls=$calls dashboard_call_phase=${call.phase.name.lowercase()} " +
            "dashboard_answer_presses=$answerPresses dashboard_decline_presses=$declinePresses " +
            "dashboard_hang_up_presses=$hangUpPresses dashboard_mute_presses=$mutePresses " +
            "dashboard_keypad_opens=$keypadOpens dashboard_keypad_closes=$keypadCloses " +
            "dashboard_keypad_auto_closes=$keypadAutoCloses dashboard_keypad_presses=$keypadPresses\n" +
            // Which panes the settings and the drive put up and how the expand buttons and the
            // call pop-up were used; never what any of them showed.
            "dashboard_pane_share=${panes.mapShare.key} dashboard_pane_tiles=${panes.left.key},${panes.right.key} " +
            "dashboard_pane_switches=idle:${panes.shrinkIdleMedia},empty:${panes.hideEmptyTiles}," +
            "route:${panes.growMapOnRoute},call:${panes.callPopup} " +
            "dashboard_pane_changes=$paneChanges dashboard_presses_held=$guardedPresses " +
            "dashboard_expand_presses=${Pane.entries.joinToString(",") { "${it.key}:${expandPresses[it.ordinal]}" }} " +
            "dashboard_call_popups=$callPopups dashboard_call_minimises=$callMinimises dashboard_call_reopens=$callReopens\n" +
            // P9: what traffic put on the dashboard and what the driver did with the offers;
            // counts, minutes and booleans, never a road, a reason or a place.
            "dashboard_traffic_displays=$trafficDisplays dashboard_traffic_runs=${trafficDisplay.traffic?.runs?.size ?: 0} " +
            "dashboard_traffic_attributed=${trafficDisplay.attributed} dashboard_traffic_attributed_frames=$attributedFrames " +
            "dashboard_traffic_delay_min=${Math.round(trafficDisplay.delaySeconds / 60.0)} " +
            "dashboard_offer=${shownOffer() != null} dashboard_offer_layout=${layout.offerLayout.key} " +
            "dashboard_offers_shown=$offersShown dashboard_offers_taken=$offersTaken dashboard_offers_kept=$offersKept " +
            "dashboard_offers_withdrawn=$offersWithdrawn dashboard_offer_fits=$offerFits " +
            "dashboard_offer_refollows=$offerRefollows\n" +
            // P10: how the weather item and views were used; never a place, a temperature,
            // a condition or a headline. weather_far: the distance label was shown.
            "weather_shown=$weatherOn weather_view_open=$weatherOpen weather_view_opens=$weatherOpens " +
            "weather_view_closes_tap=$weatherClosesTap weather_view_closes_view=$weatherClosesView " +
            "weather_view_closes_timeout=$weatherClosesTimeout weather_view_closes_call=$weatherClosesCall " +
            "weather_taps_in_call=$weatherTapsInCall weather_alerts_shown=${shownAlerts.size} " +
            "weather_alerts_dismissed=$alertsDismissed weather_far=$weatherFar\n" +
            // The Home Assistant button: shown, pressed and how the presses ended; never the
            // server, the service or the target.
            "home_assistant_shown=$homeAssistantOn home_assistant_presses=$homeAssistantPresses " +
            "home_assistant_ok=$homeAssistantOk home_assistant_failed=$homeAssistantFailed\n" +
            // The voice assistant's bubble, panel and pins: taps only, never what was said or shown.
            "dashboard_voice_presses=$voiceInputPresses dashboard_voice_panel_taps=$voicePanelTaps " +
            "dashboard_voice_pin_taps=$voicePinTaps dashboard_voice_pins_max=$voicePinsMax\n" +
            // P11.5: how the POI buttons, markers and card were used; never a place or a name.
            "poi_on=${poiKinds().joinToString(",") { it.label }.ifEmpty { "-" }} " +
            "poi_button_presses=${PoiRules.ORDER.joinToString(",") { "${it.label}:${poiButtonPresses[it.ordinal]}" }} " +
            "poi_markers_shown=${poiMarkers.size} poi_markers_shown_max=$poiMarkersMax poi_taps=$poiTaps " +
            "poi_cards=$poiCardsShown poi_primary_presses=$poiPrimaryPresses poi_close_presses=$poiClosePresses " +
            "poi_row_picks=$poiRowPicks poi_card_timeouts=$poiCardTimeouts poi_card_closes_call=$poiCardClosesCall " +
            "poi_buttons=${layout.poiButtonRow(layout.poiButtonsTop(false, false)).let { "${it.x},${it.y}+${it.width}x${it.height}" }}\n"

    companion object {
        /** Above 5 mph the marker becomes an arrow along the direction of travel. */
        const val ARROW_ON_MPS = 5 * 0.44704

        /** Below 4 mph it goes back to a dot: a noisy bearing at a crawl points anywhere. */
        const val ARROW_OFF_MPS = 4 * 0.44704

        /**
         * How long a failed Resume says so on its row (P7.5): long enough to be seen at a
         * glance back at the screen, short enough that the row is pressable again soon.
         */
        const val RESUME_FAILED_MS = 4_000L

        /** How long the Home Assistant bubble shows green or red after a press. */
        const val HOME_ASSISTANT_RESULT_MS = 4_000L

        /**
         * How long a press with no answer shows as sending: past the client's own connect
         * and read timeouts together, so only a lost answer ever reaches it.
         */
        const val HOME_ASSISTANT_SENDING_MS = 30_000L

        /**
         * How long a notification row stays lit after a tap asks for it to be read aloud
         * (P7.8): long enough to see from the seat that the tap landed, which matters while
         * reading aloud is a stub that says nothing.
         */
        const val READ_FLASH_MS = 800L

        /** Keys the keypad's strip keeps: more than a PIN or an extension, fewer than would overflow it. */
        const val ECHO_MAX = 24

        /** P11.5: an untouched POI card closes after this long. */
        const val POI_CARD_TIMEOUT_MS = 60_000L

        /** P11.5: a press on a marker is a tap if it moves no further than this and lifts sooner than a long press. */
        const val POI_TAP_SLOP = 24

        private fun wrapDegrees(degrees: Double): Double = ((degrees % 360) + 360) % 360

        /**
         * The trip panel's "+7 min traffic" for a delay of [seconds] (P9.4), rounded to the
         * nearest minute as the time remaining is; null under half a minute, since "+0 min"
         * says nothing and the attribution already says traffic is in the time.
         */
        @JvmStatic
        fun trafficDelayLabel(seconds: Int, words: DashboardWords): String? {
            val minutes = Math.round(seconds / 60.0)
            return if (minutes >= 1) words.format(DashboardWord.TRAFFIC_DELAY, minutes) else null
        }

        /**
         * The palette to draw (P7.6): Day and Night hold it; Automatic follows
         * [headUnit], the head unit's `is_night`, every time it changes.
         *
         * Before the head unit has said anything, Automatic draws [remembered], the palette
         * the last session ended in, else night. Not day: every recorded Ford session
         * sent `is_night=true` (the truck's display is pinned dark), the sensor channel
         * opens a moment before the picture starts, and guessing day meant themeing the
         * map day and then reloading every tile for night a second later
         * (docs/dashboard.md, "Day and night").
         */
        fun resolveNight(mode: DayNightMode, headUnit: Boolean?, remembered: Boolean?): Boolean =
            mode.resolve(headUnit ?: remembered ?: true)

        /**
         * Whether the bearing or speed the header shows rests on a divisor no drive has
         * confirmed ([ScaleRule.confirmed]): the diagnostics line's "scale inferred".
         * A value that did not validate is not shown from the vehicle at all (the phone's
         * is preferred), so only validated ones are asked about.
         */
        fun scaleInferred(vehicle: VehicleReading): Boolean {
            val bearing = vehicle.bearing?.takeIf { it.validated }
            val speed = (vehicle.carSpeed ?: vehicle.gpsSpeed)?.takeIf { it.validated }
            return (bearing != null && bearing.divisor !in ScaleRule.BEARING.confirmed) ||
                (speed != null && speed.divisor !in ScaleRule.SPEED.confirmed)
        }

        /** Reuses the demo scene's derivation so a token means the same thing in both. */
        fun token(sessionUuid: String): String = DemoScene.token(sessionUuid)
    }
}
