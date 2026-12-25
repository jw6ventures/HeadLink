package com.jw6ventures.headlink

/**
 * A maneuver's lanes as [NativeBridge.submitGuidance] hands them to the session: a byte for
 * each direction of each lane, from the left. The low bits are its `LaneShape`
 * ([LaneDirection.clusterShape]), and two flags say that it starts a lane and that it is the
 * direction the route takes from that lane.
 */
object ClusterLanes {
    /** The first direction of its lane. */
    const val STARTS_LANE = 0x20

    /** The direction the route takes, on a lane it uses. */
    const val RECOMMENDED = 0x10

    /** No lanes to send. */
    val NONE = ByteArray(0)

    fun packed(lanes: List<Lane>?): ByteArray {
        if (lanes == null) return NONE
        return lanes.flatMap { lane ->
            lane.directions.mapIndexed { i, direction ->
                val start = if (i == 0) STARTS_LANE else 0
                val recommended = if (direction == lane.taken) RECOMMENDED else 0
                (direction.clusterShape or start or recommended).toByte()
            }
        }.toByteArray()
    }
}
