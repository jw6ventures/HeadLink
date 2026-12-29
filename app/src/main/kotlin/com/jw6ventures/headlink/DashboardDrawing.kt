package com.jw6ventures.headlink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale

/**
 * Paints the dashboard chrome — header, tiles, media controls, and the map pane's
 * marker and floating controls — into an ARGB bitmap whose map pane is otherwise left
 * fully transparent, so the composited map shows through it.
 *
 * Separated from EGL and from [Dashboard] so the drawing is easy to follow and the state
 * it draws stays testable without Android.
 */
object DashboardDrawing {

    private val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

    fun draw(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        art: android.graphics.Bitmap? = null,
    ) {
        // The resolved palette (P7.6), not the head unit's word: ☀/☾ may be holding
        // day or night, and the map was themed from this same value.
        val palette = DashboardPalette.of(snapshot.night)

        canvas.drawColor(palette.background, PorterDuff.Mode.SRC)
        paint.style = Paint.Style.FILL

        drawHeader(canvas, paint, layout, snapshot, palette)
        MediaDrawing.draw(canvas, paint, layout, snapshot, palette, art)
        drawTiles(canvas, paint, layout, snapshot, palette)
        if (layout.arrangement.callPopup) drawCallPopup(canvas, paint, layout, snapshot, palette)
        // P7.9: over the media pane and both tiles, and not the map, which stays in view.
        if (snapshot.keypadOpen) drawKeypad(canvas, paint, layout, snapshot, palette)
        // The voice assistant's panel, over the same half, so its numbered pins stay in view.
        snapshot.voicePanel?.let { drawVoicePanel(canvas, paint, layout, it, snapshot.words, palette) }

        // Punched last so nothing drawn above can bleed into the pane, and so the map
        // texture underneath is what the head unit actually sees there.
        canvas.drawRect(
            layout.map.x.toFloat(), layout.map.y.toFloat(),
            layout.map.right.toFloat(), layout.map.bottom.toFloat(), clear,
        )
        drawMapOverlay(canvas, paint, layout, snapshot, palette)
    }

    /**
     * Clock, speed and compass from the left; the two header icons, the signal and the
     * battery from the right (P7.3). The debug line under them is drawn only
     * with Diagnostics on.
     */
    private fun drawHeader(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        paint.color = palette.header
        canvas.drawRect(
            layout.x.toFloat(), layout.y.toFloat(),
            (layout.x + layout.width).toFloat(), (layout.y + layout.header).toFloat(), paint,
        )

        val big = layout.header * 0.52f
        val small = layout.header * 0.24f
        // With no debug line under it, the one line of text sits in the middle of the
        // header rather than leaving a gap where the second line used to be.
        val alone = layout.y + layout.header * 0.68f
        val rows = if (snapshot.diagnostics) headerRows(layout, big, small) else null
        val baseline = rows?.first()?.baseline ?: alone
        // P10: short of the weather item while it is shown, else as far as Ⓟ.
        // And short of the Home Assistant button while it is in the header.
        val textRight = layout.headerTextRight(snapshot.weatherHeader != null, snapshot.homeAssistant != null).toFloat()
        var cursor = (layout.x + layout.margin).toFloat()

        paint.color = palette.text
        paint.use(layout.text.of(big))
        canvas.drawText(snapshot.clock, cursor, baseline, paint)
        cursor += paint.measureText(snapshot.clock) + layout.margin * 2

        // Speed and bearing read from whichever source won, with the unit spelled out:
        // an unlabelled number on a dashboard is read as authoritative, and neither of
        // these has been confirmed against a moving vehicle. Which unit is the
        // operator's choice, and the snapshot carries it so this stays a drawing.
        val speed = snapshot.speedUnit.format(snapshot.speed, snapshot.words)
        paint.use(layout.text.of(big))
        paint.color = if (snapshot.overLimit) palette.warning else palette.text
        canvas.drawText(speed, cursor, baseline, paint)
        cursor += paint.measureText(speed) + layout.margin * 2

        // The needle, the point and the bearing are kept whatever else leaves the header
        // (James): the one way to check the map's arrow at a glance.
        val bearing = snapshot.bearing
        if (bearing != null) {
            drawCompass(canvas, paint, cursor + big * 0.4f, baseline - big * 0.3f, big * 0.4f, bearing, palette)
            cursor += big
            paint.use(layout.text.of(small))
            paint.color = palette.text
            val whole = snapshot.words.format(DashboardWord.HEADING, snapshot.words[compassPoint(bearing)], Math.round(bearing))
            val text = if (layout.text.raises(small)) fit(paint, whole, textRight - cursor) else whole
            canvas.drawText(text, cursor, baseline, paint)
            cursor += paint.measureText(text) + layout.margin * 2
        }

        // The upcoming turn used to fill the rest of this line; since P7.4 it is on the
        // turn card over the map, and the room it leaves stays empty.

        if (rows != null) {
            // The evidence a drive has to record, behind the Diagnostics switch.
            // "scale inferred" is back here, off the everyday header, for
            // any shown value whose divisor no drive has confirmed.
            paint.color = palette.dim
            paint.use(rows.last().size)
            val left = (layout.x + layout.margin).toFloat()
            val line = "gear ${snapshot.vehicle.gearName()}  ${snapshot.restriction}  " +
                "sats ${snapshot.vehicle.satellitesUsed ?: "-"}/${snapshot.vehicle.satelliteCount ?: "-"}  " +
                (if (snapshot.scaleInferred) "scale inferred  " else "") +
                "src ${snapshot.source.label}"
            canvas.drawText(fit(paint, line, textRight - left), left, rows.last().baseline, paint)
        }

        drawHeaderIcons(canvas, paint, layout, snapshot, palette)
        snapshot.homeAssistant?.let {
            if (layout.homeAssistantInHeader) {
                val box = layout.headerHomeAssistant(snapshot.weatherHeader != null)
                drawHomeAssistant(canvas, paint, box, it, palette, header = true)
            }
        }
        snapshot.weatherHeader?.let { WeatherDrawing.drawHeaderItem(canvas, paint, layout, it, if (rows == null) alone else headerBaseline(layout), palette) }
        drawSignal(canvas, paint, layout, snapshot, palette)
        drawBattery(canvas, paint, layout, snapshot, palette)
    }

    /** Where the header's large line was designed to be over a line of diagnostics. */
    private fun headerBaseline(layout: DashboardLayout): Float = layout.y + layout.header * 0.62f

    /** The header's line of text and the debug line under it. */
    private fun headerRows(layout: DashboardLayout, big: Float, small: Float): List<PlacedLine> {
        val baseline = headerBaseline(layout)
        val top = layout.y.toFloat()
        return layout.text.stack(top, top + layout.header, TextLine(big, baseline), TextLine(small, baseline + small * 1.15f))
    }

    /**
     * Ⓟ and ☀/☾, each centred in its header-height target, with the pressed one lit the
     * way a pressed tile is.
     */
    private fun drawHeaderIcons(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        DashboardLayout.HEADER_ACTIONS.forEachIndexed { index, action ->
            val box = layout.headerIcon(index)
            var ground = palette.header
            if (snapshot.pressedHeaderIcon == action) {
                ground = palette.tilePressed
                paint.color = ground
                val inset = layout.margin / 2f
                canvas.drawRoundRect(
                    box.x + inset, box.y + inset, box.right - inset, box.bottom - inset,
                    CORNER, CORNER, paint,
                )
            }
            val cx = box.centerX.toFloat()
            val cy = box.centerY.toFloat()
            val radius = box.height * 0.28f
            when (action) {
                "pause" -> drawPause(canvas, paint, layout.text, cx, cy, radius, snapshot.notificationsPaused, palette)
                else -> drawDayNight(
                    canvas, paint, layout.text, cx, cy, radius, snapshot.night,
                    snapshot.dayNight == DayNightMode.AUTO, ground, palette,
                )
            }
        }
    }

    /**
     * Ⓟ, the notification pause: a thin grey ring while notifications are
     * allowed, and bold in the accent colour while they are held back, because a pause
     * left on is the mistake to make visible.
     */
    private fun drawPause(
        canvas: Canvas,
        paint: Paint,
        text: TextSize.Scale,
        cx: Float,
        cy: Float,
        radius: Float,
        paused: Boolean,
        palette: DashboardPalette,
    ) {
        paint.color = if (paused) palette.accent else palette.dim
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (paused) maxOf(2f, radius / 4.5f) else maxOf(1f, radius / 12f)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.style = Paint.Style.FILL
        val typeface = paint.typeface
        paint.typeface = if (paused) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textAlign = Paint.Align.CENTER
        paint.use(text.of(radius * 1.25f))
        canvas.drawText("P", cx, cy + paint.textSize * 0.36f, paint)
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = typeface
    }

    /**
     * ☀ or ☾ for the palette actually in use, drawn rather than set in a font so it
     * cannot fall back to a missing glyph, with a small "A" while Automatic chose it.
     */
    private fun drawDayNight(
        canvas: Canvas,
        paint: Paint,
        text: TextSize.Scale,
        cx: Float,
        cy: Float,
        radius: Float,
        night: Boolean,
        automatic: Boolean,
        ground: Int,
        palette: DashboardPalette,
    ) {
        paint.style = Paint.Style.FILL
        paint.color = palette.text
        if (night) {
            // A crescent: a disc with an offset disc of the ground colour over it.
            canvas.drawCircle(cx, cy, radius * 0.8f, paint)
            paint.color = ground
            canvas.drawCircle(cx + radius * 0.38f, cy - radius * 0.28f, radius * 0.68f, paint)
        } else {
            canvas.drawCircle(cx, cy, radius * 0.42f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1.5f, radius / 7f)
            paint.strokeCap = Paint.Cap.ROUND
            for (ray in 0 until 8) {
                val angle = Math.toRadians(ray * 45.0)
                val sin = Math.sin(angle).toFloat()
                val cos = Math.cos(angle).toFloat()
                canvas.drawLine(
                    cx + sin * radius * 0.62f, cy - cos * radius * 0.62f,
                    cx + sin * radius * 0.92f, cy - cos * radius * 0.92f, paint,
                )
            }
            paint.strokeCap = Paint.Cap.BUTT
            paint.style = Paint.Style.FILL
        }
        if (automatic) {
            val typeface = paint.typeface
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.accent
            paint.use(text.of(radius * 0.72f))
            paint.textAlign = Paint.Align.CENTER
            // Clear of the sun's ray, which a letter raised to the floor would reach.
            val x = cx + maxOf(radius * 0.95f, radius * 0.66f + paint.textSize * 0.36f)
            canvas.drawText("A", x, cy + radius * 1.05f, paint)
            paint.textAlign = Paint.Align.LEFT
            paint.typeface = typeface
        }
    }

    /**
     * Four bars for the primary SIM and its network type beside them, `wifi` instead
     * while the phone is on wifi, and under the bars one row of four dots for each other
     * SIM. Unlit bars and dots are drawn faint rather than left out, so four
     * bars always read as a scale; a row of hollow rings is a SIM with no service, and a
     * missing row is no SIM at all.
     */
    private fun drawSignal(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val box = layout.headerSignal
        val h = layout.header.toFloat()
        val barsWidth = h * 0.42f
        val gap = barsWidth / 14f
        val barWidth = (barsWidth - 3 * gap) / 4f
        val bottom = box.y + h * 0.55f
        val tallest = h * 0.36f
        val faint = (palette.dim and 0x00FFFFFF) or 0x59000000
        val bars = snapshot.phone.signalBars
        paint.style = Paint.Style.FILL
        for (bar in 0 until 4) {
            val left = box.x + bar * (barWidth + gap)
            paint.color = if (bars > bar) palette.text else faint
            canvas.drawRect(left, bottom - tallest * (bar + 1) / 4f, left + barWidth, bottom, paint)
        }

        val label = when {
            snapshot.phone.network == "wifi" -> snapshot.words[DashboardWord.NETWORK_WIFI]
            bars < 0 -> snapshot.words[DashboardWord.NO_FIGURE]
            snapshot.phone.cellNetworkType == "-" -> ""
            else -> snapshot.phone.cellNetworkType
        }
        paint.color = palette.dim
        paint.use(layout.text.of(h * 0.24f))
        val labelX = box.x + barsWidth + h * 0.06f
        canvas.drawText(fit(paint, label, box.right - labelX), labelX, bottom, paint)

        val dot = h * 0.034f
        snapshot.phone.secondarySignalBars.take(SimSignal.MAX_SECONDARY).forEachIndexed { row, level ->
            val y = box.y + h * (0.68f + row * 0.1f)
            for (index in 0 until 4) {
                val x = box.x + barsWidth * (index + 0.5f) / 4f
                when {
                    level < 0 -> {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = maxOf(1f, dot / 3f)
                        paint.color = palette.dim
                        canvas.drawCircle(x, y, dot, paint)
                        paint.style = Paint.Style.FILL
                    }
                    else -> {
                        paint.color = if (level > index) palette.text else faint
                        canvas.drawCircle(x, y, dot, paint)
                    }
                }
            }
        }
    }

    /**
     * A battery glyph that fills with the level, a bolt over it while charging, and the
     * percentage. The warning colour at 15% or less when not charging, as before P7.3.
     */
    private fun drawBattery(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val box = layout.headerBattery
        val h = layout.header.toFloat()
        val level = snapshot.phone.batteryPercent
        val charging = snapshot.phone.charging
        val colour = if (level in 0..15 && !charging) palette.warning else palette.text

        // The glyph gives way where "100%" at the floor needs the room, whatever the level is now, and a
        // pixel more: cut to the exact width, rounding could make it "10…".
        paint.use(layout.text.of(h * 0.28f))
        val figureRoom = box.width - h * 0.1f - paint.measureText(snapshot.words.format(DashboardWord.PERCENT, 100)) - 1f
        val bodyWidth = if (layout.text.raises(h * 0.28f)) minOf(h * 0.42f, figureRoom) else h * 0.42f
        val bodyHeight = h * 0.22f
        val left = box.x.toFloat()
        val cy = box.y + h * 0.45f
        val top = cy - bodyHeight / 2f
        val stroke = maxOf(1.5f, h / 50f)
        paint.color = colour
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        canvas.drawRoundRect(
            left + stroke / 2f, top, left + bodyWidth, top + bodyHeight, stroke * 1.5f, stroke * 1.5f, paint,
        )
        paint.style = Paint.Style.FILL
        // The terminal nub, so the glyph reads as a battery and not a box.
        val nub = bodyHeight * 0.45f
        canvas.drawRect(left + bodyWidth, cy - nub / 2f, left + bodyWidth + h * 0.04f, cy + nub / 2f, paint)
        if (level >= 0) {
            val inset = stroke * 1.8f
            val inner = bodyWidth - stroke / 2f - 2 * inset
            canvas.drawRect(
                left + stroke / 2f + inset, top + inset,
                left + stroke / 2f + inset + inner * level.coerceIn(0, 100) / 100f, top + bodyHeight - inset, paint,
            )
        }
        if (charging) {
            // In the accent colour with an edge of the header's, so it shows over a full
            // glyph and an empty one alike.
            val bx = left + bodyWidth / 2f
            val s = bodyHeight * 0.62f
            val bolt = Path().apply {
                moveTo(bx + s * 0.15f, cy - s)
                lineTo(bx - s * 0.45f, cy + s * 0.12f)
                lineTo(bx - s * 0.02f, cy + s * 0.12f)
                lineTo(bx - s * 0.15f, cy + s)
                lineTo(bx + s * 0.45f, cy - s * 0.12f)
                lineTo(bx + s * 0.02f, cy - s * 0.12f)
                close()
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = palette.header
            canvas.drawPath(bolt, paint)
            paint.style = Paint.Style.FILL
            paint.strokeJoin = Paint.Join.MITER
            paint.color = palette.accent
            canvas.drawPath(bolt, paint)
        }

        val text = snapshot.words.format(DashboardWord.PERCENT, if (level < 0) snapshot.words[DashboardWord.NO_FIGURE] else level)
        paint.color = colour
        val textX = left + bodyWidth + h * 0.1f
        canvas.drawText(fit(paint, text, box.right - textX), textX, box.y + h * 0.55f, paint)
    }

    /** A filled needle pointing along the bearing, north being up. */
    private fun drawCompass(
        canvas: Canvas,
        paint: Paint,
        cx: Float,
        cy: Float,
        radius: Float,
        bearing: Double,
        palette: DashboardPalette,
    ) {
        paint.color = palette.dim
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, radius / 8f)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.style = Paint.Style.FILL

        val radians = Math.toRadians(bearing)
        val tipX = cx + (radius * 0.9f * Math.sin(radians)).toFloat()
        val tipY = cy - (radius * 0.9f * Math.cos(radians)).toFloat()
        val leftX = cx + (radius * 0.5f * Math.sin(radians + TAIL)).toFloat()
        val leftY = cy - (radius * 0.5f * Math.cos(radians + TAIL)).toFloat()
        val rightX = cx + (radius * 0.5f * Math.sin(radians - TAIL)).toFloat()
        val rightY = cy - (radius * 0.5f * Math.cos(radians - TAIL)).toFloat()
        val path = Path().apply {
            moveTo(tipX, tipY)
            lineTo(leftX, leftY)
            lineTo(rightX, rightY)
            close()
        }
        paint.color = palette.accent
        canvas.drawPath(path, paint)
    }

    private fun drawTiles(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        layout.arrangement.tiles.forEachIndexed { index, view ->
            val tile = layout.tiles[index]
            if (view == null || tile.height <= 0) return@forEachIndexed
            paint.color = palette.tile
            canvas.drawRoundRect(rect(tile), CORNER, CORNER, paint)
            drawTile(canvas, paint, layout, snapshot, view, tile, palette)
        }
    }

    /** What [view] puts on its tile, under a label that says which it is. */
    private fun drawTile(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        view: TileView,
        tile: Box,
        palette: DashboardPalette,
    ) {
        val words = snapshot.words
        fun label(text: String, alert: Boolean = false) = drawTileLabel(canvas, paint, layout, tile, text, palette, alert)
        when (view) {
            // P7.4: a trip takes the favourites' tile, label and all, for as long as the
            // route exists.
            TileView.TRIP -> snapshot.trip?.let { drawTrip(canvas, paint, layout, it, words, palette) }
            TileView.FAVORITES -> {
                label(words[DashboardWord.TILE_FAVORITES])
                drawFavorites(canvas, paint, layout, snapshot, palette)
            }
            TileView.NOTIFICATIONS -> {
                if (layout.labelled(tile, layout.notificationsList)) label(words[DashboardWord.TILE_NOTIFICATIONS])
                drawNotifications(canvas, paint, layout, snapshot, palette)
            }
            TileView.WEATHER -> {
                if (layout.labelled(tile, layout.weatherContent)) label(words[DashboardWord.TILE_WEATHER])
                snapshot.weatherView?.let { WeatherDrawing.drawView(canvas, paint, layout, layout.weatherContent, it, palette) }
            }
            TileView.DRIVE -> {
                if (layout.labelled(tile, layout.driveContent)) label(words[DashboardWord.TILE_DRIVE])
                snapshot.drive?.let { drawDrive(canvas, paint, layout, it, words, palette) }
            }
            // A card's label follows what it shows; "Muted" is bold in the warning colour,
            // because a forgotten mute is the mistake to catch. P10: "weather alert" the same
            // way, since an alert is what it is there for.
            TileView.CALL_CARD -> {
                label(snapshot.flexLabel, snapshot.call.muted)
                drawCallCard(canvas, paint, layout, snapshot, palette)
            }
            TileView.POI_CARD -> {
                label(snapshot.flexLabel)
                snapshot.poiCard?.let { drawPoiCard(canvas, paint, layout, it, words, palette) }
            }
            TileView.WEATHER_CARD -> {
                label(snapshot.flexLabel)
                snapshot.weatherView?.let { WeatherDrawing.drawView(canvas, paint, layout, layout.cardContent, it, palette) }
            }
            TileView.ALERT_CARD -> {
                label(snapshot.flexLabel, alert = true)
                snapshot.weatherAlert?.let { WeatherDrawing.drawAlert(canvas, paint, layout, layout.cardContent, it, palette) }
            }
            TileView.NOTIFICATION_CARD -> {
                label(snapshot.flexLabel)
                snapshot.notificationCard?.let { drawNotificationCard(canvas, paint, layout, it, words, palette) }
            }
        }
        if (view == TileView.TRIP || view == TileView.FAVORITES) drawTripExpand(canvas, paint, layout, snapshot, view, tile, palette)
    }

    /** The height the trip panel's expand mark is centred in, from the tile's top. */
    private fun tripMarkRoom(layout: DashboardLayout): Float = layout.margin + layout.tripSummary.height * 0.2f

    /** The mark on the favourites' label strip, or in the trip panel's corner over the time remaining. */
    private fun drawTripExpand(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        view: TileView,
        tile: Box,
        palette: DashboardPalette,
    ) {
        val room = if (view == TileView.TRIP) tripMarkRoom(layout) else layout.favoritesList.y - tile.y.toFloat()
        val size = room * (if (view == TileView.TRIP) TRIP_MARK else 0.5f)
        val colour = if (snapshot.pressedExpand == Pane.TRIP) palette.accent else palette.text
        drawExpandMark(
            canvas, paint, tile.right - layout.margin - size / 2f, tile.y + room / 2f, size,
            layout.arrangement.expanded == Pane.TRIP, colour,
        )
    }

    /**
     * Two arrows along a diagonal of a [size] square: apart to expand, together to put back.
     * Drawn from strokes, as the other icons are.
     */
    internal fun drawExpandMark(canvas: Canvas, paint: Paint, cx: Float, cy: Float, size: Float, back: Boolean, colour: Int) {
        val style = paint.style
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = maxOf(1.5f, size / 9f)
        paint.color = colour
        val far = size / 2f
        val near = size * 0.12f
        val head = size * 0.28f
        for (d in floatArrayOf(-1f, 1f)) {
            // From near the centre to the corner; the head is at whichever end it points to.
            val tip = if (back) near else far
            canvas.drawLine(cx + d * near, cy - d * near, cx + d * far, cy - d * far, paint)
            val along = if (back) d else -d
            canvas.drawLine(cx + d * tip, cy - d * tip, cx + d * tip + along * head, cy - d * tip, paint)
            canvas.drawLine(cx + d * tip, cy - d * tip, cx + d * tip, cy - d * tip - along * head, paint)
        }
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = style
    }

    private fun drawTileLabel(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        tile: Box,
        label: String,
        palette: DashboardPalette,
        alert: Boolean = false,
    ) {
        val typeface = paint.typeface
        val strip = layout.tileTitleHeight(tile)
        paint.color = if (alert) palette.warning else palette.dim
        if (alert) paint.typeface = Typeface.DEFAULT_BOLD
        // Labels are kept lowercase in the wording and drawn
        // in sentence case, like every other title on the dashboard.
        val shown = label.replaceFirstChar { it.titlecase(Locale.ROOT) }
        val top = tile.y.toFloat()
        val line = layout.text.stack(top, top + strip, TextLine(strip * 5 / 12f * (if (alert) 1.25f else 1f), top + strip * 0.76f)).single()
        paint.use(line.size)
        canvas.drawText(fit(paint, shown, tile.width - 2f * layout.margin), (tile.x + layout.margin).toFloat(), line.baseline, paint)
        paint.typeface = typeface
    }

    /** "No notifications" or "Notifications paused", where a quiet tile keeps its place. */
    private fun drawNoNotifications(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        val list = layout.notificationsList
        val text = snapshot.words[if (snapshot.notificationsPaused) DashboardWord.NOTIFICATIONS_PAUSED else DashboardWord.NOTIFICATIONS_EMPTY]
        // Sized as the empty favourites are, so the two tiles' quiet states match,
        // and brought down if the real text would still overrun.
        paint.color = palette.dim
        paint.use(layout.text.of(layout.emptyFavoritesTextSize))
        paint.shrink(layout.text, text, list.width.toFloat())
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(fit(paint, text, list.width.toFloat()), list.centerX.toFloat(), list.centerY + paint.textSize * 0.36f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    /**
     * The drive details: a row each with its label at the left and its figure at the right, or
     * in a tile too short for five rows three across with the label over the figure.
     */
    private fun drawDrive(canvas: Canvas, paint: Paint, layout: DashboardLayout, drive: DrivePanel, words: DashboardWords, palette: DashboardPalette) {
        val box = layout.driveContent
        if (box.width <= 0 || box.height <= 0) return
        val typeface = paint.typeface
        val rows = drive.rows
        val h = box.height / rows.size.toFloat()
        val across = h < layout.emptyFavoritesTextSize * 1.6f
        rows.forEachIndexed { index, (word, figure) ->
            val label = words[word]
            val cell = if (across) {
                val w = box.width / 3f
                val left = box.x + index % 3 * w
                val top = box.y + index / 3 * box.height / 2f
                RectF(left, top, left + w - layout.margin, top + box.height / 2f)
            } else {
                RectF(box.x.toFloat(), box.y + index * h, box.right.toFloat(), box.y + (index + 1) * h)
            }
            if (across) {
                drawDriveCell(canvas, paint, layout, cell, label, figure, palette)
            } else {
                drawDriveRow(canvas, paint, layout, cell, label, figure, palette)
            }
            paint.typeface = typeface
        }
    }

    /** A drive detail as a row. Where both cannot be whole at the smallest text size, the label is cut: the figure is what is read. */
    private fun drawDriveRow(canvas: Canvas, paint: Paint, layout: DashboardLayout, cell: RectF, label: String, figure: String, palette: DashboardPalette) {
        val h = cell.height()
        val labelSize = layout.text.of(minOf(h * 0.42f, cell.width() / 11f))
        paint.use(labelSize)
        val labelWidth = paint.measureText(label) + layout.margin
        val plain = paint.typeface
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = palette.text
        paint.use(layout.text.of(minOf(h * 0.56f, cell.width() / 8f)))
        paint.shrink(layout.text, figure, maxOf(0f, cell.width() - labelWidth), slack = 0.97f)
        val shown = fit(paint, figure, cell.width())
        val x = cell.right - paint.measureText(shown)
        canvas.drawText(shown, x, cell.top + h * 0.68f, paint)
        paint.typeface = plain
        paint.color = palette.dim
        paint.use(labelSize)
        canvas.drawText(fit(paint, label, x - layout.margin - cell.left), cell.left, cell.top + h * 0.66f, paint)
    }

    /** A drive detail with its label over its figure, one of three across. */
    private fun drawDriveCell(canvas: Canvas, paint: Paint, layout: DashboardLayout, cell: RectF, label: String, figure: String, palette: DashboardPalette) {
        val h = cell.height()
        val lines = layout.text.stack(cell.top, cell.bottom, TextLine(h * 0.3f, cell.top + h * 0.34f), TextLine(h * 0.46f, cell.top + h * 0.82f))
        paint.color = palette.dim
        paint.use(lines.first().size)
        paint.shrink(layout.text, label, cell.width(), slack = 1f)
        canvas.drawText(fit(paint, label, cell.width()), cell.left, lines.first().baseline, paint)
        if (lines.size < 2) return
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = palette.text
        paint.use(lines.last().size)
        paint.shrink(layout.text, figure, cell.width(), slack = 0.97f)
        canvas.drawText(fit(paint, figure, cell.width()), cell.left, lines.last().baseline, paint)
    }

    /**
     * The notifications, newest first, one row each: the sender or title,
     * large, across the row; under it, small, the app's name dimmed and one line of the
     * text. The full text is not drawn: at a glance from the seat, who and which app is
     * what a driver needs, and the rest is what reading aloud is for.
     *
     * The rows scroll and light exactly as the favourites do ([drawList]); a tapped row
     * stays lit for [Dashboard.READ_FLASH_MS], so the tap is seen to land, and then for as
     * long as it is being read aloud (P8.1).
     */
    private fun drawNotifications(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val list = layout.notificationsList
        if (list.width <= 0 || list.height <= 0) return
        val rows = snapshot.notifications
        if (rows.isEmpty()) {
            drawNoNotifications(canvas, paint, layout, snapshot, palette)
            return
        }
        val rowHeight = layout.notificationRowHeight
        val textHeight = layout.notificationTextHeight
        val lit = snapshot.flashNotification?.let { key -> rows.indexOfFirst { it.key == key } }?.takeIf { it >= 0 }
        drawList(
            canvas, paint, layout, list, rowHeight, rows.size, snapshot.notificationsScroll,
            snapshot.pressedNotification, lit, palette,
        ) { index, row, textWidth ->
            val item = rows[index]
            val x = (row.x + layout.margin).toFloat()
            val typeface = paint.typeface
            val lines = layout.text.stack(
                row.y.toFloat(), row.bottom.toFloat(),
                TextLine(textHeight * 0.28f, row.y + rowHeight * 0.42f), TextLine(textHeight * 0.2f, row.y + rowHeight * 0.8f),
            )
            // Line 1: who, bold and large, across the whole row. The app's name used to
            // share this line and a 455 px tile then read "Lab Play… Sender…", both cut.
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.text
            paint.use(lines.first().size)
            canvas.drawText(fit(paint, item.title, textWidth), x, lines.first().baseline, paint)
            paint.typeface = typeface
            if (lines.size < 2) return@drawList
            // Line 2, small: "App · text", the app dimmed, then the text, cut at the end.
            // The app's name is left out when the row already fell back to it as the title.
            paint.use(lines.last().size)
            val baseline = lines.last().baseline
            var cursor = x
            val app = if (item.title == item.appLabel) "" else item.appLabel
            if (app.isNotEmpty()) {
                paint.color = palette.dim
                val prefix = fit(paint, if (item.text.isEmpty()) app else "$app · ", textWidth * 0.6f)
                canvas.drawText(prefix, cursor, baseline, paint)
                cursor += paint.measureText(prefix)
            }
            if (item.text.isNotEmpty()) {
                paint.color = palette.text
                canvas.drawText(fit(paint, item.text, x + textWidth - cursor), cursor, baseline, paint)
            }
        }
    }

    /**
     * A tapped notification's card: who, bold; then the app's name, dim, and the row's own
     * text wrapped over the lines left; and the buttons across the bottom in the call row's
     * boxes. Nothing is shown that the row does not hold.
     */
    private fun drawNotificationCard(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        card: NotificationCardView,
        words: DashboardWords,
        palette: DashboardPalette,
    ) {
        val box = layout.notificationCardText
        if (box.width <= 0 || box.height <= 0) return
        val item = card.item
        val width = box.width.toFloat()
        val typeface = paint.typeface
        val rowHeight = layout.notificationTextHeight
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = palette.text
        paint.use(layout.text.of(rowHeight * 0.25f))
        var y = box.y + paint.textSize
        canvas.drawText(fit(paint, item.title, width), box.x.toFloat(), y, paint)
        paint.typeface = typeface
        paint.use(layout.text.of(rowHeight * 0.18f))
        val step = paint.textSize * 1.2f
        // The app's name leads the text, as in the row: the lines are too few to give it one.
        // It is left out when the row already fell back to it as the title.
        val app = if (item.title == item.appLabel) "" else fit(paint, item.appLabel, width * 0.6f)
        val lead = if (app.isEmpty() || item.text.isEmpty()) app else "$app · "
        val lines = ((box.bottom - y) / step).toInt()
        if (lines > 0) {
            WeatherDrawing.wrap(paint, lead + item.text, width, lines).forEachIndexed { index, line ->
                y += step
                val dimmed = if (index == 0) line.take(lead.length) else ""
                paint.color = palette.dim
                canvas.drawText(dimmed, box.x.toFloat(), y, paint)
                val x = box.x + paint.measureText(dimmed)
                paint.color = palette.text
                canvas.drawText(line.substring(dimmed.length), x, y, paint)
            }
        }
        // One size for all, the longest label's, nearly the button's full width: sized one by
        // one, "Dismiss" was too small to read at a glance on an 800x480 screen.
        val button = layout.callRowButton(0, card.actions.size)
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.use(layout.text.of(minOf(button.width, button.height) * 0.26f))
        val longest = card.actions.map { words[cardWord(it)] }.maxBy(paint::measureText)
        paint.shrink(layout.text, longest, button.width * 0.94f, slack = 1f)
        val labelSize = paint.textSize
        paint.typeface = typeface
        card.actions.forEachIndexed { index, action ->
            val reply = action == FlexRules.CARD_REPLY
            drawCallButton(
                canvas, paint, layout, layout.callRowButton(index, card.actions.size), words[cardWord(action)],
                if (reply) palette.accent else palette.button, if (reply) palette.onAction else palette.text,
                card.pressed == action, palette, labelSize = labelSize,
            )
        }
    }

    private fun cardWord(action: String): DashboardWord = when (action) {
        FlexRules.CARD_REPLY -> DashboardWord.NOTIFICATION_REPLY
        FlexRules.CARD_DISMISS -> DashboardWord.NOTIFICATION_DISMISS
        else -> DashboardWord.NOTIFICATION_BACK
    }

    /**
     * The call card (P7.9): the caller large under the label, and under that
     * either Answer and Decline side by side, green and red, each half the tile and the
     * whole height left; or, connected, the running time and a row of Mute (lit while
     * muted), Keypad and Hang up. Mute and Keypad are left out where they cannot work, on
     * the notification route; a call that is dialling or on hold has Hang up alone.
     */
    private fun drawCallCard(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val call = snapshot.call
        val name = layout.callName
        if (name.width <= 0 || name.height <= 0) return
        val typeface = paint.typeface
        // The caller is drawn here and nowhere else: never logged, never in the report.
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = palette.text
        val duration = snapshot.callDuration.takeIf { snapshot.callActions != FlexRules.RING_ACTIONS }
        val under = layout.callDuration
        val caller = TextLine(name.height * 0.55f, name.y + name.height * 0.7f)
        val lines = if (duration == null) {
            layout.text.stack(name.y.toFloat(), name.bottom.toFloat(), caller)
        } else {
            val running = TextLine(under.height * 0.75f, under.y + under.height * 0.8f)
            layout.text.stack(name.y.toFloat(), under.bottom + layout.margin / 2f, caller, running)
        }
        paint.use(lines.first().size)
        canvas.drawText(fit(paint, call.caller, name.width.toFloat()), name.x.toFloat(), lines.first().baseline, paint)
        paint.typeface = typeface
        if (duration != null && lines.size > 1) {
            paint.color = palette.dim
            paint.use(lines.last().size)
            canvas.drawText(fit(paint, duration, under.width.toFloat()), under.x.toFloat(), lines.last().baseline, paint)
        }
        snapshot.callActions.forEachIndexed { index, action ->
            val box = layout.callActionBox(snapshot.callActions, index)
            if (box.width <= 0 || box.height <= 0) return@forEachIndexed
            drawCallAction(canvas, paint, layout, snapshot, action, box, palette)
        }
        if (snapshot.callReopens) {
            // The card above its buttons opens the pop-up again, which the mark says.
            val strip = layout.tileTitleHeight(layout.flexTile).toFloat()
            drawExpandMark(
                canvas, paint, layout.flexTile.right - layout.margin - strip * 0.25f, layout.flexTile.y + strip / 2f, strip * 0.5f,
                back = false, palette.text,
            )
        }
    }

    /** One of a call's buttons, on the card or the pop-up alike. */
    private fun drawCallAction(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        action: String,
        box: Box,
        palette: DashboardPalette,
    ) {
        fun button(word: DashboardWord, fill: Int, ink: Int) =
            drawCallButton(canvas, paint, layout, box, snapshot.words[word], fill, ink, snapshot.pressedCallAction == action, palette)
        when (action) {
            "answer" -> button(DashboardWord.CALL_ANSWER, palette.answer, palette.onAction)
            "decline" -> button(DashboardWord.CALL_DECLINE, palette.decline, palette.onAction)
            "hang-up" -> button(DashboardWord.CALL_HANG_UP, palette.decline, palette.onAction)
            // Lit while muted in the warning colour, which also colours the "Muted"
            // label, so the two read together.
            "mute" -> if (snapshot.call.muted) button(DashboardWord.CALL_MUTE, palette.warning, palette.tile) else button(DashboardWord.CALL_MUTE, palette.button, palette.text)
            "keypad" -> button(DashboardWord.CALL_KEYPAD, palette.button, palette.text)
        }
    }

    /** A pop-up's solid plate and rim, so it reads as over the dashboard and not as a new layout of it. */
    private fun drawPopupPlate(canvas: Canvas, paint: Paint, box: Box, palette: DashboardPalette) {
        paint.style = Paint.Style.FILL
        paint.color = palette.tile
        canvas.drawRoundRect(rect(box), CORNER, CORNER, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, box.height / 300f)
        paint.color = palette.bubbleRim
        canvas.drawRoundRect(rect(box), CORNER, CORNER, paint)
        paint.style = Paint.Style.FILL
    }

    /**
     * The call pop-up over the side beside the map: what kind of call and Minimise along the
     * top, the caller large, the running time of a connected call, and the call's buttons in
     * all the rest ([FlexRules.actions], so one that cannot work is not drawn).
     */
    private fun drawCallPopup(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val boxes = layout.callPopup
        if (boxes.box.width <= 0) return
        drawPopupPlate(canvas, paint, boxes.box, palette)
        val typeface = paint.typeface
        val call = snapshot.call
        val label = snapshot.words[FlexRules.label(FlexSource.CALL, call)].replaceFirstChar { it.titlecase(Locale.ROOT) }
        if (call.muted) paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = if (call.muted) palette.warning else palette.dim
        paint.use(layout.text.of(boxes.label.height * 0.42f))
        shrinkToFit(paint, layout.text, label, boxes.label.width.toFloat())
        canvas.drawText(fit(paint, label, boxes.label.width.toFloat()), boxes.label.x.toFloat(), boxes.label.centerY + paint.textSize * 0.36f, paint)
        // The caller is drawn here and on the card and nowhere else: never logged, never in the report.
        val name = boxes.caller
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = palette.text
        paint.use(layout.text.of(name.height * 0.65f))
        shrinkToFit(paint, layout.text, call.caller, name.width.toFloat())
        canvas.drawText(fit(paint, call.caller, name.width.toFloat()), name.x.toFloat(), name.y + name.height * 0.72f, paint)
        paint.typeface = typeface
        snapshot.callDuration?.let {
            paint.color = palette.dim
            paint.use(layout.text.of(boxes.duration.height * 0.75f))
            canvas.drawText(it, boxes.duration.x.toFloat(), boxes.duration.y + boxes.duration.height * 0.75f, paint)
        }
        drawCallButton(
            canvas, paint, layout, boxes.minimise, snapshot.words[DashboardWord.CALL_MINIMISE], palette.button, palette.text,
            snapshot.pressedCallAction == DashboardLayout.MINIMISE, palette, 0.4f,
        )
        snapshot.callActions.forEachIndexed { index, action ->
            drawCallAction(canvas, paint, layout, snapshot, action, boxes.button(index, snapshot.callActions.size), palette)
        }
    }

    /**
     * One call or keypad button: a filled plate with its word centred, bold, brought down
     * to fit rather than cut. Pressed, it gets a thick rim in the text colour instead of a
     * change of fill, so green stays green and red stays red under a finger.
     */
    private fun drawCallButton(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        box: Box,
        label: String,
        fill: Int,
        ink: Int,
        pressed: Boolean,
        palette: DashboardPalette,
        textScale: Float = 0.26f,
        /** The label's size, already known to fit; null to size it to this button alone. */
        labelSize: Float? = null,
    ) {
        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawRoundRect(rect(box), CORNER, CORNER, paint)
        if (pressed) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(3f, box.height / 20f)
            paint.color = palette.text
            val inset = paint.strokeWidth / 2f
            canvas.drawRoundRect(
                box.x + inset, box.y + inset, box.right - inset, box.bottom - inset, CORNER, CORNER, paint,
            )
            paint.style = Paint.Style.FILL
        }
        val typeface = paint.typeface
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = ink
        paint.use(layout.text.of(labelSize ?: (minOf(box.height, box.width) * textScale)))
        val room = box.width - if (labelSize == null) layout.margin.toFloat() else 0f
        paint.shrink(layout.text, label, room)
        drawButtonLabel(canvas, paint, box, label, room)
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = typeface
    }

    /**
     * A button's [label] centred in [box] at the paint's size, which is as small as it may be.
     * Too wide for [room] even so, it runs nearly to the button's edges; then two words go one
     * over the other, as End route's do; then it is cut.
     */
    internal fun drawButtonLabel(canvas: Canvas, paint: Paint, box: Box, label: String, room: Float) {
        paint.textAlign = Paint.Align.CENTER
        val x = box.centerX.toFloat()
        val middle = box.centerY + paint.textSize * 0.36f
        val most = maxOf(room, box.width * 0.94f)
        val words = label.split(' ', limit = 2)
        if (paint.measureText(label) <= most || words.size < 2 || box.height < 2.2f * paint.textSize) {
            canvas.drawText(fit(paint, label, most), x, middle, paint)
            return
        }
        val gap = paint.textSize * 0.55f
        canvas.drawText(fit(paint, words.first(), most), x, middle - gap, paint)
        canvas.drawText(fit(paint, words.last(), most), x, middle + gap, paint)
    }

    /**
     * The keypad (P7.9), over the media pane and both tiles: the echo strip of
     * this call's keys with Close at its right, then 1–9, *, 0 and # in the telephone's
     * order. On a solid plate with a rim, like the turn card, so it reads as a pop-up over
     * the dashboard rather than as a new layout of it.
     *
     * **The echo is drawn and held nowhere else**: keypad digits are often
     * PINs, so they are never logged or reported. The strip shows the latest keys when
     * there are more than fit.
     */
    private fun drawKeypad(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val pad = layout.keypad
        if (pad.width <= 0 || pad.height <= 0) return
        drawPopupPlate(canvas, paint, pad, palette)

        val echo = layout.keypadEcho
        if (echo.width > 0 && echo.height > 0) {
            paint.color = palette.background
            canvas.drawRoundRect(rect(echo), CORNER, CORNER, paint)
            val typeface = paint.typeface
            paint.typeface = Typeface.MONOSPACE
            paint.use(layout.text.of(echo.height * 0.55f))
            val room = echo.width - 2f * layout.margin
            val digits = snapshot.keypadEcho
            // The keypad hides the tile that says "Muted", and a forgotten mute is the
            // mistake to catch, so the strip says it too while it is on.
            var left = echo.x + layout.margin.toFloat()
            if (snapshot.call.muted) {
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.color = palette.warning
                val muted = fit(paint, snapshot.words[DashboardWord.CALL_MUTED], room / 2f)
                canvas.drawText(muted, left, echo.y + echo.height * 0.68f, paint)
                left += paint.measureText(muted) + layout.margin
                paint.typeface = Typeface.MONOSPACE
            }
            if (digits.isEmpty()) {
                paint.color = palette.dim
                paint.typeface = typeface
                if (!snapshot.call.muted) {
                    canvas.drawText(fit(paint, snapshot.words[DashboardWord.CALL_KEYPAD], room), left, echo.y + echo.height * 0.68f, paint)
                }
            } else {
                // The latest keys, right-aligned: the one just pressed is always in view.
                paint.color = palette.text
                val space = echo.right - layout.margin - left
                var shown = digits
                while (shown.length > 1 && paint.measureText(shown) > space) shown = shown.substring(1)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(shown, echo.right - layout.margin.toFloat(), echo.y + echo.height * 0.72f, paint)
                paint.textAlign = Paint.Align.LEFT
            }
            paint.typeface = typeface
        }
        drawCallButton(
            canvas, paint, layout, layout.keypadClose, snapshot.words[DashboardWord.CLOSE], palette.button, palette.text,
            snapshot.pressedKeypadClose, palette, 0.4f,
        )
        FlexRules.KEYPAD_KEYS.forEachIndexed { index, key ->
            val box = layout.keypadKey(index)
            if (box.width <= 0 || box.height <= 0) return@forEachIndexed
            // Lit in the accent while held, as the media buttons are: the tone is playing.
            val pressed = snapshot.pressedKey == index
            paint.color = if (pressed) palette.accent else palette.button
            canvas.drawRoundRect(rect(box), CORNER, CORNER, paint)
            val typeface = paint.typeface
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.text
            paint.use(layout.text.of(box.height * 0.45f))
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(key.toString(), box.centerX.toFloat(), box.centerY + paint.textSize * 0.36f, paint)
            paint.textAlign = Paint.Align.LEFT
            paint.typeface = typeface
        }
    }

    /**
     * The trip panel (P7.4): arrival time big at the top left with the time and
     * distance remaining right-aligned beside it, the two maneuvers after the next one
     * small underneath, and End route across the bottom.
     *
     * Figures guidance cannot vouch for — re-routing, or a route with no fix on it yet —
     * are drawn as a dash rather than left as they were: a stale arrival time is worse
     * than none. End route is drawn in every state, because it is the one way to cancel a
     * route from the car.
     */
    private fun drawTrip(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        trip: TripPanel,
        words: DashboardWords,
        palette: DashboardPalette,
    ) {
        if (layout.tripSummary.height > 0) drawTripSummary(canvas, paint, layout, trip, words, palette)

        val status = trip.routesStatus
        if (status != null) {
            // Routes is open: what it found takes the later maneuvers' row, in the accent
            // while there is a choice on the map, brought down to fit rather than cut.
            val first = layout.tripLater(0)
            val row = Box(first.x, first.y, layout.tripSummary.width, first.height)
            if (row.height > 0 && row.width > 0) {
                paint.color = if (trip.routesToPick) palette.accent else palette.dim
                paint.use(layout.text.of(row.height * 0.4f))
                paint.shrink(layout.text, status, row.width.toFloat(), slack = 1f, share = 0.7f)
                canvas.drawText(fit(paint, status, row.width.toFloat()), row.x.toFloat(), row.y + row.height * 0.64f, paint)
            }
        } else {
            trip.later.take(layout.tripLaterCount).forEachIndexed { index, step ->
                val cell = layout.tripLater(index)
                if (cell.height <= 0 || cell.width <= 0) return@forEachIndexed
                // At 800x480 a cell is about 83 px wide: the icon takes a third, so the distance
                // beside it is never cut short.
                val side = laterIconSide(paint, layout, cell, step.distance)
                val icon = Box(cell.x, cell.y + (cell.height - side) / 2, side, side)
                drawManeuver(canvas, paint, layout.text, Maneuvers.glyph(step.maneuver, step.exit), icon, palette.text, palette.dim, palette.tile)
                drawTripStepWords(canvas, paint, layout, step, cell, icon.right + layout.margin / 2f, words, palette)
            }
        }

        val button = layout.endRoute
        if (button.height > 0) {
            paint.color = if (trip.endPressed) palette.accent else palette.button
            canvas.drawRoundRect(rect(button), CORNER, CORNER, paint)
            val typeface = paint.typeface
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.text
            // Since Routes shares the row, "End" over "route" where that reads larger than
            // one line ([DashboardLayout.endRouteTextSize]).
            paint.use(layout.text.of(layout.endRouteTextSize))
            paint.textAlign = Paint.Align.CENTER
            val room = button.width - layout.margin.toFloat()
            if (layout.endRouteTwoLines) {
                val gap = paint.textSize * 0.6f
                canvas.drawText(fit(paint, words[DashboardWord.TRIP_END_ROUTE_FIRST_LINE], room), button.centerX.toFloat(), button.centerY - gap + paint.textSize * 0.36f, paint)
                canvas.drawText(fit(paint, words[DashboardWord.TRIP_END_ROUTE_SECOND_LINE], room), button.centerX.toFloat(), button.centerY + gap + paint.textSize * 0.36f, paint)
            } else {
                canvas.drawText(fit(paint, words[DashboardWord.TRIP_END_ROUTE], room), button.centerX.toFloat(), button.centerY + paint.textSize * 0.36f, paint)
            }
            paint.textAlign = Paint.Align.LEFT
            paint.typeface = typeface
        }
        drawRoutesButton(canvas, paint, layout.routesButton, trip, palette)
        drawVoiceToggle(canvas, paint, layout.voiceToggle, trip, palette)
    }

    /** The trip panel's top row: the caption over the arrival time, and the time and distance remaining at the right. */
    private fun drawTripSummary(canvas: Canvas, paint: Paint, layout: DashboardLayout, trip: TripPanel, words: DashboardWords, palette: DashboardPalette) {
        val summary = layout.tripSummary
        val h = summary.height.toFloat()
        val left = summary.x.toFloat()
        // A panel with no room for the later maneuvers says here what Routes found.
        val found = trip.routesStatus?.takeIf { layout.tripLaterCount == 0 }
        val instead = tripState(trip, words) ?: found
        val traffic = trip.traffic?.takeIf { instead == null }
        val captionSize = if (traffic == null) h * 0.22f else layout.tripTrafficTextSize
        val top = summary.y.toFloat()
        val (captionLine, bigLine) = layout.text.stack(
            top, summary.bottom.toFloat(), TextLine(captionSize, top + h * 0.26f), TextLine(h * 0.52f, top + h * 0.86f),
        ).let { it.first() to it.last() }

        val remaining = if (trip.arrived) "" else trip.remaining ?: words[DashboardWord.NO_FIGURE]
        val distance = if (trip.arrived) "" else trip.distance ?: ""
        val (figures, aside) = tripFigureLines(layout)
        paint.use(figures.first().size)
        val remainingWidth = paint.measureText(remaining) + aside
        val figuresWidth = maxOf(remainingWidth, paint.measureText(distance))

        // A caption raised to the floor reaches down to the time remaining, so it stops short of it.
        val beside = summary.width - remainingWidth - layout.margin
        if (traffic == null) {
            paint.color = palette.dim
            paint.use(captionLine.size)
            val room = if (layout.text.raises(captionSize) && remaining.isNotEmpty()) beside else summary.width.toFloat()
            canvas.drawText(fit(paint, instead ?: words[DashboardWord.TRIP_ARRIVE], room), left, captionLine.baseline, paint)
        } else {
            drawTripTraffic(canvas, paint, layout, captionLine, beside, traffic, words, palette)
        }
        val typeface = paint.typeface
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = palette.text
        val big = if (trip.arrived) words[DashboardWord.TRIP_ARRIVED] else trip.arrival ?: words[DashboardWord.NO_FIGURE]
        // Raised to the floor, AM/PM is the first thing to go where the figures need its room.
        val markerRoom = if (layout.text.raises(h * 0.24f)) summary.width - figuresWidth - layout.margin else summary.width.toFloat()
        val bigRight = left + drawClock(canvas, paint, layout.text, big, left, bigLine, h * 0.24f, summary.width.toFloat(), markerRoom)
        paint.typeface = typeface
        if (trip.arrived) return
        // Right-aligned, so the two remaining figures line up under each other
        // whatever their widths, and stay clear of the arrival time.
        val room = summary.right - bigRight - layout.margin
        val right = summary.right.toFloat()
        paint.use(figures.first().size)
        paint.textAlign = Paint.Align.RIGHT
        paint.color = palette.text
        canvas.drawText(fit(paint, remaining, room - aside), right - aside, figures.first().baseline, paint)
        if (figures.size > 1) {
            paint.color = palette.dim
            canvas.drawText(fit(paint, distance, room), right, figures.last().baseline, paint)
        }
        paint.textAlign = Paint.Align.LEFT
    }

    /** What the caption says in place of "arrive" while the route is not simply being driven. */
    private fun tripState(trip: TripPanel, words: DashboardWords): String? = when {
        trip.arrived -> words[DashboardWord.TRIP_ENDED]
        trip.rerouting -> words[DashboardWord.TRIP_REROUTING]
        trip.noMap -> words[DashboardWord.TRIP_NO_MAP]
        trip.trackOnly -> words[DashboardWord.TRIP_TRACK_ONLY]
        trip.searching -> words[DashboardWord.TRIP_FINDING]
        else -> null
    }

    /**
     * The lines of the time and the distance remaining, and how far the time stops short of the
     * right edge. The expand mark is over the time: raised figures go under it, or where the
     * panel is too short for that, the time goes to its left.
     */
    private fun tripFigureLines(layout: DashboardLayout): Pair<List<PlacedLine>, Float> {
        val h = layout.tripSummary.height.toFloat()
        val top = layout.tripSummary.y.toFloat()
        val bottom = layout.tripSummary.bottom.toFloat()
        val designed = arrayOf(TextLine(h * 0.3f, top + h * 0.48f), TextLine(h * 0.3f, top + h * 0.86f))
        val mark = tripMarkRoom(layout) * TRIP_MARK * 1.1f
        val underMark = layout.text.stack(top - layout.margin + (tripMarkRoom(layout) + mark) / 2f, bottom, *designed)
        if (underMark.size == designed.size) return underMark to 0f
        return layout.text.stack(top, bottom, *designed) to mark
    }

    /** A later maneuver's icon: narrower, to two thirds, where a [distance] raised to the floor needs the room. */
    private fun laterIconSide(paint: Paint, layout: DashboardLayout, cell: Box, distance: String): Int {
        val side = minOf(cell.height * 3 / 4, cell.width / 3)
        if (!layout.text.raises(cell.height * LATER_DISTANCE)) return side
        paint.use(layout.text.of(cell.height * LATER_DISTANCE))
        val left = cell.width - layout.margin / 2f - paint.measureText(distance)
        return left.toInt().coerceIn(side * 2 / 3, side)
    }

    /**
     * A later maneuver's distance, right of its icon from [x], and on the expanded panel, which
     * has one to a row, its instruction: beside the distance, all starting in one column, or
     * under it where the side is too narrow for both on a line.
     */
    private fun drawTripStepWords(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        step: TripStep,
        cell: Box,
        x: Float,
        words: DashboardWords,
        palette: DashboardPalette,
    ) {
        val expanded = layout.arrangement.expanded == Pane.TRIP
        val under = expanded && layout.arrangement.stacked
        paint.color = palette.text
        val top = cell.y.toFloat()
        val distance = TextLine(cell.height * LATER_DISTANCE, top + cell.height * (if (under) 0.42f else 0.64f))
        val instruction = TextLine(cell.height * 0.3f, top + cell.height * (if (under) 0.8f else 0.62f))
        val lines = if (under) {
            layout.text.stack(top, cell.bottom.toFloat(), distance, instruction)
        } else {
            listOf(distance, instruction).flatMap { layout.text.stack(top, cell.bottom.toFloat(), it) }
        }
        paint.use(lines.first().size)
        canvas.drawText(fit(paint, step.distance, cell.right - x), x, lines.first().baseline, paint)
        if (!expanded || lines.size < 2) return
        val left = if (under) x else x + paint.measureText(words.format(DashboardWord.DISTANCE_KILOMETRES, "00.0")) + layout.margin
        paint.color = palette.dim
        paint.use(lines.last().size)
        shrinkToFit(paint, layout.text, step.instruction, cell.right - left)
        canvas.drawText(fit(paint, step.instruction, cell.right - left), left, lines.last().baseline, paint)
    }

    /**
     * Routes: a road forking in two, drawn from strokes as the speaker beside it is. The
     * stem comes up from the bottom and splits into two branches, each ending in an arrow.
     * Lit in the accent while Routes is open, so a second press is seen to close it.
     */
    private fun drawRoutesButton(canvas: Canvas, paint: Paint, box: Box, trip: TripPanel, palette: DashboardPalette) {
        if (box.width <= 0 || box.height <= 0) return
        paint.style = Paint.Style.FILL
        paint.color = if (trip.routesPressed) palette.accent else palette.button
        canvas.drawRoundRect(rect(box), CORNER, CORNER, paint)
        val s = minOf(box.width, box.height) * 0.8f
        val cx = box.centerX.toFloat()
        val cy = box.centerY.toFloat()
        paint.color = if (trip.routesOpen && !trip.routesPressed) palette.accent else palette.text
        val join = paint.strokeJoin
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = maxOf(2f, s * 0.1f)
        val fork = cy + s * 0.05f
        val tipY = cy - s * 0.36f
        val spread = s * 0.3f
        canvas.drawLine(cx, cy + s * 0.42f, cx, fork, paint)
        for (side in floatArrayOf(-1f, 1f)) {
            val tipX = cx + side * spread
            canvas.drawPath(
                Path().apply {
                    moveTo(cx, fork)
                    cubicTo(cx, fork - s * 0.14f, tipX, fork - s * 0.16f, tipX, tipY + s * 0.1f)
                    lineTo(tipX, tipY)
                },
                paint,
            )
            // The arrowhead, a small chevron on each branch's end.
            val head = s * 0.12f
            canvas.drawLine(tipX, tipY, tipX - head, tipY + head, paint)
            canvas.drawLine(tipX, tipY, tipX + head, tipY + head, paint)
        }
        paint.strokeJoin = join
        paint.style = Paint.Style.FILL
    }

    /**
     * "+7 min traffic" on the trip panel's caption line (P9.4), in the warning
     * colour, left of the time remaining, which already includes the delay. "arrive ·" stays
     * in front of it where both fit; where they do not, the label takes the caption's place,
     * since the big clock time under it reads as an arrival either way. Brought down to fit
     * rather than cut, to three quarters of its size at most and never under the floor.
     */
    private fun drawTripTraffic(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        line: PlacedLine,
        /** What the time remaining leaves of the line. */
        room: Float,
        label: String,
        words: DashboardWords,
        palette: DashboardPalette,
    ) {
        val summary = layout.tripSummary
        paint.use(line.size)
        // The caption's own words around the label, whichever side the wording puts them.
        val whole = words.format(DashboardWord.TRIP_ARRIVE_TRAFFIC, label)
        val lead = whole.substringBefore(label)
        val tail = whole.substringAfter(label)
        var x = summary.x.toFloat()
        val baseline = line.baseline
        val fits = paint.measureText(whole) <= room
        if (fits) {
            paint.color = palette.dim
            canvas.drawText(lead, x, baseline, paint)
            x += paint.measureText(lead)
        } else {
            paint.shrink(layout.text, label, room, share = 0.75f)
        }
        paint.color = palette.warning
        canvas.drawText(fit(paint, label, summary.x + room - x), x, baseline, paint)
        if (fits && tail.isNotEmpty()) {
            x += paint.measureText(label)
            paint.color = palette.dim
            canvas.drawText(tail, x, baseline, paint)
        }
    }

    /**
     * The voice-guidance toggle (P8.2): a speaker drawn from strokes, as the
     * maneuver icons are. On, it is lit in the accent with two sound waves; off, it is dim
     * and slashed. Whenever speech cannot happen — no engine, or no Bluetooth output — a
     * small warning triangle sits at its top right whichever way it is set, so "why is it
     * silent" is answered from the driver's seat.
     */
    private fun drawVoiceToggle(canvas: Canvas, paint: Paint, box: Box, trip: TripPanel, palette: DashboardPalette) {
        if (box.width <= 0 || box.height <= 0) return
        paint.style = Paint.Style.FILL
        paint.color = if (trip.voicePressed) palette.accent else palette.button
        canvas.drawRoundRect(rect(box), CORNER, CORNER, paint)
        val s = minOf(box.width, box.height) * 0.8f
        val cx = box.centerX.toFloat()
        val cy = box.centerY.toFloat()
        val colour = when {
            trip.voicePressed -> palette.text
            trip.voiceOn -> palette.accent
            else -> palette.dim
        }
        // The speaker: a small box and the cone opening to the right of it.
        val left = cx - s * 0.36f
        val neck = left + s * 0.16f
        val mouth = left + s * 0.38f
        paint.color = colour
        canvas.drawRect(left, cy - s * 0.11f, neck, cy + s * 0.11f, paint)
        canvas.drawPath(
            Path().apply {
                moveTo(neck, cy - s * 0.11f)
                lineTo(mouth, cy - s * 0.3f)
                lineTo(mouth, cy + s * 0.3f)
                lineTo(neck, cy + s * 0.11f)
                close()
            },
            paint,
        )
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = maxOf(1.5f, s * 0.07f)
        if (trip.voiceOn) {
            for (r in floatArrayOf(s * 0.17f, s * 0.32f)) {
                canvas.drawArc(RectF(mouth - r, cy - r, mouth + r, cy + r), -45f, 90f, false, paint)
            }
        } else {
            // The slash, corner to corner across the speaker, in the text colour so it
            // reads over the dim speaker and the lit press alike.
            paint.color = palette.text
            canvas.drawLine(cx - s * 0.4f, cy - s * 0.4f, cx + s * 0.4f, cy + s * 0.4f, paint)
        }
        paint.style = Paint.Style.FILL
        if (trip.voiceWarning) {
            val t = s * 0.36f
            val right = box.right - maxOf(2f, box.width * 0.06f)
            val top = box.y + maxOf(2f, box.height * 0.05f)
            paint.color = palette.warning
            canvas.drawPath(
                Path().apply {
                    moveTo(right - t / 2f, top)
                    lineTo(right, top + t * 0.87f)
                    lineTo(right - t, top + t * 0.87f)
                    close()
                },
                paint,
            )
            paint.color = palette.button
            paint.strokeWidth = maxOf(1f, t * 0.12f)
            paint.style = Paint.Style.STROKE
            canvas.drawLine(right - t / 2f, top + t * 0.3f, right - t / 2f, top + t * 0.58f, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(right - t / 2f, top + t * 0.72f, maxOf(0.75f, t * 0.06f), paint)
        }
    }

    /**
     * The saved places, one a row, with the pressed one lit and a scrollbar along the
     * right edge whenever there are more rows than fit.
     *
     * Clipped to the list box: a list scrolled part-way has a row straddling each edge,
     * and drawing those in full would put text over the tile's label above and its
     * rounded corner below. An empty list says how to fill it, so a tile with nothing in
     * it reads as unconfigured rather than broken.
     */
    private fun drawFavorites(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val list = layout.favoritesList
        if (list.width <= 0 || list.height <= 0) return
        val favorites = snapshot.favorites
        if (favorites.isEmpty()) {
            // Two centred lines, sized to fit rather than cut off: the layout's
            // size is an estimate, so the real text is measured and the size brought down
            // further if either line would still overrun.
            paint.color = palette.dim
            paint.use(layout.text.of(layout.emptyFavoritesTextSize))
            val lines = listOf(snapshot.words[DashboardWord.FAVORITES_EMPTY], snapshot.words[DashboardWord.FAVORITES_EMPTY_HINT])
            paint.shrink(layout.text, lines.maxBy(paint::measureText), list.width.toFloat(), slack = 1f)
            paint.textAlign = Paint.Align.CENTER
            val gap = paint.textSize * 1.3f
            lines.forEachIndexed { line, text ->
                val y = list.centerY + (line - (lines.size - 1) / 2f) * gap + paint.textSize * 0.36f
                canvas.drawText(fit(paint, text, list.width.toFloat()), list.centerX.toFloat(), y, paint)
            }
            paint.textAlign = Paint.Align.LEFT
            return
        }

        val rowHeight = layout.favoriteRowHeight
        drawList(
            canvas, paint, layout, list, rowHeight, favorites.size, snapshot.favoritesScroll,
            snapshot.pressedFavorite, null, palette,
        ) { index, row, textWidth ->
            var x = (row.x + layout.margin).toFloat()
            var width = textWidth
            if (index == 0 && snapshot.recentFavorite) {
                // The recent destination, not a saved place: a history icon before its name.
                val radius = rowHeight * 0.17f
                drawHistory(canvas, paint, x + radius * 1.4f, row.y + rowHeight * 0.5f, radius, palette)
                val indent = radius * 3.4f
                x += indent
                width -= indent
            }
            paint.color = palette.text
            paint.use(layout.text.of(layout.favoriteTextHeight * 0.4f))
            canvas.drawText(fit(paint, favorites[index].name, width), x, row.y + rowHeight * 0.64f, paint)
        }
    }

    /**
     * A history icon, a clock face whose rim is an arrow turning back, drawn rather than
     * set in a font so it cannot fall back to a missing glyph. [radius] is the rim's; the
     * arrowhead reaches about [radius] * 0.4 past it on the left.
     */
    private fun drawHistory(
        canvas: Canvas,
        paint: Paint,
        cx: Float,
        cy: Float,
        radius: Float,
        palette: DashboardPalette,
    ) {
        paint.color = palette.dim
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1.5f, radius / 5f)
        paint.strokeCap = Paint.Cap.ROUND
        // The rim from nine o'clock, clockwise round to half past seven, open at the lower left.
        canvas.drawArc(cx - radius, cy - radius, cx + radius, cy + radius, 180f, 315f, false, paint)
        // The hands, at twelve and towards four.
        canvas.drawLine(cx, cy, cx, cy - radius * 0.55f, paint)
        canvas.drawLine(cx, cy, cx + radius * 0.42f, cy + radius * 0.28f, paint)
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = Paint.Style.FILL
        // The arrowhead at nine o'clock, pointing down: the way back round the face.
        val head = radius * 0.42f
        val path = Path()
        path.moveTo(cx - radius - head, cy - head * 0.2f)
        path.lineTo(cx - radius + head, cy - head * 0.2f)
        path.lineTo(cx - radius, cy + head * 0.9f)
        path.close()
        canvas.drawPath(path, paint)
    }

    /**
     * A scrolling list of rows in [list] (the favourites since P6.6, the notifications
     * since P7.8): [drawRow] draws each row that touches the box, given the width its text
     * may take; this draws the pressed or [lit] row's highlight, the hairlines between
     * rows, and the scrollbar along the right edge whenever there are more rows than fit.
     *
     * Clipped to the list box: a list scrolled part-way has a row straddling each edge,
     * and drawing those in full would put text over the tile's label above and its
     * rounded corner below.
     */
    internal fun drawList(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        list: Box,
        rowHeight: Int,
        count: Int,
        scroll: Int,
        pressed: Int,
        lit: Int?,
        palette: DashboardPalette,
        drawRow: (index: Int, row: Box, textWidth: Float) -> Unit,
    ) {
        val maxScroll = layout.listMaxScroll(list, rowHeight, count)
        val barWidth = if (maxScroll > 0) maxOf(2f, layout.margin / 2f) else 0f
        val textWidth = list.width - barWidth - 2f * layout.margin

        canvas.save()
        canvas.clipRect(rect(list))
        // Only the rows that touch the box are drawn; the rest are off the top or bottom.
        val first = maxOf(0, scroll / rowHeight)
        val last = minOf(count - 1, (scroll + list.height) / rowHeight)
        for (index in first..last) {
            val row = layout.listRow(list, rowHeight, index, scroll)
            if (pressed == index || lit == index) {
                paint.color = palette.button
                canvas.drawRoundRect(
                    row.x.toFloat(), row.y.toFloat(), row.right - barWidth, row.bottom.toFloat(),
                    CORNER, CORNER, paint,
                )
            }
            drawRow(index, row, textWidth)
            // A hairline under every row but the last, so rows read as rows.
            if (index < count - 1) {
                paint.color = palette.header
                canvas.drawRect(
                    (row.x + layout.margin).toFloat(), row.bottom - 1f,
                    row.right - barWidth - layout.margin, row.bottom.toFloat(), paint,
                )
            }
        }
        if (maxScroll > 0) {
            // Track the height of the box; thumb the fraction of the list in view, placed
            // by the fraction scrolled. The one thing on the tile that says there is more.
            paint.color = palette.header
            canvas.drawRect(list.right - barWidth, list.y.toFloat(), list.right.toFloat(), list.bottom.toFloat(), paint)
            val content = (count * rowHeight).toFloat()
            val thumb = maxOf(barWidth * 2f, list.height * list.height / content)
            val top = list.y + (list.height - thumb) * scroll / maxScroll
            paint.color = palette.dim
            canvas.drawRect(list.right - barWidth, top, list.right.toFloat(), top + thumb, paint)
        }
        canvas.restore()
    }

    /** A play-style triangle pointing right, or left when [right] is false. */
    internal fun triangle(canvas: Canvas, paint: Paint, x: Float, y: Float, size: Float, right: Boolean) {
        val direction = if (right) 1f else -1f
        val path = Path().apply {
            moveTo(x + direction * size, y)
            lineTo(x, y - size)
            lineTo(x, y + size)
            close()
        }
        canvas.drawPath(path, paint)
    }

    /**
     * What is drawn over the map pane: its border, the attribution OSM's licence
     * requires, the vehicle marker, the floating controls, and a reason when there is no
     * map to show.
     *
     * Everything but the border is inside the `ok` branch, because a pane with no map in
     * it has no geography to mark and nothing to zoom: a compass over an error message
     * would invite presses that could not do anything.
     */
    private fun drawMapOverlay(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val map = layout.map
        if (snapshot.mapStatus != "ok") {
            paint.color = palette.dim
            paint.use(layout.text.of(map.height / 22f))
            val status = "map: ${snapshot.mapStatus}"
            paint.shrink(layout.text, status, map.width.toFloat(), slack = 1f)
            val text = fit(paint, status, map.width.toFloat())
            canvas.drawText(text, map.centerX - paint.measureText(text) / 2f, map.centerY.toFloat(), paint)
        } else {
            // ODbL requires the source to be credited wherever the data is shown, and
            // the projected frame is the only place this map is ever shown. Drawn on
            // its own backing plate rather than straight onto the map: the map is
            // arbitrary colours underneath, and an attribution that disappears over a
            // dark forest or a light car park is not an attribution.
            // Sized and placed by the layout, which stacks the zoom bubbles above it.
            paint.use(layout.text.exempt(ExemptText.MAP_CREDIT, layout.attributionTextSize.toFloat()))
            val width = paint.measureText(ATTRIBUTION)
            val textX = map.right - layout.margin - width
            val textY = (layout.attributionTop + layout.attributionTextSize).toFloat()
            val padding = paint.textSize * 0.3f
            paint.color = palette.attributionPlate
            canvas.drawRect(
                textX - padding,
                textY - paint.textSize,
                textX + width + padding,
                textY + padding * 0.6f,
                paint,
            )
            paint.color = palette.attribution
            canvas.drawText(ATTRIBUTION, textX, textY, paint)
            drawAlternativeBubbles(canvas, paint, layout, snapshot, palette)
            drawVoicePins(canvas, paint, layout, snapshot, palette)
            drawVehicle(canvas, paint, map, snapshot, palette)
            drawMapControls(canvas, paint, layout, snapshot, palette)
            snapshot.poiButtons?.let { drawPoiButtons(canvas, paint, layout, it, palette) }
        }
        // P9.3: HERE's credit whenever traffic is drawn, or is in the time, or shaped the
        // route (HERE's terms, 6.4 a; docs/navigation.md, "Live traffic (HERE)"). Outside the
        // `ok` branch, because the arrival time owes it even over a pane with no map in it.
        if (snapshot.trafficAttributed) drawTrafficAttribution(canvas, paint, layout, palette, snapshot.trafficCredit)
        // Outside the `ok` branch too: the Home Assistant button has nothing to do with the
        // map, and a phone with no map data can still open the garage.
        snapshot.homeAssistant?.let {
            if (!layout.homeAssistantInHeader) drawHomeAssistant(canvas, paint, layout.homeAssistantBubble, it, palette, header = false)
        }
        // So is the map's own expand button: a map that fails while expanded can still be put back.
        if (!layout.arrangement.popup) {
            val expand = layout.mapExpand
            drawBubble(canvas, paint, expand, snapshot.pressedExpand == Pane.MAP, palette)
            drawExpandMark(
                canvas, paint, expand.centerX.toFloat(), expand.centerY.toFloat(), expand.width * 0.42f,
                layout.arrangement.expanded == Pane.MAP, palette.text,
            )
        }
        // The voice assistant's mic bubble, outside the `ok` branch for the same reason.
        snapshot.voiceButton?.let { drawVoiceBubble(canvas, paint, layout.voiceBubble, it, palette) }
        // The speed limit, outside the `ok` branch as well: it comes from the route.
        snapshot.speedLimit?.let { SpeedLimitDrawing.draw(canvas, paint, layout.text, it) }
        // Outside the map's `ok` branch: guidance does not need a map, and a driver
        // following a route with no map data still needs to know the next turn.
        val offer = snapshot.offer
        if (offer != null) {
            drawOfferCard(canvas, paint, layout, snapshot.turnCard, offer, snapshot.words, palette)
        } else {
            snapshot.turnCard?.let { drawTurnCard(canvas, paint, layout, it, palette) }
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, layout.height / 540f)
        paint.color = palette.tile
        canvas.drawRoundRect(rect(map), CORNER, CORNER, paint)
        paint.style = Paint.Style.FILL
    }

    /**
     * The turn card (P7.4): the maneuver's icon, the distance to it large, and
     * the street it turns onto on its own line; `Rerouting…` or `You have arrived` in that
     * line's place, with no distance.
     *
     * On a solid plate with a rim, like the attribution and for the same reason: the map
     * under it is any colour at all.
     */
    private fun drawTurnCard(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        card: TurnCard,
        palette: DashboardPalette,
    ) {
        val box = layout.turnCard
        if (box.width <= 0 || box.height <= 0) return
        drawCardPlate(canvas, paint, box, palette)
        drawTurn(canvas, paint, layout, card, layout.turnWords, layout.turnIcon, palette)
        drawLanes(canvas, paint, layout, card, false, palette)
    }

    /** The lane row along the bottom of the turn card, or of the turn's part while an [offer] is up. */
    private fun drawLanes(canvas: Canvas, paint: Paint, layout: DashboardLayout, card: TurnCard, offer: Boolean, palette: DashboardPalette) {
        val lanes = card.lanes ?: return
        LaneDrawing.draw(canvas, paint, lanes, lanes.indices.map { layout.laneCell(it, lanes.size, offer) }, palette)
    }

    /** The turn card's solid plate and rim. */
    private fun drawCardPlate(canvas: Canvas, paint: Paint, box: Box, palette: DashboardPalette) {
        paint.style = Paint.Style.FILL
        paint.color = palette.tile
        canvas.drawRoundRect(rect(box), CORNER, CORNER, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, rimWidth(box))
        paint.color = palette.bubbleRim
        canvas.drawRoundRect(rect(box), CORNER, CORNER, paint)
        paint.style = Paint.Style.FILL
    }

    private fun rimWidth(box: Box): Float = minOf(box.height, box.width) / 60f

    /**
     * The next turn in [box] with its icon at [icon]: the icon at the left and the distance
     * and street beside it, as the whole card has drawn it since P7.4.
     */
    private fun drawTurn(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        card: TurnCard,
        box: Box,
        icon: Box,
        palette: DashboardPalette,
    ) {
        drawManeuver(canvas, paint, layout.text, Maneuvers.glyph(card.maneuver, card.exit), icon, palette.accent, palette.dim, palette.tile)
        val glyphDrawn = Maneuvers.glyph(card.maneuver, card.exit).shape != GlyphShape.NONE
        val textX = (if (glyphDrawn) icon.right else box.x) + layout.margin.toFloat()
        val room = box.right - layout.margin - textX
        val h = box.height.toFloat()
        val distance = card.distance
        if (distance != null) {
            val typeface = paint.typeface
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.text
            val lines = layout.text.stack(
                box.y.toFloat(), box.bottom.toFloat(), TextLine(h * 0.4f, box.y + h * 0.5f), TextLine(h * 0.24f, box.y + h * 0.84f),
            )
            paint.use(lines.first().size)
            canvas.drawText(fit(paint, distance, room), textX, lines.first().baseline, paint)
            paint.typeface = typeface
            if (lines.size > 1) {
                paint.use(lines.last().size)
                canvas.drawText(fit(paint, card.line, room), textX, lines.last().baseline, paint)
            }
        } else {
            // One line, centred in the card: re-routing or arrived.
            paint.color = if (card.rerouting) palette.warning else palette.text
            paint.use(layout.text.of(h * 0.3f))
            canvas.drawText(fit(paint, card.line, room), textX, box.centerY + paint.textSize * 0.36f, paint)
        }
    }

    /**
     * The turn card divided for an offer (P9.6, docs/navigation.md, "Live traffic (HERE)"): the next turn in its
     * part — stacked, exactly as the whole card draws it; side by side, the icon over the
     * distance with the street dropped — and in the other, "Faster: −7 min" in bold, the
     * reason under it, and Take and Keep. Take is filled in the accent, as the press that
     * does something; Keep is a plain button. Guidance is drawn whatever the offer says:
     * with no turn to show ([card] null), its part is left empty rather than given away.
     */
    private fun drawOfferCard(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        card: TurnCard?,
        offer: OfferCard,
        words: DashboardWords,
        palette: DashboardPalette,
    ) {
        val box = layout.offerCard
        if (box.width <= 0 || box.height <= 0) return
        drawCardPlate(canvas, paint, box, palette)
        if (card != null) {
            if (layout.offerTurnStreet) {
                drawTurn(canvas, paint, layout, card, layout.offerTurnWords, layout.offerTurnIcon, palette)
            } else {
                drawTurnUnderIcon(canvas, paint, layout, card, palette)
            }
            drawLanes(canvas, paint, layout, card, true, palette)
        }
        // The line between the two parts, in the rim's colour.
        val part = layout.offerPart
        paint.color = palette.bubbleRim
        val hair = maxOf(1f, rimWidth(box))
        if (layout.offerTurnStreet) {
            canvas.drawRect(part.x + layout.margin.toFloat(), part.y.toFloat(), part.right - layout.margin.toFloat(), part.y + hair, paint)
        } else {
            canvas.drawRect(part.x.toFloat(), part.y + layout.margin.toFloat(), part.x + hair, layout.offerTurn.bottom - layout.margin.toFloat(), paint)
        }

        val text = layout.offerText
        if (text.width > 0 && text.height > 0) {
            val th = text.height.toFloat()
            val typeface = paint.typeface
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.text
            val lines = layout.text.stack(
                text.y.toFloat(), text.bottom.toFloat(), TextLine(th * 0.4f, text.y + th * 0.46f), TextLine(th * 0.28f, text.y + th * 0.86f),
            )
            paint.use(lines.first().size)
            paint.shrink(layout.text, offer.label, text.width.toFloat(), share = 0.45f)
            canvas.drawText(fit(paint, offer.label, text.width.toFloat()), text.x.toFloat(), lines.first().baseline, paint)
            paint.typeface = typeface
            if (lines.size > 1) {
                paint.color = palette.dim
                paint.use(lines.last().size)
                shrinkToFit(paint, layout.text, offer.reason, text.width.toFloat())
                canvas.drawText(fit(paint, offer.reason, text.width.toFloat()), text.x.toFloat(), lines.last().baseline, paint)
            }
        }
        DashboardLayout.OFFER_ACTIONS.forEachIndexed { index, action ->
            val button = layout.offerButton(index)
            if (button.width <= 0 || button.height <= 0) return@forEachIndexed
            val pressed = offer.pressed == action
            if (action == "take") {
                drawCallButton(canvas, paint, layout, button, words[DashboardWord.OFFER_TAKE], palette.accent, palette.tile, pressed, palette, 0.4f)
            } else {
                drawCallButton(canvas, paint, layout, button, words[DashboardWord.OFFER_KEEP], palette.button, palette.text, pressed, palette, 0.4f)
            }
        }
    }

    /**
     * The next turn in the side-by-side card's narrow part: the icon across its top and the
     * distance centred under it, or re-routing and arrived in small type. No street: the
     * part is too narrow for one.
     */
    private fun drawTurnUnderIcon(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        card: TurnCard,
        palette: DashboardPalette,
    ) {
        val part = layout.offerTurnWords
        val icon = layout.offerTurnIcon
        drawManeuver(canvas, paint, layout.text, Maneuvers.glyph(card.maneuver, card.exit), icon, palette.accent, palette.dim, palette.tile)
        val inset = maxOf(1, layout.margin / 2).toFloat()
        val room = part.width - 2 * inset
        val below = part.bottom - inset - icon.bottom
        if (room <= 0f || below <= 0f) return
        val typeface = paint.typeface
        paint.textAlign = Paint.Align.CENTER
        val distance = card.distance
        if (distance != null) {
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.text
            paint.use(layout.text.of(below * 0.75f))
            paint.shrink(layout.text, distance, room)
        } else {
            paint.color = if (card.rerouting) palette.warning else palette.text
            paint.use(layout.text.of(below * 0.45f))
        }
        val line = distance ?: card.line
        canvas.drawText(fit(paint, line, room), part.centerX.toFloat(), icon.bottom + below * 0.5f + paint.textSize * 0.36f, paint)
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = typeface
    }

    /**
     * The traffic credit (P9.3), [text], in its layout box above the ODbL credit, right-aligned,
     * on the same plate and in the same size, so the two credits read as a pair in either palette.
     */
    private fun drawTrafficAttribution(canvas: Canvas, paint: Paint, layout: DashboardLayout, palette: DashboardPalette, text: String) {
        val box = layout.trafficAttribution
        paint.use(layout.text.exempt(ExemptText.TRAFFIC_CREDIT, layout.attributionTextSize.toFloat()))
        val pad = paint.textSize * 0.3f
        val width = paint.measureText(text)
        val textX = box.right - pad - width
        paint.color = palette.attributionPlate
        canvas.drawRect(textX - pad, box.y.toFloat(), box.right.toFloat(), box.bottom.toFloat(), paint)
        paint.color = palette.attribution
        canvas.drawText(text, textX, box.y + pad + paint.textSize * 0.8f, paint)
    }

    /**
     * One maneuver icon (P7.4) in [box], from [Maneuvers.glyph] of the value the cluster
     * is sent. [colour] is the path taken, [faint] the road not taken, and [ground] what
     * it is drawn over, for the pin's hole.
     *
     * Drawn from strokes rather than set from a font, as ☀/☾ is, so no glyph can fall back
     * to a missing character; and in one small vocabulary — a stem from the bottom, a
     * branch at the maneuver's angle, an arrowhead — so every turn reads the same way.
     */
    private fun drawManeuver(
        canvas: Canvas,
        paint: Paint,
        text: TextSize.Scale,
        glyph: ManeuverGlyph,
        box: Box,
        colour: Int,
        faint: Int,
        ground: Int,
    ) {
        val s = minOf(box.width, box.height).toFloat()
        if (s <= 0f || glyph.shape == GlyphShape.NONE) return
        val cx = box.centerX.toFloat()
        val cy = box.centerY.toFloat()
        val bottom = cy + s * 0.42f
        paint.strokeWidth = s * 0.11f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        fun stroke(path: Path, c: Int) {
            paint.style = Paint.Style.STROKE
            paint.color = c
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
        }
        when (glyph.shape) {
            GlyphShape.TURN, GlyphShape.KEEP, GlyphShape.RAMP -> {
                val radians = Math.toRadians(glyph.degrees.toDouble())
                val dx = Math.sin(radians).toFloat()
                val dy = -Math.cos(radians).toFloat()
                val reach = s * (if (glyph.shape == GlyphShape.TURN) 0.3f else 0.28f)
                // A turn leans to one side; moving the stem the other way keeps the whole
                // icon about the middle of its box.
                val px = if (glyph.shape == GlyphShape.TURN) cx - dx * reach * 0.6f else cx
                val py = when {
                    glyph.shape != GlyphShape.TURN -> cy + s * 0.1f
                    glyph.degrees == 0 -> cy - s * 0.2f
                    Math.abs(glyph.degrees) > 90 -> cy - s * 0.12f
                    else -> cy + s * 0.05f
                }
                if (glyph.shape == GlyphShape.KEEP) {
                    // The fork's other side, faint, so "keep left" reads as a choice made.
                    stroke(Path().apply { moveTo(px, py); lineTo(px - dx * reach, py + dy * reach) }, faint)
                } else if (glyph.shape == GlyphShape.RAMP) {
                    // The road carrying straight on past the exit.
                    stroke(Path().apply { moveTo(px, py); lineTo(px, cy - s * 0.4f) }, faint)
                }
                val endX = if (glyph.degrees == 0) px else px + dx * reach
                val endY = if (glyph.degrees == 0) py else py + dy * reach
                stroke(Path().apply { moveTo(px, bottom); lineTo(px, py); lineTo(endX, endY) }, colour)
                arrowhead(canvas, paint, endX, endY, dx, dy, s, colour)
            }
            GlyphShape.U_TURN -> {
                // Up one leg, over the top, down the other; left-hand U-turns turn left.
                val side = if (glyph.degrees < 0) 1f else -1f
                val r = s * 0.16f
                val top = cy - s * 0.1f
                val path = Path().apply {
                    moveTo(cx + side * r, cy + s * 0.38f)
                    lineTo(cx + side * r, top)
                    arcTo(RectF(cx - r, top - r, cx + r, top + r), if (side > 0) 0f else 180f, if (side > 0) -180f else 180f)
                    lineTo(cx - side * r, cy + s * 0.1f)
                }
                stroke(path, colour)
                arrowhead(canvas, paint, cx - side * r, cy + s * 0.1f, 0f, 1f, s, colour)
            }
            GlyphShape.ROUNDABOUT -> drawRoundabout(canvas, paint, text, glyph, box, colour)
            GlyphShape.DESTINATION -> {
                // A map pin: a disc over a point, with a hole of the ground's colour.
                paint.style = Paint.Style.FILL
                paint.color = colour
                val headY = cy - s * 0.12f
                canvas.drawCircle(cx, headY, s * 0.2f, paint)
                canvas.drawPath(
                    Path().apply {
                        moveTo(cx - s * 0.17f, headY + s * 0.1f)
                        lineTo(cx + s * 0.17f, headY + s * 0.1f)
                        lineTo(cx, cy + s * 0.4f)
                        close()
                    },
                    paint,
                )
                paint.color = ground
                canvas.drawCircle(cx, headY, s * 0.08f, paint)
            }
            GlyphShape.NONE -> {}
        }
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
    }

    /** A ring over its stem, with the exit's number in it, or left of it where the ring is too small for the floor. */
    private fun drawRoundabout(canvas: Canvas, paint: Paint, text: TextSize.Scale, glyph: ManeuverGlyph, box: Box, colour: Int) {
        val s = minOf(box.width, box.height).toFloat()
        val ringY = box.centerY - s * 0.08f
        val r = s * 0.2f
        val wanted = s * 0.22f
        val beside = glyph.exit > 0 && text.raises(wanted) && text.of(wanted).px * TextSize.ASCENT > 2 * r - paint.strokeWidth
        // The ring makes room for a number beside it. The arrowhead is wider than the ring, on its own side.
        val cx = box.centerX + if (beside) s * (if (glyph.degrees < 0) 0.19f else 0.24f) else 0f
        paint.color = colour
        paint.style = Paint.Style.STROKE
        canvas.drawPath(Path().apply { moveTo(cx, box.centerY + s * 0.42f); lineTo(cx, ringY + r) }, paint)
        canvas.drawCircle(cx, ringY, r, paint)
        paint.style = Paint.Style.FILL
        // Which way round: counter-clockwise (right-hand traffic) goes up the
        // ring's right side, clockwise up its left.
        arrowhead(canvas, paint, cx - glyph.degrees * r, ringY + s * 0.02f, 0f, -1f, s * 0.7f, colour)
        if (glyph.exit <= 0) return
        val typeface = paint.typeface
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.use(text.of(wanted))
        // Left, never right: the distance is drawn right of the icon, and "3" beside "1.4 km" would read as 31.4.
        paint.textAlign = if (beside) Paint.Align.RIGHT else Paint.Align.CENTER
        val x = if (beside) box.centerX - s * 0.09f else cx
        canvas.drawText(glyph.exit.toString(), x, (if (beside) box.centerY.toFloat() else ringY) + paint.textSize * 0.36f, paint)
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = typeface
    }

    /** A filled arrowhead with its base centred on ([x], [y]), pointing along ([dx], [dy]). */
    private fun arrowhead(canvas: Canvas, paint: Paint, x: Float, y: Float, dx: Float, dy: Float, s: Float, colour: Int) {
        val length = s * 0.2f
        val half = s * 0.16f
        paint.style = Paint.Style.FILL
        paint.color = colour
        canvas.drawPath(
            Path().apply {
                moveTo(x + dx * length, y + dy * length)
                lineTo(x - dy * half, y + dx * half)
                lineTo(x + dy * half, y - dx * half)
                close()
            },
            paint,
        )
    }

    /**
     * The position source, wherever the map has put it.
     *
     * Clipped to the pane rather than trusted to stay inside it: a marker a pixel past
     * the edge would be drawn on the chrome beside the map, where it would read as a
     * vehicle sitting in the media pane.
     */
    private fun drawVehicle(
        canvas: Canvas,
        paint: Paint,
        map: Box,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        val (x, y) = snapshot.mapMarker ?: return
        canvas.save()
        canvas.clipRect(rect(map))
        val size = map.height / 60f
        val arrow = snapshot.mapArrow
        // The driver's colour (P7.2), with the rim that colour was chosen with: the dot
        // gets one too now, because a white or yellow dot on the day map has no edge
        // without it.
        val colour = snapshot.markerColour
        if (arrow == null) {
            paint.color = colour.fill
            canvas.drawCircle(x.toFloat(), y.toFloat(), size, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1.5f, size / 4f)
            paint.color = colour.rim
            canvas.drawCircle(x.toFloat(), y.toFloat(), size, paint)
            paint.style = Paint.Style.FILL
        } else {
            // A notched arrowhead with its tip along the direction of travel, pivoting on
            // the fix itself so it sits where the dot did. Bigger than the dot and rimmed,
            // because an arrow's thin tip is what disappears into a busy map first.
            val r = size * 2.2f
            canvas.translate(x.toFloat(), y.toFloat())
            canvas.rotate(arrow.toFloat())
            val path = Path().apply {
                moveTo(0f, -r)
                lineTo(r * 0.72f, r * 0.8f)
                lineTo(0f, r * 0.38f)
                lineTo(-r * 0.72f, r * 0.8f)
                close()
            }
            paint.color = colour.fill
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = maxOf(1.5f, r / 7f)
            paint.color = colour.rim
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
            paint.strokeJoin = Paint.Join.MITER
        }
        canvas.restore()
    }

    /**
     * The floating bubbles in the pane's bottom-left corner: recentre, and the compass
     * that switches between north-up and direction-of-travel-up; and in its bottom-right
     * corner, above the credit, + and − (P7.2).
     *
     * Translucent plates rather than opaque ones, so they read as floating over the map
     * instead of as holes punched in it, and so a street running under one is still
     * followable. They are drawn after the pane is punched, which is what puts them over
     * the map texture rather than under it.
     *
     * Each gets a rim, for the same reason the attribution gets a backing plate: the map
     * underneath is arbitrary colours, and the first lab frame had the plates vanish
     * into a dark navy suburb, leaving a needle and a crosshair floating on nothing.
     */
    private fun drawMapControls(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        DashboardLayout.MAP_ACTIONS.forEachIndexed { index, action ->
            val box = layout.mapBubble(index)
            val cx = box.centerX.toFloat()
            val cy = box.centerY.toFloat()
            val radius = box.width / 2f
            drawBubble(canvas, paint, box, snapshot.pressedMapBubble == action, palette)
            if (action == "recentre") {
                drawRecentre(canvas, paint, cx, cy, radius * 0.55f, snapshot.mapFollowing, palette)
            } else {
                // The needle points at north wherever the map has put north, so the
                // bubble says which way is up as well as being the way to change it.
                drawCompass(canvas, paint, cx, cy, radius * 0.58f, -snapshot.mapRotation.toDouble(), palette)
                if (snapshot.mapOrientation == MapOrientation.HEADING_UP) {
                    // A lit rim for the mode a glance cannot otherwise tell apart: due
                    // north on a straight northbound road looks exactly like north-up.
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = maxOf(2f, radius / 9f)
                    paint.color = palette.accent
                    canvas.drawCircle(cx, cy, radius - paint.strokeWidth / 2f, paint)
                }
            }
            paint.style = Paint.Style.FILL
        }
        // P7.2: + above −, bottom-right, one zoom level a press.
        DashboardLayout.ZOOM_ACTIONS.forEachIndexed { index, action ->
            val box = layout.zoomBubble(index)
            drawBubble(canvas, paint, box, snapshot.pressedZoom == action, palette)
            val cx = box.centerX.toFloat()
            val cy = box.centerY.toFloat()
            val arm = box.width * 0.24f
            val half = maxOf(1.5f, box.width / 22f)
            paint.color = palette.text
            canvas.drawRect(cx - arm, cy - half, cx + arm, cy + half, paint)
            if (action == "zoom-in") canvas.drawRect(cx - half, cy - arm, cx + half, cy + arm, paint)
        }
    }

    /**
     * The Home Assistant button: a house with a small circuit inside, after Home Assistant's
     * own mark. In the header it sits like Ⓟ and ☀/☾, lit the same way when pressed; over
     * the map it is a bubble. While a press is sending, an accent ring; once answered, green
     * with a tick or red with a cross for [Dashboard.HOME_ASSISTANT_RESULT_MS], the answer
     * and decline colours, with the shape saying it too for a driver who cannot tell the two
     * apart.
     */
    private fun drawHomeAssistant(
        canvas: Canvas,
        paint: Paint,
        box: Box,
        button: HomeAssistantButton,
        palette: DashboardPalette,
        header: Boolean,
    ) {
        val cx = box.centerX.toFloat()
        val cy = box.centerY.toFloat()
        // In the header, the disc the other icons' glyphs would fit, so it reads as one of them.
        val radius = if (header) box.height * 0.36f else box.width / 2f
        val answered = when (button.state) {
            HomeAssistantState.OK -> palette.answer
            HomeAssistantState.FAILED -> palette.decline
            else -> null
        }
        if (header) {
            paint.style = Paint.Style.FILL
            if (button.pressed) {
                paint.color = palette.tilePressed
                val inset = box.height / 20f
                canvas.drawRoundRect(box.x + inset, box.y + inset, box.right - inset, box.bottom - inset, CORNER, CORNER, paint)
            }
        } else {
            drawBubble(canvas, paint, box, button.pressed, palette)
        }
        if (answered != null) {
            paint.color = answered
            canvas.drawCircle(cx, cy, radius * 0.94f, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = maxOf(2f, radius / 9f)
        paint.color = if (answered != null) palette.onAction else palette.text
        val r = radius * 0.5f
        when (button.state) {
            HomeAssistantState.OK -> {
                val tick = Path()
                tick.moveTo(cx - r * 0.8f, cy)
                tick.lineTo(cx - r * 0.2f, cy + r * 0.6f)
                tick.lineTo(cx + r * 0.85f, cy - r * 0.6f)
                canvas.drawPath(tick, paint)
            }
            HomeAssistantState.FAILED -> {
                canvas.drawLine(cx - r * 0.6f, cy - r * 0.6f, cx + r * 0.6f, cy + r * 0.6f, paint)
                canvas.drawLine(cx + r * 0.6f, cy - r * 0.6f, cx - r * 0.6f, cy + r * 0.6f, paint)
            }
            else -> {
                // The house: a roof to a point and walls down to a flat floor.
                val house = Path()
                house.moveTo(cx - r * 0.8f, cy + r * 0.85f)
                house.lineTo(cx - r * 0.8f, cy - r * 0.1f)
                house.lineTo(cx, cy - r * 0.9f)
                house.lineTo(cx + r * 0.8f, cy - r * 0.1f)
                house.lineTo(cx + r * 0.8f, cy + r * 0.85f)
                house.close()
                canvas.drawPath(house, paint)
                // The circuit: a stem from the floor with a node at its top and one on each branch.
                paint.strokeWidth = maxOf(1.5f, radius / 14f)
                canvas.drawLine(cx, cy + r * 0.85f, cx, cy - r * 0.2f, paint)
                canvas.drawLine(cx, cy + r * 0.45f, cx - r * 0.35f, cy + r * 0.15f, paint)
                canvas.drawLine(cx, cy + r * 0.3f, cx + r * 0.35f, cy, paint)
                paint.style = Paint.Style.FILL
                val node = maxOf(1.5f, r * 0.13f)
                canvas.drawCircle(cx, cy - r * 0.25f, node, paint)
                canvas.drawCircle(cx - r * 0.38f, cy + r * 0.12f, node, paint)
                canvas.drawCircle(cx + r * 0.38f, cy - r * 0.03f, node, paint)
                if (button.state == HomeAssistantState.SENDING) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = maxOf(2f, radius / 9f)
                    paint.color = palette.accent
                    canvas.drawCircle(cx, cy, radius - paint.strokeWidth / 2f, paint)
                }
            }
        }
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
        paint.style = Paint.Style.FILL
    }

    /**
     * The live alternatives' "+6 min" bubbles: a rounded plate in the map bubbles' colours,
     * lit while pressed, with the time on it. Clipped to the pane like the vehicle marker.
     */
    private fun drawAlternativeBubbles(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        if (snapshot.alternativeBubbles.isEmpty()) return
        canvas.save()
        canvas.clipRect(rect(layout.map))
        for (bubble in snapshot.alternativeBubbles) {
            val box = bubble.box
            val radius = box.height / 2f
            paint.style = Paint.Style.FILL
            paint.color = if (bubble.pressed) palette.bubblePressed else palette.bubble
            canvas.drawRoundRect(rect(box), radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1f, radius / 8f)
            paint.color = palette.bubbleRim
            canvas.drawRoundRect(rect(box), radius, radius, paint)
            paint.style = Paint.Style.FILL
            paint.color = palette.text
            paint.use(layout.text.of(box.height * 0.5f))
            val label = fit(paint, bubble.label, box.width.toFloat())
            val width = paint.measureText(label)
            canvas.drawText(label, box.centerX - width / 2f, box.centerY + paint.textSize * 0.36f, paint)
        }
        canvas.restore()
    }

    /**
     * The voice panel's numbered pins: the alternatives' plates, filled with the accent and
     * numbered in [DashboardPalette.onAction] so they stand apart from a "+6 min"; pressed,
     * the pressed fill. Clipped to the pane like the alternatives.
     */
    private fun drawVoicePins(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
    ) {
        if (snapshot.voicePins.isEmpty()) return
        canvas.save()
        canvas.clipRect(rect(layout.map))
        val typeface = paint.typeface
        for (pin in snapshot.voicePins) {
            val box = pin.box
            val radius = box.height / 2f
            paint.style = Paint.Style.FILL
            paint.color = if (pin.pressed) palette.bubblePressed else palette.accent
            canvas.drawRoundRect(rect(box), radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1f, radius / 8f)
            paint.color = palette.bubbleRim
            canvas.drawRoundRect(rect(box), radius, radius, paint)
            paint.style = Paint.Style.FILL
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = if (pin.pressed) palette.text else palette.onAction
            paint.use(layout.text.of(box.height * 0.6f))
            val width = paint.measureText(pin.label)
            canvas.drawText(pin.label, box.centerX - width / 2f, box.centerY + paint.textSize * 0.36f, paint)
        }
        paint.typeface = typeface
        canvas.restore()
    }

    /**
     * The voice assistant's mic bubble: a microphone, a capsule over a stand. While a
     * conversation is open the bubble fills with the accent and the microphone takes
     * [DashboardPalette.onAction], so a driver can see the assistant is listening or waiting.
     */
    private fun drawVoiceBubble(canvas: Canvas, paint: Paint, box: Box, button: VoiceButton, palette: DashboardPalette) {
        drawBubble(canvas, paint, box, button.pressed, palette)
        val cx = box.centerX.toFloat()
        val cy = box.centerY.toFloat()
        val radius = box.width / 2f
        val lit = button.active && !button.pressed
        if (lit) {
            paint.color = palette.accent
            canvas.drawCircle(cx, cy, radius * 0.94f, paint)
        }
        val r = radius * 0.5f
        paint.color = if (lit) palette.onAction else palette.text
        // The capsule.
        val half = r * 0.42f
        canvas.drawRoundRect(cx - half, cy - r, cx + half, cy + r * 0.25f, half, half, paint)
        // The stand: a cradle round the capsule's lower half, a stem and a foot.
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = maxOf(2f, radius / 12f)
        canvas.drawArc(cx - r * 0.75f, cy - r * 0.55f, cx + r * 0.75f, cy + r * 0.45f, 0f, 180f, false, paint)
        canvas.drawLine(cx, cy + r * 0.45f, cx, cy + r * 0.85f, paint)
        canvas.drawLine(cx - r * 0.4f, cy + r * 0.85f, cx + r * 0.4f, cy + r * 0.85f, paint)
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = Paint.Style.FILL
    }

    /**
     * The voice assistant's conversation panel, over the media pane and both tiles like the
     * keypad: the title, the status ("Listening…") in the accent, the message wrapped to four
     * lines or the pick list, then the primary button in the accent and Cancel. The words
     * are drawn here and nowhere else.
     */
    private fun drawVoicePanel(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        view: VoicePanelView,
        words: DashboardWords,
        palette: DashboardPalette,
    ) {
        val panel = layout.voicePanel
        if (panel.width <= 0 || panel.height <= 0) return
        drawPopupPlate(canvas, paint, panel, palette)

        val content = view.content
        val typeface = paint.typeface
        val title = layout.voicePanelTitle
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.color = palette.text
        paint.use(layout.text.of(title.height * 0.55f))
        shrinkToFit(paint, layout.text, content.title, title.width.toFloat())
        canvas.drawText(fit(paint, content.title, title.width.toFloat()), title.x.toFloat(), title.y + title.height * 0.72f, paint)
        paint.typeface = typeface

        content.status?.let { status ->
            val box = layout.voicePanelStatus
            paint.color = palette.accent
            paint.use(layout.text.of(box.height * 0.7f))
            shrinkToFit(paint, layout.text, status, box.width.toFloat())
            canvas.drawText(fit(paint, status, box.width.toFloat()), box.x.toFloat(), box.y + box.height * 0.8f, paint)
        }

        val body = layout.voicePanelBody
        content.body?.let { text ->
            paint.color = palette.text
            paint.use(layout.text.of(panel.height / 14f))
            val step = paint.textSize * 1.25f
            var y = body.y + paint.textSize
            val lines = (((body.height - paint.textSize) / step).toInt() + 1).coerceIn(1, 4)
            for (line in WeatherDrawing.wrap(paint, text, body.width.toFloat(), lines)) {
                canvas.drawText(line, body.x.toFloat(), y, paint)
                y += step
            }
        }

        val count = content.rows.size
        for (index in 0 until minOf(count, DashboardLayout.VOICE_PANEL_ROWS)) {
            val row = content.rows[index]
            val box = layout.voicePanelRow(index, count)
            if (index == view.pressedRow) {
                paint.color = palette.tilePressed
                canvas.drawRoundRect(rect(box), CORNER / 2, CORNER / 2, paint)
            }
            val left = (box.x + layout.margin / 2).toFloat()
            val width = (box.width - layout.margin).toFloat()
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.text
            val lines = placeRow(layout, box)
            paint.use(lines.first().size)
            shrinkToFit(paint, layout.text, row.label, width)
            canvas.drawText(fit(paint, row.label, width), left, lines.first().baseline, paint)
            paint.typeface = typeface
            if (lines.size < 2) continue
            paint.use(lines.last().size)
            shrinkToFit(paint, layout.text, row.detail, width)
            paint.color = palette.dim
            canvas.drawText(fit(paint, row.detail, width), left, lines.last().baseline, paint)
        }
        paint.typeface = typeface

        content.primary?.let {
            drawCallButton(
                canvas, paint, layout, layout.voicePanelButton(0), it, palette.accent, palette.onAction,
                view.pressedButton == "primary", palette, 0.42f,
            )
        }
        drawCallButton(
            canvas, paint, layout, layout.voicePanelButton(1), words[DashboardWord.CANCEL], palette.button, palette.text,
            view.pressedButton == "cancel", palette, 0.42f,
        )
    }

    /**
     * P11.5: Gas, Food and Shop along the top of the map pane, plates like the bubbles'
     * with a rounded end, each with its marker's colour as a dot before the word. Lit, the
     * plate fills with the accent and the word takes [DashboardPalette.onAction], the pair
     * already held to 4.5:1 for the call buttons' words; pressed, it takes the pressed fill.
     */
    private fun drawPoiButtons(canvas: Canvas, paint: Paint, layout: DashboardLayout, buttons: PoiButtons, palette: DashboardPalette) {
        PoiRules.ORDER.forEachIndexed { index, kind ->
            val box = layout.poiButton(index, buttons.top)
            val lit = kind in buttons.lit
            val radius = box.height / 2f
            paint.style = Paint.Style.FILL
            paint.color = when {
                buttons.pressed == kind -> palette.bubblePressed
                lit -> palette.accent
                else -> palette.bubble
            }
            canvas.drawCircle(box.centerX.toFloat(), box.centerY.toFloat(), radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1f, radius / 16f)
            paint.color = palette.bubbleRim
            canvas.drawCircle(box.centerX.toFloat(), box.centerY.toFloat(), radius, paint)
            paint.style = Paint.Style.FILL
            // The map marker's own icon, so a button and the markers it shows look alike;
            // dimmed while off, full while lit on the accent.
            val icon = poiButtonIcon(kind, (box.height * 0.74f).toInt())
            val alpha = paint.alpha
            paint.alpha = if (lit || buttons.pressed == kind) 255 else 150
            canvas.drawBitmap(icon, box.centerX - icon.width / 2f, box.centerY - icon.height / 2f, paint)
            paint.alpha = alpha
        }
    }

    /** One icon per kind and size, made once: [PoiMarkerArt] allocates a bitmap each call. */
    private val poiButtonIcons = HashMap<Pair<PoiKind, Int>, android.graphics.Bitmap>()

    private fun poiButtonIcon(kind: PoiKind, size: Int): android.graphics.Bitmap =
        poiButtonIcons.getOrPut(kind to size) { PoiMarkerArt.draw(kind, size) }

    /**
     * P11.5: the POI card in the flex tile: one place large — its name, what it is
     * and how far, and the open-now line when its hours parse — or up to three, one row each
     * with the chosen one lit (P11.5a's stops). Go (or Add stop) in the accent and Close
     * along the bottom. The names are drawn here and nowhere else.
     */
    private fun drawPoiCard(canvas: Canvas, paint: Paint, layout: DashboardLayout, card: PoiCardView, words: DashboardWords, palette: DashboardPalette) {
        val list = layout.poiCardList
        if (list.width <= 0 || list.height <= 0) return
        val typeface = paint.typeface
        card.message?.takeIf { card.rows.isEmpty() }?.let { message ->
            // A notice (P11.5a: nothing ahead): its one line, and Close alone in its usual place.
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.color = palette.text
            paint.use(layout.text.of(minOf(list.height * 0.2f, list.width / 11f)))
            val margin = maxOf(3f, layout.margin / 2f)
            canvas.drawText(fit(paint, message, list.width - 2 * margin), list.x + margin, list.y + list.height * 0.4f, paint)
            paint.typeface = typeface
            drawCallButton(
                canvas, paint, layout, layout.poiCardButton(1), words[DashboardWord.CLOSE], palette.button, palette.text,
                card.pressed == "close", palette, 0.42f,
            )
            return
        }
        if (card.rows.isEmpty()) return
        val count = card.rows.size
        card.rows.forEachIndexed { index, row ->
            val box = layout.poiCardRow(index, count)
            if (count > 1 && (index == card.selected || index == card.pressedRow)) {
                paint.color = palette.tilePressed
                canvas.drawRoundRect(rect(box), CORNER / 2, CORNER / 2, paint)
            }
            val x = (box.x + layout.margin / 2).toFloat()
            val textWidth = (box.width - layout.margin).toFloat()
            // The kind's colour as a bar at the left, tying the row to its marker.
            row.kind?.let { kind ->
                paint.color = PoiRules.colour(kind)
                val bar = maxOf(3f, layout.margin / 2f)
                canvas.drawRect(box.x.toFloat(), box.y + box.height * 0.15f, box.x + bar, box.bottom - box.height * 0.15f, paint)
            }
            val left = x + maxOf(3f, layout.margin / 2f)
            val width = textWidth - maxOf(3f, layout.margin / 2f)
            if (count == 1) {
                val h = box.height.toFloat()
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.color = palette.text
                val small = minOf(h * 0.19f, list.width / 12f)
                val lines = layout.text.stack(
                    box.y.toFloat(), box.bottom.toFloat(),
                    TextLine(minOf(h * 0.26f, list.width / 9f), box.y + h * 0.3f), TextLine(small, box.y + h * 0.6f), TextLine(small, box.y + h * 0.88f),
                )
                paint.use(lines.first().size)
                canvas.drawText(fit(paint, row.name, width), left, lines.first().baseline, paint)
                paint.typeface = typeface
                lines.getOrNull(1)?.let { line ->
                    paint.use(line.size)
                    paint.color = palette.dim
                    canvas.drawText(fit(paint, row.detail, width), left, line.baseline, paint)
                }
                val open = lines.getOrNull(2)
                if (row.open != null && open != null) {
                    paint.color = if (row.closed) palette.warning else palette.text
                    canvas.drawText(fit(paint, row.open, width), left, open.baseline, paint)
                }
            } else {
                val lines = placeRow(layout, box)
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.color = palette.text
                paint.use(lines.first().size)
                canvas.drawText(fit(paint, row.name, width), left, lines.first().baseline, paint)
                paint.typeface = typeface
                if (lines.size > 1) {
                    paint.use(lines.last().size)
                    paint.color = palette.dim
                    val detail = if (row.open != null) "${row.detail} · ${row.open}" else row.detail
                    canvas.drawText(fit(paint, detail, width), left, lines.last().baseline, paint)
                }
            }
        }
        paint.typeface = typeface
        drawCallButton(
            canvas, paint, layout, layout.poiCardButton(0), card.primary, palette.accent, palette.onAction,
            card.pressed == "primary", palette, 0.42f,
        )
        drawCallButton(
            canvas, paint, layout, layout.poiCardButton(1), words[DashboardWord.CLOSE], palette.button, palette.text,
            card.pressed == "close", palette, 0.42f,
        )
    }

    /** A place's name over its detail, in a row of the POI card or of the voice panel's pick list. */
    private fun placeRow(layout: DashboardLayout, box: Box): List<PlacedLine> {
        val h = box.height.toFloat()
        return layout.text.stack(
            box.y.toFloat(), box.bottom.toFloat(), TextLine(h * 0.38f, box.y + h * 0.44f), TextLine(h * 0.28f, box.y + h * 0.86f),
        )
    }

    /** One floating plate with its rim, lit while pressed. */
    internal fun drawBubble(canvas: Canvas, paint: Paint, box: Box, pressed: Boolean, palette: DashboardPalette) {
        val cx = box.centerX.toFloat()
        val cy = box.centerY.toFloat()
        val radius = box.width / 2f
        paint.style = Paint.Style.FILL
        paint.color = if (pressed) palette.bubblePressed else palette.bubble
        canvas.drawCircle(cx, cy, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, radius / 16f)
        paint.color = palette.bubbleRim
        canvas.drawCircle(cx, cy, radius - paint.strokeWidth / 2f, paint)
        paint.style = Paint.Style.FILL
    }

    /**
     * A crosshair over a dot. Accent while the map is following the vehicle and plain
     * when it is not, so the bubble reports the state it changes.
     */
    private fun drawRecentre(
        canvas: Canvas,
        paint: Paint,
        cx: Float,
        cy: Float,
        radius: Float,
        following: Boolean,
        palette: DashboardPalette,
    ) {
        paint.color = if (following) palette.accent else palette.text
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1.5f, radius / 6f)
        canvas.drawCircle(cx, cy, radius * 0.6f, paint)
        val tick = radius * 0.45f
        canvas.drawLine(cx, cy - radius, cx, cy - radius + tick, paint)
        canvas.drawLine(cx, cy + radius, cx, cy + radius - tick, paint)
        canvas.drawLine(cx - radius, cy, cx - radius + tick, cy, paint)
        canvas.drawLine(cx + radius, cy, cx + radius - tick, cy, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, radius * 0.22f, paint)
    }

    /**
     * A clock time from [x] at [size], with a 12-hour time's AM/PM marker after it at
     * [markerSize] ([ClockFormat.split]), so "6:40 PM" takes little more room than
     * "18:40". Anything else is drawn whole at [size]. The digits are cut to [width]
     * like any text, and the marker is left out rather than cut, or where the two would be
     * wider than [markerRoom]. Returns the width drawn.
     */
    private fun drawClock(
        canvas: Canvas,
        paint: Paint,
        sizes: TextSize.Scale,
        time: String,
        x: Float,
        line: PlacedLine,
        markerSize: Float,
        width: Float,
        markerRoom: Float,
    ): Float {
        val (digits, marker) = ClockFormat.split(time)
        val baseline = line.baseline
        paint.use(line.size)
        val text = fit(paint, digits, width)
        canvas.drawText(text, x, baseline, paint)
        var drawn = paint.measureText(text)
        if (marker != null && text == digits) {
            val gap = line.size.px * 0.12f
            paint.use(sizes.of(markerSize))
            val markerWidth = paint.measureText(marker)
            if (drawn + gap + markerWidth <= minOf(width, markerRoom)) {
                canvas.drawText(marker, x + drawn + gap, baseline, paint)
                drawn += gap + markerWidth
            }
            paint.use(line.size)
        }
        return drawn
    }

    internal fun rect(box: Box) =
        RectF(box.x.toFloat(), box.y.toFloat(), box.right.toFloat(), box.bottom.toFloat())

    /** [text] truncated with an ellipsis to [width] pixels under [paint]. */
    internal fun fit(paint: Paint, text: String, width: Float): String {
        if (width <= 0f) return ""
        if (paint.measureText(text) <= width) return text
        val room = width - paint.measureText(ELLIPSIS)
        if (room <= 0f) return ELLIPSIS
        return text.take(paint.breakText(text, true, room, null)) + ELLIPSIS
    }

    /**
     * Lowers [paint]'s text size until [text] fits [width], to no less than [MIN_SHRINK]
     * of the size it had nor the floor; [fit] ellipsizes whatever is still too long.
     */
    internal fun shrinkToFit(paint: Paint, sizes: TextSize.Scale, text: String, width: Float) =
        paint.shrink(sizes, text, width, slack = 0.97f, share = MIN_SHRINK)

    /** The eight-point compass name for a bearing in degrees. */
    fun compassPoint(bearing: Double): DashboardWord {
        val normalised = ((bearing % 360) + 360) % 360
        return POINTS[(Math.round(normalised / 45.0).toInt()) % 8]
    }

    private val POINTS = listOf(
        DashboardWord.COMPASS_N, DashboardWord.COMPASS_NE, DashboardWord.COMPASS_E, DashboardWord.COMPASS_SE,
        DashboardWord.COMPASS_S, DashboardWord.COMPASS_SW, DashboardWord.COMPASS_W, DashboardWord.COMPASS_NW,
    )
    private val TAIL = Math.toRadians(140.0)
    internal const val CORNER = 12f
    private const val ELLIPSIS = "…"
    private const val MIN_SHRINK = 0.7f

    /** The trip panel's expand mark, as a share of [tripMarkRoom]. */
    private const val TRIP_MARK = 0.7f

    /** A later maneuver's distance, as a share of its cell's height. */
    private const val LATER_DISTANCE = 0.36f
    private const val ATTRIBUTION = "© OpenStreetMap contributors (ODbL)"
}
