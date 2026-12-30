package local.camera.android

import android.hardware.camera2.CameraCharacteristics as Key
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.util.Range
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.camera2.interop.cameraId
import androidx.camera.core.CameraInfo
import androidx.camera.core.ImageCapture
import androidx.camera.core.DynamicRange
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import local.camera.core.Exposures
import local.camera.core.Limits
import local.camera.core.Sensor
import kotlin.math.roundToInt

/** One camera, with what it says about itself. */
class Camera(val info: CameraInfo, manager: CameraManager?) {
    val id: String = info.cameraId
    val about: Key = info.cameraCharacteristics
    val front = about.get(Key.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
    val focal: Float? = about.get(Key.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
    val aperture: Float? = about.get(Key.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()

    val sensor: Sensor = sensor(id, about).let { own ->
        val zoom = about.get(Key.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1f, about.get(Key.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
        val parts = if (manager == null) emptyList() else about.physicalCameraIds.mapNotNull { part -> runCatching { sensor(part, manager.getCameraCharacteristics(part)) }.getOrNull() }
        // Beyond that there is nothing but a blur
        own.copy(zoomFrom = zoom.lower, zoomTo = zoom.upper.coerceAtMost(MOST), parts = parts)
    }

    private fun sensor(id: String, about: Key): Sensor {
        val size = about.get(Key.SENSOR_INFO_PHYSICAL_SIZE)
        return Sensor(id, about.get(Key.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT, about.get(Key.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f, size?.width ?: 0f, size?.height ?: 0f)
    }

    private fun has(capability: Int) = about.get(Key.REQUEST_AVAILABLE_CAPABILITIES)?.contains(capability) == true

    /** The longest time that a hand holds still: longer where the lens or the sensor moves against it. */
    val longest: Long = if (about.get(Key.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true) Exposures.SECOND / 10 else Exposures.SECOND / 15

    val quiet: Boolean = about.get(Key.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.contains(CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL) == true

    val limits: Limits? = run {
        val iso = about.get(Key.SENSOR_INFO_SENSITIVITY_RANGE)
        val time = about.get(Key.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        if (!has(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) || iso == null || time == null) null else Limits(iso.lower, iso.upper, time.lower, time.upper)
    }

    fun can(settings: Settings): Can {
        val formats = ImageCapture.getImageCaptureCapabilities(info).supportedOutputFormats
        val sizes = Recorder.getVideoCapabilities(info).getSupportedQualities(DynamicRange.SDR).let { all -> VideoSize.entries.filter { it.quality in all } }
        val size = sizes.pick(settings.size)
        val step = info.exposureState.exposureCompensationStep.toFloat()
        val bias = info.exposureState.exposureCompensationRange
        return Can(
            flash = info.hasFlashUnit(),
            limits = limits,
            near = if (about.get(Key.CONTROL_AF_AVAILABLE_MODES)?.contains(CameraMetadata.CONTROL_AF_MODE_OFF) == true) about.get(Key.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f else 0f,
            whites = White.entries.filter { about.get(Key.CONTROL_AWB_AVAILABLE_MODES)?.contains(it.mode) == true },
            bias = Exposures.compensation(bias.lower, bias.upper, step),
            step = step,
            raw = ImageCapture.OUTPUT_FORMAT_RAW_JPEG in formats,
            full = full,
            fast = says60 || size != null && Phones.fast(id, size),
            steady = Recorder.getVideoCapabilities(info).isStabilizationSupported,
            sizes = sizes,
        )
    }

    /** Whether there are photos larger than the usual ones, which take longer. */
    private val full: Boolean = about.get(Key.SCALER_STREAM_CONFIGURATION_MAP)?.let { map ->
        val usual = map.getOutputSizes(android.graphics.ImageFormat.JPEG)?.maxOfOrNull { it.width * it.height } ?: 0
        val slow = map.getHighResolutionOutputSizes(android.graphics.ImageFormat.JPEG)?.maxOfOrNull { it.width * it.height } ?: 0
        slow > usual * 1.2
    } ?: false

    /** Whether it offers 60 pictures a second by itself. */
    val says60: Boolean = info.supportedFrameRateRanges.any { it.lower == 60 && it.upper == 60 }

    /** The focal length for the EXIF, as on a full-frame camera. */
    fun equivalent(zoom: Float): Int? = sensor.takeIf { it.focal > 0 && it.width > 0 }?.let { (it.equivalent * zoom).roundToInt() }

    private companion object {
        const val MOST = 10f
    }
}

val VideoSize.quality: Quality get() = when (this) {
    VideoSize.Uhd -> Quality.UHD
    VideoSize.Fhd -> Quality.FHD
    VideoSize.Hd -> Quality.HD
}

/** [wanted], or the next smaller one there is. */
fun List<VideoSize>.pick(wanted: VideoSize): VideoSize? = find { it.height <= wanted.height } ?: lastOrNull()

val White.mode: Int get() = when (this) {
    White.Auto -> CameraMetadata.CONTROL_AWB_MODE_AUTO
    White.Bulb -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
    White.Tube -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
    White.Sun -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
    White.Cloud -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
    White.Shade -> CameraMetadata.CONTROL_AWB_MODE_SHADE
}
