package local.camera.android

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Size
import local.escale.integration.EscaleProvider
import java.io.ByteArrayOutputStream

/**
 * What Escale can ask: `recent`, with a `limit`, for the newest photos and videos of this app, each with a small picture. The
 * camera itself it opens as anyone can, with [MainActivity.OPEN].
 */
class ShareWithEscale : EscaleProvider() {
    override fun answer(context: Context, method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "recent") return null
        val all = Shots.list(context, (extras?.getInt("limit", 4) ?: 4).coerceIn(1, MOST)).mapNotNull { shot -> small(context, shot)?.let { shot to it } }
        return Bundle().apply {
            putBoolean("ready", true)
            putStringArray("uris", Array(all.size) { all[it].first.uri.toString() })
            putStringArray("paths", Array(all.size) { all[it].first.path.orEmpty() })
            putBooleanArray("videos", BooleanArray(all.size) { all[it].first.video })
            putLongArray("times", LongArray(all.size) { all[it].first.taken })
            all.forEachIndexed { i, (_, picture) -> putByteArray("picture$i", picture) }
        }
    }

    /** As a JPEG, since all of them go to Escale in one piece, which has to stay small. */
    private fun small(context: Context, shot: Shot): ByteArray? = runCatching {
        val picture = context.contentResolver.loadThumbnail(shot.uri, Size(SIDE, SIDE), null)
        ByteArrayOutputStream().use {
            picture.compress(Bitmap.CompressFormat.JPEG, 80, it)
            it.toByteArray()
        }
    }.getOrNull()

    companion object {
        private const val MOST = 8
        private const val SIDE = 240

        fun changed(context: Context) = EscaleProvider.changed(context)
    }
}
