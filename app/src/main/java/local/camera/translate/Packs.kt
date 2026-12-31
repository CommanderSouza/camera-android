package local.camera.translate

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import local.camera.core.Download
import local.camera.core.Language
import local.camera.core.Languages
import local.camera.core.PackFile
import local.camera.core.Part
import java.io.File

/** Where a language's pack stands. */
sealed interface Pack {
    data object Away : Pack

    /** [part] of 1; 0 while others come first. */
    data class Coming(val part: Float) : Pack
    data object Here : Pack
    data class Failed(val why: Download.Why) : Pack
}

/**
 * The packs of the languages: each is what it takes to read one and to translate it into English and back. This is the only place
 * where the app uses the network, and only after a touch on a download.
 */
class Packs private constructor(private val context: Context) {
    val languages: Languages = Languages.parse(context.assets.open("languages.txt").bufferedReader().use { it.readText() })
    private val root = File(context.filesDir, "packs")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val one = Mutex()
    private val jobs = mutableMapOf<String, Job>()
    init {
        Download.said = { text, problem -> Log.w("Packs", text, problem) }
    }

    private val states = MutableStateFlow(languages.all.associate { it.code to if (here(it)) Pack.Here else Pack.Away })

    /** By the code of the language. */
    val state: StateFlow<Map<String, Pack>> = states.asStateFlow()

    fun folder(part: Part) = File(root, part.name)
    private fun file(part: Part, file: PackFile) = File(folder(part), file.name)

    // Only what was checked gets its name
    private fun here(part: Part) = part.files.all { file(part, it).exists() }
    private fun here(language: Language) = language.parts.all(::here)

    /** What is still to be downloaded for it. */
    fun size(language: Language): Long = language.parts.sumOf { part -> if (here(part)) 0 else part.size }

    /** The room it takes. */
    fun room(language: Language): Long = language.parts.sumOf { part -> folder(part).listFiles()?.sumOf(File::length) ?: 0 }

    private fun set(language: Language, pack: Pack) = states.update { it + (language.code to pack) }

    @Synchronized
    fun download(language: Language) {
        if (jobs[language.code]?.isActive == true || states.value[language.code] == Pack.Here) return
        set(language, Pack.Coming(0f))
        // Android leaves the app alone for longer while a service runs
        runCatching { context.startService(Intent(context, Open::class.java)) }
        jobs[language.code] = scope.launch {
            try {
                val end = one.withLock { load(language) }
                set(language, end)
            } catch (e: CancellationException) {
                set(language, Pack.Away)
                throw e
            } finally {
                if (states.value.values.none { it is Pack.Coming }) context.stopService(Intent(context, Open::class.java))
            }
        }
    }

    /** Stops the download. What there is of it is kept for the next time. */
    @Synchronized
    fun stop(language: Language) {
        val job = jobs.remove(language.code) ?: return
        job.cancel()
        // It ends once the network answers, which can take a while
        if (states.value[language.code] is Pack.Coming) set(language, Pack.Away)
    }

    /** Takes it off the phone, but for what other languages need. */
    @Synchronized
    fun remove(language: Language) {
        stop(language)
        val others = languages.all.filter { it.code != language.code && states.value[it.code] != Pack.Away }.flatMap { it.parts }.map { it.name }.toSet()
        for (part in language.parts) if (part.name !in others && part.files.isNotEmpty()) folder(part).deleteRecursively()
        set(language, Pack.Away)
    }

    private suspend fun load(language: Language): Pack {
        val parts = language.parts.filterNot(::here)
        val whole = parts.sumOf { it.size }.coerceAtLeast(1)
        root.mkdirs()
        // Unpacked, a model is about a third larger, and both lie there for a moment
        if (root.usableSpace < whole * 5 / 2) return Pack.Failed(Download.Why.Room)
        var before = 0L
        for (part in parts) for (file in part.files) {
            val to = file(part, file)
            if (!to.exists()) {
                val problem = Download.load(file, to) { done -> set(language, Pack.Coming((before + done).toFloat() / whole)) }
                if (problem != null) return Pack.Failed(problem)
            }
            before += file.size
        }
        return Pack.Here
    }

    /** What the reader needs, which comes with the app or lies in a pack. */
    fun files(from: Language, to: Language): List<File>? {
        val way = languages.way(from, to) ?: return null
        val reader = from.reader ?: return null
        val own = File(context.filesDir, "models")
        val files = listOf(bundled("detector", own)) + if (from.script == Language.LATIN) listOf(bundled("latin/reader", own), bundled("latin/characters", own)) else listOf("reader", "characters").map { File(folder(reader), it) }
        return (files + way.map(::folder)).takeIf { all -> all.all(File::exists) }
    }

    /** The library reads files, and the app's own lie packed in it. */
    private fun bundled(name: String, own: File): File {
        val file = File(own, name)
        val size = context.assets.open("models/$name").use { it.available().toLong() }
        if (file.length() != size) {
            file.parentFile?.mkdirs()
            context.assets.open("models/$name").use { input -> file.outputStream().use(input::copyTo) }
        }
        return file
    }

    class Open : Service() {
        override fun onBind(intent: Intent?): IBinder? = null
        override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
    }

    companion object {
        private var known: Packs? = null

        @Synchronized
        fun of(context: Context): Packs = known ?: Packs(context.applicationContext).also { known = it }
    }
}
