package local.camera.core

import org.fairscan.imageprocessing.Point
import org.fairscan.imageprocessing.Quad
import org.fairscan.imageprocessing.norm

/** Shows the corners of a page only once they stay about where they are, and moves them gently. After FairScan's `QuadStabilizer`. */
class Steady {
    private var before: Quad? = null
    private var count = 0
    private var shown: Quad? = null
    private var missed = 0

    fun next(found: Quad?): Quad? {
        val old = before
        before = found
        if (found == null) {
            count = 0
            // One look without the page isn't its end
            if (++missed > 2) shown = null
            return shown
        }
        missed = 0
        count = if (old != null && far(old, found) < NEAR) count + 1 else 1
        if (count < 3) return shown?.takeIf { far(it, found) < NEAR * 3 }.also { shown = it }
        val last = shown
        shown = if (last == null || far(last, found) > NEAR) found else mix(last, found, 0.5)
        return shown
    }

    private fun Quad.all() = listOf(topLeft, topRight, bottomRight, bottomLeft)
    private fun far(a: Quad, b: Quad) = a.all().zip(b.all()).maxOf { (p, q) -> norm(p, q) }
    private fun mix(a: Quad, b: Quad, part: Double): Quad {
        val (p, q, r, s) = a.all().zip(b.all()) { from, to -> Point(from.x + (to.x - from.x) * part, from.y + (to.y - from.y) * part) }
        return Quad(p, q, r, s)
    }

    private companion object {
        /** Of the picture's width. */
        const val NEAR = 0.04
    }
}
