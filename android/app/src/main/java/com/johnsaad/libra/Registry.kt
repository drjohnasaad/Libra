package com.johnsaad.libra

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

@Serializable
data class SourceEntry(
    val id: String, val name: String, val type: String, val adapter: String, val builtin: String = "", val url: String = "", val host: String = "",
    val site: String = "", val category: String = "general", val languages: List<String> = listOf("*"), val flag: String = "", val defaultOn: Boolean = true,
    val islamic: Boolean = false, val verified: String? = null, val check: String? = null, val note: String = "",
) {
    val isLive get() = type == "live"
    val domain: String get() = try { URI(site.ifEmpty { url }).host ?: "" } catch (e: Exception) { "" }
    fun link(q: String) = url.replace("{q}", URLEncoder.encode(q, "UTF-8").replace("+", "%20"))
}

@Serializable
data class RegistryFile(val version: Int = 1, val sources: List<SourceEntry> = emptyList(), val blocklist: List<String> = emptyList())

/** Shared/sources.json (bundled in both apps): 100+ free, legal sources, live (searched in-app) or link ("Search on …"). */
object SourceRegistry {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    val file: RegistryFile by lazy {
        try { json.decodeFromString(RegistryFile.serializer(), LibraApp.ctx.assets.open("sources.json").bufferedReader().readText()) } catch (e: Exception) { RegistryFile() }
    }
    val entries get() = file.sources
    val blocklist get() = file.blocklist
    var version by mutableIntStateOf(0)
    private fun set(k: String) = LibraryStore.prefStr(k, "").split(",").filter { it.isNotEmpty() }.toMutableSet()
    fun isOn(e: SourceEntry): Boolean {
        if (e.islamic && !ContentFilter.showIslamic) return false
        if (set("sources.off").contains(e.id)) return false
        return e.defaultOn || set("sources.on").contains(e.id)
    }
    fun setOn(e: SourceEntry, v: Boolean) {
        val off = set("sources.off"); val on = set("sources.on")
        if (v) { off.remove(e.id); if (!e.defaultOn) on.add(e.id) } else { off.add(e.id); on.remove(e.id) }
        LibraryStore.setPrefStr("sources.off", off.joinToString(",")); LibraryStore.setPrefStr("sources.on", on.joinToString(","))
        version++
    }
    fun wanted(e: SourceEntry): Boolean {
        if (!isOn(e)) return false
        val sel = LangFilter.active
        return sel.isEmpty() || e.languages.contains("*") || e.languages.any { it in sel }
    }
    val liveCount get() = entries.count { it.isLive }
    val linkSources get() = entries.filter { !it.isLive && wanted(it) }
    val extraLive get() = entries.filter { it.isLive && it.adapter != "builtin" && wanted(it) }
    fun builtinOn(id: String) = entries.firstOrNull { it.builtin == id || it.id == id }?.let { wanted(it) } ?: true
    fun blocked(url: String?): Boolean { val s = url?.lowercase() ?: return false; return blocklist.any { s.contains(it) } || WebSearch.blocked.any { s.contains(it) } }
    val categories = listOf("general" to "General · عام", "arabic" to "Arabic · عربي", "christian" to "Christian · مسيحي", "academic" to "Academic · أكاديمي",
        "national" to "World libraries · مكتبات وطنية", "children" to "Children · أطفال", "comics" to "Comics · كوميكس", "audio" to "Audio · صوتي",
        "papers" to "Papers · أبحاث", "islamic" to "Islamic · إسلامي")
}

/** Settings › Book languages. Books on My Shelf are never filtered. */
object LangFilter {
    var bypass by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
    var selected: Set<String>
        get() = LibraryStore.prefStr("bookLanguages", "").split(",").filter { it.isNotEmpty() }.toSet()
        set(v) { LibraryStore.setPrefStr("bookLanguages", v.joinToString(",")); revision++ }
    var hideUnknown: Boolean
        get() = LibraryStore.prefStr("hideUnknownLanguage", "0") == "1"
        set(v) { LibraryStore.setPrefStr("hideUnknownLanguage", if (v) "1" else "0"); revision++ }
    val active: Set<String> get() = if (bypass) emptySet() else selected
    private val codes3 = mapOf("eng" to "en", "ara" to "ar", "fre" to "fr", "fra" to "fr", "ger" to "de", "deu" to "de", "spa" to "es", "ita" to "it", "rus" to "ru",
        "por" to "pt", "lat" to "la", "gre" to "el", "ell" to "el", "grc" to "el", "pol" to "pl", "chi" to "zh", "zho" to "zh", "jpn" to "ja", "heb" to "he", "per" to "fa",
        "fas" to "fa", "ukr" to "uk", "dut" to "nl", "nld" to "nl", "swe" to "sv", "cze" to "cs", "ces" to "cs", "tur" to "tr", "arm" to "hy", "hye" to "hy", "kor" to "ko",
        "hun" to "hu", "rum" to "ro", "ron" to "ro", "srp" to "sr", "ben" to "bn", "tam" to "ta", "vie" to "vi", "cat" to "ca", "dan" to "da", "nor" to "no", "fin" to "fi",
        "cop" to "cop", "syr" to "syr", "hin" to "hi", "urd" to "ur", "ind" to "id")
    private val names = mapOf("english" to "en", "arabic" to "ar", "french" to "fr", "german" to "de", "spanish" to "es", "italian" to "it", "russian" to "ru",
        "portuguese" to "pt", "latin" to "la", "greek" to "el", "polish" to "pl", "chinese" to "zh", "japanese" to "ja", "hebrew" to "he", "persian" to "fa", "dutch" to "nl",
        "coptic" to "cop", "syriac" to "syr", "العربية" to "ar", "عربي" to "ar")
    fun code(raw: String): String {
        val l = raw.lowercase().trim(); if (l.isEmpty()) return ""
        names[l]?.let { return it }
        val head = l.split('-', '_', ',', ';').first()
        if (head.length == 3) codes3[head]?.let { return it }
        if (head.length == 2) return head
        return names.entries.firstOrNull { l.startsWith(it.key) }?.value ?: head
    }
    fun codeOf(b: CatalogBook): String = code(b.language).ifEmpty { if (TextTools.looksArabic(b.title)) "ar" else "" }
    fun allows(b: CatalogBook): Boolean {
        val sel = active; if (sel.isEmpty()) return true
        val c = codeOf(b); if (c.isEmpty()) return !hideUnknown
        return c in sel
    }
    val all = listOf("ar", "en", "fr", "de", "es", "it", "ru", "pt", "el", "la", "cop", "syr", "pl", "nl", "sv", "da", "no", "fi", "cs", "hu", "ro", "sr", "uk",
        "tr", "fa", "he", "hy", "hi", "ur", "bn", "ta", "zh", "ja", "ko", "vi", "id", "ca")
    fun label(c: String): String = when (c) {
        "cop" -> "Coptic · القبطية"; "syr" -> "Syriac · السريانية"
        else -> { val en = Locale(c).getDisplayLanguage(Locale.ENGLISH); val nat = Locale(c).getDisplayLanguage(Locale(c)); if (nat.isEmpty() || nat == en) en else "$en · $nat" }
    }
    val summary: String get() = selected.let { s -> if (s.isEmpty()) "All languages" else s.sortedBy { listOf("ar", "en").indexOf(it).let { i -> if (i < 0) 99 else i } }.joinToString(", ") { Locale(it).getDisplayLanguage(Locale.ENGLISH) } }
}

/** Islamic filter, language filter and pirate blocklist for every list. */
fun keepBook(b: CatalogBook): Boolean = !ContentFilter.hides(b) && LangFilter.allows(b) && !SourceRegistry.blocked(b.pageUrl) && b.files.none { SourceRegistry.blocked(it.url) }

@Composable
fun LanguageChip(onChange: () -> Unit) {
    if (LangFilter.selected.isEmpty()) return
    val bypass = LangFilter.bypass
    AssistChip({ LangFilter.bypass = !LangFilter.bypass; onChange() }, label = { Text(if (bypass) "Showing all languages · Filter again" else "Filtered: ${LangFilter.summary} · Show all", maxLines = 1) },
        leadingIcon = { Icon(Icons.Filled.FilterList, null, tint = Color.White) }, modifier = Modifier.padding(horizontal = 16.dp))
}

/** Site icon fetched at runtime (apple-touch-icon, then favicon.ico; cached by Coil); fallback: initial in a circle. */
@Composable
fun SourceIcon(domain: String, name: String, size: Dp = 18.dp) {
    val fallback = @Composable {
        val palette = listOf(Color(0xFF5B6BBF), Color(0xFFB35959), Color(0xFF8C66B3), Color(0xFFBF8C40), Color(0xFF4D80A6), Color(0xFF997359))
        Box(Modifier.size(size).clip(CircleShape).background(palette[Math.floorMod(name.hashCode(), palette.size)]), contentAlignment = Alignment.Center) {
            Text(name.take(1).uppercase(), color = Color.White, fontSize = (size.value * 0.5f).sp, fontWeight = FontWeight.Bold)
        }
    }
    if (domain.isEmpty()) { fallback(); return }
    SubcomposeAsyncImage(model = "https://$domain/apple-touch-icon.png", contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)),
        loading = { fallback() },
        error = { SubcomposeAsyncImage(model = "https://$domain/favicon.ico", contentDescription = null, modifier = Modifier.size(size), loading = { fallback() }, error = { fallback() }) })
}

val BookSource.domain: String get() = when (this) {
    BookSource.GUTENBERG -> "www.gutenberg.org"; BookSource.STANDARD_EBOOKS -> "standardebooks.org"; BookSource.OPEN_LIBRARY -> "openlibrary.org"
    BookSource.INTERNET_ARCHIVE -> "archive.org"; BookSource.DOAB -> "directory.doabooks.org"; BookSource.OAPEN -> "library.oapen.org"
    BookSource.WIKISOURCE_EN, BookSource.WIKISOURCE_AR, BookSource.WIKISOURCE_OTHER -> "wikisource.org"; BookSource.LOC, BookSource.WDL -> "www.loc.gov"
    BookSource.HATHI -> "www.hathitrust.org"; BookSource.GALLICA -> "gallica.bnf.fr"; BookSource.NDL -> "ndlsearch.ndl.go.jp"; BookSource.GOOGLE_BOOKS -> "books.google.com"
    BookSource.HINDAWI -> "www.hindawi.org"; BookSource.LIBRIVOX -> "librivox.org"; BookSource.ARXIV -> "arxiv.org"
    else -> ""
}
val CatalogBook.sourceDomain: String get() = source.domain.ifEmpty { try { URI(pageUrl ?: "").host ?: "" } catch (e: Exception) { "" } }
val CatalogBook.sourceName: String get() = if (source == BookSource.REGISTRY) license.ifEmpty { sourceDomain } else source.label

@Composable
fun SourceRow(name: String, domain: String, detail: String = "", trailing: androidx.compose.ui.graphics.vector.ImageVector = Icons.Filled.OpenInNew, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp)).background(Card).clickable(onClick = onClick).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceIcon(domain, name, 22.dp)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(name, color = Color.White, maxLines = 1)
            if (detail.isNotEmpty()) Text(detail, color = Dim, fontSize = 12.sp, maxLines = 2)
        }
        Icon(trailing, null, tint = Dim)
    }
}

@Composable
fun LanguageSettingsScreen(onClose: () -> Unit) {
    var sel by remember { mutableStateOf(LangFilter.selected) }
    var hide by remember { mutableStateOf(LangFilter.hideUnknown) }
    var q by remember { mutableStateOf("") }
    Panel("Book languages", onClose) {
        LazyColumn(Modifier.padding(horizontal = 16.dp)) {
            item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search languages") }) }
            item {
                Row(Modifier.fillMaxWidth().clickable { sel = emptySet(); LangFilter.selected = sel; LangFilter.bypass = false }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("All languages", color = Color.White, modifier = Modifier.weight(1f)); if (sel.isEmpty()) Icon(Icons.Filled.Check, null, tint = Color.White)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hide unknown language", color = Color.White, modifier = Modifier.weight(1f)); Switch(hide, { hide = it; LangFilter.hideUnknown = it })
                }
                Text("Lists show only books in the chosen languages. Books whose language is unknown stay visible unless you hide them. My Shelf is never filtered.", color = Dim, fontSize = 12.sp)
            }
            items(LangFilter.all.filter { q.isEmpty() || LangFilter.label(it).contains(q, true) }) { c ->
                Row(Modifier.fillMaxWidth().clickable { sel = if (c in sel) sel - c else sel + c; LangFilter.selected = sel; LangFilter.bypass = false }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(LangFilter.label(c), color = Color.White, modifier = Modifier.weight(1f)); if (c in sel) Icon(Icons.Filled.Check, null, tint = Color.White)
                }
            }
        }
    }
}

@Composable
fun SourcesSettingsScreen(onClose: () -> Unit) {
    var cat by remember { mutableStateOf("all") }
    var q by remember { mutableStateOf("") }
    @Suppress("UNUSED_VARIABLE") val v = SourceRegistry.version
    Panel("Sources", onClose) {
        LazyColumn(Modifier.padding(horizontal = 16.dp)) {
            item {
                Text("${SourceRegistry.entries.size} sources · ${SourceRegistry.liveCount} live", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("Live sources are searched inside Libra; the others appear as “Search on …” rows in Where to find it. Free, legal sources only.", color = Dim, fontSize = 12.sp)
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, placeholder = { Text("Search sources") })
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { FilterChip(cat == "all", { cat = "all" }, label = { Text("All") }) }
                    items(SourceRegistry.categories.filter { it.first != "islamic" || ContentFilter.showIslamic }) { (k, l) -> FilterChip(cat == k, { cat = k }, label = { Text(l) }) }
                }
            }
            items(SourceRegistry.entries.filter { (cat == "all" || it.category == cat) && (q.isEmpty() || it.name.contains(q, true)) && (!it.islamic || ContentFilter.showIslamic) }) { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SourceIcon(e.domain, e.name, 22.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text((if (e.flag.isEmpty()) "" else e.flag + " ") + e.name, color = Color.White, maxLines = 1)
                        Text((if (e.isLive) "Live" else "Link") + " · " + (if ("*" in e.languages) "all languages" else e.languages.joinToString(", ")) + (if (e.verified == null) " · unverified" else ""), color = Dim, fontSize = 11.sp)
                    }
                    Switch(SourceRegistry.isOn(e), { SourceRegistry.setOn(e, it) })
                }
            }
        }
    }
}

// MARK: live adapters for registry sources

object RegistryAdapters {
    fun sources(q: String): List<WorldLibraries.Source> = SourceRegistry.extraLive.map { e ->
        WorldLibraries.Source(e.id, (if (e.flag.isEmpty()) "" else e.flag + " ") + e.name, e.category == "national") { run(e, q) }
    }
    suspend fun run(e: SourceEntry, q: String): List<CatalogBook> = when (e.adapter) {
        "mediawiki" -> Catalogs.wikisource(q, e.host, 8)
        "opds" -> opds(e.link(q), e)
        "librivox" -> librivox(q)
        "arxiv" -> arxiv(q)
        "otl" -> openTextbooks(q)
        "hal" -> hal(q)
        "storyweaver" -> storyweaver(q)
        "hindawi" -> hindawi(q)
        else -> emptyList()
    }
    suspend fun opds(url: String, e: SourceEntry): List<CatalogBook> {
        val feed = Atom.parse(Net.text(url) ?: return emptyList())
        return feed.entries.mapNotNull { en ->
            val files = mutableListOf<BookFile>(); var cover: String? = null
            for (l in en.links) {
                val u = Net.resolve(url, l.href)
                if (l.rel.contains("image")) { if (cover == null || l.rel.endsWith("thumbnail")) cover = u; continue }
                if (l.rel != "http://opds-spec.org/acquisition" && l.rel != "http://opds-spec.org/acquisition/open-access") continue
                Formats.formatForMime(l.type)?.let { files.add(BookFile(u, it)) }
            }
            if (files.isEmpty()) null else CatalogBook(id = "${e.id}-" + en.id.ifEmpty { en.title }, title = en.title, author = en.author, source = BookSource.REGISTRY, coverUrl = cover,
                language = en.language.ifEmpty { e.languages.firstOrNull()?.takeIf { it != "*" } ?: "" }, subjects = en.categories.toList(), summary = en.summary, license = e.name,
                pageUrl = e.site, files = files)
        }
    }
    suspend fun librivox(q: String): List<CatalogBook> {
        val o = Net.json(Net.url("https://librivox.org/api/feed/audiobooks/", mapOf("title" to "^$q", "format" to "json", "limit" to "15"))) ?: return emptyList()
        val a = o.optJSONArray("books") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { r ->
            val authors = r.optJSONArray("authors")?.let { arr -> (0 until arr.length()).map { "${arr.getJSONObject(it).optString("first_name")} ${arr.getJSONObject(it).optString("last_name")}".trim() } } ?: emptyList()
            CatalogBook(id = "lv-" + r.optString("id"), title = r.optString("title"), author = authors.joinToString(", "), source = BookSource.LIBRIVOX, language = LangFilter.code(r.optString("language")),
                summary = TextTools.plain(r.optString("description")), license = "Public domain audiobook (LibriVox)", pageUrl = r.optString("url_librivox"), readOnlineUrl = r.optString("url_librivox"))
        }
    }
    suspend fun arxiv(q: String): List<CatalogBook> {
        val feed = Atom.parse(Net.text(Net.url("https://export.arxiv.org/api/query", mapOf("search_query" to "all:$q", "max_results" to "15"))) ?: return emptyList())
        return feed.entries.map { e ->
            val pdf = e.links.firstOrNull { it.type == "application/pdf" || it.href.contains("/pdf/") }?.href
            CatalogBook(id = "arxiv-" + e.id, title = e.title.replace("\n", " "), author = e.author, source = BookSource.ARXIV, language = "en", summary = e.summary,
                license = "arXiv (author licence)", pageUrl = e.id, files = pdf?.let { listOf(BookFile(it, "pdf")) } ?: emptyList())
        }
    }
    suspend fun openTextbooks(q: String): List<CatalogBook> {
        val o = Net.json(Net.url("https://open.umn.edu/opentextbooks/textbooks.json", mapOf("term" to q))) ?: return emptyList()
        val d = o.optJSONArray("data") ?: return emptyList()
        return (0 until minOf(15, d.length())).map { d.getJSONObject(it) }.map { r ->
            val fm = r.optJSONArray("formats"); var pdf: String? = null
            if (fm != null) for (i in 0 until fm.length()) { val f = fm.getJSONObject(i); if (f.optString("type") == "PDF" && f.optString("url").lowercase().endsWith(".pdf")) pdf = f.optString("url") }
            CatalogBook(id = "otl-" + r.optString("id"), title = r.optString("title"), author = "", source = BookSource.REGISTRY, language = LangFilter.code(r.optString("language", "en")),
                summary = TextTools.plain(r.optString("description")), license = "Open Textbook Library", pageUrl = r.optString("url"),
                files = pdf?.let { listOf(BookFile(it, "pdf")) } ?: emptyList(), readOnlineUrl = if (pdf == null) r.optString("url") else null)
        }
    }
    suspend fun hal(q: String): List<CatalogBook> {
        val o = Net.json(Net.url("https://api.archives-ouvertes.fr/search/", mapOf("q" to q, "fq" to "docType_s:OUV", "fl" to "title_s,authFullName_s,files_s,uri_s,language_s,thumbId_i", "rows" to "15", "wt" to "json"))) ?: return emptyList()
        val docs = o.optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        return (0 until docs.length()).map { docs.getJSONObject(it) }.mapNotNull { d ->
            val t = d.optJSONArray("title_s")?.optString(0) ?: return@mapNotNull null
            val pdf = d.optJSONArray("files_s")?.let { a -> (0 until a.length()).map { a.getString(it) }.firstOrNull { it.lowercase().endsWith(".pdf") } }
            CatalogBook(id = "hal-" + d.optString("uri_s"), title = t, author = d.optJSONArray("authFullName_s")?.let { a -> (0 until minOf(2, a.length())).joinToString(", ") { a.getString(it) } } ?: "",
                source = BookSource.REGISTRY, coverUrl = if (d.has("thumbId_i")) "https://thumb.ccsd.cnrs.fr/${d.optInt("thumbId_i")}/medium" else null,
                language = d.optJSONArray("language_s")?.optString(0) ?: "", license = "HAL open archive", pageUrl = d.optString("uri_s"),
                files = pdf?.let { listOf(BookFile(it, "pdf")) } ?: emptyList(), readOnlineUrl = if (pdf == null) d.optString("uri_s") else null)
        }
    }
    suspend fun storyweaver(q: String): List<CatalogBook> {
        val o = Net.json(Net.url("https://storyweaver.org.in/api/v1/books-search", mapOf("query" to q, "per_page" to "15"))) ?: return emptyList()
        val d = o.optJSONArray("data") ?: return emptyList()
        return (0 until d.length()).map { d.getJSONObject(it) }.map { r ->
            val slug = r.optString("slug")
            val cover = r.optJSONObject("coverImage")?.optJSONArray("sizes")?.let { s -> if (s.length() > 2) s.getJSONObject(2).optString("url") else null }
            val authors = r.optJSONArray("authors")?.let { a -> (0 until a.length()).joinToString(", ") { a.getJSONObject(it).optString("name") } } ?: ""
            CatalogBook(id = "sw-$slug", title = r.optString("title"), author = authors, source = BookSource.REGISTRY, coverUrl = cover, language = LangFilter.code(r.optString("language")),
                summary = r.optString("description"), license = "StoryWeaver · Creative Commons", pageUrl = "https://storyweaver.org.in/en/stories/$slug", readOnlineUrl = "https://storyweaver.org.in/en/stories/$slug")
        }
    }
    /** Hindawi Foundation: free Arabic books with the publisher's own EPUB/PDF downloads. */
    suspend fun hindawi(q: String): List<CatalogBook> {
        val html = Net.text("https://www.hindawi.org/search/keyword/" + URLEncoder.encode(q, "UTF-8").replace("+", "%20") + "/") ?: return emptyList()
        val section = html.substringAfter("<h2>الكتب</h2>", html)
        return Regex("<li>(.*?)</li>", RegexOption.DOT_MATCHES_ALL).findAll(section).mapNotNull { m ->
            val li = m.groupValues[1]
            val id = Regex("href='/books/(\\d+)/'").find(li)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = Regex("href='/books/\\d+/'>(.*?)</a>").find(li)?.groupValues?.get(1)?.let { TextTools.decodeEntities(it) } ?: return@mapNotNull null
            val author = Regex("href='/contributors/\\d+/'>(.*?)</a>").findAll(li).joinToString("، ") { TextTools.decodeEntities(it.groupValues[1]) }
            CatalogBook(id = "hindawi-$id", title = title, author = author, source = BookSource.HINDAWI, coverUrl = "https://downloads.hindawi.org/covers/304x406/$id.jpg", language = "ar",
                license = "مؤسسة هنداوي · تنزيل مجاني من الناشر", pageUrl = "https://www.hindawi.org/books/$id/",
                files = listOf(BookFile("https://downloads.hindawi.org/books/$id.epub", "epub"), BookFile("https://downloads.hindawi.org/books/$id.pdf", "pdf")))
        }.take(30).toList()
    }
}
