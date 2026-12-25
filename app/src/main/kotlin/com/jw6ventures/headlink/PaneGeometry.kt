package com.jw6ventures.headlink

/**
 * The sizes the panes have at half share with nothing moved, in one content rectangle: what
 * every other arrangement is held to, so no target is ever smaller than it is there.
 */
class PaneMeasures(width: Int, height: Int, val margin: Int, val header: Int) {
    /** What the map and the side share between them, the margins taken off. */
    val available: Int = width - 3 * margin
    val halfWidth: Int = available / 2
    val paneHeight: Int = height - header - 2 * margin
    val rowHeight: Int = (paneHeight - margin) / 2

    /** Diameter of a map bubble; see [DashboardLayout.bubbleSize]. */
    val bubble: Int = maxOf(24, minOf(halfWidth, paneHeight) / 8)
    val transportHeight: Int = maxOf(0, rowHeight - margin - rowHeight / 2)

    /** The strip along a tile's top with its label. */
    val tileStrip: Int = rowHeight / 5
    private val listHeight: Int = maxOf(0, rowHeight - tileStrip - margin)
    val favoriteRow: Int = maxOf(1, listHeight / DashboardLayout.FAVORITE_ROWS)

    /** The favourites' label strip where it is also their expand button: a bubble, with the margin above the tile. */
    val favoritesStrip: Int = maxOf(tileStrip, bubble - margin)

    /** The least a stacked side gives the favourites: two rows, so the next one is always in sight. */
    val favoritesShort: Int = favoritesStrip + 2 * favoriteRow + margin
    /** The width of a tile's list. */
    val tileListWidth: Int = maxOf(1, (halfWidth - margin) / 2 - 2 * margin)
    val notificationRow: Int = maxOf(1, listHeight / DashboardLayout.NOTIFICATION_ROWS)
    val playerRow: Int = maxOf(1, (rowHeight - (DashboardLayout.PLAYER_ROWS + 1) * margin) / DashboardLayout.PLAYER_ROWS)

    /** The trip panel's row of buttons, its summary and the later maneuvers under that. */
    val tripButtons: Int = minOf(transportHeight, maxOf(0, rowHeight - 3 * margin))
    private val tripRoom: Int = maxOf(0, rowHeight - 3 * margin - tripButtons)
    val tripSummary: Int = tripRoom * 11 / 20
    val tripLater: Int = maxOf(1, tripRoom - tripSummary)

    /** The least the trip panel is drawn in: its summary and its buttons, and no later maneuvers. */
    val tripShortSummary: Int = maxOf(bubble - margin, tripSummary * 9 / 10)
    val tripShort: Int = 3 * margin + tripShortSummary + tripButtons

    /** The media pane with its text over its buttons and no art. */
    val compactText: Int = paneHeight / 12
    val compactMedia: Int = 2 * margin + compactText + margin / 2 + transportHeight
}

/** Where [arrangement]'s panes go in the side beside the map. One not shown has no size. */
class PaneBoxes(measures: PaneMeasures, side: Box, arrangement: Arrangement) {
    val media: Box
    val tiles: List<Box>

    init {
        val m = measures.margin
        val none = Box(side.x, side.y, 0, 0)
        val shown = arrangement.tiles.indices.filter { arrangement.tiles[it] != null }
        val mediaHeight = when {
            arrangement.media == MediaForm.HIDDEN -> 0
            shown.isEmpty() -> side.height
            arrangement.media == MediaForm.STRIP -> measures.header
            arrangement.media == MediaForm.COMPACT -> measures.compactMedia
            else -> measures.rowHeight
        }
        media = if (mediaHeight > 0) Box(side.x, side.y, side.width, mediaHeight) else none
        val top = if (mediaHeight > 0) media.bottom + m else side.y
        val below = Box(side.x, top, side.width, maxOf(0, side.bottom - top))
        val boxes = when {
            shown.size < 2 -> shown.map { below }
            arrangement.stacked -> stacked(measures, below, arrangement, shown)
            else -> beside(below, m)
        }
        tiles = arrangement.tiles.indices.map { index -> shown.indexOf(index).takeIf { it >= 0 }?.let(boxes::get) ?: none }
    }

    private fun beside(row: Box, margin: Int): List<Box> {
        val w = (row.width - margin) / 2
        return listOf(Box(row.x, row.y, w, row.height), Box(row.x + w + margin, row.y, row.width - w - margin, row.height))
    }

    /**
     * One above the other. The trip panel, or the favourites in its place, is the lower, so End
     * route is at the bottom of the side whatever is above it.
     */
    private fun stacked(measures: PaneMeasures, room: Box, arrangement: Arrangement, shown: List<Int>): List<Box> {
        val m = measures.margin
        val trip = arrangement.indexOf(TileView.TRIP)
        val lower = arrangement.indexOf(TileView.TRIP, TileView.FAVORITES).takeIf { it >= 0 } ?: shown.last()
        val half = (room.height - m) / 2
        val lowerHeight = when {
            arrangement.card != null -> half
            trip >= 0 -> maxOf(measures.tripShort, half)
            arrangement.shows(TileView.FAVORITES) -> maxOf(measures.favoritesShort, half)
            else -> half
        }
        val upper = Box(room.x, room.y, room.width, maxOf(0, room.height - m - lowerHeight))
        val under = Box(room.x, upper.bottom + m, room.width, maxOf(0, room.bottom - upper.bottom - m))
        return shown.map { if (it == lower) under else upper }
    }
}

/** What is where in the media pane, in each of its shapes ([MediaForm]). */
class MediaBoxes(private val measures: PaneMeasures, private val media: Box, private val form: MediaForm) {
    private val m = measures.margin
    private val inner = maxOf(0, media.width - 2 * m)

    /** Narrower than at half share: the buttons need the pane's whole width, under the art. */
    private val narrow = media.width < measures.halfWidth
    private val large = form == MediaForm.WHOLE || form == MediaForm.EXPANDED

    /** Rows of player apps at the bottom of the expanded pane while something is playing. */
    private val playersHeight: Int = if (form == MediaForm.EXPANDED) PLAYER_ROWS * listRow(measures) else 0
    val players: Box = Box(media.x + m, media.bottom - m - playersHeight, if (playersHeight > 0) inner else 0, playersHeight)

    private val buttonsBottom: Int = if (playersHeight > 0) players.y - m else media.bottom - m
    private val buttonsTop: Int = if (form == MediaForm.FULL) media.y + media.height / 2 else buttonsBottom - measures.transportHeight

    /** What the large pane has above its buttons for the art, the text and the bar. */
    private val upper = Box(media.x + m, media.y + m, inner, maxOf(0, buttonsTop - m - media.y - m))

    /** The bar's row in the large pane, across it just above the buttons. */
    private val barHeight = maxOf(12, measures.rowHeight / 12)

    /** Four lines of text beside the art, or under it where that leaves the art larger. */
    private val textUnder: Int = measures.rowHeight * 9 / 20
    private val artBeside: Int = minOf(upper.width * 9 / 20, maxOf(0, upper.height - barHeight - m / 2))
    private val artAbove: Int = minOf(upper.width, maxOf(0, upper.height - barHeight - m / 2 - textUnder))
    private val stackText: Boolean = narrow || artAbove >= artBeside

    /** Square cover art; no size where the pane's shape has no room for it. */
    val art: Box = when {
        form == MediaForm.STRIP || form == MediaForm.COMPACT || form == MediaForm.HIDDEN -> Box(media.x + m, media.y + m, 0, 0)
        large -> {
            val side = if (stackText) artAbove else artBeside
            val x = if (stackText) upper.x + (upper.width - side) / 2 else upper.x
            Box(x, upper.y, side, side)
        }
        narrow -> {
            // Beside the text only, in the half above the buttons.
            val side = maxOf(0, minOf(media.width / 3, media.height / 2 - 2 * m))
            Box(media.x + m, media.y + m, side, side)
        }
        else -> {
            val side = maxOf(0, minOf(media.height - 2 * m, media.width / 3))
            Box(media.x + m, media.y + (media.height - side) / 2, side, side)
        }
    }

    /** Title, artist, album and player. */
    val text: Box = when {
        form == MediaForm.COMPACT -> Box(media.x + m, media.y + m, maxOf(0, inner - measures.bubble), measures.compactText)
        large && stackText -> Box(upper.x, art.bottom, upper.width, textUnder)
        large -> Box(art.right + m, art.y, maxOf(0, upper.right - art.right - m), art.height)
        else -> Box(art.right + m, media.y, maxOf(0, media.right - m - art.right - m), (media.height * 0.41f).toInt())
    }

    val progress: Box = when {
        form == MediaForm.COMPACT || form == MediaForm.STRIP || form == MediaForm.HIDDEN -> Box(media.x + m, media.y, 0, 0)
        large -> Box(upper.x, upper.bottom - barHeight, upper.width, barHeight)
        else -> {
            val bottom = media.y + media.height / 2 - m / 2
            Box(text.x, text.bottom, text.width, maxOf(0, bottom - text.bottom))
        }
    }

    /** The row the transport buttons share: right of the art, or the whole width. */
    private val buttons: Box = when (form) {
        MediaForm.STRIP, MediaForm.HIDDEN -> Box(media.x, media.y, 0, 0)
        MediaForm.FULL -> if (narrow) row(media.x + m) else row(art.right + m)
        else -> row(media.x + m)
    }

    private fun row(x: Int) = Box(x, buttonsTop, maxOf(0, media.right - m - x), maxOf(0, buttonsBottom - buttonsTop))

    fun button(index: Int): Box {
        val w = maxOf(0, (buttons.width - 2 * m) / 3)
        return Box(buttons.x + index * (w + m), buttons.y, w, if (w > 0) buttons.height else 0)
    }

    companion object {
        /** Rows of the expanded pane's player list in view while something is playing; it scrolls. */
        const val PLAYER_ROWS = 2

        /** A row of that list: a favourite's, which is also pressed for its name. */
        fun listRow(measures: PaneMeasures): Int = maxOf(measures.favoriteRow, measures.bubble)
    }
}

/**
 * The call pop-up over the side beside the map: what kind of call along the top with Minimise
 * at its right, the caller and the running time under that, and the call's buttons in all the
 * rest.
 */
class CallPopupBoxes(private val margin: Int, val box: Box, strip: Int) {
    private val inner = maxOf(0, box.width - 2 * margin)
    val minimise: Box = Box(box.right - margin - inner * 2 / 5, box.y + margin, inner * 2 / 5, strip)
    val label: Box = Box(box.x + margin, minimise.y, maxOf(0, minimise.x - margin - box.x - margin), strip)
    val caller: Box = Box(box.x + margin, label.bottom + margin, inner, box.height / 7)
    val duration: Box = Box(caller.x, caller.bottom, inner, box.height / 11)

    /**
     * Button [index] of [count]: Answer and Decline beside each other; Mute and Keypad over a
     * Hang up of the whole width; one alone takes it all.
     */
    fun button(index: Int, count: Int): Box {
        val top = duration.bottom + margin
        val room = Box(box.x + margin, top, inner, maxOf(0, box.bottom - margin - top))
        val w = maxOf(0, (inner - margin) / 2)
        val h = maxOf(0, (room.height - margin) / 2)
        return when {
            count <= 1 -> room
            count == 2 -> Box(room.x + index * (w + margin), room.y, w, room.height)
            index == count - 1 -> Box(room.x, room.y + h + margin, inner, maxOf(0, room.height - h - margin))
            else -> Box(room.x + index * (w + margin), room.y, w, h)
        }
    }
}
