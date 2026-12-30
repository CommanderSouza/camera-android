package local.camera.android

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.camera.core.Exposure
import local.camera.core.Yuv
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The files as Android's own media store keeps them. They are deleted again. */
@RunWith(AndroidJUnit4::class)
class ShotsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val made = mutableListOf<Uri>()

    @After
    fun tidy() = made.forEach { context.contentResolver.delete(it, null, null) }

    private fun file(name: String, video: Boolean): Uri {
        val uri = context.contentResolver.insert(if (video) Shots.videos else Shots.photos, Shots.values(name, if (video) "video/mp4" else "image/jpeg"))!!
        made += uri
        context.contentResolver.openOutputStream(uri)!!.use { it.write(ByteArray(64)) }
        // The store counts in seconds
        Thread.sleep(1100)
        return uri
    }

    @Test
    fun aPhotoAfterAVideoIsTheLast() {
        file("test_old.jpg", false)
        file("test_1.mp4", true)
        val photo = file("test_2.jpg", false)
        assertEquals(photo, Shots.list(context, 1).single().uri)
    }

    @Test
    fun aVideoAfterAPhotoIsTheLast() {
        file("test_old.mp4", true)
        file("test_1.jpg", false)
        val video = file("test_2.mp4", true)
        val all = Shots.list(context, 3)
        assertEquals(video, all[0].uri)
        assertTrue(all[0].video)
        assertEquals(listOf("test_2.mp4", "test_1.jpg", "test_old.mp4"), all.map { it.name })
    }

    /** Grey, lighter to the right, as a camera of this size gives it; [light] makes it brighter. */
    private fun picture(width: Int, height: Int, light: Float): Yuv {
        val y = ByteBuffer.allocateDirect(width * height)
        val row = ByteArray(width) { (16 + it * 200f / width * light).toInt().coerceAtMost(235).toByte() }
        repeat(height) { y.put(row) }
        val uv = ByteBuffer.allocateDirect(width * height / 2)
        while (uv.hasRemaining()) uv.put(128.toByte())
        y.flip()
        uv.flip()
        return Yuv(width, height, y, uv, uv.duplicate().apply { position(1) }.slice(), width, width, 2)
    }

    private val exposure = Exposure(400, 20_000_000)

    private fun save(photo: android.graphics.Bitmap) {
        val about = Shots.About(90, false, exposure.iso, exposure.time, 1.88f, 5.59f, 24, System.currentTimeMillis(), null)
        val uri = Shots.save(context, photo, "test_merged", about).also { made += it }
        val exif = context.contentResolver.openInputStream(uri)!!.use(::ExifInterface)
        assertEquals(90, exif.rotationDegrees)
        assertEquals(400, exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0))
        assertEquals("0.02", exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME))
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, size) }
        assertEquals(photo.width to photo.height, size.outWidth to size.outHeight)
    }

    @Test
    fun hdrIsMergedAndSaved() = save(Merge.hdr(picture(1024, 768, 0.25f), picture(1024, 768, 1f), picture(1024, 768, 4f), exposure))

    @Test
    fun nightIsMergedAndSaved() = save(Merge.night(List(4) { picture(1024, 768, 0.5f) }, exposure))

    /** As large as the pictures of a real phone, to see that the memory is enough. */
    @Test
    fun largeOnes() = save(Merge.hdr(picture(4096, 3072, 0.25f), picture(4096, 3072, 1f), picture(4096, 3072, 4f), exposure))
}
