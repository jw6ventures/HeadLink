package com.jw6ventures.headlink

/**
 * What one save on the settings screen changed among the display settings a running dashboard
 * takes at once (docs/phone-app.md, "Settings"): the new value, or null for one it left alone.
 *
 * A change rather than the settings whole, because a lab attempt projects with the speed unit
 * and map side of its own extras: changing the clock must not put the saved ones in their place.
 */
data class DisplayChange @JvmOverloads constructor(
    val speedUnit: SpeedUnit? = null,
    val clockFormat: ClockFormat? = null,
    val mapOnLeft: Boolean? = null,
    val markerColour: MarkerColour? = null,
    val adaptiveZoom: AdaptiveZoomSettings? = null,
    val speedLimit: SpeedLimitSettings? = null,
    val laneGuidance: Boolean? = null,
    val dayNight: DayNightMode? = null,
    val textFloor: TextFloor? = null,
) {
    companion object {
        private val NOTHING = DisplayChange()

        /** What differs from [before] to [after], or null when none of these settings does. */
        fun between(before: SavedSettings, after: SavedSettings): DisplayChange? {
            fun <T : Any> changed(setting: (SavedSettings) -> T): T? = setting(after).takeIf { it != setting(before) }
            return DisplayChange(
                speedUnit = changed { it.speedUnit },
                clockFormat = changed { it.clockFormat },
                mapOnLeft = changed { it.mapOnLeft },
                markerColour = changed { it.markerColour },
                adaptiveZoom = changed { it.adaptiveZoom },
                speedLimit = changed { it.speedLimit },
                laneGuidance = changed { it.laneGuidance },
                dayNight = changed { it.dayNight },
                textFloor = changed { it.textFloor },
            ).takeIf { it != NOTHING }
        }
    }
}

/**
 * The one path between the settings screen and the dashboard being projected, both ways. Main
 * thread only, like the screen and [ProjectionService], its two ends.
 */
object LiveDisplay {
    /** Takes each change to the running dashboard; set by the service for as long as it projects one. */
    var listener: ((DisplayChange) -> Unit)? = null

    /** Told the mode ☀/☾ was moved to on the dashboard, once saved; set by the screen while it is in front. */
    var dayNightListener: ((DayNightMode) -> Unit)? = null

    /** Whether a dashboard is being projected, so a change shows at once. */
    val running: Boolean get() = listener != null

    /** The settings screen saved [after] over [before]. */
    fun saved(before: SavedSettings, after: SavedSettings) {
        val apply = listener ?: return
        DisplayChange.between(before, after)?.let(apply)
    }
}
