package local.camera.android

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import local.camera.core.Level
import local.camera.scan.outline
import local.camera.translate.Choosing
import local.camera.translate.Ready
import org.fairscan.imageprocessing.Quad
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the buttons do. */
interface Hands {
    fun mode(mode: Mode)
    fun flip()
    fun zoom(zoom: Float)

    /** At a point of the preview as it is on the screen; [lock] keeps focus and exposure there. */
    fun focus(at: Offset, lock: Boolean)
    fun unlock()
    fun bias(steps: Int)
    fun manual(manual: Manual)
    fun torch(on: Boolean)
    fun shutter()
    fun pause()
    fun change(how: (Settings) -> Settings)

    /** The photo that was taken last, in the gallery. */
    fun last()

    /** The scanned pages; [save] goes on to saving them. */
    fun pages(save: Boolean)

    /** To choose a language. */
    fun languages(choosing: Choosing)
    fun swap()

    /** What the translated picture says, to read and to copy. */
    fun texts()

    /** Saves the translated picture that stands still. */
    fun keep()
    fun settings()

    /** Asks for the camera again, or opens Android's page about the app. */
    fun allow()
}

/** What the two sections that read have to show. [page] changes many times a second. */
class Reading(
    val page: () -> Quad? = { null },
    val pages: Int = 0,
    /** The newest page. */
    val pile: Bitmap? = null,
    /** A page is being straightened. */
    val busy: Boolean = false,
    /** The names of the languages; without one there is still one to choose. */
    val from: String? = null,
    val to: String? = null,
    val swaps: Boolean = false,
    val ready: Ready = Ready.No,
)

/** Where the preview was touched last, and when. */
private data class Touch(val at: Offset, val number: Int, val lock: Boolean)

/**
 * The camera: what it can be set to on top, the preview, the modes and the shutter. It stands upright whichever way the phone is held,
 * and only the symbols turn. With [locked], as over the lock screen, there are no settings. [seen] and [level] change many times a second,
 * so they are read only where they are shown.
 */
@Composable
fun CameraScreen(
    state: State, settings: Settings, seen: () -> Seen, level: () -> Level, last: Bitmap?, hands: Hands, snack: SnackbarHostState, locked: Boolean = false, clicks: Flow<Unit> = emptyFlow(),
    open: Boolean = false, reading: Reading = Reading(), preview: @Composable (Modifier) -> Unit,
) = Surface(Modifier.fillMaxSize(), color = ScreenColor, contentColor = MaterialTheme.colorScheme.onSurface) { Box(Modifier.systemBarsPadding()) {
    var byHand by rememberSaveable { mutableStateOf(open) }
    if (byHand && (state.mode.reads || !state.idle && state.work !is Work.Taking)) byHand = false
    // The nearest way round
    var angle by remember { mutableFloatStateOf(0f) }
    val held by rememberUpdatedState(level)
    val quarter by remember { derivedStateOf { held().quarter } }
    LaunchedEffect(quarter) {
        val by = Math.floorMod(-quarter - angle.roundToInt(), 360)
        angle += if (by > 180) by - 360 else by
    }
    val turn by animateFloatAsState(angle)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        TopRow(state, settings, turn, byHand, locked, hands) { byHand = !byHand }
        val wide = state.mode == Mode.Video || settings.wide && !state.mode.reads
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), Alignment.Center) {
            Finder(state, settings, seen, level, turn, byHand, locked, hands, clicks, reading, Modifier.aspectRatio(if (wide) 9 / 16f else 3 / 4f, matchHeightConstraintsFirst = maxHeight < maxWidth * if (wide) 16 / 9f else 4 / 3f), preview)
        }
        Modes(state, locked, hands)
        BottomRow(state, last, turn, reading, hands)
    }
    SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 168.dp))
} }

/** One of the buttons on top: in the main colour when it changes something. */
@Composable
private fun Knob(icon: Int, text: String, on: Boolean, turn: Float, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(MaterialTheme.shapes.medium).clickable(enabled, onClick = onClick), Alignment.Center,
) {
    val colors = MaterialTheme.colorScheme
    Sym(icon, text, Modifier.rotate(turn), if (!enabled) colors.onSurface.copy(alpha = 0.38f) else if (on) colors.primary else colors.onSurfaceVariant)
}

@Composable
private fun TopRow(state: State, settings: Settings, turn: Float, byHand: Boolean, locked: Boolean, hands: Hands, onHand: () -> Unit) =
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val free = state.idle
        val can = state.can
        val series = state.mode == Mode.Night || state.mode == Mode.Photo && settings.hdr && can.series
        when (state.mode) {
            Mode.Photo -> {
                // The screen can light up a selfie, but it can't measure whether it should
                val choices = if (can.flash) Flash.entries else listOf(Flash.Off, Flash.On)
                val flash = if (series) Flash.Off else settings.flash.takeIf { it in choices } ?: Flash.Off
                val (icon, text) = when (flash) {
                    Flash.Off -> R.drawable.sym_flash_off to R.string.flash_off
                    Flash.Auto -> R.drawable.sym_flash_auto to R.string.flash_auto
                    Flash.On -> R.drawable.sym_flash_on to R.string.flash_on
                }
                Knob(icon, stringResource(text), flash != Flash.Off, turn, free && !series && (can.flash || state.front)) { hands.change { it.copy(flash = choices[(choices.indexOf(flash) + 1) % choices.size]) } }
                Knob(if (series) R.drawable.sym_hdr_on else R.drawable.sym_hdr_off, stringResource(if (series) R.string.hdr_on else R.string.hdr_off), series, turn, free && can.series) { hands.change { it.copy(hdr = !it.hdr) } }
            }
            Mode.Video -> {
                Knob(R.drawable.sym_flashlight_on, stringResource(if (state.torch) R.string.light_on else R.string.light_off), state.torch, turn, can.flash && state.trouble == null) { hands.torch(!state.torch) }
                Knob(if (settings.sound) R.drawable.sym_mic else R.drawable.sym_mic_off, stringResource(if (settings.sound) R.string.sound_on else R.string.sound_off), !settings.sound, turn, free) { hands.change { it.copy(sound = !it.sound) } }
            }
            Mode.Night -> {}
            Mode.Scan, Mode.Translate -> Knob(R.drawable.sym_flashlight_on, stringResource(if (state.torch) R.string.light_on else R.string.light_off), state.torch, turn, can.flash && state.trouble == null) { hands.torch(!state.torch) }
        }
        val (icon, text) = when (settings.timer) {
            3 -> R.drawable.sym_timer_3 to R.string.timer_3
            10 -> R.drawable.sym_timer_10 to R.string.timer_10
            else -> R.drawable.sym_timer to R.string.timer_off
        }
        if (!state.mode.reads) Knob(icon, stringResource(text), settings.timer > 0, turn, free) { hands.change { it.copy(timer = when (it.timer) { 0 -> 3; 3 -> 10; else -> 0 }) } }
        if (!state.mode.reads) Knob(R.drawable.sym_tune, stringResource(R.string.by_hand), byHand || state.manual.any, turn, free, onHand)
        if (!locked) Knob(R.drawable.sym_settings, stringResource(R.string.settings), false, turn, state.work == Work.Nothing, hands::settings)
    }

/** The preview, or what is in its way. */
@Composable
private fun Finder(
    state: State, settings: Settings, seen: () -> Seen, level: () -> Level, turn: Float, byHand: Boolean, locked: Boolean, hands: Hands, clicks: Flow<Unit>, reading: Reading, modifier: Modifier, preview: @Composable (Modifier) -> Unit,
) = Surface(
    modifier, MaterialTheme.shapes.large, if (state.trouble != null) MaterialTheme.colorScheme.surfaceBright else Color.Black,
) {
    // Always there and always the same one, as CameraX can only begin again where it can draw
    preview(Modifier.fillMaxSize())
    if (state.trouble != null) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceBright) { Trouble(state.trouble, hands) }
    else Over(state, settings, seen, level, turn, byHand, locked, hands, clicks, reading)
}

/** What lies over the preview while the camera runs, and the fingers on it. */
@Composable
private fun Over(state: State, settings: Settings, seen: () -> Seen, level: () -> Level, turn: Float, byHand: Boolean, locked: Boolean, hands: Hands, clicks: Flow<Unit>, reading: Reading) {
    var touch by remember { mutableStateOf<Touch?>(null) }
    // The mark goes by itself, unless it still means something
    LaunchedEffect(touch, state.bias, state.locked) {
        delay(4000)
        if (!state.locked) touch = null
    }
    LaunchedEffect(state.mode, state.front) { touch = null }
    val blink = remember { Animatable(0f) }
    LaunchedEffect(clicks) {
        clicks.collect {
            blink.snapTo(1f)
            blink.animateTo(0f, tween(200))
        }
    }
    val now by rememberUpdatedState(state)
    val about = stringResource(R.string.preview)
    Box(Modifier.fillMaxSize().semantics { contentDescription = about }.pointerInput(Unit) {
        detectTapGestures(
            onLongPress = {
                touch = Touch(it, (touch?.number ?: 0) + 1, true)
                hands.focus(it, true)
            },
            onTap = {
                touch = Touch(it, (touch?.number ?: 0) + 1, false)
                hands.focus(it, false)
            },
        )
    }.pointerInput(locked) { drags({ now }, { touch != null }, locked, hands) }) {
        if (state.mode == Mode.Scan) Sheet(reading.page)
        if (settings.grid) Grid(Modifier.fillMaxSize())
        if (settings.level && !state.mode.reads) Horizon(level, Modifier.align(Alignment.Center))
        touch?.let { Mark(it.at, state.bias, state.can.bias, state.locked) }
        if (blink.value > 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = blink.value * 0.8f)))
        Notes(state, settings, hands, reading, Modifier.align(Alignment.TopCenter).padding(12.dp))
        (state.work as? Work.Waiting)?.let { Text(it.left.toString(), Modifier.align(Alignment.Center).rotate(turn), Color.White, style = MaterialTheme.typography.displayLarge) }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedVisibility(byHand, enter = fadeIn(), exit = fadeOut()) { ByHand(state, seen, hands) }
            if (!byHand && !state.still) Lenses(state, turn, hands)
            if (state.mode == Mode.Translate) Tongues(reading, hands)
        }
    }
}

/** Two fingers zoom. One goes up and down to brighten and darken after a touch, or sideways to the next mode. */
private suspend fun PointerInputScope.drags(state: () -> State, touched: () -> Boolean, locked: Boolean, hands: Hands) = awaitEachGesture {
    val first = awaitFirstDown(requireUnconsumed = false)
    var zooming = false
    var moved = Offset.Zero
    var zoom = state().zoom
    val bias = state().bias
    var kind = 0
    while (true) {
        val event = awaitPointerEvent()
        val fingers = event.changes.filter { it.pressed }
        if (fingers.isEmpty()) break
        if (fingers.size > 1) {
            if (!zooming) zoom = state().zoom
            zooming = true
            val by = event.calculateZoom()
            if (by != 1f) {
                zoom *= by
                hands.zoom(zoom)
                zoom = state().side?.let { zoom.coerceIn(it.from, it.to) } ?: zoom
            }
            event.changes.forEach { it.consume() }
        } else if (!zooming) {
            val finger = fingers.first()
            if (finger.id != first.id) continue
            moved += finger.positionChange()
            if (kind == 0 && moved.getDistance() > viewConfiguration.touchSlop * 1.5f) kind = if (abs(moved.y) > abs(moved.x)) VERTICAL else SIDEWAYS
            if (kind != 0) finger.consume()
            if (kind == VERTICAL && touched() && state().manual.exposure == null) {
                val range = state().can.bias
                val steps = bias - (moved.y / (size.height * 0.5f) * (range.last - range.first)).roundToInt()
                if (steps.coerceIn(range) != state().bias) hands.bias(steps)
            }
        }
    }
    if (!zooming && kind == SIDEWAYS && abs(moved.x) > size.width / 5) {
        val next = state().mode.ordinal + if (moved.x < 0) 1 else -1
        modes(locked).getOrNull(next)?.takeIf { state().idle }?.let(hands::mode)
    }
}

private const val VERTICAL = 1
private const val SIDEWAYS = 2

@Composable
private fun Trouble(what: Trouble, hands: Hands) = Column(Modifier.fillMaxSize(), Arrangement.Center) {
    val (icon, text) = when (what) {
        Trouble.Permission -> R.drawable.sym_perm_camera_mic to R.string.needs_camera
        Trouble.NoCamera -> R.drawable.sym_photo_camera to R.string.no_camera
        Trouble.InUse -> R.drawable.sym_photo_camera to R.string.in_use
        Trouble.Disabled -> R.drawable.sym_photo_camera to R.string.disabled
        Trouble.Failed -> R.drawable.sym_error to R.string.failed
    }
    Empty(icon, stringResource(text)) {
        if (what != Trouble.NoCamera) Act(stringResource(if (what == Trouble.Permission) R.string.allow else R.string.try_again), null, main = true, onClick = hands::allow)
    }
}

/** Thirds. */
@Composable
private fun Grid(modifier: Modifier) = Canvas(modifier) {
    for (i in 1..2) {
        val x = size.width * i / 3
        val y = size.height * i / 3
        drawLine(LINE, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        drawLine(LINE, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
    }
}

/** A line that stays level while the phone tilts, in the main colour when they meet. */
@Composable
private fun Horizon(now: () -> Level, modifier: Modifier) {
    val level = now()
    val tilt = level.tilt ?: return
    val good = OnView
    Canvas(modifier.size(160.dp).rotate(-level.quarter.toFloat())) {
        val y = size.height / 2
        val gap = size.width * 0.14f
        for (from in listOf(0f, size.width - gap)) drawLine(LINE, Offset(from, y), Offset(from + gap, y), 2.dp.toPx())
        val turned = Math.toRadians(-tilt.toDouble())
        val half = size.width * 0.32f
        val by = Offset((Math.cos(turned) * half).toFloat(), (Math.sin(turned) * half).toFloat())
        drawLine(if (level.straight) good else Color.White, center - by, center + by, 2.dp.toPx())
    }
}

private val LINE = Color.White.copy(alpha = 0.45f)

/** Where it focuses, and how much brighter or darker than usual. */
@Composable
private fun Mark(at: Offset, bias: Int, range: IntRange, locked: Boolean) {
    val shape = MaterialTheme.shapes.large
    Box(Modifier.offset { IntOffset(at.x.roundToInt() - 36.dp.roundToPx(), at.y.roundToInt() - 36.dp.roundToPx()) }) {
        val color = if (locked) OnView else Color.White
        Surface(Modifier.size(72.dp), shape, Color.Transparent, border = BorderStroke(2.dp, color)) {
            if (locked) Box(contentAlignment = Alignment.Center) { Sym(R.drawable.sym_lock, stringResource(R.string.locked), tint = color) }
        }
        val reach = range.last - range.first
        if (!locked && reach > 0) Sym(R.drawable.sym_brightness_6, null, Modifier.align(Alignment.CenterEnd).offset(x = 32.dp, y = (-72).dp * (bias.toFloat() / reach)), Color.White)
    }
}

/** What is worth knowing now, over the top of the preview. A touch takes back what can be taken back. */
@Composable
private fun Notes(state: State, settings: Settings, hands: Hands, reading: Reading, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    when (val work = state.work) {
        is Work.Recording -> Pill(clock(work.seconds * 1000), if (work.paused) R.drawable.sym_pause else R.drawable.sym_videocam, if (work.paused) null else MaterialTheme.colorScheme.error)
        is Work.Taking -> if (work.part != null) Pill(stringResource(R.string.hold_still), null)
        else -> {}
    }
    if ((state.work as? Work.Recording)?.silent == true && settings.sound) Pill(stringResource(R.string.silent), R.drawable.sym_mic_off)
    if (state.merging > 0) Pill(stringResource(R.string.merging), null)
    if (state.mode == Mode.Scan && reading.busy) Pill(stringResource(R.string.straightening), null)
    if (state.mode == Mode.Translate && !state.still) when (reading.ready) {
        Ready.Soon -> Pill(stringResource(R.string.getting_ready), null)
        Ready.Broken -> Pill(stringResource(R.string.not_ready), R.drawable.sym_error, MaterialTheme.colorScheme.errorContainer)
        else -> {}
    }
    if (state.locked) Pill(stringResource(R.string.locked), R.drawable.sym_lock, onClick = hands::unlock)
    if (state.bias != 0) Pill(bias(state.bias * state.can.step), R.drawable.sym_exposure) { hands.bias(0) }
    if (state.manual.any) Pill(said(state.manual), R.drawable.sym_tune) { hands.manual(Manual()) }
    if (state.dropped.isNotEmpty() && !state.recording) {
        val names = state.dropped.map {
            stringResource(when (it) {
                Dropped.Raw -> R.string.raw_short
                Dropped.Full -> R.string.full_short
                Dropped.Fast -> R.string.fast_short
                Dropped.Steady -> R.string.steady_short
            })
        }
        Pill(stringResource(R.string.dropped, names.joinToString()), R.drawable.sym_info)
    }
}

@Composable
fun Pill(text: String, icon: Int?, color: Color? = null, onClick: (() -> Unit)? = null) = Surface(shape = MaterialTheme.shapes.medium, color = (color ?: MaterialTheme.colorScheme.surface).copy(alpha = if (color == null) 0.8f else 1f)) {
    Row(Modifier.clickable(onClick != null) { onClick?.invoke() }.padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (icon != null) Sym(icon, null, Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        if (onClick != null) Sym(R.drawable.sym_close, stringResource(R.string.reset), Modifier.size(18.dp))
    }
}

/** The lenses, and the zoom between them. */
@Composable
private fun Lenses(state: State, turn: Float, hands: Hands) {
    val side = state.side ?: return
    val now = side.stop(state.zoom)
    if (side.stops.size == 1 && state.zoom == side.stops[0]) return
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)) {
        Row(Modifier.padding(4.dp), Arrangement.spacedBy(2.dp)) {
            side.stops.forEachIndexed { i, stop ->
                val on = i == now
                val text = factor(if (on) state.zoom else stop) + if (on) "×" else ""
                val about = stringResource(R.string.zoom, factor(stop))
                Surface(
                    { hands.zoom(stop) }, Modifier.size(48.dp, 40.dp).semantics { contentDescription = about }, shape = MaterialTheme.shapes.medium,
                    color = if (on) MaterialTheme.colorScheme.primary else Color.Transparent, contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                ) { Box(contentAlignment = Alignment.Center) { Text(text, Modifier.rotate(turn), style = MaterialTheme.typography.labelLarge, maxLines = 1) } }
            }
        }
    }
}

/** The edge of the page that is seen. */
@Composable
private fun Sheet(page: () -> Quad?) {
    val color = OnView
    Canvas(Modifier.fillMaxSize()) { page()?.let { outline(it, color) } }
}

/** From which language into which. */
@Composable
private fun Tongues(reading: Reading, hands: Hands) = Surface(Modifier.padding(top = 8.dp), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        val colors = MaterialTheme.colorScheme
        @Composable
        fun Tongue(name: String?, about: Int, which: Choosing, modifier: Modifier) = Box(modifier.fillMaxHeight().clickable(onClickLabel = stringResource(about)) { hands.languages(which) }.padding(horizontal = 8.dp), Alignment.Center) {
            Text(name ?: stringResource(R.string.choose_language), color = if (name == null) colors.primary else colors.onSurface, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        Tongue(reading.from, R.string.read_from, Choosing.From, Modifier.weight(1f))
        SymButton(if (reading.swaps) R.drawable.sym_swap_horiz else R.drawable.sym_arrow_forward, stringResource(R.string.swap), reading.swaps, hands::swap)
        Tongue(reading.to, R.string.translate_to, Choosing.To, Modifier.weight(1f))
    }
}

/** Over the lock screen there is nothing that shows what was there before. */
private fun modes(locked: Boolean) = Mode.entries.filter { !locked || !it.reads }

@Composable
private fun Modes(state: State, locked: Boolean, hands: Hands) = Box(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 12.dp), Alignment.Center) {
    if (state.recording) return@Box
    val names = listOf(R.string.night, R.string.photo, R.string.video, R.string.scan, R.string.translate).map { stringResource(it) }
    Choices(modes(locked).map { names[it.ordinal] }, state.mode.ordinal) { hands.mode(Mode.entries[it]) }
}

/** The last photo, the shutter, and the other side. */
@Composable
private fun BottomRow(state: State, last: Bitmap?, turn: Float, reading: Reading, hands: Hands) = Row(Modifier.fillMaxWidth().height(100.dp).padding(horizontal = 32.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    val recording = state.work as? Work.Recording
    val colors = MaterialTheme.colorScheme
    val side = Modifier.size(56.dp).clip(MaterialTheme.shapes.medium)
    if (state.mode == Mode.Scan) Box(contentAlignment = Alignment.TopEnd) {
        Box(side.background(colors.surfaceBright).clickable(reading.pages > 0) { hands.pages(false) }, Alignment.Center) {
            if (reading.pile != null) Image(reading.pile.asImageBitmap(), stringResource(R.string.pages), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Sym(R.drawable.sym_description, stringResource(R.string.pages), Modifier.rotate(turn), colors.onSurfaceVariant.copy(alpha = if (reading.pages > 0) 1f else 0.5f))
            if (reading.busy) Busy(32.dp)
        }
        if (reading.pages > 0) Badge(Modifier.offset(x = 6.dp, y = (-6).dp), containerColor = colors.primary, contentColor = colors.onPrimary) { Text(reading.pages.toString()) }
    } else if (state.mode == Mode.Translate) Corner(R.drawable.sym_notes, stringResource(R.string.texts), reading.ready == Ready.Yes, turn, hands::texts)
    else Box(side.background(colors.surfaceBright).clickable(last != null && recording == null, onClick = hands::last), Alignment.Center) {
        if (last != null) Image(last.asImageBitmap(), stringResource(R.string.last), Modifier.fillMaxSize().rotate(turn), contentScale = ContentScale.Crop)
        else Sym(R.drawable.sym_photo_library, null, Modifier.rotate(turn), colors.onSurfaceVariant.copy(alpha = 0.5f))
        if (state.merging > 0) Busy(32.dp)
    }
    Shutter(state, hands::shutter)
    if (recording != null) Box(side.background(colors.surfaceBright).clickable(onClick = hands::pause), Alignment.Center) {
        Sym(if (recording.paused) R.drawable.sym_play_arrow_fill1 else R.drawable.sym_pause, stringResource(if (recording.paused) R.string.resume else R.string.pause), Modifier.rotate(turn), colors.onSurfaceVariant)
    } else if (state.mode == Mode.Scan) Corner(R.drawable.sym_check, stringResource(R.string.save_scan), reading.pages > 0 && !reading.busy, turn) { hands.pages(true) }
    else if (state.mode == Mode.Translate) Corner(R.drawable.sym_save, stringResource(R.string.save_picture), state.still, turn, hands::keep)
    else if (state.flips) Box(side.background(colors.surfaceBright).clickable(state.idle, onClick = hands::flip), Alignment.Center) {
        Sym(R.drawable.sym_cameraswitch, stringResource(if (state.front) R.string.to_back else R.string.to_front), Modifier.rotate(turn), colors.onSurfaceVariant)
    } else Box(side)
}

@Composable
private fun Corner(icon: Int, text: String, enabled: Boolean, turn: Float, onClick: () -> Unit) = Box(
    Modifier.size(56.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceBright).clickable(enabled, onClick = onClick), Alignment.Center,
) { Sym(icon, text, Modifier.rotate(turn), MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.38f)) }

/** Round at every roundness of Escale, as the shutter of a camera is. */
@Composable
private fun Shutter(state: State, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val work = state.work
    val stops = work is Work.Recording || work is Work.Waiting
    val about = stringResource(when {
        work is Work.Recording -> R.string.stop
        work is Work.Waiting -> R.string.cancel
        state.mode == Mode.Video -> R.string.record
        state.mode == Mode.Scan -> R.string.take_page
        state.mode == Mode.Translate -> if (state.still) R.string.go_on else R.string.hold_picture
        else -> R.string.take
    })
    val enabled = state.idle || stops
    Box(contentAlignment = Alignment.Center) {
        val ring = if (state.mode == Mode.Video) colors.error else colors.primary
        Surface(onClick, Modifier.size(80.dp).semantics { contentDescription = about }, enabled, CircleShape, Color.Transparent, border = BorderStroke(4.dp, if (enabled) ring else colors.outlineVariant)) {
            Box(contentAlignment = Alignment.Center) {
                val size by animateFloatAsState(if (stops) 32f else 60f)
                Box(Modifier.size(size.dp).clip(if (stops) RoundedCornerShape(8.dp) else CircleShape).background(if (enabled) ring else colors.outlineVariant), Alignment.Center) {
                    val sign = when (state.mode) {
                        Mode.Night -> R.drawable.sym_bedtime
                        Mode.Scan -> R.drawable.sym_document_scanner
                        Mode.Translate -> if (state.still) R.drawable.sym_play_arrow_fill1 else R.drawable.sym_pause
                        else -> null
                    }
                    if (sign != null && !stops) Sym(sign, null, tint = if (enabled) colors.onPrimary else colors.onSurfaceVariant)
                }
            }
        }
        (work as? Work.Taking)?.part?.let { part -> CircularProgressIndicator({ part }, Modifier.size(44.dp)) }
    }
}
