package com.johnsaad.libra
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.layout.ContentScale

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun workFrom(b: LibraryBook): Work = Work(b.title, b.author, listOf(CatalogBook(id = b.id, title = b.title, author = b.author, source = b.source,
    coverUrl = b.coverUrl, language = b.language, license = b.license, pageUrl = b.origin.takeIf { it.startsWith("http") })))

/** Cover to show for a shelf book: remote cover, or the cover.jpg saved from the file. */
fun coverOf(b: LibraryBook): String? = b.coverUrl?.let { if (it.startsWith("file:") || it.startsWith("/")) java.io.File(LibraryStore.preparedDir(b), "cover.jpg").takeIf { f -> f.exists() }?.let { f -> "file://" + f.absolutePath } else it }

@Composable
fun DetailScreen(initial: Work) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var work by remember(initial.id) { mutableStateOf(initial) }
    val progress = remember(initial.id) { SearchProgress() }
    val sizes = remember { mutableStateMapOf<String, Long>() }
    var expanded by remember { mutableStateOf(false) }
    var showEditions by remember { mutableStateOf(false) }
    var worldOnly by remember { mutableStateOf(false) }
    var correcting by remember { mutableStateOf(false) }
    var editAbout by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var askOpen by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var toast by remember { mutableStateOf<String?>(null) }
    val main = work.books.first()
    val key = main.id
    val info = BookInfoStore.info(key)
    val owned = work.books.firstNotNullOfOrNull { LibraryStore.has(it) }
    val isbn = info?.isbn13?.ifEmpty { null } ?: info?.isbn10?.ifEmpty { null } ?: main.isbn
    fun copy(v: String) {
        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ISBN", v))
        toast = "Copied $v"; scope.launch { kotlinx.coroutines.delay(1400); toast = null }
    }

    suspend fun loadInfo(force: Boolean = false, t: String = work.title, a: String = work.author) {
        var local = ""; var words: Int? = null
        if (owned != null) {
            val units = withContext(Dispatchers.IO) { DeepMine.units(owned.id) }
            if (units.isNotEmpty()) {
                local = (units.take(40).joinToString(" · ") { it.title } + "\n\n" + units.joinToString("\n") { it.text }).take(9000)
                words = units.sumOf { u -> u.text.split(' ', '\n').count { it.isNotBlank() } }
            }
        }
        val base = BookInfo(cover = work.cover, author = a, about = main.summary, aboutSource = if (main.summary.isEmpty()) "" else main.source.label,
            isbn13 = main.isbn?.takeIf { it.length == 13 } ?: "", isbn10 = main.isbn?.takeIf { it.length == 10 } ?: "")
        BookInfoStore.load(key, t, a, main.isbn, main.language, if (main.id.startsWith("pg-")) main.id.removePrefix("pg-") else null, base, local, words, force)
        val i = BookInfoStore.info(key)
        if (owned != null && i != null) LibraryStore.update(owned.id) { x -> x.copy(coverUrl = x.coverUrl ?: i.cover, author = x.author.ifEmpty { i.author }) }
    }

    LaunchedEffect(initial.id) {
        // Where to find it: every catalog and world library, streamed
        val q = work.title.split(':', ';', '(').first().trim()
        val srcs = WorldLibraries.sources(q, LibraryStore.opdsCatalogs.toList(), main.isbn)
        progress.start(srcs.map { it.id to it.label })
        progress.job = scope.launch {
            for (s in srcs) launch {
                val r = timed(12_000) { s.run() }
                if (!progress.isRunning(s.id)) return@launch
                if (r == null) { progress.fail(s.id); return@launch }
                val matches = r.filter { keepBook(it) && (Matching.sameWork(main, it) || s.id == "hathi") && work.books.none { b -> b.id == it.id } }
                work = work.copy(books = work.books + matches)
                progress.done(s.id, matches.size)
                for (b in matches) {
                    val f = b.bestFile ?: continue
                    if (f.format == "wikisource") continue
                    launch(Dispatchers.IO) {
                        try {
                            Net.client.newCall(okhttp3.Request.Builder().url(f.url).head().header("User-Agent", Net.UA).build()).execute().use { rr ->
                                rr.body?.contentLength()?.takeIf { it > 0 }?.let { sizes[b.id] = it }
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
        }
        loadInfo()
    }
    DisposableEffect(initial.id) { onDispose { progress.stop() } }

    Box(Modifier.fillMaxSize().background(Bg)) {
        // Hero background: the cover, blurred and darkened (blur on Android 12+; a dark wash elsewhere).
        val heroCover = owned?.let { coverOf(it) } ?: work.cover ?: info?.cover
        if (heroCover != null) coil.compose.AsyncImage(model = heroCover, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(420.dp).blur(40.dp).alpha(0.5f))
        Box(Modifier.fillMaxWidth().height(420.dp).background(Brush.verticalGradient(listOf(Bg.copy(alpha = 0.35f), Bg.copy(alpha = 0.85f), Bg))))
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ progress.stop(); Nav.detail = null }) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
                Text("Book", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Refresh details") }, onClick = { menu = false; scope.launch { loadInfo(true) } })
                        DropdownMenuItem(text = { Text("Correct the match") }, onClick = { menu = false; correcting = true })
                        DropdownMenuItem(text = { Text("Edit “About”") }, onClick = { menu = false; editAbout = true })
                        if (owned != null) {
                            DropdownMenuItem(text = { Text("Share file / Open in…") }, onClick = { menu = false; Share.file(ctx, owned) })
                            if (owned.highlights.isNotEmpty()) DropdownMenuItem(text = { Text("Export highlights & notes") }, onClick = { menu = false; Share.highlights(ctx, owned) })
                        }
                        DropdownMenuItem(text = { Text("Share link") }, onClick = { menu = false; Share.link(ctx, work.title, work.author, owned?.origin ?: main.pageUrl) })
                    }
                }
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Header
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // 3D tilt that follows the finger and springs back when it lets go (or the drag is cancelled, e.g. by the scroll).
                    var tilt by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                    var dragging by remember { mutableStateOf(false) }
                    val shown by androidx.compose.animation.core.animateOffsetAsState(if (dragging) tilt else androidx.compose.ui.geometry.Offset.Zero,
                        if (dragging) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 260f), label = "tilt")
                    Box(Modifier.graphicsLayer { rotationY = shown.x / 12f; rotationX = -shown.y / 14f; cameraDistance = 12f * density }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { tilt = androidx.compose.ui.geometry.Offset.Zero; dragging = true },
                                onDragEnd = { dragging = false; tilt = androidx.compose.ui.geometry.Offset.Zero },
                                onDragCancel = { dragging = false; tilt = androidx.compose.ui.geometry.Offset.Zero }
                            ) { ch, d -> ch.consume(); tilt = (tilt + d).let { androidx.compose.ui.geometry.Offset(it.x.coerceIn(-80f, 80f), it.y.coerceIn(-80f, 80f)) } }
                        }) {
                        BadgedCover(work.title, work.author, heroCover, 170.dp, owned?.let { it.format to 0 } ?: work.badge(), owned?.progress)
                    }
                    Spacer(Modifier.height(14.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(work.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = FontFamily.Serif, textAlign = TextAlign.Center)
                        val author = work.author.ifEmpty { info?.author ?: "" }.ifEmpty { info?.aiAuthor ?: "" }
                        if (author.isNotEmpty()) Text(author, color = Dim)
                        val chips = listOf(owned?.format?.uppercase() ?: main.bestFile?.format?.uppercase() ?: "", info?.originalLanguage?.ifEmpty { null } ?: LangFilter.label(LangFilter.codeOf(main)).takeIf { LangFilter.codeOf(main).isNotEmpty() } ?: "",
                            info?.year ?: "", info?.pages?.let { "$it pages" } ?: "", info?.readingTime ?: "").filter { it.isNotEmpty() }
                        if (chips.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(chips) { c -> Text(c, color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 5.dp)) }
                        }
                        RatingLine(info)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            when {
                                owned != null -> Button({ LibraryStore.open(owned) }) { Text("Read") }
                                main.hasDirect -> {
                                    val p = LibraryStore.downloads[main.id]
                                    if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.width(90.dp), color = Color.White, trackColor = Card)
                                    else Button({ scope.launch { LibraryStore.download(main) } }) { Text("Download & read") }
                                    DownloadIcon(main.id, null, 30.dp) { scope.launch { LibraryStore.download(main, openWhenDone = false) } }
                                }
                                (main.readOnlineUrl ?: main.pageUrl) != null -> OutlinedButton({ Nav.browse(main.readOnlineUrl ?: main.pageUrl!!, main.source.label) }) { Text("Read online") }
                            }
                        }
                        if (key in BookInfoStore.loading) Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(12.dp), color = Color.White, strokeWidth = 1.5.dp); Text("  Fetching details…", color = Dim, fontSize = 11.sp)
                        }
                    }
                }
                // Summary
                val text = info?.about?.ifEmpty { null } ?: main.summary
                AnimatedVisibility(text.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
                    Column {
                        Text("About", fontWeight = FontWeight.Bold, color = Color.White)
                        Text(text, color = Color.White.copy(alpha = 0.88f), maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                            textAlign = if (TextTools.looksArabic(text.take(200))) TextAlign.End else TextAlign.Start, modifier = Modifier.fillMaxWidth())
                        if (text.length > 220) TextButton({ expanded = !expanded }, contentPadding = PaddingValues(0.dp)) { Text(if (expanded) "Less" else "More", fontSize = 12.sp) }
                    }
                }
                // ISBN
                if (info != null && (info.isbn13.isNotEmpty() || info.isbn10.isNotEmpty())) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("ISBN-13" to info.isbn13, "ISBN-10" to info.isbn10).filter { it.second.isNotEmpty() }.forEach { (l, v) ->
                        Column(Modifier.clip(RoundedCornerShape(10.dp)).background(Card).clickable { copy(v) }.padding(10.dp)) {
                            Text(l, color = Dim, fontSize = 11.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) { Text(v, color = Color.White, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold); Icon(Icons.Filled.ContentCopy, null, tint = Dim, modifier = Modifier.padding(start = 4.dp).size(12.dp)) }
                        }
                    }
                }
                // Facts
                if (info != null) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    @Composable fun fact(l: String, v: String) { if (v.isNotEmpty()) Row { Text(l, color = Dim, fontSize = 12.sp, modifier = Modifier.width(120.dp)); Text(v, color = Color.White, fontSize = 12.sp) } }
                    fact("First published", info.year)
                    if (info.year.isEmpty()) fact("Era", info.aiEra)
                    fact("Original language", info.originalLanguage.ifEmpty { info.aiLanguage })
                    fact("Genre", info.aiGenre)
                    fact("Key themes", info.aiThemes)
                    fact("Reading time", info.readingTime)
                    if (info.copiesSold.isNotEmpty()) fact("Copies sold", info.copiesSold)
                    if (info.subjects.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(info.subjects) { s -> Text(s, color = Color.White, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(50)).background(Card).padding(horizontal = 10.dp, vertical = 5.dp)) }
                    }
                    Row {
                        info.wikipediaUrl?.let { u -> TextButton({ Nav.browse(u, "Wikipedia") }) { Text("Wikipedia", fontSize = 12.sp) } }
                        info.olWorkUrl?.let { u -> TextButton({ Nav.browse(u, "Open Library") }) { Text("Open Library", fontSize = 12.sp) } }
                    }
                }
                // Editions
                if (info != null && ((info.editionCount ?: 0) > 0 || info.editions.isNotEmpty())) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).clickable { showEditions = !showEditions }.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Editions: ${info.editionCount ?: info.editions.size}", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Icon(if (showEditions) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Color.White)
                    }
                    val line = listOf(if (info.firstEdition.isEmpty()) "" else "First edition ${info.firstEdition}", if (info.latestEditionYear.isEmpty()) "" else "latest ${info.latestEditionYear}").filter { it.isNotEmpty() }
                    if (line.isNotEmpty()) Text(line.joinToString(" · "), color = Dim, fontSize = 12.sp)
                    if (info.editionStatement.isNotEmpty()) Text(info.editionStatement, color = Dim, fontSize = 11.sp)
                    if (showEditions) info.editions.take(40).forEach { e ->
                        Column(Modifier.padding(top = 8.dp)) {
                            Text(listOf(e.year, e.publisher, e.language.uppercase()).filter { it.isNotEmpty() }.joinToString(" · "), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            val t = listOf(e.title, e.editionName).filter { it.isNotEmpty() }.joinToString(" — ")
                            if (t.isNotEmpty()) Text(t, color = Dim, fontSize = 11.sp)
                            val isbns = listOf(e.isbn13, e.isbn10).filter { it.isNotEmpty() }
                            if (isbns.isNotEmpty()) Text("ISBN " + isbns.joinToString(" / "), color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.clickable { copy(isbns[0]) })
                        }
                    }
                }
                // Where to find it
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Where to find it", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                    Text("Found in ${work.sourceCount} source${if (work.sourceCount == 1) "" else "s"}", color = Dim, fontSize = 12.sp)
                }
                SearchProgressBar(progress, work.books.size)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!worldOnly, { worldOnly = false }, label = { Text("All") })
                    FilterChip(worldOnly, { worldOnly = true }, label = { Text("🌍 World libraries") })
                }
                work.books.filter { !worldOnly || it.source.isWorldLibrary }.forEach { b ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(b.source.display, fontWeight = FontWeight.Bold, color = Color.White)
                            b.badge?.let { Spacer(Modifier.width(8.dp)); FormatBadge(it.first, it.second) }
                            Spacer(Modifier.weight(1f))
                            Text(WebSearch.sizeText(sizes[b.id]), color = Dim, fontSize = 12.sp)
                            if (b.hasDirect) { Spacer(Modifier.width(8.dp)); DownloadIcon(b.id, LibraryStore.has(b)) { scope.launch { LibraryStore.download(b, openWhenDone = false) } } }
                        }
                        val fmts = when {
                            b.wikisourceTitle != null -> "Web text → reader"
                            b.iaIdentifier != null && b.files.isEmpty() -> "EPUB / PDF / text (checked on download)"
                            b.files.isEmpty() -> if (b.readOnlineUrl != null) "Read online" else "Catalogue record"
                            else -> b.formatList.joinToString(" · ") { it.uppercase() }
                        }
                        Text(fmts, color = Dim, fontSize = 12.sp)
                        if (b.title != work.title) Text(b.title, fontSize = 12.sp, maxLines = 2, color = Color.White)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val have = LibraryStore.has(b)
                            if (have != null) OutlinedButton({ LibraryStore.open(have) }) { Text("Read") }
                            else b.readOnlineUrl?.let { u -> OutlinedButton({ Nav.browse(u, b.source.label) }) { Text("Read online") } }
                            Spacer(Modifier.weight(1f))
                            b.pageUrl?.let { p -> TextButton({ Nav.browse(p, b.source.label) }) { Text("Open page", fontSize = 12.sp) } }
                        }
                    }
                }
                // Similar books · More by this author
                SimilarRows(Similar.Seed(work.title, work.author.ifEmpty { info?.author ?: "" }, (info?.subjects ?: emptyList()) + main.subjects, LangFilter.codeOf(main)))
                // Link-only libraries
                Text("More world libraries", fontWeight = FontWeight.Bold, color = Color.White)
                Text("These libraries have no free API; Libra opens their own search.", color = Dim, fontSize = 12.sp)
                SourceRegistry.linkSources.filter { it.category != "papers" }.forEach { e ->
                    SourceRow((if (e.flag.isEmpty()) "" else e.flag + " ") + "Search on ${e.name}", e.domain) { Nav.browse(e.link(work.title + if (work.author.isEmpty()) "" else " " + work.author), e.name) }
                }
                WorldLibraries.linkLibraries.forEach { l ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card)
                        .clickable { Nav.browse(WorldLibraries.linkUrl(l, work.title + if (work.author.isEmpty()) "" else " " + work.author, isbn), l.name) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(l.flag + "  " + if (l.name.contains("WorldCat")) l.name else "Search on ${l.name}", color = Color.White, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = Dim, modifier = Modifier.size(16.dp))
                    }
                }
                BuySection(work.title, work.author, isbn)
                Text("Search the web libraries", fontWeight = FontWeight.Bold, color = Color.White)
                LibraryStore.allSites.forEach { site ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card).clickable { Nav.browse(site.searchUrl(work.title), site.name) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Search, null, tint = Color.White)
                        Text("  Search on ${site.name}", color = Color.White, modifier = Modifier.weight(1f))
                        Text(android.net.Uri.parse(site.url).host ?: "", color = Dim, fontSize = 11.sp)
                    }
                }
                Button({ Nav.webSearch = WebSearchRequest(work.title, work.author, isbn, info?.altTitles ?: emptyMap()) }, Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Card, contentColor = Color.White)) {
                    Icon(Icons.Filled.Public, null); Text("  Search the web in every language")
                }
                // Ask (tucked away)
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().clickable { askOpen = !askOpen }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.QuestionAnswer, null, tint = Dim, modifier = Modifier.size(16.dp))
                        Text("  Ask about this book", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Icon(if (askOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Dim)
                    }
                    if (askOpen) {
                        OutlinedTextField(question, { question = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Ask about this book · اسأل عن الكتاب") },
                            trailingIcon = { IconButton({
                                val q = question.trim(); if (q.isNotEmpty()) scope.launch {
                                    var units = if (owned != null) withContext(Dispatchers.IO) { DeepMine.units(owned.id) } else emptyList()
                                    if (units.isEmpty() && info != null) units = listOf(DeepMine.Section(info.aboutSource.ifEmpty { "About" }, (listOf(info.about, main.summary) + info.subjects).joinToString("\n\n")))
                                    answer = OnDeviceAI.answer(q, units, work.title)
                                }
                            }) { Icon(Icons.AutoMirrored.Filled.Send, "Ask") } },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send))
                        if (answer.isNotEmpty()) Text(answer, color = Color.White, modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).background(Card).padding(10.dp))
                        Text(if (owned != null) "Answers come only from this book's text." else "Answers come only from the descriptions Libra found.", color = Dim, fontSize = 11.sp)
                    }
                }
                // Honest source note
                if (info != null) {
                    val parts = listOf(
                        if (info.about.isEmpty()) "" else "Summary: " + if (info.aiAbout) "on-device AI" else info.aboutSource,
                        if (listOf(info.aiThemes, info.aiGenre, info.aiEra, info.aiLanguage, info.aiAuthor).all { it.isEmpty() }) "" else "Themes, genre and guesses: on-device AI (from the book's text and descriptions)",
                        if (info.ratingSource.isEmpty()) "" else "Rating: ${info.ratingSource}",
                        if (info.editions.isEmpty()) "" else "Editions: Open Library").filter { it.isNotEmpty() }
                    if (parts.isNotEmpty()) Text(parts.joinToString(" · "), color = Dim.copy(alpha = 0.8f), fontSize = 10.sp)
                }
                Spacer(Modifier.height(40.dp))
            }
        }
        toast?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(top = 56.dp).clip(RoundedCornerShape(10.dp)).background(Card).padding(10.dp)) }
    }

    if (correcting) {
        var t by remember { mutableStateOf(info?.queryTitle?.ifEmpty { null } ?: work.title) }
        var a by remember { mutableStateOf(work.author) }
        AlertDialog(onDismissRequest = { correcting = false }, title = { Text("Correct the match") },
            text = { Column { OutlinedTextField(t, { t = it }, label = { Text("Title") }); OutlinedTextField(a, { a = it }, label = { Text("Author") }) } },
            confirmButton = { TextButton({ correcting = false; scope.launch { loadInfo(true, t, a) } }) { Text("Search again") } },
            dismissButton = { TextButton({ correcting = false }) { Text("Cancel") } })
    }
    if (editAbout) {
        var d by remember { mutableStateOf(info?.about ?: "") }
        AlertDialog(onDismissRequest = { editAbout = false }, title = { Text("About") },
            text = { OutlinedTextField(d, { d = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp)) },
            confirmButton = { TextButton({ editAbout = false; BookInfoStore.set(key, (info ?: BookInfo()).copy(about = d, aboutSource = "Edited by you", aiAbout = false, edited = true)) }) { Text("Save") } },
            dismissButton = { TextButton({ editAbout = false }) { Text("Cancel") } })
    }
}
