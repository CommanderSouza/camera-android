package local.camera.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import local.camera.scan.Kind
import local.camera.scan.Scans
import local.camera.translate.Live
import local.camera.translate.Pack
import local.camera.translate.Packs
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import local.camera.core.Paint as Look

/** Scan, with a painted page and with photos of real ones if there are any in the app's files under `try/pages`. */
@RunWith(AndroidJUnit4::class)
class ScanTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scans = Scans.of(context)

    @Before
    fun empty() = scans.clear()

    private fun jpeg(bitmap: Bitmap) = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()

    /** White paper with lines, askew on a dark table. */
    private fun painted(): Bitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(70, 50, 40))
        Canvas(this).run {
            drawPath(Path().apply { moveTo(500f, 150f); lineTo(1130f, 190f); lineTo(1180f, 1050f); lineTo(440f, 1020f); close() }, Paint().apply { color = Color.rgb(225, 225, 220) })
            for (i in 0..14) drawText("A line of text, number $i, for the page", 540f, 270f + i * 48, Paint().apply { color = Color.rgb(40, 40, 60); textSize = 30f; isAntiAlias = true })
        }
    }

    @Test
    fun aPageIsFoundAndSaved() = runBlocking {
        val page = scans.add(jpeg(painted()), 0, null)
        assertTrue(page.found)
        assertEquals(500 / 1600.0, page.corners.topLeft.x, 0.02)
        assertEquals(1050 / 1200.0, page.corners.bottomRight.y, 0.02)
        val made = assertNotNull(Scans.load(scans.made(page), 4000))
        assertTrue(made.height > made.width, "${made.width} x ${made.height}")
        // Paper becomes white
        assertTrue(Color.green(made.getPixel(made.width / 2, made.height / 40)) > 235)
        for (look in Look.entries) {
            scans.edit(page) { it.copy(paint = look, turned = 90) }
            val now = withTimeout(30_000) { scans.pages.first { it.single().run { paint == look && turned == 90 } } }.single()
            val picture = assertNotNull(Scans.load(scans.made(now), 4000), look.name)
            assertTrue(picture.width > picture.height, look.name)
            for (kind in Kind.entries) check(scans.save(kind, "Test ${look.name}").single(), kind, true)
        }
    }

    private fun check(uri: android.net.Uri, kind: Kind, across: Boolean) {
        val resolver = context.contentResolver
        try {
            if (kind == Kind.Jpeg) {
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, size) }
                assertEquals("image/jpeg", size.outMimeType)
                assertEquals(across, size.outWidth > size.outHeight)
            } else PdfRenderer(assertNotNull(resolver.openFileDescriptor(uri, "r"))).use { pdf ->
                assertEquals(1, pdf.pageCount)
                pdf.openPage(0).use { page ->
                    assertEquals(across, page.width > page.height)
                    val drawn = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                    page.render(drawn, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    val light = (0 until 400).count { Color.green(drawn.getPixel(it % 20 * page.width / 20, it / 20 * page.height / 20)) > 150 }
                    assertTrue(light > 250, "$light of 400 are light")
                }
            }
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    @Test
    fun severalPages() = runBlocking {
        val first = scans.add(jpeg(painted()), 0, null)
        val second = scans.add(jpeg(painted()), 90, null)
        scans.move(second, -1)
        assertEquals(listOf(second.id, first.id), scans.pages.value.map { it.id })
        scans.remove(first)
        scans.back(first, 0)
        assertEquals(listOf(first.id, second.id), scans.pages.value.map { it.id })
        val saved = scans.save(Kind.Jpeg, "Two")
        assertEquals(2, saved.size)
        saved.forEach { context.contentResolver.delete(it, null, null) }
        val pdf = scans.save(Kind.Pdf, "Two / of: them").single()
        PdfRenderer(assertNotNull(context.contentResolver.openFileDescriptor(pdf, "r"))).use { assertEquals(2, it.pageCount) }
        context.contentResolver.delete(pdf, null, null)
        Unit
    }

    @Test
    fun withoutAPageItIsTheWholePhoto() = runBlocking {
        val page = scans.add(jpeg(Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(90, 110, 90)) }), 0, null)
        assertTrue(!page.found && page.corners == Scans.WHOLE)
        val made = assertNotNull(Scans.load(scans.made(page), 4000))
        assertTrue(abs(made.width / made.height.toFloat() - 4 / 3f) < 0.05f)
    }

    @Test
    fun realPhotos() = runBlocking {
        val photos = File(context.filesDir, "try/pages").listFiles().orEmpty().sorted()
        assumeTrue(photos.isNotEmpty())
        for (photo in photos) {
            val start = System.nanoTime()
            val page = scans.add(photo.readBytes(), 0, null)
            Log.i("Try", "${photo.name}: found ${page.found}, ${page.paint}, ${(System.nanoTime() - start) / 1_000_000} ms")
            assertTrue(page.found, photo.name)
            scans.made(page).copyTo(File(context.filesDir, "try/${photo.nameWithoutExtension}.${scans.made(page).extension}"), true)
        }
        // Stays to be looked at
        scans.save(Kind.Pdf, "Try")
        Unit
    }
}

/** Translate, with the packs from the internet: `adb shell am instrument -e packs ja,ko,zh …`; and what is in `try/texts` as `<code>.png`. */
@RunWith(AndroidJUnit4::class)
class TranslateTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val packs = Packs.of(context)

    @Test
    fun picturesAreReadAndTranslated() {
        val codes = InstrumentationRegistry.getArguments().getString("packs")?.split(",").orEmpty()
        assumeTrue(codes.isNotEmpty())
        val to = InstrumentationRegistry.getArguments().getString("to") ?: "en"
        for (code in (codes + to).distinct()) runBlocking {
            val language = assertNotNull(packs.languages[code])
            packs.download(language)
            val end = withTimeout(600_000) { packs.state.first { it[code] == Pack.Here || it[code] is Pack.Failed } }[code]
            assertEquals(Pack.Here, end, code)
        }
        for (code in codes) {
            val from = packs.languages[code]!!
            val into = packs.languages[to]!!
            var start = System.nanoTime()
            val live = Live(context, from, into, assertNotNull(packs.files(from, into)))
            Log.i("Try", "$code to $to: open in ${(System.nanoTime() - start) / 1_000_000} ms")
            try {
                val file = File(context.filesDir, "try/texts/$code.png").takeIf { it.exists() } ?: continue
                val picture = BitmapFactory.decodeFile(file.path).copy(Bitmap.Config.ARGB_8888, false)
                val bytes = ByteBuffer.allocate(picture.byteCount).also { picture.copyPixelsToBuffer(it) }.array()
                start = System.nanoTime()
                val all = live.picture(bytes, picture.width, picture.height)
                Log.i("Try", "$code: ${all.size} texts in ${(System.nanoTime() - start) / 1_000_000} ms")
                all.forEach { Log.i("Try", "$code: ${it.text.replace('\n', ' ')} = ${it.meaning.replace('\n', ' ')}") }
                assertTrue(all.isNotEmpty(), code)
            } finally {
                live.close()
            }
        }
    }
}
