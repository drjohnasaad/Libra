package com.johnsaad.libra

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

@Composable
fun ReaderScreen(req: ReadRequest, onClose: () -> Unit) {
    val book = LibraryStore.book(req.bookId)
    var doc by remember(req.bookId) { mutableStateOf<BookDocument?>(null) }
    if (book == null) { Unsupported("This book was removed.", onClose); return }
    LaunchedEffect(req.bookId) {
        val d = withContext(Dispatchers.IO) { Formats.prepare(LibraryStore.file(book), book.format, LibraryStore.preparedDir(book), book.origin) }
        doc = d
        LibraryStore.update(book.id) { it.copy(lastOpened = System.currentTimeMillis(), language = if (d.rtl && it.language.isEmpty()) "ar" else it.language) }
    }
    Box(Modifier.fillMaxSize().background(Bg)) {
        val d = doc
        when {
            d == null -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator(color = Color.White); Text("Opening “${book.title}”…", color = Dim)
            }
            d.kind == "flow" -> FlowReader(book, d, req, onClose)
            d.kind == "pdf" -> PdfReader(book, req, onClose)
            d.kind == "comic" -> ComicReader(book, d, onClose)
            else -> Unsupported(d.message, onClose)
        }
    }
}

@Composable
fun Unsupported(msg: String, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Bg).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Filled.HelpOutline, null, tint = Color.White, modifier = Modifier.size(44.dp))
        Text(msg, color = Color.White, modifier = Modifier.padding(16.dp))
        Button(onClose) { Text("Close") }
    }
}

fun jsq(s: String): String = JSONArray(listOf(s)).toString().removePrefix("[").removeSuffix("]")

const val LIBRA_JS = """
window.libra = {
  style: function(css){ var s=document.getElementById('libra-style'); if(!s){ s=document.createElement('style'); s.id='libra-style'; (document.head||document.documentElement).appendChild(s);} s.textContent=css; },
  frac: function(){ var h=document.documentElement.scrollHeight-window.innerHeight; return h>0 ? window.scrollY/h : 0; },
  go: function(f){ var h=document.documentElement.scrollHeight-window.innerHeight; window.scrollTo(0, f*h); },
  mark: function(t, cls, scroll){
    if(!t) return false;
    var w=document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
    var n; while((n=w.nextNode())){
      var i=n.nodeValue.indexOf(t);
      if(i<0){ i=n.nodeValue.toLowerCase().indexOf(t.toLowerCase()); }
      if(i>=0){ var r=document.createRange(); r.setStart(n,i); r.setEnd(n,i+t.length); var m=document.createElement('mark'); m.className=cls; r.surroundContents(m); if(scroll){ m.scrollIntoView({block:'center'}); } return true; }
    }
    if(scroll && window.find){ return window.find(t); }
    return false;
  },
  selection: function(){ return window.getSelection().toString(); },
  text: function(){ return document.body.innerText; }
};
var libraT=null;
window.addEventListener('scroll', function(){ if(libraT) return; libraT=setTimeout(function(){ libraT=null; LibraBridge.onScroll(window.libra.frac()); }, 400); });
"""

fun readerCss(size: Int, theme: String, font: String, rtl: Boolean): String {
    val (bg, fg, link) = when (theme) { "sepia" -> Triple("#f4ecd8", "#3b2f2f", "#7a4b2a"); "light" -> Triple("#ffffff", "#141414", "#3355aa"); else -> Triple("#101012", "#e8e8ea", "#a9c4ff") }
    val family = if (font == "sans") "sans-serif" else "Georgia, 'Noto Serif', serif"
    return "html,body{background:$bg !important;color:$fg !important;} body{font-family:$family !important;font-size:$size% !important;line-height:1.65 !important;padding:18px 20px 120px 20px !important;margin:0 !important;${if (rtl) "direction:rtl;text-align:right;" else ""}word-wrap:break-word;}" +
        " p,div,span,li,td{color:inherit !important;background:transparent !important;} a{color:$link !important;} img,svg{max-width:100% !important;height:auto !important;}" +
        " mark.libra-hl{background:#ffd54a66;color:inherit;} mark.libra-find{background:#7fb2ff88;color:inherit;} pre{white-space:pre-wrap;}"
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun FlowReader(book0: LibraryBook, doc: BookDocument, req: ReadRequest, onClose: () -> Unit) {
    val dir = LibraryStore.preparedDir(book0)
    val book = LibraryStore.book(book0.id) ?: book0
    val rtl = doc.rtl || book.isRtl
    var chapter by remember { mutableIntStateOf((req.chapter ?: book0.chapter).coerceIn(0, doc.chapters.size - 1)) }
    var fraction by remember { mutableDoubleStateOf(0.0) }
    var pendingFraction by remember { mutableStateOf<Double?>(if (req.chapter == null) book0.fraction else null) }
    var pendingFind by remember { mutableStateOf(req.find) }
    var fontSize by remember { mutableIntStateOf(LibraryStore.pref("fontSize", 110)) }
    var theme by remember { mutableStateOf(LibraryStore.prefStr("readerTheme", "dark")) }
    var font by remember { mutableStateOf(LibraryStore.prefStr("readerFont", "serif")) }
    var panel by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }
    val scope = rememberCoroutineScope()
    val progress = (chapter + fraction) / maxOf(doc.chapters.size, 1)

    fun save() { val c = chapter; val f = fraction; val p = progress; LibraryStore.update(book.id) { it.copy(chapter = c, fraction = f, progress = p, lastOpened = System.currentTimeMillis()) } }
    fun restyle() { web?.evaluateJavascript("libra.style(${jsq(readerCss(fontSize, theme, font, rtl))})", null) }
    fun loaded() {
        val w = web ?: return
        w.evaluateJavascript(LIBRA_JS, null)
        restyle()
        LibraryStore.book(book.id)?.highlights?.filter { it.chapter == chapter }?.forEach { w.evaluateJavascript("libra.mark(${jsq(it.text)}, 'libra-hl', false)", null) }
        val f = pendingFind
        if (f != null) { pendingFind = null; w.postDelayed({ w.evaluateJavascript("libra.mark(${jsq(f)}, 'libra-find', true)", null) }, 300) }
        else pendingFraction?.let { pf -> pendingFraction = null; w.postDelayed({ w.evaluateJavascript("libra.go($pf)", null) }, 250) }
    }
    fun go(c: Int) { if (c in doc.chapters.indices && c != chapter) { Speech.stop(); chapter = c; fraction = 0.0; pendingFraction = 0.0; save() } }
    fun flash(s: String) { toast = s; scope.launch { kotlinx.coroutines.delay(1600); toast = null } }

    val url = "file://" + File(dir, doc.chapters[chapter].path).absolutePath
    val bg = when (theme) { "sepia" -> Color(0xFFF4ECD8); "light" -> Color.White; else -> Color(0xFF101012) }

    Column(Modifier.fillMaxSize().background(bg)) {
        Row(Modifier.fillMaxWidth().background(Bg).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ save(); onClose() }) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            Text(doc.chapters[chapter].title, color = Color.White, maxLines = 1, fontSize = 14.sp, modifier = Modifier.weight(1f))
            IconButton({ panel = "search" }) { Icon(Icons.Filled.Search, "Search", tint = Color.White) }
            IconButton({ panel = "toc" }) { Icon(Icons.AutoMirrored.Filled.List, "Contents", tint = Color.White) }
            IconButton({ panel = "style" }) { Icon(Icons.Filled.FormatSize, "Text", tint = Color.White) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Add bookmark") }, onClick = {
                        menu = false; val c = chapter; val f = fraction
                        LibraryStore.update(book.id) { it.copy(bookmarks = it.bookmarks + Bookmark(c, f, "${doc.chapters[c].title} · ${(f * 100).toInt()}%")) }; flash("Bookmarked")
                    })
                    DropdownMenuItem(text = { Text("Highlight selection") }, onClick = {
                        menu = false
                        web?.evaluateJavascript("libra.selection()") { r ->
                            val t = try { JSONArray("[$r]").getString(0).trim() } catch (e: Exception) { "" }
                            if (t.isEmpty()) flash("Select some text first") else {
                                val c = chapter
                                LibraryStore.update(book.id) { it.copy(highlights = it.highlights + Highlight(c, t.take(1000))) }
                                web?.evaluateJavascript("libra.mark(${jsq(t)}, 'libra-hl', false)", null); flash("Highlighted")
                            }
                        }
                    })
                    DropdownMenuItem(text = { Text("Bookmarks & highlights") }, onClick = { menu = false; panel = "marks" })
                    DropdownMenuItem(text = { Text(if (Speech.speaking) "Stop reading aloud" else "Read aloud") }, onClick = {
                        menu = false
                        if (Speech.speaking) Speech.stop() else web?.evaluateJavascript("libra.text()") { r ->
                            val t = try { JSONArray("[$r]").getString(0) } catch (e: Exception) { "" }
                            if (t.isNotEmpty()) Speech.speak(t.substring((t.length * fraction * 0.98).toInt().coerceIn(0, t.length - 1)))
                        }
                    })
                    DropdownMenuItem(text = { Text("Summarize / ask this book") }, onClick = { menu = false; panel = "mine" })
                }
            }
        }
        Box(Modifier.weight(1f)) {
            AndroidView(factory = { c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = true
                    @Suppress("DEPRECATION")
                    settings.allowFileAccessFromFileURLs = true
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    addJavascriptInterface(object {
                        @JavascriptInterface fun onScroll(f: Double) { post { fraction = f.coerceIn(0.0, 1.0); save() } }
                    }, "LibraBridge")
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, u: String) { loaded() }
                        override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                            val s = r.url.scheme
                            if (s == "http" || s == "https") { c.startActivity(Intent(Intent.ACTION_VIEW, r.url)); return true }
                            return false
                        }
                    }
                    web = this
                    loadUrl(url)
                }
            }, update = { w -> if (w.url != url) w.loadUrl(url) }, modifier = Modifier.fillMaxSize())
            toast?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(12.dp).background(Card).padding(10.dp)) }
        }
        Row(Modifier.fillMaxWidth().background(Bg), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ go(chapter + if (rtl) 1 else -1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous", tint = Color.White) }
            Text("${chapter + 1} / ${doc.chapters.size} · ${(progress * 100).toInt()}%", color = Dim, fontSize = 12.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton({ go(chapter + if (rtl) -1 else 1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next", tint = Color.White) }
        }
    }
    LaunchedEffect(fontSize, theme, font) { restyle() }

    when (panel) {
        "toc" -> Panel("Contents", { panel = null }) {
            LazyColumn { itemsIndexed(doc.toc) { _, t ->
                Text(t.title.ifEmpty { "Section ${t.chapter + 1}" }, color = if (t.chapter == chapter) Color.White else Dim,
                    modifier = Modifier.fillMaxWidth().clickable { go(t.chapter); panel = null }.padding(14.dp))
            } }
        }
        "style" -> Panel("Text", { panel = null }) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ fontSize = maxOf(70, fontSize - 10); LibraryStore.setPref("fontSize", fontSize) }) { Icon(Icons.Filled.TextDecrease, null, tint = Color.White) }
                    Text("$fontSize%", color = Color.White, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    IconButton({ fontSize = minOf(240, fontSize + 10); LibraryStore.setPref("fontSize", fontSize) }) { Icon(Icons.Filled.TextIncrease, null, tint = Color.White) }
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("dark" to "Dark", "sepia" to "Sepia", "light" to "Light").forEachIndexed { i, (k, l) ->
                        SegmentedButton(theme == k, { theme = k; LibraryStore.setPrefStr("readerTheme", k) }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
                    }
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("serif" to "Serif", "sans" to "Sans").forEachIndexed { i, (k, l) ->
                        SegmentedButton(font == k, { font = k; LibraryStore.setPrefStr("readerFont", k) }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
                    }
                }
            }
        }
        "marks" -> Panel("Marks", { panel = null }) {
            MarksList(book.id, doc.chapters.map { it.title }) { c, f, text ->
                panel = null
                if (text != null) pendingFind = text else pendingFraction = f
                if (c == chapter) loaded() else chapter = c
            }
        }
        "search" -> Panel("Search in book", { panel = null }) {
            BookSearch(book) { hit, term -> panel = null; pendingFind = term; if (hit.chapter == chapter) loaded() else chapter = hit.chapter }
        }
        "mine" -> Panel("Deep mine", { panel = null }) { BookMineScreen(book) { panel = null } }
    }
}

@Composable
fun Panel(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    androidx.activity.compose.BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            Text(title, color = Color.White, fontSize = 18.sp)
        }
        content()
    }
}

@Composable
fun MarksList(bookId: String, titles: List<String>, jump: (Int, Double, String?) -> Unit) {
    val b = LibraryStore.book(bookId) ?: return
    LazyColumn(Modifier.padding(horizontal = 12.dp)) {
        item { Text("Bookmarks", color = Dim, modifier = Modifier.padding(8.dp)) }
        if (b.bookmarks.isEmpty()) item { Text("No bookmarks yet", color = Dim, modifier = Modifier.padding(8.dp)) }
        itemsIndexed(b.bookmarks) { i, m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.label, color = Color.White, modifier = Modifier.weight(1f).clickable { jump(m.chapter, m.fraction, null) }.padding(10.dp))
                IconButton({ LibraryStore.update(bookId) { it.copy(bookmarks = it.bookmarks.filterIndexed { j, _ -> j != i }) } }) { Icon(Icons.Filled.Delete, null, tint = Dim) }
            }
        }
        item { Text("Highlights", color = Dim, modifier = Modifier.padding(8.dp)) }
        if (b.highlights.isEmpty()) item { Text("Select text, then ⋮ › Highlight selection", color = Dim, modifier = Modifier.padding(8.dp)) }
        itemsIndexed(b.highlights) { i, h ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { jump(h.chapter, 0.0, h.text) }.padding(10.dp)) {
                    Text(h.text, color = Color.White, maxLines = 4)
                    Text(titles.getOrElse(h.chapter) { "Page ${h.chapter + 1}" }, color = Dim, fontSize = 12.sp)
                }
                IconButton({ LibraryStore.update(bookId) { it.copy(highlights = it.highlights.filterIndexed { j, _ -> j != i }) } }) { Icon(Icons.Filled.Delete, null, tint = Dim) }
            }
        }
    }
}

@Composable
fun BookSearch(book: LibraryBook, jump: (DeepMine.Hit, String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<DeepMine.Hit>>(emptyList()) }
    val scope = rememberCoroutineScope()
    Column {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(12.dp), singleLine = true, placeholder = { Text("Search in this book") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { val query = q; scope.launch { hits = withContext(Dispatchers.Default) { DeepMine.search(query, listOf(book)) } } }))
        LazyColumn { items(hits) { h ->
            Column(Modifier.fillMaxWidth().clickable { jump(h, q) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(h.chapterTitle, color = Dim, fontSize = 12.sp); Text(h.snippet, color = Color.White, maxLines = 4)
            }
        } }
    }
}

// MARK: PDF (platform PdfRenderer; text for search and read-aloud comes from the deep-mine index)

@Composable
fun PdfReader(book: LibraryBook, req: ReadRequest, onClose: () -> Unit) {
    val file = LibraryStore.file(book)
    val renderer = remember(book.id) {
        try { PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) } catch (e: Exception) { null }
    }
    DisposableEffect(renderer) { onDispose { try { renderer?.close() } catch (_: Exception) {} } }
    if (renderer == null) { Unsupported("This PDF couldn't be opened (it may be password-protected).", onClose); return }
    val count = renderer.pageCount
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (req.chapter ?: book.page).coerceIn(0, maxOf(0, count - 1)))
    val scope = rememberCoroutineScope()
    var panel by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val widthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val page = state.firstVisibleItemIndex
    LaunchedEffect(page) { val p = page; LibraryStore.update(book.id) { it.copy(page = p, chapter = p, progress = (p + 1.0) / maxOf(count, 1), lastOpened = System.currentTimeMillis()) } }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            Text(book.title, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
            IconButton({ panel = "search" }) { Icon(Icons.Filled.Search, "Search", tint = Color.White) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Bookmark this page") }, onClick = { menu = false; val p = page; LibraryStore.update(book.id) { it.copy(bookmarks = it.bookmarks + Bookmark(p, 0.0, "Page ${p + 1}")) } })
                    DropdownMenuItem(text = { Text("Bookmarks") }, onClick = { menu = false; panel = "marks" })
                    DropdownMenuItem(text = { Text(if (Speech.speaking) "Stop reading aloud" else "Read this page aloud") }, onClick = {
                        menu = false; if (Speech.speaking) Speech.stop() else DeepMine.units(book.id).getOrNull(page)?.text?.let { if (it.isNotBlank()) Speech.speak(it) }
                    })
                    DropdownMenuItem(text = { Text("Summarize / ask this book") }, onClick = { menu = false; panel = "mine" })
                }
            }
        }
        LazyColumn(state = state, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(count) { i -> PdfPage(renderer, i, widthPx) }
        }
        Text("Page ${page + 1} of $count · ${((page + 1) * 100 / maxOf(count, 1))}%", color = Dim, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(6.dp))
    }
    when (panel) {
        "search" -> Panel("Search in book", { panel = null }) { BookSearch(book) { h, _ -> panel = null; scope.launch { state.scrollToItem(h.chapter) } } }
        "marks" -> Panel("Bookmarks", { panel = null }) { MarksList(book.id, emptyList()) { c, _, _ -> panel = null; scope.launch { state.scrollToItem(c) } } }
        "mine" -> Panel("Deep mine", { panel = null }) { BookMineScreen(book) { panel = null } }
    }
}

private val pdfLock = Any()

@Composable
fun PdfPage(r: PdfRenderer, index: Int, widthPx: Int) {
    var bmp by remember(index) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(index) {
        bmp = withContext(Dispatchers.IO) {
            synchronized(pdfLock) {
                try {
                    r.openPage(index).use { p ->
                        val w = minOf(widthPx, 1600); val h = (w.toFloat() * p.height / p.width).toInt()
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                            b.eraseColor(android.graphics.Color.WHITE)
                            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                } catch (e: Exception) { null }
            }
        }
    }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), "Page ${index + 1}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
    else Box(Modifier.fillMaxWidth().aspectRatio(0.7f).background(Card))
}

// MARK: Comics (CBZ)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ComicReader(book: LibraryBook, doc: BookDocument, onClose: () -> Unit) {
    val dir = LibraryStore.preparedDir(book)
    val pager = rememberPagerState(initialPage = book.page.coerceIn(0, maxOf(0, doc.images.size - 1))) { doc.images.size }
    LaunchedEffect(pager.currentPage) { val p = pager.currentPage; LibraryStore.update(book.id) { it.copy(page = p, progress = (p + 1.0) / doc.images.size, lastOpened = System.currentTimeMillis()) } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CompositionLocalProvider(LocalLayoutDirection provides if (book.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                val bmp = remember(i) { BitmapFactory.decodeFile(File(dir, doc.images[i]).absolutePath) }
                if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            Text("${pager.currentPage + 1} / ${doc.images.size}", color = Color.White)
        }
    }
}
