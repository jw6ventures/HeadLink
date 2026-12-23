package com.jw6ventures.headlink

import net.osmand.binary.BinaryMapRouteReaderAdapter.RouteTypeRule
import net.osmand.binary.RouteDataObject

/**
 * Reads the signed speed limit of a road in OsmAnd's routing data.
 *
 * From the road's own tag rather than `RouteDataObject.getMaximumSpeed`, whose metres per
 * second have lost the sign's unit: it takes a mile as 1.6 km, so 75 mph and 120 km/h come
 * out the same number, as do 90 mph and its marker for no limit.
 */
object OsmAndSpeedLimit {
    /**
     * The limit for a car driving [road] in its stored direction ([forward]) or against it, or
     * null when the road has none: untagged, `none`, or a value that is no number. A car's own
     * tag (`maxspeed:motorcar`) comes before the general one, and of either, the one for the
     * direction driven before the one for both. Conditional limits are not read.
     */
    fun of(road: RouteDataObject, forward: Boolean): SpeedLimit? {
        val driven = road.types.map(road.region::quickGetEncodingRule)
            .filter { it.isForward() == 0 || (it.isForward() > 0) == forward }
        val tag = mostSpecific(driven, RouteTypeRule.PROFILE_CAR) ?: mostSpecific(driven, RouteTypeRule.PROFILE_NONE)
        return tag?.let(::signed)
    }

    private fun mostSpecific(rules: List<RouteTypeRule>, profile: Int): RouteTypeRule? {
        val limits = rules.filter { it.maxSpeed(profile) > 0f }
        return limits.firstOrNull { it.isForward() != 0 } ?: limits.firstOrNull()
    }

    private fun signed(rule: RouteTypeRule): SpeedLimit? {
        val (unit, value) = when {
            rule.value == "none" -> return null
            "mph" in rule.value -> SpeedUnit.MPH to rule.value.substringBefore("mph")
            else -> SpeedUnit.KMH to rule.value
        }
        val number = LEADING_NUMBER.find(value)?.value?.toDoubleOrNull() ?: return null
        return Math.round(number).toInt().takeIf { it in SpeedLimit.SIGNED }?.let { SpeedLimit(it, unit) }
    }

    private val LEADING_NUMBER = Regex("""^\d+(\.\d+)?""")
}
