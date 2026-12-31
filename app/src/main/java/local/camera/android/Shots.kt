package local.camera.android

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A photo or a video this app made. */
data class Shot(val uri: Uri, val name: String, val video: Boolean, val taken: Long, val length: Long = 0, val path: String? = null)

/** The photos and videos, which are ordinary files in DCIM/Camera. */
object Shots {
    const val FOLDER = "DCIM/Camera"
    private val collection: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val photos: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val videos: Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    fun values(name: String, type: String) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, type)
        put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
    }

    /** The newest first. Without a permission for all pictures these are the app's own, which is what is wanted. */
    fun list(context: Context, limit: Int): List<Shot> {
        val columns = arrayOf(FileColumns._ID, FileColumns.DISPLAY_NAME, FileColumns.MEDIA_TYPE, FileColumns.DATE_TAKEN, FileColumns.DATE_ADDED, FileColumns.DURATION, FileColumns.DATA)
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${FileColumns.MEDIA_TYPE} IN (?, ?) AND ${FileColumns.OWNER_PACKAGE_NAME} = ? AND ${FileColumns.MIME_TYPE} <> ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(FileColumns.MEDIA_TYPE_IMAGE.toString(), FileColumns.MEDIA_TYPE_VIDEO.toString(), context.packageName, DNG))
            // Not as columns and a direction, which Android gives to the last column only
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${FileColumns.DATE_ADDED} DESC, ${FileColumns._ID} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        return context.contentResolver.query(collection, columns, query, null)?.use {
            buildList {
                while (it.moveToNext() && size < limit) {
                    val video = it.getInt(2) == FileColumns.MEDIA_TYPE_VIDEO
                    add(Shot(ContentUris.withAppendedId(if (video) videos else photos, it.getLong(0)), it.getString(1).orEmpty(), video, it.getLong(3).takeIf { at -> at > 0 } ?: (it.getLong(4) * 1000), it.getLong(5), it.getString(6)))
                }
            }
        }.orEmpty()
    }

    /** The newest one, and again whenever something changes. */
    fun last(context: Context): Flow<Shot?> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(self: Boolean) {
                trySend(Unit)
            }
        }
        context.contentResolver.registerContentObserver(MediaStore.AUTHORITY_URI, true, observer)
        trySend(Unit)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.conflate().map {
        try {
            list(context, 1).firstOrNull()
        } catch (e: IllegalArgumentException) {
            // Just after the phone started its files are not there yet. It is told when they are.
            Log.w("Shots", "No files yet", e)
            null
        }
    }.flowOn(Dispatchers.IO)

    /** What the camera knows of a photo that this app makes itself of several. */
    data class About(
        val rotation: Int, val mirrored: Boolean, val iso: Int, val time: Long, val aperture: Float?, val focal: Float?, val equivalent: Int?, val taken: Long, val place: Location?,
    )

    /** Saves a photo among the others. */
    fun save(context: Context, bitmap: Bitmap, name: String, about: About): Uri {
        val resolver = context.contentResolver
        val values = values("$name.jpg", "image/jpeg").apply {
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            put(MediaStore.MediaColumns.DATE_TAKEN, about.taken)
        }
        val uri = resolver.insert(photos, values) ?: throw IOException("No place for it")
        try {
            (resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Not opened")).use { opened ->
                ParcelFileDescriptor.AutoCloseOutputStream(opened.dup()).use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)) throw IOException("Not encoded") }
                // ExifInterface reads from where the file was left, which is its end
                Os.lseek(opened.fileDescriptor, 0, OsConstants.SEEK_SET)
                ExifInterface(opened.fileDescriptor).describe(bitmap, about)
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Saves a picture of the screen, about which a camera knows nothing. */
    fun save(context: Context, bitmap: Bitmap, name: String): Uri {
        val resolver = context.contentResolver
        val uri = resolver.insert(photos, values("$name.jpg", "image/jpeg").apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: throw IOException("No place for it")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Not opened")).use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)) throw IOException("Not encoded") }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun ExifInterface.describe(bitmap: Bitmap, about: About) {
        val at = Instant.ofEpochMilli(about.taken).atZone(ZoneId.systemDefault())
        val time = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT).format(at)
        val offset = DateTimeFormatter.ofPattern("xxx", Locale.ROOT).format(at)
        for (tag in listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED)) setAttribute(tag, time)
        for (tag in listOf(ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED)) setAttribute(tag, offset)
        setAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, String.format(Locale.ROOT, "%03d", about.taken % 1000))
        setAttribute(ExifInterface.TAG_MAKE, android.os.Build.MANUFACTURER)
        setAttribute(ExifInterface.TAG_MODEL, android.os.Build.MODEL)
        setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, bitmap.width.toString())
        setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, bitmap.height.toString())
        setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, about.iso.toString())
        setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (about.time / 1e9).toString())
        about.aperture?.let { setAttribute(ExifInterface.TAG_F_NUMBER, it.toString()) }
        about.focal?.let { setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 1000).toInt()}/1000") }
        about.equivalent?.let { setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, it.toString()) }
        setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        rotate(about.rotation)
        if (about.mirrored) flipHorizontally()
        about.place?.let(::setGpsInfo)
        saveAttributes()
    }

    const val DNG = "image/x-adobe-dng"
    const val QUALITY = 96
}
