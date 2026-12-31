package com.johnsaad.libra

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder

/** 1.1: world libraries (keyless APIs), streamed catalog sources, and the Coptic History shelf. */
object WorldLibraries {
    private fun strs(o: JSONObject, k: String): List<String> = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }
        ?: o.optString(k).takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: emptyList()

    // Library of Congress (digitized items with an online PDF, not access-restricted)
    suspend fun loc(search: String, worldDigitalLibrary: Boolean = false, rows: Int = 20): List<CatalogBook> {
        val base = if (worldDigitalLibrary) "https://www.loc.gov/collections/world-digital-library/" else "https://www.loc.gov/books/"
        val q = mutableMapOf("q" to search, "fo" to "json", "c" to rows.toString())
        if (!worldDigitalLibrary) q["fa"] = "online-format:pdf"
        val res = Net.json(Net.url(base, q))?.optJSONArray("results") ?: return emptyList()
        return (0 until res.length()).mapNotNull { i ->
            val r = res.getJSONObject(i)
            val id = r.optString("id").ifEmpty { return@mapNotNull null }
            if (r.optBoolean("access_restricted", false)) return@mapNotNull null
            val title = r.optString("title").trim(' ', ',', '.', '/', ';', ':').ifEmpty { return@mapNotNull null }
            val files = mutableListOf<BookFile>()
            r.optJSONArray("resources")?.let { a -> for (j in 0 until a.length()) a.getJSONObject(j).optString("pdf").takeIf { it.startsWith("http") }?.let { files.add(BookFile(it, "pdf")) } }
            val lang = strs(r, "language").firstOrNull()?.lowercase() ?: ""
            val img = strs(r, "image_url").firstOrNull()?.let { if (it.startsWith("//")) "https:$it" else it }
            val page = id.replace("http://", "https://")
            CatalogBook(id = "loc-$id", title = title, author = strs(r, "contributor").take(2).joinToString(", ") { it.split(" ").joinToString(" ") { w -> w.replaceFirstChar { c -> c.uppercase() } } },
                source = if (worldDigitalLibrary) BookSource.WDL else BookSource.LOC, coverUrl = img, language = if (lang.startsWith("arab")) "ar" else lang,
                subjects = strs(r, "subject").take(6), summary = strs(r, "description").firstOrNull() ?: "",
                license = "Library of Congress digital collection (no known restrictions on online items)", pageUrl = page, files = files,
                readOnlineUrl = if (files.isEmpty()) page else null)
        }
    }

    // HathiTrust Bibliographic API by ISBN / OCLC; full-view items open online (PDF download needs a member login)
    suspend fun hathi(isbn: String?): List<CatalogBook> {
        if (isbn.isNullOrEmpty()) return emptyList()
        val o = Net.json("https://catalog.hathitrust.org/api/volumes/brief/isbn/$isbn.json") ?: return emptyList()
        val records = o.optJSONObject("records")
        val items = o.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val it = items.getJSONObject(i)
            val url = it.optString("itemURL").ifEmpty { return@mapNotNull null }
            val rights = it.optString("rightsCode")
            val full = rights.startsWith("pd") || rights.startsWith("cc")
            val rec = records?.optJSONObject(it.optString("fromRecord"))
            val title = rec?.optJSONArray("titles")?.optString(0) ?: "HathiTrust volume"
            CatalogBook(id = "hathi-" + it.optString("htid", url), title = title, author = it.optString("orig"), source = BookSource.HATHI,
                license = it.optString("usRightsString", rights), pageUrl = url, readOnlineUrl = if (full) url else null,
                summary = if (full) "Full view (public domain / open licence) · read online at HathiTrust" else "Search-only at HathiTrust")
        }
    }

    // Gallica (BnF) SRU — read online
    suspend fun gallica(search: String): List<CatalogBook> {
        val clean = search.replace("\"", " ")
        val xml = Net.text(Net.url("https://gallica.bnf.fr/SRU", mapOf("operation" to "searchRetrieve", "version" to "1.2", "maximumRecords" to "15",
            "query" to "gallica all \"$clean\" and dc.type all \"monographie\""))) ?: return emptyList()
        if (!xml.contains("searchRetrieveResponse")) return emptyList()
        return Formats.matches(xml, "<srw:record>(.*?)</srw:record>", 1).mapNotNull { rec ->
            fun dc(n: String) = Formats.matches(rec, "<dc:$n[^>]*>(.*?)</dc:$n>", 1).map { TextTools.decodeEntities(it) }
            val title = dc("title").firstOrNull() ?: return@mapNotNull null
            val ark = dc("identifier").firstOrNull { it.contains("ark:") } ?: return@mapNotNull null
            CatalogBook(id = "gallica-$ark", title = title, author = dc("creator").take(2).joinToString(", "), source = BookSource.GALLICA,
                coverUrl = "$ark.thumbnail", language = dc("language").firstOrNull() ?: "fr", subjects = dc("subject").take(5),
                license = dc("rights").joinToString(" ").ifEmpty { "Gallica" }, pageUrl = ark, readOnlineUrl = ark)
        }
    }

    // National Diet Library (Japan) OpenSearch
    suspend fun ndl(search: String): List<CatalogBook> {
        val xml = Net.text(Net.url("https://ndlsearch.ndl.go.jp/api/opensearch", mapOf("any" to search, "cnt" to "15"))) ?: return emptyList()
        if (!xml.contains("<rss")) return emptyList()
        return Formats.matches(xml, "<item>(.*?)</item>", 1).mapNotNull { it ->
            fun tag(n: String) = Formats.matches(it, "<$n[^>]*>(.*?)</$n>", 1).firstOrNull()?.let { s -> TextTools.decodeEntities(s) }
            val title = tag("title") ?: return@mapNotNull null
            val link = tag("link") ?: return@mapNotNull null
            CatalogBook(id = "ndl-$link", title = title, author = tag("author") ?: tag("dc:creator") ?: "", source = BookSource.NDL, language = "ja",
                license = "National Diet Library catalogue", pageUrl = link, readOnlineUrl = link)
        }
    }

    // Google Books, no key, filter=free-ebooks (public-domain downloads)
    suspend fun googleBooks(search: String): List<CatalogBook> {
        val items = Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", mapOf("q" to search, "filter" to "free-ebooks", "maxResults" to "20", "printType" to "books")))
            ?.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val it = items.getJSONObject(i)
            val v = it.optJSONObject("volumeInfo") ?: return@mapNotNull null
            val title = v.optString("title").ifEmpty { return@mapNotNull null }
            val a = it.optJSONObject("accessInfo")
            val files = mutableListOf<BookFile>()
            a?.optJSONObject("epub")?.optString("downloadLink")?.takeIf { s -> s.startsWith("http") }?.let { s -> files.add(BookFile(s, "epub")) }
            a?.optJSONObject("pdf")?.optString("downloadLink")?.takeIf { s -> s.startsWith("http") }?.let { s -> files.add(BookFile(s, "pdf")) }
            val ids = v.optJSONArray("industryIdentifiers")
            val isbn = ids?.let { arr -> (0 until arr.length()).map { k -> arr.getJSONObject(k) }.firstOrNull { o -> o.optString("type") == "ISBN_13" }?.optString("identifier") }
            CatalogBook(id = "gb-" + it.optString("id"), title = title, author = strs(v, "authors").take(2).joinToString(", "), source = BookSource.GOOGLE_BOOKS,
                coverUrl = v.optJSONObject("imageLinks")?.optString("thumbnail")?.replace("http://", "https://")?.ifEmpty { null },
                language = v.optString("language"), subjects = strs(v, "categories"), summary = v.optString("description"),
                license = "Free public-domain e-book (Google Books)", pageUrl = v.optString("infoLink").ifEmpty { v.optString("previewLink") }.ifEmpty { null },
                files = files, isbn = isbn, readOnlineUrl = if (files.isEmpty()) a?.optString("webReaderLink")?.ifEmpty { null } else null)
        }
    }

    val otherWikisources = listOf("fr", "de", "es", "it", "ru", "el", "la", "pt")
    suspend fun wikisourceOthers(search: String): List<CatalogBook> = coroutineScope {
        otherWikisources.map { h -> async { try { Catalogs.wikisource(search, h, 5) } catch (e: Exception) { emptyList() } } }.awaitAll().flatten()
    }

    // Streamed sources (federated search and "Where to find it")
    data class Source(val id: String, val label: String, val world: Boolean, val run: suspend () -> List<CatalogBook>)

    fun sources(q: String, opds: List<String>, isbn: String? = null, includeWorld: Boolean = true): List<Source> {
        val arabic = TextTools.looksArabic(q)
        val s = mutableListOf(
            Source("wsar", "ويكي مصدر", false) { Catalogs.wikisource(q, true) },
            Source("pg", "Gutenberg", false) { Catalogs.gutenberg(search = q) },
            Source("ol", "Open Library", true) { Catalogs.openLibrary(q) },
            Source("ia", "Internet Archive", true) { Catalogs.internetArchive(Catalogs.iaQuote(q)) },
            Source("oapen", "OAPEN", false) { Catalogs.dspace("https://library.oapen.org", BookSource.OAPEN, q) },
            Source("doab", "DOAB", false) { Catalogs.dspace("https://directory.doabooks.org", BookSource.DOAB, q) },
        )
        if (!arabic) {
            s.add(2, Source("se", "Standard Ebooks", false) { Catalogs.standardEbooks(q) })
            s.add(Source("wsen", "Wikisource", false) { Catalogs.wikisource(q, false) })
        }
        if (includeWorld) {
            s.add(Source("gb", "🌐 Google Books", true) { googleBooks(q) })
            s.add(Source("loc", "🇺🇸 Library of Congress", true) { loc(q) })
            s.add(Source("wdl", "🇺🇸 World Digital Library", true) { loc(q, true) })
            s.add(Source("gallica", "🇫🇷 Gallica", true) { gallica(q) })
            s.add(Source("ndl", "🇯🇵 NDL", true) { ndl(q) })
            s.add(Source("wsx", "Wikisource fr/de/es/it/ru…", true) { wikisourceOthers(q) })
            if (!isbn.isNullOrEmpty()) s.add(Source("hathi", "🇺🇸 HathiTrust", true) { hathi(isbn) })
        }
        opds.forEachIndexed { i, u -> s.add(Source("opds$i", try { URI(u).host ?: "OPDS" } catch (e: Exception) { "OPDS" }, false) { Catalogs.opds(u, q) }) }
        // 1.2: the source registry decides which built-in catalogs run (toggles + book languages) and adds its other live sources.
        val map = mapOf("wsar" to "ws-ar", "wsen" to "ws-en")
        val kept = s.filter { it.id != "wsx" && (it.id.startsWith("opds") || SourceRegistry.builtinOn(map[it.id] ?: it.id)) }.toMutableList()
        val have = kept.map { map[it.id] ?: it.id }.toSet()
        kept += RegistryAdapters.sources(q).filter { it.id !in have }
        return kept
    }

    /** Libraries without a keyless API: opened in the in-app browser ("Search on …"). */
    data class LinkLibrary(val name: String, val flag: String, val template: String)
    val linkLibraries = listOf(
        LinkLibrary("HathiTrust full-text", "🇺🇸", "https://babel.hathitrust.org/cgi/ls?q1={q};anyall1=phrase;lmt=ft"),
        LinkLibrary("British Library", "🇬🇧", "https://explore.bl.uk/search?q={q}"),
        LinkLibrary("Europeana", "🇪🇺", "https://www.europeana.eu/en/search?query={q}"),
        LinkLibrary("DPLA", "🇺🇸", "https://dp.la/search?q={q}"),
        LinkLibrary("Trove (Australia)", "🇦🇺", "https://trove.nla.gov.au/search/category/books?keyword={q}"),
        LinkLibrary("Deutsche Digitale Bibliothek", "🇩🇪", "https://www.deutsche-digitale-bibliothek.de/searchresults?query={q}"),
        LinkLibrary("Polona (Poland)", "🇵🇱", "https://polona.pl/search/?query={q}"),
        LinkLibrary("Delpher (Netherlands)", "🇳🇱", "https://www.delpher.nl/nl/boeken/results?query={q}"),
        LinkLibrary("Qatar Digital Library", "🇶🇦", "https://www.qdl.qa/en/search/site/{q}"),
        LinkLibrary("Bibliotheca Alexandrina", "🇪🇬", "https://www.bibalex.org/en/Search/Index?q={q}"),
        LinkLibrary("Find in a library near you (WorldCat)", "📍", "https://search.worldcat.org/search?q={q}"),
    )
    fun linkUrl(l: LinkLibrary, query: String, isbn: String?): String {
        val q = if (!isbn.isNullOrEmpty() && l.name.contains("WorldCat")) "bn:$isbn" else query
        return l.template.replace("{q}", URLEncoder.encode(q, "UTF-8").replace("+", "%20"))
    }

    // Coptic History shelf: reviewed Internet Archive items, all published before 1929 (public domain in the US), not lending / print-disabled
    private fun ia(id: String, title: String, author: String, year: String) = CatalogBook(id = "ia-$id", title = title, author = author,
        source = BookSource.INTERNET_ARCHIVE, coverUrl = "https://archive.org/services/img/$id", language = "ar",
        subjects = listOf("Coptic history", "تاريخ الكنيسة القبطية"), license = "Public domain (published $year)", pageUrl = "https://archive.org/details/$id", iaIdentifier = id)

    val copticCurated = listOf(
        ia("historyofpatriar0000beve_d4b4", "تاريخ البطاركة · History of the Patriarchs of the Coptic Church of Alexandria I", "Sawirus ibn al-Muqaffa · ed. B. Evetts (1904)", "1904"),
        ia("historyofpatriar0000beve", "تاريخ البطاركة · History of the Patriarchs of the Coptic Church of Alexandria III", "Sawirus ibn al-Muqaffa · ed. B. Evetts (1904)", "1904"),
        ia("AAlexandrina-149858", "تاريخ الكنيسة القبطية", "القمص منسى يوحنا (1924)", "1924"),
        ia("AAlexandrina-191583", "تاريخ الأمة القبطية", "مطبعة المقتطف (1925)", "1925"),
        ia("HistoryOfCopticNationChurch06HCM", "The Story of the Church of Egypt · History of the Coptic Nation", "Edith Louisa Butcher (1897)", "1897"),
    )
    const val COPTIC_QUERY = "language:(ara OR Arabic) AND (title:(تاريخ OR البطاركة) OR subject:(history OR تاريخ)) AND (title:(القبطية OR الأقباط OR البطاركة OR القبطي OR قبطي) OR subject:(Coptic OR قبطي OR الأقباط OR القبطية))"
    private val copticExcluded = setOf("ia-Coptic-History")

    suspend fun copticHistory(): List<CatalogBook> {
        val live = Catalogs.internetArchive(COPTIC_QUERY, 30)
        val out = copticCurated.toMutableList()
        for (b in live) if (b.id !in copticExcluded && out.none { it.id == b.id }) out.add(b)
        return out
    }
}
