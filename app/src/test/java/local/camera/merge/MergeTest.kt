package local.camera.merge

import android.app.Application
import android.graphics.Bitmap
import local.camera.android.Merge
import local.camera.core.Exposure
import local.camera.core.Yuv
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What was kept of Open Camera's merging, with made-up pictures: a scene of known brightness, taken with noise, moved, too dark and too bright. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class MergeTest {
    private val width = 640
    private val height = 480

    /** Brightness from 0 on, 1 is white in the middle picture: a gradient with stripes and a grid of blocks, for the alignment to hold on to. */
    private fun scene(x: Int, y: Int): Double = 0.05 + 0.5 * x / width + 0.1 * sin(x / 9.0) * sin(y / 13.0) + if ((x / 60 + y / 45) % 3 == 0) 0.25 else 0.0

    private fun shot(gain: Double, noise: Double, dx: Int = 0, dy: Int = 0, seed: Long = 1, light: (Int, Int) -> Double = ::scene): Yuv {
        val random = Random(seed)
        val y = ByteBuffer.allocateDirect(width * height)
        for (row in 0 until height) for (x in 0 until width) y.put((light(x + dx, row + dy) * gain * 255 + random.nextGaussian() * noise).roundToInt().coerceIn(0, 255).toByte())
        val grey = ByteBuffer.allocateDirect(width * height / 2)
        while (grey.hasRemaining()) grey.put(128.toByte())
        grey.flip()
        y.flip()
        return Yuv(width, height, y, grey.duplicate(), grey.duplicate().apply { position(1) }.slice(), width, width, 2)
    }

    private fun Bitmap.at(x: Int, y: Int) = getPixel(x, y) shr 8 and 255

    /** The mean difference between neighbours in the plain parts, which is noise and not picture. */
    private fun Bitmap.noise(): Double {
        var sum = 0.0
        var count = 0
        for (y in 40 until height - 40 step 7) for (x in 40 until width - 40 step 5) {
            sum += abs(at(x, y) - at(x, y + 1))
            count++
        }
        return sum / count
    }

    @Test
    fun convertsColours() {
        val yuv = Yuv(2, 2, ByteBuffer.wrap(byteArrayOf(76, 76, 76, 76)), ByteBuffer.wrap(byteArrayOf(85)), ByteBuffer.wrap(byteArrayOf(-1)), 2, 1, 1)
        val out = IntArray(4)
        yuv.argb(0, 2, out)
        assertTrue(abs((out[0] shr 16 and 255) - 254) <= 1 && (out[0] shr 8 and 255) <= 1 && (out[0] and 255) <= 1, "red, not ${out[0].toUInt().toString(16)}")
        yuv.half(0, 1, out)
        assertEquals(out[3], out[0])
    }

    @Test
    fun averagingTakesNoiseAway() {
        val frames = (0 until 6).map { shot(0.6, 14.0, dx = it % 3 * 2, dy = it / 2, seed = it + 1L) }
        val one = Merge.bitmap(frames[0])
        val merged = Merge.night(frames, Exposure(800, 100_000_000))
        assertEquals(width to height, merged.width to merged.height)
        assertTrue(merged.noise() < one.noise() * 0.6, "${one.noise()} became ${merged.noise()}")
        // The edges of the blocks are where they were in the first one, and not smeared
        val clean = Merge.bitmap(shot(0.6, 0.0))
        val edge = (62..70).maxOf { abs(merged.at(it, 100) - merged.at(it - 4, 100)) }
        val real = (62..70).maxOf { abs(clean.at(it, 100) - clean.at(it - 4, 100)) }
        assertTrue(edge > real * 0.6, "$edge of $real")
    }

    @Test
    fun aDarkNightBecomesBrighter() {
        val frames = (0 until 4).map { shot(0.12, 4.0, seed = it + 1L) }
        val before = Merge.bitmap(frames[0])
        val merged = Merge.night(frames, Exposure(6400, 100_000_000))
        fun Bitmap.mean() = (450 until 550).sumOf { x -> (150 until 250).sumOf { y -> at(x, y) } } / 10_000.0
        assertTrue(merged.mean() > before.mean() * 2, "${before.mean()} became ${merged.mean()}")
    }

    @Test
    fun hdrKeepsBothEnds() {
        // On the left almost no light, on the right up to four times as much as white
        fun light(x: Int, y: Int) = (if (x < width / 2) 0.04 else 4.0) * (0.6 + 0.4 * sin(x / 11.0) * sin(y / 11.0))
        fun picture(gain: Double) = shot(gain, 1.0, light = ::light)
        val base = Merge.bitmap(picture(1.0))
        val merged = Merge.hdr(picture(0.25), picture(1.0), picture(4.0), Exposure(100, 8_000_000))
        fun Bitmap.range(from: Int): Int {
            val all = (from until from + 120).map { at(it, 190) }
            return all.max() - all.min()
        }
        assertTrue(base.range(420) < 100, "white in the middle one: ${base.range(420)}")
        assertTrue(merged.range(420) > base.range(420) + 15, "${base.range(420)} became ${merged.range(420)}")
        assertTrue(merged.range(100) > base.range(100), "${base.range(100)} became ${merged.range(100)}")
    }

    @Test
    fun aSingleFrameIsAPhotoToo() = assertEquals(width, Merge.night(listOf(shot(0.6, 0.0)), Exposure(100, 1_000_000)).width)
}
