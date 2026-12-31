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
import androidx.compose.foundation.shape.CircleShape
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
    // Deep, dark-safe palettes (no green).
    val palettes = listOf(listOf(Color(0xFF6B1A29), Color(0xFF2E0D1A)), listOf(Color(0xFF1F2E66), Color(0xFF0D1233)), listOf(Color(0xFF522966), Color(0xFF1F0F33)),
        listOf(Color(0xFF80521A), Color(0xFF381F0A)), listOf(Color(0xFF474747), Color(0xFF1A1A1A)), listOf(Color(0xFF33387A), Color(0xFF661F4D)))
    val p = palettes[Math.floorMod(title.hashCode(), palettes.size)]
    Box(modifier.background(Brush.linearGradient(p)), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis)
            if (author.isNotEmpty()) Text(author, color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 2)
        }
    }
}

@Composable
fun Cover(title: String, author: String, url: String?, width: Dp = 110.dp, progress: Double? = null) {
    // Book-shaped: tight corners at the spine, rounder at the fore-edge; spine shading and a page-edge line for depth.
    val shape = RoundedCornerShape(topStart = 2.dp, bottomStart = 2.dp, topEnd = maxOf(4.dp, width * 0.05f), bottomEnd = maxOf(4.dp, width * 0.05f))
    val m = Modifier.width(width).height(width * 1.5f).shadow(if (width > 100.dp) 8.dp else 4.dp, shape).clip(shape)
    Box(m) {
        if (url == null) GeneratedCover(title, author, Modifier.fillMaxSize())
        else SubcomposeAsyncImage(model = coil.request.ImageRequest.Builder(LocalContext.current).data(url).crossfade(350).build(), contentDescription = title,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            loading = { GeneratedCover(title, author, Modifier.fillMaxSize()) }, error = { GeneratedCover(title, author, Modifier.fillMaxSize()) })
        Box(Modifier.fillMaxHeight().width(maxOf(6.dp, width * 0.08f)).background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.White.copy(alpha = 0.10f), Color.Transparent))))
        Box(Modifier.fillMaxHeight().width(2.dp).align(Alignment.CenterEnd).background(Brush.horizontalGradient(listOf(Color.Transparent, Ink.copy(alpha = 0.12f)))))
        if (progress != null && progress > 0.005) Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 6.dp, vertical = 6.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.Black.copy(alpha = 0.45f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress.toFloat().coerceIn(0f, 1f)).background(Accent))
        }
    }
}

/** "Continue reading" card: cover, percent and time left. */
@Composable
fun ContinueCard(b: LibraryBook) {
    var menu by remember { mutableStateOf(false) }
    if (menu) BookMenuSheet(b) { menu = false }
    val info = BookInfoStore.info(b.id)
    val left = info?.wordCount?.let { w -> val m = (w * (1 - b.progress) / 230).toInt(); if (m < 60) "${maxOf(1, m)} min left" else "${m / 60} h ${m % 60} min left" }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(Card).border(0.5.dp, Outline, RoundedCornerShape(18.dp))
        .bookPress(b) { menu = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(b.title, b.author, coverOf(b), 84.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text("Continue reading · تابع القراءة", color = Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(b.title, color = Ink, fontWeight = FontWeight.Bold, maxLines = 2)
            if (b.author.isNotEmpty()) Text(b.author, color = Dim, fontSize = 13.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                CircularProgressIndicator(progress = { b.progress.toFloat() }, modifier = Modifier.size(20.dp), color = Ink, trackColor = Ink.copy(alpha = 0.2f), strokeWidth = 2.5.dp)
                Text("  ${(b.progress * 100).toInt()}%" + (left?.let { " · $it" } ?: ""), color = Ink.copy(alpha = 0.8f), fontSize = 12.sp)
            }
        }
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Dim)
    }
}

@Composable
fun BookTile(b: CatalogBook) = BookTileV2(b)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryTile(b: LibraryBook, width: Dp = 110.dp) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.width(width).bookPress(b) { menu = true }) {
        Box {
            BadgedCover(b.title, b.author, coverOf(b), width, b.format to 0, b.progress)
            if (b.favorite) Icon(Icons.Filled.Favorite, "Favorite", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp).clip(CircleShape).background(Color(0x8C000000)).padding(3.dp))
        }
        if (b.progress > 0) Text("${(b.progress * 100).toInt()}%", fontSize = 10.sp, color = Dim)
        Text(b.title, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Ink)
    }
    if (menu) BookMenuSheet(b) { menu = false }
}

@Composable
fun SectionTitle(t: String) = Text(t, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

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
                shelves[s.id] = r.filter { keepBook(it) && seen.add(it.id) }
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
                Text("Libra", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
                IconButton({ AsaNav.push(AsaRoute.Catalogs) }) { Icon(Icons.Filled.LibraryBooks, "Catalogs and servers", tint = Ink) }
                IconButton({ ShelfCache.load(true) }) { Icon(Icons.Filled.Refresh, "Refresh", tint = Ink) }
                IconButton({ addLink = true }) { Icon(Icons.Filled.AddLink, "Add by link", tint = Ink) }
            }
        }
        item { LanguageChip { ShelfCache.load(true) } }
        val cont = LibraryStore.continueReading
        if (cont.isNotEmpty()) item { ContinueCard(cont.first()) }
        if (cont.size > 1) item {
            SectionTitle("Continue reading")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(cont.drop(1), key = { it.id }) { LibraryTile(it) } }
            Spacer(Modifier.height(14.dp))
        }
        Sections.all.firstOrNull { it.featured == true }?.let { fs ->
            item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${fs.titleAr} · ${fs.titleEn}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
                    TextButton({ Collections.open = fs.id }) { Text("See all", color = Ink) }
                }
            }
            items(Sections.visibleRows(fs).take(3), key = { "feat-" + it.titleEn }) { SectionRowView(it) }
        }
        item { BecauseYouReadRows() }
        item { CollectionsGrid { Collections.open = it } }
        items(Shelves.all, key = { it.id }) { s ->
            val list = ShelfCache.shelves[s.id] ?: emptyList()
            if (list.isNotEmpty() || ShelfCache.loading.contains(s.id)) {
                SectionTitle(s.title)
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (list.isEmpty()) items(4) { Box(Modifier.size(110.dp, 165.dp).clip(RoundedCornerShape(6.dp)).background(Card)) }
                    items(list, key = { it.id }) { BookTile(it) }
                }
                if (s.id == "arChristian") Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SourceRow("كتب البابا شنودة الثالث · Pope Shenouda III", "st-takla.org", "${Catalogs2.pope.books.size} عنوانًا مع روابط المواقع التي تنشرها") { Collections.open = "pope" }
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
                            Icon(if (site.userAdded) Icons.Filled.Bookmark else Icons.Filled.AccountBalance, null, tint = Ink)
                            Text(site.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    // 1.3: the query, results and scroll position live outside the screen, so closing a book (or switching tabs) comes back to them unchanged.
    var q by SearchState.q
    var works by SearchState.works
    val all = SearchState.all
    var searched by SearchState.searched
    var worldOnly by SearchState.worldOnly
    var isbnNote by SearchState.isbnNote
    val progress = SearchState.progress
    val scope = LibraryStore.scope
    fun run() {
        val query = q.trim(); if (query.isEmpty()) return
        progress.reset(); searched = true; works = emptyList(); all.clear(); isbnNote = ""
        progress.job = scope.launch {
            var text = query; var isbn: String? = null
            if (ISBN.looksLike(query)) {
                isbn = ISBN.clean(query)
                progress.start(listOf("isbn" to "ISBN lookup"))
                val r = timed(12_000) { ISBN.resolve(query) }
                if (r == null) { progress.fail("isbn"); isbnNote = "No book found for ISBN $isbn."; return@launch }
                text = r.first + if (r.second.isEmpty()) "" else " " + r.second
                isbnNote = "ISBN $isbn → ${r.first}" + if (r.second.isEmpty()) "" else " · ${r.second}"
                progress.done("isbn", 1)
            }
            val srcs = WorldLibraries.sources(text, LibraryStore.opdsCatalogs.toList(), isbn)
            srcs.forEach { progress.add(it.id, it.label) }
            for (s in srcs) launch {
                val r = timed(12_000) { s.run() }
                if (!progress.isRunning(s.id)) return@launch
                if (r == null) { progress.fail(s.id); return@launch }
                val kept = r.filter { keepBook(it) }
                all.addAll(kept); works = Work.group(all.toList())
                progress.done(s.id, kept.size)
            }
        }
    }
    LaunchedEffect(Nav.searchTrigger) { if (Nav.searchQuery.isNotEmpty() && Nav.searchTrigger != SearchState.handledTrigger) { SearchState.handledTrigger = Nav.searchTrigger; q = Nav.searchQuery; run() } }
    val shown = if (worldOnly) works.filter { w -> w.books.any { it.source.isWorldLibrary } } else works
    Column(Modifier.fillMaxSize().background(Bg)) {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(12.dp), singleLine = true, placeholder = { Text("Title, author, subject or ISBN · عنوان أو مؤلف") },
            leadingIcon = { Icon(Icons.Filled.Search, null) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { run() }))
        if (searched) Column(Modifier.padding(horizontal = 12.dp)) {
            SearchProgressBar(progress, works.size)
            LanguageChip { run() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!worldOnly, { worldOnly = false }, label = { Text("All") })
                FilterChip(worldOnly, { worldOnly = true }, label = { Text("🌍 World libraries") })
            }
            if (isbnNote.isNotEmpty()) Text(isbnNote, color = Dim, fontSize = 12.sp)
        }
        if (searched && !progress.running && works.isEmpty()) Text("Nothing found in the free catalogs. Try another spelling, the web search on a book's page, or the web libraries on Discover.", color = Dim, modifier = Modifier.padding(16.dp))
        LazyColumn(state = SearchState.list) {
            items(shown, key = { it.id }) { w ->
                Row(Modifier.fillMaxWidth().animateItemPlacement().clickable { Nav.detail = w }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(w.title, w.author, w.cover ?: BookInfoStore.info(w.books[0].id)?.cover, 54.dp)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(w.title, fontWeight = FontWeight.Bold, maxLines = 2, color = Ink)
                        if (w.author.isNotEmpty()) Text(w.author, color = Dim, fontSize = 13.sp, maxLines = 1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            w.badge()?.let { FormatBadge(it.first, it.second); Spacer(Modifier.width(6.dp)) }
                            RatingLine(BookInfoStore.info(w.books[0].id), compact = true)
                        }
                        Text("Found in ${w.sourceCount} source${if (w.sourceCount == 1) "" else "s"} · " + w.books.map { it.source.display }.toSet().sorted().joinToString(", "),
                            color = Dim, fontSize = 12.sp, maxLines = 2)
                    }
                    w.books.firstOrNull { it.hasDirect }?.let { b ->
                        DownloadIcon(b.id, w.books.firstNotNullOfOrNull { LibraryStore.has(it) }) { scope.launch { LibraryStore.download(b, openWhenDone = false) } }
                    }
                }
            }
        }
    }
}

object SearchState {
    val q = mutableStateOf(Nav.searchQuery)
    val works = mutableStateOf<List<Work>>(emptyList())
    val all = mutableListOf<CatalogBook>()
    val searched = mutableStateOf(false)
    val worldOnly = mutableStateOf(false)
    val isbnNote = mutableStateOf("")
    val progress = SearchProgress()
    val list = androidx.compose.foundation.lazy.LazyListState()
    var handledTrigger = 0
}

// MARK: My Shelf

@Composable
fun ShelfScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf(LibraryStore.prefStr("shelfStyle", "shelf")) }
    var filter by remember { mutableStateOf(LibraryStore.prefStr("shelfFilter", "all")) }
    var menuFor by remember { mutableStateOf<LibraryBook?>(null) }
    var addLink by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u -> scope.launch { LibraryStore.importUri(ctx, u) } }
    }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // 1.4: Asabunko's greeting.
            Column(Modifier.weight(1f)) {
                Text(Greeting.text(), color = Dim, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("Your library", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Ink)
            }
            IconButton({ picker.launch(arrayOf("*/*")) }) { Icon(Icons.Filled.FolderOpen, "Import", tint = Ink) }
            IconButton({ addLink = true }) { Icon(Icons.Filled.AddLink, "Add by link", tint = Ink) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Shortcut("Reading stats", Icons.Filled.BarChart) { AsaNav.push(AsaRoute.Stats) } }
            item { Shortcut("Catalogs", Icons.Filled.LibraryBooks) { AsaNav.push(AsaRoute.Catalogs) } }
            item { Shortcut("Plugins", Icons.Filled.Extension) { AsaNav.push(AsaRoute.PluginsHome) } }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            listOf("shelf" to "Shelf", "grid" to "Grid").forEachIndexed { i, (k, l) ->
                SegmentedButton(selected = style == k, onClick = { style = k; LibraryStore.setPrefStr("shelfStyle", k) }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("all" to "All · الكل", "favorites" to "♥ Favorites", "downloaded" to "Downloaded").forEach { (k, l) ->
                FilterChip(filter == k, { filter = k; LibraryStore.setPrefStr("shelfFilter", k) }, label = { Text(l) })
            }
        }
        val all = LibraryStore.books
        val books = when (filter) { "favorites" -> all.filter { it.favorite }; "downloaded" -> all.filter { LibraryStore.isDownloaded(it) }; else -> all.toList() }
        if (all.isNotEmpty() && books.isEmpty()) Text(if (filter == "favorites") "No favorites yet. Long-press a book and tap Add to Favorites." else "No downloaded books on this phone.",
            color = Dim, modifier = Modifier.padding(24.dp))
        if (all.isEmpty()) {
            Box(Modifier.padding(16.dp).asaCard()) {
                EmptyArt("Your shelf is empty", "Download a book from Discover or Search, or import an EPUB, a PDF, a comic (CBZ or CBT), or a TXT, FB2, MOBI or DOCX file.") {
                    PillButton("Import a book") { picker.launch(arrayOf("*/*")) }
                }
            }
        } else if (style == "grid") {
            LazyVerticalGrid(GridCells.Adaptive(104.dp), state = ShelfState.grid, contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                items(books, key = { it.id }) { LibraryTile(it, 104.dp) }
            }
        } else {
            LazyColumn(Modifier.padding(16.dp).clip(RoundedCornerShape(10.dp)), state = ShelfState.shelf) {
                items(books.chunked(3)) { row ->
                    Column(Modifier.background(Brush.verticalGradient(listOf(Color(0xFF402917), Color(0xFF2E1C0F))))) {
                        Row(Modifier.padding(start = 20.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                            row.forEach { b -> Box(Modifier.bookPress(b) { menuFor = b }) {
                                BadgedCover(b.title, b.author, coverOf(b), 92.dp, b.format to 0, b.progress)
                                if (b.favorite) Icon(Icons.Filled.Favorite, "Favorite", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(16.dp).clip(CircleShape).background(Color(0x8C000000)).padding(3.dp))
                            } }
                        }
                        Box(Modifier.fillMaxWidth().height(16.dp).shadow(4.dp).background(Brush.verticalGradient(listOf(Color(0xFF8C5C33), Color(0xFF5C381C)))))
                    }
                }
            }
        }
    }
    if (addLink) AddByLinkDialog { addLink = false }
    menuFor?.let { b -> BookMenuSheet(b) { menuFor = null } }
}

@Composable
fun Shortcut(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(Modifier.clip(AsaCorner).background(Card).border(0.5.dp, Outline, AsaCorner).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, tint = Accent, modifier = Modifier.size(18.dp)); Text(title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

/** 1.3: shelf scroll positions survive opening a book and switching tabs. */
object ShelfState {
    val grid = androidx.compose.foundation.lazy.grid.LazyGridState()
    val shelf = androidx.compose.foundation.lazy.LazyListState()
}

// MARK: Deep mine

@Composable
fun MineScreen() {
    var q by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<DeepMine.Hit>>(emptyList()) }
    val progress = remember { SearchProgress() }
    var mineBook by remember { mutableStateOf<LibraryBook?>(null) }
    val scope = rememberCoroutineScope()
    mineBook?.let { b -> BackHandler { mineBook = null }; BookMineScreen(b) { mineBook = null }; return }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Text("Deep mine", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true, placeholder = { Text("Search inside all your books") },
            leadingIcon = { Icon(Icons.Filled.ManageSearch, null) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                val query = q.trim(); val books = LibraryStore.books.toList()
                if (query.isNotEmpty()) {
                    hits = emptyList()
                    progress.start(books.map { it.id to it.title.take(18) })
                    progress.job = scope.launch {
                        for (b in books) launch {
                            val r = timed(12_000) { withContext(Dispatchers.Default) { DeepMine.search(query, listOf(b)) } }
                            if (!progress.isRunning(b.id)) return@launch
                            if (r == null) progress.fail(b.id) else { hits = hits + r; progress.done(b.id, r.size) }
                        }
                    }
                }
            }))
        LazyColumn(Modifier.weight(1f)) {
            if (progress.sources.isNotEmpty()) item { SearchProgressBar(progress, hits.size, modifier = Modifier.padding(12.dp)) }
            if (hits.isNotEmpty()) item { Text("${hits.size} passages", color = Dim, modifier = Modifier.padding(12.dp)) }
            items(hits) { h ->
                Column(Modifier.fillMaxWidth().clickable { LibraryStore.book(h.bookId)?.let { LibraryStore.open(it, q, h.chapter) } }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("${h.bookTitle} · ${h.chapterTitle}", color = Dim, fontSize = 12.sp, maxLines = 1)
                    Text(h.snippet, color = Ink, fontSize = 14.sp, maxLines = 4)
                }
            }
            item {
                Text("Summarize, extract chapters, ask a book", fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp))
                Text(OnDeviceAI.status, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            }
            items(LibraryStore.books, key = { "m" + it.id }) { b ->
                Row(Modifier.fillMaxWidth().clickable { mineBook = b }.padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    FormatBadge(b.format); Spacer(Modifier.width(8.dp)); Text(b.title, color = Ink, maxLines = 1, modifier = Modifier.weight(1f))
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
            IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Ink) }
            Text(book.title, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        LazyColumn(Modifier.padding(horizontal = 12.dp)) {
            item {
                OutlinedTextField(question, { question = it }, Modifier.fillMaxWidth(), placeholder = { Text("Ask this book a question · اسأل الكتاب") },
                    trailingIcon = { IconButton(::ask) { Icon(Icons.AutoMirrored.Filled.Send, "Ask") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { ask() }))
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Ink)
                if (output.isNotEmpty()) Column(Modifier.padding(vertical = 10.dp).clip(RoundedCornerShape(10.dp)).background(Card).padding(12.dp)) {
                    Text(outTitle, color = Dim, fontSize = 12.sp); Text(output, color = Ink)
                }
                Text(if (OnDeviceAI.available) "Answers are written on this phone by Gemini Nano from the book's text." else "Extractive mode: answers quote the book's closest passages.",
                    color = Dim, fontSize = 12.sp)
                Text("Chapters", fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                if (units.isEmpty()) Text("Indexing… open the book once if this stays empty.", color = Dim)
            }
            itemsIndexed(units) { i, u ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(u.title, color = Ink, maxLines = 2, modifier = Modifier.weight(1f).clickable { LibraryStore.open(book, chapter = i) })
                    IconButton({ working = true; outTitle = "Summary · ${u.title}"; output = ""; scope.launch { output = OnDeviceAI.summarize(u.text, u.title); working = false } }) {
                        Icon(Icons.Filled.AutoAwesome, "Summarize", tint = Ink)
                    }
                    IconButton({
                        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "${book.title} · ${u.title}"); putExtra(Intent.EXTRA_TEXT, u.title + "\n\n" + u.text.take(400_000)) }
                        ctx.startActivity(Intent.createChooser(send, "Extract chapter"))
                    }) { Icon(Icons.Filled.Share, "Extract", tint = Ink) }
                }
            }
        }
    }
}

// MARK: Settings

@Composable
fun SettingsScreen() {
    var islamic by remember { mutableStateOf(ContentFilter.showIslamic) }
    var readerStyle by remember { mutableStateOf(ReaderStyle.load()) }
    var showThemes by remember { mutableStateOf(false) }
    var sub by remember { mutableStateOf<String?>(null) }
    var checkUpdates by remember { mutableStateOf(Updates.enabled) }
    var newCatalog by remember { mutableStateOf("") }
    var siteName by remember { mutableStateOf("") }
    var siteUrl by remember { mutableStateOf("") }
    var comicMode by remember { mutableStateOf(LibraryStore.prefStr("comics.defaultMode", "leftToRight")) }
    var keepAwake by remember { mutableStateOf(LibraryStore.prefStr("reader.keepAwake", "1") == "1") }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text("Appearance", color = Dim)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "Same as the device", "dark" to "Warm dark", "paper" to "Paper").forEach { (k, l) ->
                FilterChip(AsaTheme.mode == k, { AsaTheme.mode = k; LibraryStore.setPrefStr("appearance", k) }, label = { Text(l) })
            }
        }
        Text("Warm dark or Paper, the look of Asabunko. Readers keep their own themes.", color = Dim, fontSize = 12.sp)
        HorizontalDivider()
        Text("Content", color = Dim)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Show Islamic content", color = Ink, modifier = Modifier.weight(1f))
            Switch(islamic, { islamic = it; LibraryStore.setShowIslamic(it); ShelfCache.load(true) })
        }
        Text("Off by default: Islamic books are left out of shelves and search results.", color = Dim, fontSize = 12.sp)
        HorizontalDivider()
        Text("Reader", color = Dim)
        OutlinedButton({ showThemes = true }, Modifier.fillMaxWidth()) { Text("Themes & Settings (Aa)") }
        Text("Comics open", color = Ink)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReadingMode.entries.forEach { m -> FilterChip(comicMode == m.key, { comicMode = m.key; LibraryStore.setPrefStr("comics.defaultMode", m.key) }, label = { Text(m.label.substringBefore(" (")) }) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Keep the screen on in comics", color = Ink, modifier = Modifier.weight(1f))
            Switch(keepAwake, { keepAwake = it; LibraryStore.setPrefStr("reader.keepAwake", if (it) "1" else "0") })
        }
        TextButton({ AsaNav.push(AsaRoute.Stats) }) { Text("Reading stats", color = Accent) }
        HorizontalDivider()
        Text("Books", color = Dim)
        Row(Modifier.fillMaxWidth().clickable { sub = "lang" }.padding(vertical = 8.dp)) { Text("Book languages", color = Ink, modifier = Modifier.weight(1f)); Text(LangFilter.summary, color = Dim, maxLines = 1) }
        Row(Modifier.fillMaxWidth().clickable { sub = "sources" }.padding(vertical = 8.dp)) { Text("Sources", color = Ink, modifier = Modifier.weight(1f)); Text("${SourceRegistry.entries.size} sources · ${SourceRegistry.liveCount} live", color = Dim) }
        HorizontalDivider()
        Text("Updates", color = Dim)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Check for updates", color = Ink, modifier = Modifier.weight(1f))
            Switch(checkUpdates, { checkUpdates = it; Updates.enabled = it; if (it) LibraryStore.scope.launch { Updates.check(ctx) } })
        }
        Text("Libra asks GitHub once a day whether a newer version has been published and tells you with a notification.", color = Dim, fontSize = 12.sp)
        HorizontalDivider()
        Text("OPDS catalogs", color = Dim)
        LibraryStore.opdsCatalogs.toList().forEach { u ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(u, color = Ink, fontSize = 12.sp, modifier = Modifier.weight(1f))
                IconButton({ LibraryStore.removeCatalog(u) }) { Icon(Icons.Filled.Delete, null, tint = Dim) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newCatalog, { newCatalog = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("https://example.org/opds") })
            TextButton({ if (newCatalog.startsWith("http")) { LibraryStore.addCatalog(newCatalog.trim()); newCatalog = "" } }) { Text("Add") }
        }
        Text("Add a free, legal OPDS catalog (Calibre-web, Komga, Kavita and others) by URL or from the list. It's included in Search and can be browsed page by page. For a private server use https://user:password@host/opds. Sites on Libra's pirate-site list are refused.", color = Dim, fontSize = 12.sp)
        if (LibraryStore.opdsCatalogs.isNotEmpty()) TextButton({ AsaNav.push(AsaRoute.Catalogs) }) { Text("Browse my catalogs", color = Accent) }
        listOf("Project Gutenberg" to "https://www.gutenberg.org/ebooks.opds/", "Wolne Lektury (Polish)" to "https://wolnelektury.pl/opds/",
            "Ebooks libres et gratuits (French)" to "https://www.ebooksgratuits.com/opds/", "ManyBooks" to "https://manybooks.net/opds",
            "Feedbooks" to "https://catalog.feedbooks.com/catalog/index.atom").forEach { (n, u) ->
            Row(Modifier.fillMaxWidth().clickable { LibraryStore.addCatalog(u) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(n, color = Ink, modifier = Modifier.weight(1f)); Icon(if (LibraryStore.opdsCatalogs.contains(u)) Icons.Filled.Check else Icons.Filled.AddCircleOutline, null, tint = Ink)
            }
        }
        HorizontalDivider()
        Text("Your own server", color = Dim)
        Row(Modifier.fillMaxWidth().clickable { AsaNav.push(AsaRoute.SwSettings) }.padding(vertical = 8.dp)) {
            Text("Suwayomi server", color = Ink, modifier = Modifier.weight(1f)); Text(Suwayomi.base ?: "Not set", color = Dim, maxLines = 1)
        }
        if (Suwayomi.base != null) TextButton({ AsaNav.push(AsaRoute.SwSources) }) { Text("Browse the server", color = Accent) }
        Text("Connect a Suwayomi server that you run yourself. Libra only talks to the address you enter.", color = Dim, fontSize = 12.sp)
        HorizontalDivider()
        Text("Plugins", color = Dim)
        Row(Modifier.fillMaxWidth().clickable { AsaNav.push(AsaRoute.Plugins) }.padding(vertical = 8.dp)) {
            Text("Plugins", color = Ink, modifier = Modifier.weight(1f)); Text("${PluginStore.allowedPlugins.size} allowed", color = Dim)
        }
        Text("Add LNReader plugins and Paperback extensions, the formats Asabunko uses. Only licensed sources run; every request is checked.", color = Dim, fontSize = 12.sp)
        HorizontalDivider()
        Text("My web libraries", color = Dim)
        LibraryStore.userSites.toList().forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(s.name, color = Ink); Text(s.url, color = Dim, fontSize = 11.sp) }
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
        Text("Libra ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = Ink)
        Text("Libra searches only free, legal sources: Project Gutenberg, Standard Ebooks, Open Library and Internet Archive (open items only), DOAB, OAPEN, Wikisource and OPDS catalogs you add. It never uses LibGen, Anna's Archive, Z-Library or other pirate sites, and opens DRM-free files only. Web libraries are shown in a browser and are not copied.",
            color = Dim, fontSize = 12.sp)
        TextButton({ AsaNav.push(AsaRoute.About) }) { Text("License and credits (GPL-3.0, includes code from Asabunko by Stiven Gjekaj)") }
        TextButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/drjohnasaad/Libra"))) }) { Text("Source code (GPL-3.0) on GitHub") }
    }
    if (showThemes) ThemesSheet(readerStyle, { readerStyle = it }) { showThemes = false }
    when (sub) {
        "lang" -> { BackHandler { sub = null }; LanguageSettingsScreen { sub = null } }
        "sources" -> { BackHandler { sub = null }; SourcesSettingsScreen { sub = null } }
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
            Text(title, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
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
            Text("Saving to Libra…  ", color = Ink); LinearProgressIndicator(progress = { p }, Modifier.weight(1f), color = Ink)
        } } }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton({ web?.goBack() }, enabled = canBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = if (canBack) Ink else Dim) }
            IconButton({ web?.goForward() }, enabled = canFwd) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Forward", tint = if (canFwd) Ink else Dim) }
            IconButton({ web?.reload() }) { Icon(Icons.Filled.Refresh, "Reload", tint = Ink) }
            IconButton({ ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, current) }, "Share")) }) {
                Icon(Icons.Filled.Share, "Share", tint = Ink)
            }
            IconButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(current))) }) { Icon(Icons.Filled.OpenInBrowser, "Open in browser", tint = Ink) }
            IconButton({ LibraryStore.addSite(WebLibrary(title.ifEmpty { Uri.parse(current).host ?: "Site" }, "", current, true)); saved = true }) {
                Icon(if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, "Bookmark", tint = Ink)
            }
        }
    }
}
