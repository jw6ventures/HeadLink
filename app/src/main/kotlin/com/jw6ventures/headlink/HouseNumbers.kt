package com.jw6ventures.headlink

import kotlin.math.max
import kotlin.math.min

/** A house number the map has, or one worked out from a range ([estimated]), and where it is. */
internal class KnownNumber(val number: HouseNumber, val lat: Double, val lon: Double, val estimated: Boolean)

/** The numbers of one street, as buildings and as interpolated ranges. */
internal class HouseNumbers(private val buildings: List<ObfBuilding>) {
    private val ranges = buildings.mapNotNull(::rangeOf)

    val isEmpty: Boolean get() = buildings.isEmpty()

    /** The buildings with exactly [n]. */
    fun exact(n: HouseNumber): List<ObfBuilding> = buildings.filter {
        it.interpolation == Interpolation.NONE && HouseNumber.parse(it.number)?.sameAs(n) == true
    }

    /** Where [n] falls on each range that holds it, as latitude and longitude. */
    fun estimates(n: HouseNumber): List<Pair<Double, Double>> =
        ranges.mapNotNull { range -> range.fractionOf(n)?.let { range.lat(it) to range.lon(it) } }

    /** The nearest numbers below and above [n], on its own side of the street (odd or even) where there are any. */
    fun around(n: HouseNumber): Pair<KnownNumber?, KnownNumber?> {
        val known = ArrayList<KnownNumber>()
        for (b in buildings) {
            if (b.interpolation == Interpolation.NONE) {
                HouseNumber.parse(b.number)?.let { known.add(KnownNumber(it, b.latitude, b.longitude, false)) }
            }
        }
        for (range in ranges) {
            range.nearestBelow(n)?.let { known.add(it) }
            range.nearestAbove(n)?.let { known.add(it) }
        }
        val below = known.filter { it.number.compareTo(n) < 0 }
        val above = known.filter { it.number.compareTo(n) > 0 }
        fun sameSide(k: KnownNumber) = k.number.value % 2 == n.value % 2
        return below.filter(::sameSide).ifEmpty { below }.maxWithOrNull { a, b -> a.number.compareTo(b.number) } to
            above.filter(::sameSide).ifEmpty { above }.minWithOrNull { a, b -> a.number.compareTo(b.number) }
    }

    /** An interpolation line from [a] at (lat1, lon1) to [b] at (lat2, lon2). */
    private class Range(
        val a: HouseNumber, val b: HouseNumber, val kind: Interpolation, val step: Int,
        val lat1: Double, val lon1: Double, val lat2: Double, val lon2: Double,
    ) {
        val lo = min(a.value, b.value)
        val hi = max(a.value, b.value)
        /** Numbers on it are those ≡ [residue] mod [modulus] in lo..hi. */
        val modulus = when (kind) {
            Interpolation.EVEN, Interpolation.ODD -> 2
            Interpolation.STEP -> max(1, step)
            else -> 1
        }
        val residue = when (kind) {
            Interpolation.EVEN -> 0
            Interpolation.ODD -> 1
            Interpolation.STEP -> Math.floorMod(a.value, modulus)
            else -> 0
        }
        /** Letters on one number: "12A" to "12F". */
        val alphabetic = kind == Interpolation.ALPHABETIC && a.value == b.value &&
            a.suffix.length == 1 && b.suffix.length == 1

        fun lat(f: Double) = lat1 + f * (lat2 - lat1)
        fun lon(f: Double) = lon1 + f * (lon2 - lon1)

        private fun fractionOfValue(v: Int): Double = if (b.value == a.value) 0.0 else (v - a.value).toDouble() / (b.value - a.value)

        /** Where along the line [n] lies, or null when the range doesn't hold it. */
        fun fractionOf(n: HouseNumber): Double? {
            if (alphabetic) {
                if (n.value != a.value || n.suffix.length != 1) return null
                val x = n.suffix[0]; val p = a.suffix[0]; val q = b.suffix[0]
                if (x < minOf(p, q) || x > maxOf(p, q)) return null
                return if (p == q) 0.0 else (x - p).toDouble() / (q - p)
            }
            if (n.value < lo || n.value > hi) return null
            if (Math.floorMod(n.value, modulus) != residue) return null
            return fractionOfValue(n.value)
        }

        fun nearestBelow(n: HouseNumber): KnownNumber? {
            if (alphabetic) return listOf(a to 0.0, b to 1.0).filter { it.first.compareTo(n) < 0 }
                .maxWithOrNull { x, y -> x.first.compareTo(y.first) }?.let { KnownNumber(it.first, lat(it.second), lon(it.second), false) }
            var v = min(hi, if (n.suffix.isEmpty()) n.value - 1 else n.value)
            v -= Math.floorMod(v - residue, modulus)
            return if (v < lo) null else known(v)
        }

        fun nearestAbove(n: HouseNumber): KnownNumber? {
            if (alphabetic) return listOf(a to 0.0, b to 1.0).filter { it.first.compareTo(n) > 0 }
                .minWithOrNull { x, y -> x.first.compareTo(y.first) }?.let { KnownNumber(it.first, lat(it.second), lon(it.second), false) }
            var v = max(lo, n.value + 1)
            v += Math.floorMod(residue - v, modulus)
            return if (v > hi) null else known(v)
        }

        private fun known(v: Int): KnownNumber {
            val f = fractionOfValue(v)
            val endpoint = v == a.value || v == b.value
            return KnownNumber(HouseNumber(v, ""), lat(f), lon(f), estimated = !endpoint)
        }
    }

    private fun rangeOf(b: ObfBuilding): Range? {
        if (b.interpolation == Interpolation.NONE) return null
        val n2 = b.number2 ?: return null
        val lat2 = b.latitude2 ?: return null
        val lon2 = b.longitude2 ?: return null
        val a = HouseNumber.parse(b.number) ?: return null
        val z = HouseNumber.parse(n2) ?: return null
        return Range(a, z, b.interpolation, b.step, b.latitude, b.longitude, lat2, lon2)
    }
}
