package local.camera.scan

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import local.camera.android.Act
import local.camera.android.Choices
import local.camera.android.Busy
import local.camera.android.Empty
import local.camera.android.R
import local.camera.android.ScreenColor
import local.camera.android.SymButton
import local.camera.android.barColors
import local.camera.core.Page
import local.camera.core.Paint
import org.fairscan.imageprocessing.Point
import org.fairscan.imageprocessing.Quad
import org.fairscan.imageprocessing.createQuad
import kotlin.math.roundToInt

/** What can be done with the pages. */
interface PageHands {
    fun edit(page: Page, how: (Page) -> Page)
    fun move(page: Page, by: Int)
    fun remove(page: Page)
    fun save(kind: Kind, name: String, share: Boolean)

    /** The picture of a finished page, and the photo it was made of. */
    suspend fun picture(page: Page): Bitmap?
    suspend fun photo(page: Page): Bitmap?
}

/** The scanned pages, one to look at and the others beside it, and what to do with them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(pages: List<Page>, busy: Boolean, kind: Kind, name: String, hands: PageHands, snack: SnackbarHostState, saving: Boolean = false, onCorners: (Page) -> Unit, onBack: () -> Unit) {
    var asks by rememberSaveable { mutableStateOf(saving) }
    val pager = rememberPagerState { pages.size }
    var known by remember { mutableIntStateOf(pages.size) }
    LaunchedEffect(pages.size) {
        // The newest is what one wants to see
        if (pages.size > known) pager.scrollToPage(pages.size - 1)
        known = pages.size
    }
    val page = pages.getOrNull(pager.currentPage)
    Scaffold(
        containerColor = ScreenColor,
        topBar = {
            CenterAlignedTopAppBar(
                { Text(if (page == null) stringResource(R.string.scan) else stringResource(R.string.page_of, pager.currentPage + 1, pages.size), maxLines = 1) }, colors = barColors(),
                navigationIcon = { SymButton(R.drawable.sym_arrow_back, stringResource(R.string.back), onClick = onBack) },
                actions = { if (page != null) SymButton(R.drawable.sym_delete, stringResource(R.string.remove_page)) { hands.remove(page) } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (page != null) Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                    SymButton(R.drawable.sym_arrow_back, stringResource(R.string.page_earlier), pager.currentPage > 0) { hands.move(page, -1) }
                    SymButton(R.drawable.sym_crop, stringResource(R.string.corners), !busy) { onCorners(page) }
                    SymButton(R.drawable.sym_rotate_right, stringResource(R.string.turn), !busy) { hands.edit(page) { it.copy(turned = (it.turned + 90) % 360) } }
                    SymButton(R.drawable.sym_arrow_forward, stringResource(R.string.page_later), pager.currentPage < pages.lastIndex) { hands.move(page, 1) }
                }
                Choices(listOf(R.string.paint_photo, R.string.paint_color, R.string.paint_gray, R.string.paint_dots).map { stringResource(it) }, page.paint.ordinal) { hands.edit(page) { old -> old.copy(paint = Paint.entries[it]) } }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    Act(stringResource(R.string.next_page), R.drawable.sym_add, Modifier.weight(1f), onClick = onBack)
                    Act(stringResource(R.string.save), R.drawable.sym_save, Modifier.weight(1f), main = true, enabled = !busy) { asks = true }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), Alignment.Center) {
            if (pages.isEmpty()) Empty(R.drawable.sym_document_scanner, stringResource(R.string.no_pages))
            else HorizontalPager(pager, Modifier.fillMaxSize(), key = { pages.getOrNull(it)?.id ?: it }) { at ->
                val shown = pages.getOrNull(at)
                Box(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp), Alignment.Center) {
                    if (shown != null) {
                        val picture by produceState<Bitmap?>(null, shown.id, shown.look) { value = hands.picture(shown) }
                        picture?.let { Image(it.asImageBitmap(), stringResource(R.string.page_of, at + 1, pages.size), Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    }
                }
            }
            if (busy) Busy(40.dp)
        }
    }
    if (asks && pages.isNotEmpty()) SaveDialog(kind, name, pages.size, { asks = false }) { how, called, share ->
        asks = false
        hands.save(how, called, share)
    }
}

@Composable
private fun SaveDialog(kind: Kind, name: String, count: Int, onClose: () -> Unit, onSave: (Kind, String, Boolean) -> Unit) {
    var how by rememberSaveable { mutableStateOf(kind) }
    var called by rememberSaveable { mutableStateOf(name) }
    AlertDialog(
        onClose, { TextButton({ onSave(how, called, false) }, shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton({ onSave(how, called, true) }, shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.save_share)) } },
        title = { Text(stringResource(R.string.save_scan)) }, shape = MaterialTheme.shapes.extraLarge,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(called, { called = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.name)) }, singleLine = true, shape = MaterialTheme.shapes.medium)
                Choices(listOf("PDF", "JPEG"), how.ordinal, color = MaterialTheme.colorScheme.surfaceContainerHighest) { how = Kind.entries[it] }
                Text(
                    stringResource(if (how == Kind.Pdf) R.string.save_pdf else if (count == 1) R.string.save_jpeg_one else R.string.save_jpeg, if (how == Kind.Pdf) Scans.PAPERS else Scans.PICTURES),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

/** The photo of a page with its corners, to put them where they belong. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CornersScreen(page: Page, photo: Bitmap?, onSet: (Quad) -> Unit, onBack: () -> Unit) {
    // Of the upright photo
    var corners by remember(page.id) { mutableStateOf(Page.list(Page.turn(page.corners, page.turned))) }
    val quad = createQuad(corners)
    val good = quad.isConvex()
    Scaffold(
        containerColor = ScreenColor,
        topBar = {
            CenterAlignedTopAppBar(
                { Text(stringResource(R.string.corners), maxLines = 1) }, colors = barColors(), navigationIcon = { SymButton(R.drawable.sym_arrow_back, stringResource(R.string.back), onClick = onBack) },
                actions = { SymButton(R.drawable.sym_check, stringResource(R.string.set_corners), good) { onSet(createQuad(Page.list(Page.turn(quad, -page.turned)))) } },
            )
        },
        bottomBar = {
            Row(Modifier.navigationBarsPadding().fillMaxWidth().padding(12.dp)) { Act(stringResource(R.string.whole_photo), R.drawable.sym_photo_size_select_large, Modifier.weight(1f)) { corners = Page.list(Scans.WHOLE) } }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).padding(24.dp).fillMaxSize(), Alignment.Center) {
            if (photo == null) return@BoxWithConstraints
            val shape = photo.width.toFloat() / photo.height
            var held by remember { mutableIntStateOf(-1) }
            val now by rememberUpdatedState(corners)
            val about = stringResource(R.string.corners_about)
            Box(Modifier.aspectRatio(shape, matchHeightConstraintsFirst = maxWidth / maxHeight > shape).semantics { contentDescription = about }.pointerInput(page.id) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val near = now.indices.minBy { (Offset(now[it].x.toFloat() * size.width, now[it].y.toFloat() * size.height) - down.position).getDistance() }
                    held = near
                    drag(down.id) { finger ->
                        val by = finger.positionChange()
                        finger.consume()
                        corners = now.mapIndexed { i, old -> if (i != near) old else Point((old.x + by.x / size.width).coerceIn(0.0, 1.0), (old.y + by.y / size.height).coerceIn(0.0, 1.0)) }
                    }
                    held = -1
                }
            }) {
                val image = remember(photo) { photo.asImageBitmap() }
                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                val color = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                Canvas(Modifier.fillMaxSize()) {
                    outline(quad, color)
                    for (one in corners) {
                        drawCircle(Color.White, 12.dp.toPx(), at(one))
                        drawCircle(color, 9.dp.toPx(), at(one))
                    }
                }
                // The finger lies on what one wants to see, so it is shown larger beside it
                if (held >= 0) {
                    val corner = corners[held]
                    val left = corner.x > 0.5
                    Surface(Modifier.align(if (left) Alignment.TopStart else Alignment.TopEnd).padding(8.dp), MaterialTheme.shapes.large, shadowElevation = 4.dp) {
                        Canvas(Modifier.padding(0.dp).then(Modifier.aspectRatio(1f, true)).fillMaxSize(0.36f)) {
                            val part = photo.width / 10
                            val from = IntOffset((corner.x * photo.width).roundToInt() - part / 2, (corner.y * photo.height).roundToInt() - part / 2)
                            drawRect(Color.Black)
                            // Drawn whole and cut off, as a part beyond the edge can't be asked for
                            val by = size.width / part
                            clipRect { drawImage(image, dstOffset = IntOffset((-from.x * by).roundToInt(), (-from.y * by).roundToInt()), dstSize = IntSize((image.width * by).roundToInt(), (image.height * by).roundToInt())) }
                            val arm = 12.dp.toPx()
                            drawLine(color, center - Offset(arm, 0f), center + Offset(arm, 0f), 2.dp.toPx())
                            drawLine(color, center - Offset(0f, arm), center + Offset(0f, arm), 2.dp.toPx())
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.at(point: Point) = Offset(point.x.toFloat() * size.width, point.y.toFloat() * size.height)

/** The edge of a page over a picture that fills this. */
fun DrawScope.outline(page: Quad, color: Color) {
    val path = Path().apply {
        Page.list(page).map { at(it) }.forEachIndexed { i, at -> if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y) }
        close()
    }
    drawPath(path, color.copy(alpha = 0.2f))
    drawPath(path, color, style = Stroke(3.dp.toPx()))
}
