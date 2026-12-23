package com.jw6ventures.headlink

/**
 * Where the bubbles that move with the map (a live alternative's, a voice pin's) go when the
 * map would put one under the speed limit badge, where it would be hidden and still take the
 * press. Plain JVM, so the host tests check that no two choices end up under one finger.
 */
object BubblePlacement {
    /**
     * [bubbles] with each one touching [badge] moved to the nearest place in [area] that is
     * [gap] clear of the badge, the [controls] and every other bubble, or null where there is
     * no such place: a choice left out is better than one drawn over another. The bubbles
     * clear of the badge stay exactly where the map puts them.
     */
    fun clearOfBadge(bubbles: List<Box>, badge: Box, controls: List<Box>, area: Box, gap: Int): List<Box?> {
        val taken = (controls + badge + bubbles.filterNot(badge::overlaps)).toMutableList()
        return bubbles.map { bubble ->
            if (!bubble.overlaps(badge)) bubble else nearestFree(bubble, taken, area, gap)?.also(taken::add)
        }
    }

    /**
     * Each coordinate of the nearest free place is [bubble]'s own, or is set by the edge of
     * something [taken] or of [area], so those are all there is to try. The [area]'s count
     * because the map can put a bubble partly outside it.
     */
    private fun nearestFree(bubble: Box, taken: List<Box>, area: Box, gap: Int): Box? {
        val xs = taken.flatMap { listOf(it.x - gap - bubble.width, it.right + gap) } + bubble.x + area.x + (area.right - bubble.width)
        val ys = taken.flatMap { listOf(it.y - gap - bubble.height, it.bottom + gap) } + bubble.y + area.y + (area.bottom - bubble.height)
        val blocked = taken.map { Box(it.x - gap, it.y - gap, it.width + 2 * gap, it.height + 2 * gap) }
        return xs.asSequence()
            .flatMap { x -> ys.asSequence().map { y -> bubble.copy(x = x, y = y) } }
            .filter { it.x >= area.x && it.right <= area.right && it.y >= area.y && it.bottom <= area.bottom }
            .filter { place -> blocked.none(place::overlaps) }
            .minByOrNull { place ->
                val dx = (place.x - bubble.x).toLong()
                val dy = (place.y - bubble.y).toLong()
                dx * dx + dy * dy
            }
    }
}
