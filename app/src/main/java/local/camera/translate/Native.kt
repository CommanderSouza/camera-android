package local.camera.translate

/** `translate/src/android.rs`, function by function. */
internal object Native {
    init {
        System.loadLibrary("translate")
    }

    /** [files]: what finds text, what reads it, its characters, then the folder of each step. [fonts]: path, index and weight of each. */
    @JvmStatic external fun open(from: String, to: String, script: String, files: Array<String>, fonts: Array<String>): Long
    @JvmStatic external fun close(live: Long)
    @JvmStatic external fun reads(live: Long, on: Boolean)
    @JvmStatic external fun again(live: Long)
    @JvmStatic external fun texts(live: Long, anchor: Long): Array<String>
    @JvmStatic external fun told(live: Long): String?
    @JvmStatic external fun picture(live: Long, rgba: ByteArray, width: Int, height: Int): Array<String>?

    // Only on the thread that draws
    @JvmStatic external fun painter(): Long
    @JvmStatic external fun done(painter: Long)
    @JvmStatic external fun draw(
        live: Long, painter: Long, texture: Int, width: Int, height: Int, surfaceWidth: Int, surfaceHeight: Int, uv: FloatArray, display: FloatArray, at: Long, out: FloatArray,
    ): Boolean
}
