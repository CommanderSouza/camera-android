package local.camera.scan

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import local.camera.core.Page
import local.camera.core.Paint
import local.camera.core.Pdf
import local.camera.core.PdfPage
import local.camera.core.paper
import org.fairscan.imageprocessing.CameraIntrinsics
import org.fairscan.imageprocessing.ColorMode
import org.fairscan.imageprocessing.OpticalMeasures
import org.fairscan.imageprocessing.Point
import org.fairscan.imageprocessing.Quad
import org.fairscan.imageprocessing.autoColorMode
import org.fairscan.imageprocessing.encodeJpeg
import org.fairscan.imageprocessing.encodePng
import org.fairscan.imageprocessing.extractDocument
import org.fairscan.imageprocessing.packBitsMsbFirst
import org.fairscan.imageprocessing.scaledTo
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** What a scan is saved as. */
enum class Kind { Pdf, Jpeg }

/**
 * The pages that are scanned and not saved yet. They stay when the app is closed: the photo of each as it was taken, what to do with it
 * in `pages.txt`, and what came out of that.
 */
class Scans private constructor(private val context: Context) {
    private val folder = File(context.filesDir, "scan")
    private val list = File(folder, "pages.txt")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // A page takes some 100 MB while it is made
    private val one = Mutex()
    private val all = MutableStateFlow(read())
    val pages: StateFlow<List<Page>> = all.asStateFlow()
    private val count = MutableStateFlow(0)

    /** How many are being straightened. */
    val busy: StateFlow<Int> = count.asStateFlow()

    init {
        clean()
    }

    private fun read(): List<Page> = try {
        if (list.exists()) list.readLines().mapNotNull(Page::parse).filter { photo(it).exists() && made(it).exists() } else emptyList()
    } catch (e: IOException) {
        Log.w(TAG, "No pages", e)
        emptyList()
    }

    private fun change(how: (List<Page>) -> List<Page>) {
        all.update(how)
        val now = all.value
        scope.launch(Dispatchers.IO) {
            one.withLock {
                if (now === all.value) try {
                    folder.mkdirs()
                    val new = File(folder, "pages.new")
                    new.writeText(now.joinToString("\n") { it.line })
                    new.renameTo(list)
                } catch (e: IOException) {
                    // They are still there until the app closes
                    Log.w(TAG, "Pages not kept", e)
                }
            }
        }
    }

    private fun photo(page: Page) = File(folder, "${page.id}.photo.jpg")

    /** The finished page. Its name changes with everything that is done to it, so that nobody shows an old one. */
    fun made(page: Page) = File(folder, "${page.id}.${page.look}.${if (page.paint == Paint.Dots) "png" else "jpg"}")

    /**
     * A photo of a page: finds it, straightens it, cleans it up. [turned]: how far the photo has to be turned to be upright.
     * [lens]: the focal length and the sensor's width, for the page's true proportions.
     */
    suspend fun add(photo: ByteArray, turned: Int, lens: Pair<Float, Float>?): Page = working {
        val finder = Finder.of(context)
        val picture = decode(photo) ?: throw IOException("Not a photo")
        val found = finder.find(picture, quick = false)
        folder.mkdirs()
        val source = mat(photo)
        try {
            val auto = if (found == null) ColorMode.COLOR else autoColorMode(source, found.mask, found.corners.scaledTo(1, 1, source.cols(), source.rows()))
            val page = Page(System.currentTimeMillis().toString(36), found?.corners ?: WHOLE, turned, if (auto == ColorMode.COLOR) Paint.Color else Paint.Gray, auto != ColorMode.COLOR, found != null, lens)
            // Written anew, as the photo says itself how it is turned
            photo(page).writeBytes(encodeJpeg(source, 92))
            make(page, source)
            change { it + page }
            page
        } finally {
            source.release()
            picture.recycle()
        }
    }

    /** Does it anew with [how]. */
    fun edit(page: Page, how: (Page) -> Page) {
        scope.launch(CoroutineExceptionHandler { _, e -> Log.w(TAG, "Page not changed", e) }) {
            working {
                val now = all.value.find { it.id == page.id } ?: return@working
                val new = how(now)
                if (new == now) return@working
                val source = mat(photo(now).readBytes())
                try {
                    make(new, source)
                } finally {
                    source.release()
                }
                change { old -> old.map { if (it.id == new.id) new else it } }
                if (made(new) != made(now)) made(now).delete()
            }
        }
    }

    fun move(page: Page, by: Int) = change { old ->
        val from = old.indexOfFirst { it.id == page.id }
        val to = from + by
        if (from < 0 || to !in old.indices) old else old.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** Its files stay, so that it can be brought [back], until it is [forget]ten. */
    fun remove(page: Page) = change { old -> old.filterNot { it.id == page.id } }

    fun back(page: Page, at: Int) = change { old -> if (old.any { it.id == page.id }) old else old.toMutableList().apply { add(at.coerceIn(0, size), page) } }

    /** Takes the files of a page that was removed off the phone. */
    fun forget(page: Page) {
        scope.launch(Dispatchers.IO) {
            one.withLock { if (all.value.none { it.id == page.id }) folder.listFiles { file -> file.name.substringBefore('.') == page.id }?.forEach(File::delete) }
        }
    }

    fun clear() {
        val old = all.value
        change { emptyList() }
        old.forEach(::forget)
    }

    /** What no page needs, such as after the app was closed while a page could still be brought back. */
    private fun clean() {
        val known = all.value.map { it.id }.toSet()
        folder.listFiles { file -> file != list && file.name.substringBefore('.') !in known }?.forEach(File::delete)
    }

    private suspend fun <T> working(work: suspend () -> T): T = withContext(Dispatchers.Default) {
        count.update { it + 1 }
        try {
            one.withLock {
                Finder.ready()
                work()
            }
        } finally {
            count.update { it - 1 }
        }
    }

    private fun make(page: Page, source: Mat) {
        val corners = page.corners.scaledTo(1, 1, source.cols(), source.rows())
        val color = when (page.paint) {
            Paint.Photo -> ColorMode.ORIGINAL
            Paint.Color -> ColorMode.COLOR
            Paint.Gray -> ColorMode.GRAYSCALE
            Paint.Dots -> ColorMode.BLACK_AND_WHITE
        }
        val lens = page.lens?.let { (focal, width) -> OpticalMeasures(CameraIntrinsics(focal, width), null) }
        val made = extractDocument(source, corners, page.turned, color, if (page.gray) ColorMode.GRAYSCALE else ColorMode.COLOR, if (page.paint == Paint.Dots) DOTS else PIXELS, lens)
        try {
            made(page).writeBytes(if (page.paint == Paint.Dots) encodePng(made) else encodeJpeg(made, 82))
        } finally {
            made.release()
        }
    }

    /** The photo as it was taken but upright, for setting the corners. */
    suspend fun upright(page: Page, long: Int): Bitmap? = withContext(Dispatchers.IO) {
        val picture = load(photo(page), long) ?: return@withContext null
        val turn = android.graphics.Matrix().apply { postRotate(page.turned.toFloat()) }
        Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, turn, true)
    }

    // Saving

    /** Saves all pages, as one PDF or one photo each, and says where. */
    suspend fun save(kind: Kind, name: String): List<Uri> = withContext(Dispatchers.IO) {
        val pages = all.value
        val clean = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().ifEmpty { "Scan" }
        when (kind) {
            Kind.Pdf -> listOf(store(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "$clean.pdf", "application/pdf", PAPERS) { Pdf.write(pages.map(::printed), clean, it) })
            Kind.Jpeg -> pages.mapIndexed { i, page ->
                store(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), if (pages.size == 1) "$clean.jpg" else "$clean ${i + 1}.jpg", "image/jpeg", PICTURES) { it.write(jpeg(page)) }
            }
        }
    }

    private fun jpeg(page: Page): ByteArray = made(page).readBytes().let { bytes ->
        if (page.paint != Paint.Dots) return bytes
        Finder.ready()
        val dots = mat(bytes, Imgcodecs.IMREAD_GRAYSCALE)
        try {
            encodeJpeg(dots, 85)
        } finally {
            dots.release()
        }
    }

    private fun printed(page: Page): PdfPage {
        val bytes = made(page).readBytes()
        val image = if (page.paint == Paint.Dots) {
            Finder.ready()
            val dots = mat(bytes, Imgcodecs.IMREAD_GRAYSCALE)
            try {
                val gray = ByteArray(dots.cols() * dots.rows()).also { dots.get(0, 0, it) }
                PdfPage.Dots(packBitsMsbFirst(gray, dots.cols(), dots.rows()), dots.cols(), dots.rows())
            } finally {
                dots.release()
            }
        } else {
            val size = size(bytes)
            PdfPage.Jpeg(bytes, size.outWidth, size.outHeight, Pdf.grayJpeg(bytes))
        }
        val (width, height) = paper(image.width, image.height)
        return PdfPage(image, width, height)
    }

    private fun store(to: Uri, name: String, type: String, folder: String, write: (OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(to, values) ?: throw IOException("No place for it")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Not opened")).buffered().use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    companion object {
        private const val TAG = "Scans"

        /** About 200 dots to the inch for A4, and 280 where a dot is only black or white. */
        private const val PIXELS = 4_000_000L
        private const val DOTS = 8_000_000L
        val PAPERS = "${Environment.DIRECTORY_DOCUMENTS}/Scans"
        val PICTURES = "${Environment.DIRECTORY_PICTURES}/Scans"
        val WHOLE = Quad(Point(0, 0), Point(1, 0), Point(1, 1), Point(0, 1))
        private var known: Scans? = null

        @Synchronized
        fun of(context: Context): Scans = known ?: Scans(context.applicationContext).also { known = it }

        private fun size(bytes: ByteArray) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }

        /** Small, as the model looks at something smaller still. */
        private fun decode(bytes: ByteArray): Bitmap? {
            val size = size(bytes)
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample(size, 1024) })
        }

        fun load(file: File, long: Int): Bitmap? {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }
            return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample(size, long) })
        }

        private fun sample(size: BitmapFactory.Options, long: Int): Int {
            var by = 1
            while (maxOf(size.outWidth, size.outHeight) / (by * 2) >= long) by *= 2
            return by
        }

        private fun mat(bytes: ByteArray, how: Int = Imgcodecs.IMREAD_COLOR or Imgcodecs.IMREAD_IGNORE_ORIENTATION): Mat {
            val from = MatOfByte(*bytes)
            return try {
                Imgcodecs.imdecode(from, how).also { if (it.empty()) throw IOException("Not a picture") }
            } finally {
                from.release()
            }
        }
    }
}
