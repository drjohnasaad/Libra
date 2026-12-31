package com.johnsaad.libra

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object Net {
    const val UA = "Libra/1.2 (Android e-book reader; free legal catalogs)"
    val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true).build()

    suspend fun text(url: String): String? = withContext(Dispatchers.IO) {
        try {
            client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        } catch (e: Exception) { null }
    }
    suspend fun json(url: String): JSONObject? = text(url)?.let { try { JSONObject(it) } catch (e: Exception) { null } }
    suspend fun jsonArray(url: String): JSONArray? = text(url)?.let { try { JSONArray(it) } catch (e: Exception) { null } }

    fun url(base: String, q: Map<String, String>): String {
        val b = base.toHttpUrl().newBuilder()
        for ((k, v) in q) b.addQueryParameter(k, v)
        return b.build().toString()
    }
    fun resolve(base: String, href: String): String = try { URI(base).resolve(href.replace(" ", "%20")).toString() } catch (e: Exception) { href }
}

/** Small Atom / OPDS parser. */
object Atom {
    data class Link(val href: String, val rel: String, val type: String, val title: String)
    data class Entry(var id: String = "", var title: String = "", var author: String = "", var summary: String = "", var language: String = "",
                     var rights: String = "", val links: MutableList<Link> = mutableListOf(), val categories: MutableList<String> = mutableListOf(),
                     var thumbnail: String? = null)
    data class Feed(val entries: List<Entry>, val links: List<Link>)

    fun parse(xml: String): Feed {
        val entries = mutableListOf<Entry>(); val feedLinks = mutableListOf<Link>()
        try {
            val p = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()
            p.setInput(StringReader(xml))
            var cur: Entry? = null; var inAuthor = false; val text = StringBuilder()
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> {
                        text.clear()
                        val name = p.name.substringAfter(':')
                        fun a(n: String) = p.getAttributeValue(null, n)
                        when (name) {
                            "entry" -> cur = Entry()
                            "author" -> inAuthor = true
                            "link" -> { val l = Link(a("href") ?: "", a("rel") ?: "", a("type") ?: "", a("title") ?: ""); if (cur != null) cur.links.add(l) else feedLinks.add(l) }
                            "category" -> (a("label") ?: a("term"))?.let { cur?.categories?.add(it) }
                            "thumbnail" -> a("url")?.let { cur?.thumbnail = it }
                        }
                    }
                    XmlPullParser.TEXT -> text.append(p.text)
                    XmlPullParser.END_TAG -> {
                        val t = text.toString().trim()
                        val c = cur
                        if (c != null) when (p.name.substringAfter(':')) {
                            "entry" -> { entries.add(c); cur = null }
                            "author" -> inAuthor = false
                            "name" -> if (inAuthor && c.author.isEmpty()) c.author = t
                            "title" -> if (!inAuthor) c.title = t
                            "id" -> c.id = t
                            "summary", "content" -> if (c.summary.isEmpty()) c.summary = TextTools.plain(t)
                            "language" -> c.language = t
                            "rights" -> c.rights = t
                        }
                        text.clear()
                    }
                }
                ev = try { p.next() } catch (e: Exception) { XmlPullParser.END_DOCUMENT }
            }
        } catch (e: Exception) { }
        return Feed(entries, feedLinks)
    }
}

/** Free, legal, no-API-key catalogs only. No LibGen, Anna's Archive, Z-Library or any other pirate site. */
object Catalogs {
    // Project Gutenberg (Gutendex, with gutenberg.org OPDS as fallback)
    suspend fun gutenberg(search: String = "", topic: String = "", languages: String = ""): List<CatalogBook> {
        val q = mutableMapOf<String, String>()
        if (search.isNotEmpty()) q["search"] = search
        if (topic.isNotEmpty()) q["topic"] = topic
        if (languages.isNotEmpty()) q["languages"] = languages
        else if (LangFilter.active.isNotEmpty()) q["languages"] = LangFilter.active.filter { it.length == 2 }.sorted().joinToString(",")
        Net.json(Net.url("https://gutendex.com/books", q))?.optJSONArray("results")?.let { arr ->
            val out = (0 until arr.length()).mapNotNull { gutendexBook(arr.getJSONObject(it)) }
            if (out.isNotEmpty()) return out
        }
        val query = search.ifEmpty { topic }
        val u = if (query.isEmpty()) "https://www.gutenberg.org/ebooks/search.opds/?sort_order=downloads"
                else Net.url("https://www.gutenberg.org/ebooks/search.opds/", mapOf("query" to query + if (languages == "ar") " l.ar" else ""))
        val xml = Net.text(u) ?: return emptyList()
        return Atom.parse(xml).entries.mapNotNull { e ->
            val num = Regex("ebooks/(\\d+)\\.opds").find(e.id)?.groupValues?.get(1) ?: return@mapNotNull null
            pgBook(num, e.title, e.summary, languages, emptyList())
        }
    }

    private fun pgBook(id: String, title: String, author: String, language: String, subjects: List<String>) = CatalogBook(
        id = "pg-$id", title = title, author = author, source = BookSource.GUTENBERG,
        coverUrl = "https://www.gutenberg.org/cache/epub/$id/pg$id.cover.medium.jpg", language = language, subjects = subjects,
        license = "Public domain in the USA (Project Gutenberg)", pageUrl = "https://www.gutenberg.org/ebooks/$id",
        files = listOf(BookFile("https://www.gutenberg.org/ebooks/$id.epub3.images", "epub"), BookFile("https://www.gutenberg.org/ebooks/$id.txt.utf-8", "txt")))

    private fun gutendexBook(r: JSONObject): CatalogBook? {
        val id = r.optInt("id", -1); val title = r.optString("title")
        if (id < 0 || title.isEmpty() || r.optBoolean("copyright", false)) return null
        val authors = r.optJSONArray("authors")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("name") } } ?: emptyList()
        fun strs(k: String) = r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        var b = pgBook(id.toString(), title, authors.joinToString(", "), strs("languages").firstOrNull() ?: "", strs("subjects") + strs("bookshelves"))
        r.optJSONObject("formats")?.let { f ->
            val keys = f.keys().asSequence().toList()
            val files = mutableListOf<BookFile>()
            f.optString("application/epub+zip").takeIf { it.isNotEmpty() }?.let { files.add(BookFile(it, "epub")) }
            keys.firstOrNull { it.startsWith("text/html") }?.let { files.add(BookFile(f.getString(it), "html")) }
            keys.firstOrNull { it.startsWith("text/plain") }?.let { files.add(BookFile(f.getString(it), "txt")) }
            val cover = f.optString("image/jpeg").takeIf { it.isNotEmpty() }
            b = b.copy(coverUrl = cover ?: b.coverUrl, files = files.ifEmpty { b.files })
        }
        return b
    }

    // Standard Ebooks: public Atom feed + catalog search page (epub downloads may ask for human verification, so the XHTML edition is used)
    suspend fun standardEbooksNew(): List<CatalogBook> {
        val xml = Net.text("https://standardebooks.org/feeds/atom/new-releases") ?: return emptyList()
        return Atom.parse(xml).entries.map { e ->
            seBook(e.id, e.title, e.author).copy(summary = e.summary, subjects = e.categories.toList(), coverUrl = e.thumbnail ?: seBook(e.id, "", "").coverUrl)
        }
    }

    suspend fun standardEbooks(search: String): List<CatalogBook> {
        val html = Net.text(Net.url("https://standardebooks.org/ebooks", mapOf("query" to search, "per-page" to "24"))) ?: return emptyList()
        val seen = mutableSetOf<String>()
        return Regex("href=\"/ebooks/([a-z0-9-]+/[a-z0-9/-]+)\"").findAll(html).mapNotNull { m ->
            val path = m.groupValues[1]
            if (path.split("/").size < 2 || path.contains("downloads") || path.endsWith("/text") || !seen.add(path)) return@mapNotNull null
            val parts = path.split("/")
            fun nice(s: String) = s.split("-").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
            seBook("https://standardebooks.org/ebooks/$path", nice(parts[1]), nice(parts[0]))
        }.toList()
    }

    private fun seBook(page: String, title: String, author: String): CatalogBook {
        val path = page.substringAfter("/ebooks/")
        val file = path.replace("/", "_")
        return CatalogBook(id = "se-$path", title = title, author = author, source = BookSource.STANDARD_EBOOKS,
            coverUrl = "$page/downloads/cover-thumbnail.jpg", language = "en", license = "Public domain (CC0 1.0), Standard Ebooks", pageUrl = page,
            files = listOf(BookFile("$page/text/single-page", "html"), BookFile("$page/downloads/$file.epub", "epub")))
    }

    // Open Library (only public, downloadable Internet Archive scans)
    suspend fun openLibrary(search: String): List<CatalogBook> {
        val o = Net.json(Net.url("https://openlibrary.org/search.json", mapOf("q" to search, "ebook_access" to "public", "has_fulltext" to "true", "limit" to "20",
            "fields" to "key,title,author_name,cover_i,ia,language,subject"))) ?: return emptyList()
        val docs = o.optJSONArray("docs") ?: return emptyList()
        return (0 until docs.length()).mapNotNull { i ->
            val d = docs.getJSONObject(i)
            fun strs(k: String) = d.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            val ia = strs("ia").filter { !it.startsWith("bwb_") }.take(6)
            val key = d.optString("key")
            if (ia.isEmpty() || key.isEmpty()) return@mapNotNull null
            CatalogBook(id = "ol-$key", title = d.optString("title"), author = strs("author_name").take(2).joinToString(", "), source = BookSource.OPEN_LIBRARY,
                coverUrl = if (d.has("cover_i")) "https://covers.openlibrary.org/b/id/${d.optInt("cover_i")}-M.jpg" else null,
                language = strs("language").firstOrNull() ?: "", subjects = strs("subject").take(6),
                license = "Public domain / open access scan (Internet Archive)", pageUrl = "https://openlibrary.org$key", iaIdentifier = ia.joinToString(","))
        }
    }

    // Internet Archive: public domain by date or an open licence; lending-only collections excluded
    const val IA_OPEN = "mediatype:texts AND -collection:(inlibrary OR printdisabled OR lendinglibrary) AND (licenseurl:* OR date:[0001-01-01 TO 1928-12-31])"
    const val ARABIC_CHRISTIAN = "language:(ara OR Arabic) AND subject:(Christian OR Christianity OR Coptic OR Bible OR Church OR قبطي OR مسيحي OR المسيحية OR الكنيسة OR الكتاب المقدس)"

    suspend fun internetArchive(query: String, rows: Int = 30): List<CatalogBook> {
        val b = "https://archive.org/advancedsearch.php".toHttpUrl().newBuilder()
            .addQueryParameter("q", "($query) AND $IA_OPEN").addQueryParameter("rows", rows.toString()).addQueryParameter("output", "json")
            .addQueryParameter("sort[]", "downloads desc")
        for (f in listOf("identifier", "title", "creator", "language", "subject", "licenseurl", "date")) b.addQueryParameter("fl[]", f)
        val docs = Net.json(b.build().toString())?.optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        return (0 until docs.length()).mapNotNull { i ->
            val d = docs.getJSONObject(i)
            fun strs(k: String): List<String> = d.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }
                ?: d.optString(k).takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: emptyList()
            val id = d.optString("identifier").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val lic = d.optString("licenseurl").takeIf { it.isNotEmpty() }?.let { "Open licence: $it" } ?: "Public domain (published before 1929)"
            val lang = strs("language").firstOrNull() ?: ""
            CatalogBook(id = "ia-$id", title = strs("title").firstOrNull() ?: id, author = strs("creator").take(2).joinToString(", "),
                source = BookSource.INTERNET_ARCHIVE, coverUrl = "https://archive.org/services/img/$id",
                language = if (lang.lowercase().startsWith("ar")) "ar" else lang, subjects = strs("subject").take(8), license = lic,
                pageUrl = "https://archive.org/details/$id", iaIdentifier = id)
        }
    }

    /** An open, downloadable file of an Internet Archive item; null for lending-only / restricted items. */
    suspend fun resolveIA(identifiers: String): BookFile? {
        for (id in identifiers.split(",")) {
            val o = Net.json("https://archive.org/metadata/$id") ?: continue
            val meta = o.optJSONObject("metadata")
            if (meta?.optString("access-restricted-item") == "true" || o.optBoolean("is_dark", false)) continue
            val files = o.optJSONArray("files") ?: continue
            val list = (0 until files.length()).map { files.getJSONObject(it) }.filter { it.optString("private") != "true" }
            val picks: List<Pair<String, (String, String) -> Boolean>> = listOf(
                "epub" to { n, _ -> n.endsWith(".epub") },
                "pdf" to { n, f -> n.endsWith(".pdf") && (f.contains("Text PDF") || f == "PDF") },
                "pdf" to { n, _ -> n.endsWith(".pdf") },
                "txt" to { n, _ -> n.endsWith("_djvu.txt") },
                "txt" to { n, _ -> n.endsWith(".txt") })
            for ((fmt, test) in picks) {
                val f = list.firstOrNull { test(it.optString("name").lowercase(), it.optString("format")) } ?: continue
                val name = f.optString("name").split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                return BookFile("https://archive.org/download/$id/$name", fmt)
            }
        }
        return null
    }

    // DOAB / OAPEN (DSpace REST)
    suspend fun dspace(base: String, source: BookSource, search: String): List<CatalogBook> {
        val arr = Net.jsonArray(Net.url("$base/rest/search", mapOf("query" to search, "expand" to "metadata,bitstreams", "limit" to "20"))) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val item = arr.getJSONObject(i)
            val meta = item.optJSONArray("metadata")
            fun m(k: String): List<String> = meta?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("key") == k }.map { it.optString("value") } } ?: emptyList()
            val title = m("dc.title").firstOrNull() ?: item.optString("name")
            if (title.isEmpty()) return@mapNotNull null
            val files = mutableListOf<BookFile>(); var cover: String? = null
            item.optJSONArray("bitstreams")?.let { bs ->
                for (j in 0 until bs.length()) {
                    val b = bs.getJSONObject(j)
                    val link = b.optString("retrieveLink").takeIf { it.isNotEmpty() } ?: continue
                    val mime = b.optString("mimeType")
                    if (b.optString("bundleName") == "THUMBNAIL" || mime.startsWith("image/")) { if (cover == null) cover = base + link; continue }
                    if (mime == "application/pdf") files.add(BookFile(base + link, "pdf"))
                    if (mime == "application/epub+zip") files.add(0, BookFile(base + link, "epub"))
                }
            }
            if (files.isEmpty()) m("oapen.identifier.downloadUrl").firstOrNull()?.let { files.add(BookFile(it, "pdf")) }
            if (files.isEmpty()) return@mapNotNull null
            val handle = item.optString("handle").ifEmpty { title }
            CatalogBook(id = "${source.name}-$handle", title = title, author = (m("dc.contributor.author") + m("dc.contributor.editor")).take(2).joinToString(", "),
                source = source, coverUrl = cover, language = m("dc.language").firstOrNull() ?: "", subjects = m("dc.subject.other").take(6),
                summary = m("dc.description.abstract").firstOrNull() ?: "", license = m("dc.rights").firstOrNull() ?: "Open access",
                pageUrl = "$base/handle/$handle", files = files)
        }
    }

    // Wikisource (English and Arabic)
    suspend fun wikisource(search: String, arabic: Boolean): List<CatalogBook> = wikisource(search, if (arabic) "ar" else "en")

    suspend fun wikisource(search: String, host: String, limit: Int = 20): List<CatalogBook> {
        val o = Net.json(Net.url("https://$host.wikisource.org/w/api.php", mapOf("action" to "query", "list" to "search", "srsearch" to search,
            "srnamespace" to "0", "srlimit" to limit.toString(), "format" to "json"))) ?: return emptyList()
        val hits = o.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        return (0 until hits.length()).map { i ->
            val h = hits.getJSONObject(i)
            wikisourceBook(h.optString("title"), host).copy(summary = TextTools.plain(h.optString("snippet")))
        }
    }

    fun wikisourceBook(title: String, arabic: Boolean, author: String = "", label: String = ""): CatalogBook =
        wikisourceBook(title, if (arabic) "ar" else "en", author, label)

    fun wikisourceBook(title: String, host: String, author: String = "", label: String = ""): CatalogBook {
        val page = "https://$host.wikisource.org/wiki/" + URLEncoder.encode(title.replace(" ", "_"), "UTF-8").replace("+", "%20").replace("%2F", "/")
        return CatalogBook(id = "ws-$host-$title", title = label.ifEmpty { title.replace("/", " · ") }, author = author,
            source = when (host) { "ar" -> BookSource.WIKISOURCE_AR; "en" -> BookSource.WIKISOURCE_EN; else -> BookSource.WIKISOURCE_OTHER }, language = host, license = "Public domain text on Wikisource",
            pageUrl = page, files = listOf(BookFile(page, "wikisource")), wikisourceTitle = title)
    }

    // User OPDS catalogs
    suspend fun opds(url: String, search: String = ""): List<CatalogBook> {
        var feed = Atom.parse(Net.text(url) ?: return emptyList())
        val tpl = feed.links.firstOrNull { it.rel == "search" && it.href.contains("{searchTerms}") }
        if (search.isNotEmpty() && tpl != null) {
            Net.text(Net.resolve(url, tpl.href.replace("{searchTerms}", URLEncoder.encode(search, "UTF-8"))))?.let { feed = Atom.parse(it) }
        }
        val books = feed.entries.mapNotNull { e ->
            val files = mutableListOf<BookFile>(); var cover: String? = null
            for (l in e.links) {
                val u = Net.resolve(url, l.href)
                if (l.rel.contains("image")) { if (cover == null || l.rel.endsWith("thumbnail")) cover = u; continue }
                if (!l.rel.contains("acquisition")) continue
                Formats.formatForMime(l.type)?.let { files.add(BookFile(u, it)) }
            }
            if (files.isEmpty()) null else CatalogBook(id = "opds-" + e.id.ifEmpty { e.title }, title = e.title, author = e.author, source = BookSource.OPDS,
                coverUrl = cover, language = e.language, subjects = e.categories.toList(), summary = e.summary, license = e.rights, pageUrl = url, files = files)
        }
        if (search.isEmpty() || tpl != null) return books
        val n = TextTools.normalize(search)
        return books.filter { TextTools.normalize(it.title + " " + it.author).contains(n) }
    }

    data class SearchGroup(val id: String, val source: String, val books: List<CatalogBook>)

    fun iaQuote(q: String): String { val c = q.replace("\"", " ").trim(); return "title:($c) OR creator:($c) OR subject:($c)" }

    suspend fun searchAll(q: String, opdsCatalogs: List<String>): List<SearchGroup> = coroutineScope {
        val arabic = TextTools.looksArabic(q)
        val jobs = mutableListOf(
            async { SearchGroup("wsar", "ويكي مصدر (Arabic Wikisource)", wikisource(q, true)) },
            async { SearchGroup("pg", "Project Gutenberg", gutenberg(search = q)) },
            async { SearchGroup("ol", "Open Library", openLibrary(q)) },
            async { SearchGroup("ia", "Internet Archive", internetArchive(iaQuote(q))) },
            async { SearchGroup("oapen", "OAPEN", dspace("https://library.oapen.org", BookSource.OAPEN, q)) },
            async { SearchGroup("doab", "DOAB", dspace("https://directory.doabooks.org", BookSource.DOAB, q)) },
        )
        if (!arabic) {
            jobs.add(async { SearchGroup("se", "Standard Ebooks", standardEbooks(q)) })
            jobs.add(async { SearchGroup("wsen", "Wikisource", wikisource(q, false)) })
        }
        opdsCatalogs.forEachIndexed { i, u -> jobs.add(async { SearchGroup("opds$i", URI(u).host ?: "OPDS", opds(u, q)) }) }
        val order = listOf("wsar", "pg", "se", "ol", "ia", "wsen", "oapen", "doab")
        jobs.awaitAll().map { g -> g.copy(books = g.books.filter { keepBook(it) }) }.filter { it.books.isNotEmpty() }
            .sortedBy { order.indexOf(it.id).let { i -> if (i < 0) 99 else i } }
    }
}

data class Shelf(val id: String, val title: String, val load: suspend () -> List<CatalogBook>)

object Shelves {
    val vanDyck = Catalogs.wikisourceBook("الكتاب المقدس", true, "ترجمة فان دايك (1865) · ويكي مصدر", "الكتاب المقدس (ترجمة فان دايك)")
    val arabicChristianCurated = listOf(vanDyck) + listOf(
        "إنجيل متى" to "إنجيل متى", "إنجيل مرقس" to "إنجيل مرقس", "إنجيل لوقا" to "إنجيل لوقا", "إنجيل يوحنا" to "إنجيل يوحنا",
        "سفر المزامير" to "سفر المزامير", "سفر التكوين" to "سفر التكوين", "سفر الأمثال" to "سفر الأمثال",
        "رسالة بولس الرسول إلى أهل رومية" to "رسالة رومية").map { Catalogs.wikisourceBook(it.first, true, "فان دايك · ويكي مصدر", it.second) }
    val arabicClassicsCurated = listOf("كليلة ودمنة", "ألف ليلة وليلة", "رسالة الغفران", "النظرات", "مقدمة ابن خلدون").map { Catalogs.wikisourceBook(it, true, "ويكي مصدر") }

    val all = listOf(
        Shelf("popular", "Popular") { Catalogs.gutenberg() },
        Shelf("se", "New on Standard Ebooks") { Catalogs.standardEbooksNew() },
        Shelf("classics", "Classics") { Catalogs.gutenberg(topic = "literature") },
        Shelf("arabic", "Arabic books · كتب عربية") {
            arabicClassicsCurated + Catalogs.gutenberg(languages = "ar") +
                Catalogs.internetArchive("language:(ara OR Arabic) AND -subject:(Christian OR Coptic OR Bible)", 24)
        },
        Shelf("arChristian", "Arabic Christian books · مكتبة مسيحية عربية") { arabicChristianCurated + Catalogs.internetArchive(Catalogs.ARABIC_CHRISTIAN, 12) },
        Shelf("copticHistory", "تاريخ الكنيسة القبطية · Coptic History") { WorldLibraries.copticHistory() },
        Shelf("iaArChristian", "Internet Archive · كتب مسيحية عربية") { Catalogs.internetArchive(Catalogs.ARABIC_CHRISTIAN, 40) },
        Shelf("christian", "Christian & spiritual") { Catalogs.gutenberg(topic = "christian") },
        Shelf("children", "Children's") { Catalogs.gutenberg(topic = "children") },
        Shelf("science", "Science") { Catalogs.gutenberg(topic = "science") },
        Shelf("openaccess", "Open access (OAPEN)") { Catalogs.dspace("https://library.oapen.org", BookSource.OAPEN, "history") },
    )
    val subjects = listOf("History", "Philosophy", "Poetry", "Adventure", "Mystery", "Romance", "Theology", "Psychology", "Travel", "Drama", "Coptic", "تاريخ", "شعر")
}
