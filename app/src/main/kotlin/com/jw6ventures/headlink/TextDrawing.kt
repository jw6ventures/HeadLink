package com.jw6ventures.headlink

import android.graphics.Paint

/**
 * The one place the dashboard's drawing sets a paint's text size, always to one its
 * host-tested model made ([TextSize]); `DashboardTextTest` holds every other file to it.
 */
internal fun Paint.use(size: TextSize) {
    textSize = size.px
}

/** Brings the text size down until [label] fits [room], never under the floor ([TextSize.Scale.shrunk]). */
internal fun Paint.shrink(text: TextSize.Scale, label: String, room: Float, slack: Float = 0.95f, share: Float = 0f) {
    use(text.shrunk(textSize, measureText(label), room, slack, share))
}
