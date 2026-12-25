package com.jw6ventures.headlink

/** The drive details tile's figures in words, a dash where there is no reading. Drawn, never reported. */
data class DrivePanel(
    val time: String,
    val distance: String,
    val averageSpeed: String,
    val altitude: String,
    val gear: String,
) {
    /** Label and figure, in the order they are drawn. */
    val rows: List<Pair<String, String>>
        get() = listOf(
            "Time" to time, "Distance" to distance, "Average" to averageSpeed, "Altitude" to altitude, "Gear" to gear,
        )
}

/**
 * The current drive: how long the vehicle has been moving and how far, added up from its speed
 * since this session began. Stops are left out of the time, so the average is the speed while
 * driving.
 *
 * Pure JVM and not thread safe: [Dashboard] calls it under its lock.
 */
class DriveDetails {
    private var drivenMillis = 0L
    private var metres = 0.0
    private var lastAt = 0L
    private var lastSpeed: Double? = null

    /** Whether any speed has been read: until then there is nothing to add up, which is not zero. */
    private var measured = false

    /**
     * The speed is [speed] metres a second at [nowMillis], or null with no reading. The time
     * since the last one is driven at the mean of the two; a longer silence than [GAP_MS] is
     * not counted, since nothing says what the vehicle did in it.
     */
    fun advance(nowMillis: Long, speed: Double?) {
        val since = nowMillis - lastAt
        // Every frame asks; a step a second is enough, and a change of reading comes with one.
        if (since in 0 until STEP_MS && speed != null && lastSpeed != null) return
        val before = lastSpeed
        lastAt = nowMillis
        lastSpeed = speed
        if (speed != null) measured = true
        if (before == null || speed == null || since !in 1..GAP_MS) return
        val mean = (before + speed) / 2
        if (mean < MOVING_MPS) return
        drivenMillis += since
        metres += mean * since / 1000.0
    }

    fun panel(vehicle: VehicleReading, unit: SpeedUnit): DrivePanel = DrivePanel(
        time = if (measured) StatusText.duration((drivenMillis / 1000L).toInt()) else NONE,
        distance = if (measured) unit.distance(metres) else NONE,
        averageSpeed = if (drivenMillis > 0) "${unit.whole(metres * 1000.0 / drivenMillis)} ${unit.label}" else NONE,
        altitude = altitudeMetres(vehicle)?.let { altitude(it, unit) } ?: NONE,
        gear = vehicle.gearName().takeUnless { it == "-" || it.startsWith("?") } ?: NONE,
    )

    /** In steps of ten feet or five metres: a fix's height wanders by more than that standing still. */
    private fun altitude(metres: Double, unit: SpeedUnit): String = when (unit) {
        SpeedUnit.MPH -> "${Math.round(metres / 0.3048 / 10) * 10} ft"
        SpeedUnit.KMH -> "${Math.round(metres / 5) * 5} m"
    }

    companion object {
        const val NONE = "—"
        private const val STEP_MS = 1_000L
        private const val GAP_MS = 10_000L

        /** Under this the vehicle is standing: a parked GPS speed is seldom exactly zero. */
        private const val MOVING_MPS = 0.5

        /** From the Dead Sea's shore to above any road. */
        private val ROAD_METRES = -450.0..6_000.0

        /**
         * The head unit's altitude in metres. It sends an integer and no unit; hundredths of a
         * metre is what fits the one value the truck has recorded (11490, docs/references.md)
         * and is read here as the scale, not yet confirmed on a drive. One that then falls
         * where no road goes is no reading.
         */
        fun altitudeMetres(vehicle: VehicleReading): Double? =
            vehicle.altitudeMetres?.let { it / 100.0 }?.takeIf { it in ROAD_METRES }
    }
}
