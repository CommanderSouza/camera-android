package local.camera.android

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.SharedMemory
import android.system.OsConstants
import androidx.camera.camera2.interop.applyCamera2InteropAsync
import androidx.camera.core.CameraControl
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import local.camera.core.Exposure
import local.camera.core.Gather
import local.camera.core.Yuv
import java.nio.ByteBuffer

/** One picture of a series, copied from the camera at once, as that needs its memory back. It is kept outside the app's heap, which is too small for a series. */
class Frame(image: ImageProxy, val at: Long, val exposure: Exposure) : AutoCloseable {
    private val memory: SharedMemory
    private val bytes: ByteBuffer
    val yuv: Yuv

    init {
        val (y, u, v) = image.planes
        memory = SharedMemory.create("frame", y.buffer.remaining() + u.buffer.remaining() + v.buffer.remaining())
        bytes = memory.map(OsConstants.PROT_READ or OsConstants.PROT_WRITE, 0, memory.size)
        yuv = Yuv(image.width, image.height, copy(y.buffer), copy(u.buffer), copy(v.buffer), y.rowStride, u.rowStride, u.pixelStride)
    }

    private fun copy(plane: ByteBuffer): ByteBuffer {
        val start = bytes.position()
        bytes.put(plane.duplicate())
        return bytes.duplicate().apply { limit(bytes.position()); position(start) }.slice()
    }

    override fun close() {
        SharedMemory.unmap(bytes)
        memory.close()
    }
}

/** The pictures of a series, which the caller closes, and how far they are to be turned. */
class Taken(val frames: List<Frame>, val rotation: Int)

/**
 * Takes several pictures in a row with exposures of our own. They come from a stream of large pictures that runs beside the preview,
 * not from the shutter: that is quicker, and nothing sharpens or smooths them before they are merged. While no series is taken,
 * each picture is given back at once.
 */
class Series(private val control: () -> CameraControl?, private val restore: () -> Unit) : ImageAnalysis.Analyzer {
    @Volatile
    private var rotation = 0
    private val gather = Gather<ImageProxy, Frame>(::Frame)

    /** What the last series was made of. */
    val told: String get() = gather.told

    /** Told of every picture the sensor made. */
    fun seen(result: TotalCaptureResult) {
        val time = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
        val exposure = Exposure(result.get(CaptureResult.SENSOR_SENSITIVITY) ?: return, result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return)
        gather.made(time, exposure)?.let(::set)
    }

    override fun analyze(image: ImageProxy) {
        rotation = image.imageInfo.rotationDegrees
        gather.picture(image.imageInfo.timestamp, image)?.let(::set)
    }

    /** One picture for each of [exposures], or as many as there are when it takes too long; at least one, or null. */
    suspend fun take(exposures: List<Exposure>, quiet: Boolean, progress: (Float) -> Unit): Taken? {
        gather.begin(exposures)
        val frames: List<Frame>
        try {
            set(exposures[0], quiet, first = true)
            // The camera is a few pictures ahead with each change
            withTimeoutOrNull(2500 + exposures.sumOf { it.time / 1_000_000 * 3 }) {
                while (!gather.complete) {
                    delay(30)
                    progress(gather.count / exposures.size.toFloat())
                }
            }
        } finally {
            frames = gather.end()
            restore()
            // Left in the middle of it: nobody else closes them
            if (!currentCoroutineContext().isActive) frames.forEach(Frame::close)
        }
        return if (frames.isEmpty()) null else Taken(frames, rotation)
    }

    private fun set(exposure: Exposure, quiet: Boolean = false, first: Boolean = false) {
        control()?.applyCamera2InteropAsync {
            captureRequest[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_OFF
            captureRequest[CaptureRequest.SENSOR_SENSITIVITY] = exposure.iso
            captureRequest[CaptureRequest.SENSOR_EXPOSURE_TIME] = exposure.time
            if (first) {
                // The colours should not change from one to the next
                captureRequest[CaptureRequest.CONTROL_AWB_LOCK] = true
                if (quiet) captureRequest[CaptureRequest.NOISE_REDUCTION_MODE] = CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
            }
        }
    }
}
