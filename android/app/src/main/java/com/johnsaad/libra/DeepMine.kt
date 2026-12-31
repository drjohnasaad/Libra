package com.johnsaad.libra

import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.Request
import java.io.File
import java.text.BreakIterator
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/** "Deep mine": full-text index of downloaded books, search with snippets, chapter extraction, summaries and answers. */
object DeepMine {
    @Serializable data class Section(val title: String, val text: String)
    data class Hit(val bookId: String, val bookTitle: String, val chapter: Int, val chapterTitle: String, val snippet: String)

    private val cache = ConcurrentHashMap<String, List<Section>>()
    var appContext: Context? = null

    private fun indexFile(id: String) = File(LibraryStore.indexRoot, id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(120) + "_" + Integer.toHexString(id.hashCode()) + ".json")

    fun buildIndex(id: String, doc: BookDocument, dir: File, file: File) {
        val f = indexFile(id)
        if (f.exists()) return
        val units = mutableListOf<Section>()
        when (doc.kind) {
            "flow" -> for (c in doc.chapters) {
                val cf = File(dir, c.path)
                units.add(Section(c.title, if (cf.exists()) TextTools.plain(Formats.decode(cf.readBytes())) else ""))
            }
            "pdf" -> try {
                appContext?.let { PDFBoxResourceLoader.init(it) }
                PDDocument.load(file).use { pd ->
                    val st = PDFTextStripper()
                    for (p in 1..pd.numberOfPages) { st.startPage = p; st.endPage = p; units.add(Section("Page $p", st.getText(pd))) }
                }
            } catch (e: Throwable) { Log.w("Libra", "pdf text", e) }
        }
        f.writeText(Formats.json.encodeToString(units))
        cache[id] = units
    }

    fun units(id: String): List<Section> {
        cache[id]?.let { return it }
        return try { Formats.json.decodeFromString<List<Section>>(indexFile(id).readText()).also { cache[id] = it } } catch (e: Exception) { emptyList() }
    }

    fun removeIndex(id: String) { indexFile(id).delete(); cache.remove(id) }

    fun search(query: String, books: List<LibraryBook>, limit: Int = 300): List<Hit> {
        val terms = Matching.key(query).split(" ").filter { it.isNotEmpty() }
        val first = terms.firstOrNull() ?: return emptyList()
        val hits = mutableListOf<Hit>()
        for (b in books) {
            units(b.id).forEachIndexed { i, u ->
                val norm = TextTools.normalize(u.text)
                if (!terms.all { norm.contains(it) }) return@forEachIndexed
                var from = 0; var per = 0
                while (per < 5) {
                    val pos = norm.indexOf(first, from); if (pos < 0) break
                    val approx = (pos * (u.text.length.toDouble() / maxOf(norm.length, 1))).toInt().coerceIn(0, maxOf(0, u.text.length - 1))
                    val snip = u.text.substring(maxOf(0, approx - 90), minOf(u.text.length, approx + 130)).replace("\n", " ")
                    hits.add(Hit(b.id, b.title, i, u.title, "…$snip…"))
                    per++; from = pos + first.length
                    if (hits.size >= limit) return hits
                }
            }
        }
        return hits
    }

    fun sentences(text: String): List<String> {
        val out = mutableListOf<String>()
        val it = BreakIterator.getSentenceInstance()
        it.setText(text)
        var s = it.first(); var e = it.next()
        while (e != BreakIterator.DONE) { val t = text.substring(s, e).trim(); if (t.length > 25) out.add(t); s = e; e = it.next() }
        return out
    }

    fun extractiveSummary(text: String, count: Int = 6): String {
        val ss = sentences(text)
        if (ss.size <= count) return ss.joinToString(" ")
        val freq = HashMap<String, Int>()
        for (s in ss) for (w in Matching.tokens(s)) if (w.length > 3) freq[w] = (freq[w] ?: 0) + 1
        val top = ss.mapIndexed { i, s ->
            val ws = Matching.tokens(s)
            i to (ws.sumOf { (freq[it] ?: 0).toDouble() } / maxOf(ws.size, 4) + if (i == 0) 1.0 else 0.0)
        }.sortedByDescending { it.second }.take(count).map { it.first }.sorted()
        return top.joinToString("\n") { "• " + ss[it] }
    }

    fun passages(question: String, units: List<Section>, count: Int = 4): List<Pair<Int, String>> {
        val q = Matching.tokens(question)
        val scored = mutableListOf<Triple<Int, String, Double>>()
        units.forEachIndexed { i, u ->
            for (p in u.text.split("\n\n")) if (p.length > 40) {
                val s = Matching.tokens(p).intersect(q).size.toDouble()
                if (s > 0) scored.add(Triple(i, p, s / sqrt(p.length / 400.0 + 1)))
            }
        }
        return scored.sortedByDescending { it.third }.take(count).map { it.first to it.second.take(700) }
    }
}

/** Gemini Nano through ML Kit GenAI Prompt API (AICore). Checked at runtime; other phones use extractive answers. */
object OnDeviceAI {
    private var model: GenerativeModel? = null
    @Volatile var available = false; private set
    var status = "Checking for Gemini Nano…"; private set

    suspend fun check() {
        try {
            val m = model ?: Generation.getClient().also { model = it }
            when (m.checkStatus()) {
                FeatureStatus.AVAILABLE -> { available = true; status = "Gemini Nano (on device)" }
                FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                    try { m.download().collect { } } catch (e: Exception) { Log.w("Libra", "nano download", e) }
                    available = m.checkStatus() == FeatureStatus.AVAILABLE
                    status = if (available) "Gemini Nano (on device)" else "Gemini Nano is still downloading; until then answers quote the book."
                }
                else -> { available = false; status = "Extractive mode: answers and summaries quote the book. Phones with Gemini Nano (e.g. Pixel 9, Galaxy S25) write them instead." }
            }
        } catch (e: Throwable) {
            available = false
            status = "Extractive mode: answers and summaries quote the book. Phones with Gemini Nano (e.g. Pixel 9, Galaxy S25) write them instead."
        }
    }

    /** On-device only; null when Gemini Nano isn't available. */
    suspend fun respond(instructions: String, prompt: String): String? = if (available) generate("$instructions\n\n$prompt") else null

    private suspend fun generate(prompt: String): String? = try {
        model?.generateContent(prompt)?.candidates?.firstOrNull()?.text
    } catch (e: Throwable) { Log.w("Libra", "nano", e); null }

    suspend fun summarize(text: String, title: String): String {
        if (available) {
            val ar = TextTools.looksArabic(text.take(2000))
            val ins = if (ar) "لخّص النص التالي بالعربية في نقاط قصيرة دقيقة. لا تضف معلومات من خارج النص." else "Summarize this book chapter in 5-8 short, accurate bullet points. Use only the text given."
            generate("$ins\n\n$title\n\n${text.take(6000)}")?.let { return it }
        }
        return withContext(Dispatchers.Default) { DeepMine.extractiveSummary(text) }
    }

    suspend fun answer(question: String, units: List<DeepMine.Section>, title: String): String {
        val ps = withContext(Dispatchers.Default) { DeepMine.passages(question, units, 5) }
        if (ps.isEmpty()) return if (TextTools.looksArabic(question)) "لم أجد في الكتاب ما يجيب عن هذا السؤال." else "I couldn't find anything in this book about that."
        val ctx = ps.joinToString("\n\n") { "[${units[it.first].title}] ${it.second}" }
        if (available) {
            generate("Answer the question about the book “$title” using only these excerpts. Name the chapter in brackets. If they don't answer it, say so. Answer in the question's language.\n\nExcerpts:\n${ctx.take(6000)}\n\nQuestion: $question")?.let { return it }
        }
        return (if (TextTools.looksArabic(question)) "أقرب المقاطع في الكتاب:\n\n" else "Closest passages in the book:\n\n") + ctx
    }
}

/** Verified direct files from a user-started web search ("positive sources"). */
data class WebHit(val url: String, val title: String, val domain: String, val format: String, val size: Long?)

object WebSearch {
    val blocked = listOf("libgen", "library.lol", "annas-archive", "z-lib", "zlibrary", "z-library", "singlelogin", "1lib", "b-ok", "bookfi",
        "pdfdrive", "sci-hub", "scihub", "ebook3000", "epdf.pub", "dokumen.pub", "vdoc.pub", "pdfcoffee", "ebin.pub", "oceanofpdf",
        "mega.nz", "mediafire", "4shared", "rapidgator", "uploaded.net", "nitroflare", "1fichier", "zippyshare", "ufile.io", "dl.free.fr",
        "kutubpdfbook", "foulabook", "noor-book")
    val shorteners = listOf("bit.ly", "t.co", "tinyurl", "goo.gl", "ow.ly", "cutt.ly", "shorturl", "is.gd", "buff.ly", "rebrand.ly", "t.ly", "adf.ly", "shorte.st")

    fun allowed(u: String): Boolean {
        val l = u.lowercase()
        if (!l.startsWith("http")) return false
        if (blocked.any { l.contains(it) }) return false
        val host = android.net.Uri.parse(u).host?.lowercase() ?: return false
        if (shorteners.any { host == it || host.endsWith(".$it") }) return false
        return !host.contains("duckduckgo.com")
    }

    private suspend fun duck(query: String): List<Pair<String, String>> {
        val html = withContext(Dispatchers.IO) {
            try {
                Net.client.newCall(Request.Builder().url(Net.url("https://html.duckduckgo.com/html/", mapOf("q" to query)))
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36").build())
                    .execute().use { it.body?.string() }
            } catch (e: Exception) { null }
        } ?: return emptyList()
        return Formats.matches(html, "<a[^>]*class=\"result__a\"[^>]*>.*?</a>").mapNotNull { a ->
            var href = TextTools.decodeEntities(Formats.attr(a, "href") ?: return@mapNotNull null)
            if (href.startsWith("//")) href = "https:$href"
            android.net.Uri.parse(href).getQueryParameter("uddg")?.let { href = it }
            if (href.contains("duckduckgo.com/y.js") || !allowed(href)) null else href to TextTools.plain(a)
        }
    }

    suspend fun search(title: String, author: String, sites: List<WebLibrary>): List<WebHit> = coroutineScope {
        val t = title.split(':', ';', '(').first().trim()
        val a = author.split(',').first()
        val qs = mutableListOf("\"$t\" $a filetype:pdf", "\"$t\" $a filetype:epub")
        val domains = sites.mapNotNull { android.net.Uri.parse(it.url).host }.filter { !it.contains("archive.org") }
        if (domains.isNotEmpty()) qs.add("$t (pdf OR epub OR doc) (" + domains.take(6).joinToString(" OR ") { "site:$it" } + ")")
        if (TextTools.looksArabic(t)) qs.add("$t كتاب pdf")
        val cands = LinkedHashMap<String, String>()
        for (q in qs) for ((u, l) in duck(q)) cands.putIfAbsent(u, l)
        cands.entries.take(24).map { (u, l) -> async { verify(u, l, t) } }.awaitAll().filterNotNull()
            .sortedWith(compareBy({ if (it.format == "epub") 0 else 1 }, { it.domain }))
    }

    /** HTTP 200/206, real PDF/EPUB/DOCX bytes and a title that fuzzy-matches. */
    suspend fun verify(url: String, label: String, title: String): WebHit? = withContext(Dispatchers.IO) {
        val nameText = java.net.URLDecoder.decode(url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.'), "UTF-8").replace(Regex("[-_+.]"), " ")
        if (!Matching.similar(title, label, 0.5) && !Matching.similar(title, nameText, 0.5)) return@withContext null
        try {
            Net.client.newCall(Request.Builder().url(url).header("Range", "bytes=0-2047").header("User-Agent", Net.UA).build()).execute().use { r ->
                if (r.code != 200 && r.code != 206) return@withContext null
                val final = r.request.url.toString()
                if (!allowed(final)) return@withContext null
                val src = r.body?.source() ?: return@withContext null
                src.request(2048)
                val b = src.buffer.snapshot().toByteArray().take(2048).toByteArray()
                if (b.size < 8) return@withContext null
                fun at(i: Int) = b[i].toInt() and 0xFF
                val head = String(b, Charsets.ISO_8859_1)
                val fmt = when {
                    at(0) == 0x25 && at(1) == 0x50 && at(2) == 0x44 && at(3) == 0x46 -> "pdf"
                    at(0) == 0x50 && at(1) == 0x4B && head.contains("application/epub+zip") -> "epub"
                    at(0) == 0x50 && at(1) == 0x4B && (head.contains("word/") || url.lowercase().contains(".docx")) -> "docx"
                    else -> null
                } ?: return@withContext null
                val size = r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: r.body?.contentLength()?.takeIf { r.code == 200 && it > 0 }
                WebHit(final, label.ifEmpty { nameText }, android.net.Uri.parse(final).host ?: "", fmt, size)
            }
        } catch (e: Exception) { null }
    }

    fun sizeText(n: Long?): String = when {
        n == null || n <= 0 -> ""
        n > 1_000_000 -> "%.1f MB".format(n / 1_000_000.0)
        else -> "${n / 1000} KB"
    }
}
