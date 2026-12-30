package local.camera.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** How long the sensor looks, in nanoseconds, and how much it amplifies what it saw. */
data class Exposure(val iso: Int, val time: Long) {
    val light: Double get() = iso.toDouble() * time
}

/** What a camera can be set to. */
data class Limits(val isoFrom: Int, val isoTo: Int, val timeFrom: Long, val timeTo: Long) {
    fun fit(exposure: Exposure) = Exposure(exposure.iso.coerceIn(isoFrom, isoTo), exposure.time.coerceIn(timeFrom, timeTo))
}

object Exposures {
    const val SECOND = 1_000_000_000L

    /** "1/125", "0.5 s", "2 s". */
    fun time(nanos: Long, locale: Locale = Locale.getDefault()): String {
        val seconds = nanos / SECOND.toDouble()
        return when {
            seconds < 0.28 -> "1/" + round(1 / seconds)
            seconds < 9.95 && abs(seconds - seconds.roundToInt()) > 0.05 -> String.format(locale, "%.1f s", seconds)
            else -> "${seconds.roundToInt()} s"
        }
    }

    private fun round(value: Double): Long = when {
        value < 20 -> value.roundToLong()
        value < 200 -> (value / 5).roundToLong() * 5
        value < 2000 -> (value / 10).roundToLong() * 10
        else -> (value / 100).roundToLong() * 100
    }

    private val SPEEDS = longArrayOf(8000, 4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2).map { SECOND / it } + longArrayOf(1, 2, 4, 8, 15, 30).map { it * SECOND }

    /** The times to pick from, a stop apart. */
    fun times(limits: Limits): List<Long> = SPEEDS.filter { it in limits.timeFrom..limits.timeTo }

    /** The sensitivities to pick from, half a stop apart. */
    fun isos(limits: Limits): List<Int> = generateSequence(100.0 / 4) { it * 2.0.pow(0.5) }.takeWhile { it <= limits.isoTo * 1.01 }.map(::tidy).filter { it in limits.isoFrom..limits.isoTo }.distinct().toList()

    private fun tidy(iso: Double): Int {
        val step = when {
            iso < 100 -> 5
            iso < 1000 -> 10
            else -> 100
        }
        return (iso / step).roundToInt() * step
    }

    /** [wanted] stops brighter or darker. The time changes first, as more sensitivity brings noise, but only up to [longest]. */
    fun shift(from: Exposure, stops: Double, limits: Limits, longest: Long): Exposure {
        val light = from.light * 2.0.pow(stops)
        // Not below what it already has: a hand that held that long can do so again
        val top = longest.coerceAtLeast(from.time).coerceIn(limits.timeFrom, limits.timeTo)
        val time = (light / from.iso.coerceIn(limits.isoFrom, limits.isoTo)).toLong().coerceIn(limits.timeFrom, top)
        val iso = (light / time).roundToInt().coerceIn(limits.isoFrom, limits.isoTo)
        // With the least sensitivity it may still be too bright
        return Exposure(iso, (light / iso).toLong().coerceIn(limits.timeFrom, top))
    }

    /** The dark, the middle and the bright picture of an HDR photo. */
    fun bracket(seen: Exposure, limits: Limits, longest: Long): List<Exposure> {
        val base = limits.fit(seen)
        return listOf(shift(base, -HDR_STOPS, limits, longest), base, shift(base, HDR_STOPS, limits, longest))
    }

    /** The pictures of a night photo: all the same, long but not longer than a hand is steady, with as little sensitivity as that allows. */
    data class Night(val exposure: Exposure, val frames: Int)

    fun night(seen: Exposure, limits: Limits, longest: Long, most: Int): Night {
        val time = (seen.light / limits.isoFrom).toLong().coerceIn(limits.timeFrom, longest.coerceAtMost(limits.timeTo).coerceAtLeast(limits.timeFrom))
        val iso = (seen.light / time).roundToInt().coerceIn(limits.isoFrom, limits.isoTo)
        val frames = when {
            iso >= 3200 -> 15
            iso >= 1100 -> 10
            iso >= 400 -> 6
            else -> 4
        }
        return Night(Exposure(iso, time), frames.coerceAtMost(most))
    }

    /** How many stops [a] is brighter than [b]. */
    fun stops(a: Exposure, b: Exposure): Double = ln(a.light / b.light) / ln(2.0)

    /** How far a step for a brighter picture goes, for a slider with steps of a third or so: whole steps in -[range]..[range]. */
    fun compensation(from: Int, to: Int, step: Float): IntRange {
        if (step <= 0) return 0..0
        val limit = ceil(COMPENSATION / step).toInt()
        return from.coerceAtLeast(-limit)..to.coerceAtMost(limit)
    }

    private const val HDR_STOPS = 2.0
    private const val COMPENSATION = 3f
}
