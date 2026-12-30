package local.camera.android

import android.Manifest.permission
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.util.Size
import android.view.KeyEvent
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.viewfinder.compose.MutableCoordinateTransformer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.camera.core.Level
import local.escale.theme.EscaleTheme

/** The camera as an app of its own, and what Escale and the shortcuts open. */
class MainActivity : CameraActivity(false) {
    companion object {
        /** Opens the camera for something: its name as `for`, one of photo, selfie, video and night. */
        const val OPEN = "local.camera.action.OPEN"

        fun intent(context: Context, what: String): Intent = Intent(OPEN, null, context, MainActivity::class.java).putExtra("for", what)
    }
}

/** The camera over the lock screen. It shows nothing that was there before, and no settings. */
class LockedActivity : CameraActivity(true)

abstract class CameraActivity(private val locked: Boolean) : ComponentActivity(), Hands, SensorEventListener {
    private lateinit var engine: Engine
    private val levels = MutableStateFlow(Level(null, 0))
    private val clicks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val snack = SnackbarHostState()
    private val transformer = MutableCoordinateTransformer()
    private var showsSettings by mutableStateOf(false)
    private var last: Shot? = null
    private val since = System.currentTimeMillis()
    private var closely = false
    private val sensors by lazy { getSystemService(SensorManager::class.java) }

    private val ask = registerForActivityResult(RequestMultiplePermissions()) { granted ->
        engine.start()
        if (granted[permission.CAMERA] == false && !shouldShowRequestPermissionRationale(permission.CAMERA)) refused = true
    }

    /** Android doesn't ask again. */
    private var refused = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val (mode, front) = wanted(intent)
        engine = Engine(this, this, mode, front)
        if (!has(permission.CAMERA) && savedInstanceState == null) ask.launch(arrayOf(permission.CAMERA, permission.RECORD_AUDIO))
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { engine.events.collect(::tell) } }
        lifecycleScope.launch {
            engine.state.collect {
                // Nobody touches the screen while a video is made
                if (it.recording || it.work is Work.Waiting) window.addFlags(FLAG_KEEP_SCREEN_ON) else window.clearFlags(FLAG_KEEP_SCREEN_ON)
            }
        }
        setContent {
            EscaleTheme {
                val state by engine.state.collectAsStateWithLifecycle()
                val settings by Settings.follow(this).collectAsStateWithLifecycle()
                val seen = engine.seen.collectAsStateWithLifecycle()
                val level = levels.collectAsStateWithLifecycle()
                val request by engine.surface.collectAsStateWithLifecycle()
                val shots = remember { Shots.last(this).map { shot -> shot?.takeIf { !locked || it.taken >= since }.also { last = it }?.let { thumbnail(it.uri) } } }
                val shown by shots.collectAsStateWithLifecycle(null)
                val quarter by remember { derivedStateOf { level.value.quarter } }
                LaunchedEffect(quarter) { engine.turned(quarter) }
                LifecycleResumeEffect(settings.level) {
                    listen(settings.level)
                    onPauseOrDispose { sensors.unregisterListener(this@CameraActivity) }
                }
                Box(Modifier.fillMaxSize()) {
                    CameraScreen(state, settings, { seen.value }, { level.value }, shown, this@CameraActivity, snack, locked, clicks) { modifier ->
                        request?.let { CameraXViewfinder(it, modifier, coordinateTransformer = transformer, onScreenFlashReady = { flash -> engine.screenFlash = flash }, onRelease = { engine.screenFlash = null }) }
                    }
                    if (showsSettings) {
                        var report by rememberSaveable { mutableStateOf(false) }
                        BackHandler { if (report) report = false else showsSettings = false }
                        if (report) {
                            val text by produceState<String?>(null) { value = withContext(Dispatchers.Default) { Report.of(this@CameraActivity) } }
                            ReportScreen(text) { report = false }
                        } else SettingsScreen(settings, state.can, this@CameraActivity::change, { report = true }) { showsSettings = false }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // From the icon it stays as it was left
        if (intent.action == Intent.ACTION_MAIN) return
        val (mode, front) = wanted(intent)
        showsSettings = false
        engine.mode(mode)
        if (engine.state.value.front != front) engine.flip()
    }

    private fun wanted(intent: Intent): Pair<Mode, Boolean> = when (intent.action) {
        MainActivity.OPEN -> when (intent.getStringExtra("for")) {
            "selfie" -> Mode.Photo to true
            "video" -> Mode.Video to false
            "night" -> Mode.Night to false
            else -> Mode.Photo to false
        }
        MediaStore.INTENT_ACTION_VIDEO_CAMERA -> Mode.Video to false
        else -> Mode.Photo to false
    }

    /** How the phone is held: now and then for the symbols, and often for the line of the level. */
    private fun listen(closely: Boolean) {
        this.closely = closely
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors.registerListener(this, sensor, if (closely) SensorManager.SENSOR_DELAY_UI else SensorManager.SENSOR_DELAY_NORMAL)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val new = Level.of(event.values[0], event.values[1], event.values[2], levels.value.quarter)
        // Without the line, nothing has to be drawn for each little move
        if (closely || new.quarter != levels.value.quarter) levels.value = new
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val state = engine.state.value
        if (showsSettings) return super.onKeyDown(code, event)
        when (code) {
            KeyEvent.KEYCODE_CAMERA -> if (event.repeatCount == 0) engine.shutter()
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> when (Settings.of(this).keys) {
                Keys.Shutter -> if (event.repeatCount == 0) engine.shutter()
                Keys.Zoom -> engine.zoom(state.zoom * if (code == KeyEvent.KEYCODE_VOLUME_UP) 1.05f else 1 / 1.05f)
                Keys.Volume -> return super.onKeyDown(code, event)
            }
            else -> return super.onKeyDown(code, event)
        }
        return true
    }

    /** Else Android would make its sound when the key comes up. */
    override fun onKeyUp(code: Int, event: KeyEvent): Boolean =
        if (!showsSettings && Settings.of(this).keys != Keys.Volume && (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN)) true else super.onKeyUp(code, event)

    private fun tell(event: Event) {
        when (event) {
            Event.Click -> clicks.tryEmit(Unit)
            is Event.Saved -> if (event.plain) say(getString(R.string.plain_photo))
            is Event.Failed -> say(getString(if (event.video) R.string.no_video else R.string.no_photo))
        }
    }

    private fun say(text: String, action: String? = null, onAction: () -> Unit = {}) {
        lifecycleScope.launch {
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar(text, action) == SnackbarResult.ActionPerformed) onAction()
        }
    }

    private suspend fun thumbnail(uri: Uri): Bitmap? = withContext(Dispatchers.IO) { runCatching { contentResolver.loadThumbnail(uri, Size(256, 256), null) }.getOrNull() }

    // The buttons

    override fun mode(mode: Mode) = engine.mode(mode)
    override fun flip() = engine.flip()
    override fun zoom(zoom: Float) = engine.zoom(zoom)
    override fun unlock() = engine.unlock()
    override fun bias(steps: Int) = engine.bias(steps)
    override fun manual(manual: Manual) = engine.manual(manual)
    override fun torch(on: Boolean) = engine.torch(on)
    override fun shutter() = engine.shutter()
    override fun pause() = engine.pause()
    override fun change(how: (Settings) -> Settings) = Settings.change(this, how)

    override fun focus(at: Offset, lock: Boolean) {
        val size = engine.surface.value?.resolution ?: return
        val point = with(transformer) { at.transform() }
        engine.focus(point.x, point.y, size.width, size.height, lock)
    }

    override fun settings() {
        showsSettings = true
    }

    override fun allow() {
        when {
            has(permission.CAMERA) -> engine.start()
            refused -> startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            else -> ask.launch(arrayOf(permission.CAMERA, permission.RECORD_AUDIO))
        }
    }

    override fun last() {
        val shot = last ?: return
        if (!locked) return open(shot)
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = open(shot)
        })
    }

    /**
     * In Gallery, Escale's companion, among the others; else in whatever shows pictures. It opens on top of the camera, so that
     * going back comes back here.
     */
    private fun open(shot: Shot) {
        val gallery = if (shot.path == null) emptyList() else listOf("local.gallery.android", "local.gallery.android.debug").map {
            Intent("local.gallery.action.OPEN").setClassName(it, "local.gallery.android.MainActivity").putExtra("path", shot.path)
        }
        val ways = gallery + Intent(Intent.ACTION_VIEW).setDataAndType(shot.uri, contentResolver.getType(shot.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        for (way in ways) try {
            return startActivity(way)
        } catch (_: ActivityNotFoundException) {
            continue
        }
        say(getString(R.string.no_app))
    }
}
