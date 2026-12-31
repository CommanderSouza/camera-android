package local.camera.translate

import android.content.Context
import android.graphics.fonts.FontStyle
import android.graphics.fonts.SystemFonts
import local.camera.core.Language
import java.io.File
import java.util.Locale

/** What a text in the picture says, and what it means. */
data class Said(val text: String, val meaning: String)

/** Where it is with the picture. */
data class Look(val state: State = State.Idle, val anchor: Long = 0, val scale: Float = 0f) {
    enum class State { Idle, Reading, Held, Lost }
}

/** The library with one language to read and one to write. Opening takes a second or so, and about 150 MB of memory. */
class Live(context: Context, from: Language, to: Language, files: List<File>) {
    private var live = Native.open(from.code, to.code, from.script, files.map { it.path }.toTypedArray(), fonts(to))

    /** Closed by one thread while another draws, so each waits for the other. */
    @Synchronized
    internal fun <T> with(otherwise: T, use: (Long) -> T): T = if (live == 0L) otherwise else use(live)

    /** Reading waits while the lens moves. */
    fun reads(on: Boolean) = with(Unit) { Native.reads(it, on) }

    /** Forgets what it saw. */
    fun again() = with(Unit) { Native.again(it) }

    fun texts(anchor: Long): List<Said> = with(emptyList()) { pairs(Native.texts(it, anchor)) }

    /** About the last look, for the report. */
    fun told(): String? = with(null) { Native.told(it) }

    fun picture(rgba: ByteArray, width: Int, height: Int): List<Said> = with(emptyList()) { pairs(Native.picture(it, rgba, width, height) ?: emptyArray()) }

    private fun pairs(all: Array<String>) = all.toList().chunked(2) { (text, meaning) -> Said(text, meaning) }

    @Synchronized
    fun close() {
        if (live != 0L) Native.close(live)
        live = 0
    }

    private companion object {
        /** The phone's fonts for a language, the best first: those made for it, those for its script, then the usual one. */
        fun fonts(language: Language): Array<String> {
            val locale = Locale.Builder().setLanguageTag(language.tag).build()
            val script = android.icu.util.ULocale.addLikelySubtags(android.icu.util.ULocale.forLocale(locale)).script
            val all = SystemFonts.getAvailableFonts().filter { it.file != null && it.style.slant == FontStyle.FONT_SLANT_UPRIGHT }
            fun rank(font: android.graphics.fonts.Font): Int {
                val name = font.file?.name.orEmpty()
                val tags = (0 until font.localeList.size()).map { font.localeList[it] }
                return when {
                    script in USUAL && name.startsWith("Roboto-") -> 0
                    tags.any { it.language == locale.language && (it.script.isEmpty() || it.script == script) } && "Serif" !in name -> 1
                    tags.any { it.script == script } && "Serif" !in name && "UI" !in name -> 2
                    tags.any { it.script == script } -> 3
                    name.startsWith("Roboto-") -> 4
                    script in USUAL && name.startsWith("Roboto") -> 5
                    else -> 9
                }
            }
            return all.map { it to rank(it) }.filter { it.second < 9 }.sortedBy { it.second }
                .flatMap { (font, _) -> listOf(font.file!!.path, font.ttcIndex.toString(), font.style.weight.toString()) }.toTypedArray()
        }

        /** What Roboto writes. */
        val USUAL = setOf("Latn", "Cyrl", "Grek")
    }
}
