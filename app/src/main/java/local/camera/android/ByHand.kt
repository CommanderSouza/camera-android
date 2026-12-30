package local.camera.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import local.camera.core.Exposure
import local.camera.core.Exposures
import local.camera.core.Limits
import local.escale.theme.EscaleTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class What { Iso, Time, Focus, White }

/** Sets what the camera would choose by itself: each has its value under its name, and one at a time a slider. */
@Composable
fun ByHand(state: State, now: () -> Seen, hands: Hands) {
    val seen = now()
    val can = state.can
    val manual = state.manual
    val all = What.entries.filter {
        when (it) {
            What.Iso, What.Time -> can.limits != null
            What.Focus -> can.near > 0
            What.White -> can.whites.size > 1
        }
    }
    var chosen by rememberSaveable { mutableStateOf(What.Iso) }
    val what = chosen.takeIf { it in all } ?: all.firstOrNull()
    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
        if (what == null) {
            Text(stringResource(R.string.nothing_by_hand), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            return@Surface
        }
        Column(Modifier.padding(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val exposure = manual.exposure ?: seen.exposure
                for (each in all) {
                    val (name, value, set) = when (each) {
                        What.Iso -> Triple(R.string.iso, exposure?.iso?.toString(), manual.exposure != null)
                        What.Time -> Triple(R.string.time, exposure?.let { Exposures.time(it.time) }, manual.exposure != null)
                        What.Focus -> Triple(R.string.focus, (manual.focus ?: seen.focus)?.let { distance(it) }, manual.focus != null)
                        What.White -> Triple(R.string.white, stringResource(manual.white.text), manual.white != White.Auto)
                    }
                    val on = each == what
                    val colors = MaterialTheme.colorScheme
                    Surface({ chosen = each }, Modifier.weight(1f).height(52.dp), shape = MaterialTheme.shapes.small, color = if (on) colors.secondaryContainer else colors.surface.copy(alpha = 0f), contentColor = if (on) colors.onSecondaryContainer else colors.onSurface) {
                        Column(Modifier.padding(horizontal = 4.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                            Text(stringResource(name), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(value ?: "–", style = MaterialTheme.typography.labelLarge, color = if (set) colors.primary else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                val slider = Modifier.weight(1f).padding(start = 8.dp)
                when (what) {
                    What.Iso, What.Time -> {
                        // Not null, as it is among the choices
                        val limits = can.limits ?: return@Row
                        val from = manual.exposure ?: limits.fit(seen.exposure ?: Exposure(limits.isoFrom, limits.timeFrom))
                        if (what == What.Iso) {
                            val steps = remember(limits) { Exposures.isos(limits) }
                            Steps(stringResource(R.string.iso), steps, steps.nearest(from.iso.toDouble()) { it.toDouble() }, slider) { hands.manual(manual.copy(exposure = pick(manual, from, limits, iso = it))) }
                        } else {
                            val steps = remember(limits) { Exposures.times(limits) }
                            Steps(stringResource(R.string.time), steps, steps.nearest(from.time.toDouble()) { it.toDouble() }, slider) { hands.manual(manual.copy(exposure = pick(manual, from, limits, time = it))) }
                        }
                        TextButton({ hands.manual(manual.copy(exposure = null)) }, enabled = manual.exposure != null, shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.auto)) }
                    }
                    What.Focus -> {
                        val about = stringResource(R.string.focus)
                        // From far to near; close up, a little makes a great difference
                        var at by remember(manual.focus == null) { mutableFloatStateOf((manual.focus ?: seen.focus ?: 0f) / can.near) }
                        Slide(at.coerceIn(0f, 1f), about, slider) {
                            at = it
                            hands.manual(manual.copy(focus = it * can.near))
                        }
                        TextButton({ hands.manual(manual.copy(focus = null)) }, enabled = manual.focus != null, shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.auto)) }
                    }
                    What.White -> Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                        for (white in can.whites) {
                            val on = white == manual.white
                            Surface({ hands.manual(manual.copy(white = white)) }, shape = MaterialTheme.shapes.small, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0f)) {
                                Sym(white.icon, stringResource(white.text), Modifier.padding(8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The first change by hand keeps the picture as bright as it was; from then on each value is changed alone. */
private fun pick(manual: Manual, from: Exposure, limits: Limits, iso: Int = from.iso, time: Long = from.time): Exposure {
    val new = Exposure(iso, time)
    if (manual.exposure != null) return new
    return limits.fit(if (iso != from.iso) Exposure(iso, (from.light / iso).toLong()) else Exposure((from.light / time).roundToInt(), time))
}

private fun <T> List<T>.nearest(to: Double, value: (T) -> Double): Int = indices.minByOrNull { abs(Math.log(value(this[it]) / to)) } ?: 0

/** A slider that stops at each of [all]. */
@Composable
private fun <T> Steps(name: String, all: List<T>, now: Int, modifier: Modifier, onPick: (T) -> Unit) {
    if (all.size < 2) return
    Slide(now.toFloat(), name, modifier, all.lastIndex.toFloat(), all.size - 2) { if (it.roundToInt() != now) onPick(all[it.roundToInt()]) }
}

/** Material's slider, whose ends follow Escale's roundness. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Slide(value: Float, name: String, modifier: Modifier, most: Float = 1f, steps: Int = 0, onChange: (Float) -> Unit) = Slider(
    remember(most, steps) { SliderState(value, steps, 0f..most) }.also { it.value = value }, onChange, modifier.semantics { contentDescription = name },
    track = { SliderDefaults.Track(it, trackCornerSize = EscaleTheme.scaled(8.dp).coerceAtMost(8.dp)) },
)

val White.text: Int get() = when (this) {
    White.Auto -> R.string.auto
    White.Bulb -> R.string.white_bulb
    White.Tube -> R.string.white_tube
    White.Sun -> R.string.white_sun
    White.Cloud -> R.string.white_cloud
    White.Shade -> R.string.white_shade
}

private val White.icon: Int get() = when (this) {
    White.Auto -> R.drawable.sym_wb_auto
    White.Bulb -> R.drawable.sym_wb_incandescent
    White.Tube -> R.drawable.sym_fluorescent
    White.Sun -> R.drawable.sym_wb_sunny
    White.Cloud -> R.drawable.sym_cloud
    White.Shade -> R.drawable.sym_wb_shade
}

/** What is set by hand, in one line. */
@Composable
fun said(manual: Manual): String = joined(
    manual.exposure?.let { "ISO ${it.iso} · ${Exposures.time(it.time)}" }, manual.focus?.let { distance(it) }, if (manual.white == White.Auto) null else stringResource(manual.white.text),
)

/** A distance from dioptres, which lenses are set in. */
private fun distance(dioptres: Float): String = when {
    dioptres < 0.1f -> "∞"
    dioptres <= 1f -> String.format(Locale.getDefault(), "%.1f m", 1 / dioptres)
    else -> "${(100 / dioptres).roundToInt()} cm"
}

/** "+0.7" */
fun bias(stops: Float): String = String.format(Locale.getDefault(), "%+.1f", stops)

/** ".6" would be read wrong: "0.6", "1", "1.4". */
fun factor(zoom: Float): String = String.format(Locale.getDefault(), if (abs(zoom - zoom.roundToInt()) < 0.05f) "%.0f" else "%.1f", zoom)
