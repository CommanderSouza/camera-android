package local.camera.android

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import local.camera.core.Language
import local.camera.scan.Kind

enum class Flash { Off, Auto, On }

/** What the volume keys do while the camera is open. */
enum class Keys { Shutter, Zoom, Volume }

enum class VideoSize(val height: Int) { Uhd(2160), Fhd(1080), Hd(720) }

data class Settings(
    val flash: Flash = Flash.Off,
    val hdr: Boolean = false,
    /** Seconds until the photo is taken. */
    val timer: Int = 0,
    /** Photos of 16:9 instead of all that the sensor sees. */
    val wide: Boolean = false,
    /** Saves a DNG as well. */
    val raw: Boolean = false,
    /** Every pixel of the sensor, where the phone gives them to apps. */
    val full: Boolean = false,
    /** Selfies as in the preview, not as others see one. */
    val mirror: Boolean = false,
    /** Where a photo was taken, in the photo. */
    val place: Boolean = false,
    val grid: Boolean = false,
    val level: Boolean = false,
    val size: VideoSize = VideoSize.Fhd,
    /** 60 pictures a second. */
    val fast: Boolean = false,
    val steady: Boolean = true,
    val sound: Boolean = true,
    val keys: Keys = Keys.Shutter,
    /** The sound of the shutter. */
    val click: Boolean = true,
    /** The languages of the translation, by their codes: which one is read, and which one is written. */
    val from: String? = null,
    val to: String = Language.ENGLISH,
    val scan: Kind = Kind.Pdf,
) {
    companion object {
        private var known: MutableStateFlow<Settings>? = null

        private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

        private inline fun <reified T : Enum<T>> SharedPreferences.pick(key: String, otherwise: T) = enumValues<T>().find { it.name == getString(key, null) } ?: otherwise

        private fun read(from: SharedPreferences) = Settings().run {
            Settings(
                from.pick("flash", flash), from.getBoolean("hdr", hdr), from.getInt("timer", timer), from.getBoolean("wide", wide), from.getBoolean("raw", raw), from.getBoolean("full", full),
                from.getBoolean("mirror", mirror), from.getBoolean("place", place), from.getBoolean("grid", grid), from.getBoolean("level", level), from.pick("size", size), from.getBoolean("fast", fast),
                from.getBoolean("steady", steady), from.getBoolean("sound", sound), from.pick("keys", keys), from.getBoolean("click", click),
                from.getString("from", null), from.getString("to", to) ?: to, from.pick("scan", scan),
            )
        }

        @Synchronized
        private fun flow(context: Context) = known ?: MutableStateFlow(read(prefs(context))).also { known = it }

        fun follow(context: Context): StateFlow<Settings> = flow(context).asStateFlow()
        fun of(context: Context): Settings = flow(context).value

        fun change(context: Context, how: (Settings) -> Settings) {
            val new = how(of(context))
            flow(context).value = new
            prefs(context).edit().putString("flash", new.flash.name).putBoolean("hdr", new.hdr).putInt("timer", new.timer).putBoolean("wide", new.wide).putBoolean("raw", new.raw).putBoolean("full", new.full)
                .putBoolean("mirror", new.mirror).putBoolean("place", new.place).putBoolean("grid", new.grid).putBoolean("level", new.level).putString("size", new.size.name).putBoolean("fast", new.fast)
                .putBoolean("steady", new.steady).putBoolean("sound", new.sound).putString("keys", new.keys.name).putBoolean("click", new.click).putString("from", new.from).putString("to", new.to).putString("scan", new.scan.name).apply()
        }
    }
}

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
