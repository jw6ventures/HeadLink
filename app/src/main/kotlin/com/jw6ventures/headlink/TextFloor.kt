package com.jw6ventures.headlink

import java.util.Locale
import kotlin.math.roundToInt

/**
 * The smallest text the dashboard draws, as a share of the content rectangle's height: one
 * [share]th of it. A floor and not a scale: only text that would be smaller is changed.
 *
 * [key] is what [AppSettings] stores, so it never changes once shipped; [label] is only what
 * the settings screen shows. Pure Kotlin with no Android API, so it is host-tested.
 */
enum class TextFloor(val key: String, val label: String, val share: Int) {
    STANDARD("standard", "Standard", 36),
    LARGE("large", "Large", 30),
    LARGER("larger", "Larger", 26),
    ;

    /** The floor beside [STANDARD]'s: 100, 120 or 138. */
    val percent: Int get() = (100f * STANDARD.share / share).roundToInt()

    /** The least text size in a content rectangle [height] pixels tall. */
    fun pixels(height: Int): Float = height.toFloat() / share

    /** "Large · 120% · 16 px on 800×480", or without the pixels before anything was projected to. */
    fun choice(screen: ProjectedScreen?): String {
        val step = "$label · $percent%"
        if (screen == null) return step
        val pixels = String.format(Locale.ROOT, "%.1f", pixels(screen.contentHeight)).removeSuffix(".0")
        return "$step · $pixels px on ${screen.width}×${screen.height}"
    }

    companion object {
        val DEFAULT = STANDARD

        /** The choices in the order the settings screen offers them; the first is the default. */
        fun choices(screen: ProjectedScreen?): List<String> = entries.map { it.choice(screen) }

        /** The step a stored [key] names, or [DEFAULT] for none or one this build does not know. */
        fun of(key: String?): TextFloor = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/**
 * The last screen the dashboard was projected to: its frame, which names it, and the height
 * of the rectangle the dashboard was laid out in, which [TextFloor] is a share of.
 */
data class ProjectedScreen(val width: Int, val height: Int, val contentHeight: Int) {
    val stored: String get() = "${width}x$height/$contentHeight"

    companion object {
        /** [stored] read back; null for none, or anything that is not three sizes. */
        fun of(stored: String?): ProjectedScreen? {
            val sizes = stored?.split('x', '/')?.map { it.toIntOrNull() ?: 0 } ?: return null
            return if (sizes.size == 3 && sizes.all { it > 0 }) ProjectedScreen(sizes[0], sizes[1], sizes[2]) else null
        }
    }
}
