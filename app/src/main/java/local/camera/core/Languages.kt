package local.camera.core

/** A file of a pack. [size] is that of the download, [hash] the SHA-256 of what is in it, unpacked if it comes [packed]. */
data class PackFile(val name: String, val address: String, val size: Long, val hash: String, val packed: Boolean)

/** Files that lie together in one folder: a reader of a script, or a model from one language into another. */
data class Part(val name: String, val files: List<PackFile>) {
    val size: Long get() = files.sumOf { it.size }
}

/**
 * What one language needs: how to read it, and how to translate it into English and back. Each of the three can be missing, as there is no
 * model that does it. English is part of the app.
 */
data class Language(val code: String, val script: String, val reader: Part?, val toEnglish: Part?, val fromEnglish: Part?) {
    /** Whether text in it can be read from the picture and translated. */
    val from: Boolean get() = code == ENGLISH || reader != null && toEnglish != null

    /** Whether others can be translated into it. */
    val to: Boolean get() = code == ENGLISH || fromEnglish != null
    val parts: List<Part> get() = listOfNotNull(reader, toEnglish, fromEnglish)

    /** For Android, which writes the traditional characters otherwise. */
    val tag: String get() = if (code == "zh_hant") "zh-Hant" else if (code == "zh") "zh-Hans" else code

    companion object {
        const val ENGLISH = "en"

        /** The reader that comes with the app. */
        const val LATIN = "latin"
    }
}

/** Every language there is, from the list that `tools/languages.py` writes. */
class Languages(val all: List<Language>) {
    private val byCode = all.associateBy { it.code }
    operator fun get(code: String): Language? = byCode[code]

    /** From one language into another: by way of English, if it has to be. Null if it can't be done. */
    fun way(from: Language, to: Language): List<Part>? {
        if (from == to || !from.from || !to.to) return null
        return listOfNotNull(if (from.code == Language.ENGLISH) null else from.toEnglish, if (to.code == Language.ENGLISH) null else to.fromEnglish)
    }

    companion object {
        fun parse(text: String): Languages {
            val rows = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }.toList()
            val roots = rows.filter { it[0] == "models" || it[0] == "readers" }.associate { it[0] to it[1] }
            val parts = rows.filter { it[0].startsWith("read:") || '-' in it[0] }.associate { row ->
                val reads = row[0].startsWith("read:")
                row[0] to Part(row[0].removePrefix("read:"), row.drop(1).map { file ->
                    val (name, path, size, hash) = file.split('|')
                    PackFile(name, "${roots[if (reads) "readers" else "models"]}/$path", size.toLong(), hash, packed = !reads)
                })
            }
            return Languages(rows.filter { it[0] == "language" }.map { (_, code, script) ->
                Language(code, script, if (script == Language.LATIN) Part(script, emptyList()) else parts["read:$script"], parts["$code-en"], parts["en-$code"])
            })
        }
    }
}
