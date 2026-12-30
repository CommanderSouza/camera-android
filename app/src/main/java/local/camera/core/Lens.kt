package local.camera.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One camera as the phone describes it: [focal] and the size of the sensor in millimetres, and what it can zoom by itself. */
data class Sensor(val id: String, val front: Boolean, val focal: Float, val width: Float, val height: Float, val zoomFrom: Float = 1f, val zoomTo: Float = 1f, val parts: List<Sensor> = emptyList()) {
    /** The focal length a full-frame camera would need for the same view. */
    val equivalent: Float get() = focal * FULL_FRAME / sqrt(width * width + height * height)
}

/** A camera that is used for the zoom from [base] on; 1 is the main camera's own view. */
data class Lens(val id: String, val base: Float, val from: Float, val to: Float)

/**
 * The cameras of one side of the phone, as one zoom. A phone either gives one camera that changes the lenses by itself (its own
 * zoom begins below 1), or each lens as a camera of its own, as the Nothing Phone (2) does; then the zoom picks among them.
 */
data class Side(val lenses: List<Lens>, val stops: List<Float>) {
    val from: Float get() = lenses.first().from
    val to: Float get() = lenses.last().to

    /** The camera for [zoom]. One that is in use stays for a little longer, so that it doesn't jump to and fro at the border. */
    fun lens(zoom: Float, now: String? = null): Lens {
        lenses.find { it.id == now }?.let { if (zoom >= it.from * (1 - HOLD) && zoom < upTo(it)) return it }
        return lenses.last { it.base <= zoom * 1.001f || it == lenses.first() }
    }

    private fun upTo(lens: Lens) = lenses.getOrNull(lenses.indexOf(lens) + 1)?.base ?: Float.MAX_VALUE

    /** What [lens] has to zoom by for the picture to be as [zoom] says. */
    fun ratio(zoom: Float, lens: Lens): Float = zoom.coerceIn(lens.from, lens.to) / lens.base

    /** The button that [zoom] belongs to. */
    fun stop(zoom: Float): Int = stops.indexOfLast { it <= zoom * 1.001f }.coerceAtLeast(0)

    companion object {
        private const val HOLD = 0.03f

        /** [all] in the order the phone lists them; its first camera to a side is the main one. */
        fun of(all: List<Sensor>, front: Boolean): Side? {
            val side = all.filter { it.front == front && it.focal > 0 && it.width > 0 && it.height > 0 }
            val main = side.firstOrNull() ?: return null
            val one = main.zoomFrom < 0.95f
            // Of two with nearly the same view, the first
            val lenses = if (one) listOf(Lens(main.id, 1f, main.zoomFrom, main.zoomTo)) else side.fold(emptyList<Lens>()) { found, sensor ->
                val base = if (sensor === main) 1f else tidy(sensor.equivalent / main.equivalent)
                if (found.any { abs(it.base / base - 1) < 0.15f }) found else found + Lens(sensor.id, base, base * sensor.zoomFrom, base * sensor.zoomTo)
            }.sortedBy { it.base }
            val most = lenses.maxOf { it.to }
            val stops = sortedSetOf(1f)
            if (one) {
                stops += tidy(main.zoomFrom)
                main.parts.filter { it.focal > 0 }.map { tidy(it.equivalent / main.equivalent) }.filterTo(stops) { it > 1.8f && it <= most }
            } else stops += lenses.map { it.base }
            // The middle of the sensor alone is still sharp there
            if (stops.none { it in 1.5f..2.6f } && lenses.any { it.base == 1f && it.to >= 2f } && !front) stops += 2f
            return Side(lenses, stops.toList())
        }

        private fun tidy(zoom: Float) = if (zoom < 2) (zoom * 10).roundToInt() / 10f else (zoom * 2).roundToInt() / 2f
    }
}

private const val FULL_FRAME = 43.27f
