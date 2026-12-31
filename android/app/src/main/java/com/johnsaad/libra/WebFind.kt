package com.johnsaad.libra

import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request

data class WebSearchRequest(val title: String, val author: String, val isbn: String?, val altTitles: Map<String, String>)

/** One web result: the page where the book was found, plus a direct file when Libra verified one. */
data class WebResult(val key: String, val page: String, val title: String, val snippet: String, val domain: String, val lang: String, val engine: String,
                     val candidate: String? = null, val iaId: String? = null, val direct: String? = null, val format: String? = null, val size: Long? = null,
                     val check: Int = 0) // 0 pending, 1 direct, 2 page only

object WebFind {
    val languages = listOf("" to "All", "ar" to "العربية", "en" to "English", "fr" to "Français", "de" to "Deutsch", "es" to "Español", "it" to "Italiano",
        "pt" to "Português", "ru" to "Русский", "el" to "Ελληνικά", "tr" to "Türkçe", "fa" to "فارسی", "he" to "עברית", "zh" to "中文", "ja" to "日本語")
    val fileExts = setOf("pdf", "epub", "mobi", "azw3", "fb2", "docx")
    const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36"

    fun detect(s: String, fallback: String): String {
        val c = mutableMapOf<String, Int>()
        for (ch in s.take(300)) {
            val k = when (ch.code) { in 0x0600..0x06FF, in 0x0750..0x077F -> "ar"; in 0x0400..0x04FF -> "ru"; in 0x0370..0x03FF -> "el"; in 0x0590..0x05FF -> "he"
                in 0x3040..0x30FF -> "ja"; in 0x4E00..0x9FFF -> "zh"; else -> null } ?: continue
            c[k] = (c[k] ?: 0) + 1
        }
        val best = c.maxByOrNull { it.value } ?: return fallback
        if (best.value < 3) return fallback
        if (best.key == "ar" && (s.contains('پ') || s.contains('گ'))) return "fa"
        return best.key
    }

    fun normKey(u: String): String {
        var s = u.lowercase().substringBefore('#')
        for (p in listOf("https://", "http://", "www.")) if (s.startsWith(p)) s = s.removePrefix(p)
        return s.trimEnd('/')
    }

    private fun ext(u: String) = u.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()

    suspend fun html(url: String): String? = withContext(Dispatchers.IO) {
        try {
            Net.client.newCall(Request.Builder().url(url).header("User-Agent", BROWSER_UA).header("Accept", "text/html,application/xhtml+xml").build()).execute().use { r ->
                if (r.code == 200) r.body?.string() else null
            }
        } catch (e: Exception) { null }
    }

    fun make(u: String, title: String, snippet: String, lang: String, engine: String): WebResult? {
        if (!WebSearch.allowed(u)) return null
        val host = Uri.parse(u).host ?: return null
        val t = TextTools.plain(title); val sn = TextTools.plain(snippet)
        if (!ContentFilter.showIslamic && ContentFilter.isIslamic("$t $sn")) return null
        return WebResult(normKey(u), u, t.ifEmpty { host }, sn, host.removePrefix("www."), detect("$t $sn", lang), engine)
    }

    suspend fun duck(q: String, lang: String): List<WebResult> {
        val out = mutableListOf<WebResult>()
        html(Net.url("https://html.duckduckgo.com/html/", mapOf("q" to q)))?.let { page ->
            for (block in page.split("result__body").drop(1)) {
                val a = Formats.matches(block, "<a[^>]*class=\"result__a\"[^>]*>.*?</a>").firstOrNull() ?: continue
                var href = TextTools.decodeEntities(Formats.attr(a, "href") ?: continue)
                if (href.startsWith("//")) href = "https:$href"
                Uri.parse(href).getQueryParameter("uddg")?.let { href = it }
                if (href.contains("duckduckgo.com/y.js")) continue
                val snip = Formats.matches(block, "class=\"result__snippet\"[^>]*>(.*?)</a>", 1).firstOrNull() ?: ""
                make(href, a, snip, lang, "DuckDuckGo")?.let { out.add(it) }
            }
        }
        if (out.isEmpty()) html(Net.url("https://lite.duckduckgo.com/lite/", mapOf("q" to q)))?.let { lite ->
            val links = Formats.matches(lite, "<a[^>]*class=['\"]result-link['\"][^>]*>.*?</a>")
            val snips = Formats.matches(lite, "class=['\"]result-snippet['\"][^>]*>(.*?)</td>", 1)
            links.forEachIndexed { i, a ->
                var href = TextTools.decodeEntities(Formats.attr(a, "href") ?: return@forEachIndexed)
                if (href.startsWith("//")) href = "https:$href"
                Uri.parse(href).getQueryParameter("uddg")?.let { href = it }
                make(href, a, snips.getOrElse(i) { "" }, lang, "DuckDuckGo")?.let { out.add(it) }
            }
        }
        return out
    }

    suspend fun bing(q: String, lang: String): List<WebResult> {
        val params = mutableMapOf("q" to q, "count" to "30"); if (lang.isNotEmpty()) params["setlang"] = lang
        val page = html(Net.url("https://www.bing.com/search", params)) ?: return emptyList()
        return page.split("<li class=\"b_algo\"").drop(1).mapNotNull { block ->
            val title = Formats.matches(block, "<h2[^>]*>(.*?)</h2>", 1).firstOrNull() ?: ""
            var href = Formats.matches(block, "<h2[^>]*>\\s*<a[^>]*href=\"(https?://[^\"]+)\"", 1).firstOrNull()
                ?: Formats.matches(block, "class=\"b_algoheader\"[^>]*>\\s*<a[^>]*href=\"(https?://[^\"]+)\"", 1).firstOrNull()
                ?: Formats.matches(block, "href=\"(https?://[^\"]+)\"", 1).firstOrNull() ?: return@mapNotNull null
            href = TextTools.decodeEntities(href)
            val uri = Uri.parse(href)
            if (uri.host?.contains("bing.com") == true) uri.getQueryParameter("u")?.takeIf { it.startsWith("a1") }?.let { u ->
                try { href = String(Base64.decode(u.drop(2), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)) } catch (_: Exception) {}
            }
            make(href, title, Formats.matches(block, "<p[^>]*>(.*?)</p>", 1).firstOrNull() ?: "", lang, "Bing")
        }
    }

    suspend fun mojeek(q: String, lang: String): List<WebResult> {
        val page = html(Net.url("https://www.mojeek.com/search", mapOf("q" to q))) ?: return emptyList()
        return page.split("<li").drop(1).filter { it.contains("class=\"title\"") }.mapNotNull { block ->
            val a = Formats.matches(block, "<a[^>]*class=\"title\"[^>]*>.*?</a>").firstOrNull() ?: return@mapNotNull null
            val href = Formats.attr(a, "href") ?: return@mapNotNull null
            make(TextTools.decodeEntities(href), a, Formats.matches(block, "<p class=\"s\"[^>]*>(.*?)</p>", 1).firstOrNull() ?: "", lang, "Mojeek")
        }
    }

    suspend fun archive(q: String, lang: String): List<WebResult> = Catalogs.internetArchive(Catalogs.iaQuote(q), 25).mapNotNull { b ->
        val p = b.pageUrl ?: return@mapNotNull null
        make(p, b.title, (listOf(b.author) + b.subjects.take(3)).filter { it.isNotEmpty() }.joinToString(" · "), if (b.language.isEmpty()) lang else b.language.take(2), "Internet Archive")
            ?.copy(iaId = b.iaIdentifier)
    }

    suspend fun google(q: String, lang: String): List<WebResult> {
        val params = mutableMapOf("q" to q, "filter" to "free-ebooks", "maxResults" to "20"); if (lang.isNotEmpty()) params["langRestrict"] = lang
        val items = Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", params))?.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val it = items.getJSONObject(i)
            val v = it.optJSONObject("volumeInfo") ?: return@mapNotNull null
            val link = v.optString("infoLink").ifEmpty { v.optString("previewLink") }.ifEmpty { return@mapNotNull null }
            val a = it.optJSONObject("accessInfo")
            val snippet = it.optJSONObject("searchInfo")?.optString("textSnippet")?.ifEmpty { null }
                ?: (v.optJSONArray("authors")?.let { x -> (0 until x.length()).joinToString(", ") { k -> x.optString(k) } } ?: "")
            make(link, v.optString("title"), snippet, v.optString("language").ifEmpty { lang }, "Google Books")?.copy(
                candidate = a?.optJSONObject("epub")?.optString("downloadLink")?.ifEmpty { null } ?: a?.optJSONObject("pdf")?.optString("downloadLink")?.ifEmpty { null })
        }
    }

    /** Ranged GET: 200/206, real PDF/EPUB/MOBI/FB2/DOCX bytes, size. */
    suspend fun probe(url: String): Triple<String, String, Long?>? = withContext(Dispatchers.IO) {
        if (!WebSearch.allowed(url)) return@withContext null
        try {
            Net.client.newCall(Request.Builder().url(url).header("Range", "bytes=0-4095").header("User-Agent", BROWSER_UA).build()).execute().use { r ->
                if (r.code != 200 && r.code != 206) return@withContext null
                val final = r.request.url.toString()
                if (!WebSearch.allowed(final)) return@withContext null
                val src = r.body?.source() ?: return@withContext null
                src.request(4096)
                val b = src.buffer.snapshot().toByteArray().take(4096).toByteArray()
                if (b.size < 8) return@withContext null
                fun at(i: Int) = b[i].toInt() and 0xFF
                val head = String(b, Charsets.ISO_8859_1)
                val fmt = when {
                    at(0) == 0x25 && at(1) == 0x50 && at(2) == 0x44 && at(3) == 0x46 -> "pdf"
                    at(0) == 0x50 && at(1) == 0x4B && head.contains("application/epub+zip") -> "epub"
                    at(0) == 0x50 && at(1) == 0x4B && (head.contains("word/") || ext(final) == "docx") -> "docx"
                    b.size > 68 && String(b, 60, 8, Charsets.ISO_8859_1) == "BOOKMOBI" -> if (ext(final) == "azw3") "azw3" else "mobi"
                    head.contains("<FictionBook") -> "fb2"
                    else -> null
                } ?: return@withContext null
                val size = r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: r.body?.contentLength()?.takeIf { r.code == 200 && it > 0 }
                Triple(final, fmt, size)
            }
        } catch (e: Exception) { null }
    }

    suspend fun verify(r: WebResult, title: String): WebResult {
        fun done(p: Triple<String, String, Long?>) = r.copy(direct = p.first, format = p.second, size = p.third, check = 1)
        val page = r.copy(check = 2)
        r.iaId?.let { ia -> Catalogs.resolveIA(ia)?.let { f -> probe(f.url)?.let { return done(it) } }; return page }
        r.candidate?.let { c -> probe(c)?.let { return done(it) } }
        if (ext(r.page) in fileExts) probe(r.page)?.let { return done(it) }
        val h = html(r.page) ?: return page
        val cands = LinkedHashSet<String>()
        for (href in Formats.matches(h, "href\\s*=\\s*[\"']([^\"'#]+)[\"']", 1)) {
            val u = Net.resolve(r.page, TextTools.decodeEntities(href))
            if (!u.startsWith("http") || ext(u) !in fileExts || !WebSearch.allowed(u)) continue
            cands.add(u)
        }
        fun name(u: String) = try { java.net.URLDecoder.decode(u.substringBefore('?').substringAfterLast('/').substringBeforeLast('.'), "UTF-8") } catch (e: Exception) { u }.replace(Regex("[-_+.]"), " ")
        val ranked = cands.sortedWith(compareBy({ if (Matching.similar(title, name(it), 0.4)) 0 else 1 }, { if (ext(it) == "epub") 0 else 1 }))
        for (u in ranked.take(4)) probe(u)?.let { return done(it) }
        return page
    }
}

@Composable
fun WebSearchScreen(req: WebSearchRequest, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(listOf(req.title, req.author.split(',').first()).filter { it.isNotBlank() }.joinToString(" ")) }
    var language by remember { mutableStateOf("") }
    var langMenu by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<WebResult>() }
    val variants = remember { mutableStateListOf<Pair<String, String>>() }
    val progress = remember { SearchProgress() }
    val checks = remember { mutableListOf<Job>() }

    fun sortDirectFirst() {
        val rank = { r: WebResult -> when (r.check) { 1 -> 0; 0 -> 1; else -> 2 } }
        val sorted = results.withIndex().sortedWith(compareBy({ rank(it.value) }, { it.index })).map { it.value }
        if (sorted.map { it.key } != results.map { it.key }) { results.clear(); results.addAll(sorted) }
    }
    fun check(r: WebResult, title: String) {
        checks.add(scope.launch {
            val v = checkGate.withPermit { timed(20_000) { WebFind.verify(r, title) } } ?: r.copy(check = 2)
            val i = results.indexOfFirst { it.key == r.key }
            if (i >= 0) { results[i] = v; sortDirectFirst() }
        })
    }
    fun launchJobs(vs: List<Pair<String, String>>, author: String, title: String, first: Boolean, isbn: String?) {
        val a = author.split(',').first().trim()
        val jobs = mutableListOf<Triple<String, String, suspend () -> List<WebResult>>>()
        vs.forEachIndexed { i, (l, t) ->
            val lang = l.ifEmpty { language }
            val tag = if (lang.isEmpty()) "" else " · $lang"
            val q1 = "\"$t\" ${if (TextTools.looksArabic(t)) "" else a} (pdf OR epub)".trim()
            jobs.add(Triple("ddg$t", "DuckDuckGo$tag") { WebFind.duck(q1, lang) })
            if (i < 3) {
                jobs.add(Triple("bing$t", "Bing$tag") { WebFind.bing(q1, lang) })
                jobs.add(Triple("mojeek$t", "Mojeek$tag") { WebFind.mojeek("$t $a pdf", lang) })
                jobs.add(Triple("ia$t", "Internet Archive$tag") { WebFind.archive(t, lang) })
            }
            if (TextTools.looksArabic(t)) jobs.add(Triple("ddgar$t", "DuckDuckGo · كتاب pdf") { WebFind.duck("$t كتاب pdf", "ar") })
        }
        if (first) { val gq = isbn?.let { "isbn:$it" } ?: vs.firstOrNull()?.second ?: title; jobs.add(Triple("gb", "Google Books") { WebFind.google(gq, language) }) }
        jobs.forEach { progress.add(it.first, it.second) }
        for ((id, _, job) in jobs) scope.launch {
            val r = timed(12_000) { job() }
            if (!progress.isRunning(id)) return@launch
            if (r == null) { progress.fail(id); return@launch }
            var added = 0
            for (x in r) if (results.none { it.key == x.key }) { results.add(x); added++; check(x, title) }
            progress.done(id, added)
        }
    }
    fun run() {
        val q = query.trim(); if (q.isEmpty()) return
        progress.reset(); checks.forEach { it.cancel() }; checks.clear(); results.clear(); variants.clear()
        val same = req.title.isNotEmpty() && q.startsWith(req.title)
        val title = if (same) req.title else q
        val author = if (same) req.author else ""
        val alts = if (same) req.altTitles else emptyMap()
        variants.add((if (language.isNotEmpty() && alts[language] == null) language else "") to title)
        for ((l, t) in alts.toSortedMap()) if ((language.isEmpty() || l == language) && variants.none { it.second.equals(t, true) } && variants.size < 8) variants.add(l to t)
        launchJobs(variants.toList(), author, title, true, if (same) req.isbn else null)
        if (alts.isEmpty() && title.isNotEmpty()) scope.launch {
            val i = BookInfoService.lookup(title, author, if (same) req.isbn else null, "", null)
            val fresh = i.altTitles.toSortedMap().filter { (l, t) -> (language.isEmpty() || l == language) && variants.none { it.second.equals(t, true) } }.toList().take(8 - variants.size)
            if (fresh.isNotEmpty()) { variants.addAll(fresh); launchJobs(fresh, author, title, false, null) }
        }
    }
    LaunchedEffect(Unit) { run() }
    DisposableEffect(Unit) { onDispose { progress.stop(); checks.forEach { it.cancel() } } }

    val shown = if (language.isEmpty()) results else results.filter { it.lang == language || it.lang.isEmpty() }
    val direct = results.count { it.check == 1 }
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            Text("Search the web", color = Color.White, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Any language · أي لغة") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { run() }))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            AssistChip(onClick = { langMenu = true }, label = { Text(WebFind.languages.first { it.first == language }.second) }, leadingIcon = { Icon(Icons.Filled.Language, null) })
                            DropdownMenu(langMenu, { langMenu = false }) {
                                WebFind.languages.forEach { (k, l) -> DropdownMenuItem(text = { Text(l) }, onClick = { language = k; langMenu = false },
                                    trailingIcon = { if (k == language) Icon(Icons.Filled.Check, null) }) }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (progress.running) OutlinedButton({ progress.stop(); checks.forEach { it.cancel() } }) { Icon(Icons.Filled.Stop, null); Text(" Stop") }
                        else Button({ run() }) { Icon(Icons.Filled.Search, null); Text(" Search") }
                    }
                    if (variants.size > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(variants.toList()) { (l, t) ->
                            Text((if (l.isEmpty()) "" else l.uppercase() + " · ") + t, color = Color.White, fontSize = 11.sp, maxLines = 1,
                                modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                    SearchProgressBar(progress, shown.size, "$direct direct file${if (direct == 1) "" else "s"}")
                    Text("Shows every page where the book was found. “Direct file” means Libra checked the link: it answers, and it is a real PDF/EPUB/MOBI/FB2/DOCX file. Pirate sites (LibGen, Anna's Archive, Z-Library and mirrors) are hidden. Nothing downloads until you tap.",
                        color = Dim, fontSize = 11.sp)
                }
            }
            items(shown, key = { it.key }) { r ->
                Column(Modifier.fillMaxWidth().animateItemPlacement().clip(RoundedCornerShape(10.dp)).background(Card).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(r.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, fontSize = 14.sp)
                            if (r.snippet.isNotEmpty()) Text(r.snippet, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 3)
                        }
                        if (r.check == 1 && r.direct != null) DownloadIcon(r.direct, LibraryStore.books.firstOrNull { it.origin == r.direct }, 30.dp) {
                            scope.launch { LibraryStore.addByLink(r.direct, r.title, open = false) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (r.lang.isNotEmpty()) Tag(r.lang.uppercase())
                        when (r.check) {
                            0 -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(10.dp), color = Dim, strokeWidth = 1.5.dp); Text(" Checking…", color = Dim, fontSize = 11.sp) }
                            1 -> { Tag("Direct file", true); r.format?.let { FormatBadge(it) }; r.size?.let { Text(WebSearch.sizeText(it), color = Dim, fontSize = 11.sp) } }
                            else -> Tag("Page only")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Link, null, tint = Dim, modifier = Modifier.size(12.dp))
                        Text(" ${r.domain} · ${r.engine}", color = Dim, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        TextButton({ Nav.browse(r.page, r.domain) }) { Text("Open page", fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
fun Tag(t: String, filled: Boolean = false) {
    Text(t, color = if (filled) Color.Black else Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (filled) Color.White else Bg).padding(horizontal = 6.dp, vertical = 2.dp))
}
