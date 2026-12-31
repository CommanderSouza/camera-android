package local.camera.android

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Size
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import local.camera.core.Side
import java.lang.reflect.Modifier

/**
 * All that the phone tells apps about its cameras, as text. It is what the app's choices for a phone are checked against, and holds
 * nothing about its user.
 */
object Report {
    suspend fun of(context: Context): String {
        val manager = context.getSystemService(CameraManager::class.java)
        val app = context.packageManager.getPackageInfo(context.packageName, 0)
        return buildString {
            appendLine("Camera ${app.versionName}")
            appendLine("${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}")
            appendLine("${Build.DISPLAY}, ${Build.SOC_MODEL}")
            appendLine()
            appendLine("WHAT THE APP MAKES OF IT")
            attempt { choices(context, manager) }
            appendLine()
            appendLine("THE LAST HDR AND NIGHT PHOTOS, PAGES AND TRANSLATIONS")
            Journal.list(context).ifEmpty { listOf("none yet") }.forEach(::appendLine)
            for (id in manager.cameraIdList) {
                appendLine()
                attempt { camera(manager, id, null) }
                val parts = runCatching { manager.getCameraCharacteristics(id).physicalCameraIds }.getOrDefault(emptySet())
                for (part in parts - manager.cameraIdList.toSet()) {
                    appendLine()
                    attempt { camera(manager, part, id) }
                }
            }
        }
    }

    /** A phone may answer one question badly and the next one well. */
    private inline fun StringBuilder.attempt(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            appendLine("failed: $e")
        }
    }

    private suspend fun StringBuilder.choices(context: Context, manager: CameraManager) {
        val cameras = ProcessCameraProvider.awaitInstance(context).availableCameraInfos.map { Camera(it, manager) }
        val settings = Settings.of(context)
        for (front in listOf(false, true)) {
            val side = Side.of(cameras.map { it.sensor }, front) ?: continue
            appendLine("${if (front) "front" else "back"}: buttons ${side.stops}, lenses ${side.lenses}")
        }
        for (camera in cameras) attempt { appendLine("${camera.id}: ${camera.can(settings)}, says 60: ${camera.says60}, hand ${camera.longest / 1_000_000} ms") }
    }

    private fun StringBuilder.camera(manager: CameraManager, id: String, of: String?) {
        val about = manager.getCameraCharacteristics(id)
        appendLine("CAMERA $id" + if (of != null) ", a part of $of" else "")
        // Large tables, which are told below in a way that can be read
        val aside = setOf(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP.name, CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION.name)
        for (key in about.keys.sortedBy { it.name }) {
            if (key.name in aside || "andatory" in key.name) continue
            attempt { appendLine("${key.name.removePrefix("android.")} = ${say(key.name, about.get(key))}") }
        }
        attempt { about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.let { sizes("sizes", it) } }
        attempt { about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)?.let { sizes("all pixels", it) } }
        attempt {
            val extensions = manager.getCameraExtensionCharacteristics(id)
            appendLine("extensions = " + extensions.supportedExtensions.map { EXTENSIONS[it] ?: it }.ifEmpty { "none" })
        }
        attempt { appendLine("makers' request keys = ${about.availableCaptureRequestKeys.map { it.name }.filterNot { it.startsWith("android.") }}") }
        attempt { appendLine("makers' session keys = ${about.availableSessionKeys.orEmpty().map { it.name }.filterNot { it.startsWith("android.") }}") }
    }

    private fun StringBuilder.sizes(name: String, map: StreamConfigurationMap) {
        appendLine("$name, preview: ${say(map.getOutputSizes(SurfaceTexture::class.java))}")
        for (format in map.outputFormats) {
            val title = FORMATS[format] ?: "0x${format.toString(16)}"
            appendLine("$name, $title: ${say(map.getOutputSizes(format))}" + map.getHighResolutionOutputSizes(format)?.takeIf { it.isNotEmpty() }?.let { ", slow: ${say(it)}" }.orEmpty())
            map.getOutputSizes(format)?.maxByOrNull { it.width * it.height }?.let { appendLine("  at least ${map.getOutputMinFrameDuration(format, it) / 1e6} ms each, stall ${map.getOutputStallDuration(format, it) / 1e6} ms") }
        }
        for (size in map.highSpeedVideoSizes.orEmpty()) appendLine("$name, fast video $size: ${say(map.getHighSpeedVideoFpsRangesFor(size))}")
    }

    private fun say(value: Any?): String = say("", value)

    private fun say(key: String, value: Any?): String = when (value) {
        is Array<*> -> value.joinToString(", ") { say(it) }
        is IntArray -> value.joinToString(", ") { NAMES[key]?.get(it) ?: it.toString() }
        is LongArray -> value.joinToString(", ")
        is FloatArray -> value.joinToString(", ")
        is ByteArray -> "${value.size} bytes"
        is Int -> NAMES[key]?.get(value) ?: value.toString()
        is Size -> "${value.width}x${value.height}"
        else -> value.toString()
    }

    /** Android's numbers with their names, such as REQUEST_AVAILABLE_CAPABILITIES_RAW. */
    private val NAMES: Map<String, Map<Int, String>> by lazy {
        val all = CameraMetadata::class.java.fields.filter { Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }.associate { it.name to it.getInt(null) }
        fun names(prefix: String) = all.filterKeys { it.startsWith(prefix) }.entries.associate { (name, value) -> value to name.removePrefix(prefix) }
        mapOf(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES.name to names("REQUEST_AVAILABLE_CAPABILITIES_"),
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL.name to names("INFO_SUPPORTED_HARDWARE_LEVEL_"),
            CameraCharacteristics.LENS_FACING.name to names("LENS_FACING_"),
            CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES.name to names("CONTROL_AF_MODE_"),
            CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES.name to names("CONTROL_AWB_MODE_"),
            CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES.name to names("CONTROL_SCENE_MODE_"),
            CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES.name to names("CONTROL_VIDEO_STABILIZATION_MODE_"),
            CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES.name to names("NOISE_REDUCTION_MODE_"),
            CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES.name to names("EDGE_MODE_"),
            CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION.name to names("LENS_INFO_FOCUS_DISTANCE_CALIBRATION_"),
        )
    }

    private val EXTENSIONS = mapOf(
        CameraExtensionCharacteristics.EXTENSION_AUTOMATIC to "automatic", CameraExtensionCharacteristics.EXTENSION_FACE_RETOUCH to "retouch",
        CameraExtensionCharacteristics.EXTENSION_BOKEH to "bokeh", CameraExtensionCharacteristics.EXTENSION_HDR to "HDR", CameraExtensionCharacteristics.EXTENSION_NIGHT to "night",
    )

    private val FORMATS = mapOf(
        ImageFormat.JPEG to "JPEG", ImageFormat.YUV_420_888 to "YUV", ImageFormat.RAW_SENSOR to "RAW", ImageFormat.RAW10 to "RAW10", ImageFormat.RAW12 to "RAW12", ImageFormat.PRIVATE to "PRIVATE",
        ImageFormat.HEIC to "HEIC", ImageFormat.JPEG_R to "Ultra HDR", ImageFormat.DEPTH16 to "DEPTH16", ImageFormat.YCBCR_P010 to "P010", ImageFormat.DEPTH_JPEG to "depth JPEG",
    )
}
