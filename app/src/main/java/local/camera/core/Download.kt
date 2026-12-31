package local.camera.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Downloads the files of the packs. Nothing else in the app uses the network. */
object Download {
    enum class Why { Network, Room, Wrong }

    private const val TRIES = 4

    /** Doubled after each time that brought nothing; and who hears what went wrong. */
    var wait = 1000L
    var said: (String, Throwable?) -> Unit = { _, _ -> }

    /**
     * Brings [file] to [to], or says why not. What there is of a download that broke off is kept beside it, and the next one goes on
     * from there. [told]: how many bytes there are.
     */
    suspend fun load(file: PackFile, to: File, told: (Long) -> Unit): Why? {
        to.parentFile?.mkdirs()
        val part = File(to.path + ".part")
        var tries = 0
        while (part.length() != file.size) {
            val had = part.length()
            try {
                fetch(file, part, told)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                said("${file.address} broke off at ${part.length()}", e)
                // Any progress counts as a fresh start
                tries = if (part.length() > had) 0 else tries + 1
                if (tries >= TRIES) return Why.Network
                delay(wait shl tries)
            }
        }
        val whole = File(to.path + ".new")
        val right = try {
            hash(part, file.packed, whole) == file.hash
        } catch (e: IOException) {
            said("${file.address} can't be unpacked", e)
            false
        }
        part.delete()
        if (!right) {
            whole.delete()
            said("${file.address} is not what it should be", null)
            return Why.Wrong
        }
        return if (whole.renameTo(to)) null else Why.Room
    }

    /** Goes on where [part] ends. */
    private suspend fun fetch(file: PackFile, part: File, told: (Long) -> Unit) {
        if (part.length() > file.size) part.delete()
        val connection = URI(file.address).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            // As it is stored, or a part of it could not be asked for
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("User-Agent", "Camera")
            if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) throw IOException("Answer $code")
            FileOutputStream(part, code == HttpURLConnection.HTTP_PARTIAL).use { out ->
                val buffer = ByteArray(64 * 1024)
                var count = if (code == HttpURLConnection.HTTP_PARTIAL) part.length() else 0
                connection.inputStream.use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        count += read
                        if (count > file.size) throw IOException("Longer than it should be")
                        told(count)
                    }
                }
                if (count != file.size) throw IOException("Ended at $count of ${file.size}")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun hash(from: File, packed: Boolean, to: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val input: InputStream = from.inputStream().buffered(1 shl 16).let { if (packed) GZIPInputStream(it, 1 shl 16) else it }
        input.use { source ->
            to.outputStream().use { out ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
