package local.camera.core

import kotlin.math.abs

/**
 * Picks the pictures of a series out of a stream. What the sensor was set to comes apart from each picture, in any order, and a camera
 * obeys only a few pictures after it was asked. [P] is a picture of the stream, of which the camera has only a few, so that each is
 * closed soon; [F] is what [copy] keeps of one.
 */
class Gather<P : AutoCloseable, F : AutoCloseable>(private val copy: (P, Long, Exposure) -> F) {
    private class Order<F>(val exposures: List<Exposure>) {
        val found = mutableListOf<F>()

        /** The first picture that was made otherwise, if the camera never does what it is asked. */
        var other: F? = null
    }

    private val made = object : LinkedHashMap<Long, Exposure>() {
        override fun removeEldestEntry(eldest: Map.Entry<Long, Exposure>?) = size > REMEMBERED
    }
    private val waiting = ArrayDeque<Pair<Long, P>>()
    private var order: Order<F>? = null
    private var pictures = 0
    private var results = 0
    private var latest: Exposure? = null
    private var kept = 0

    /** What came since the last [begin], to find out what a camera does. */
    val told: String @Synchronized get() = "$pictures pictures, $results results, $kept kept, last $latest"

    /** How many of the series are there. */
    val count: Int @Synchronized get() = order?.found?.size ?: 0
    val complete: Boolean @Synchronized get() = order?.let { it.found.size == it.exposures.size } == true

    @Synchronized
    fun begin(exposures: List<Exposure>) {
        order = Order(exposures)
        pictures = 0
        results = 0
    }

    /** The sensor made the picture of [time] with [exposure]. Returns what it should be set to from now on, if that changes. */
    @Synchronized
    fun made(time: Long, exposure: Exposure): Exposure? {
        made[time] = exposure
        results++
        latest = exposure
        return match()
    }

    /** Takes [picture] over, and closes it. */
    @Synchronized
    fun picture(time: Long, picture: P): Exposure? {
        if (order == null) {
            picture.close()
            return null
        }
        pictures++
        waiting += time to picture
        return match().also { while (waiting.size > HELD) waiting.removeFirst().second.close() }
    }

    private fun match(): Exposure? {
        val order = order ?: return null
        var next: Exposure? = null
        val each = waiting.iterator()
        while (each.hasNext()) {
            val (time, picture) = each.next()
            val exposure = made[time] ?: continue
            each.remove()
            picture.use {
                val wanted = order.exposures.getOrNull(order.found.size)
                if (wanted == null) return@use
                if (!near(exposure, wanted)) {
                    if (order.other == null) order.other = copy(it, time, exposure)
                    return@use
                }
                order.found += copy(it, time, exposure)
                order.exposures.getOrNull(order.found.size)?.let { after -> if (after != wanted) next = after }
            }
        }
        return next
    }

    /**
     * Ends the series and returns its pictures, which are for the caller to close. When it was cut short, any number of alike ones is enough;
     * of different ones, only the middle one is a photo by itself. None at all only when the camera gave none.
     */
    @Synchronized
    fun end(): List<F> {
        val order = order ?: return emptyList()
        this.order = null
        kept = order.found.size
        waiting.forEach { it.second.close() }
        waiting.clear()
        val alike = order.exposures.distinct().size == 1
        val used = when {
            order.found.size == order.exposures.size || alike && order.found.isNotEmpty() -> order.found
            else -> listOfNotNull((if (alike) null else order.found.getOrNull(order.exposures.size / 2)) ?: order.other)
        }
        for (one in order.found + listOfNotNull(order.other)) if (used.none { it === one }) one.close()
        return used
    }

    private fun near(a: Exposure, b: Exposure) = abs(a.time / b.time.toDouble() - 1) < NEAR && abs(a.iso / b.iso.toDouble() - 1) < NEAR

    private companion object {
        const val REMEMBERED = 60
        const val HELD = 3
        const val NEAR = 0.08
    }
}
