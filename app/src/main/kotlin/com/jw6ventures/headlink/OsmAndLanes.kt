package com.jw6ventures.headlink

import net.osmand.router.RouteSegmentResult
import net.osmand.router.TurnType

/**
 * Reads the lanes OsmAnd put on a turn, as [Lane]s.
 *
 * Only lanes the map has: where the road before a turn has no `turn:lanes`, OsmAnd makes lanes
 * up from the number of lanes and the roads that split off, or keeps the used ones of the turn
 * before. A driver would read either as the lanes on the road, so the lanes are taken only
 * where they match the tag of the road they are on.
 */
object OsmAndLanes {
    /** The lanes for [turn] at the end of [approach], or null where the map has none or the route uses none of them. */
    fun of(turn: TurnType, approach: RouteSegmentResult?): List<Lane>? {
        val packed = turn.lanes ?: return null
        val marked = approach?.let(::markings) ?: return null
        if (packed.size != marked.size) return null
        val lanes = packed.mapIndexed { i, value -> lane(value)?.takeIf { agrees(it, marked[i]) } ?: return null }
        return lanes.takeIf(RouteLanes::valid)
    }

    /** Whether [highway] is one of the roads that show their lanes early ([RouteLanes.fastRoads]). */
    fun isFast(highway: String?): Boolean = highway?.removeSuffix("_link") in FAST_ROADS

    /**
     * Each lane's own `turn:lanes` value for the direction [road] is driven in, or null when it
     * has none. The tags are the ones OsmAnd reads for the turn: on a two-way road, only those
     * for one direction.
     */
    private fun markings(road: RouteSegmentResult): List<String>? {
        val tag = when {
            road.getObject().oneway != 0 -> "turn:lanes"
            road.isForwardDirection -> "turn:lanes:forward"
            else -> "turn:lanes:backward"
        }
        return road.getObject().getValue(tag)?.split('|')
    }

    /** OsmAnd's packed [value]: the used bit, then up to three turns, the route's own first on a used lane. */
    private fun lane(value: Int): Lane? {
        val turns = listOf(TurnType.getPrimaryTurn(value), TurnType.getSecondaryTurn(value), TurnType.getTertiaryTurn(value))
        val directions = turns.filter { it != 0 }.map { direction(it) ?: return null }
        if (directions.isEmpty()) return null
        val used = value and 1 == 1
        return Lane(directions.distinct().sorted(), if (used) directions.first() else null)
    }

    /** Whether every direction of [lane] is in [marking]. An unmarked lane has none to disagree with: OsmAnd reads its directions off the junction. */
    private fun agrees(lane: Lane, marking: String): Boolean {
        if (marking.isEmpty() || marking == "none") return true
        val marked = marking.split(';').map { eitherUTurn(direction(TurnType.convertType(it))) }
        return lane.directions.all { eitherUTurn(it) in marked }
    }

    /** OSM's `reverse` has no side; OsmAnd gives it the right-hand one on the last lane. */
    private fun eitherUTurn(direction: LaneDirection?): LaneDirection? =
        if (direction == LaneDirection.U_TURN_RIGHT) LaneDirection.U_TURN_LEFT else direction

    private fun direction(turn: Int): LaneDirection? = when (turn) {
        TurnType.C -> LaneDirection.STRAIGHT
        TurnType.TL -> LaneDirection.LEFT
        TurnType.TSLL -> LaneDirection.SLIGHT_LEFT
        TurnType.TSHL -> LaneDirection.SHARP_LEFT
        TurnType.TR -> LaneDirection.RIGHT
        TurnType.TSLR -> LaneDirection.SLIGHT_RIGHT
        TurnType.TSHR -> LaneDirection.SHARP_RIGHT
        TurnType.KL -> LaneDirection.KEEP_LEFT
        TurnType.KR -> LaneDirection.KEEP_RIGHT
        TurnType.TU -> LaneDirection.U_TURN_LEFT
        TurnType.TRU -> LaneDirection.U_TURN_RIGHT
        else -> null
    }

    private val FAST_ROADS = setOf("motorway", "trunk")
}
