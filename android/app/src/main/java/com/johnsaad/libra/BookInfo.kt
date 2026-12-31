package com.johnsaad.libra

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Locale

@Serializable
data class BookEdition(val id: String, val title: String = "", val year: String = "", val publisher: String = "", val language: String = "",
                       val isbn13: String = "", val isbn10: String = "", val editionName: String = "")

/** Details gathered automatically from keyless sources, the file itself, and (only where those are missing) the on-device model. */
@Serializable
data class BookInfo(
    val version: Int = 2,
    val title: String = "", val author: String = "", val year: String = "", val originalLanguage: String = "",
    val about: String = "", val aboutSource: String = "", val subjects: List<String> = emptyList(), val pages: Int? = null,
    val cover: String? = null, val isbn13: String = "", val isbn10: String = "",
    val ratingAverage: Double? = null, val ratingCount: Int? = null, val ratingSource: String = "",
    val editionCount: Int? = null, val firstEdition: String = "", val latestEditionYear: String = "", val editionStatement: String = "",
    val editions: List<BookEdition> = emptyList(), val copiesSold: String = "",
    val wikipediaUrl: String? = null, val olWorkUrl: String? = null, val altTitles: Map<String, String> = emptyMap(), val wordCount: Int? = null,
    val aiAbout: Boolean = false, val aiThemes: String = "", val aiAuthor: String = "", val aiEra: String = "", val aiLanguage: String = "", val aiGenre: String = "",
    val edited: Boolean = false, val fetched: Long = System.currentTimeMillis(), val queryTitle: String = "", val queryAuthor: String = "",
) {
    val readingTime: String get() {
        val w = wordCount ?: pages?.let { it * 275 } ?: return ""
        if (w < 2000) return ""
        val m = w / 230
        return if (m >= 60) "≈ ${m / 60} h ${m % 60} min" else "≈ $m min"
    }
    val ratingText: String get() {
        val a = ratingAverage ?: return ""; val c = ratingCount ?: return ""
        if (c <= 0) return ""
        return "%.1f ★ · %d rating%s · %s".format(a, c, if (c == 1) "" else "s", ratingSource)
    }
}

object BookInfoStore {
    val infos = mutableStateMapOf<String, BookInfo>()
    val loading = mutableStateListOf<String>()
    private val file get() = File(LibraryStore.root, "details.json")
    private var loaded = false
    private val aiMutex = Mutex()

    fun ensure() {
        if (loaded) return
        loaded = true
        try { infos.putAll(Formats.json.decodeFromString<Map<String, BookInfo>>(file.readText())) } catch (_: Exception) {}
    }
    fun save() { val snap = infos.toMap(); LibraryStore.scope.launch(Dispatchers.IO) { try { file.writeText(Formats.json.encodeToString(snap)) } catch (_: Exception) {} } }
    fun info(key: String): BookInfo? { ensure(); return infos[key] }
    fun set(key: String, i: BookInfo) { infos[key] = i; save() }

    suspend fun load(key: String, title: String, author: String, isbn: String? = null, language: String = "", gutenbergId: String? = null,
                     base: BookInfo? = null, local: String = "", localWords: Int? = null, force: Boolean = false) {
        ensure()
        val old = infos[key]
        if (!force && old != null && old.version == 2 && System.currentTimeMillis() - old.fetched < 30L * 24 * 3600 * 1000) return
        if (key in loading) return
        loading.add(key)
        try {
            var i = BookInfoService.lookup(title, author, isbn, language, gutenbergId)
            if (base != null) i = i.copy(cover = i.cover ?: base.cover, author = i.author.ifEmpty { base.author },
                about = i.about.ifEmpty { base.about }, aboutSource = if (i.about.isEmpty()) base.aboutSource else i.aboutSource,
                isbn13 = i.isbn13.ifEmpty { base.isbn13 }, isbn10 = i.isbn10.ifEmpty { base.isbn10 }, pages = i.pages ?: base.pages)
            if (localWords != null) i = i.copy(wordCount = localWords)
            if (old != null && old.edited) i = i.copy(about = old.about, aboutSource = old.aboutSource, edited = true)
            infos[key] = i
            save()
            // On-device AI runs silently afterwards: queued, one book at a time, low priority; results simply appear.
            if (OnDeviceAI.available) {
                val snap = i
                LibraryStore.scope.launch(Dispatchers.Default) {
                    aiMutex.withLock {
                        val e = BookInfoService.enrichWithAI(snap, title, author, local)
                        withContext(Dispatchers.Main) {
                            val cur = infos[key] ?: return@withContext
                            infos[key] = cur.copy(
                                about = if (!cur.edited && e.aiAbout && cur.about.length < 120) e.about else cur.about,
                                aboutSource = if (!cur.edited && e.aiAbout && cur.about.length < 120) e.aboutSource else cur.aboutSource,
                                aiAbout = !cur.edited && e.aiAbout && cur.about.length < 120,
                                aiThemes = e.aiThemes, aiAuthor = e.aiAuthor, aiEra = e.aiEra, aiLanguage = e.aiLanguage, aiGenre = e.aiGenre)
                            save()
                        }
                    }
                }
            }
        } finally { loading.remove(key) }
    }
}

object BookInfoService {
    val olLang = mapOf("eng" to "en", "ara" to "ar", "fre" to "fr", "fra" to "fr", "ger" to "de", "deu" to "de", "spa" to "es", "ita" to "it", "por" to "pt",
        "rus" to "ru", "gre" to "el", "ell" to "el", "lat" to "la", "heb" to "he", "jpn" to "ja", "chi" to "zh", "zho" to "zh", "dut" to "nl", "nld" to "nl",
        "pol" to "pl", "tur" to "tr", "per" to "fa", "fas" to "fa")
    fun languageName(code: String): String { val c = olLang[code.lowercase()] ?: code; return Locale(c).getDisplayLanguage(Locale.ENGLISH).ifEmpty { code } }
    fun appLanguage(): String = Locale.getDefault().language.ifEmpty { "en" }
    fun allowed(text: String, title: String, author: String): Boolean =
        ContentFilter.showIslamic || ContentFilter.isIslamic("$title $author") || !ContentFilter.isIslamic(text)

    data class Partial(var author: String? = null, var about: String = "", var year: String? = null, var language: String? = null,
                       var subjects: List<String> = emptyList(), var pages: Int? = null, var cover: String? = null, var isbn13: String? = null,
                       var isbn10: String? = null, var rating: Pair<Double, Int>? = null, var editionCount: Int? = null,
                       var editions: List<BookEdition> = emptyList(), var edition: String? = null, var url: String? = null,
                       var workUrl: String? = null, var labels: Map<String, String> = emptyMap())

    private fun arr(o: JSONObject?, k: String): List<String> = o?.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    private fun descr(v: Any?): String = when (v) { is String -> v; is JSONObject -> v.optString("value"); else -> "" }

    suspend fun lookup(rawTitle: String, author: String, isbn: String?, language: String, gutenbergId: String?): BookInfo = coroutineScope {
        val title = rawTitle.split(':', ';', '(').first().trim()
        val first = author.split(',').first().trim()
        val arabic = TextTools.looksArabic(title) || language.startsWith("ar")
        val ol = async { try { openLibrary(title, first, isbn) } catch (e: Exception) { null } }
        val gb = async { try { googleBooks(title, first, isbn) } catch (e: Exception) { null } }
        val wp = async { try { wikipedia(title, first, if (arabic) "ar" else appLanguage()) } catch (e: Exception) { null } }
        val gd = async { try { gutendex(gutenbergId) } catch (e: Exception) { null } }
        val o = ol.await(); val g = gb.await(); val w = wp.await(); val gx = gd.await()
        val abouts = listOf((w?.about ?: "") to "Wikipedia", (g?.about ?: "") to "Google Books", (o?.about ?: "") to "Open Library", (gx?.about ?: "") to "Project Gutenberg")
        val about = abouts.firstOrNull { it.first.isNotEmpty() && allowed(it.first, title, author) }
        val years = listOfNotNull(o?.year, w?.year, g?.year).mapNotNull { it.toIntOrNull() }.filter { it in 1..2099 }
        val subj = ((o?.subjects ?: emptyList()) + (g?.subjects ?: emptyList()) + (gx?.subjects ?: emptyList())).filter { allowed(it, title, author) }
            .distinctBy { it.lowercase() }.take(10)
        val eds = o?.editions ?: emptyList()
        val dated = eds.filter { it.year.toIntOrNull() != null }.sortedBy { it.year.toInt() }
        var i13 = o?.isbn13 ?: g?.isbn13 ?: ""; var i10 = o?.isbn10 ?: g?.isbn10 ?: ""
        if (!isbn.isNullOrEmpty()) { if (isbn.length == 13 && i13.isEmpty()) i13 = isbn else if (isbn.length == 10 && i10.isEmpty()) i10 = isbn }
        val rating = o?.rating?.takeIf { it.second > 0 }?.let { Triple(it.first, it.second, "Open Library") }
            ?: g?.rating?.takeIf { it.second > 0 }?.let { Triple(it.first, it.second, "Google Books") }
        val alt = (w?.labels ?: emptyMap()).toMutableMap()
        for (e in eds) if (e.title.isNotEmpty() && e.language.isNotEmpty() && alt[e.language] == null) alt[e.language] = e.title
        BookInfo(title = rawTitle, author = author.ifEmpty { o?.author ?: g?.author ?: "" }, year = years.minOrNull()?.toString() ?: "",
            originalLanguage = w?.language ?: o?.language?.let { languageName(it) } ?: if (language.isEmpty()) "" else languageName(language),
            about = about?.first ?: "", aboutSource = about?.second ?: "", subjects = subj, pages = o?.pages ?: g?.pages,
            cover = o?.cover ?: g?.cover ?: w?.cover, isbn13 = i13, isbn10 = i10,
            ratingAverage = rating?.first, ratingCount = rating?.second, ratingSource = rating?.third ?: "",
            editionCount = o?.editionCount, editions = eds,
            firstEdition = dated.firstOrNull()?.let { listOf(it.year, it.publisher).filter { s -> s.isNotEmpty() }.joinToString(" · ") } ?: "",
            latestEditionYear = dated.lastOrNull()?.year ?: "",
            editionStatement = eds.firstOrNull { it.editionName.isNotEmpty() }?.editionName ?: (g?.edition ?: ""),
            wikipediaUrl = w?.url, olWorkUrl = o?.workUrl, altTitles = alt, queryTitle = rawTitle, queryAuthor = author)
    }

    suspend fun openLibrary(title: String, author: String, isbn: String?): Partial? {
        val q = mutableMapOf("limit" to "6", "fields" to "key,title,author_name,first_publish_year,language,subject,number_of_pages_median,cover_i,isbn,edition_count,ratings_average,ratings_count")
        if (!isbn.isNullOrEmpty()) q["q"] = "isbn:$isbn" else { q["title"] = title; if (author.isNotEmpty()) q["author"] = author }
        val docs = Net.json(Net.url("https://openlibrary.org/search.json", q))?.optJSONArray("docs") ?: return null
        val d = (0 until docs.length()).map { docs.getJSONObject(it) }.firstOrNull { d ->
            !isbn.isNullOrEmpty() || (Matching.similar(title, d.optString("title"), 0.5) && Matching.sameAuthor(author, arr(d, "author_name").joinToString(" ")))
        } ?: return null
        val key = d.optString("key").ifEmpty { return null }
        val p = Partial()
        p.author = arr(d, "author_name").take(2).joinToString(", ")
        if (d.has("first_publish_year")) p.year = d.optInt("first_publish_year").toString()
        p.language = arr(d, "language").firstOrNull()
        p.subjects = arr(d, "subject").take(8)
        if (d.has("number_of_pages_median")) p.pages = d.optInt("number_of_pages_median")
        if (d.has("cover_i")) p.cover = "https://covers.openlibrary.org/b/id/${d.optInt("cover_i")}-L.jpg"
        val isbns = arr(d, "isbn")
        p.isbn13 = isbns.firstOrNull { it.length == 13 }; p.isbn10 = isbns.firstOrNull { it.length == 10 }
        if (d.has("edition_count")) p.editionCount = d.optInt("edition_count")
        p.workUrl = "https://openlibrary.org$key"
        val (w, r, e) = coroutineScope {
            val a = async { Net.json("https://openlibrary.org$key.json") }
            val b = async { Net.json("https://openlibrary.org$key/ratings.json") }
            val c = async { Net.json("https://openlibrary.org$key/editions.json?limit=40") }
            Triple(a.await(), b.await(), c.await())
        }
        if (w != null) {
            p.about = descr(w.opt("description")).replace(Regex("\\[\\d+]|\\(\\[source]\\[\\d+]\\)|-{3,}[\\s\\S]*"), "").trim()
            if (p.subjects.isEmpty()) p.subjects = arr(w, "subjects").take(8)
        }
        val s = r?.optJSONObject("summary")
        if (s != null && s.optInt("count") > 0) p.rating = s.optDouble("average") to s.optInt("count")
        else if (d.optInt("ratings_count") > 0) p.rating = d.optDouble("ratings_average") to d.optInt("ratings_count")
        val entries = e?.optJSONArray("entries")
        if (entries != null) {
            p.editions = (0 until entries.length()).map { entries.getJSONObject(it) }.map { x ->
                val year = Regex("(1[0-9]{3}|20[0-9]{2})").find(x.optString("publish_date"))?.value ?: ""
                val lang = x.optJSONArray("languages")?.optJSONObject(0)?.optString("key")?.substringAfterLast('/') ?: ""
                BookEdition(x.optString("key"), x.optString("title"), year, arr(x, "publishers").firstOrNull() ?: "", olLang[lang] ?: lang,
                    arr(x, "isbn_13").firstOrNull() ?: "", arr(x, "isbn_10").firstOrNull() ?: "", x.optString("edition_name"))
            }.sortedBy { it.year.toIntOrNull() ?: 9999 }
            if (p.isbn13 == null) p.isbn13 = p.editions.firstOrNull { it.isbn13.isNotEmpty() }?.isbn13
            if (p.isbn10 == null) p.isbn10 = p.editions.firstOrNull { it.isbn10.isNotEmpty() }?.isbn10
        }
        return p
    }

    suspend fun googleBooks(title: String, author: String, isbn: String?): Partial? {
        var q = "intitle:\"$title\"" + if (author.isNotEmpty()) " inauthor:$author" else ""
        if (!isbn.isNullOrEmpty()) q = "isbn:$isbn"
        val items = Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", mapOf("q" to q, "maxResults" to "5")))?.optJSONArray("items") ?: return null
        val v = (0 until items.length()).mapNotNull { items.getJSONObject(it).optJSONObject("volumeInfo") }.firstOrNull { v ->
            !isbn.isNullOrEmpty() || (Matching.similar(title, v.optString("title"), 0.5) && Matching.sameAuthor(author, arr(v, "authors").joinToString(" ")))
        } ?: return null
        val p = Partial()
        p.author = arr(v, "authors").joinToString(", ")
        p.about = TextTools.plain(v.optString("description"))
        p.year = v.optString("publishedDate").take(4).ifEmpty { null }
        p.language = v.optString("language").ifEmpty { null }
        p.subjects = arr(v, "categories")
        if (v.has("pageCount")) p.pages = v.optInt("pageCount")
        p.cover = v.optJSONObject("imageLinks")?.let { it.optString("thumbnail").ifEmpty { it.optString("smallThumbnail") } }?.replace("http://", "https://")?.ifEmpty { null }
        v.optJSONArray("industryIdentifiers")?.let { a ->
            for (k in 0 until a.length()) { val id = a.getJSONObject(k); if (id.optString("type") == "ISBN_13") p.isbn13 = id.optString("identifier"); if (id.optString("type") == "ISBN_10") p.isbn10 = id.optString("identifier") }
        }
        if (v.optInt("ratingsCount") > 0) p.rating = v.optDouble("averageRating") to v.optInt("ratingsCount")
        return p
    }

    private val workWords = listOf("book", "novel", "poem", "play", "treatise", "work", "epic", "essay", "chronicle", "collection", "text", "gospel",
        "كتاب", "رواية", "قصيدة", "مسرحية", "ملحمة", "ديوان", "مخطوط")

    suspend fun wikipedia(title: String, author: String, lang: String): Partial? {
        for (l in if (lang == "en") listOf("en") else listOf(lang, "en")) {
            val hits = Net.json(Net.url("https://$l.wikipedia.org/w/api.php", mapOf("action" to "query", "list" to "search", "srsearch" to "$title $author",
                "srlimit" to "4", "format" to "json", "utf8" to "1")))?.optJSONObject("query")?.optJSONArray("search") ?: continue
            for (k in 0 until minOf(3, hits.length())) {
                val t = hits.getJSONObject(k).optString("title")
                if (!Matching.similar(title, t, 0.5)) continue
                val enc = URLEncoder.encode(t.replace(" ", "_"), "UTF-8").replace("+", "%20")
                val s = Net.json("https://$l.wikipedia.org/api/rest_v1/page/summary/$enc") ?: continue
                val desc = s.optString("description").lowercase()
                val p = Partial()
                p.about = s.optString("extract")
                p.cover = s.optJSONObject("thumbnail")?.optString("source")
                p.url = s.optJSONObject("content_urls")?.optJSONObject("mobile")?.optString("page")
                var isWork = workWords.any { desc.contains(it) }
                val q = s.optString("wikibase_item")
                if (q.isNotEmpty()) wikidata(q)?.let { wd -> p.labels = wd.labels; if (wd.isWork) isWork = true; p.year = wd.year; p.language = wd.language }
                if (isWork) return p
            }
        }
        return null
    }

    data class WD(val labels: Map<String, String>, val year: String?, val language: String?, val isWork: Boolean)

    suspend fun wikidata(q: String): WD? {
        val e = Net.json(Net.url("https://www.wikidata.org/w/api.php", mapOf("action" to "wbgetentities", "ids" to q, "props" to "labels|claims", "format" to "json")))
            ?.optJSONObject("entities")?.optJSONObject(q) ?: return null
        val labels = mutableMapOf<String, String>()
        e.optJSONObject("labels")?.let { o -> for (k in o.keys()) if (k.length <= 3) o.optJSONObject(k)?.optString("value")?.let { labels[k] = it } }
        val claims = e.optJSONObject("claims") ?: JSONObject()
        fun values(p: String): List<JSONObject> = claims.optJSONArray(p)?.let { a -> (0 until a.length()).mapNotNull { a.getJSONObject(it).optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value") } } ?: emptyList()
        val year = (values("P577") + values("P571")).mapNotNull { Regex("^[+-]0*([0-9]{1,4})-").find(it.optString("time"))?.groupValues?.get(1) }.firstOrNull()
        var language: String? = null
        values("P407").firstOrNull()?.optString("id")?.takeIf { it.isNotEmpty() }?.let { lq ->
            language = Net.json(Net.url("https://www.wikidata.org/w/api.php", mapOf("action" to "wbgetentities", "ids" to lq, "props" to "labels", "languages" to "en", "format" to "json")))
                ?.optJSONObject("entities")?.optJSONObject(lq)?.optJSONObject("labels")?.optJSONObject("en")?.optString("value")?.replaceFirstChar { it.uppercase() }
        }
        return WD(labels, year, language, claims.has("P50") || claims.has("P577") || claims.has("P407"))
    }

    suspend fun gutendex(id: String?): Partial? {
        if (id == null) return null
        val d = Net.json("https://gutendex.com/books/$id") ?: return null
        return Partial(about = arr(d, "summaries").firstOrNull()?.replace("(This is an automatically generated summary.)", "")?.trim() ?: "", subjects = arr(d, "subjects").take(6))
    }

    // Local PDF: info dictionary, ISBN on the first pages, first page as cover
    data class LocalMeta(val title: String = "", val author: String = "", val cover: File? = null, val isbn: String? = null)

    fun pdfMeta(file: File, coverOut: File): LocalMeta = try {
        DeepMine.appContext?.let { PDFBoxResourceLoader.init(it) }
        var title = ""; var author = ""; var isbn: String? = null
        PDDocument.load(file).use { pd ->
            pd.documentInformation?.let { title = it.title ?: ""; author = it.author ?: "" }
            val st = PDFTextStripper(); st.startPage = 1; st.endPage = minOf(3, pd.numberOfPages)
            val t = st.getText(pd)
            isbn = Regex("ISBN[-: ]*((?:97[89][- ]?)?[0-9][-0-9 ]{8,15}[0-9Xx])").find(t)?.groupValues?.get(1)?.uppercase()?.filter { it.isDigit() || it == 'X' }
                ?.takeIf { it.length == 10 || it.length == 13 }
        }
        var cover: File? = null
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            if (r.pageCount > 0) r.openPage(0).use { p ->
                val w = 500; val h = (w.toFloat() * p.height / p.width).toInt().coerceIn(200, 1200)
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                coverOut.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) }; cover = coverOut
            }
        }
        LocalMeta(title, author, cover, isbn)
    } catch (e: Throwable) { LocalMeta() }

    // On-device AI fallback: only the book's own text and fetched descriptions
    suspend fun enrichWithAI(info: BookInfo, title: String, author: String, local: String): BookInfo {
        if (!OnDeviceAI.available) return info
        val weak = info.about.length < 120 || info.author.isEmpty() || info.year.isEmpty() || info.originalLanguage.isEmpty()
        if (!weak) return info
        var material = ""
        if (info.about.isNotEmpty()) material += "Description (${info.aboutSource}): ${info.about}\n\n"
        if (info.subjects.isNotEmpty()) material += "Subjects: ${info.subjects.joinToString(", ")}\n\n"
        if (local.isNotEmpty()) material += "Opening pages and contents of the book:\n${local.take(6000)}"
        if (material.length < 200) return info
        val arabic = TextTools.looksArabic(title + local.take(400))
        val ins = "You describe a book using ONLY the material given. Never invent facts, links, ratings or sales. If something is not in the material, write \"unknown\".\n" +
            "Reply in ${if (arabic) "Arabic" else "English"} with exactly these lines:\nABOUT: 2-4 sentences on what the book is about\nTHEMES: 3-6 key themes, comma separated\n" +
            "AUTHOR: the likely author\nERA: the likely period it was written\nLANGUAGE: the language it was written in\nGENRE: the genre"
        val r = OnDeviceAI.respond(ins, "Title: $title\nAuthor (as given): $author\n\n$material") ?: return info
        fun line(k: String): String {
            val v = Regex("(?m)^\\s*$k\\s*:\\s*(.+)$").find(r)?.groupValues?.get(1)?.trim() ?: ""
            return if (v.lowercase().startsWith("unknown") || v == "غير معروف") "" else v
        }
        val about = line("ABOUT")
        return info.copy(
            about = if (info.about.length < 120 && about.isNotEmpty()) about else info.about,
            aboutSource = if (info.about.length < 120 && about.isNotEmpty()) "On-device AI" else info.aboutSource,
            aiAbout = info.about.length < 120 && about.isNotEmpty(),
            aiThemes = line("THEMES"), aiAuthor = if (info.author.isEmpty()) line("AUTHOR") else "",
            aiEra = if (info.year.isEmpty()) line("ERA") else "", aiLanguage = if (info.originalLanguage.isEmpty()) line("LANGUAGE") else "", aiGenre = line("GENRE"))
    }
}

object ISBN {
    fun clean(s: String) = s.uppercase().filter { it.isDigit() || it == 'X' }
    fun looksLike(s: String): Boolean {
        val c = clean(s)
        return s.trim().all { it.isDigit() || it == '-' || it == ' ' || it == 'X' || it == 'x' } && (c.length == 10 || c.length == 13)
    }
    suspend fun resolve(isbn: String): Pair<String, String>? {
        val i = clean(isbn)
        Net.json(Net.url("https://openlibrary.org/search.json", mapOf("q" to "isbn:$i", "fields" to "title,author_name", "limit" to "1")))
            ?.optJSONArray("docs")?.optJSONObject(0)?.let { d -> d.optString("title").takeIf { it.isNotEmpty() }?.let { return it to (d.optJSONArray("author_name")?.optString(0) ?: "") } }
        Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", mapOf("q" to "isbn:$i")))
            ?.optJSONArray("items")?.optJSONObject(0)?.optJSONObject("volumeInfo")?.let { v -> v.optString("title").takeIf { it.isNotEmpty() }?.let { return it to (v.optJSONArray("authors")?.optString(0) ?: "") } }
        return null
    }
}
