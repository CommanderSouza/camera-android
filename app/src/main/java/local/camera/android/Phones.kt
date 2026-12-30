package local.camera.android

import android.os.Build

/**
 * What a phone can do although it doesn't say so.
 *
 * The Nothing Phone (2), "Pong", records 60 pictures a second with every camera, but tells apps only of 30. The figures are from
 * LineageOS's settings for its own camera app on that phone (Apache-2.0, android_device_nothing_pong, overlay-lineage of lineage-24.0).
 */
object Phones {
    private val extra = mapOf("Pong" to mapOf("0" to 2160, "1" to 1080, "2" to 2160))

    /** Whether the [camera] of this phone does [size] at 60 without saying so. */
    fun fast(camera: String, size: VideoSize, phone: String = Build.DEVICE): Boolean = size.height <= (extra[phone]?.get(camera) ?: 0)
}
