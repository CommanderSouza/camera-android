package local.camera.android

import local.camera.core.Exposure
import local.camera.core.Limits
import local.camera.core.Side

enum class Mode {
    Night, Photo, Video, Scan, Translate;

    /** These two look at paper and signs: with the cameras at the back, upright and without what belongs to photos. */
    val reads: Boolean get() = this == Scan || this == Translate
}

/** Why there is no picture. */
enum class Trouble { Permission, NoCamera, InUse, Disabled, Failed }

/** What the camera is doing. */
sealed interface Work {
    data object Nothing : Work

    /** The timer runs; [left] seconds. */
    data class Waiting(val left: Int) : Work

    /** The sensor looks: the phone should be held still. [part] of 1. */
    data class Taking(val part: Float? = null) : Work
    data class Recording(val seconds: Long, val paused: Boolean, val silent: Boolean) : Work
}

/** What the camera in use offers. */
data class Can(
    val flash: Boolean = false,
    /** Null when the exposure can't be set by hand. */
    val limits: Limits? = null,
    /** The nearest the lens can focus, in dioptres; 0 when it can't be set by hand. */
    val near: Float = 0f,
    val whites: List<White> = emptyList(),
    /** How many steps brighter and darker it goes, and how many stops each is. */
    val bias: IntRange = 0..0,
    val step: Float = 0f,
    val raw: Boolean = false,
    val full: Boolean = false,
    val fast: Boolean = false,
    val steady: Boolean = false,
    val sizes: List<VideoSize> = emptyList(),
) {
    /** Several exposures in a row, which HDR and Night are made of. */
    val series: Boolean get() = limits != null
}

enum class White { Auto, Bulb, Tube, Sun, Cloud, Shade }

/** What is set by hand; null is left to the camera. */
data class Manual(val exposure: Exposure? = null, val focus: Float? = null, val white: White = White.Auto) {
    val any: Boolean get() = exposure != null || focus != null || white != White.Auto
}

/** What the camera chose by itself for the last picture of the preview. */
data class Seen(val exposure: Exposure? = null, val focus: Float? = null, val focusing: Boolean = false)

/** Something the settings ask for that the phone didn't do together with the rest. */
enum class Dropped { Raw, Full, Fast, Steady }

data class State(
    val mode: Mode = Mode.Photo,
    val front: Boolean = false,
    val side: Side? = null,
    /** Whether there is a camera on the other side. */
    val flips: Boolean = false,
    val zoom: Float = 1f,
    val can: Can = Can(),
    val manual: Manual = Manual(),
    val bias: Int = 0,
    /** Focus and exposure stay as they are. */
    val locked: Boolean = false,
    val torch: Boolean = false,
    val work: Work = Work.Nothing,
    /** Photos that are still being made of their series. */
    val merging: Int = 0,
    val trouble: Trouble? = null,
    val dropped: Set<Dropped> = emptySet(),
    /** The translated picture stands still. */
    val still: Boolean = false,
) {
    val recording: Boolean get() = work is Work.Recording
    val idle: Boolean get() = work == Work.Nothing && trouble == null
}
