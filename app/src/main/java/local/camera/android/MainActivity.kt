package local.camera.android

import android.Manifest.permission
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.camera.core.Language
import local.camera.core.Level
import local.camera.core.Names
import local.camera.core.Page
import local.camera.scan.CornersScreen
import local.camera.scan.Kind
import local.camera.scan.PageHands
import local.camera.scan.ScanScreen
import local.camera.scan.Scans
import local.camera.translate.Choosing
import local.camera.translate.LanguagesScreen
import local.camera.translate.Look
import local.camera.translate.Offer
import local.camera.translate.Opener
import local.camera.translate.Pack
import local.camera.translate.PackHands
import local.camera.translate.Packs
import local.camera.translate.Said
import local.camera.translate.TextsScreen
import local.camera.translate.TranslateView
import local.camera.translate.Translated
import local.camera.translate.name
import local.escale.theme.EscaleTheme
import org.fairscan.imageprocessing.Point
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The camera as an app of its own, and what Escale and the shortcuts open. */
class MainActivity : CameraActivity(false) {
    companion object {
        /** Opens the camera for something: its name as `for`, one of photo, selfie, video, night, scan and translate. */
        const val OPEN = "local.camera.action.OPEN"

        fun intent(context: Context, what: String): Intent = Intent(OPEN, null, context, MainActivity::class.java).putExtra("for", what)
    }
}

/** The camera over the lock screen. It shows nothing that was there before, and no settings. */
class LockedActivity : CameraActivity(true)

/** What lies over the camera. */
private enum class Over { Nothing, Settings, Report, Pages, Corners, Languages, Texts }

abstract class CameraActivity(private val locked: Boolean) : ComponentActivity(), Hands, PageHands, PackHands, SensorEventListener {
    private lateinit var engine: Engine
    private val levels = MutableStateFlow(Level(null, 0))
    private val clicks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val teller = Teller(lifecycleScope)
    private val transformer = MutableCoordinateTransformer()
    private var over by mutableStateOf(Over.Nothing)
    private val scans by lazy { Scans.of(this) }
    private val packs by lazy { Packs.of(this) }
    private val opener by lazy { Opener(this) }

    // Of the pages
    private var saves by mutableStateOf(false)
    private var cornersOf by mutableStateOf<String?>(null)

    // Of the languages: what the list is for, and which one is to be chosen once it is here
    private var choosing by mutableStateOf(Choosing.Nothing)
    private var wished by mutableStateOf<String?>(null)
    private var texts by mutableStateOf<List<Said>>(emptyList())
    private var view: TranslateView? = null
    private val looks = MutableStateFlow(Look())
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
                LaunchedEffect(state.mode, over) { teller.at(place()) }
                val quiet = state.mode.reads && !locked
                Box(Modifier.fillMaxSize()) {
                    CameraScreen(state, settings, { seen.value }, { level.value }, shown, this@CameraActivity, teller.snack, locked, clicks, reading = if (quiet) reading(state, settings) else Reading()) { modifier ->
                        if (state.mode == Mode.Translate) Translated(request, opener.live, state.still, engine.turned, quarter, modifier, { looks.value = it }) { view = it }
                        else request?.let { CameraXViewfinder(it, modifier, coordinateTransformer = transformer, onScreenFlashReady = { flash -> engine.screenFlash = flash }, onRelease = { engine.screenFlash = null }) }
                    }
                    if (over != Over.Nothing) Over(state, settings)
                }
            }
        }
    }

    /** What the sections that read show, and what they need as long as they are open. */
    @Composable
    private fun reading(state: State, settings: Settings): Reading {
        if (state.mode == Mode.Scan) {
            val pages by scans.pages.collectAsStateWithLifecycle()
            val busy by scans.busy.collectAsStateWithLifecycle()
            val sheet = engine.page.collectAsStateWithLifecycle()
            val newest = pages.lastOrNull()
            val pile by produceState<Bitmap?>(null, newest?.look, newest?.id) { value = newest?.let { withContext(Dispatchers.IO) { Scans.load(scans.made(it), 128) } } }
            return Reading({ sheet.value }, pages.size, pile, busy > 0)
        }
        val here by packs.state.collectAsStateWithLifecycle()
        val locale = resources.configuration.locales[0]
        val from = settings.from?.let { packs.languages[it] }?.takeIf { here[it.code] == Pack.Here && it.from }
        val to = packs.languages[settings.to]?.takeIf { here[it.code] == Pack.Here && it.to }
        opener.Keep(from, to)
        val live = opener.live
        LaunchedEffect(live) {
            if (live == null) return@LaunchedEffect
            launch { engine.seen.map { it.focusing }.distinctUntilChanged().collect { focusing -> withContext(Dispatchers.Default) { live.reads(!focusing) } } }
            looks.collect(engine::follow)
        }
        return Reading(from = from?.name(locale), to = to?.name(locale), swaps = from != null && to != null && from.to && to.from, ready = opener.ready)
    }

    /** What is open over the camera. */
    @Composable
    private fun Over(state: State, settings: Settings) {
        fun back() {
            over = when (over) {
                Over.Report -> Over.Settings
                Over.Languages -> if (choosing == Choosing.Nothing) Over.Settings else Over.Nothing
                Over.Corners -> Over.Pages
                else -> Over.Nothing
            }
        }
        BackHandler { back() }
        when (over) {
            Over.Nothing -> {}
            Over.Settings -> SettingsScreen(settings, state.can, this::change, { languages(Choosing.Nothing) }, { over = Over.Report }, ::back)
            Over.Report -> {
                val text by produceState<String?>(null) { value = withContext(Dispatchers.Default) { Report.of(this@CameraActivity) } }
                ReportScreen(text, ::back)
            }
            Over.Pages -> {
                val pages by scans.pages.collectAsStateWithLifecycle()
                val busy by scans.busy.collectAsStateWithLifecycle()
                val name = remember { getString(R.string.scan_name, DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.ROOT).format(LocalDateTime.now())) }
                ScanScreen(pages, busy > 0, settings.scan, name, this, teller.snack, saves, {
                    cornersOf = it.id
                    saves = false
                    over = Over.Corners
                }, ::back)
            }
            Over.Corners -> {
                val page = scans.pages.collectAsStateWithLifecycle().value.find { it.id == cornersOf } ?: return
                val photo by produceState<Bitmap?>(null, page.id, page.turned) { value = photo(page) }
                CornersScreen(page, photo, { corners ->
                    edit(page) { it.copy(corners = corners, found = true) }
                    over = Over.Pages
                }, ::back)
            }
            Over.Languages -> {
                val here by packs.state.collectAsStateWithLifecycle()
                val offers = packs.languages.all.map { Offer(it, here[it.code] ?: Pack.Away, if (here[it.code] == Pack.Here) packs.room(it) else packs.size(it)) }
                val wish = wished
                LaunchedEffect(wish, here[wish]) { if (wish != null && here[wish] == Pack.Here) packs.languages[wish]?.let(::pick) }
                LanguagesScreen(offers, choosing, if (choosing == Choosing.From) settings.from else settings.to, this, ::back)
            }
            Over.Texts -> TextsScreen(texts, ::copy, ::back)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // From the icon it stays as it was left
        if (intent.action == Intent.ACTION_MAIN) return
        val (mode, front) = wanted(intent)
        over = Over.Nothing
        engine.mode(mode)
        if (engine.state.value.front != front) engine.flip()
    }

    private fun wanted(intent: Intent): Pair<Mode, Boolean> = when (intent.action) {
        MainActivity.OPEN -> when (intent.getStringExtra("for")) {
            "selfie" -> Mode.Photo to true
            "video" -> Mode.Video to false
            "night" -> Mode.Night to false
            "scan" -> (if (locked) Mode.Photo else Mode.Scan) to false
            "translate" -> (if (locked) Mode.Photo else Mode.Translate) to false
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
        if (over != Over.Nothing) return super.onKeyDown(code, event)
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
        if (over == Over.Nothing && Settings.of(this).keys != Keys.Volume && (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN)) true else super.onKeyUp(code, event)

    private fun tell(event: Event) {
        when (event) {
            Event.Click -> clicks.tryEmit(Unit)
            is Event.Saved -> if (event.plain) say(getString(R.string.plain_photo))
            is Event.Paper -> lifecycleScope.launch {
                val from = place()
                try {
                    val page = scans.add(event.photo, event.turned, event.lens)
                    // Not over something else that was opened meanwhile
                    if (!page.found && place() == from) say(getString(R.string.no_corners), getString(R.string.corners)) {
                        cornersOf = page.id
                        over = Over.Corners
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // A phone that lacks memory for it, too
                    Journal.add(this@CameraActivity, "page failed", e)
                    say(getString(R.string.no_page))
                }
            }
            is Event.Failed -> say(getString(if (event.video) R.string.no_video else R.string.no_photo))
        }
    }

    /** The section and what lies over it. */
    private fun place(): Any = engine.state.value.mode to over

    private fun say(text: String, action: String? = null, onGone: () -> Unit = {}, onAction: () -> Unit = {}) = teller.say(text, place(), action, onGone, onAction)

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
        if (engine.state.value.mode == Mode.Translate) {
            val view = view ?: return
            // It is turned as the phone is held
            val quarter = levels.value.quarter
            val (width, height) = if (quarter % 180 == 0) view.width to view.height else view.height to view.width
            if (width == 0 || engine.state.value.still) return
            val there = Page.turn(Point(at.x / width.toDouble(), at.y / height.toDouble()), quarter)
            val (x, y) = view.inCamera(there.x.toFloat(), there.y.toFloat()) ?: return
            return engine.focus(x * size.width, y * size.height, size.width, size.height, lock)
        }
        val point = with(transformer) { at.transform() }
        engine.focus(point.x, point.y, size.width, size.height, lock)
    }

    override fun settings() {
        over = Over.Settings
    }

    // The pages

    override fun pages(save: Boolean) {
        saves = save
        over = Over.Pages
    }

    override fun edit(page: Page, how: (Page) -> Page) = scans.edit(page, how)
    override fun move(page: Page, by: Int) = scans.move(page, by)
    override suspend fun picture(page: Page): Bitmap? = withContext(Dispatchers.IO) { Scans.load(scans.made(page), 1600) }
    override suspend fun photo(page: Page): Bitmap? = scans.upright(page, 1600)

    override fun remove(page: Page) {
        val at = scans.pages.value.indexOfFirst { it.id == page.id }
        scans.remove(page)
        say(getString(R.string.page_removed), getString(R.string.reset), { scans.forget(page) }) { scans.back(page, at) }
    }

    override fun save(kind: Kind, name: String, share: Boolean) {
        change { it.copy(scan = kind) }
        lifecycleScope.launch {
            val saved = try {
                scans.save(kind, name)
            } catch (e: IOException) {
                Journal.add(this@CameraActivity, "scan not saved", e)
                return@launch say(getString(R.string.scan_not_saved))
            }
            scans.clear()
            over = Over.Nothing
            val type = if (kind == Kind.Pdf) "application/pdf" else "image/jpeg"
            if (share) {
                val send = if (saved.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, saved[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(saved))
                send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).clipData = ClipData.newRawUri(null, saved[0]).apply { saved.drop(1).forEach { addItem(ClipData.Item(it)) } }
                startActivity(Intent.createChooser(send, null))
            } else say(getString(R.string.scan_saved, if (kind == Kind.Pdf) Scans.PAPERS else Scans.PICTURES), getString(R.string.open)) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(saved[0], type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (_: ActivityNotFoundException) {
                    say(getString(R.string.no_app))
                }
            }
        }
    }

    // The languages

    override fun languages(choosing: Choosing) {
        this.choosing = choosing
        wished = null
        over = Over.Languages
    }

    override fun swap() = change { it.copy(from = it.to, to = it.from ?: it.to) }

    override fun pick(language: Language) {
        val code = language.code
        // The same twice is meant as the other way round
        change {
            if (choosing == Choosing.From) it.copy(from = code, to = if (it.to != code) it.to else it.from?.takeIf { old -> packs.languages[old]?.to == true && old != code } ?: if (code == Language.ENGLISH) spoken() else Language.ENGLISH)
            else it.copy(to = code, from = if (it.from != code) it.from else it.to.takeIf { old -> packs.languages[old]?.from == true && old != code })
        }
        wished = null
        over = Over.Nothing
    }

    /** What English is translated into, where nothing else is said: the first language of the phone that is here. */
    private fun spoken(): String = (0 until resources.configuration.locales.size()).map { resources.configuration.locales[it].language }
        .firstOrNull { it != Language.ENGLISH && packs.languages[it]?.to == true && packs.state.value[it] == Pack.Here } ?: Language.ENGLISH

    override fun download(language: Language) {
        if (choosing != Choosing.Nothing) wished = language.code
        packs.download(language)
    }

    override fun stop(language: Language) = packs.stop(language)
    override fun remove(language: Language) = packs.remove(language)

    override fun texts() {
        val live = opener.live ?: return
        lifecycleScope.launch {
            texts = withContext(Dispatchers.Default) { live.texts(looks.value.anchor) }
            over = Over.Texts
        }
    }

    private fun copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))

    override fun keep() {
        val picture = view?.bitmap ?: return
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { Shots.save(this@CameraActivity, picture, Names.photo(System.currentTimeMillis())) }
                say(getString(R.string.picture_saved))
            } catch (e: IOException) {
                Journal.add(this@CameraActivity, "translated picture not saved", e)
                say(getString(R.string.no_photo))
            }
        }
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
