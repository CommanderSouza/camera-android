package local.camera.core

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.DeflaterOutputStream

/** One page of a [Pdf]: its picture, and the size of the paper in points, which are 1/72 inch. */
class PdfPage(val image: Image, val width: Float, val height: Float) {
    sealed interface Image {
        val width: Int
        val height: Int
    }

    /** As it is: a PDF holds JPEG files. */
    class Jpeg(val bytes: ByteArray, override val width: Int, override val height: Int, val gray: Boolean) : Image

    /** Black and white, eight dots to a byte with the first in the highest bit, and 1 for black. */
    class Dots(val bits: ByteArray, override val width: Int, override val height: Int) : Image
}

/** A PDF that holds a picture on each page and nothing else. */
object Pdf {
    fun write(pages: List<PdfPage>, title: String, to: OutputStream) {
        val out = Counted(to)
        val places = mutableListOf<Long>()
        fun item(write: () -> Unit) {
            places += out.count
            out.text("${places.size} 0 obj\n")
            write()
            out.text("\nendobj\n")
        }

        fun stream(about: String, bytes: ByteArray) {
            out.text("<< $about /Length ${bytes.size} >>\nstream\n")
            out.write(bytes)
            out.text("\nendstream")
        }
        out.text("%PDF-1.4\n")
        // Some bytes that are no text, for whoever has to tell
        out.write(byteArrayOf('%'.code.toByte(), -30, -29, -49, -45, '\n'.code.toByte()))
        item { out.text("<< /Type /Catalog /Pages 2 0 R >>") }
        item { out.text("<< /Type /Pages /Count ${pages.size} /Kids [${pages.indices.joinToString(" ") { "${FIRST + it * 3} 0 R" }}] >>") }
        item { out.text("<< /Title ${hex(title)} /Producer (Camera) >>") }
        for ((i, page) in pages.withIndex()) {
            val own = FIRST + i * 3
            val (w, h) = listOf(page.width, page.height).map { String.format(Locale.ROOT, "%.2f", it) }
            item { out.text("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $w $h] /Contents ${own + 1} 0 R /Resources << /XObject << /P ${own + 2} 0 R >> >> >>") }
            item { stream("", "q $w 0 0 $h 0 0 cm /P Do Q".encodeToByteArray()) }
            item {
                val image = page.image
                val size = "/Type /XObject /Subtype /Image /Width ${image.width} /Height ${image.height}"
                when (image) {
                    is PdfPage.Jpeg -> stream("$size /ColorSpace /Device${if (image.gray) "Gray" else "RGB"} /BitsPerComponent 8 /Filter /DCTDecode", image.bytes)
                    is PdfPage.Dots -> stream("$size /ColorSpace /DeviceGray /BitsPerComponent 1 /Decode [1 0] /Filter /FlateDecode", ByteArrayOutputStream().also { packed -> DeflaterOutputStream(packed).use { it.write(image.bits) } }.toByteArray())
                }
            }
        }
        val index = out.count
        out.text("xref\n0 ${places.size + 1}\n0000000000 65535 f \n")
        for (place in places) out.text(String.format(Locale.ROOT, "%010d 00000 n \n", place))
        out.text("trailer\n<< /Size ${places.size + 1} /Root 1 0 R /Info 3 0 R >>\nstartxref\n$index\n%%EOF\n")
        out.flush()
    }

    /** The catalog, the list of pages and the title come before the pages. */
    private const val FIRST = 4

    /** Whether a JPEG has one channel. It says so where it gives its size. */
    fun grayJpeg(bytes: ByteArray): Boolean {
        fun at(i: Int) = bytes[i].toInt() and 0xff
        var i = 2
        while (i + 9 < bytes.size) {
            if (at(i) != 0xff) return false
            val kind = at(i + 1)
            // Those of a size, without the tables between them
            if (kind in 0xc0..0xcf && kind !in setOf(0xc4, 0xc8, 0xcc)) return at(i + 9) == 1
            i += 2 + (at(i + 2) shl 8) + at(i + 3)
        }
        return false
    }

    private fun hex(text: String) = "<FEFF" + text.toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) } + ">"

    private class Counted(private val to: OutputStream) : OutputStream() {
        var count = 0L
            private set

        fun text(text: String) = write(text.encodeToByteArray())
        override fun write(b: Int) {
            to.write(b)
            count++
        }

        override fun write(b: ByteArray, from: Int, length: Int) {
            to.write(b, from, length)
            count += length
        }

        override fun flush() = to.flush()
    }
}

/** The paper that a scan of [width] by [height] dots stands for, in points: A4, Letter or Legal if it has their shape, else as wide as A4. */
fun paper(width: Int, height: Int): Pair<Float, Float> {
    val long = maxOf(width, height).toFloat() / minOf(width, height)
    val (w, h) = PAPERS.filter { (w, h) -> h / w / long in 0.97f..1.03f }.minByOrNull { (w, h) -> kotlin.math.abs(h / w - long) } ?: (A4 to A4 * long)
    return if (width <= height) w to h else h to w
}

private const val A4 = 595.28f
private val PAPERS = listOf(A4 to 841.89f, 612f to 792f, 612f to 1008f)
