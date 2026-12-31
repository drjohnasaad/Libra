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
