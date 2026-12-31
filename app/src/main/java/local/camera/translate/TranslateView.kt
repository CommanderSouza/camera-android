package local.camera.translate

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Process
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.camera.core.SurfaceRequest
import local.camera.core.Turned

/**
 * The preview of the camera with the translations in it, which the library draws in one go. After the live view of David Ventura's
 * Offline Translator (GPL-3.0-or-later). In a texture and not a surface of its own, so that it gets the corners of the screen around it.
 */
@SuppressLint("ViewConstructor")
class TranslateView(context: Context, private val told: (Look) -> Unit) : TextureView(context), TextureView.SurfaceTextureListener {
    /** Who reads. Without one it is only the preview. */
    @Volatile
    var live: Live? = null

    /** Stands still, with what it shows. */
    @Volatile
    var still = false

    /** How far the picture of the camera is turned from how the phone is held upright, in degrees. */
    @Volatile
    var turned = 90

    private var painter: Painter? = null

    // CameraX asks for a surface and this has one, each when it likes
    private val lock = Any()
    private var asked: SurfaceRequest? = null
    private var given: SurfaceRequest? = null
    private var surface: Surface? = null

    init {
        surfaceTextureListener = this
        isOpaque = true
    }

    fun show(request: SurfaceRequest) {
        synchronized(lock) {
            if (request === asked || request === given) return
            request.addRequestCancellationListener(context.mainExecutor) {
                synchronized(lock) {
                    if (asked === request) asked = null
                    if (given === request) given = null
                }
            }
            asked = request
            painter?.camera(request.resolution.width, request.resolution.height)
            give()
        }
    }

    private fun give() {
        val request = asked ?: return
        val to = surface ?: return
        // It is let go when this view goes, not when the camera does
        request.provideSurface(to, context.mainExecutor) {}
        given = request
        asked = null
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        synchronized(lock) {
            painter = Painter(Surface(texture), width, height).also { new ->
                (asked ?: given)?.resolution?.let { new.camera(it.width, it.height) }
                new.start()
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        painter?.size(width, height)
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        val old = synchronized(lock) {
            surface = null
            // CameraX would go on with a surface that is gone
            given?.invalidate()
            given = null
            painter.also { painter = null }
        }
        old?.finish()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    /** A place on this view as one in the picture of the camera, both from 0 to 1. */
    fun inCamera(x: Float, y: Float): Pair<Float, Float>? = painter?.turned()?.let { Turned.at(it, x, 1 - y) }

    /** Everything of OpenGL happens on this thread. */
    private inner class Painter(private val window: Surface, private var width: Int, private var height: Int) : Thread("translate") {
        private val wake = Object()
        private var running = true
        private var fresh = false
        private var cameraWidth = 0
        private var cameraHeight = 0
        private var frames: SurfaceTexture? = null

        fun size(width: Int, height: Int) = synchronized(wake) {
            this.width = width
            this.height = height
        }

        /** Without it the camera would send its smallest pictures. */
        fun camera(width: Int, height: Int) = synchronized(wake) {
            cameraWidth = width
            cameraHeight = height
            frames?.setDefaultBufferSize(width, height)
            Unit
        }

        fun turned(): FloatArray? = synchronized(wake) { if (cameraWidth == 0 || width == 0) null else Turned.of(cameraWidth, cameraHeight, width, height, turned) }

        fun finish() {
            synchronized(wake) {
                running = false
                wake.notifyAll()
            }
            join(1000)
        }

        override fun run() {
            // Before the reader, which keeps every core busy
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            val gl = Gl.open(window) ?: return
            var brush = 0L
            var own: Surface? = null
            val names = IntArray(1)
            try {
                brush = Native.painter()
                if (brush == 0L) return
                GLES20.glGenTextures(1, names, 0)
                GLES20.glBindTexture(TEXTURE, names[0])
                GLES20.glTexParameteri(TEXTURE, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(TEXTURE, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(TEXTURE, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(TEXTURE, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                val texture = SurfaceTexture(names[0])
                texture.setOnFrameAvailableListener {
                    synchronized(wake) {
                        fresh = true
                        wake.notifyAll()
                    }
                }
                synchronized(wake) {
                    if (cameraWidth > 0) texture.setDefaultBufferSize(cameraWidth, cameraHeight)
                    frames = texture
                }
                own = Surface(texture)
                post { synchronized(lock) { if (painter === this) { surface = own; give() } } }
                draw(gl, brush, texture, names[0])
            } finally {
                synchronized(wake) {
                    frames?.release()
                    frames = null
                }
                own?.release()
                if (names[0] != 0) GLES20.glDeleteTextures(1, names, 0)
                Native.done(brush)
                gl.close()
                window.release()
            }
        }

        private fun draw(gl: Gl, brush: Long, texture: SurfaceTexture, name: Int) {
            val out = FloatArray(3)
            while (true) {
                val (w, h) = synchronized(wake) {
                    while (running && !fresh) wake.wait()
                    if (!running) return
                    fresh = false
                    width to height
                }
                texture.updateTexImage()
                val from = turned()
                if (still || from == null) continue
                val (cw, ch) = Turned.small(w, h)
                val draw = { live: Long -> Native.draw(live, brush, name, cw, ch, w, h, from, Turned.clip(cw, ch), texture.timestamp, out) }
                val reader = live
                val drawn = try {
                    if (reader == null) draw(0) else reader.with(null) { draw(it) } ?: draw(0)
                } catch (e: IllegalStateException) {
                    Log.w("Translate", "Not drawn", e)
                    false
                }
                if (drawn) EGL14.eglSwapBuffers(gl.display, gl.surface)
                if (reader != null) told(Look(Look.State.entries[out[0].toInt()], out[1].toLong(), out[2]))
            }
        }
    }

    private class Gl(val display: EGLDisplay, val context: EGLContext, val surface: EGLSurface) {
        fun close() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            // The display is the whole app's, so it stays
            EGL14.eglReleaseThread()
        }

        companion object {
            private const val ES3 = 0x40

            fun open(window: Surface): Gl? {
                val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                val version = IntArray(2)
                if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) return null
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                val wanted = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, ES3, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE)
                if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) || count[0] == 0) return null
                val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
                val surface = EGL14.eglCreateWindowSurface(display, configs[0], window, intArrayOf(EGL14.EGL_NONE), 0)
                if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                    Log.e("Translate", "No OpenGL: ${EGL14.eglGetError()}")
                    return null
                }
                return Gl(display, context, surface)
            }
        }
    }

    private companion object {
        const val TEXTURE = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
    }
}
