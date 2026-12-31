// Libra 1.4: OPDS catalog browsing (OPDS 1.2 Atom and OPDS 2.0 JSON, page streaming for Komga/Kavita) and the
// Suwayomi client, following Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko, GPL-3.0-or-later):
// AsaCore/OPDS.swift, AsaCore/Suwayomi.swift, App/Screens/OPDSScreens.swift. Re-implemented in Kotlin.
// No plugin or extension loaders (LNReader, Aidoku, Paperback) are included. Libra's pirate-site blocklist applies to every call.
// Copyright (C) 2026 John Saad. Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.
package com.johnsaad.libra

import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.net.URI
import java.net.URLEncoder

// MARK: Network with sign-in and the blocklist

object Catalog {
    const val BLOCKED = "Libra doesn't open this site: it is on the list of sites that share books without permission."

    /** A catalog URL without "user:password@", and the Basic sign-in header made from it. */
    fun split(url: String): Pair<String, Map<String, String>> = try {
        val u = URI(url)
        val info = u.rawUserInfo
        if (info.isNullOrEmpty()) url to emptyMap()
        else URI(u.scheme, null, u.host, u.port, u.rawPath?.let { URI(null, null, it, null).path }, u.rawQuery, u.rawFragment).toString()
            .let { clean -> clean to mapOf("Authorization" to "Basic " + Base64.encodeToString(java.net.URLDecoder.decode(info, "UTF-8").toByteArray(), Base64.NO_WRAP)) }
    } catch (e: Exception) { url to emptyMap() }

    fun sameServer(a: String, b: String) = try { val x = URI(a); val y = URI(b); x.host.equals(y.host, true) && x.scheme == y.scheme && x.port == y.port } catch (e: Exception) { false }

    /** The headers for a link inside a catalog: its sign-in when on the same server. */
    fun headers(link: String, catalog: String): Map<String, String> { val (clean, h) = split(catalog); return if (sameServer(link, clean)) h else emptyMap() }

    fun display(url: String) = url.replace(Regex("//([^/@:]+):[^/@]*@"), "//$1@")

    suspend fun get(url: String, headers: Map<String, String>, method: String = "GET", body: String? = null, json: Boolean = false): String = withContext(Dispatchers.IO) {
        if (SourceRegistry.blocked(url)) throw IllegalStateException(BLOCKED)
        val rb = Request.Builder().url(url).header("User-Agent", Net.UA)
        headers.forEach { (k, v) -> rb.header(k, v) }
        if (body != null) rb.method(method, body.toRequestBody((if (json) "application/json" else "text/plain").toMediaType()))
        Net.client.newCall(rb.build()).execute().use { r ->
            if (r.code == 401) throw IllegalStateException("The user name or the password is not correct.")
            if (!r.isSuccessful) throw IllegalStateException("The server answered HTTP ${r.code}.")
            r.body?.string() ?: ""
        }
    }
}

// MARK: OPDS

data class OpdsLink(val title: String, val url: String, val summary: String? = null)
data class OpdsAcq(val url: String, val type: String)
data class OpdsStream(val template: String, val count: Int, val lastRead: Int?) {
    fun url(page: Int, maxWidth: Int = 1600) = template.replace("{pageNumber}", page.toString()).replace("{maxWidth}", maxWidth.toString())
    val startPage get() = (lastRead ?: 0).coerceIn(0, maxOf(count - 1, 0))
    /** Komga keeps the progress with a PATCH of its read progress (page from 1). Kavita keeps it by itself. */
    fun komgaProgress(page: Int): Pair<String, String>? {
        val u = try { URI(url(0, 0)) } catch (e: Exception) { return null }
        val path = u.path.split('/')
        val books = path.lastIndexOf("books"); val api = path.indexOfFirst { it == "api" || it == "opds" }
        if (books < 0 || books + 2 >= path.size || path[books + 2] != "pages" || api < 0 || api > books) return null
        val newPath = (path.subList(0, api) + listOf("api", "v1", "books", path[books + 1], "read-progress")).joinToString("/")
        val n = page.coerceIn(0, maxOf(count - 1, 0)) + 1
        return URI(u.scheme, null, u.host, u.port, newPath, null, null).toString() to """{"page":$n,"completed":${n >= count}}"""
    }
}
data class OpdsPub(val id: String, val title: String, val author: String?, val summary: String?, val image: String?, val acqs: List<OpdsAcq>, val stream: OpdsStream?) {
    val download: Pair<String, String>? get() = acqs.firstNotNullOfOrNull { a -> Opds.ext(a.type, a.url)?.let { a.url to it } }
}
data class OpdsGroup(val title: String, val nav: List<OpdsLink>, val pubs: List<OpdsPub>)
data class OpdsFeed(val title: String, val nav: List<OpdsLink>, val pubs: List<OpdsPub>, val groups: List<OpdsGroup>, val next: String?, val search: String?, val searchIsDescription: Boolean)

object Opds {
    private val importable = setOf("epub", "pdf", "cbz", "cbt", "zip", "fb2", "txt", "mobi", "azw3", "azw", "html", "htm", "docx")
    fun ext(type: String, url: String): String? = when (type.substringBefore(';').trim().lowercase()) {
        "application/epub+zip" -> "epub"; "application/pdf" -> "pdf"
        "application/x-cbz", "application/vnd.comicbook+zip", "application/zip", "application/x-zip-compressed" -> "cbz"
        "application/x-cbr", "application/vnd.comicbook-rar", "application/x-rar-compressed", "application/vnd.rar" -> "cbr"
        "application/x-fictionbook+xml", "text/fb2+xml" -> "fb2"; "text/plain" -> "txt"
        "application/x-mobipocket-ebook" -> "mobi"; "application/vnd.amazon.mobi8-ebook", "application/vnd.amazon.ebook" -> "azw3"
        else -> url.substringBefore('?').substringAfterLast('.', "").lowercase().takeIf { it in importable }
    }
    private fun strip(s: String) = s.replace(Regex("<[^>]+>"), " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace(Regex("\\s+"), " ").trim()
    /** Free links first, then buy/borrow; samples and previews are left out. */
    private fun order(found: List<Pair<String, OpdsAcq>>): List<OpdsAcq> {
        val books = found.filter { (r, _) -> !r.contains("acquisition/sample") && !r.contains("acquisition/preview") }
        val paid = listOf("buy", "borrow", "subscribe")
        return (books.filter { (r, _) -> paid.none { r.contains("acquisition/$it") } } + books.filter { (r, _) -> paid.any { r.contains("acquisition/$it") } }).map { it.second }
    }

    fun parse(text: String, base: String): OpdsFeed = if (text.trimStart().startsWith("{")) parseJson(text, base) else parseAtom(text, base)

    fun searchUrl(template: String, query: String): String {
        val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        var t = template.replace("{searchTerms}", q).replace("{query}", q)
        t = Regex("\\{[?&]([^}]*)\\}").replace(t) { m ->
            val names = m.groupValues[1].split(',').map { it.takeWhile { c -> c != '*' && c != ':' } }
            val name = names.firstOrNull { it == "query" || it == "searchTerms" }
            if (name == null) "" else (if (t.substring(0, m.range.first).contains('?')) "&" else "?") + "$name=$q"
        }
        return t.replace(Regex("\\{[^}]*\\}"), "")
    }

    fun openSearchTemplate(text: String): String? {
        val p = android.util.Xml.newPullParser(); p.setInput(text.reader())
        var first: String? = null
        while (p.next() != XmlPullParser.END_DOCUMENT) if (p.eventType == XmlPullParser.START_TAG && p.name == "Url") {
            val t = p.getAttributeValue(null, "template") ?: continue
            if ((p.getAttributeValue(null, "type") ?: "").contains("atom")) return t
            if (first == null) first = t
        }
        return first
    }

    private fun parseAtom(text: String, base: String): OpdsFeed {
        val p = android.util.Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(text.reader())
        var title = "Catalog"; var next: String? = null; var search: String? = null; var desc = false
        val nav = mutableListOf<OpdsLink>(); val pubs = mutableListOf<OpdsPub>()
        var inEntry = false; var inAuthor = false
        var eTitle = ""; var eId = ""; var eSummary = ""; val eAuthors = mutableListOf<String>()
        val eAcq = mutableListOf<Pair<String, OpdsAcq>>(); var eImage: String? = null; var eThumb: String? = null; var eStream: OpdsStream? = null; var eNav: String? = null
        var tag = ""; val sb = StringBuilder()
        fun res(h: String?) = h?.takeIf { it.isNotEmpty() }?.let { Net.resolve(base, it) }
        fun local(n: String) = n.substringAfter(':')
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = local(p.name); sb.setLength(0)
                    when (tag) {
                        "entry" -> { inEntry = true; eTitle = ""; eId = ""; eSummary = ""; eAuthors.clear(); eAcq.clear(); eImage = null; eThumb = null; eStream = null; eNav = null }
                        "author" -> inAuthor = true
                        "link" -> {
                            fun a(n: String) = (0 until p.attributeCount).firstOrNull { local(p.getAttributeName(it)) == n }?.let { p.getAttributeValue(it) }
                            val rel = a("rel") ?: ""; val type = a("type") ?: ""; val href = a("href")
                            if (!inEntry) {
                                if (rel == "next") next = res(href)
                                if (rel == "search" && href != null) { search = res(href); desc = type.contains("opensearchdescription") }
                            } else when {
                                rel.contains("opds-spec.org/acquisition") -> res(href)?.let { eAcq.add(rel to OpdsAcq(it, type)) }
                                rel == "http://opds-spec.org/image" -> eImage = res(href)
                                rel == "http://opds-spec.org/image/thumbnail" -> eThumb = res(href)
                                rel == "http://vaemendis.net/opds-pse/stream" && href != null ->
                                    eStream = OpdsStream(Net.resolve(base, href.replace("{", "%7B").replace("}", "%7D")).replace("%7B", "{").replace("%7D", "}"),
                                        a("count")?.toIntOrNull() ?: 0, a("lastRead")?.toIntOrNull())
                                type.contains("application/atom+xml") || type.contains("opds-catalog") -> if (eNav == null) eNav = res(href)
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> sb.append(p.text)
                XmlPullParser.END_TAG -> {
                    val t = sb.toString().trim()
                    when (local(p.name)) {
                        "title" -> if (inEntry) eTitle = t else if (title == "Catalog" && t.isNotEmpty()) title = t
                        "id" -> if (inEntry) eId = t
                        "name" -> if (inEntry && inAuthor && t.isNotEmpty()) eAuthors.add(t)
                        "summary", "content" -> if (inEntry && eSummary.isEmpty()) eSummary = strip(t)
                        "author" -> inAuthor = false
                        "entry" -> {
                            inEntry = false
                            val acqs = order(eAcq)
                            val navUrl = eNav
                            if (acqs.isEmpty() && eStream == null && navUrl != null) nav.add(OpdsLink(eTitle.ifEmpty { "Untitled" }, navUrl, eSummary.ifEmpty { null }))
                            else pubs.add(OpdsPub(eId.ifEmpty { eTitle }, eTitle.ifEmpty { "Untitled" }, eAuthors.joinToString(", ").ifEmpty { null }, eSummary.ifEmpty { null }, eThumb ?: eImage, acqs, eStream))
                        }
                    }
                    sb.setLength(0)
                }
            }
        }
        return OpdsFeed(title, nav, pubs, emptyList(), next, search, desc)
    }

    private fun parseJson(text: String, base: String): OpdsFeed {
        val root = JSONObject(text)
        fun res(h: String?) = h?.takeIf { it.isNotEmpty() }?.let { Net.resolve(base, it) }
        fun txt(v: Any?): String? = when (v) { is String -> v; is JSONObject -> v.optString("en").ifEmpty { v.keys().asSequence().firstOrNull()?.let { v.optString(it) } }; else -> null }
        fun arr(v: Any?): List<JSONObject> = (v as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        fun rels(l: JSONObject): List<String> = when (val r = l.opt("rel")) { is String -> listOf(r); is JSONArray -> (0 until r.length()).map { r.optString(it) }; else -> emptyList() }
        fun navs(v: Any?) = arr(v).mapNotNull { l -> res(l.optString("href"))?.let { OpdsLink(txt(l.opt("title")) ?: "Untitled", it) } }
        fun pubs(v: Any?) = arr(v).map { item ->
            val m = item.optJSONObject("metadata") ?: JSONObject()
            val title = txt(m.opt("title")) ?: "Untitled"
            val authors = when (val a = m.opt("author")) { is JSONArray -> (0 until a.length()).mapNotNull { i -> a.opt(i).let { it as? String ?: txt((it as? JSONObject)?.opt("name")) } }; is String -> listOf(a); is JSONObject -> listOfNotNull(txt(a.opt("name"))); else -> emptyList() }
            val found = arr(item.opt("links")).mapNotNull { l -> val r = rels(l).joinToString(" "); if (r.contains("acquisition")) res(l.optString("href"))?.let { r to OpdsAcq(it, l.optString("type")) } else null }
            OpdsPub(m.optString("identifier").ifEmpty { title }, title, authors.joinToString(", ").ifEmpty { null }, txt(m.opt("description"))?.let { strip(it) },
                arr(item.opt("images")).firstOrNull()?.let { res(it.optString("href")) }, order(found), null)
        }
        val meta = root.optJSONObject("metadata") ?: JSONObject()
        var next: String? = null; var search: String? = null
        arr(root.opt("links")).forEach { l -> val r = rels(l); if ("next" in r) next = res(l.optString("href")); if ("search" in r) search = l.optString("href").let { h -> if (h.contains("{")) Net.resolve(base, h.substringBefore("{")) + "{" + h.substringAfter("{") else res(h) } }
        val groups = arr(root.opt("groups")).map { g -> OpdsGroup(txt(g.optJSONObject("metadata")?.opt("title")) ?: "", navs(g.opt("navigation")), pubs(g.opt("publications"))) }
        return OpdsFeed(txt(meta.opt("title")) ?: "Catalog", navs(root.opt("navigation")), pubs(root.opt("publications")), groups, next, search, false)
    }
}

// MARK: Suwayomi

data class SwSource(val id: String, val name: String, val lang: String, val icon: String?, val adult: Boolean, val latest: Boolean)
data class SwSeries(val id: Int, val title: String, val cover: String?)
data class SwChapter(val id: Int, val name: String, val date: String?, val group: String?)
data class SwDetails(val series: SwSeries, val author: String?, val summary: String?, val status: String?, val genres: List<String>, val chapters: List<SwChapter>)

object Suwayomi {
    var url: String get() = LibraryStore.prefStr("suwayomi.url", ""); set(v) = LibraryStore.setPrefStr("suwayomi.url", v)
    var user: String get() = LibraryStore.prefStr("suwayomi.user", ""); set(v) = LibraryStore.setPrefStr("suwayomi.user", v)
    var password: String get() = LibraryStore.prefStr("suwayomi.password", ""); set(v) = LibraryStore.setPrefStr("suwayomi.password", v)
    var showAdult: Boolean get() = LibraryStore.prefStr("suwayomi.adult", "0") == "1"; set(v) = LibraryStore.setPrefStr("suwayomi.adult", if (v) "1" else "0")

    val base: String? get() {
        var t = url.trim(); if (t.isEmpty()) return null
        if (!t.contains("://")) t = "http://$t"
        while (t.endsWith("/")) t = t.dropLast(1)
        listOf("/api/graphql", "/api/v1").forEach { if (t.endsWith(it)) t = t.dropLast(it.length) }
        return t
    }
    val auth: Map<String, String> get() = if (user.isEmpty()) emptyMap() else mapOf("Authorization" to "Basic " + Base64.encodeToString("$user:$password".toByteArray(), Base64.NO_WRAP))
    fun absolute(path: String?): String? { val b = base ?: return null; if (path.isNullOrEmpty()) return null; return if (path.startsWith("http")) path else b + (if (path.startsWith("/")) "" else "/") + path }
    fun imageHeaders(u: String) = if (base != null && Catalog.sameServer(u, base!!)) auth else emptyMap()

    private suspend fun query(q: String, vars: JSONObject = JSONObject()): JSONObject {
        val b = base ?: throw IllegalStateException("Set the address of your Suwayomi server first.")
        val body = JSONObject().put("query", q).put("variables", vars).toString()
        val r = JSONObject(Catalog.get("$b/api/graphql", auth + ("Accept" to "application/json"), "POST", body, json = true))
        r.optJSONArray("errors")?.optJSONObject(0)?.let { throw IllegalStateException("The Suwayomi server answered: " + it.optString("message")) }
        return r.optJSONObject("data") ?: throw IllegalStateException("No data")
    }

    suspend fun sources(): List<SwSource> {
        val n = query("query { sources { nodes { id name displayName lang iconUrl isNsfw supportsLatest } } }").getJSONObject("sources").getJSONArray("nodes")
        return (0 until n.length()).map { n.getJSONObject(it) }.filter { it.optString("id") != "0" }.map {
            SwSource(it.optString("id"), it.optString("displayName").ifEmpty { it.optString("name") }, it.optString("lang"), absolute(it.optString("iconUrl")), it.optBoolean("isNsfw"), it.optBoolean("supportsLatest", true))
        }
    }

    suspend fun list(source: String, type: String, page: Int, text: String? = null): Pair<List<SwSeries>, Boolean> {
        val input = JSONObject().put("source", source).put("type", type).put("page", page); if (text != null) input.put("query", text)
        val r = query("mutation (\$input: FetchSourceMangaInput!) { fetchSourceManga(input: \$input) { hasNextPage mangas { id title thumbnailUrl } } }", JSONObject().put("input", input))
            .getJSONObject("fetchSourceManga")
        val m = r.getJSONArray("mangas")
        return (0 until m.length()).map { m.getJSONObject(it) }.map { SwSeries(it.getInt("id"), it.optString("title"), absolute(it.optString("thumbnailUrl"))) } to r.optBoolean("hasNextPage")
    }

    suspend fun details(s: SwSeries): SwDetails {
        val d = query("""mutation (${'$'}id: Int!) {
          fetchManga(input: { id: ${'$'}id }) { manga { id title thumbnailUrl author artist description genre status } }
          fetchChapters(input: { mangaId: ${'$'}id }) { chapters { id name uploadDate scanlator sourceOrder } }
        }""", JSONObject().put("id", s.id))
        val m = d.getJSONObject("fetchManga").getJSONObject("manga")
        val c = d.getJSONObject("fetchChapters").getJSONArray("chapters")
        val chapters = (0 until c.length()).map { c.getJSONObject(it) }.sortedByDescending { it.optInt("sourceOrder") }.map {
            SwChapter(it.getInt("id"), it.optString("name"), it.optString("uploadDate").toLongOrNull()?.let { ms -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(ms)) },
                it.optString("scanlator").ifEmpty { null })
        }
        val g = m.optJSONArray("genre")
        val author = listOf(m.optString("author"), m.optString("artist")).filter { it.isNotEmpty() && it != "null" }.distinct().joinToString(", ").ifEmpty { null }
        return SwDetails(SwSeries(s.id, m.optString("title"), absolute(m.optString("thumbnailUrl")) ?: s.cover), author, m.optString("description").ifEmpty { null },
            m.optString("status").replace("_", " ").lowercase().replaceFirstChar { it.uppercase() }.takeIf { it.isNotEmpty() && it != "Unknown" },
            g?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(), chapters)
    }

    suspend fun pages(ch: SwChapter): List<String> {
        val p = query("mutation (\$id: Int!) { fetchChapterPages(input: { chapterId: \$id }) { pages } }", JSONObject().put("id", ch.id)).getJSONObject("fetchChapterPages").getJSONArray("pages")
        return (0 until p.length()).mapNotNull { absolute(p.optString(it)) }
    }

    /** A source whose name is a site on Libra's pirate-site list is hidden. */
    fun nameBlocked(name: String): Boolean {
        val n = name.lowercase().replace(" ", "").replace("-", "")
        return (SourceRegistry.blocklist + WebSearch.blocked).map { it.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('.').replace("-", "") }
            .filter { it.length >= 5 }.any { n.contains(it) }
    }

    fun progress(key: String): Pair<Int, Int>? = LibraryStore.prefStr("sw.p.$key", "").split(':').takeIf { it.size == 2 }?.let { (c, p) -> c.toIntOrNull()?.let { it to (p.toIntOrNull() ?: 0) } }
    fun setProgress(key: String, chapter: Int, page: Int) = LibraryStore.setPrefStr("sw.p.$key", "$chapter:$page")
}

// MARK: Screens (an overlay stack above the tabs)

sealed class AsaRoute {
    object Catalogs : AsaRoute()
    data class Feed(val catalog: String, val url: String, val title: String) : AsaRoute()
    data class Publication(val catalog: String, val pub: OpdsPub) : AsaRoute()
    object SwSettings : AsaRoute()
    object SwSources : AsaRoute()
    data class SwSourceList(val source: SwSource) : AsaRoute()
    data class SwSeriesPage(val source: SwSource, val series: SwSeries) : AsaRoute()
    data class Reader(val title: String, val subtitle: String?, val pages: PageSet, val start: Int, val onPage: (Int) -> Unit) : AsaRoute()
    object Stats : AsaRoute()
    object About : AsaRoute()
    // 1.5: plugins (licensed sources only)
    object Plugins : AsaRoute()
    object PluginsHome : AsaRoute()
    data class PluginRepo(val repoId: String) : AsaRoute()
    data class PluginBrowse(val key: String) : AsaRoute()
    data class PluginSeries(val key: String, val series: PSeries) : AsaRoute()
}

object AsaNav {
    val stack = mutableStateListOf<AsaRoute>()
    fun push(r: AsaRoute) { stack.add(r) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.size - 1) }
}

@Composable
fun AsaNavHost() {
    val top = AsaNav.stack.lastOrNull() ?: return
    BackHandler { AsaNav.pop() }
    Box(Modifier.fillMaxSize().background(Bg)) {
        when (top) {
            is AsaRoute.Catalogs -> CatalogsScreen()
            is AsaRoute.Feed -> key(top) { FeedScreen(top.catalog, top.url, top.title) }
            is AsaRoute.Publication -> key(top) { PublicationScreen(top.catalog, top.pub) }
            is AsaRoute.SwSettings -> SuwayomiSettingsScreen()
            is AsaRoute.SwSources -> SuwayomiSourcesScreen()
            is AsaRoute.SwSourceList -> key(top) { SuwayomiSourceScreen(top.source) }
            is AsaRoute.SwSeriesPage -> key(top) { SuwayomiSeriesScreen(top.source, top.series) }
            is AsaRoute.Reader -> key(top) {
                var mode by remember { mutableStateOf(ReadingMode.of(LibraryStore.prefStr("comics.defaultMode", "leftToRight")) ?: ReadingMode.LTR) }
                PageReader(top.title, top.subtitle, top.pages, top.start, mode, { mode = it }, top.onPage) { AsaNav.pop() }
            }
            is AsaRoute.Stats -> ReadingStatsScreen()
            is AsaRoute.About -> AboutScreen()
            is AsaRoute.Plugins -> PluginsScreen()
            is AsaRoute.PluginsHome -> PluginsHomeScreen()
            is AsaRoute.PluginRepo -> key(top) { PluginRepoScreen(top.repoId) }
            is AsaRoute.PluginBrowse -> key(top) { PluginBrowseScreen(top.key) }
            is AsaRoute.PluginSeries -> key(top) { PluginSeriesScreen(top.key, top.series) }
        }
    }
}

@Composable
fun AsaTopBar(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ AsaNav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Ink) }
        Text(title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun RemoteCoverCell(title: String, subtitle: String?, url: String?, headers: Map<String, String>, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(CardHigh), contentAlignment = Alignment.Center) {
            if (url != null) {
                val req = remember(url) { ImageRequest.Builder(ctx).data(url).crossfade(true).apply { headers.forEach { (k, v) -> addHeader(k, v) } }.build() }
                SubcomposeAsyncImage(req, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, error = { Text(title, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(8.dp)) })
            } else Text(title, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
        }
        Text(title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2)
        if (subtitle != null) Text(subtitle, color = Dim, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
fun CatalogsScreen() {
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("Catalogs")
        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("OPDS catalogs", color = Dim, fontSize = 13.sp)
            if (LibraryStore.opdsCatalogs.isEmpty()) Text("Add a catalog in Settings › OPDS catalogs: Calibre-web, Komga, Kavita, Project Gutenberg and other OPDS feeds.", color = Dim)
            Column(Modifier.asaCard(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LibraryStore.opdsCatalogs.toList().forEach { u ->
                    val host = try { URI(u).host ?: u } catch (e: Exception) { u }
                    Row(Modifier.fillMaxWidth().clickable { AsaNav.push(AsaRoute.Feed(u, u, host)) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.LibraryBooks, null, tint = Accent); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text(host, color = Ink, fontWeight = FontWeight.Medium); Text(Catalog.display(u), color = Dim, fontSize = 12.sp, maxLines = 1) }
                        Icon(Icons.Filled.ChevronRight, null, tint = Dim)
                    }
                }
                if (LibraryStore.opdsCatalogs.isEmpty()) Text("No catalogs yet.", color = Dim)
            }
            Text("Your own server", color = Dim, fontSize = 13.sp)
            Row(Modifier.asaCard().clickable { AsaNav.push(if (Suwayomi.base == null) AsaRoute.SwSettings else AsaRoute.SwSources) }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Dns, null, tint = Accent); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (Suwayomi.base == null) "Connect your Suwayomi server" else "Suwayomi server", color = Ink, fontWeight = FontWeight.Medium)
                    Suwayomi.base?.let { Text(it, color = Dim, fontSize = 12.sp) }
                }
                Icon(Icons.Filled.ChevronRight, null, tint = Dim)
            }
            Text("Suwayomi runs on your own computer. Libra only talks to the server you enter.", color = Dim, fontSize = 12.sp)
            Text("Plugins", color = Dim, fontSize = 13.sp)
            Row(Modifier.asaCard().clickable { AsaNav.push(AsaRoute.PluginsHome) }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Extension, null, tint = Accent); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("LNReader and Paperback plugins", color = Ink, fontWeight = FontWeight.Medium)
                    Text("${PluginStore.allowedPlugins.size} allowed · licensed sources only", color = Dim, fontSize = 12.sp)
                }
                Icon(Icons.Filled.ChevronRight, null, tint = Dim)
            }
        }
    }
}

@Composable
fun FeedScreen(catalog: String, url: String, title: String) {
    val scope = rememberCoroutineScope()
    var feed by remember { mutableStateOf<OpdsFeed?>(null) }
    var results by remember { mutableStateOf<OpdsFeed?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    suspend fun fetch(u: String): OpdsFeed {
        val (clean, h) = if (u == catalog) Catalog.split(u) else u to Catalog.headers(u, catalog)
        val text = Catalog.get(clean, h)
        return withContext(Dispatchers.Default) { Opds.parse(text, clean) }
    }
    fun load() { scope.launch { loading = true; error = null; try { feed = fetch(url) } catch (e: Exception) { error = e.message ?: "The catalog did not open." }; loading = false } }
    LaunchedEffect(url) { load() }
    val shown = results ?: feed
    Column(Modifier.fillMaxSize()) {
        AsaTopBar(if (results != null) "Results" else feed?.title ?: title)
        if (feed?.search != null) OutlinedTextField(query, { query = it; if (it.isEmpty()) results = null }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            placeholder = { Text("Search this catalog") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = {
                val f = feed ?: return@KeyboardActions; val s = f.search ?: return@KeyboardActions
                scope.launch {
                    loading = true
                    try {
                        val template = if (f.searchIsDescription) Opds.openSearchTemplate(Catalog.get(s, Catalog.headers(s, catalog))) else s
                        results = template?.let { fetch(Opds.searchUrl(it, query)) }
                    } catch (e: Exception) { error = e.message }
                    loading = false
                }
            }))
        LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (error != null && shown == null) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("The catalog did not open", color = Ink, fontWeight = FontWeight.Bold); Text(error ?: "", color = Dim); PillButton("Try again") { load() }
                }
            }
            if (loading && shown == null) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(60.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) } }
            shown?.let { f ->
                if (f.nav.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { NavLinks(catalog, f.nav) }
                f.groups.forEach { g ->
                    if (g.title.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text(g.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 19.sp) }
                    if (g.nav.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { NavLinks(catalog, g.nav) }
                    items(g.pubs.filter { p -> p.acqs.none { SourceRegistry.blocked(it.url) } }) { p -> PubCell(catalog, p) }
                }
                items(f.pubs.filter { p -> p.acqs.none { SourceRegistry.blocked(it.url) } }) { p -> PubCell(catalog, p) }
                if (f.nav.isEmpty() && f.pubs.isEmpty() && f.groups.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text("This page of the catalog is empty.", color = Dim) }
                f.next?.let { nx -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PillButton("Load more", enabled = !loading) {
                            scope.launch {
                                loading = true
                                try { val more = fetch(nx); val upd = { x: OpdsFeed -> x.copy(pubs = x.pubs + more.pubs, nav = x.nav + more.nav, next = more.next) }
                                    if (results != null) results = results?.let(upd) else feed = feed?.let(upd) } catch (e: Exception) { error = e.message }
                                loading = false
                            }
                        }
                    }
                } }
            }
        }
    }
}

@Composable
private fun NavLinks(catalog: String, links: List<OpdsLink>) {
    Column(Modifier.fillMaxWidth().clip(AsaCorner).background(Card).padding(horizontal = 16.dp)) {
        links.filter { !SourceRegistry.blocked(it.url) }.forEachIndexed { i, l ->
            Row(Modifier.fillMaxWidth().clickable { AsaNav.push(AsaRoute.Feed(catalog, l.url, l.title)) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(l.title, color = Ink, fontWeight = FontWeight.Medium); l.summary?.let { Text(it, color = Dim, fontSize = 13.sp, maxLines = 1) } }
                Icon(Icons.Filled.ChevronRight, null, tint = Dim)
            }
            if (i < links.size - 1) HorizontalDivider(color = Outline)
        }
    }
}

@Composable
private fun PubCell(catalog: String, p: OpdsPub) = RemoteCoverCell(p.title, p.author, p.image, p.image?.let { Catalog.headers(it, catalog) } ?: emptyMap()) { AsaNav.push(AsaRoute.Publication(catalog, p)) }

@Composable
fun PublicationScreen(catalog: String, p: OpdsPub) {
    val scope = rememberCoroutineScope()
    val dl = p.download
    val key = dl?.first
    val have = key != null && LibraryStore.books.any { it.origin == key }
    val busy = key != null && LibraryStore.downloads.containsKey(key)
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("")
        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.width(120.dp)) { RemoteCoverCell(p.title, null, p.image, p.image?.let { Catalog.headers(it, catalog) } ?: emptyMap()) {} }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(p.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    p.author?.let { Text(it, color = Dim, fontSize = 15.sp) }
                    p.stream?.takeIf { it.count > 0 }?.let { Text("${it.count} pages", color = Dim, fontSize = 13.sp) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                p.stream?.let { s ->
                    PillButton("Read now") {
                        val urls = (0 until s.count).map { s.url(it) }
                        AsaNav.push(AsaRoute.Reader(p.title, null, PageSet.Remote(urls, Catalog.headers(s.template.substringBefore("{"), catalog)), s.startPage) { page ->
                            s.komgaProgress(page)?.let { (u, body) -> scope.launch { delay(1000); try { Catalog.get(u, Catalog.headers(u, catalog), "PATCH", body, json = true) } catch (_: Exception) {} } }
                        })
                    }
                }
                if (dl != null) PillButton(if (have) "On My Shelf" else if (busy) "Downloading…" else "Download", enabled = !have && !busy) {
                    LibraryStore.scope.launch { LibraryStore.addByLink(dl.first, p.title, open = false, headers = Catalog.headers(dl.first, catalog)) }
                }
            }
            if (p.stream == null && dl == null) Text("Libra cannot read the files of this book.", color = Dim)
            p.summary?.let { Text(it, color = Ink.copy(alpha = 0.9f), fontSize = 15.sp) }
        }
    }
}

@Composable
fun SuwayomiSettingsScreen() {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(Suwayomi.url) }
    var user by remember { mutableStateOf(Suwayomi.user) }
    var pass by remember { mutableStateOf(Suwayomi.password) }
    var adult by remember { mutableStateOf(Suwayomi.showAdult) }
    var status by remember { mutableStateOf<String?>(null) }
    fun save() { Suwayomi.url = url.trim(); Suwayomi.user = user.trim(); Suwayomi.password = pass }
    DisposableEffect(Unit) { onDispose { save() } }
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("Suwayomi")
        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server address") }, placeholder = { Text("http://192.168.1.10:4567") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("User name (optional)") })
            OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password (optional)") }, visualTransformation = PasswordVisualTransformation())
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Show adult sources", color = Ink, modifier = Modifier.weight(1f)); Switch(adult, { adult = it; Suwayomi.showAdult = it }) }
            PillButton("Check the connection") { save(); scope.launch { status = try { "Connected: ${Suwayomi.sources().size} sources." } catch (e: Exception) { e.message } } }
            status?.let { Text(it, color = Dim) }
            if (Suwayomi.base != null) TextButton({ save(); AsaNav.pop(); AsaNav.push(AsaRoute.SwSources) }) { Text("Browse the server", color = Accent) }
            Text("The address of the Suwayomi server that you run yourself.", color = Dim, fontSize = 12.sp)
        }
    }
}

@Composable
fun SuwayomiSourcesScreen() {
    var sources by remember { mutableStateOf<List<SwSource>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { try { sources = Suwayomi.sources() } catch (e: Exception) { error = e.message } }
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("Suwayomi") { IconButton({ AsaNav.push(AsaRoute.SwSettings) }) { Icon(Icons.Filled.Settings, "Server", tint = Ink) } }
        error?.let { Text(it, color = Accent, modifier = Modifier.padding(18.dp)) }
        val shown = sources?.filter { (Suwayomi.showAdult || !it.adult) && !Suwayomi.nameBlocked(it.name) }?.sortedWith(compareBy({ it.lang }, { it.name }))
        if (shown == null && error == null) Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
        LazyColumn(contentPadding = PaddingValues(horizontal = 18.dp)) {
            items(shown ?: emptyList()) { s ->
                Row(Modifier.fillMaxWidth().clickable { AsaNav.push(AsaRoute.SwSourceList(s)) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)).background(CardHigh)) {
                        s.icon?.let { RemoteIcon(it) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(s.name, color = Ink, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(s.lang, color = Dim, fontSize = 12.sp)
                }
                HorizontalDivider(color = Outline)
            }
        }
    }
}

@Composable
private fun RemoteIcon(url: String) {
    val ctx = LocalContext.current
    val req = remember(url) { ImageRequest.Builder(ctx).data(url).apply { Suwayomi.imageHeaders(url).forEach { (k, v) -> addHeader(k, v) } }.build() }
    SubcomposeAsyncImage(req, null, Modifier.fillMaxSize())
}

@Composable
fun SuwayomiSourceScreen(source: SwSource) {
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf("POPULAR") }
    var items by remember { mutableStateOf<List<SwSeries>>(emptyList()) }
    var page by remember { mutableIntStateOf(1) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    fun load(p: Int) { scope.launch {
        loading = true; error = null
        try { val (list, has) = Suwayomi.list(source.id, if (query.isNotEmpty()) "SEARCH" else type, p, query.ifEmpty { null }); items = if (p == 1) list else items + list; page = p; more = has }
        catch (e: Exception) { error = e.message }
        loading = false
    } }
    LaunchedEffect(type) { load(1) }
    Column(Modifier.fillMaxSize()) {
        AsaTopBar(source.name)
        OutlinedTextField(query, { query = it; if (it.isEmpty()) load(1) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, placeholder = { Text("Search ${source.name}") },
            leadingIcon = { Icon(Icons.Filled.Search, null) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { load(1) }))
        if (source.latest && query.isEmpty()) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(type == "POPULAR", { type = "POPULAR" }, label = { Text("Popular") })
            FilterChip(type == "LATEST", { type = "LATEST" }, label = { Text("Latest") })
        }
        error?.let { Text(it, color = Accent, modifier = Modifier.padding(16.dp)) }
        LazyVerticalGrid(GridCells.Adaptive(108.dp), contentPadding = PaddingValues(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(items) { s -> RemoteCoverCell(s.title, null, s.cover, s.cover?.let { Suwayomi.imageHeaders(it) } ?: emptyMap()) { AsaNav.push(AsaRoute.SwSeriesPage(source, s)) } }
            if (loading) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) } }
            if (more && !loading) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { PillButton("Load more") { load(page + 1) } } }
        }
    }
}

@Composable
fun SuwayomiSeriesScreen(source: SwSource, series: SwSeries) {
    val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf<SwDetails?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val key = "${source.id}/${series.id}"
    var prog by remember { mutableStateOf(Suwayomi.progress(key)) }
    LaunchedEffect(Unit) { try { d = Suwayomi.details(series) } catch (e: Exception) { error = e.message } }
    fun read(c: SwChapter) { scope.launch {
        val urls = try { Suwayomi.pages(c) } catch (e: Exception) { error = e.message; return@launch }
        val start = Suwayomi.progress(key)?.takeIf { it.first == c.id }?.second ?: 0
        AsaNav.push(AsaRoute.Reader(d?.series?.title ?: series.title, c.name, PageSet.Remote(urls, urls.firstOrNull()?.let { Suwayomi.imageHeaders(it) } ?: emptyMap()), start) { p ->
            Suwayomi.setProgress(key, c.id, p); prog = c.id to p
        })
    } }
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("")
        LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val cover = d?.series?.cover ?: series.cover
                    Box(Modifier.width(120.dp)) { RemoteCoverCell(series.title, null, cover, cover?.let { Suwayomi.imageHeaders(it) } ?: emptyMap()) {} }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(d?.series?.title ?: series.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        d?.author?.let { Text(it, color = Dim) }
                        d?.status?.let { Text(it, color = Dim, fontSize = 13.sp, modifier = Modifier.clip(AsaCorner).background(Card).padding(horizontal = 10.dp, vertical = 4.dp)) }
                    }
                }
            }
            error?.let { e -> item { Text(e, color = Accent) } }
            d?.let { det ->
                if (det.genres.isNotEmpty()) item { Text(det.genres.joinToString(" · "), color = Dim, fontSize = 13.sp) }
                val next = prog?.let { p -> det.chapters.firstOrNull { it.id == p.first } } ?: det.chapters.firstOrNull()
                next?.let { n -> item { PillButton(if (prog == null) "Start reading" else "Continue: ${n.name}") { read(n) } } }
                det.summary?.let { s -> item { Text(s, color = Ink.copy(alpha = 0.9f), fontSize = 15.sp) } }
                item { Text("${det.chapters.size} chapters", color = Ink, fontWeight = FontWeight.Bold, fontSize = 19.sp) }
                items(det.chapters) { c ->
                    Row(Modifier.fillMaxWidth().clickable { read(c) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, color = Ink, fontWeight = FontWeight.Medium, maxLines = 2)
                            Text(listOfNotNull(c.date, c.group).joinToString(" · "), color = Dim, fontSize = 12.sp)
                        }
                        if (prog?.first == c.id) Icon(Icons.Filled.Bookmark, null, tint = Accent)
                    }
                    HorizontalDivider(color = Outline)
                }
            } ?: run { if (error == null) item { Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) } } }
        }
    }
}

// MARK: Reading stats and About

object ReadingStats {
    private var started = 0L
    fun start() { started = System.currentTimeMillis() }
    fun stop() {
        if (started == 0L) return
        val secs = ((System.currentTimeMillis() - started) / 1000).coerceAtMost(3 * 3600); started = 0L
        if (secs < 5) return
        val k = "stats." + day(System.currentTimeMillis())
        LibraryStore.setPrefStr(k, (LibraryStore.prefStr(k, "0").toLongOrNull() ?: 0L).plus(secs).toString())
        val all = LibraryStore.prefStr("stats.total", "0").toLongOrNull() ?: 0L
        LibraryStore.setPrefStr("stats.total", (all + secs).toString())
    }
    fun day(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(ms))
    fun seconds(daysAgo: Int) = LibraryStore.prefStr("stats." + day(System.currentTimeMillis() - daysAgo * 86_400_000L), "0").toLongOrNull() ?: 0L
    val streak: Int get() { var n = 0; var i = if (seconds(0) < 60) 1 else 0; while (seconds(i) >= 60) { n++; i++ }; return n }
    fun text(s: Long): String { val m = s / 60; return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" }
}

@Composable
fun ReadingStatsScreen() {
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("Reading stats")
        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            @Composable fun stat(t: String, v: String, m: Modifier) = Column(m.asaCard()) { Text(t, color = Dim, fontSize = 13.sp); Text(v, color = Ink, fontWeight = FontWeight.Bold, fontSize = 24.sp, maxLines = 1) }
            val week = (0..6).sumOf { ReadingStats.seconds(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { stat("Today", ReadingStats.text(ReadingStats.seconds(0)), Modifier.weight(1f)); stat("Streak", "${ReadingStats.streak} days", Modifier.weight(1f)) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { stat("This week", ReadingStats.text(week), Modifier.weight(1f)); stat("All time", ReadingStats.text(LibraryStore.prefStr("stats.total", "0").toLongOrNull() ?: 0), Modifier.weight(1f)) }
            Column(Modifier.asaCard()) {
                Text("The last 7 days", color = Ink, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                val vals = (6 downTo 0).map { ReadingStats.seconds(it) }
                val top = maxOf(vals.maxOrNull() ?: 0L, 60L)
                Row(Modifier.fillMaxWidth().height(150.dp).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                    vals.forEachIndexed { i, v ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().height((120f * v / top).coerceAtLeast(4f).dp).clip(RoundedCornerShape(6.dp)).background(if (i == 6) Accent else Accent.copy(alpha = 0.45f)))
                            Text(java.text.SimpleDateFormat("EEEEE", java.util.Locale.getDefault()).format(java.util.Date(System.currentTimeMillis() - (6 - i) * 86_400_000L)), color = Dim, fontSize = 12.sp)
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                stat("Finished", "${LibraryStore.books.count { it.progress >= 0.995 }}", Modifier.weight(1f))
                stat("Reading now", "${LibraryStore.books.count { it.lastOpened != null && it.progress < 0.995 }}", Modifier.weight(1f))
            }
            Text("Reading time is counted while a book is open, on this phone only.", color = Dim, fontSize = 13.sp)
        }
    }
}

@Composable
fun AboutScreen() {
    val ctx = LocalContext.current
    fun open(u: String) = ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)))
    val notice = remember { try { ctx.assets.open("NOTICE.txt").bufferedReader().readText() } catch (e: Exception) { "" } }
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("License and credits")
        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.asaCard(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("License", color = Ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("Libra is free software under the GNU General Public License, version 3 or (at your option) any later version. You may share and change it under the terms of that license. It comes with no warranty.", color = Dim)
                TextButton({ open("https://github.com/drjohnasaad/Libra") }) { Text("Source code: github.com/drjohnasaad/Libra", color = Accent) }
                TextButton({ open("https://www.gnu.org/licenses/gpl-3.0.html") }) { Text("GNU GPL version 3", color = Accent) }
            }
            Column(Modifier.asaCard(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Includes code from Asabunko by Stiven Gjekaj, GPL-3.0.", color = Ink, fontWeight = FontWeight.Bold)
                Text("The comic and manga reader (paged, right to left, webtoon), comic import with ComicInfo.xml, the OPDS browser, the Suwayomi client, the warm dark and paper look, and the LNReader and Paperback plugin support (1.5, licensed sources only) come from Asabunko.", color = Dim)
                TextButton({ open("https://github.com/Stiven-Gjekaj/Asabunko") }) { Text("Asabunko on GitHub", color = Accent) }
            }
            Column(Modifier.asaCard(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Third-party licenses", color = Ink, fontWeight = FontWeight.Bold)
                Text("Karla typeface: Copyright 2019 The Karla Project Authors, SIL Open Font License 1.1. Coil, OkHttp: Apache License 2.0. QuickJS: MIT License; quickjs-wrapper: Apache License 2.0. PdfBox-Android: Apache License 2.0. AndroidX and Jetpack Compose: Apache License 2.0. Full texts are in the licenses folder of the source code.", color = Dim)
            }
            if (notice.isNotEmpty()) Text(notice, color = Dim, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
    }
}
