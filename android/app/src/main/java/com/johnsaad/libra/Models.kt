package com.johnsaad.libra

import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.text.Normalizer

enum class BookSource(val label: String) {
    GUTENBERG("Project Gutenberg"), STANDARD_EBOOKS("Standard Ebooks"), OPEN_LIBRARY("Open Library"), INTERNET_ARCHIVE("Internet Archive"),
    DOAB("DOAB"), OAPEN("OAPEN"), WIKISOURCE_EN("Wikisource"), WIKISOURCE_AR("ويكي مصدر"), OPDS("OPDS catalog"), WEB("Web library"), IMPORTED("Imported"),
    LOC("Library of Congress"), WDL("World Digital Library (LoC)"), HATHI("HathiTrust"), GALLICA("Gallica · BnF"), NDL("National Diet Library"),
    GOOGLE_BOOKS("Google Books"), WIKISOURCE_OTHER("Wikisource (other languages)"),
    HINDAWI("مؤسسة هنداوي · Hindawi"), LIBRIVOX("LibriVox"), ARXIV("arXiv"), REGISTRY("Libra sources");

    val flag: String get() = when (this) { LOC, WDL, HATHI -> "🇺🇸"; GALLICA -> "🇫🇷"; NDL -> "🇯🇵"; else -> "" }
    val isWorldLibrary: Boolean get() = this in setOf(LOC, WDL, HATHI, GALLICA, NDL, GOOGLE_BOOKS, INTERNET_ARCHIVE, OPEN_LIBRARY, WIKISOURCE_OTHER)
    val display: String get() = if (flag.isEmpty()) label else "$flag $label"
}

@Serializable
data class BookFile(val url: String, val format: String)

@Serializable
data class CatalogBook(
    val id: String,
    val title: String,
    val author: String,
    val source: BookSource,
    val coverUrl: String? = null,
    val language: String = "",
    val subjects: List<String> = emptyList(),
    val summary: String = "",
    val license: String = "",
    val pageUrl: String? = null,
    val files: List<BookFile> = emptyList(),
    val iaIdentifier: String? = null,
    val wikisourceTitle: String? = null,
    val readOnlineUrl: String? = null,
    val isbn: String? = null,
) {
    /** A file Libra can download directly (catalog file, open Internet Archive item, Wikisource text). */
    val hasDirect: Boolean get() = files.isNotEmpty() || iaIdentifier != null || wikisourceTitle != null
    val formatList: List<String>
        get() {
            val order = listOf("epub", "pdf", "html", "fb2", "txt", "azw3", "mobi", "docx", "cbz", "wikisource")
            return files.map { it.format }.distinct().sortedBy { order.indexOf(it).let { i -> if (i < 0) 99 else i } }
        }
    val badge: Pair<String, Int>? get() { val l = formatList; val f = bestFile?.format ?: l.firstOrNull() ?: return null; return f to maxOf(0, l.size - 1) }
    val bestFile: BookFile?
        get() {
            for (f in listOf("epub", "html", "pdf", "fb2", "txt", "azw3", "mobi", "docx", "cbz", "wikisource")) files.firstOrNull { it.format == f }?.let { return it }
            return files.firstOrNull()
        }
}

@Serializable
data class Bookmark(val chapter: Int, val fraction: Double, val label: String, val date: Long = System.currentTimeMillis())

@Serializable
data class Highlight(val chapter: Int, val text: String, val note: String = "", val date: Long = System.currentTimeMillis(),
    // 1.1 PDF reader: colour, style and line boxes on the page (fractions of page width/height, top-left origin)
    val id: String = java.util.UUID.randomUUID().toString(), val color: String = "yellow", val style: String = "highlight",
    val rects: List<List<Float>> = emptyList())

@Serializable
data class LibraryBook(
    val id: String,
    val title: String,
    val author: String,
    val source: BookSource,
    val format: String,
    val fileName: String,
    val coverUrl: String? = null,
    val language: String = "",
    val license: String = "",
    val origin: String = "",
    val added: Long = System.currentTimeMillis(),
    val lastOpened: Long? = null,
    val chapter: Int = 0,
    val fraction: Double = 0.0,
    val page: Int = 0,
    val progress: Double = 0.0,
    val bookmarks: List<Bookmark> = emptyList(),
    val highlights: List<Highlight> = emptyList(),
    /** 1.3: heart from the long-press menu. */
    val favorite: Boolean = false,
    /** 1.4: comic reading mode (leftToRight · rightToLeft · vertical; empty = default) and "Read as comic" for a PDF. */
    val comicMode: String = "",
    val pdfAsComic: Boolean = false,
) {
    val isRtl: Boolean get() = language.startsWith("ar") || TextTools.looksArabic(title)
}

@Serializable
data class WebLibrary(val name: String, val arabicName: String, val url: String, val userAdded: Boolean = false, val searchTemplate: String? = null) {
    /** Link to the site's own search results (opened in the built-in browser; never fetched by Libra). */
    fun searchUrl(query: String): String {
        val q = URLEncoder.encode(query, "UTF-8")
        searchTemplate?.let { return it.replace("{q}", q) }
        val host = android.net.Uri.parse(url).host ?: ""
        return "https://duckduckgo.com/?q=" + URLEncoder.encode("site:$host $query", "UTF-8")
    }
}

object WebLibraries {
    val builtIn = listOf(
        WebLibrary("St-Takla", "موقع الأنبا تكلا", "https://st-takla.org/faq/site/sitemap.html"),
        WebLibrary("Jesox", "جيزوكس", "https://jesox.com/", searchTemplate = "https://jesox.com/?s={q}"),
        WebLibrary("Pope Shenouda III writings", "كتابات البابا شنوده الثالث", "https://popeshenouda.org.eg/articles-and-other-writings/", searchTemplate = "https://popeshenouda.org.eg/?s={q}"),
        WebLibrary("Christian Library", "المكتبة المسيحية", "https://www.christianlib.com/42670.html/", searchTemplate = "https://www.christianlib.com/?s={q}"),
        WebLibrary("Qenshrin", "قنشرين", "https://www.qenshrin.com/archives/16283", searchTemplate = "https://www.qenshrin.com/?s={q}"),
        WebLibrary("Coptology Theology", "كوبتولوجي - لاهوت", "https://www.coptology.com/Theology/index.html"),
        WebLibrary("CopticChurch.net Books", "كتب كوبتك تشيرش", "https://copticchurch.net/books"),
        WebLibrary("Open Internet Archive", "أرشيف الإنترنت", "https://archive.org/download/", searchTemplate = "https://archive.org/search?query={q}"),
    )
}

object TextTools {
    fun looksArabic(s: String): Boolean {
        var ar = 0; var latin = 0
        for (c in s.take(400)) {
            if (c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F') ar++ else if (c in 'A'..'z') latin++
        }
        return ar > 0 && ar >= latin / 2
    }

    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun decodeEntities(s: String): String {
        var t = s
        for ((a, b) in listOf("&nbsp;" to " ", "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'", "&lt;" to "<", "&gt;" to ">", "&#8217;" to "’",
            "&#8220;" to "“", "&#8221;" to "”", "&mdash;" to "—", "&ndash;" to "–", "&hellip;" to "…", "&amp;" to "&")) t = t.replace(a, b)
        return t
    }

    fun plain(html: String): String {
        var s = html.replace(Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>"), " ")
        s = s.replace(Regex("(?i)<br ?/?>|</p>|</div>|</h[1-6]>|</li>|</tr>"), "\n")
        s = s.replace(Regex("<[^>]+>"), "")
        s = decodeEntities(s)
        s = s.replace(Regex("[ \\t\\r]+"), " ")
        s = s.replace(Regex("\\n\\s*\\n+"), "\n\n")
        return s.trim()
    }

    /** Lower-case, Arabic tashkeel removed, alef / ya / ta marbuta unified. */
    fun normalize(s: String): String {
        var t = s.lowercase()
        t = t.replace(Regex("[\\u064B-\\u0652\\u0640]"), "")
        t = t.replace(Regex("[أإآ]"), "ا").replace("ى", "ي").replace("ة", "ه")
        t = Normalizer.normalize(t, Normalizer.Form.NFKC)
        return t
    }

    fun safeFileName(s: String): String {
        val t = s.replace(Regex("[/\\\\:?%*|\"<>\\n\\r\\t]"), " ").trim()
        return (t.ifEmpty { "book" }).take(80)
    }
}

/** "Show Islamic content" (Settings, off by default). */
object ContentFilter {
    var showIslamic = false
    private val words = listOf("quran", "qur'an", "qur’an", "koran", "islam", "muslim", "hadith", "sharia", "sufi", "prophet muhammad", "mohammedan",
        "قرآن", "القرآن", "قران", "إسلام", "اسلام", "الإسلام", "الاسلام", "إسلامي", "اسلامي", "حديث شريف", "الحديث النبوي",
        "صحيح البخاري", "صحيح مسلم", "فقه", "تفسير", "سنن", "السيرة النبوية", "صلى الله عليه وسلم", "رضي الله عنه",
        "مسند", "الشافعي", "ابن تيمية", "البداية والنهاية", "مصنف", "شرح النووي", "رياض الصالحين")
    fun isIslamic(t: String): Boolean { val l = t.lowercase(); return words.any { l.contains(it) } }
    fun hides(b: CatalogBook): Boolean = !showIslamic && isIslamic((listOf(b.title, b.author, b.summary) + b.subjects).joinToString(" "))
}

/** Fuzzy, Arabic-normalized title/author matching for "Where to find it". */
object Matching {
    private val stop = setOf("the", "a", "an", "of", "and", "or", "in", "ال", "و", "في", "من")
    fun key(s: String): String = TextTools.normalize(s).replace(Regex("[^\\p{L}\\p{N}]+"), " ").split(" ").filter { it.isNotEmpty() && it !in stop }.joinToString(" ")
    fun tokens(s: String): Set<String> = key(s).split(" ").map { w ->
        var x = w
        for (p in listOf("وال", "بال", "فال", "ال")) if (x.startsWith(p) && x.length > p.length + 2) { x = x.drop(p.length); break }
        x
    }.filter { it.length > 1 }.toSet()

    private fun head(s: String) = s.split(':', ';', '(').first()
    fun similar(a: String, b: String, threshold: Double = 0.6): Boolean {
        val x = tokens(head(a)); val y = tokens(head(b))
        if (x.isEmpty() || y.isEmpty()) return false
        val common = x.intersect(y).size.toDouble()
        return common / minOf(x.size, y.size) >= threshold && common / maxOf(x.size, y.size) >= 0.34
    }
    fun sameAuthor(a: String, b: String) = a.isEmpty() || b.isEmpty() || tokens(a).intersect(tokens(b)).isNotEmpty()
    fun sameWork(a: CatalogBook, b: CatalogBook) = similar(a.title, b.title) && sameAuthor(a.author, b.author)
}

data class Work(val title: String, val author: String, val books: List<CatalogBook>) {
    val id: String get() = books.firstOrNull()?.id ?: title
    val cover: String? get() = books.firstOrNull { it.coverUrl != null }?.coverUrl
    val sourceCount: Int get() = books.map { it.source }.toSet().size

    companion object {
        fun group(list: List<CatalogBook>): List<Work> {
            val works = mutableListOf<Work>()
            for (b in list) {
                val i = works.indexOfFirst { Matching.sameWork(it.books[0], b) }
                if (i >= 0) {
                    val w = works[i]
                    if (w.books.none { it.id == b.id }) works[i] = w.copy(books = w.books + b, author = w.author.ifEmpty { b.author })
                } else works.add(Work(b.title, b.author, listOf(b)))
            }
            return works
        }
    }
}
