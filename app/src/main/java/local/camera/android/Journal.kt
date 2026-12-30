package local.camera.android

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** What became of the last photos of several, for the [Report]: only there can someone without a computer see why one failed. */
object Journal {
    private const val KEPT = 12
    private fun file(context: Context) = File(context.filesDir, "journal.txt")

    @Synchronized
    fun add(context: Context, text: String, problem: Throwable? = null) {
        if (problem != null) Log.w("Camera", text, problem)
        val runtime = Runtime.getRuntime()
        val memory = "${(runtime.totalMemory() - runtime.freeMemory()) shr 20} of ${runtime.maxMemory() shr 20} MB"
        val where = generateSequence(problem) { it.cause }.joinToString("") { one -> " | $one at " + one.stackTrace.take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" } }
        try {
            file(context).writeText((list(context) + "${LocalTime.now().truncatedTo(ChronoUnit.SECONDS)} $text, memory $memory$where").takeLast(KEPT).joinToString("\n"))
        } catch (e: IOException) {
            Log.w("Camera", "No journal", e)
        }
    }

    @Synchronized
    fun list(context: Context): List<String> = file(context).takeIf(File::exists)?.readLines().orEmpty().filter(String::isNotEmpty)
}
