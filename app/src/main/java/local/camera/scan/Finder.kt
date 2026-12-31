package local.camera.scan

import android.content.Context
import android.graphics.Bitmap
import org.fairscan.imageprocessing.ImageSize
import org.fairscan.imageprocessing.Mask
import org.fairscan.imageprocessing.Mode
import org.fairscan.imageprocessing.Quad
import org.fairscan.imageprocessing.detectDocumentQuad
import org.fairscan.imageprocessing.scaledTo
import org.opencv.android.OpenCVLoader
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Where a page is in a picture: its corners from 0 to 1 of the picture as it lies there, and how sure each dot is. */
class Found(val corners: Quad, val mask: Mask)

/** Finds a sheet of paper in a picture, with FairScan's own model and its way to get four corners out of it. */
class Finder private constructor(context: Context) {
    private val model = context.assets.openFd("models/page.tflite").use { file ->
        FileInputStream(file.fileDescriptor).channel.use { it.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.declaredLength) }
    }
    private val interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2))
    private val wide = interpreter.getInputTensor(0).shape()[2]
    private val high = interpreter.getInputTensor(0).shape()[1]
    private val maskWide = interpreter.getOutputTensor(0).shape()[2]
    private val maskHigh = interpreter.getOutputTensor(0).shape()[1]
    private val input = ByteBuffer.allocateDirect(wide * high * 3 * 4).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(maskWide * maskHigh * 4).order(ByteOrder.nativeOrder())
    private val dots = IntArray(wide * high)

    /** [quick] is for the preview: it looks once, and rather sees nothing than something wrong. */
    @Synchronized
    fun find(picture: Bitmap, quick: Boolean): Found? {
        val small = Bitmap.createScaledBitmap(picture, wide, high, true)
        small.getPixels(dots, 0, wide, 0, 0, wide, high)
        if (small !== picture) small.recycle()
        input.rewind()
        for (dot in dots) {
            // As the pictures were that the model learned from
            input.putFloat(((dot shr 16 and 0xff) - 123.675f) / 58.395f)
            input.putFloat(((dot shr 8 and 0xff) - 116.28f) / 57.12f)
            input.putFloat(((dot and 0xff) - 103.53f) / 57.375f)
        }
        input.rewind()
        output.rewind()
        interpreter.run(input, output)
        output.rewind()
        val sure = FloatArray(maskWide * maskHigh).also { output.asFloatBuffer().get(it) }
        val mask = Sure(sure, maskWide, maskHigh)
        val corners = detectDocumentQuad(mask, ImageSize(picture.width, picture.height), if (quick) Mode.LIVE_ANALYSIS else Mode.CAPTURE) ?: return null
        return Found(corners.scaledTo(maskWide, maskHigh, 1, 1), mask).takeIf { it.corners.isConvex() }
    }

    private class Sure(private val sure: FloatArray, override val width: Int, override val height: Int) : Mask {
        override fun toMat() = Mat(height, width, CvType.CV_8UC1).apply { put(0, 0, ByteArray(sure.size) { if (sure[it] >= 0.5f) -1 else 0 }) }
    }

    companion object {
        private var known: Finder? = null

        /** Takes a moment the first time. */
        @Synchronized
        fun of(context: Context): Finder = known ?: run {
            ready()
            Finder(context.applicationContext).also { known = it }
        }

        /** Everything of OpenCV needs this once. */
        fun ready() = check(OpenCVLoader.initLocal()) { "No OpenCV" }
    }
}
