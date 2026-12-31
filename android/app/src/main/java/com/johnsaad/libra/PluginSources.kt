// Libra 1.5: LNReader plugins and Paperback 0.9 extensions on Android, in QuickJS.
// Re-implemented in Kotlin after LNReader.swift and Paperback.swift of Asabunko by Stiven Gjekaj
// (https://github.com/Stiven-Gjekaj/Asabunko, GPL-3.0-or-later). Modifications copyright (C) 2026 John Saad.
package com.johnsaad.libra

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class PSeries(val id: String, val title: String, val cover: String?)
data class PChapter(val id: String, val title: String, val number: Double? = null, val date: String? = null, val group: String? = null)
data class PDetails(val series: PSeries, val author: String?, val summary: String?, val status: String?, val genres: List<String>, val chapters: List<PChapter>, val isNovel: Boolean?)
data class PPage(val items: List<PSeries>, val hasMore: Boolean)

sealed class PContent {
    data class Pages(val urls: List<String>, val headers: Map<String, String>) : PContent()
    data class Html(val html: String) : PContent()
}

interface PluginSource {
    val canShowLatest: Boolean
    val imageHeaders: Map<String, String>
    suspend fun popular(page: Int): PPage
    suspend fun latest(page: Int): PPage
    suspend fun search(query: String, page: Int): PPage
    suspend fun details(series: PSeries): PDetails
    suspend fun content(chapter: PChapter, series: PSeries): PContent
    fun close()
}

private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() }?.trim()
private fun JSONObject.num(k: String): Double? = if (isNull(k) || !has(k)) null else optDouble(k).takeIf { !it.isNaN() }
private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** One LNReader plugin (novels), as LNReader.swift. */
class LnReaderSource private constructor(private val js: PluginJs, private val site: String?, private val paged: Boolean,
                                         override val imageHeaders: Map<String, String>) : PluginSource {
    companion object {
        suspend fun load(id: String, code: String, ctx: Context): LnReaderSource {
            val js = PluginJs(id, ctx)
            js.start(paperback = false)
            js.evaluateAsset("lnreader.js")
            val o = JSONObject(js.invoke("__loadPlugin", code))
            val headers = o.optJSONObject("imageHeaders")?.let { h -> h.keys().asSequence().associateWith { h.optString(it) } } ?: emptyMap()
            return LnReaderSource(js, o.str("site"), o.optBoolean("paged"), headers)
        }
    }

    override val canShowLatest = true

    private fun cover(t: String?): String? = when {
        t.isNullOrBlank() -> null
        t.startsWith("http://") || t.startsWith("https://") -> t
        t.startsWith("//") -> "https:$t"
        site != null -> try { URI(site).resolve(t).toString() } catch (e: Exception) { null }
        else -> null
    }

    private fun page(json: String): PPage {
        val items = JSONArray(json).objects().map { PSeries(it.optString("path"), it.str("name") ?: it.optString("path"), cover(it.str("cover"))) }
        return PPage(items, items.isNotEmpty())
    }

    override suspend fun popular(page: Int) = page(js.invoke("(page) => plugin.popularNovels(page, { showLatestNovels: false, filters: __filters() })", page))
    override suspend fun latest(page: Int) = page(js.invoke("(page) => plugin.popularNovels(page, { showLatestNovels: true, filters: __filters() })", page))
    override suspend fun search(query: String, page: Int) = page(js.invoke("(q, page) => plugin.searchNovels(q, page)", query, page))

    override suspend fun details(series: PSeries): PDetails {
        val n = JSONObject(js.invoke("(path) => plugin.parseNovel(path)", series.id))
        var chapters = n.optJSONArray("chapters")?.objects() ?: emptyList()
        val total = if (n.has("totalPages")) n.optInt("totalPages") else 0
        if (paged && (total > 1 || chapters.isEmpty()) && total > 0) {
            chapters = (1..total).flatMap { p -> JSONObject(js.invoke("(path, page) => plugin.parsePage(path, page)", series.id, p.toString())).optJSONArray("chapters")?.objects() ?: emptyList() }
        }
        return PDetails(
            PSeries(series.id, n.str("name") ?: series.title, cover(n.str("cover")) ?: series.cover),
            n.str("author"), n.str("summary"), n.str("status"),
            (n.str("genres") ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() },
            chapters.mapIndexed { i, c -> PChapter(c.optString("path"), c.str("name") ?: "Chapter ${i + 1}", c.num("chapterNumber"), c.str("releaseTime")) },
            true
        )
    }

    override suspend fun content(chapter: PChapter, series: PSeries): PContent {
        val o = JSONObject(js.invoke("__parseChapter", chapter.id))
        val html = o.optString("html")
        if (html.replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").isBlank() && !Regex("(?i)<(img|image|svg)\\b").containsMatchIn(html)) {
            throw java.io.IOException(listOfNotNull("The chapter has no text.", o.str("failure")).joinToString(" "))
        }
        return PContent.Html(html)
    }

    override fun close() = js.close()
}

/** One Paperback 0.9 extension, as Paperback.swift. */
class PaperbackSource private constructor(private val js: PluginJs, private val sections: List<Triple<String, String, Int>>) : PluginSource {
    companion object {
        suspend fun load(id: String, sourceId: String, code: String, ctx: Context): PaperbackSource {
            val js = PluginJs(id, ctx)
            js.start(paperback = true)
            js.evaluateAsset("paperback.js")
            js.evaluate(code, "$sourceId/index.js")
            val s = JSONObject(js.invoke("__paperback.start", sourceId)).optJSONArray("sections")?.objects()?.map { Triple(it.optString("id"), it.optString("title"), it.optInt("type")) } ?: emptyList()
            return PaperbackSource(js, s)
        }
    }

    @Volatile private var covers: Map<String, String>? = null
    override val imageHeaders: Map<String, String> get() = covers?.filterKeys { !it.equals("cookie", true) } ?: emptyMap()

    private fun section(words: List<String>, type: Int? = null): Triple<String, String, Int>? {
        val lists = sections.filter { it.third != 4 }
        if (type != null) lists.firstOrNull { it.third == type }?.let { return it }
        return words.asSequence().mapNotNull { w -> lists.firstOrNull { (it.first + " " + it.second).lowercase().contains(w) } }.firstOrNull()
    }
    private val popularSection get() = section(listOf("popular", "trend", "hot", "top"))
    private val latestSection get() = section(listOf("latest", "update", "recent", "new"), 3)
    override val canShowLatest get() = latestSection != null

    private suspend fun page(fn: String, vararg args: Any?): PPage {
        val o = JSONObject(js.invoke(fn, *args))
        val items = o.optJSONArray("items")?.objects()?.map { PSeries(it.optString("id"), it.optString("title"), it.str("cover")) } ?: emptyList()
        if (covers == null) items.firstNotNullOfOrNull { it.cover }?.let { first ->
            covers = try { JSONObject(js.invoke("__paperback.imageHeaders", first)).let { h -> h.keys().asSequence().associateWith { h.optString(it) } } } catch (e: Exception) { null }
        }
        return PPage(items, o.optBoolean("hasMore"))
    }

    override suspend fun popular(page: Int) = popularSection?.let { page("__paperback.section", it.first, page) } ?: page("__paperback.search", "", page)
    override suspend fun latest(page: Int) = latestSection?.let { page("__paperback.section", it.first, page) } ?: popular(page)
    override suspend fun search(query: String, page: Int) = page("__paperback.search", query, page)

    private fun plain(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()

    override suspend fun details(series: PSeries): PDetails {
        val d = JSONObject(js.invoke("__paperback.details", series.id))
        val raw = d.optJSONArray("chapters")?.objects() ?: emptyList()
        // Oldest first: the numbers decide the direction, then the index, else the newest comes first (as most sources give it).
        val nums = raw.mapNotNull { it.num("number") }
        val rising = nums.zipWithNext().count { (a, b) -> a < b }; val falling = nums.zipWithNext().count { (a, b) -> a > b }
        val idx = raw.mapNotNull { it.num("index") }
        val ordered = when {
            rising + falling > 0 -> if (rising >= falling) raw else raw.reversed()
            idx.size == raw.size && idx.toSet().size > 1 -> raw.sortedBy { it.num("index") ?: 0.0 }
            else -> raw.reversed()
        }
        val chapters = ordered.map { c ->
            val parts = mutableListOf<String>()
            c.num("volume")?.takeIf { it > 0 }?.let { parts.add("Vol. ${plain(it)}") }
            c.num("number")?.takeIf { it >= 0 }?.let { parts.add("Ch. ${plain(it)}") }
            val head = parts.joinToString(" ")
            val title = c.str("title")
            val repeats = c.num("number")?.let { n -> title?.matches(Regex("(?i)^(chapter|ch\\.?|episode|ep\\.?)\\s*0*${Regex.escape(plain(n))}$")) } ?: false
            val name = if (title == null || title == head || repeats) head.ifEmpty { "Chapter" } else if (head.isEmpty()) title else "$head: $title"
            PChapter(c.optString("id"), name, c.num("number"), c.str("date"), c.str("group"))
        }
        val tags = d.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        return PDetails(PSeries(series.id, d.optString("title", series.title), d.str("cover") ?: series.cover), d.str("author"),
            d.str("summary")?.replace(Regex("<[^>]+>"), " ")?.replace(Regex("\\s+"), " ")?.trim(), d.str("status"), tags, chapters, d.optBoolean("novel"))
    }

    override suspend fun content(chapter: PChapter, series: PSeries): PContent {
        if (js.invoke("__paperback.hasChapter", series.id, chapter.id) == "false") details(series)
        val c = JSONObject(js.invoke("__paperback.pages", series.id, chapter.id))
        c.str("html")?.let { return PContent.Html(it) }
        val pages = c.optJSONArray("pages")?.objects() ?: emptyList()
        if (pages.isEmpty()) throw java.io.IOException("The chapter has no pages.")
        val headers = pages.first().optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.optString(it) } } ?: emptyMap()
        return PContent.Pages(pages.map { it.optString("url") }, headers)
    }

    override fun close() = js.close()
}
