package com.johnsaad.libra

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import kotlinx.coroutines.flow.first
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// MARK: settings

@Serializable
data class PdfPrefs(val mode: String = "curl", val theme: String = "original", val spread: Boolean = true) {
    companion object {
        fun load(id: String): PdfPrefs = try {
            Formats.json.decodeFromString<PdfPrefs>(LibraryStore.prefStr("pdfprefs.$id", LibraryStore.prefStr("pdfprefs.default", "{}")))
        } catch (e: Exception) { PdfPrefs() }
    }
    fun save(id: String) { val s = Formats.json.encodeToString(this); LibraryStore.setPrefStr("pdfprefs.$id", s); LibraryStore.setPrefStr("pdfprefs.default", s) }
}

val HighlightPalette = listOf("yellow" to Color(0xFFFFD64A), "pink" to Color(0xFFFF80A8), "blue" to Color(0xFF80B3FF), "purple" to Color(0xFFB58CFF), "orange" to Color(0xFFFFB061))
fun hlColor(name: String) = HighlightPalette.firstOrNull { it.first == name }?.second ?: HighlightPalette[0].second

// MARK: engine (PdfRenderer for pages, pdfbox for text positions and outline)

/** Text of one page with a box per character (fractions of the page: left, top, right, bottom; -1 = separator). */
class PageText(val chars: String, val boxes: FloatArray) {
    fun box(i: Int) = if (boxes[i * 4] < 0) null else floatArrayOf(boxes[i * 4], boxes[i * 4 + 1], boxes[i * 4 + 2], boxes[i * 4 + 3])
    fun nearest(x: Float, y: Float): Int? {
        var best = -1; var bd = Float.MAX_VALUE
        for (i in chars.indices) {
            val b = box(i) ?: continue
            val cx = if (x < b[0]) b[0] - x else if (x > b[2]) x - b[2] else 0f
            val cy = if (y < b[1]) b[1] - y else if (y > b[3]) y - b[3] else 0f
            val d = cx * cx + cy * cy * 4
            if (d < bd) { bd = d; best = i }
        }
        return if (best >= 0 && bd < 0.01f) best else null
    }
    fun word(i: Int): IntRange {
        var a = i; var b = i
        while (a > 0 && !chars[a - 1].isWhitespace() && box(a - 1) != null) a--
        while (b < chars.length - 1 && !chars[b + 1].isWhitespace() && box(b + 1) != null) b++
        return a..b
    }
    /** One rectangle per line for a character range. */
    fun rects(r: IntRange): List<List<Float>> {
        val out = mutableListOf<List<Float>>()
        var cur: FloatArray? = null
        for (i in r) {
            if (i !in chars.indices) continue
            val b = box(i) ?: continue
            val c = cur
            if (c != null && abs((b[1] + b[3]) / 2 - (c[1] + c[3]) / 2) < (c[3] - c[1]) * 0.6f && b[0] >= c[0] - 0.02f) {
                c[0] = min(c[0], b[0]); c[1] = min(c[1], b[1]); c[2] = max(c[2], b[2]); c[3] = max(c[3], b[3])
            } else { c?.let { out.add(it.toList()) }; cur = b.copyOf() }
        }
        cur?.let { out.add(it.toList()) }
        return out
    }
    fun find(q: String): List<IntRange> {
        if (q.length < 2) return emptyList()
        val out = mutableListOf<IntRange>()
        var i = chars.indexOf(q, ignoreCase = true)
        while (i >= 0 && out.size < 50) { out.add(i until i + q.length); i = chars.indexOf(q, i + 1, ignoreCase = true) }
        return out
    }
}

private class PosStripper : PDFTextStripper() {
    val sb = StringBuilder(); val boxes = ArrayList<Float>(); var pw = 1f; var ph = 1f
    private fun sep(c: Char) { sb.append(c); repeat(4) { boxes.add(-1f) } }
    override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
        for (tp in textPositions ?: return) {
            val u = tp.unicode ?: continue
            val l = tp.xDirAdj / pw; val bottom = tp.yDirAdj / ph; val h = max(tp.heightDir, 4f) / ph; val r = (tp.xDirAdj + tp.widthDirAdj) / pw
            for (c in u) { sb.append(c); boxes.add(l); boxes.add(bottom - h * 1.3f); boxes.add(r); boxes.add(bottom + h * 0.3f) }
        }
    }
    override fun writeWordSeparator() = sep(' ')
    override fun writeLineSeparator() = sep('\n')
}

data class PdfOutline(val title: String, val page: Int, val level: Int)

class PdfEngine(val file: File) {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(pfd)
    val count = renderer.pageCount
    private val lock = Any()
    private val sizes = ConcurrentHashMap<Int, IntSize>()
    private val texts = ConcurrentHashMap<Int, PageText>()
    private val boxMutex = Mutex()
    private var pd: PDDocument? = null
    private var pdFailed = false

    fun size(i: Int): IntSize = sizes.getOrPut(i) { synchronized(lock) { try { renderer.openPage(i).use { IntSize(it.width, it.height) } } catch (e: Exception) { IntSize(612, 792) } } }
    fun ratio(i: Int): Float = size(i).let { it.width.toFloat() / max(1, it.height) }

    fun render(i: Int, widthPx: Int): Bitmap? = synchronized(lock) {
        try {
            renderer.openPage(i).use { p ->
                val w = widthPx.coerceIn(80, 2400); val h = (w.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(android.graphics.Color.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
            }
        } catch (e: Throwable) { null }
    }

    private fun doc(): PDDocument? {
        if (pd == null && !pdFailed) try { DeepMine.appContext?.let { PDFBoxResourceLoader.init(it) }; pd = PDDocument.load(file) } catch (e: Throwable) { pdFailed = true }
        return pd
    }

    suspend fun text(i: Int): PageText? {
        texts[i]?.let { return it }
        return withContext(Dispatchers.IO) {
            boxMutex.withLock {
                texts[i] ?: try {
                    val d = doc() ?: return@withLock null
                    val page = d.getPage(i)
                    val cb = page.cropBox
                    val rot = page.rotation
                    val s = PosStripper().apply {
                        sortByPosition = true; startPage = i + 1; endPage = i + 1
                        pw = if (rot == 90 || rot == 270) cb.height else cb.width
                        ph = if (rot == 90 || rot == 270) cb.width else cb.height
                    }
                    s.getText(d)
                    PageText(s.sb.toString(), s.boxes.toFloatArray()).also { texts[i] = it }
                } catch (e: Throwable) { null }
            }
        }
    }

    suspend fun outline(): List<PdfOutline> = withContext(Dispatchers.IO) {
        boxMutex.withLock {
            val out = mutableListOf<PdfOutline>()
            try {
                val d = doc() ?: return@withLock out
                fun walk(first: PDOutlineItem?, level: Int) {
                    var it = first
                    while (it != null && out.size < 2000) {
                        val pg = try { it.findDestinationPage(d)?.let { p -> d.pages.indexOf(p) } } catch (e: Exception) { null }
                        if (pg != null && pg >= 0) out.add(PdfOutline(it.title ?: "", pg, level))
                        if (level < 4) walk(it.firstChild, level + 1)
                        it = it.nextSibling
                    }
                }
                walk(d.documentCatalog.documentOutline?.firstChild, 0)
            } catch (e: Throwable) {}
            out
        }
    }

    fun close() { try { renderer.close() } catch (_: Exception) {}; try { pfd.close() } catch (_: Exception) {}; try { pd?.close() } catch (_: Exception) {} }
}

data class PdfSelection(val page: Int, val start: Int, val end: Int) { val range get() = min(start, end)..max(start, end) }
data class PdfHit(val page: Int, val snippet: String)

fun themeFilter(theme: String): ColorFilter? = when (theme) {
    "sepia" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 0.93f, 0f, 0f, 0f, 0f, 0f, 0.80f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    "gray" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.74f, 0f, 0f, 0f, 0f, 0f, 0.74f, 0f, 0f, 0f, 0f, 0f, 0.74f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    "night" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-0.86f, 0f, 0f, 0f, 225f, 0f, -0.86f, 0f, 0f, 225f, 0f, 0f, -0.86f, 0f, 225f, 0f, 0f, 0f, 1f, 0f)))
    else -> null
}

// MARK: one page (render + highlights + search hits + selection + zoom)

@Composable
fun PdfPageView(engine: PdfEngine, index: Int, widthPx: Int, theme: String, highlights: List<Highlight>, searchTerm: String,
                selection: PdfSelection?, fitHeight: Boolean, onSelect: (PdfSelection?) -> Unit, onSelectEnd: () -> Unit,
                onTap: (Offset, IntSize, Highlight?) -> Unit, modifier: Modifier = Modifier, gutter: Int = 0, onRendered: (Int) -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var bmp by remember(index, widthPx) { mutableStateOf<Bitmap?>(null) }
    var text by remember(index) { mutableStateOf<PageText?>(null) }
    var scale by remember(index) { mutableFloatStateOf(1f) }
    var offset by remember(index) { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val curSel by rememberUpdatedState(selection)
    val curOnSelect by rememberUpdatedState(onSelect)
    val curOnSelectEnd by rememberUpdatedState(onSelectEnd)
    val curOnTap by rememberUpdatedState(onTap)
    LaunchedEffect(index, widthPx) { bmp = withContext(Dispatchers.IO) { engine.render(index, widthPx) }; if (bmp != null) onRendered(index) }
    LaunchedEffect(index) { text = engine.text(index) }
    val ratio = remember(index) { engine.ratio(index) }
    val hits = remember(text, searchTerm) { text?.find(searchTerm)?.flatMap { text!!.rects(it) } ?: emptyList() }
    val selRects = remember(text, selection) { if (selection != null && selection.page == index) text?.rects(selection.range) ?: emptyList() else emptyList() }

    Box(modifier.pointerInput(index) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val e = awaitPointerEvent()
                if (e.changes.size > 1 || scale > 1.01f) {
                    scale = (scale * e.calculateZoom()).coerceIn(1f, 5f)
                    val pan = e.calculatePan()
                    val maxX = box.width * (scale - 1) / 2; val maxY = box.height * (scale - 1) / 2
                    offset = if (scale <= 1.01f) Offset.Zero else Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                    if (scale <= 1.01f) scale = 1f
                    e.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (e.changes.any { it.pressed })
        }
    }, contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = fitHeight)
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
            .onSizeChanged { box = it }
            .pointerInput(index, highlights) {
                detectTapGestures(
                    onDoubleTap = { p ->
                        if (scale > 1.01f) { scale = 1f; offset = Offset.Zero }
                        else { scale = 2.5f; offset = Offset((size.width / 2f - p.x) * 1.5f, (size.height / 2f - p.y) * 1.5f) }
                    },
                    onTap = { p ->
                        val nx = p.x / size.width; val ny = p.y / size.height
                        val hit = highlights.firstOrNull { h -> h.rects.any { r -> r.size == 4 && nx in r[0]..r[2] && ny in r[1]..r[3] } }
                        curOnTap(p, size, hit)
                    })
            }
            .pointerInput(index) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { p ->
                        scope.launch {
                            val t = text ?: engine.text(index).also { text = it } ?: return@launch
                            val i = t.nearest(p.x / size.width, p.y / size.height) ?: return@launch
                            val w = t.word(i)
                            curOnSelect(PdfSelection(index, w.first, w.last))
                        }
                    },
                    onDrag = { change, _ ->
                        val t = text ?: return@detectDragGesturesAfterLongPress
                        val i = t.nearest(change.position.x / size.width, change.position.y / size.height) ?: return@detectDragGesturesAfterLongPress
                        val s = curSel
                        if (s != null && s.page == index) curOnSelect(s.copy(end = i))
                        change.consume()
                    },
                    onDragEnd = { curOnSelectEnd() },
                    onDragCancel = { curOnSelectEnd() })
            }) {
            val b = bmp
            if (b != null) Image(b.asImageBitmap(), "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = themeFilter(theme))
            else Box(Modifier.fillMaxSize().background(if (theme == "night") Color(0xFF1A1A1A) else Color(0xFFEDEDED)))
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height
                for (hl in highlights) for (r in hl.rects) if (r.size == 4) {
                    val c = hlColor(hl.color)
                    if (hl.style == "underline") drawLine(c, Offset(r[0] * w, r[3] * h), Offset(r[2] * w, r[3] * h), strokeWidth = 2.5f * density)
                    else drawRect(c.copy(alpha = 0.40f), Offset(r[0] * w, r[1] * h), Size((r[2] - r[0]) * w, (r[3] - r[1]) * h))
                }
                for (hl in highlights) if (hl.note.isNotEmpty()) hl.rects.firstOrNull()?.takeIf { it.size == 4 }?.let { r ->
                    drawCircle(hlColor(hl.color), radius = 5f * density, center = Offset(min(w - 6f * density, r[2] * w + 7f * density), r[1] * h + 5f * density))
                }
                for (r in hits) drawRect(Color(0xFFFFB833).copy(alpha = 0.45f), Offset(r[0] * w, r[1] * h), Size((r[2] - r[0]) * w, (r[3] - r[1]) * h))
                for (r in selRects) drawRect(Color(0xFF6AA8FF).copy(alpha = 0.35f), Offset(r[0] * w, r[1] * h), Size((r[2] - r[0]) * w, (r[3] - r[1]) * h))
                // 1.3 paper feel: shadow along the spine side of the page.
                if (gutter != 0) {
                    val gw = w * 0.06f
                    val dark = if (theme == "night") 0.35f else 0.14f
                    val cols = listOf(Color.Black.copy(alpha = dark), Color.Black.copy(alpha = dark * 0.35f), Color.Transparent)
                    if (gutter == 1) drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(cols, 0f, gw), Offset.Zero, Size(gw, h))
                    else drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(cols.reversed(), w - gw, w), Offset(w - gw, 0f), Size(gw, h))
                }
            }
        }
    }
}

// MARK: reader

@Composable
fun PdfReader(book: LibraryBook, req: ReadRequest, onClose: () -> Unit) {
    val file = LibraryStore.file(book)
    val engine = remember(book.id) { try { PdfEngine(file) } catch (e: Exception) { null } }
    DisposableEffect(engine) { onDispose { engine?.close() } }
    if (engine == null || engine.count == 0) { Unsupported("This PDF couldn't be opened (it may be password-protected).", onClose); return }
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    val wide = cfg.screenWidthDp >= 600 && cfg.screenWidthDp > cfg.screenHeightDp
    val rtl = book.isRtl
    var prefs by remember { mutableStateOf(PdfPrefs.load(book.id)) }
    val spread = prefs.spread && wide && prefs.mode != "scroll"
    val curl = prefs.mode == "curl" && !spread
    val count = engine.count
    val start = (req.chapter ?: book.page).coerceIn(0, count - 1)
    val pager = rememberPagerState(initialPage = if (spread) start / 2 else start) { if (spread) (count + 1) / 2 else count }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
    var chrome by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<String?>(null) }
    var selection by remember { mutableStateOf<PdfSelection?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var searchTerm by remember { mutableStateOf(req.find ?: "") }
    var outline by remember { mutableStateOf<List<PdfOutline>>(emptyList()) }
    var noteFor by remember { mutableStateOf<String?>(null) }
    var noteDialog by remember { mutableStateOf(false) }
    var noteDraft by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Highlight?>(null) }
    var menu by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var scrub by remember { mutableFloatStateOf(start.toFloat()) }
    var scrubbing by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: 0.6f) }
    var rstyle by remember { mutableStateOf(ReaderStyle.load()) }
    var leftDrawer by remember { mutableStateOf(false) }
    var rightDrawer by remember { mutableStateOf(false) }
    var lookupText by remember { mutableStateOf<String?>(null) }
    var pageBox by remember { mutableStateOf(IntSize.Zero) }
    val rendered = remember { mutableStateMapOf<Int, Boolean>() }
    val (insetTop, insetBottom) = rememberStableBarInsets()
    val current = LibraryStore.book(book.id) ?: book
    val page = if (prefs.mode == "scroll") list.firstVisibleItemIndex else if (spread) pager.currentPage * 2 else pager.currentPage
    val widthPx = with(density) { cfg.screenWidthDp.dp.roundToPx() }.let { (it * 1.5f).toInt() }.coerceAtMost(2200) / if (spread) 2 else 1

    LaunchedEffect(Unit) { outline = engine.outline() }
    LaunchedEffect(prefs) { prefs.save(book.id) }
    LaunchedEffect(page) {
        if (!scrubbing) scrub = page.toFloat()
        val p = page
        LibraryStore.update(book.id) { it.copy(page = p, chapter = p, progress = (p + 1.0) / max(count, 1), lastOpened = System.currentTimeMillis()) }
    }
    LaunchedEffect(chrome) {
        val w = activity?.window ?: return@LaunchedEffect
        val c = WindowCompat.getInsetsController(w, view)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (chrome) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }
    ReaderImmersive()
    DisposableEffect(Unit) {
        ReaderWindow.apply(activity, rstyle)
        onDispose { ReaderWindow.release(activity) }
    }
    LaunchedEffect(rstyle) { rstyle.save(); ReaderWindow.apply(activity, rstyle) }

    fun goTo(p: Int) {
        val t = p.coerceIn(0, count - 1)
        scope.launch { if (prefs.mode == "scroll") list.scrollToItem(t) else pager.scrollToPage(if (spread) t / 2 else t) }
    }
    fun turn(next: Boolean) {
        scope.launch {
            if (prefs.mode == "scroll") list.animateScrollToItem((list.firstVisibleItemIndex + if (next) 1 else -1).coerceIn(0, count - 1))
            else pager.animateScrollToPage((pager.currentPage + if (next) 1 else -1).coerceIn(0, pager.pageCount - 1))
        }
    }
    fun flash(s: String) { toast = s; scope.launch { kotlinx.coroutines.delay(1400); toast = null } }
    fun chapterAt(p: Int) = outline.filter { it.page <= p }.maxByOrNull { it.page }
    fun leftInChapter(p: Int): Int? { if (outline.isEmpty()) return null; val next = outline.map { it.page }.filter { it > p }.minOrNull() ?: count; return max(0, next - p - 1) }
    fun addHighlight(color: String, style: String, note: String = "") {
        val s = selection ?: return
        scope.launch {
            val t = engine.text(s.page) ?: return@launch
            val text = t.chars.substring(s.range.first, min(t.chars.length, s.range.last + 1)).replace(Regex("\\s+"), " ").trim()
            val h = Highlight(s.page, text.take(1000), note = note, color = color, style = style, rects = t.rects(s.range))
            LibraryStore.update(book.id) { it.copy(highlights = it.highlights + h) }
            selection = null
        }
    }
    fun updateHighlight(h: Highlight, f: (Highlight) -> Highlight) {
        LibraryStore.update(book.id) { b -> b.copy(highlights = b.highlights.map { if (it.id == h.id) f(it) else it }) }
    }
    val onTap: (Offset, IntSize, Highlight?) -> Unit = { p, size, hit ->
        when {
            selection != null -> selection = null
            hit != null -> editing = hit
            curl -> {}   // the page turner handles edge taps (turn) and centre taps (controls)
            prefs.mode != "scroll" && p.x < size.width * 0.18f && !spread -> turn(rtl)
            prefs.mode != "scroll" && p.x > size.width * 0.82f && !spread -> turn(!rtl)
            else -> chrome = !chrome
        }
    }
    @Composable
    fun pageView(i: Int, fitHeight: Boolean, m: Modifier) {
        PdfPageView(engine, i, widthPx, prefs.theme, current.highlights.filter { it.chapter == i && it.rects.isNotEmpty() }, searchTerm, selection, fitHeight,
            onSelect = { selection = it; selecting = true }, onSelectEnd = { selecting = false }, onTap = onTap, modifier = m,
            gutter = if (prefs.mode == "scroll") 0 else if (spread) (if ((i % 2 == 0) != rtl) 2 else 1) else (if (rtl) 2 else 1),
            onRendered = { rendered[it] = true })
    }

    BackHandler(enabled = panel != null || selection != null) { if (selection != null) selection = null else panel = null }

    Box(Modifier.fillMaxSize().background(if (prefs.theme == "night") Color.Black else Color(0xFF121214))) {
        // 1.3 clipped-page fix: fit pages to the real page area (below the status bar, above the navigation bar), not the whole screen.
        val portraitRatio = if (pageBox.height > 0) pageBox.width.toFloat() / pageBox.height else cfg.screenWidthDp.toFloat() / max(1, cfg.screenHeightDp)
        val padTop = with(density) { insetTop.toDp() }; val padBottom = with(density) { insetBottom.toDp() }
        Box(Modifier.fillMaxSize().padding(top = padTop, bottom = padBottom).onSizeChanged { pageBox = it }) {
        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            if (prefs.mode == "scroll") {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(count) { i -> pageView(i, false, Modifier.fillMaxWidth()) }
                }
            } else {
                val pagerView: @Composable () -> Unit = {
                    HorizontalPager(pager, Modifier.fillMaxSize(), beyondBoundsPageCount = 1, userScrollEnabled = !curl) { pi ->
                        if (spread) Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            for (i in listOf(pi * 2, pi * 2 + 1)) if (i < count) pageView(i, true, Modifier.weight(1f).fillMaxHeight())
                        } else pageView(pi, engine.ratio(pi) < portraitRatio, Modifier.fillMaxSize().padding(vertical = 4.dp))
                    }
                }
                if (!curl) pagerView() else {
                    // 1.2: Apple Books–style page curl over single PDF pages, drawn from rendered page bitmaps.
                    val readerBg = if (prefs.theme == "night") android.graphics.Color.BLACK else 0xFF121214.toInt()
                    var freeze by remember { mutableStateOf<Bitmap?>(null) }
                    var pendingBack by remember { mutableStateOf<Bitmap?>(null) }
                    var origin by remember { mutableIntStateOf(0) }
                    var viewSize by remember { mutableStateOf(IntSize.Zero) }
                    val vPad = with(density) { 4.dp.roundToPx() }
                    Box(Modifier.fillMaxSize().onSizeChanged { viewSize = it }) {
                        PageTurner(
                            style = "curl", rtl = rtl, blocked = { selection != null || selecting || panel != null }, pageColor = pdfPaper(prefs.theme),
                            prepare = { forward ->
                                val cur = pager.currentPage
                                val tgt = cur + if (forward) 1 else -1
                                if (tgt < 0 || tgt >= count || viewSize.width == 0) null else {
                                    val (fb, bb) = withContext(Dispatchers.IO) {
                                        pdfPageBitmap(engine, cur, widthPx, viewSize, vPad, readerBg, prefs.theme) to pdfPageBitmap(engine, tgt, widthPx, viewSize, vPad, readerBg, prefs.theme)
                                    }
                                    if (fb == null || bb == null) null else { origin = cur; pendingBack = bb; fb to bb }
                                }
                            },
                            commit = { forward ->
                                val tgt = (origin + if (forward) 1 else -1).coerceIn(0, count - 1)
                                freeze = pendingBack   // set in the same frame the curl overlay goes, so the old page never flashes
                                if (rstyle.pageSound) PageSound.play()
                                scope.launch {
                                    pager.scrollToPage(tgt)
                                    // Keep the turned page's picture until the live page has actually rendered (no grey/half page after the curl).
                                    kotlinx.coroutines.withTimeoutOrNull(700) { androidx.compose.runtime.snapshotFlow { rendered[tgt] == true }.first { it } }
                                    androidx.compose.runtime.withFrameNanos { }; androidx.compose.runtime.withFrameNanos { }
                                    freeze = null
                                }
                            },
                            cancel = { _ -> },
                            onCenterTap = { if (selection != null) selection = null else chrome = !chrome },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            pagerView()
                            freeze?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                        }
                    }
                }
            }
        }

        }
        // Top bar
        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            Row(Modifier.fillMaxWidth().background(Color(0xF2141416)).statusBarsPadding().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(book.title, color = Color.White, maxLines = 1, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    chapterAt(page)?.let { Text(it.title, color = Dim, maxLines = 1, fontSize = 11.sp) }
                }
                IconButton({ chrome = false; leftDrawer = true }) { Icon(Icons.AutoMirrored.Filled.List, "Contents", tint = Color.White) }
                IconButton({ chrome = false; rightDrawer = true }) { Icon(Icons.Filled.CollectionsBookmark, "Library drawer", tint = Color.White) }
                IconButton({ panel = "search" }) { Icon(Icons.Filled.Search, "Search", tint = Color.White) }
                val marked = current.bookmarks.any { it.chapter == page }
                IconButton({
                    val p = page
                    if (marked) { LibraryStore.update(book.id) { it.copy(bookmarks = it.bookmarks.filter { b -> b.chapter != p }) }; flash("Bookmark removed") }
                    else { LibraryStore.update(book.id) { it.copy(bookmarks = it.bookmarks + Bookmark(p, 0.0, "Page ${p + 1}" + (chapterAt(p)?.let { c -> " · ${c.title}" } ?: ""))) }; flash("Bookmarked") }
                }) { Icon(if (marked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, "Bookmark", tint = Color.White) }
                IconButton({ panel = "view" }) { Text("Aa", color = Color.White, fontWeight = FontWeight.Bold) }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(if (Speech.speaking) "Stop reading aloud" else "Read this page aloud") }, onClick = {
                            menu = false
                            if (Speech.speaking) Speech.stop() else scope.launch {
                                val t = DeepMine.units(book.id).getOrNull(page)?.text?.takeIf { it.isNotBlank() } ?: engine.text(page)?.chars
                                if (!t.isNullOrBlank()) Speech.speak(t)
                            }
                        })
                        DropdownMenuItem(text = { Text("Summarize / ask this book") }, onClick = { menu = false; panel = "mine" })
                        DropdownMenuItem(text = { Text("Pages & notes") }, onClick = { menu = false; panel = "contents" })
                        DropdownMenuItem(text = { Text("Go to Library") }, onClick = { menu = false; exitReaderTo(2) })
                        DropdownMenuItem(text = { Text("Go to Search") }, onClick = { menu = false; exitReaderTo(1) })
                    }
                }
            }
        }

        // Bottom: thumbnails + scrubber
        AnimatedVisibility(chrome && selection == null, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            Column(Modifier.fillMaxWidth().background(Color(0xF2141416)).navigationBarsPadding().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val strip = rememberLazyListState(initialFirstVisibleItemIndex = max(0, page - 4))
                LaunchedEffect(page) { strip.animateScrollToItem(max(0, page - 4)) }
                LazyRow(state = strip, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(count) { i -> Thumb(engine, i, 28.dp, i == page) { goTo(i) } }
                }
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Slider(scrub, { scrub = it; scrubbing = true }, Modifier.padding(horizontal = 16.dp), valueRange = 0f..max(1f, (count - 1).toFloat()),
                        onValueChangeFinished = { scrubbing = false; goTo(scrub.toInt()) },
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.25f)))
                }
                val p = if (scrubbing) scrub.toInt() else page
                val left = leftInChapter(p)
                Text("Page ${p + 1} of $count · " + if (left == null) "${max(0, count - p - 1)} left" else if (left == 0) "last page in chapter" else "$left page${if (left == 1) "" else "s"} left in chapter",
                    color = Dim, fontSize = 12.sp)
                ReaderQuickBar(onLibrary = { exitReaderTo(2) }, onSearch = { exitReaderTo(1) }, onContents = { chrome = false; leftDrawer = true },
                    onDrawer = { chrome = false; rightDrawer = true }, onAppearance = { panel = "view" })
            }
        }

        // Selection toolbar
        AnimatedVisibility(selection != null && !selecting, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
            Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF1E1E22)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HighlightPalette.forEach { (k, c) -> Box(Modifier.size(26.dp).clip(CircleShape).background(c).border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape).clickable { addHighlight(k, "highlight") }) }
                IconButton({ addHighlight("yellow", "underline") }, Modifier.size(32.dp)) { Icon(Icons.Filled.FormatUnderlined, "Underline", tint = Color.White) }
                IconButton({ noteFor = null; noteDraft = ""; noteDialog = true }, Modifier.size(32.dp)) { Icon(Icons.Filled.NoteAdd, "Note", tint = Color.White) }
                IconButton({
                    val s = selection; if (s != null) scope.launch {
                        val t = engine.text(s.page) ?: return@launch
                        lookupText = t.chars.substring(s.range.first, min(t.chars.length, s.range.last + 1)).replace(Regex("\\s+"), " ").trim()
                    }
                }, Modifier.size(32.dp)) { Icon(Icons.Filled.Translate, "Define and translate", tint = Color.White) }
                IconButton({
                    val s = selection; if (s != null) scope.launch {
                        val t = engine.text(s.page) ?: return@launch
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("text", t.chars.substring(s.range.first, min(t.chars.length, s.range.last + 1))))
                        selection = null; flash("Copied")
                    }
                }, Modifier.size(32.dp)) { Icon(Icons.Filled.ContentCopy, "Copy", tint = Color.White) }
                IconButton({ selection = null }, Modifier.size(32.dp)) { Icon(Icons.Filled.Cancel, "Cancel", tint = Color.White) }
            }
        }
        toast?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(Color(0xE6222226)).padding(12.dp)) }
        ReaderDrawers(leftDrawer, rightDrawer, { leftDrawer = it }, { rightDrawer = it }, edgesEnabled = selection == null && panel == null,
            leftContent = {
                val cur = chapterAt(page)
                val toc = if (outline.isEmpty()) (0 until count).map { i -> DrawerRow("p$i", "Page ${i + 1}", current = i == page) { leftDrawer = false; goTo(i) } }
                    else outline.mapIndexed { i, o -> DrawerRow("o$i", o.title.ifEmpty { "Page ${o.page + 1}" }, "Page ${o.page + 1}", o.level, o == cur) { leftDrawer = false; goTo(o.page) } }
                ContentsDrawer(book.title, toc,
                    current.bookmarks.mapIndexed { i, m -> DrawerRow("b$i", m.label, java.text.DateFormat.getDateInstance().format(java.util.Date(m.date))) { leftDrawer = false; goTo(m.chapter) } },
                    current.highlights.sortedBy { it.chapter }.map { h -> DrawerRow(h.id, h.text, (if (h.note.isEmpty()) "" else "✎ ${h.note} · ") + "Page ${h.chapter + 1}", color = hlColor(h.color)) { leftDrawer = false; goTo(h.chapter) } }
                ) { leftDrawer = false }
            },
            rightContent = {
                LibraryDrawer(current, onOpen = { b -> rightDrawer = false; LibraryStore.reading = null; LibraryStore.open(b) },
                    onCatalog = { c -> rightDrawer = false; LibraryStore.reading = null; Nav.show(c) }) { rightDrawer = false }
            })
    }
    lookupText?.let { t -> WordLookupSheet(t) { lookupText = null } }

    // Panels
    when (panel) {
        "contents" -> PdfContents(engine, current, outline, page, { panel = null }, { p -> panel = null; goTo(p) })
        "search" -> PdfSearch(engine, book, searchTerm, { panel = null }) { p, term -> searchTerm = term; panel = null; goTo(p) }
        "mine" -> Panel("Deep mine", { panel = null }) { BookMineScreen(book) { panel = null } }
        "view" -> ModalBottomSheet(onDismissRequest = { panel = null }, containerColor = Color(0xFF18181B)) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Page turn", color = Dim, fontSize = 12.sp)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("curl" to "Curl", "paged" to "Slide", "scroll" to "Scroll").forEachIndexed { i, (k, l) ->
                        SegmentedButton(prefs.mode == k, { val p = page; prefs = prefs.copy(mode = k); scope.launch { kotlinx.coroutines.delay(60); goTo(p) } }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
                    }
                }
                if (cfg.screenWidthDp >= 600 || cfg.screenHeightDp >= 600 && cfg.smallestScreenWidthDp >= 600) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Two pages in landscape", color = Color.White, modifier = Modifier.weight(1f)); Switch(prefs.spread, { prefs = prefs.copy(spread = it) })
                }
                Text("Theme", color = Dim, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf(Triple("original", "Original", Color.White to Color.Black), Triple("sepia", "Sepia", Color(0xFFF7E8C9) to Color(0xFF4D3826)),
                        Triple("gray", "Gray", Color(0xFF9E9E9E) to Color.Black), Triple("night", "Night", Color(0xFF1A1A1A) to Color.White)).forEach { (k, l, c) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { prefs = prefs.copy(theme = k) }) {
                            Box(Modifier.size(52.dp).clip(CircleShape).background(c.first).border(if (prefs.theme == k) 3.dp else 1.dp, if (prefs.theme == k) Color.White else Color.White.copy(alpha = 0.25f), CircleShape),
                                contentAlignment = Alignment.Center) { Text("Aa", color = c.second, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold) }
                            Text(l, color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
                Text("Brightness", color = Dim, fontSize = 12.sp)
                BrightnessControls(rstyle, brightness, { brightness = it }) { rstyle = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Page-turn sound", color = Color.White, modifier = Modifier.weight(1f))
                    Switch(rstyle.pageSound, { rstyle = rstyle.copy(pageSound = it); if (it) PageSound.play() })
                }
            }
        }
    }

    editing?.let { h ->
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(if (h.note.isEmpty()) "Highlight" else h.note, maxLines = 3) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(h.text.take(200), color = Dim, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HighlightPalette.forEach { (k, c) -> Box(Modifier.size(28.dp).clip(CircleShape).background(c).border(if (h.color == k) 3.dp else 0.dp, Color.White, CircleShape)
                            .clickable { updateHighlight(h) { it.copy(color = k) }; editing = null }) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ updateHighlight(h) { it.copy(style = if (it.style == "underline") "highlight" else "underline") }; editing = null }) { Text(if (h.style == "underline") "Highlight" else "Underline") }
                        OutlinedButton({ noteFor = h.id; noteDraft = h.note; noteDialog = true; editing = null }) { Text(if (h.note.isEmpty()) "Add note" else "Edit note") }
                    }
                }
            },
            confirmButton = { TextButton({ editing = null }) { Text("Done") } },
            dismissButton = { TextButton({ LibraryStore.update(book.id) { b -> b.copy(highlights = b.highlights.filter { it.id != h.id }) }; editing = null }) { Text("Delete") } })
    }
    if (noteDialog) {
        AlertDialog(onDismissRequest = { noteDialog = false }, title = { Text("Note") },
            text = { OutlinedTextField(noteDraft, { noteDraft = it }, Modifier.fillMaxWidth(), placeholder = { Text("Your note") }) },
            confirmButton = { TextButton({
                noteDialog = false
                val id = noteFor
                if (id != null) LibraryStore.update(book.id) { b -> b.copy(highlights = b.highlights.map { if (it.id == id) it.copy(note = noteDraft) else it }) }
                else addHighlight("yellow", "highlight", noteDraft)
                noteFor = null
            }) { Text("Save") } },
            dismissButton = { TextButton({ noteDialog = false }) { Text("Cancel") } })
    }
}

@Composable
fun Thumb(engine: PdfEngine, i: Int, width: androidx.compose.ui.unit.Dp, current: Boolean, onClick: () -> Unit) {
    val px = with(LocalDensity.current) { width.roundToPx() } * 2
    var bmp by remember(i) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(i) { bmp = withContext(Dispatchers.IO) { engine.render(i, px) } }
    val ratio = remember(i) { engine.ratio(i) }
    Box(Modifier.width(width).aspectRatio(ratio).clip(RoundedCornerShape(2.dp)).border(if (current) 2.dp else 0.dp, Color.White, RoundedCornerShape(2.dp))
        .background(Color.White.copy(alpha = 0.08f)).clickable(onClick = onClick)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
    }
}

@Composable
fun PdfContents(engine: PdfEngine, book: LibraryBook, outline: List<PdfOutline>, page: Int, onClose: () -> Unit, go: (Int) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    Panel(book.title, onClose) {
        TabRow(tab, containerColor = Bg, contentColor = Color.White) {
            listOf("Contents", "Bookmarks", "Notes", "Pages").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t, fontSize = 13.sp) }) }
        }
        when (tab) {
            0 -> LazyColumn {
                if (outline.isEmpty()) item { Text("This PDF has no table of contents. Use Pages to jump.", color = Dim, modifier = Modifier.padding(16.dp)) }
                val cur = outline.filter { it.page <= page }.maxByOrNull { it.page }
                items(outline) { o ->
                    Row(Modifier.fillMaxWidth().clickable { go(o.page) }.padding(start = (16 + o.level * 14).dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
                        Text(o.title.ifEmpty { "Page ${o.page + 1}" }, color = if (o == cur) Color.White else Color.White.copy(alpha = 0.8f),
                            fontWeight = if (o == cur) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                        Text("${o.page + 1}", color = Dim, fontSize = 12.sp)
                    }
                }
            }
            1 -> LazyColumn {
                if (book.bookmarks.isEmpty()) item { Text("Tap the bookmark at the top to save a page.", color = Dim, modifier = Modifier.padding(16.dp)) }
                items(book.bookmarks) { m ->
                    Row(Modifier.fillMaxWidth().clickable { go(m.chapter) }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Bookmark, null, tint = Color.White); Text("  " + m.label, color = Color.White, modifier = Modifier.weight(1f))
                        IconButton({ LibraryStore.update(book.id) { it.copy(bookmarks = it.bookmarks.filter { b -> b != m }) } }) { Icon(Icons.Filled.Delete, null, tint = Dim) }
                    }
                }
            }
            2 -> LazyColumn {
                if (book.highlights.isEmpty()) item { Text("Long-press text on a page, drag to extend, then pick a colour, underline or note.", color = Dim, modifier = Modifier.padding(16.dp)) }
                items(book.highlights.sortedBy { it.chapter }) { h ->
                    Row(Modifier.fillMaxWidth().clickable { go(h.chapter) }.padding(16.dp, 10.dp)) {
                        Box(Modifier.width(4.dp).height(40.dp).background(hlColor(h.color)))
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(h.text, color = Color.White, maxLines = 4, textAlign = if (TextTools.looksArabic(h.text)) TextAlign.End else TextAlign.Start, modifier = Modifier.fillMaxWidth())
                            if (h.note.isNotEmpty()) Text("✎ " + h.note, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                            Text("Page ${h.chapter + 1}", color = Dim, fontSize = 11.sp)
                        }
                        IconButton({ LibraryStore.update(book.id) { it.copy(highlights = it.highlights.filter { x -> x.id != h.id }) } }) { Icon(Icons.Filled.Delete, null, tint = Dim) }
                    }
                }
            }
            else -> LazyVerticalGrid(GridCells.Adaptive(92.dp), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(engine.count) { i ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Thumb(engine, i, 92.dp, i == page) { go(i) }
                        Text("${i + 1}", color = if (i == page) Color.White else Dim, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun PdfSearch(engine: PdfEngine, book: LibraryBook, initial: String, onClose: () -> Unit, jump: (Int, String) -> Unit) {
    var q by remember { mutableStateOf(initial) }
    val hits = remember { mutableStateListOf<PdfHit>() }
    var scanned by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    fun run() {
        val term = q.trim(); if (term.length < 2) return
        job?.cancel(); hits.clear(); scanned = 0; running = true
        job = scope.launch {
            val units = withContext(Dispatchers.IO) { DeepMine.units(book.id) }
            for (i in 0 until engine.count) {
                val text = units.getOrNull(i)?.text ?: engine.text(i)?.chars ?: ""
                var k = text.indexOf(term, ignoreCase = true)
                var n = 0
                while (k >= 0 && n < 5 && hits.size < 600) {
                    val a = max(0, k - 50); val b = min(text.length, k + term.length + 60)
                    hits.add(PdfHit(i, text.substring(a, b).replace(Regex("\\s+"), " ")))
                    k = text.indexOf(term, k + term.length, ignoreCase = true); n++
                }
                scanned = i + 1
            }
            running = false
        }
    }
    LaunchedEffect(Unit) { if (initial.isNotEmpty()) run() }
    Panel("Search", { job?.cancel(); onClose() }) {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(12.dp), singleLine = true, placeholder = { Text("Search in this PDF") },
            leadingIcon = { Icon(Icons.Filled.Search, null) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { run() }))
        if (running || hits.isNotEmpty()) Column(Modifier.padding(horizontal = 12.dp)) {
            LinearProgressIndicator(progress = { scanned.toFloat() / max(1, engine.count) }, modifier = Modifier.fillMaxWidth(), color = Color.White, trackColor = Card)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${scanned * 100 / max(1, engine.count)}% · ${hits.size} result${if (hits.size == 1) "" else "s"}", color = Dim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                if (running) TextButton({ job?.cancel(); running = false }) { Text("Stop") }
            }
        }
        LazyColumn {
            items(hits) { h ->
                Column(Modifier.fillMaxWidth().clickable { jump(h.page, q.trim()) }.padding(16.dp, 8.dp)) {
                    Text("Page ${h.page + 1}", color = Dim, fontSize = 12.sp)
                    val term = q.trim()
                    val k = h.snippet.indexOf(term, ignoreCase = true)
                    Text(buildAnnotatedString {
                        if (k < 0) append(h.snippet) else {
                            append(h.snippet.substring(0, k))
                            withStyle(SpanStyle(color = Color(0xFFFFCC66), fontWeight = FontWeight.Bold)) { append(h.snippet.substring(k, k + term.length)) }
                            append(h.snippet.substring(k + term.length))
                        }
                    }, color = Color.White, maxLines = 3)
                }
            }
        }
    }
}

/** Paper colour of a PDF theme (the back of a turning page). */
fun pdfPaper(theme: String): Int = when (theme) {
    "sepia" -> 0xFFF7E8C9.toInt(); "gray" -> 0xFF9E9E9E.toInt(); "night" -> 0xFF1A1A1A.toInt(); else -> android.graphics.Color.WHITE
}

/** One PDF page as the reader shows it (fitted, centred, theme applied) at the reader's size, for the page curl. */
fun pdfPageBitmap(engine: PdfEngine, i: Int, widthPx: Int, view: IntSize, vPad: Int, bg: Int, theme: String): Bitmap? {
    val src = engine.render(i, widthPx) ?: return null
    val w = view.width.coerceAtLeast(1); val h = view.height.coerceAtLeast(1)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out)
    c.drawColor(bg)
    val availH = (h - 2 * vPad).coerceAtLeast(1)
    val sc = min(w.toFloat() / src.width, availH.toFloat() / src.height)
    val dw = src.width * sc; val dh = src.height * sc
    val l = (w - dw) / 2f; val t = (h - dh) / 2f
    val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { colorFilter = themeFilter(theme)?.asAndroidColorFilter() }
    c.drawBitmap(src, null, android.graphics.RectF(l, t, l + dw, t + dh), paint)
    return out
}
