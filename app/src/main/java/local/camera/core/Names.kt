package local.camera.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the files are called: as most cameras do it, so that galleries sort them in between the others. */
object Names {
    private val FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)
    private var last = ""
    private var count = 0

    fun photo(at: Long, zone: ZoneId = ZoneId.systemDefault()) = "IMG_" + distinct(at, zone)
    fun video(at: Long, zone: ZoneId = ZoneId.systemDefault()) = "VID_" + distinct(at, zone)

    /** Two within a second get a number. */
    @Synchronized
    private fun distinct(at: Long, zone: ZoneId): String {
        val name = FORMAT.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(at), zone))
        count = if (name == last) count + 1 else 0
        last = name
        return if (count == 0) name else "${name}_$count"
    }
}
