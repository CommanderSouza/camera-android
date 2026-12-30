package local.camera.core

import java.nio.ByteBuffer

/**
 * A picture as the camera streams it: brightness for each pixel, and colour for each two by two of them. The rows of [y], [u] and
 * [v] are [yRow] and [uvRow] bytes apart, and two values of a colour [uvStep].
 */
class Yuv(val width: Int, val height: Int, val y: ByteBuffer, val u: ByteBuffer, val v: ByteBuffer, val yRow: Int, val uvRow: Int, val uvStep: Int) {
    /** Rows [from] until [to] as ARGB, into [out] from its start. Several threads may do different rows. The colours are JFIF's, as Android's cameras give them. */
    fun argb(from: Int, to: Int, out: IntArray) {
        val line = ByteArray(width)
        val us = ByteArray(((width - 1) / 2) * uvStep + 1)
        val vs = ByteArray(us.size)
        val y = y.duplicate()
        val u = u.duplicate()
        val v = v.duplicate()
        var o = 0
        for (row in from until to) {
            y.position(row * yRow)
            y.get(line, 0, width)
            if (row % 2 == 0 || row == from) {
                u.position(row / 2 * uvRow)
                u.get(us)
                v.position(row / 2 * uvRow)
                v.get(vs)
            }
            for (x in 0 until width) {
                val at = (x shr 1) * uvStep
                out[o++] = pixel(line[x].toInt() and 255, (us[at].toInt() and 255) - 128, (vs[at].toInt() and 255) - 128)
            }
        }
    }

    /** The same at half the size, for which nothing is made up: a pixel is the mean of four. Rows are those of the small picture. */
    fun half(from: Int, to: Int, out: IntArray) {
        val w = width / 2
        val a = ByteArray(w * 2)
        val b = ByteArray(w * 2)
        val us = ByteArray((w - 1) * uvStep + 1)
        val vs = ByteArray(us.size)
        val y = y.duplicate()
        val u = u.duplicate()
        val v = v.duplicate()
        var o = 0
        for (row in from until to) {
            y.position(row * 2 * yRow)
            y.get(a)
            y.position((row * 2 + 1) * yRow)
            y.get(b)
            u.position(row * uvRow)
            u.get(us)
            v.position(row * uvRow)
            v.get(vs)
            for (x in 0 until w) {
                val sum = (a[x * 2].toInt() and 255) + (a[x * 2 + 1].toInt() and 255) + (b[x * 2].toInt() and 255) + (b[x * 2 + 1].toInt() and 255)
                out[o++] = pixel((sum + 2) shr 2, (us[x * uvStep].toInt() and 255) - 128, (vs[x * uvStep].toInt() and 255) - 128)
            }
        }
    }

    private companion object {
        private fun pixel(y: Int, u: Int, v: Int): Int {
            // 16 bits after the point
            val scaled = (y shl 16) + 32768
            val r = clamp((scaled + 91881 * v) shr 16)
            val g = clamp((scaled - 22554 * u - 46802 * v) shr 16)
            val b = clamp((scaled + 116130 * u) shr 16)
            return (255 shl 24) or (r shl 16) or (g shl 8) or b
        }

        private fun clamp(value: Int) = if (value < 0) 0 else if (value > 255) 255 else value
    }
}
