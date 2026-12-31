// Libra 1.4: the comic and manga reader of Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko,
// GPL-3.0-or-later), re-implemented in Compose: left to right, right to left (manga), vertical scroll (webtoon),
// tap zones, pinch and double-tap zoom, page slider, fit modes, and ComicInfo.xml / TAR reading.
// Copyright (C) 2026 John Saad. Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.
package com.johnsaad.libra

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.RandomAccessFile

/** Where the pages come from: files of the library, the network (OPDS page streaming, Suwayomi), or a PDF. */
sealed class PageSet {
    abstract val count: Int
    data class Files(val files: List<File>) : PageSet() { override val count get() = files.size }
    data class Remote(val urls: List<String>, val headers: Map<String, String> = emptyMap()) : PageSet() { override val count get() = urls.size }
    data class Pdf(val file: File) : PageSet() {
        override val count: Int by lazy {
            try { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { PdfRenderer(it).use { r -> r.pageCount } } } catch (e: Exception) { 0 }
        }
    }
}

enum class ReadingMode(val key: String, val label: String) {
    LTR("leftToRight", "Left to right"), RTL("rightToLeft", "Right to left (manga)"), VERTICAL("vertical", "Vertical scroll (webtoon)");
    companion object { fun of(k: String?) = entries.firstOrNull { it.key == k } }
}

enum class PageFitMode(val key: String, val label: String) { SCREEN("screen", "Fit the screen"), WIDTH("width", "Fit the width"), HEIGHT("height", "Fit the height") }

/** Renders PDF pages to bitmaps one at a time (PdfRenderer is not thread-safe). */
class PdfPages(file: File) {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val lock = Mutex()
    suspend fun render(i: Int, width: Int): Bitmap? = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                renderer.openPage(i).use { p ->
                    val w = width.coerceIn(400, 2400); val h = (w.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(AColor.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            } catch (e: Exception) { null }
        }
    }
    fun close() { try { renderer.close(); fd.close() } catch (_: Exception) {} }
}

/** A comic of the library, with its place and mode saved on the book. */
@Composable
fun AsaComicReader(book: LibraryBook, pages: PageSet, onClose: () -> Unit) {
    val cur = LibraryStore.book(book.id) ?: book
    val mode = ReadingMode.of(cur.comicMode) ?: if (cur.isRtl) ReadingMode.RTL else (ReadingMode.of(LibraryStore.prefStr("comics.defaultMode", "leftToRight")) ?: ReadingMode.LTR)
    PageReader(book.title, book.author.ifEmpty { null }, pages, cur.page.coerceIn(0, maxOf(0, pages.count - 1)), mode,
        onMode = { m -> LibraryStore.update(book.id) { it.copy(comicMode = m.key) } },
        onPage = { p -> LibraryStore.update(book.id) { it.copy(page = p, progress = minOf(1.0, (p + 1.0) / maxOf(1, pages.count)), lastOpened = System.currentTimeMillis()) } },
        onClose = onClose)
}

/** Pages with the bars of the reader. A tap in the middle shows or hides the bars; a tap at an edge turns the page. */
@Composable
fun PageReader(title: String, subtitle: String?, pages: PageSet, start: Int, mode: ReadingMode, onMode: (ReadingMode) -> Unit, onPage: (Int) -> Unit, onClose: () -> Unit) {
    val count = pages.count
    var bars by remember { mutableStateOf(true) }
    var fit by remember { mutableStateOf(PageFitMode.entries.firstOrNull { it.key == LibraryStore.prefStr("reader.fit", "screen") } ?: PageFitMode.SCREEN) }
    var taps by remember { mutableStateOf(LibraryStore.prefStr("reader.taps", "edges")) }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val pdf = remember(pages) { (pages as? PageSet.Pdf)?.let { try { PdfPages(it.file) } catch (e: Exception) { null } } }
    DisposableEffect(pdf) { onDispose { pdf?.close() } }
    // Keeps the screen on while a comic is open, when the setting is on (Asabunko ReaderAwake).
    DisposableEffect(Unit) {
        val w = (ctx as? ComponentActivity)?.window
        if (LibraryStore.prefStr("reader.keepAwake", "1") == "1") w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, maxOf(0, count - 1))) { count }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start.coerceIn(0, maxOf(0, count - 1)))
    var page by remember { mutableIntStateOf(start) }
    LaunchedEffect(pager.currentPage, mode) { if (mode != ReadingMode.VERTICAL) { page = pager.currentPage; onPage(page) } }
    LaunchedEffect(list.firstVisibleItemIndex, mode) {
        if (mode == ReadingMode.VERTICAL) {
            val atEnd = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index == count - 1 && !list.canScrollForward
            page = if (atEnd) count - 1 else list.firstVisibleItemIndex; onPage(page)
        }
    }
    fun go(p: Int) {
        val t = p.coerceIn(0, maxOf(0, count - 1))
        scope.launch { if (mode == ReadingMode.VERTICAL) list.scrollToItem(t) else pager.animateScrollToPage(t) }
    }
    fun tap(zone: Int) { // 0 left, 1 middle, 2 right
        if (zone == 1 || taps == "off") { bars = !bars; return }
        if (taps == "forward") { go(page + 1); return }
        val forward = (zone == 2) != (mode == ReadingMode.RTL)
        go(page + if (forward) 1 else -1)
    }
    val widthPx = with(androidx.compose.ui.platform.LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx().toInt() }

    Box(Modifier.fillMaxSize().background(ReaderBg)) {
        if (count == 0) Text("This chapter has no pages.", color = Dim, modifier = Modifier.align(Alignment.Center))
        else if (mode == ReadingMode.VERTICAL) {
            LazyColumn(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { bars = !bars } }, state = list) {
                items(count) { i -> PageImage(pages, i, pdf, widthPx, PageFitMode.WIDTH, Modifier.fillMaxWidth(), webtoon = true) }
            }
        } else {
            CompositionLocalProvider(LocalLayoutDirection provides if (mode == ReadingMode.RTL) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 14.dp, beyondBoundsPageCount = 1) { i ->
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { ZoomablePage(onTap = { x -> tap(if (x < 0.3f) 0 else if (x > 0.7f) 2 else 1) }) {
                        PageImage(pages, i, pdf, widthPx * 2, fit, Modifier.fillMaxSize())
                    } }
                }
            }
        }
        AnimatedVisibility(bars, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(Modifier.fillMaxWidth().background(Card.copy(alpha = 0.92f)).statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Filled.KeyboardArrowDown, "Close", tint = Ink) }
                Column(Modifier.weight(1f)) {
                    Text(title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                    if (subtitle != null) Text(subtitle, color = Dim, fontSize = 12.sp, maxLines = 1)
                }
                Box {
                    IconButton({ menu = true }) { Icon(when (mode) { ReadingMode.LTR -> Icons.AutoMirrored.Filled.ArrowForward; ReadingMode.RTL -> Icons.AutoMirrored.Filled.ArrowBack; else -> Icons.Filled.ArrowDownward }, "Reading mode", tint = Ink) }
                    DropdownMenu(menu, { menu = false }) {
                        Text("Reading mode", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        ReadingMode.entries.forEach { m -> DropdownMenuItem({ Text((if (m == mode) "✓ " else "") + m.label) }, { menu = false; onMode(m) }) }
                        if (mode != ReadingMode.VERTICAL) {
                            HorizontalDivider()
                            PageFitMode.entries.forEach { f -> DropdownMenuItem({ Text((if (f == fit) "✓ " else "") + f.label) }, { fit = f; LibraryStore.setPrefStr("reader.fit", f.key); menu = false }) }
                            HorizontalDivider()
                            listOf("edges" to "Taps: left and right", "forward" to "Taps: forward at each edge", "off" to "Taps: no turns").forEach { (k, l) ->
                                DropdownMenuItem({ Text((if (k == taps) "✓ " else "") + l) }, { taps = k; LibraryStore.setPrefStr("reader.taps", k); menu = false })
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(bars && count > 0, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(Modifier.fillMaxWidth().background(Card.copy(alpha = 0.92f)).navigationBarsPadding().padding(horizontal = 18.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (count > 1) CompositionLocalProvider(LocalLayoutDirection provides if (mode == ReadingMode.RTL) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Slider(page.toFloat(), { go(it.toInt()) }, valueRange = 0f..(count - 1).toFloat(),
                        colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Outline))
                }
                Text("${page + 1} of $count", color = Dim, fontSize = 13.sp)
            }
        }
    }
}

/** One page that zooms with a pinch or a double tap. */
@Composable
fun ZoomablePage(onTap: (Float) -> Unit, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize()
        .pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f },
                onTap = { p -> onTap(p.x / size.width.coerceAtLeast(1)) })
        }
        .pointerInput(Unit) {
            // Two fingers zoom. One finger pans only while the page is zoomed, so the pager still turns pages at 1x.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    val zoomed = scale > 1f
                    if (event.changes.size >= 2) {
                        scale = (scale * event.calculateZoom()).coerceIn(1f, 4f)
                        if (scale == 1f) offset = Offset.Zero
                        event.changes.forEach { it.consume() }
                    } else if (zoomed) {
                        offset += event.calculatePan()
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }
        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)) { content() }
}

@Composable
fun PageImage(pages: PageSet, i: Int, pdf: PdfPages?, widthPx: Int, fit: PageFitMode, modifier: Modifier, webtoon: Boolean = false) {
    val scale = when (fit) { PageFitMode.SCREEN -> ContentScale.Fit; PageFitMode.WIDTH -> ContentScale.FillWidth; PageFitMode.HEIGHT -> ContentScale.FillHeight }
    val placeholder: @Composable () -> Unit = { Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Card), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) } }
    when (pages) {
        is PageSet.Pdf -> {
            var bmp by remember(i) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(i, pdf) { bmp = pdf?.render(i, widthPx) }
            val b = bmp
            if (b == null) placeholder() else Image(b.asImageBitmap(), "Page ${i + 1}", modifier, contentScale = if (webtoon) ContentScale.FillWidth else scale)
        }
        else -> {
            val ctx = LocalContext.current
            val req = remember(i, pages) {
                val b = ImageRequest.Builder(ctx).crossfade(true)
                when (pages) {
                    is PageSet.Files -> b.data(pages.files[i])
                    is PageSet.Remote -> { b.data(pages.urls[i]); pages.headers.forEach { (k, v) -> b.addHeader(k, v) } }
                    else -> {}
                }
                b.build()
            }
            SubcomposeAsyncImage(req, "Page ${i + 1}", modifier, contentScale = if (webtoon) ContentScale.FillWidth else scale,
                loading = { placeholder() }, error = { Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Card), contentAlignment = Alignment.Center) { Text("Not loaded", color = Dim) } })
        }
    }
}

/** ComicInfo.xml, the format of ComicRack (Asabunko ComicInfo). */
data class ComicInfo(val title: String?, val series: String?, val number: String?, val writer: String?, val language: String?, val manga: String?) {
    val rtl get() = manga.equals("YesAndRightToLeft", ignoreCase = true)
    val displayTitle: String? get() {
        val t = title?.trim()?.ifEmpty { null }
        val s = series?.trim()?.ifEmpty { null } ?: return t
        val numbered = listOfNotNull(s, number?.trim()?.ifEmpty { null }).joinToString(" ")
        return if (t == null || t.equals(s, true)) numbered else "$numbered: $t"
    }
    companion object {
        fun parse(bytes: ByteArray): ComicInfo? = try {
            val p = android.util.Xml.newPullParser()
            p.setInput(bytes.inputStream(), null)
            val m = mutableMapOf<String, String>()
            var tag = ""
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                when (p.eventType) {
                    XmlPullParser.START_TAG -> tag = p.name
                    XmlPullParser.TEXT -> if (tag.isNotEmpty() && p.text.isNotBlank()) m[tag] = p.text.trim()
                    XmlPullParser.END_TAG -> tag = ""
                }
            }
            ComicInfo(m["Title"], m["Series"], m["Number"], m["Writer"], m["LanguageISO"], m["Manga"])
        } catch (e: Exception) { null }
    }
}

/** A small reader of TAR archives (CBT): 512-byte headers, ustar names. */
object Tar {
    fun forEach(file: File, body: (String, ByteArray) -> Unit) {
        RandomAccessFile(file, "r").use { f ->
            val h = ByteArray(512)
            while (f.filePointer + 512 <= f.length()) {
                f.readFully(h)
                if (h.all { it == 0.toByte() }) break
                fun str(o: Int, n: Int) = String(h, o, n, Charsets.UTF_8).substringBefore('\u0000').trim()
                val name = str(0, 100); val prefix = if (String(h, 257, 5, Charsets.ISO_8859_1) == "ustar") str(345, 155) else ""
                val size = str(124, 12).ifEmpty { "0" }.toLong(8)
                val type = h[156].toInt().toChar()
                val full = if (prefix.isNotEmpty()) "$prefix/$name" else name
                if ((type == '0' || type == '\u0000') && size in 1..200_000_000) {
                    val data = ByteArray(size.toInt()); f.readFully(data); body(full, data)
                    val pad = (512 - size % 512) % 512; f.seek(f.filePointer + pad)
                } else f.seek(f.filePointer + ((size + 511) / 512) * 512)
            }
        }
    }
}
