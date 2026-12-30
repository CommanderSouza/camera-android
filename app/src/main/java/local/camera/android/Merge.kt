package local.camera.android

import android.graphics.Bitmap
import local.camera.core.Exposure
import local.camera.core.Yuv
import local.camera.merge.HDRProcessor
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Makes one photo of several, with the merging that is from Open Camera (local.camera.merge). */
object Merge {
    /** Averages pictures that are all alike, which takes the noise away, and brightens what is still dark. */
    fun night(frames: List<Yuv>, exposure: Exposure, done: (Yuv) -> Unit = {}): Bitmap = retry { half ->
        val first = bitmap(frames[0], half)
        if (frames.size == 1) return@retry first
        val processor = HDRProcessor(if (half) 2 else 1)
        val width = first.width
        val height = first.height
        val data = processor.processAvg(first, bitmap(frames[1], half), 1f, exposure.iso, exposure.time, 1f)
        try {
            for (i in 2 until frames.size) processor.updateAvg(data, width, height, bitmap(frames[i], half), i.toFloat(), exposure.iso, exposure.time, 1f)
            frames.forEach(done)
            processor.avgBrighten(data, width, height, exposure.iso, exposure.time)
        } finally {
            data.destroy()
        }
    }

    /** Puts the light parts of the dark picture and the dark parts of the bright one into the middle one. */
    fun hdr(dark: Yuv, base: Yuv, bright: Yuv, exposure: Exposure): Bitmap = retry { half ->
        val all = listOf(dark, base, bright).map { bitmap(it, half) }
        // More local contrast, but not in the dark, where it would show the noise
        HDRProcessor(if (half) 2 else 1).processHDR(all[0], all[1], all[2], if (exposure.time < 1_000_000_000L / 59) 0.5f else 0f)
        all[0].recycle()
        all[2].recycle()
        all[1]
    }

    /** At full size; where there isn't the memory for that, at half. */
    private fun retry(work: (Boolean) -> Bitmap): Bitmap = try {
        work(false)
    } catch (_: OutOfMemoryError) {
        work(true)
    }

    /** One picture as it is, for when the merging fails. */
    fun one(yuv: Yuv): Bitmap = retry { half -> bitmap(yuv, half) }

    fun bitmap(yuv: Yuv, half: Boolean = false): Bitmap {
        val width = if (half) yuv.width / 2 else yuv.width
        val height = if (half) yuv.height / 2 else yuv.height
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        // Even ones, as two rows share their colours
        val part = 64
        val jobs = (0 until THREADS).map { thread ->
            pool.submit {
                val rows = IntArray(width * part)
                for (from in thread * part until height step THREADS * part) {
                    val to = minOf(from + part, height)
                    if (half) yuv.half(from, to, rows) else yuv.argb(from, to, rows)
                    bitmap.setPixels(rows, 0, width, 0, from, width, to - from)
                }
            }
        }
        jobs.forEach(Future<*>::get)
        return bitmap
    }

    private const val THREADS = 4
    private val pool = Executors.newFixedThreadPool(THREADS) { Thread(it, "convert").apply { isDaemon = true } }
}
