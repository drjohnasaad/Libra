package com.johnsaad.libra

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

// MARK: covers

@Composable
fun GeneratedCover(title: String, author: String, modifier: Modifier = Modifier) {
    val palettes = listOf(listOf(Brand[0], Brand[1]), listOf(Brand[1], Brand[2]), listOf(Brand[2], Brand[3]), listOf(Brand[0], Color(0xFF4B3BCB)), listOf(Color(0xFF4B3BCB), Brand[3]))
    val p = palettes[abs(title.hashCode()) % palettes.size]
    Box(modifier.background(Brush.linearGradient(p)), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis)
            if (author.isNotEmpty()) Text(author, color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 2)
        }
    }
}

@Composable
fun Cover(title: String, author: String, url: String?, width: Dp = 110.dp) {
    val m = Modifier.width(width).height(width * 1.5f).shadow(4.dp, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp))
    if (url == null) GeneratedCover(title, author, m)
    else SubcomposeAsyncImage(model = url, contentDescription = title, contentScale = ContentScale.Crop, modifier = m,
        loading = { GeneratedCover(title, author, Modifier.fillMaxSize()) }, error = { GeneratedCover(title, author, Modifier.fillMaxSize()) })
}

@Composable
fun BookTile(b: CatalogBook) {
    Column(Modifier.width(110.dp).clickable { Nav.show(b) }) {
        Cover(b.title, b.author, b.coverUrl)
        Spacer(Modifier.height(4.dp))
        Text(b.title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White)
        Text(b.source.label, fontSize = 11.sp, color = Dim, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryTile(b: LibraryBook, width: Dp = 110.dp) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.width(width).combinedClickable(onClick = { LibraryStore.open(b) }, onLongClick = { menu = true })) {
        Cover(b.title, b.author, b.coverUrl, width)
        LinearProgressIndicator(progress = { b.progress.toFloat() }, modifier = Modifier.width(width).padding(top = 4.dp), color = Color.White, trackColor = Card)
        Text(b.title, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White)
        DropdownMenu(menu, { menu = false }) { DropdownMenuItem(text = { Text("Remove from Libra") }, onClick = { menu = false; LibraryStore.remove(b) }) }
    }
}

@Composable
fun SectionTitle(t: String) = Text(t, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

@Composable
fun AddByLinkDialog(onDismiss: () -> Unit) {
    var link by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Add by link") },
        text = {
            Column {
                Text("Paste a direct link to a DRM-free book file (EPUB, PDF, MOBI, FB2, DOCX, TXT…).", color = Dim, fontSize = 13.sp)
                OutlinedTextField(link, { link = it }, singleLine = true, placeholder = { Text("https://…/book.epub") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            }
        },
        confirmButton = { TextButton({ val u = link.trim(); if (u.startsWith("http")) scope.launch { LibraryStore.addByLink(u) }; onDismiss() }) { Text("Open") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

// MARK: Discover

object ShelfCache {
    val shelves = mutableStateMapOf<String, List<CatalogBook>>()
    val loading = mutableStateListOf<String>()
    private var loadedIslamic: Boolean? = null
    fun load(force: Boolean = false) {
        if (!force && loadedIslamic == ContentFilter.showIslamic && shelves.isNotEmpty()) return
        loadedIslamic = ContentFilter.showIslamic
        for (s in Shelves.all) {
            if (!loading.contains(s.id)) loading.add(s.id)
            LibraryStore.scope.launch {
                val r = try { s.load() } catch (e: Exception) { emptyList() }
                val seen = mutableSetOf<String>()
                shelves[s.id] = r.filter { !ContentFilter.hides(it) && seen.add(it.id) }
                loading.remove(s.id)
            }
        }
    }
}

@Composable
fun DiscoverScreen() {
    var addLink by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { ShelfCache.load() }
    LazyColumn(Modifier.fillMaxSize().background(Bg), contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Libra", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                IconButton({ ShelfCache.load(true) }) { Icon(Icons.Filled.Refresh, "Refresh", tint = Color.White) }
                IconButton({ addLink = true }) { Icon(Icons.Filled.AddLink, "Add by link", tint = Color.White) }
            }
        }
        val cont = LibraryStore.continueReading
        if (cont.isNotEmpty()) item {
            SectionTitle("Continue reading")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(cont, key = { it.id }) { LibraryTile(it) } }
            Spacer(Modifier.height(14.dp))
        }
        items(Shelves.all, key = { it.id }) { s ->
            val list = ShelfCache.shelves[s.id] ?: emptyList()
            if (list.isNotEmpty() || ShelfCache.loading.contains(s.id)) {
                SectionTitle(s.title)
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (list.isEmpty()) items(4) { Box(Modifier.size(110.dp, 165.dp).clip(RoundedCornerShape(6.dp)).background(Card)) }
                    items(list, key = { it.id }) { BookTile(it) }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
        item {
            SectionTitle("Arabic Christian web libraries · مكتبات مسيحية")
            Text("Opened in Libra's browser. Files a site offers for download are saved to My Shelf.", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            Spacer(Modifier.height(8.dp))
            LibraryStore.allSites.chunked(2).forEach { row ->
                Row(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { site ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Card)
                            .border(BorderStroke(1.dp, Brush.linearGradient(Brand.map { it.copy(alpha = 0.5f) })), RoundedCornerShape(12.dp))
                            .clickable { Nav.browse(site.url, site.name) }.padding(12.dp)) {
                            Icon(if (site.userAdded) Icons.Filled.Bookmark else Icons.Filled.AccountBalance, null, tint = Color.White)
                            Text(site.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(site.arabicName.ifEmpty { Uri.parse(site.url).host ?: "" }, color = Dim, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(14.dp))
            SectionTitle("By subject")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Shelves.subjects) { s -> AssistChip(onClick = { Nav.search(s) }, label = { Text(s) }) }
            }
            Text("Libra only uses free, legal sources: public-domain and openly licensed books.", color = Dim, fontSize = 11.sp, modifier = Modifier.padding(16.dp))
        }
    }
    if (addLink) AddByLinkDialog { addLink = false }
}

// MARK: Search

@Composable
fun SearchScreen() {
    var q by remember { mutableStateOf(Nav.searchQuery) }
    var works by remember { mutableStateOf<List<Work>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun run() {
        val query = q.trim(); if (query.isEmpty()) return
        busy = true; searched = true; works = emptyList()
        scope.launch {
            val g = Catalogs.searchAll(query, LibraryStore.opdsCatalogs.toList())
            works = Work.group(g.flatMap { it.books }); busy = false
        }
    }
    LaunchedEffect(Nav.searchTrigger) { if (Nav.searchQuery.isNotEmpty()) { q = Nav.searchQuery; run() } }
    Column(Modifier.fillMaxSize().background(Bg)) {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(12.dp), singleLine = true, placeholder = { Text("Title, author or subject · عنوان أو مؤلف") },
            leadingIcon = { Icon(Icons.Filled.Search, null) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { run() }))
        if (busy) Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp), color = Color.White); Text("  Searching free catalogs…", color = Dim) }
        if (searched && !busy && works.isEmpty()) Text("Nothing found in the free catalogs. Try another spelling, or the web libraries on Discover.", color = Dim, modifier = Modifier.padding(16.dp))
        LazyColumn {
            items(works, key = { it.id }) { w ->
                Row(Modifier.fillMaxWidth().clickable { Nav.detail = w }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(w.title, w.author, w.cover, 54.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(w.title, fontWeight = FontWeight.Bold, maxLines = 2, color = Color.White)
                        if (w.author.isNotEmpty()) Text(w.author, color = Dim, fontSize = 13.sp, maxLines = 1)
                        Text("Found in ${w.sourceCount} source${if (w.sourceCount == 1) "" else "s"} · " + w.books.map { it.source.label }.toSet().sorted().joinToString(", "),
                            color = Dim, fontSize = 12.sp, maxLines = 2)
                    }
                }
            }
        }
    }
}

// MARK: Detail · Where to find it

@Composable
fun DownloadButton(key: String, label: String, prominent: Boolean = false, onClick: () -> Unit) {
    val p = LibraryStore.downloads[key]
    if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.width(90.dp), color = Color.White, trackColor = Card)
    else if (prominent) Button(onClick) { Text(label) } else OutlinedButton(onClick) { Text(label) }
}

@Composable
fun DetailScreen(initial: Work) {
    var work by remember(initial.id) { mutableStateOf(initial) }
    var finding by remember { mutableStateOf(false) }
    var webHits by remember { mutableStateOf<List<WebHit>>(emptyList()) }
    var webBusy by remember { mutableStateOf(false) }
    var webDone by remember { mutableStateOf(false) }
    val sizes = remember { mutableStateMapOf<String, Long>() }
    val scope = rememberCoroutineScope()
    val main = work.books.first()
    LaunchedEffect(initial.id) {
        finding = true
        val q = work.title.split(':', ';', '(').first().trim()
        val found = Catalogs.searchAll(q, LibraryStore.opdsCatalogs.toList()).flatMap { it.books }
        val extra = found.filter { Matching.sameWork(main, it) && work.books.none { b -> b.id == it.id } }
        work = work.copy(books = work.books + extra)
        finding = false
        for (b in work.books) {
            val f = b.bestFile ?: continue
            if (f.format == "wikisource") continue
            launch(Dispatchers.IO) {
                try {
                    Net.client.newCall(okhttp3.Request.Builder().url(f.url).head().header("User-Agent", Net.UA).build()).execute().use { r ->
                        r.body?.contentLength()?.takeIf { it > 0 }?.let { sizes[b.id] = it }
                    }
                } catch (_: Exception) {}
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ Nav.detail = null }) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            Text("Book", color = Color.White, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row {
                Cover(work.title, work.author, work.cover, 120.dp)
                Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(work.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    if (work.author.isNotEmpty()) Text(work.author, color = Dim)
                    Text(main.license, color = Dim, fontSize = 12.sp)
                    val have = work.books.firstNotNullOfOrNull { LibraryStore.has(it) }
                    if (have != null) Button({ LibraryStore.open(have) }) { Text("Read") }
                    else DownloadButton(main.id, "Download & read", true) { scope.launch { LibraryStore.download(main) } }
                }
            }
            if (main.summary.isNotEmpty()) Text(main.summary, color = Color.White.copy(alpha = 0.85f), maxLines = 8, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Where to find it", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                if (finding) CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                Text("  Found in ${work.sourceCount} source${if (work.sourceCount == 1) "" else "s"}", color = Dim, fontSize = 12.sp)
            }
            work.books.forEach { b ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).padding(12.dp)) {
                    Row { Text(b.source.label, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f)); Text(WebSearch.sizeText(sizes[b.id]), color = Dim, fontSize = 12.sp) }
                    val fmts = when {
                        b.wikisourceTitle != null -> "Web text → reader"
                        b.iaIdentifier != null && b.files.isEmpty() -> "EPUB / PDF / text (checked on download)"
                        else -> b.files.map { it.format.uppercase() }.toSet().sorted().joinToString(" · ")
                    }
                    Text(fmts, color = Dim, fontSize = 12.sp)
                    if (b.title != work.title) Text(b.title, fontSize = 12.sp, maxLines = 1, color = Color.White)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val have = LibraryStore.has(b)
                        if (have != null) OutlinedButton({ LibraryStore.open(have) }) { Text("Read") }
                        else {
                            DownloadButton(b.id, "Download") { scope.launch { LibraryStore.download(b) } }
                            b.files.firstOrNull { it.format != "wikisource" }?.let { f -> OutlinedButton({ scope.launch { LibraryStore.download(b, f) } }) { Text("Open") } }
                        }
                        Spacer(Modifier.weight(1f))
                        b.pageUrl?.let { p -> TextButton({ Nav.browse(p, b.source.label) }) { Text("Open page", fontSize = 12.sp) } }
                    }
                }
            }
            Text("Search the web libraries", fontWeight = FontWeight.Bold, color = Color.White)
            LibraryStore.allSites.forEach { site ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).clickable { Nav.browse(site.searchUrl(work.title), site.name) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Search, null, tint = Color.White)
                    Text("  Search on ${site.name}", color = Color.White, modifier = Modifier.weight(1f))
                    Text(Uri.parse(site.url).host ?: "", color = Dim, fontSize = 11.sp)
                }
            }
            Text("Search the web", fontWeight = FontWeight.Bold, color = Color.White)
            Text("Looks for PDF/EPUB files of this title and keeps only links Libra checked: working, a real book file, matching title. Pirate sites are blocked.", color = Dim, fontSize = 12.sp)
            when {
                webBusy -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), color = Color.White); Text("  Searching and checking links…", color = Dim) }
                !webDone -> OutlinedButton({ webBusy = true; scope.launch { webHits = WebSearch.search(work.title, work.author, LibraryStore.allSites); webBusy = false; webDone = true } }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Public, null); Text("  Search the web for verified files")
                }
                webHits.isEmpty() -> Text("No verified files found.", color = Dim)
            }
            webHits.forEach { h ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.domain, fontWeight = FontWeight.Bold, color = Color.White)
                        Text("${h.format.uppercase()} ${WebSearch.sizeText(h.size)} · ${h.title}", color = Dim, fontSize = 12.sp, maxLines = 2)
                    }
                    DownloadButton(h.url, "Open") { scope.launch { LibraryStore.addByLink(h.url, work.title) } }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

// MARK: My Shelf

@Composable
fun ShelfScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf(LibraryStore.prefStr("shelfStyle", "shelf")) }
    var addLink by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u -> scope.launch { LibraryStore.importUri(ctx, u) } }
    }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("My Shelf", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
            IconButton({ picker.launch(arrayOf("*/*")) }) { Icon(Icons.Filled.FolderOpen, "Import", tint = Color.White) }
            IconButton({ addLink = true }) { Icon(Icons.Filled.AddLink, "Add by link", tint = Color.White) }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            listOf("shelf" to "Shelf", "grid" to "Grid").forEachIndexed { i, (k, l) ->
                SegmentedButton(selected = style == k, onClick = { style = k; LibraryStore.setPrefStr("shelfStyle", k) }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
            }
        }
        val books = LibraryStore.books
        if (books.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Filled.MenuBook, null, tint = Dim, modifier = Modifier.size(48.dp))
                Text("Your shelf is empty. Download a book from Discover or Search, or import a file.", color = Dim, textAlign = TextAlign.Center)
            }
        } else if (style == "grid") {
            LazyVerticalGrid(GridCells.Adaptive(104.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                items(books, key = { it.id }) { LibraryTile(it, 104.dp) }
            }
        } else {
            LazyColumn(Modifier.padding(16.dp).clip(RoundedCornerShape(10.dp))) {
                items(books.chunked(3)) { row ->
                    Column(Modifier.background(Brush.verticalGradient(listOf(Color(0xFF402917), Color(0xFF2E1C0F))))) {
                        Row(Modifier.padding(start = 20.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                            row.forEach { b -> Box(Modifier.clickable { LibraryStore.open(b) }) { Cover(b.title, b.author, b.coverUrl, 92.dp) } }
                        }
                        Box(Modifier.fillMaxWidth().height(16.dp).shadow(4.dp).background(Brush.verticalGradient(listOf(Color(0xFF8C5C33), Color(0xFF5C381C)))))
                    }
                }
            }
        }
    }
    if (addLink) AddByLinkDialog { addLink = false }
}

// MARK: Deep mine

@Composable
fun MineScreen() {
    var q by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<DeepMine.Hit>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var mineBook by remember { mutableStateOf<LibraryBook?>(null) }
    val scope = rememberCoroutineScope()
    mineBook?.let { b -> BackHandler { mineBook = null }; BookMineScreen(b) { mineBook = null }; return }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Text("Deep mine", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true, placeholder = { Text("Search inside all your books") },
            leadingIcon = { Icon(Icons.Filled.ManageSearch, null) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                busy = true; val query = q; val books = LibraryStore.books.toList()
                scope.launch { hits = withContext(Dispatchers.Default) { DeepMine.search(query, books) }; busy = false }
            }))
        LazyColumn(Modifier.weight(1f)) {
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(12.dp), color = Color.White) }
            if (hits.isNotEmpty()) item { Text("${hits.size} passages", color = Dim, modifier = Modifier.padding(12.dp)) }
            items(hits) { h ->
                Column(Modifier.fillMaxWidth().clickable { LibraryStore.book(h.bookId)?.let { LibraryStore.open(it, q, h.chapter) } }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("${h.bookTitle} · ${h.chapterTitle}", color = Dim, fontSize = 12.sp, maxLines = 1)
                    Text(h.snippet, color = Color.White, fontSize = 14.sp, maxLines = 4)
                }
            }
            item {
                Text("Summarize, extract chapters, ask a book", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp))
                Text(OnDeviceAI.status, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            }
            items(LibraryStore.books, key = { "m" + it.id }) { b ->
                Row(Modifier.fillMaxWidth().clickable { mineBook = b }.padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(b.title, color = Color.White, maxLines = 1); Text(b.format.uppercase(), color = Dim, fontSize = 11.sp) }
                    Icon(Icons.Filled.ChevronRight, null, tint = Dim)
                }
            }
        }
    }
}

@Composable
fun BookMineScreen(book: LibraryBook, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var units by remember { mutableStateOf<List<DeepMine.Section>>(emptyList()) }
    var output by remember { mutableStateOf("") }
    var outTitle by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(book.id) {
        units = withContext(Dispatchers.IO) {
            var u = DeepMine.units(book.id)
            if (u.isEmpty()) {
                val d = Formats.prepare(LibraryStore.file(book), book.format, LibraryStore.preparedDir(book), book.origin)
                DeepMine.buildIndex(book.id, d, LibraryStore.preparedDir(book), LibraryStore.file(book)); u = DeepMine.units(book.id)
            }
            u
        }
    }
    fun ask() {
        if (question.isBlank()) return
        working = true; outTitle = question; output = ""
        val q = question
        scope.launch { output = OnDeviceAI.answer(q, units, book.title); working = false }
    }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            Text(book.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        LazyColumn(Modifier.padding(horizontal = 12.dp)) {
            item {
                OutlinedTextField(question, { question = it }, Modifier.fillMaxWidth(), placeholder = { Text("Ask this book a question · اسأل الكتاب") },
                    trailingIcon = { IconButton(::ask) { Icon(Icons.AutoMirrored.Filled.Send, "Ask") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { ask() }))
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Color.White)
                if (output.isNotEmpty()) Column(Modifier.padding(vertical = 10.dp).clip(RoundedCornerShape(10.dp)).background(Card).padding(12.dp)) {
                    Text(outTitle, color = Dim, fontSize = 12.sp); Text(output, color = Color.White)
                }
                Text(if (OnDeviceAI.available) "Answers are written on this phone by Gemini Nano from the book's text." else "Extractive mode: answers quote the book's closest passages.",
                    color = Dim, fontSize = 12.sp)
                Text("Chapters", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                if (units.isEmpty()) Text("Indexing… open the book once if this stays empty.", color = Dim)
            }
            itemsIndexed(units) { i, u ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(u.title, color = Color.White, maxLines = 2, modifier = Modifier.weight(1f).clickable { LibraryStore.open(book, chapter = i) })
                    IconButton({ working = true; outTitle = "Summary · ${u.title}"; output = ""; scope.launch { output = OnDeviceAI.summarize(u.text, u.title); working = false } }) {
                        Icon(Icons.Filled.AutoAwesome, "Summarize", tint = Color.White)
                    }
                    IconButton({
                        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "${book.title} · ${u.title}"); putExtra(Intent.EXTRA_TEXT, u.title + "\n\n" + u.text.take(400_000)) }
                        ctx.startActivity(Intent.createChooser(send, "Extract chapter"))
                    }) { Icon(Icons.Filled.Share, "Extract", tint = Color.White) }
                }
            }
        }
    }
}

// MARK: Settings

@Composable
fun SettingsScreen() {
    var islamic by remember { mutableStateOf(ContentFilter.showIslamic) }
    var fontSize by remember { mutableIntStateOf(LibraryStore.pref("fontSize", 110)) }
    var theme by remember { mutableStateOf(LibraryStore.prefStr("readerTheme", "dark")) }
    var newCatalog by remember { mutableStateOf("") }
    var siteName by remember { mutableStateOf("") }
    var siteUrl by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Content", color = Dim)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Show Islamic content", color = Color.White, modifier = Modifier.weight(1f))
            Switch(islamic, { islamic = it; LibraryStore.setShowIslamic(it); ShelfCache.load(true) })
        }
        Text("Off by default: Islamic books are left out of shelves and search results.", color = Dim, fontSize = 12.sp)
        HorizontalDivider()
        Text("Reader", color = Dim)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Text size $fontSize%", color = Color.White, modifier = Modifier.weight(1f))
            IconButton({ fontSize = maxOf(70, fontSize - 10); LibraryStore.setPref("fontSize", fontSize) }) { Icon(Icons.Filled.Remove, null, tint = Color.White) }
            IconButton({ fontSize = minOf(240, fontSize + 10); LibraryStore.setPref("fontSize", fontSize) }) { Icon(Icons.Filled.Add, null, tint = Color.White) }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("dark" to "Dark", "sepia" to "Sepia", "light" to "Light").forEachIndexed { i, (k, l) ->
                SegmentedButton(theme == k, { theme = k; LibraryStore.setPrefStr("readerTheme", k) }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
            }
        }
        HorizontalDivider()
        Text("OPDS catalogs", color = Dim)
        LibraryStore.opdsCatalogs.toList().forEach { u ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(u, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                IconButton({ LibraryStore.removeCatalog(u) }) { Icon(Icons.Filled.Delete, null, tint = Dim) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newCatalog, { newCatalog = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("https://example.org/opds") })
            TextButton({ if (newCatalog.startsWith("http")) { LibraryStore.addCatalog(newCatalog.trim()); newCatalog = "" } }) { Text("Add") }
        }
        Text("Add a free, legal OPDS catalog by URL. It's included in Search.", color = Dim, fontSize = 12.sp)
        HorizontalDivider()
        Text("My web libraries", color = Dim)
        LibraryStore.userSites.toList().forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(s.name, color = Color.White); Text(s.url, color = Dim, fontSize = 11.sp) }
                IconButton({ LibraryStore.removeSite(s) }) { Icon(Icons.Filled.Delete, null, tint = Dim) }
            }
        }
        OutlinedTextField(siteName, { siteName = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Name") })
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(siteUrl, { siteUrl = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("https://…") })
            TextButton({
                if (siteUrl.startsWith("http")) { LibraryStore.addSite(WebLibrary(siteName.ifEmpty { Uri.parse(siteUrl).host ?: "Site" }, "", siteUrl.trim(), true)); siteName = ""; siteUrl = "" }
            }) { Text("Add") }
        }
        Text("Bookmarks shown with the Arabic Christian web libraries on Discover. Libra opens them in its browser; it never copies their content.", color = Dim, fontSize = 12.sp)
        HorizontalDivider()
        Text("About", color = Dim)
        Text("Libra ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = Color.White)
        Text("Libra searches only free, legal sources: Project Gutenberg, Standard Ebooks, Open Library and Internet Archive (open items only), DOAB, OAPEN, Wikisource and OPDS catalogs you add. It never uses LibGen, Anna's Archive, Z-Library or other pirate sites, and opens DRM-free files only. Web libraries are shown in a browser and are not copied.",
            color = Dim, fontSize = 12.sp)
        TextButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/drjohnasaad/Libra"))) }) { Text("Source code on GitHub") }
    }
}

// MARK: Built-in browser (web libraries are shown, never scraped)

private val fileExts = setOf("pdf", "epub", "doc", "docx", "mobi", "azw3", "fb2", "txt", "cbz", "djvu")

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(start: String, name: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var web by remember { mutableStateOf<WebView?>(null) }
    var title by remember { mutableStateOf(name) }
    var current by remember { mutableStateOf(start) }
    var canBack by remember { mutableStateOf(false) }
    var canFwd by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    fun take(url: String) {
        if (!WebSearch.allowed(url)) return
        saving = url
        val cookies = CookieManager.getInstance().getCookie(url)
        scope.launch { LibraryStore.addByLink(url, cookies = cookies) }
    }
    BackHandler { if (web?.canGoBack() == true) web?.goBack() else onClose() }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClose) { Text("Done") }
            Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        AndroidView(factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                        val u = req.url.toString()
                        if (req.url.lastPathSegment?.substringAfterLast('.', "")?.lowercase() in fileExts) { take(u); return true }
                        return false
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        title = view.title ?: title; current = url; canBack = view.canGoBack(); canFwd = view.canGoForward()
                    }
                }
                setDownloadListener { url, _, _, _, _ -> take(url) }
                loadUrl(start)
                web = this
            }
        }, modifier = Modifier.weight(1f))
        saving?.let { s -> LibraryStore.downloads[s]?.let { p -> Row(Modifier.background(Card).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Saving to Libra…  ", color = Color.White); LinearProgressIndicator(progress = { p }, Modifier.weight(1f), color = Color.White)
        } } }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton({ web?.goBack() }, enabled = canBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = if (canBack) Color.White else Dim) }
            IconButton({ web?.goForward() }, enabled = canFwd) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Forward", tint = if (canFwd) Color.White else Dim) }
            IconButton({ web?.reload() }) { Icon(Icons.Filled.Refresh, "Reload", tint = Color.White) }
            IconButton({ ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, current) }, "Share")) }) {
                Icon(Icons.Filled.Share, "Share", tint = Color.White)
            }
            IconButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(current))) }) { Icon(Icons.Filled.OpenInBrowser, "Open in browser", tint = Color.White) }
            IconButton({ LibraryStore.addSite(WebLibrary(title.ifEmpty { Uri.parse(current).host ?: "Site" }, "", current, true)); saved = true }) {
                Icon(if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, "Bookmark", tint = Color.White)
            }
        }
    }
}
