package local.camera.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** How the phone is held, from what pulls it down. */
data class Level(
    /** Degrees the picture is off the horizon, from -45 to 45, clockwise; null when the phone lies flat, as there is no horizon then. */
    val tilt: Float?,
    /** Degrees the phone is turned, clockwise, in quarters. */
    val quarter: Int,
) {
    val straight: Boolean get() = tilt != null && abs(tilt) < STRAIGHT

    companion object {
        private const val STRAIGHT = 0.7f

        /** [x] and [y] as Android's gravity sensor gives them; [now] is the quarter it had, which it keeps until it is well past the border. */
        fun of(x: Float, y: Float, z: Float, now: Int): Level {
            if (hypot(x, y) < abs(z) * 0.4f) return Level(null, now)
            val angle = Math.toDegrees(atan2(-x, y).toDouble()).toFloat()
            val off = turn(angle - now)
            val quarter = if (abs(off) < 55) now else Math.floorMod((angle / 90).roundToInt() * 90, 360)
            return Level(turn(angle - (angle / 90).roundToInt() * 90), quarter)
        }

        private fun turn(angle: Float): Float {
            var a = angle % 360
            if (a > 180) a -= 360
            if (a < -180) a += 360
            return a
        }
    }
}
