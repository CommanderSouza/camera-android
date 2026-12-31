package local.camera.core

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.fairscan.imageprocessing.Point
import org.fairscan.imageprocessing.Quad
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The list that comes with the app. */
class LanguagesTest {
    private val all = Languages.parse(File("src/main/assets/languages.txt").readText())
    private operator fun get(code: String) = assertNotNull(all[code])

    @Test
    fun manyLanguagesAndNotOnlyThree() {
        assertTrue(all.all.size > 50)
        assertTrue(all.all.count { it.from } > 40)
        for (code in listOf("ja", "ko", "zh", "zh_hant", "ar", "ru", "hi", "th", "el", "pt", "de")) assertTrue(this[code].from && this[code].to, code)
        // They have no reader that knows their letters
        for (code in listOf("vi", "bn", "he")) assertTrue(!this[code].from && this[code].to, code)
    }

    @Test
    fun aPairWithoutEnglishTakesTwoSteps() {
        assertEquals(listOf("ja-en", "en-pt"), all.way(this["ja"], this["pt"])?.map { it.name })
        assertEquals(listOf("ja-en"), all.way(this["ja"], this["en"])?.map { it.name })
        assertEquals(listOf("en-ko"), all.way(this["en"], this["ko"])?.map { it.name })
        assertNull(all.way(this["vi"], this["en"]))
        assertNull(all.way(this["ja"], this["ja"]))
    }

    @Test
    fun aPackHasEverythingForItsLanguage() {
        assertEquals(listOf("cj", "ja-en", "en-ja"), this["ja"].parts.map { it.name })
        assertEquals(this["ja"].reader, this["zh"].reader)
        for (language in all.all) for (part in language.parts) for (file in part.files) {
            assertTrue(file.size > 1000 && file.hash.length == 64 && file.address.startsWith("https://"), file.address)
            // A name becomes a file's
            assertFalse('/' in file.name || ".." in file.name)
        }
        assertEquals(0, this["en"].parts.sumOf { it.size })
    }
}

class DownloadTest {
    private val folder = Files.createTempDirectory("packs").toFile()
    private val content = Random(1).nextBytes(300_000)
    private val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(content) } }.toByteArray()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val asked = mutableListOf<String?>()

    /** After how many bytes each connection ends, one after the other. */
    private var breaks = mutableListOf<Int>()

    @BeforeTest
    fun start() {
        Download.wait = 1
        server.createContext("/") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            asked += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            exchange.sendResponseHeaders(if (range == null) 200 else 206, (packed.size - from).toLong())
            val end = breaks.removeFirstOrNull()?.let { minOf(from + it, packed.size) } ?: packed.size
            exchange.responseBody.write(packed, from, end - from)
            runCatching { exchange.close() }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        server.stop(0)
        folder.deleteRecursively()
        Download.wait = 1000
    }

    private fun hash(of: ByteArray) = MessageDigest.getInstance("SHA-256").digest(of).joinToString("") { "%02x".format(it) }
    private fun file(hash: String = hash(content)) = PackFile("model", "http://127.0.0.1:${server.address.port}/model.gz", packed.size.toLong(), hash, true)
    private val to = File(folder, "ja-en/model")

    @Test
    fun aBrokenConnectionGoesOnWhereItEnded() = runBlocking {
        breaks = mutableListOf(100_000, 50_000)
        val told = mutableListOf<Long>()
        assertNull(Download.load(file(), to) { told += it })
        assertContentEquals(content, to.readBytes())
        assertEquals(listOf(null, "bytes=100000-", "bytes=150000-"), asked.toList())
        assertEquals(told.sorted(), told)
        assertEquals(packed.size.toLong(), told.last())
        assertEquals(listOf("model"), to.parentFile.list()?.toList())
    }

    @Test
    fun whatIsNotTheRightFileIsNotKept() = runBlocking {
        assertEquals(Download.Why.Wrong, Download.load(file("0".repeat(64)), to) {})
        assertEquals(emptyList(), to.parentFile.list()?.toList())
    }

    @Test
    fun withoutAConnectionItGivesUpAndKeepsWhatItHas() = runBlocking {
        breaks = MutableList(20) { if (it == 0) 80_000 else 0 }
        assertEquals(Download.Why.Network, Download.load(file(), to) {})
        assertFalse(to.exists())
        assertEquals(80_000, File(to.path + ".part").length())
        breaks.clear()
        assertNull(Download.load(file(), to) {})
        assertEquals("bytes=80000-", asked.last())
        assertContentEquals(content, to.readBytes())
    }
}

class PageTest {
    private val corners = Quad(Point(0.1, 0.2), Point(0.8, 0.25), Point(0.9, 0.7), Point(0.15, 0.75))

    @Test
    fun aPageIsKeptAsText() {
        val page = Page("abc", corners, 270, Paint.Dots, gray = true, found = true, lens = 5.6f to 8.19f)
        assertEquals(page, Page.parse(page.line))
        assertEquals(page.copy(lens = null), Page.parse(page.copy(lens = null).line))
        assertNull(Page.parse("abc\tnothing"))
        assertTrue(page.look != page.copy(turned = 0).look && page.look != page.copy(paint = Paint.Gray).look)
    }

    @Test
    fun theCornersTurnWithThePicture() {
        assertEquals(Point(1, 0), Page.turn(Point(0, 0), 90))
        assertEquals(Point(0, 1), Page.turn(Point(0, 0), 270))
        for (degrees in listOf(0, 90, 180, 270)) for ((a, b) in Page.list(corners).zip(Page.list(Page.turn(Page.turn(corners, degrees), -degrees)))) {
            assertEquals(a.x, b.x, 1e-9)
            assertEquals(a.y, b.y, 1e-9)
        }
    }

    @Test
    fun thePreviewShowsOnlyWhatStays() {
        fun moved(by: Double) = Page.quad(Page.list(corners).map { Point(it.x + by, it.y) })
        val steady = Steady()
        assertNull(steady.next(corners))
        assertNull(steady.next(moved(0.01)))
        assertNotNull(steady.next(corners))
        assertNotNull(steady.next(null))
        assertNotNull(steady.next(null))
        assertNull(steady.next(null))
        assertNull(steady.next(corners))
        assertNull(steady.next(moved(0.3)))
        assertNull(steady.next(corners))
    }
}

class PdfTest {
    @Test
    fun aPdfThatOthersCanRead() {
        val dots = PdfPage.Dots(ByteArray(40 * 400) { if (it / 40 % 40 < 20) -1 else 0 }, 320, 400)
        val out = ByteArrayOutputStream()
        Pdf.write(listOf(PdfPage(dots, 595f, 842f), PdfPage(dots, 612f, 792f)), "Conta de água", out)
        val text = out.toByteArray().toString(Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4") && text.endsWith("%%EOF\n"))
        // Every item is where the index says
        val index = text.substringAfterLast("startxref\n").substringBefore('\n').toInt()
        assertTrue(text.startsWith("xref", index))
        Regex("(\\d{10}) 00000 n").findAll(text).forEachIndexed { i, at -> assertTrue(text.startsWith("${i + 1} 0 obj", at.groupValues[1].toInt()), "item ${i + 1}") }
        File("build/test.pdf").writeBytes(out.toByteArray())
    }

    @Test
    fun paperOfTheUsualSizes() {
        val (width, height) = paper(1654, 2339)
        assertEquals(595f, width, 2f)
        assertEquals(842f, height, 2f)
        val (across, up) = paper(2339, 1654)
        assertTrue(across > up)
    }
}

class TurnedTest {
    private fun at(width: Int, height: Int, degrees: Int, x: Float, y: Float) = Turned.at(Turned.of(1600, 1200, width, height, degrees), x, y).let { (a, b) -> Math.round(a * 1000) / 1000.0 to Math.round(b * 1000) / 1000.0 }

    @Test
    fun aCameraThatLiesOnItsSide() {
        // Turned clockwise by 90 degrees it is upright: its lower left corner is then at the top left. From below, that is 0, 1.
        assertEquals(0.0 to 1.0, at(1200, 1600, 90, 0f, 1f))
        assertEquals(0.0 to 0.0, at(1200, 1600, 90, 1f, 1f))
        assertEquals(1.0 to 1.0, at(1200, 1600, 90, 0f, 0f))
        // Held sideways, with nothing to turn
        assertEquals(0.0 to 0.0, at(1600, 1200, 0, 0f, 1f))
        assertEquals(1.0 to 1.0, at(1600, 1200, 180, 0f, 1f))
        assertEquals(1.0 to 0.0, at(1200, 1600, 270, 0f, 1f))
    }

    @Test
    fun whatDoesNotFitIsCutEvenly() {
        assertEquals(0.5 to 0.5, at(900, 1600, 90, 0.5f, 0.5f))
        assertEquals(0.0 to 0.875, at(900, 1600, 90, 0f, 1f))
    }
}
