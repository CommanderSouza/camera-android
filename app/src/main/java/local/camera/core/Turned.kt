package local.camera.core

import kotlin.math.max

/**
 * From the picture on the screen to the one of the camera, as OpenGL wants it: matrices of 3 by 3, row by row.
 */
object Turned {
    /** What the reader works on: at most this on the longer side, so that it keeps up. */
    private const val LONG = 1000

    fun small(width: Int, height: Int): Pair<Int, Int> {
        val by = (LONG.toFloat() / max(width, height)).coerceAtMost(1f)
        return (width * by).toInt().coerceAtLeast(1) to (height * by).toInt().coerceAtLeast(1)
    }

    /** Dots of the small picture into what OpenGL calls the screen, -1 to 1. */
    fun clip(width: Int, height: Int) = floatArrayOf(2f / width, 0f, -1f, 0f, 2f / height, -1f, 0f, 0f, 1f)

    /**
     * A place on the screen, 0 to 1 from the left and from below, as one in the camera's picture, which is [cameraWidth] by [cameraHeight],
     * turned by [degrees], and cut to the shape of the screen.
     */
    fun of(cameraWidth: Int, cameraHeight: Int, width: Int, height: Int, degrees: Int): FloatArray {
        val quarter = Math.floorMod(degrees / 90, 4)
        val aside = quarter % 2 == 1
        val shape = if (aside) cameraHeight.toFloat() / cameraWidth else cameraWidth.toFloat() / cameraHeight
        val wanted = width.toFloat() / height
        val seenWidth = if (wanted <= shape) wanted / shape else 1f
        val seenHeight = if (wanted <= shape) 1f else shape / wanted
        val u = if (aside) seenHeight else seenWidth
        val v = if (aside) seenWidth else seenHeight
        val cos = floatArrayOf(1f, 0f, -1f, 0f)[quarter]
        val sin = floatArrayOf(0f, 1f, 0f, -1f)[quarter]
        // The rows of a camera begin at the top
        val a = u * cos
        val b = -u * sin
        val c = -v * sin
        val d = -v * cos
        return floatArrayOf(a, b, 0.5f - 0.5f * (a + b), c, d, 0.5f - 0.5f * (c + d), 0f, 0f, 1f)
    }

    fun at(by: FloatArray, x: Float, y: Float): Pair<Float, Float> = by[0] * x + by[1] * y + by[2] to by[3] * x + by[4] * y + by[5]
}
