package local.camera.translate

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import local.camera.android.Journal
import local.camera.core.Language

/** Whether the picture can be translated now. */
enum class Ready { No, Soon, Yes, Broken }

/** Keeps the library open for two languages, as long as they are wanted and the app is on the screen. */
class Opener(private val context: Context) {
    var live by mutableStateOf<Live?>(null)
        private set
    var ready by mutableStateOf(Ready.No)
        private set

    @Composable
    fun Keep(from: Language?, to: Language?) {
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(from, to, owner) {
            if (from == null || to == null) return@LaunchedEffect
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var new: Live? = null
                try {
                    ready = Ready.Soon
                    // Not left halfway, or nobody would close it
                    withContext(NonCancellable + Dispatchers.Default) {
                        val start = System.nanoTime()
                        try {
                            new = Packs.of(context).files(from, to)?.let { Live(context, from, to, it) }?.takeIf { it.with(false) { true } }
                            Journal.add(context, "translate ${from.code} to ${to.code} ${if (new == null) "not opened" else "opened in ${(System.nanoTime() - start) / 1_000_000} ms"}")
                        } catch (e: Throwable) {
                            Journal.add(context, "translate ${from.code} to ${to.code} failed", e)
                        }
                    }
                    live = new
                    ready = if (new == null) Ready.Broken else Ready.Yes
                    awaitCancellation()
                } finally {
                    live = null
                    ready = Ready.No
                    withContext(NonCancellable + Dispatchers.Default) {
                        new?.let {
                            it.told()?.let { told -> Journal.add(context, "translate ${from.code} to ${to.code}, last look $told") }
                            it.close()
                        }
                    }
                }
            }
        }
    }
}

/**
 * The preview with the translations. The app stays upright, but text has to be upright for the reader and for the eye: so this turns with
 * the phone, [quarter] degrees clockwise.
 */
@Composable
fun Translated(request: SurfaceRequest?, live: Live?, still: Boolean, turned: Int, quarter: Int, modifier: Modifier, onLook: (Look) -> Unit, onView: (TranslateView?) -> Unit) {
    // What stands still stays as it is
    var held by remember { mutableStateOf(quarter) }
    if (!still) held = quarter
    DisposableEffect(Unit) { onDispose { onView(null) } }
    AndroidView({ context -> TranslateView(context, onLook).also(onView) }, modifier.rotated(held)) { view ->
        view.live = live
        view.still = still
        view.turned = Math.floorMod(turned + held, 360)
        if (request != null) view.show(request)
    }
}

/** Turned to stand upright on a phone that is held [quarter] degrees clockwise, and with its sides swapped where that is needed. */
private fun Modifier.rotated(quarter: Int) = layout { child, space ->
    val aside = quarter % 180 != 0
    val placed = child.measure(if (aside) Constraints.fixed(space.maxHeight, space.maxWidth) else Constraints.fixed(space.maxWidth, space.maxHeight))
    layout(space.maxWidth, space.maxHeight) {
        placed.placeWithLayer((space.maxWidth - placed.width) / 2, (space.maxHeight - placed.height) / 2) { rotationZ = -quarter.toFloat() }
    }
}
