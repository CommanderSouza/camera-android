package local.camera.android

import android.Manifest.permission
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** One of a few, in a row of the settings. */
@Composable
private fun Pick(title: String, icon: Int, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) = Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
    Row(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(20.dp)) {
        Sym(icon, tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
    Choices(labels, selected, onSelect = onSelect, color = MaterialTheme.colorScheme.surfaceContainer)
}

@Composable
fun SettingsScreen(settings: Settings, can: Can, change: ((Settings) -> Settings) -> Unit, onLanguages: () -> Unit, onReport: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val askPlace = rememberLauncherForActivityResult(RequestMultiplePermissions()) { if (true in it.values) change { s -> s.copy(place = true) } }
    val askSound = rememberLauncherForActivityResult(RequestMultiplePermissions()) { if (true in it.values) change { s -> s.copy(sound = true) } }
    Page(stringResource(R.string.settings), onBack) {
        Section(stringResource(R.string.photos)) {
            row { Pick(stringResource(R.string.shape), R.drawable.sym_aspect_ratio, listOf("4:3", "16:9"), if (settings.wide) 1 else 0) { change { s -> s.copy(wide = it == 1) } } }
            if (can.full) row { SwitchLine(stringResource(R.string.full), stringResource(R.string.full_text), settings.full, R.drawable.sym_photo_size_select_large) { on -> change { it.copy(full = on) } } }
            if (can.raw) row { SwitchLine(stringResource(R.string.raw), stringResource(R.string.raw_text), settings.raw, R.drawable.sym_raw_on) { on -> change { it.copy(raw = on) } } }
            row { SwitchLine(stringResource(R.string.mirror), stringResource(R.string.mirror_text), settings.mirror, R.drawable.sym_flip) { on -> change { it.copy(mirror = on) } } }
            row {
                SwitchLine(stringResource(R.string.place), stringResource(R.string.place_text), settings.place && Where.allowed(context), R.drawable.sym_location_on) { on ->
                    if (on && !Where.allowed(context)) askPlace.launch(arrayOf(permission.ACCESS_COARSE_LOCATION, permission.ACCESS_FINE_LOCATION)) else change { it.copy(place = on) }
                }
            }
        }
        Section(stringResource(R.string.videos)) {
            val sizes = can.sizes.ifEmpty { VideoSize.entries }
            row { Pick(stringResource(R.string.quality), R.drawable.sym_high_quality, sizes.map { if (it == VideoSize.Uhd) "4K" else "${it.height}p" }, sizes.indexOf(sizes.pick(settings.size))) { change { s -> s.copy(size = sizes[it]) } } }
            if (can.fast || settings.fast) row { SwitchLine(stringResource(R.string.fast), stringResource(R.string.fast_text), settings.fast, R.drawable.sym_60fps_select) { on -> change { it.copy(fast = on) } } }
            if (can.steady) row { SwitchLine(stringResource(R.string.steady), stringResource(R.string.steady_text), settings.steady, R.drawable.sym_video_stable) { on -> change { it.copy(steady = on) } } }
            row {
                val may = context.has(permission.RECORD_AUDIO)
                SwitchLine(stringResource(R.string.sound), null, settings.sound && may, R.drawable.sym_mic) { on -> if (on && !may) askSound.launch(arrayOf(permission.RECORD_AUDIO)) else change { it.copy(sound = on) } }
            }
        }
        Section(stringResource(R.string.translate)) {
            row { Line(stringResource(R.string.languages), stringResource(R.string.languages_text), R.drawable.sym_translate, onClick = onLanguages) }
        }
        Section(stringResource(R.string.on_screen)) {
            row { SwitchLine(stringResource(R.string.grid), stringResource(R.string.grid_text), settings.grid, R.drawable.sym_grid_3x3) { on -> change { it.copy(grid = on) } } }
            row { SwitchLine(stringResource(R.string.level), stringResource(R.string.level_text), settings.level, R.drawable.sym_straighten) { on -> change { it.copy(level = on) } } }
        }
        Section(stringResource(R.string.buttons)) {
            row { Pick(stringResource(R.string.keys), R.drawable.sym_touch_app, listOf(stringResource(R.string.keys_shutter), stringResource(R.string.keys_zoom), stringResource(R.string.keys_volume)), settings.keys.ordinal) { change { s -> s.copy(keys = Keys.entries[it]) } } }
            row { SwitchLine(stringResource(R.string.click), null, settings.click, R.drawable.sym_volume_up) { on -> change { it.copy(click = on) } } }
        }
        Section(stringResource(R.string.phone)) {
            row { Line(stringResource(R.string.report), stringResource(R.string.report_text), R.drawable.sym_info, onClick = onReport) }
        }
        val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        Text(stringResource(R.string.about, version.orEmpty()), Modifier.padding(24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What this phone tells apps about its cameras, to read or to send to whoever works on the app. */
@Composable
fun ReportScreen(text: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    Page(stringResource(R.string.report), onBack) {
        if (text == null) return@Page
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Act(stringResource(R.string.share), R.drawable.sym_share, Modifier.weight(1f), main = true) {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Cameras").putExtra(Intent.EXTRA_TEXT, text), null))
            }
        }
        Section {
            row { SelectionContainer(Modifier.horizontalScroll(rememberScrollState())) { Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) } }
        }
    }
}
