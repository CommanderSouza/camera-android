package local.camera.translate

import android.icu.text.LocaleDisplayNames
import android.icu.util.ULocale
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import local.camera.android.Act
import local.camera.android.Busy
import local.camera.android.Empty
import local.camera.android.Line
import local.camera.android.Page
import local.camera.android.R
import local.camera.android.ScreenColor
import local.camera.android.Section
import local.camera.android.Sym
import local.camera.android.SymButton
import local.camera.android.barColors
import local.camera.android.groupShape
import local.camera.android.joined
import local.camera.core.Download
import local.camera.core.Language
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Its name in the language of the app, with a capital as at the start of a line. */
fun Language.name(locale: Locale): String =
    LocaleDisplayNames.getInstance(ULocale.forLocale(locale), LocaleDisplayNames.DialectHandling.DIALECT_NAMES).localeDisplayName(ULocale.forLanguageTag(tag)).replaceFirstChar { it.titlecase(locale) }

/** What the list of languages is opened for. */
enum class Choosing { From, To, Nothing }

/** A row of [LanguagesScreen]. [size]: what is left to download, or the room that it takes. */
data class Offer(val language: Language, val pack: Pack, val size: Long)

interface PackHands {
    fun pick(language: Language)
    fun download(language: Language)
    fun stop(language: Language)
    fun remove(language: Language)
}

/** All languages: those that are here to choose from or to take away, then the others to download. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagesScreen(offers: List<Offer>, choosing: Choosing, chosen: String?, hands: PackHands, onBack: () -> Unit) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    var search by rememberSaveable { mutableStateOf("") }
    val wanted = remember(offers, search, choosing) {
        val order = Collator.getInstance(locale)
        val part = plain(search)
        offers.filter { choosing != Choosing.From || it.language.from }.filter { choosing != Choosing.To || it.language.to }
            .filter { part.isEmpty() || part in plain(it.language.name(locale)) || part in plain(it.language.name(Locale.forLanguageTag(it.language.tag))) }
            .sortedWith { a, b -> order.compare(a.language.name(locale), b.language.name(locale)) }
    }
    val (here, away) = wanted.partition { it.pack == Pack.Here }
    Scaffold(
        containerColor = ScreenColor,
        topBar = {
            CenterAlignedTopAppBar(
                { Text(stringResource(when (choosing) { Choosing.From -> R.string.read_from; Choosing.To -> R.string.translate_to; Choosing.Nothing -> R.string.languages }), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = barColors(), navigationIcon = { SymButton(R.drawable.sym_arrow_back, stringResource(R.string.back), onClick = onBack) },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item {
                OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth().padding(vertical = 6.dp), placeholder = { Text(stringResource(R.string.search)) }, leadingIcon = { Sym(R.drawable.sym_search) }, singleLine = true,
                    shape = MaterialTheme.shapes.large,
                )
            }
            for ((title, rows) in listOf(R.string.packs_here to here, R.string.packs_away to away)) if (rows.isNotEmpty()) {
                item(title) { Text(stringResource(title), Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary) }
                itemsIndexed(rows, { _, offer -> offer.language.code }) { i, offer ->
                    Surface(Modifier.fillMaxWidth(), shape = groupShape(i, rows.size), color = MaterialTheme.colorScheme.surfaceBright) { Offered(offer, choosing, offer.language.code == chosen, locale, hands) }
                }
            }
            if (search.isEmpty()) item("about") { Text(stringResource(R.string.packs_about), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase().trim()

@Composable
private fun Offered(offer: Offer, choosing: Choosing, chosen: Boolean, locale: Locale, hands: PackHands) {
    val (language, pack, size) = offer
    val context = LocalContext.current
    val own = language.code == Language.ENGLISH
    val bytes = Formatter.formatShortFileSize(context, size)
    val limits = if (!language.from) stringResource(R.string.only_to) else if (!language.to) stringResource(R.string.only_from) else null
    val detail = when (pack) {
        Pack.Here -> joined(if (own) stringResource(R.string.with_app) else bytes, limits)
        Pack.Away -> joined(bytes, limits)
        is Pack.Coming -> if (pack.part == 0f) stringResource(R.string.waiting) else stringResource(R.string.coming, (pack.part * 100).toInt(), bytes)
        is Pack.Failed -> stringResource(when (pack.why) { Download.Why.Network -> R.string.failed_network; Download.Why.Room -> R.string.failed_room; Download.Why.Wrong -> R.string.failed_wrong })
    }
    val touch: (() -> Unit)? = when {
        pack == Pack.Here && choosing != Choosing.Nothing -> { { hands.pick(language) } }
        pack == Pack.Away || pack is Pack.Failed -> { { hands.download(language) } }
        else -> null
    }
    Line(language.name(locale), detail, wrong = pack is Pack.Failed, onClick = touch, icon = if (chosen && choosing != Choosing.Nothing) R.drawable.sym_check else null) {
        when (pack) {
            Pack.Here -> if (!own) SymButton(R.drawable.sym_delete, stringResource(R.string.remove_pack, language.name(locale))) { hands.remove(language) }
            is Pack.Coming -> {
                if (pack.part == 0f) Busy(24.dp) else CircularProgressIndicator({ pack.part }, Modifier.size(24.dp), strokeWidth = 3.dp)
                SymButton(R.drawable.sym_close, stringResource(R.string.stop_download)) { hands.stop(language) }
            }
            else -> SymButton(R.drawable.sym_download, stringResource(R.string.download_pack, language.name(locale))) { hands.download(language) }
        }
    }
}

/** What stands in the picture now, to read and to copy. */
@Composable
fun TextsScreen(texts: List<Said>, onCopy: (String) -> Unit, onBack: () -> Unit) = Page(stringResource(R.string.texts), onBack) {
    if (texts.isEmpty()) return@Page Empty(R.drawable.sym_translate, stringResource(R.string.no_texts))
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
        Act(stringResource(R.string.copy_translation), R.drawable.sym_content_copy, Modifier.weight(1f), main = true) { onCopy(texts.joinToString("\n") { it.meaning }) }
        Act(stringResource(R.string.copy_original), R.drawable.sym_content_copy, Modifier.weight(1f)) { onCopy(texts.joinToString("\n") { it.text }) }
    }
    Section {
        for (one in texts) row { SelectionContainer { Line(one.meaning, one.text.takeIf { it != one.meaning }) } }
    }
}
