package com.johnsaad.libra

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.drawToBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

fun pagedJs(rtl: Boolean) = """
window.addEventListener('scroll', function(){ if(window.scrollX||window.scrollY){ window.scrollTo(0,0); } });
window.libraRTL = $rtl;
window.libra = {
  style: function(css){ var s=document.getElementById('libra-style'); if(!s){ s=document.createElement('style'); s.id='libra-style'; (document.head||document.documentElement).appendChild(s);} s.textContent=css; },
  endMarker: function(){ var e=document.getElementById('libra-end'); if(!e){ e=document.createElement('span'); e.id='libra-end'; e.style.display='inline-block'; e.style.width='1px'; e.style.height='1px'; document.body.appendChild(e);} return e; },
  xOf: function(r){ var w=window.innerWidth; return window.libraRTL ? (w - r.right) : r.left; },
  count: function(){ var b=document.body; var t=b.style.transform; b.style.transform='none'; var r=window.libra.endMarker().getBoundingClientRect(); var x=window.libra.xOf(r); b.style.transform=t; return Math.max(1, Math.floor((x+1)/window.innerWidth)+1); },
  go: function(p){ var w=window.innerWidth; document.body.style.transform='translate3d(' + (window.libraRTL ? p*w : -p*w) + 'px,0,0)'; },
  pageOf: function(el){ var b=document.body; var t=b.style.transform; b.style.transform='none'; var r=el.getBoundingClientRect(); var x=window.libra.xOf(r); b.style.transform=t; return Math.max(0, Math.floor((x+1)/window.innerWidth)); },
  mark: function(t, cls){ if(!t) return -1; var w=document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null); var n;
    while((n=w.nextNode())){ var i=n.nodeValue.indexOf(t); if(i<0){ i=n.nodeValue.toLowerCase().indexOf(t.toLowerCase()); }
      if(i>=0){ var r=document.createRange(); r.setStart(n,i); r.setEnd(n,Math.min(n.nodeValue.length,i+t.length)); var m=document.createElement('mark'); m.className=cls; try{ r.surroundContents(m);}catch(e){ return -1; } return window.libra.pageOf(m); } }
    return -1; },
  selection: function(){ return window.getSelection().toString(); },
  clearSelection: function(){ window.getSelection().removeAllRanges(); },
  pageText: function(){ var w=window.innerWidth, h=window.innerHeight; var a=document.caretRangeFromPoint(window.libraRTL?w-3:3,3), b=document.caretRangeFromPoint(window.libraRTL?3:w-3,h-3);
    if(!a||!b) return document.body.innerText.slice(0,4000); var r=document.createRange(); try{ r.setStart(a.startContainer,a.startOffset); r.setEnd(b.endContainer,b.endOffset);}catch(e){ return ''; } return r.toString(); },
  text: function(){ return document.body.innerText; }
};
document.addEventListener('selectionchange', function(){ var s=window.getSelection(); LibraBridge.onSel(!!(s && s.toString().length)); });
"""

/** WebView whose text-selection menu gets Highlight · Note · Translate · Share quote next to Copy. */
class LibraWebView(ctx: Context) : WebView(ctx) {
    var onSelectionAction: ((String, String) -> Unit)? = null   // action, selected text
    /** 1.3: in page mode the view itself never scrolls (selecting near an edge used to slide half of the next page in). */
    var lockScroll = false
    var onResized: (() -> Unit)? = null
    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (lockScroll && (l != 0 || t != 0)) scrollTo(0, 0)
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (ow > 0 && oh > 0 && (w != ow || h != oh)) post { onResized?.invoke() }
    }
    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? = super.startActionMode(Wrap(callback), type)
    override fun startActionMode(callback: ActionMode.Callback): ActionMode? = super.startActionMode(Wrap(callback))
    private inner class Wrap(val base: ActionMode.Callback) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            val r = base.onCreateActionMode(mode, menu)
            if (onSelectionAction != null) {
                menu.add(Menu.NONE, 9001, 0, "Highlight"); menu.add(Menu.NONE, 9002, 1, "Note")
                menu.add(Menu.NONE, 9005, 0, "Define"); menu.add(Menu.NONE, 9003, 2, "Translate"); menu.add(Menu.NONE, 9004, 3, "Share quote")
            }
            return r
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = base.onPrepareActionMode(mode, menu)
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            val act = when (item.itemId) { 9001 -> "highlight"; 9002 -> "note"; 9003 -> "translate"; 9004 -> "share"; 9005 -> "define"; else -> null }
                ?: return base.onActionItemClicked(mode, item)
            evaluateJavascript("window.getSelection().toString()") { r ->
                val t = try { JSONArray("[$r]").getString(0).trim() } catch (e: Exception) { "" }
                if (t.isNotEmpty()) onSelectionAction?.invoke(act, t)
            }
            mode.finish(); return true
        }
        override fun onDestroyActionMode(mode: ActionMode) = base.onDestroyActionMode(mode)
        override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
            if (base is ActionMode.Callback2) base.onGetContentRect(mode, view, outRect) else super.onGetContentRect(mode, view, outRect)
        }
    }
}

/** The page container: header (chapter title), the paginated web view, footer (page number · pages left). Captured whole for page turns. */
class PageFrame(ctx: Context) : FrameLayout(ctx) {
    val web = LibraWebView(ctx)
    val header = TextView(ctx)
    val footerCenter = TextView(ctx)
    val footerSide = TextView(ctx)
    private val gutter = View(ctx)
    /** 1.3 paper feel: theme colour with a faint grain, and a shadow along the spine. */
    fun applyPaper(bg: Long, themeKey: String, grain: Boolean, rtl: Boolean) {
        background = Paper.background(bg, themeKey, grain)
        gutter.background = Paper.gutter(onLeft = !rtl, dark = Paper.isDark(bg))
        gutter.visibility = if (grain) View.VISIBLE else View.GONE
        gutter.layoutParams = LayoutParams((22 * resources.displayMetrics.density).toInt(), ViewGroup.LayoutParams.MATCH_PARENT).apply { gravity = if (rtl) Gravity.END else Gravity.START }
    }
    init {
        addView(gutter)
        addView(web)
        for (t in listOf(header, footerCenter, footerSide)) { t.textSize = 11f; t.maxLines = 1; t.ellipsize = android.text.TextUtils.TruncateAt.END; t.setTypeface(android.graphics.Typeface.SERIF, android.graphics.Typeface.ITALIC); addView(t) }
        header.gravity = Gravity.CENTER
        footerCenter.gravity = Gravity.CENTER
    }
    fun layoutFor(marginsFactor: Float, rtl: Boolean, insetTop: Int, insetBottom: Int) {
        val d = resources.displayMetrics.density
        val h = ((if (width > 1400) 40 else 26) * marginsFactor * d).toInt()
        // Margins like a printed page: a little more at the foot than at the head.
        val top = insetTop + (34 * d).toInt(); val bottom = insetBottom + (38 * d).toInt()
        web.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { setMargins(h, top, h, bottom) }
        header.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (18 * d).toInt()).apply { setMargins(h, insetTop + (8 * d).toInt(), h, 0); gravity = Gravity.TOP }
        footerCenter.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (18 * d).toInt()).apply { setMargins(h, 0, h, insetBottom + (8 * d).toInt()); gravity = Gravity.BOTTOM }
        footerSide.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (18 * d).toInt()).apply { setMargins(h, 0, h, insetBottom + (8 * d).toInt()); gravity = Gravity.BOTTOM }
        footerSide.gravity = if (rtl) Gravity.START or Gravity.CENTER_VERTICAL else Gravity.END or Gravity.CENTER_VERTICAL
        requestLayout()
    }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun FlowReader(book0: LibraryBook, doc: BookDocument, req: ReadRequest, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val rootView = LocalView.current
    val dir = LibraryStore.preparedDir(book0)
    val book = LibraryStore.book(book0.id) ?: book0
    val rtl = doc.rtl || book.isRtl
    val scope = rememberCoroutineScope()
    val cfg = LocalConfiguration.current
    var style by remember { mutableStateOf(ReaderStyle.load()) }
    val theme = ReaderCSS.theme(style)
    val twoCols = style.multipleColumns && cfg.screenWidthDp >= 700 && cfg.screenWidthDp > cfg.screenHeightDp
    var chapter by remember { mutableIntStateOf((req.chapter ?: book0.chapter).coerceIn(0, doc.chapters.size - 1)) }
    var page by remember { mutableIntStateOf(0) }
    var count by remember { mutableStateOf<Int?>(null) }
    var loadedChapter by remember { mutableIntStateOf(-1) }
    var pendingFraction by remember { mutableStateOf<Double?>(if (req.chapter == null) book0.fraction else null) }
    var pendingFind by remember { mutableStateOf(req.find) }
    var chrome by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var translateText by remember { mutableStateOf<String?>(null) }
    var noteFor by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var noteDraft by remember { mutableStateOf("") }
    var selection by remember { mutableStateOf(false) }
    var leftDrawer by remember { mutableStateOf(false) }
    var rightDrawer by remember { mutableStateOf(false) }
    var lookupText by remember { mutableStateOf<String?>(null) }
    var freeze by remember { mutableStateOf<Bitmap?>(null) }
    var frame by remember { mutableStateOf<PageFrame?>(null) }
    var origin by remember { mutableStateOf(0 to 0) }
    var target by remember { mutableStateOf(0 to 0) }
    var paginated by remember { mutableStateOf<CompletableDeferred<Int>?>(null) }
    val counts = remember { mutableStateMapOf<Int, Int>() }
    // 1.3 clipped-page fix: the reader draws edge to edge, so showing/hiding the bars no longer resizes the page, and the page margins use
    // the bars' size whether they are showing or not (they used to be measured once, sometimes as 0 with the bars hidden).
    val (insetTop, insetBottom) = rememberStableBarInsets()

    fun css() = ReaderCSS.css(style, rtl, paged = style.turn != "scroll").let {
        if (twoCols && style.turn != "scroll") it + "body{column-width:calc(50vw - 28px) !important;column-gap:28px !important;}" else it
    }
    fun flash(s: String) { toast = s; scope.launch { delay(1400); toast = null } }
    fun save(c: Int, f: Double) { val p = (c + f) / maxOf(doc.chapters.size, 1); LibraryStore.update(book.id) { it.copy(chapter = c, fraction = f, progress = p, lastOpened = System.currentTimeMillis()) } }
    fun labels() {
        val f = frame ?: return
        val n = count
        f.header.text = doc.chapters.getOrNull(chapter)?.title?.ifEmpty { book.title } ?: ""
        if (n == null || style.turn == "scroll") { f.footerCenter.text = ""; f.footerSide.text = ""; return }
        var abs: Int? = 0
        for (c in 0 until chapter) { val x = counts[c]; if (x == null) { abs = null; break } else abs = abs!! + x }
        f.footerCenter.text = (abs?.let { it + page + 1 } ?: (page + 1)).toString()
        val left = n - page - 1
        f.footerSide.text = when (left) { 0 -> ""; 1 -> "1 page left"; else -> "$left pages left" }
    }
    fun js(s: String, done: ((String) -> Unit)? = null) { frame?.web?.evaluateJavascript(s) { r -> done?.invoke(r ?: "") } }
    suspend fun jsAwait(s: String): String = suspendCoroutine { c -> frame?.web?.evaluateJavascript(s) { r -> c.resume(r ?: "") } ?: c.resume("") }
    suspend fun settled() {
        val w = frame?.web ?: return
        withTimeoutOrNull(600) { suspendCoroutine<Unit> { c -> w.postVisualStateCallback(System.nanoTime(), object : WebView.VisualStateCallback() { override fun onComplete(id: Long) { c.resume(Unit) } }) } }
        delay(24)
    }
    /** The page view changed size: count the pages again and stay at the same place, without reloading the chapter. */
    fun repaginate() {
        if (style.turn == "scroll" || loadedChapter < 0) return
        val n0 = count ?: return
        val frac = page.toDouble() / n0
        scope.launch {
            delay(60)
            js("libra.style(${jsq(css())})")
            val n = jsAwait("libra.count()").toDoubleOrNull()?.toInt()?.coerceAtLeast(1) ?: return@launch
            counts.clear(); counts[chapter] = n; count = n
            page = (n * frac).toInt().coerceIn(0, n - 1)
            js("libra.go($page)")
            labels()
        }
    }
    fun define(t: String) { if (WordLookup.isWordLike(t)) lookupText = t else translateText = t }
    fun applyHighlights() { LibraryStore.book(book.id)?.highlights?.filter { it.chapter == chapter }?.forEach { js("libra.mark(${jsq(it.text)}, 'libra-hl')") } }

    /** After a chapter loads: style, count pages, place the page. */
    fun onLoaded() {
        val w = frame?.web ?: return
        w.evaluateJavascript(pagedJs(rtl) + LIBRA_SCROLL_JS, null)
        js("libra.style(${jsq(css())})")
        if (style.turn == "scroll") {
            applyHighlights()
            pendingFind?.let { f -> pendingFind = null; w.postDelayed({ js("var m=libra.mark(${jsq(f)}, 'libra-find'); var e=document.querySelector('mark.libra-find'); if(e) e.scrollIntoView({block:'center'});") }, 300) }
                ?: pendingFraction?.let { pf -> pendingFraction = null; w.postDelayed({ js("libraScroll.go($pf)") }, 250) }
            count = 1; loadedChapter = chapter; paginated?.complete(1); return
        }
        scope.launch {
            delay(60)
            val n = jsAwait("libra.count()").toDoubleOrNull()?.toInt()?.coerceAtLeast(1) ?: 1
            count = n; counts[chapter] = n; loadedChapter = chapter
            applyHighlights()
            val f = pendingFind
            if (f != null) { pendingFind = null; val p = jsAwait("libra.mark(${jsq(f)}, 'libra-find')").toIntOrNull() ?: -1; if (p >= 0) page = p }
            pendingFraction?.let { pf -> pendingFraction = null; page = (n * pf).toInt() }
            if (page < 0 || page >= n) page = if (page < 0) n - 1 else n - 1
            js("libra.go($page)")
            labels()
            paginated?.complete(n)
            save(chapter, page.toDouble() / n)
        }
    }
    suspend fun goTo(c: Int, p: Int) {
        if (c != loadedChapter) {
            val d = CompletableDeferred<Int>(); paginated = d
            chapter = c; page = p
            frame?.web?.loadUrl("file://" + File(dir, doc.chapters[c].path).absolutePath)
            withTimeoutOrNull(4000) { d.await() }
        } else {
            page = if (p < 0) (count ?: 1) - 1 else p
            js("libra.go($page)")
            labels()
        }
        settled()
    }
    fun neighbour(forward: Boolean): Pair<Int, Int>? {
        val n = count ?: return null
        return if (forward) { if (page + 1 < n) chapter to page + 1 else if (chapter + 1 < doc.chapters.size) chapter + 1 to 0 else null }
        else { if (page > 0) chapter to page - 1 else if (chapter > 0) chapter - 1 to -1 else null }
    }
    fun jump(c: Int, find: String? = null, fraction: Double? = null) {
        pendingFind = find; pendingFraction = fraction
        if (c == loadedChapter) { loadedChapter = -1 }
        chapter = c; page = 0
        frame?.web?.loadUrl("file://" + File(dir, doc.chapters[c].path).absolutePath)
    }
    fun addHighlight(c: Int, t: String, note: String = "") {
        LibraryStore.update(book.id) { it.copy(highlights = it.highlights + Highlight(c, t.take(1000), note)) }
        js("libra.mark(${jsq(t)}, 'libra-hl'); libra.clearSelection()")
        flash(if (note.isEmpty()) "Highlighted" else "Note saved")
    }

    LaunchedEffect(chrome) {
        val w = activity?.window ?: return@LaunchedEffect
        val c = WindowCompat.getInsetsController(w, rootView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (chrome) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }
    ReaderImmersive()
    DisposableEffect(Unit) {
        ReaderWindow.apply(activity, style)
        onDispose {
            count?.let { save(chapter, page.toDouble() / it) }
            ReaderWindow.release(activity)
        }
    }
    LaunchedEffect(style.lockBrightness, style.brightness) { ReaderWindow.apply(activity, style) }
    LaunchedEffect(insetTop, insetBottom) { frame?.layoutFor(style.margins, rtl, insetTop, insetBottom) }
    LaunchedEffect(style, twoCols) {
        val f = frame ?: return@LaunchedEffect
        f.applyPaper(theme.bg, theme.key, style.paperTexture, rtl)
        f.web.lockScroll = style.turn != "scroll"
        listOf(f.header, f.footerCenter, f.footerSide).forEach { it.setTextColor(theme.dim.toInt()) }
        f.layoutFor(style.margins, rtl, insetTop, insetBottom)
        // Keep the place: reload at the same fraction of the chapter.
        val n = count
        if (loadedChapter >= 0 && n != null) { pendingFraction = page.toDouble() / n; jump(chapter, fraction = pendingFraction) }
    }

    Box(Modifier.fillMaxSize().background(Color(theme.bg))) {
        PageTurner(
            style = if (style.turn == "scroll") "scroll" else style.turn, rtl = rtl, blocked = { selection || panel != null }, pageColor = theme.bg.toInt(),
            prepare = { forward ->
                val f = frame
                val tgt = neighbour(forward)
                if (f == null || tgt == null || f.width == 0) null else {
                    val front = f.drawToBitmap()
                    freeze = front
                    origin = chapter to page; target = tgt
                    goTo(tgt.first, tgt.second)
                    front to f.drawToBitmap()
                }
            },
            commit = { _ -> freeze = null; if (style.pageSound) PageSound.play(); count?.let { save(chapter, page.toDouble() / it) } },
            cancel = { _ -> scope.launch { goTo(origin.first, origin.second); freeze = null } },
            onCenterTap = { chrome = !chrome },
            modifier = Modifier.fillMaxSize()
        ) {
            AndroidView(factory = { c ->
                PageFrame(c).apply {
                    applyPaper(theme.bg, theme.key, style.paperTexture, rtl)
                    web.lockScroll = style.turn != "scroll"
                    web.onResized = { repaginate() }
                    listOf(header, footerCenter, footerSide).forEach { it.setTextColor(theme.dim.toInt()) }
                    web.settings.javaScriptEnabled = true
                    web.settings.allowFileAccess = true
                    @Suppress("DEPRECATION") web.settings.allowFileAccessFromFileURLs = true
                    @Suppress("DEPRECATION") web.settings.allowUniversalAccessFromFileURLs = true
                    web.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    web.isVerticalScrollBarEnabled = style.turn == "scroll"
                    web.isHorizontalScrollBarEnabled = false
                    web.overScrollMode = View.OVER_SCROLL_NEVER
                    web.addJavascriptInterface(object {
                        @JavascriptInterface fun onSel(b: Boolean) { web.post { selection = b } }
                        @JavascriptInterface fun onScroll(f: Double) { web.post { if (style.turn == "scroll") save(chapter, f.coerceIn(0.0, 1.0)) } }
                    }, "LibraBridge")
                    web.onSelectionAction = { act, t ->
                        when (act) {
                            "highlight" -> addHighlight(chapter, t)
                            "note" -> { noteFor = chapter to t; noteDraft = "" }
                            "translate" -> define(t)
                            "define" -> define(t)
                            "share" -> Share.quote(c, t, book.title, book.author)
                        }
                    }
                    web.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, u: String) { onLoaded() }
                        override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                            val s = r.url.scheme
                            if (s == "http" || s == "https") { c.startActivity(Intent(Intent.ACTION_VIEW, r.url)); return true }
                            val path = r.url.path ?: return false
                            val i = doc.chapters.indexOfFirst { path.endsWith(it.path.substringBefore("#")) }
                            if (i >= 0) { jump(i); return true }
                            return false
                        }
                    }
                    layoutFor(style.margins, rtl, insetTop, insetBottom)
                    frame = this
                    web.loadUrl("file://" + File(dir, doc.chapters[chapter].path).absolutePath)
                }
            }, modifier = Modifier.fillMaxSize())
            freeze?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        }

        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.fillMaxWidth().background(Color(0xF2141416)).statusBarsPadding().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                IconButton({ chrome = false; leftDrawer = true }) { Icon(Icons.AutoMirrored.Filled.List, "Contents", tint = Color.White) }
                Text(book.title, color = Color.White, maxLines = 1, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton({ chrome = false; rightDrawer = true }) { Icon(Icons.Filled.CollectionsBookmark, "Library drawer", tint = Color.White) }
                IconButton({ panel = "style" }) { Text("Aa", color = Color.White, fontWeight = FontWeight.Bold) }
                IconButton({ panel = "search" }) { Icon(Icons.Filled.Search, "Search", tint = Color.White) }
                IconButton({
                    val c = chapter; val fr = count?.let { page.toDouble() / it } ?: 0.0
                    LibraryStore.update(book.id) { it.copy(bookmarks = it.bookmarks + Bookmark(c, fr, "${doc.chapters[c].title} · ${(fr * 100).toInt()}%")) }
                    rootView.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM); flash("Bookmarked")
                }) { Icon(Icons.Filled.BookmarkBorder, "Bookmark", tint = Color.White) }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Go to Library") }, onClick = { menu = false; exitReaderTo(2) })
                        DropdownMenuItem(text = { Text("Go to Search") }, onClick = { menu = false; exitReaderTo(1) })
                        DropdownMenuItem(text = { Text("Bookmarks & highlights") }, onClick = { menu = false; panel = "marks" })
                        DropdownMenuItem(text = { Text("Translate page") }, onClick = { menu = false; js(if (style.turn == "scroll") "document.body.innerText.slice(0,3000)" else "libra.pageText()") { r ->
                            val t = try { JSONArray("[$r]").getString(0) } catch (e: Exception) { "" }; if (t.isNotBlank()) translateText = t.take(3000) } })
                        DropdownMenuItem(text = { Text(if (Speech.speaking) "Stop reading aloud" else "Read aloud") }, onClick = { menu = false
                            if (Speech.speaking) Speech.stop() else js("libra.text()") { r -> val t = try { JSONArray("[$r]").getString(0) } catch (e: Exception) { "" }; if (t.isNotEmpty()) Speech.speak(t) } })
                        DropdownMenuItem(text = { Text("Share file / Open in…") }, onClick = { menu = false; Share.file(ctx, book) })
                        DropdownMenuItem(text = { Text("Share link") }, onClick = { menu = false; Share.link(ctx, book.title, book.author, book.origin) })
                        if (book.highlights.isNotEmpty()) DropdownMenuItem(text = { Text("Export highlights & notes") }, onClick = { menu = false; Share.highlights(ctx, book, doc.chapters.map { it.title }) })
                        DropdownMenuItem(text = { Text("Summarize / ask this book") }, onClick = { menu = false; panel = "mine" })
                    }
                }
            }
        }
        AnimatedVisibility(chrome, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.fillMaxWidth().background(Color(0xF2141416)).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (doc.chapters.size > 1) Slider(chapter.toFloat(), { v -> val c = v.toInt(); if (c != chapter) jump(c) }, valueRange = 0f..(doc.chapters.size - 1).toFloat(),
                    steps = maxOf(0, doc.chapters.size - 2), colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.25f)))
                val n = count
                val total = if (counts.size == doc.chapters.size) counts.values.sum() else null
                val left = n?.let { it - page - 1 }
                Text(listOfNotNull(total?.let { t -> var a = 0; for (c in 0 until chapter) a += counts[c] ?: 0; "${a + page + 1} of $t" },
                    left?.let { if (it == 0) "Last page in chapter" else "$it page${if (it == 1) "" else "s"} left in chapter" }).joinToString(" · ").ifEmpty { doc.chapters[chapter].title },
                    color = Dim, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
                ReaderQuickBar(onLibrary = { exitReaderTo(2) }, onSearch = { exitReaderTo(1) }, onContents = { chrome = false; leftDrawer = true },
                    onDrawer = { chrome = false; rightDrawer = true }, onAppearance = { panel = "style" })
            }
        }
        ReaderDrawers(leftDrawer, rightDrawer, { leftDrawer = it }, { rightDrawer = it }, edgesEnabled = !selection && panel == null,
            leftContent = {
                val currentToc = doc.toc.indexOfLast { it.chapter <= chapter }
                ContentsDrawer(book.title,
                    doc.toc.mapIndexed { i, t -> DrawerRow("t$i", t.title.ifEmpty { "Section ${t.chapter + 1}" }, level = t.level, current = i == currentToc) { leftDrawer = false; jump(t.chapter) } },
                    (LibraryStore.book(book.id)?.bookmarks ?: emptyList()).mapIndexed { i, m -> DrawerRow("b$i", m.label, java.text.DateFormat.getDateInstance().format(java.util.Date(m.date))) { leftDrawer = false; jump(m.chapter, fraction = m.fraction) } },
                    (LibraryStore.book(book.id)?.highlights ?: emptyList()).map { h -> DrawerRow(h.id, h.text, (if (h.note.isEmpty()) "" else "✎ ${h.note} · ") + (doc.chapters.getOrNull(h.chapter)?.title ?: ""), color = hlColor(h.color)) { leftDrawer = false; jump(h.chapter, find = h.text) } }
                ) { leftDrawer = false }
            },
            rightContent = {
                LibraryDrawer(LibraryStore.book(book.id) ?: book, onOpen = { b -> rightDrawer = false; count?.let { save(chapter, page.toDouble() / it) }; LibraryStore.reading = null; LibraryStore.open(b) },
                    onCatalog = { c -> rightDrawer = false; LibraryStore.reading = null; Nav.show(c) }) { rightDrawer = false }
            })
        toast?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(Color(0xE6222226)).padding(12.dp)) }
    }

    noteFor?.let { (c, t) ->
        AlertDialog(onDismissRequest = { noteFor = null }, title = { Text("Note") },
            text = { Column { Text(t.take(140), color = Dim, fontSize = 12.sp); OutlinedTextField(noteDraft, { noteDraft = it }, Modifier.fillMaxWidth(), placeholder = { Text("Your note") }) } },
            confirmButton = { TextButton({ addHighlight(c, t, noteDraft); noteFor = null }) { Text("Save") } },
            dismissButton = { TextButton({ noteFor = null }) { Text("Cancel") } })
    }
    translateText?.let { t -> TranslateSheet(t, onSaveNote = { tr -> addHighlight(chapter, t, tr) }) { translateText = null } }
    lookupText?.let { t -> WordLookupSheet(t, onSaveNote = { tr -> addHighlight(chapter, t, tr) }) { lookupText = null } }

    BackHandler(enabled = panel != null) { panel = null }
    when (panel) {
        "toc" -> Panel("Contents", { panel = null }) {
            LazyColumn { itemsIndexed(doc.toc) { _, t ->
                Text(t.title.ifEmpty { "Section ${t.chapter + 1}" }, color = if (t.chapter == chapter) Color.White else Dim,
                    fontWeight = if (t.chapter == chapter) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.fillMaxWidth().clickable { jump(t.chapter); panel = null }.padding(start = (16 + t.level * 14).dp, top = 12.dp, bottom = 12.dp, end = 16.dp))
            } }
        }
        "style" -> ThemesSheet(style, { style = it }, rtl = rtl) { panel = null }
        "marks" -> Panel("Marks", { panel = null }) {
            MarksList(book.id, doc.chapters.map { it.title }) { c, f, text -> panel = null; jump(c, find = text, fraction = if (text == null) f else null) }
        }
        "search" -> Panel("Search in book", { panel = null }) { BookSearch(book) { hit, term -> panel = null; jump(hit.chapter, find = term) } }
        "mine" -> Panel("Deep mine", { panel = null }) { BookMineScreen(book) { panel = null } }
    }
}

/** Scroll-mode helpers (vertical reading). */
const val LIBRA_SCROLL_JS = """
window.libraScroll = {
  frac: function(){ var h=document.documentElement.scrollHeight-window.innerHeight; return h>0 ? window.scrollY/h : 0; },
  go: function(f){ var h=document.documentElement.scrollHeight-window.innerHeight; window.scrollTo(0, f*h); }
};
var libraT=null;
window.addEventListener('scroll', function(){ if(libraT) return; libraT=setTimeout(function(){ libraT=null; LibraBridge.onScroll(window.libraScroll.frac()); }, 400); });
"""
