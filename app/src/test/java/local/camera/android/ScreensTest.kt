package local.camera.android

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import local.camera.core.Exposure
import local.camera.core.Exposures
import local.camera.core.Level
import local.camera.core.Limits
import local.camera.core.Sensor
import local.camera.core.Side
import local.escale.theme.EscaleTheme
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screens with a painted view in place of a camera, drawn on the JVM in light and dark and with Escale's square and round corners.
 * `gradle :app:recordRoborazziDebug` redraws src/test/screenshots.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = Application::class)
class ScreensTest(private val dark: Boolean, private val corner: Int) {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val name = (if (dark) "dark" else "light") + "_r$corner"

    @Before
    fun setUp() {
        if (dark) RuntimeEnvironment.setQualifiers("+night")
        SampleTheme.use(context, corner)
    }

    private object NoHands : Hands {
        override fun mode(mode: Mode) = Unit
        override fun flip() = Unit
        override fun zoom(zoom: Float) = Unit
        override fun focus(at: Offset, lock: Boolean) = Unit
        override fun unlock() = Unit
        override fun bias(steps: Int) = Unit
        override fun manual(manual: Manual) = Unit
        override fun torch(on: Boolean) = Unit
        override fun shutter() = Unit
        override fun pause() = Unit
        override fun change(how: (Settings) -> Settings) = Unit
        override fun last() = Unit
        override fun settings() = Unit
        override fun allow() = Unit
    }

    private val limits = Limits(100, 6400, 100_000, 30 * Exposures.SECOND)
    private val can = Can(true, limits, 10f, White.entries, -18..18, 1 / 6f, raw = true, full = true, fast = true, steady = true, sizes = VideoSize.entries)
    private val side = Side.of(listOf(Sensor("0", false, 5.6f, 8.19f, 6.14f, 1f, 10f), Sensor("2", false, 2f, 5.22f, 3.93f, 1f, 8f)), false)
    private val still = State(side = side, flips = true, can = can)
    private val seen = Seen(Exposure(320, 16_666_666), 0.8f)
    private val upright = Level(0.2f, 0)

    /** Hills at sunset. */
    @Composable
    private fun View(modifier: Modifier) = Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF31507C), Color(0xFFE39A6B), Color(0xFFF3CF9B)), endY = size.height * 0.65f))
        drawCircle(Color(0xFFFFF2CF), size.width * 0.07f, Offset(size.width * 0.68f, size.height * 0.47f))
        for ((i, color) in listOf(Color(0xFF6B5B7E), Color(0xFF3F4A63), Color(0xFF1F2B33)).withIndex()) drawPath(Path().apply {
            val top = size.height * (0.52f + i * 0.13f)
            moveTo(0f, size.height)
            lineTo(0f, top)
            cubicTo(size.width * 0.3f, top - size.height * 0.12f, size.width * (0.4f + i * 0.1f), top + size.height * 0.1f, size.width, top - size.height * 0.05f)
            lineTo(size.width, size.height)
            close()
        }, color)
    }

    private val thumbnail: Bitmap by lazy {
        Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also {
            android.graphics.Canvas(it).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 96f, 96f, 0xFF88B7D8.toInt(), 0xFF3E7A4E.toInt(), Shader.TileMode.CLAMP) })
        }
    }

    private fun shoot(file: String, content: @Composable () -> Unit) = captureRoboImage("src/test/screenshots/${file}_$name.png") { EscaleTheme { content() } }

    private fun camera(file: String, state: State, settings: Settings = Settings(), level: Level = upright, open: Boolean = false, locked: Boolean = false) =
        shoot(file) { CameraScreen(state, settings, { seen }, { level }, thumbnail, NoHands, SnackbarHostState(), locked, open = open) { View(it) } }

    @Test
    fun photo() = camera("photo", still)

    @Test
    fun hdrWithGridAndLevel() = camera("photo_hdr", still.copy(zoom = 1.4f, bias = 4, merging = 1), Settings(hdr = true, timer = 3, grid = true, level = true), Level(4f, 0))

    @Test
    fun byHand() = camera("photo_by_hand", still.copy(manual = Manual(Exposure(400, Exposures.SECOND / 30))), Settings(flash = Flash.On, wide = true), open = true)

    @Test
    fun night() = camera("night", still.copy(mode = Mode.Night, work = Work.Taking(0.6f)))

    @Test
    fun video() = camera("video", still.copy(mode = Mode.Video, zoom = 0.6f, dropped = setOf(Dropped.Steady)), Settings(sound = false))

    @Test
    fun recording() = camera("recording", still.copy(mode = Mode.Video, work = Work.Recording(83, false, false)), level = Level(0f, 90))

    @Test
    fun noPermission() = camera("needs_camera", State(trouble = Trouble.Permission), locked = true)

    @Test
    fun settings() = shoot("settings") { SettingsScreen(Settings(mirror = true), can, {}, {}) {} }

    @Test
    fun report() = shoot("report") { ReportScreen("Camera 0.1.0\nNothing A065 (Pong), Android 16, API 36\n\nWHAT THE APP MAKES OF IT\nback: buttons [0.6, 1.0, 2.0]\n") {} }

    @Test
    @Config(qualifiers = "pt-rBR-w412dp-h1500dp-xhdpi")
    fun portuguese() {
        if (dark || corner != 24) return
        shoot("settings_pt") { SettingsScreen(Settings(fast = true), can, {}, {}) {} }
    }

    @Test
    @Config(qualifiers = "pt-rBR-w360dp-h640dp-xhdpi")
    fun small() {
        if (dark || corner != 24) return
        camera("small_pt", still.copy(mode = Mode.Video, merging = 1), open = true)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0} corner={1}")
        fun cases() = listOf(arrayOf<Any>(false, 0), arrayOf<Any>(false, 24), arrayOf<Any>(true, 0), arrayOf<Any>(true, 24))
    }
}
