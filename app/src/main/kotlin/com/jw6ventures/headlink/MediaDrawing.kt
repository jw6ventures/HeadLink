package com.jw6ventures.headlink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.jw6ventures.headlink.DashboardDrawing.CORNER
import com.jw6ventures.headlink.DashboardDrawing.fit
import com.jw6ventures.headlink.DashboardDrawing.rect
import com.jw6ventures.headlink.DashboardDrawing.shrinkToFit
import com.jw6ventures.headlink.DashboardDrawing.triangle

/**
 * Paints the media pane in each of its shapes ([MediaForm]): what is playing with its three
 * buttons, or the player apps while nothing is. [DashboardDrawing] calls in; what is where is
 * [MediaBoxes]' and [DashboardLayout]'s.
 */
object MediaDrawing {
    /** The idle pane's hint as a share of its box: as designed, and brought down to fit. */
    private const val HINT_SIZE = 0.55f
    private const val HINT_LEAST = 0.4f

    fun draw(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
        art: Bitmap?,
    ) {
        val pane = layout.media
        if (pane.width <= 0 || pane.height <= 0) return
        paint.color = palette.tile
        canvas.drawRoundRect(rect(pane), CORNER, CORNER, paint)
        val form = layout.arrangement.media
        when {
            !snapshot.mediaIdle -> drawPlaying(canvas, paint, layout, snapshot, palette, art)
            form == MediaForm.STRIP -> drawStrip(canvas, paint, layout, snapshot, palette)
            form == MediaForm.EXPANDED -> {
                paint.color = palette.dim
                val list = layout.playersList(true)
                paint.use(layout.text.of((list.y - pane.y) * 0.42f))
                canvas.drawText(snapshot.words[DashboardWord.MEDIA_PLAYERS], (pane.x + layout.margin).toFloat(), pane.y + (list.y - pane.y) * 0.64f, paint)
                drawPlayerList(canvas, paint, layout, snapshot, palette)
            }
            // P7.5: nothing is playing, so the pane offers what could be.
            else -> drawPlayers(canvas, paint, layout, snapshot, palette)
        }
        drawExpand(canvas, paint, layout, snapshot, palette)
    }

    private fun drawPlaying(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        palette: DashboardPalette,
        art: Bitmap?,
    ) {
        // The strip is still up for the moment a finger holds the change back.
        if (layout.arrangement.media == MediaForm.STRIP) {
            drawStripText(canvas, paint, layout, snapshot.title ?: snapshot.nowPlaying.orEmpty(), palette.text)
            return
        }
        drawAlbumArt(canvas, paint, layout.albumArt, palette, art)
        when (layout.arrangement.media) {
            MediaForm.COMPACT -> drawCompactText(canvas, paint, layout, snapshot, palette)
            MediaForm.WHOLE, MediaForm.EXPANDED -> drawLargeText(canvas, paint, layout, snapshot, palette)
            else -> drawText(canvas, paint, layout, snapshot, palette)
        }
        snapshot.mediaProgress?.let { drawProgress(canvas, paint, layout, it, palette) }
        drawTransport(canvas, paint, layout, snapshot, palette)
        if (layout.arrangement.media == MediaForm.EXPANDED) drawPlayerList(canvas, paint, layout, snapshot, palette)
    }

    private fun title(snapshot: Dashboard.Snapshot): String = snapshot.title ?: snapshot.nowPlaying ?: snapshot.words[DashboardWord.MEDIA_NONE]

    private fun artist(snapshot: Dashboard.Snapshot): String = snapshot.artist ?: snapshot.transport ?: ""

    /**
     * Title, artist, and the album with the player app after it, over the transport buttons.
     * With neither of the last two the first two are drawn larger, as they were before.
     */
    private fun drawText(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        val h = layout.media.height.toFloat()
        val y = layout.media.y.toFloat()
        val more = snapshot.album != null || snapshot.playerApp != null
        val x = layout.mediaText.x.toFloat()
        val width = layout.mediaText.width.toFloat()
        val designed = if (more) {
            arrayOf(TextLine(h / 7.8f, y + h * 0.165f), TextLine(h / 11f, y + h * 0.275f), TextLine(h / 13f, y + h * 0.37f))
        } else {
            arrayOf(TextLine(h / 7f, y + h * 0.25f), TextLine(h / 10f, y + h * 0.38f))
        }
        val lines = layout.text.stack(y, layout.mediaText.bottom.toFloat(), *designed)
        paint.color = palette.text
        paint.use(lines.first().size)
        if (layout.arrangement.stacked) shrinkToFit(paint, layout.text, title(snapshot), width)
        canvas.drawText(fit(paint, title(snapshot), width), x, lines.first().baseline, paint)
        paint.color = palette.dim
        lines.getOrNull(1)?.let { line ->
            paint.use(line.size)
            canvas.drawText(fit(paint, artist(snapshot), width), x, line.baseline, paint)
        }
        lines.getOrNull(2)?.let { line ->
            paint.use(line.size)
            canvas.drawText(albumAndPlayer(paint, snapshot, width), x, line.baseline, paint)
        }
    }

    /** "Album · Player", the album cut first: which app is playing is the shorter and the one to act on. */
    private fun albumAndPlayer(paint: Paint, snapshot: Dashboard.Snapshot, width: Float): String {
        val player = snapshot.playerApp ?: return fit(paint, snapshot.album.orEmpty(), width)
        val album = snapshot.album ?: return fit(paint, player, width)
        val tail = " · $player"
        val room = width - paint.measureText(tail)
        return if (room < width / 4) fit(paint, player, width) else fit(paint, album, room) + tail
    }

    /** Two lines, the second with everything but the title: what a narrow side beside two tiles leaves. */
    private fun drawCompactText(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        val box = layout.mediaText
        // Raised to the floor, the two lines have everything over the buttons to themselves.
        val lines = layout.text.stack(
            layout.media.y.toFloat(), layout.mediaButton(0).y.toFloat(),
            TextLine(box.height * 0.52f, box.y + box.height * 0.45f), TextLine(box.height * 0.38f, box.y + box.height * 0.92f),
        )
        paint.color = palette.text
        paint.use(lines.first().size)
        canvas.drawText(fit(paint, title(snapshot), box.width.toFloat()), box.x.toFloat(), lines.first().baseline, paint)
        if (lines.size < 2) return
        paint.color = palette.dim
        paint.use(lines.last().size)
        val rest = listOfNotNull(snapshot.artist, snapshot.album, snapshot.playerApp).joinToString(" · ")
        canvas.drawText(fit(paint, rest, box.width.toFloat()), box.x.toFloat(), lines.last().baseline, paint)
    }

    /**
     * A line each for the title, the artist, the album and the player, in the middle of their
     * box, the ones under the title all the size the longest of them needs.
     */
    private fun drawLargeText(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        val box = layout.mediaText
        val step = minOf(box.height / 4.4f, layout.tileLineHeight)
        val width = box.width.toFloat()
        paint.use(layout.text.of(step * 0.66f))
        // As many as have their lines clear of each other at the smallest text size, the title first.
        val lineHeight = TextSize.heightOf(layout.text.of(step * 0.66f))
        val room = if (lineHeight <= step) 4 else maxOf(1, (box.height / lineHeight).toInt())
        val lines = listOfNotNull(title(snapshot), snapshot.artist, snapshot.album, snapshot.playerApp).take(room)
        lines.drop(1).maxByOrNull { paint.measureText(it) }?.let { shrinkToFit(paint, layout.text, it, width) }
        val small = paint.textSize
        var y = box.y + (box.height - lines.size * step) / 2f
        lines.forEachIndexed { index, line ->
            y += step
            paint.color = if (index == 0) palette.text else palette.dim
            paint.use(layout.text.of(if (index == 0) step * 0.85f else small))
            if (index == 0) shrinkToFit(paint, layout.text, line, width)
            canvas.drawText(fit(paint, line, width), box.x.toFloat(), y - step * 0.22f, paint)
        }
    }

    private fun drawTransport(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        DashboardLayout.MEDIA_ACTIONS.forEachIndexed { index, action ->
            val button = layout.mediaButton(index)
            paint.color = if (snapshot.pressedMedia == action) palette.accent else palette.button
            canvas.drawRoundRect(rect(button), CORNER, CORNER, paint)
            paint.color = palette.text
            val size = button.height * 0.3f
            val cx = button.centerX.toFloat()
            val cy = button.centerY.toFloat()
            when (action) {
                "previous" -> {
                    triangle(canvas, paint, cx + size * 0.5f, cy, size, false)
                    canvas.drawRect(cx - size * 0.8f, cy - size, cx - size * 0.55f, cy + size, paint)
                }
                "next" -> {
                    triangle(canvas, paint, cx - size * 0.5f, cy, size, true)
                    canvas.drawRect(cx + size * 0.55f, cy - size, cx + size * 0.8f, cy + size, paint)
                }
                // One button, two meanings, and the icon has to say which: showing a
                // play triangle while audio is playing is how a driver ends up pressing
                // it twice.
                else -> if (snapshot.playing) {
                    canvas.drawRect(cx - size * 0.55f, cy - size, cx - size * 0.15f, cy + size, paint)
                    canvas.drawRect(cx + size * 0.15f, cy - size, cx + size * 0.55f, cy + size, paint)
                } else {
                    triangle(canvas, paint, cx - size * 0.3f, cy, size, true)
                }
            }
        }
    }

    /**
     * Elapsed time, a bar, and the track's length, in one row. The times are in the dim
     * colour and the filled part of the bar in the accent, so the eye finds the bar first
     * and the numbers only if it looks for them.
     */
    private fun drawProgress(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        progress: MediaProgress,
        palette: DashboardPalette,
    ) {
        val box = layout.mediaProgress
        if (box.width <= 0 || box.height <= 0) return
        val elapsed = progress.elapsed
        val duration = progress.duration
        paint.use(layout.text.of(box.height * 0.8f))
        paint.color = palette.dim
        // Raised to the floor, the digits are centred on the bar, over and under which they may reach.
        val baseline = box.y + if (layout.text.raises(box.height * 0.8f)) box.height * 0.5f + paint.textSize * 0.36f else box.height * 0.8f
        val gap = box.height * 0.5f
        val elapsedWidth = paint.measureText(elapsed)
        val durationWidth = paint.measureText(duration)
        canvas.drawText(elapsed, box.x.toFloat(), baseline, paint)
        canvas.drawText(duration, box.right - durationWidth, baseline, paint)

        val left = box.x + elapsedWidth + gap
        val right = box.right - durationWidth - gap
        if (right - left < box.height) return
        val thickness = maxOf(2f, box.height * 0.22f)
        val cy = box.y + box.height * 0.5f
        val radius = thickness / 2f
        paint.color = palette.button
        canvas.drawRoundRect(left, cy - radius, right, cy + radius, radius, radius, paint)
        val filled = left + (right - left) * progress.fraction
        if (filled > left) {
            paint.color = palette.accent
            canvas.drawRoundRect(left, cy - radius, maxOf(filled, left + thickness), cy + radius, radius, radius, paint)
        }
    }

    /**
     * The idle strip: the most recently used player's name and its Resume, answered in place
     * as the list's rows are. All of it but the expand button is the target.
     */
    private fun drawStrip(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        val player = snapshot.players.firstOrNull()
        if (player == null) {
            drawStripText(canvas, paint, layout, snapshot.words[DashboardWord.MEDIA_NOTHING_PLAYING], palette.dim)
            return
        }
        val area = layout.stripResume
        val inset = layout.margin / 2
        val row = Box(area.x + inset, area.y + inset, area.width - inset, area.height - 2 * inset)
        drawPlayerRow(canvas, paint, layout, snapshot, player, row, snapshot.pressedPlayer == 0, 0.42f, palette)
    }

    private fun drawStripText(canvas: Canvas, paint: Paint, layout: DashboardLayout, text: String, colour: Int) {
        val area = layout.stripResume
        paint.color = colour
        paint.use(layout.text.of(area.height * 0.36f))
        val x = (area.x + layout.margin).toFloat()
        canvas.drawText(fit(paint, text, area.right - x), x, area.centerY + paint.textSize * 0.36f, paint)
    }

    /** The expanded pane's player apps, scrolled and lit as every list here is. */
    private fun drawPlayerList(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        val list = layout.playersList(snapshot.mediaIdle)
        if (list.width <= 0 || list.height <= 0) return
        val players = snapshot.players
        if (players.isEmpty()) {
            paint.color = palette.dim
            paint.use(layout.text.of(minOf(list.height * 0.2f, list.width / 14f)))
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(fit(paint, snapshot.words[DashboardWord.MEDIA_PLAYERS_EMPTY], list.width.toFloat()), list.centerX.toFloat(), list.centerY + paint.textSize * 0.36f, paint)
            paint.textAlign = Paint.Align.LEFT
            return
        }
        DashboardDrawing.drawList(
            canvas, paint, layout, list, layout.playersRowHeight(snapshot.mediaIdle), players.size, snapshot.playersScroll,
            snapshot.pressedPlayer, null, palette,
        ) { index, row, textWidth ->
            val gap = maxOf(1, layout.margin / 4)
            val within = Box(row.x, row.y + gap, (textWidth + 2 * layout.margin).toInt(), row.height - 2 * gap)
            drawPlayerRow(canvas, paint, layout, snapshot, players[index], within, snapshot.pressedPlayer == index, 0.36f, palette)
        }
    }

    /**
     * One player app with its Resume button at the right. A press is answered on the row
     * itself: greyed with "Starting…" while it is pending, "Couldn't resume" in the warning
     * colour when it failed. The name is drawn and never logged (Player's KDoc): listening
     * history. [scale] is the text's share of the row's height.
     */
    private fun drawPlayerRow(
        canvas: Canvas,
        paint: Paint,
        layout: DashboardLayout,
        snapshot: Dashboard.Snapshot,
        player: Player,
        row: Box,
        pressed: Boolean,
        scale: Float,
        palette: DashboardPalette,
    ) {
        val button = layout.resumeButton(row)
        val pending = snapshot.resumePending == player.key
        val failed = !pending && snapshot.resumeFailed == player.key
        paint.color = if (pending) palette.dim else palette.text
        paint.use(layout.text.of(row.height * scale))
        val nameX = row.x + layout.margin.toFloat()
        canvas.drawText(
            fit(paint, player.label, button.x - layout.margin - nameX), nameX, row.centerY + paint.textSize * 0.36f, paint,
        )
        paint.color = when {
            pressed -> palette.accent
            pending -> palette.tilePressed
            else -> palette.button
        }
        canvas.drawRoundRect(rect(button), CORNER, CORNER, paint)
        val label = snapshot.words[
            when {
                pending -> DashboardWord.MEDIA_STARTING
                failed -> DashboardWord.MEDIA_RESUME_FAILED
                else -> DashboardWord.MEDIA_RESUME
            },
        ]
        paint.color = when {
            failed -> palette.warning
            pending -> palette.dim
            else -> palette.text
        }
        paint.use(layout.text.of(button.height * scale * 0.8f))
        val room = button.width - 2f * layout.margin
        val plain = !pending && !failed
        // A play triangle before the word, the transport buttons' own shape, so
        // the row reads as "play this" before the word is read. Left out where it would make
        // the word smaller.
        val lead = if (plain && paint.measureText(label) + paint.textSize <= room) 1f else 0f
        // Brought down to fit rather than cut: "Couldn't res…" says less than the
        // whole words a little smaller.
        // A little under the exact ratio: text width does not scale quite linearly
        // with size, and the first lab frame came out one pixel over and ellipsized.
        paint.shrink(layout.text, label, room)
        if (paint.measureText(label) > room) {
            // At the floor already.
            DashboardDrawing.drawButtonLabel(canvas, paint, button, label, room)
            paint.textAlign = Paint.Align.LEFT
            return
        }
        val size = paint.textSize * 0.42f
        val start = button.centerX - (paint.measureText(label) + lead * size * 2.4f) / 2f
        if (lead > 0f) triangle(canvas, paint, start, button.centerY.toFloat(), size, true)
        canvas.drawText(label, start + lead * size * 2.4f, button.centerY + paint.textSize * 0.36f, paint)
    }

    /**
     * The idle media pane (P7.5): the player apps, most recently active first,
     * as many as [DashboardLayout.playerRows], each a row with a Resume button, and
     * without notification access one small line saying the phone could list more. A Resume
     * that works shows itself by the pane turning into now-playing, once the player's
     * session says so.
     */
    private fun drawPlayers(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        val hint = !snapshot.mediaAccess
        val players = snapshot.players.take(layout.playerRows)
        if (players.isEmpty()) {
            val area = layout.playerRow(0, hint)
            paint.color = palette.dim
            paint.use(layout.text.of(area.height * 0.26f))
            paint.textAlign = Paint.Align.CENTER
            val text = fit(paint, snapshot.words[DashboardWord.MEDIA_PLAYERS_EMPTY], layout.media.width - 2f * layout.margin)
            val middle = (layout.media.y + (if (hint) layout.playerHint.y else layout.media.bottom)) / 2f
            canvas.drawText(text, layout.media.centerX.toFloat(), middle + paint.textSize * 0.36f, paint)
            paint.textAlign = Paint.Align.LEFT
        }
        players.forEachIndexed { index, player ->
            val row = layout.playerRow(index, hint)
            if (row.height <= 0) return@forEachIndexed
            val pressed = snapshot.pressedPlayer == index
            if (pressed) {
                paint.color = palette.tilePressed
                canvas.drawRoundRect(rect(row), CORNER, CORNER, paint)
            }
            drawPlayerRow(canvas, paint, layout, snapshot, player, row, pressed, 0.3f, palette)
        }
        if (hint) {
            // Small and once, no longer the headline: apps with a browser
            // service are listed without access, live sessions only with it.
            val box = layout.playerHint
            paint.color = palette.dim
            val line = layout.text.stack(
                box.y.toFloat(), layout.media.bottom.toFloat(), TextLine(box.height * HINT_SIZE, box.y + box.height * 0.7f),
            ).single()
            paint.use(line.size)
            val text = snapshot.words[DashboardWord.MEDIA_PLAYERS_HINT]
            paint.shrink(layout.text, text, box.width.toFloat(), slack = 1f, share = HINT_LEAST / HINT_SIZE)
            canvas.drawText(fit(paint, text, box.width.toFloat()), box.x.toFloat(), line.baseline, paint)
        }
    }

    /**
     * Cover art, or a placeholder square when there is none.
     *
     * A placeholder rather than nothing: an empty gap where the art belongs reads as a
     * layout bug, where a drawn note glyph reads as "this track has no art" — and the
     * two happen for different reasons, one of which is a missing notification grant.
     */
    private fun drawAlbumArt(canvas: Canvas, paint: Paint, box: Box, palette: DashboardPalette, art: Bitmap?) {
        if (box.width <= 0 || box.height <= 0) return
        val target = rect(box)
        if (art != null && !art.isRecycled) {
            // Centre-cropped to a square so non-square art is not stretched.
            val side = minOf(art.width, art.height)
            val left = (art.width - side) / 2
            val top = (art.height - side) / 2
            paint.isFilterBitmap = true
            canvas.drawBitmap(art, Rect(left, top, left + side, top + side), target, paint)
            paint.isFilterBitmap = false
            return
        }
        paint.color = palette.button
        canvas.drawRoundRect(target, CORNER, CORNER, paint)
        paint.color = palette.dim
        val cx = box.centerX.toFloat()
        val cy = box.centerY.toFloat()
        val note = box.height * 0.18f
        // A minim: filled head with a stem, drawn rather than shipped as an asset.
        canvas.drawCircle(cx - note * 0.35f, cy + note * 0.7f, note * 0.55f, paint)
        canvas.drawRect(cx + note * 0.1f, cy - note, cx + note * 0.28f, cy + note * 0.7f, paint)
    }

    /**
     * The expand mark: on a plate in the cover art's corner, which is the button, so it shows
     * over any picture; plain at the right of the strip and of the pane with no art.
     */
    private fun drawExpand(canvas: Canvas, paint: Paint, layout: DashboardLayout, snapshot: Dashboard.Snapshot, palette: DashboardPalette) {
        val box = layout.mediaExpand(snapshot.mediaIdle) ?: return
        val back = layout.arrangement.expanded == Pane.MEDIA
        val pressed = snapshot.pressedExpand == Pane.MEDIA
        if (box == layout.albumArt) {
            val side = minOf(layout.bubbleSize * 3 / 5, box.width / 2)
            val plate = Box(box.right - side - 2, box.bottom - side - 2, side, side)
            DashboardDrawing.drawBubble(canvas, paint, plate, pressed, palette)
            DashboardDrawing.drawExpandMark(canvas, paint, plate.centerX.toFloat(), plate.centerY.toFloat(), side * 0.45f, back, palette.text)
            return
        }
        val top = maxOf(box.y, layout.media.y)
        val size = minOf(layout.bubbleSize, box.bottom - top) * 0.45f
        val cx = box.right - layout.bubbleSize / 2f
        DashboardDrawing.drawExpandMark(canvas, paint, cx, (top + box.bottom) / 2f, size, back, if (pressed) palette.accent else palette.text)
    }
}
