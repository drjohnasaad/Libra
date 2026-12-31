package com.johnsaad.libra

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.Request
import java.io.File
import java.net.URLDecoder
import java.util.UUID

data class ReadRequest(val bookId: String, val find: String? = null, val chapter: Int? = null, val nonce: Long = System.nanoTime())

/** The user's books: downloads, imports, reading state, OPDS catalogs and web-library bookmarks. */
object LibraryStore {
    val books = mutableStateListOf<LibraryBook>()
    val downloads = mutableStateMapOf<String, Float>()
    val opdsCatalogs = mutableStateListOf<String>()
    val userSites = mutableStateListOf<WebLibrary>()
    var lastError by mutableStateOf<String?>(null)
    var reading by mutableStateOf<ReadRequest?>(null)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    lateinit var root: File
    val booksDir get() = File(root, "Books")
    val preparedRoot get() = File(root, "Prepared")
    val indexRoot get() = File(root, "Index")
    private val stateFile get() = File(root, "library.json")
    private lateinit var prefs: android.content.SharedPreferences

    @Serializable private data class Saved(val books: List<LibraryBook>, val opds: List<String>, val sites: List<WebLibrary>)

    fun init(ctx: Context) {
        if (::root.isInitialized) return
        root = File(ctx.filesDir, "Libra")
        listOf(booksDir, preparedRoot, indexRoot).forEach { it.mkdirs() }
        prefs = ctx.getSharedPreferences("libra", Context.MODE_PRIVATE)
        ContentFilter.showIslamic = prefs.getBoolean("showIslamicContent", false)
        try {
            val s = Formats.json.decodeFromString<Saved>(stateFile.readText())
            books.addAll(s.books); opdsCatalogs.addAll(s.opds); userSites.addAll(s.sites)
        } catch (_: Exception) {}
    }

    fun pref(k: String, def: Int) = prefs.getInt(k, def)
    fun setPref(k: String, v: Int) = prefs.edit().putInt(k, v).apply()
    fun prefStr(k: String, def: String) = prefs.getString(k, def) ?: def
    fun setPrefStr(k: String, v: String) = prefs.edit().putString(k, v).apply()
    fun setShowIslamic(v: Boolean) { ContentFilter.showIslamic = v; prefs.edit().putBoolean("showIslamicContent", v).apply() }

    fun save() {
        val s = Saved(books.toList(), opdsCatalogs.toList(), userSites.toList())
        scope.launch(Dispatchers.IO) { try { stateFile.writeText(Formats.json.encodeToString(s)) } catch (_: Exception) {} }
    }

    fun book(id: String) = books.firstOrNull { it.id == id }
    fun file(b: LibraryBook) = File(booksDir, b.fileName)
    fun preparedDir(b: LibraryBook) = File(preparedRoot, b.id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(120) + "_" + Integer.toHexString(b.id.hashCode()))
    fun has(c: CatalogBook) = books.firstOrNull { it.id == c.id }
    val continueReading get() = books.filter { it.lastOpened != null && it.progress < 0.995 }.sortedByDescending { it.lastOpened }

    fun update(id: String, change: (LibraryBook) -> LibraryBook) {
        val i = books.indexOfFirst { it.id == id }
        if (i < 0) return
        books[i] = change(books[i]); save()
    }

    fun remove(b: LibraryBook) {
        file(b).delete(); preparedDir(b).deleteRecursively(); DeepMine.removeIndex(b.id)
        books.removeAll { it.id == b.id }; save()
    }

    fun open(b: LibraryBook, find: String? = null, chapter: Int? = null) {
        if (!isDownloaded(b)) { reacquire(b, find, chapter); return }
        reading = ReadRequest(b.id, find, chapter)
    }

    // 1.3 long-press actions: favourites, delete download (keeps the shelf entry), sizes
    fun isDownloaded(b: LibraryBook) = file(b).exists()
    val favorites get() = books.filter { it.favorite }
    val recentlyOpened get() = books.filter { it.lastOpened != null }.sortedByDescending { it.lastOpened }
    fun toggleFavorite(b: LibraryBook) = update(b.id) { it.copy(favorite = !it.favorite) }
    private fun sizeOf(f: File): Long = if (!f.exists()) 0 else if (f.isFile) f.length() else (f.listFiles()?.sumOf { sizeOf(it) } ?: 0)
    /** Bytes freed by "Delete download": the book file, its prepared pages and its search index (the cover is kept). */
    fun downloadSize(b: LibraryBook): Long = sizeOf(file(b)) + sizeOf(preparedDir(b)) - sizeOf(File(preparedDir(b), "cover.jpg"))
    fun sizeText(n: Long): String = android.text.format.Formatter.formatShortFileSize(LibraApp.ctx, n)
    fun deleteDownload(b: LibraryBook) {
        file(b).delete()
        preparedDir(b).listFiles()?.forEach { if (it.name != "cover.jpg") it.deleteRecursively() }
        DeepMine.removeIndex(b.id)
        val i = books.indexOfFirst { it.id == b.id }
        if (i >= 0) books[i] = books[i].copy()   // refresh views
        save()
    }
    /** Opening a book whose download was deleted: fetch it again from where it came from, or search for it. */
    private fun reacquire(b: LibraryBook, find: String?, chapter: Int?) {
        scope.launch {
            if (b.origin.startsWith("http")) {
                val got = try { fetch(b.origin, b.id) } catch (e: Exception) { null }
                downloads.remove(b.id)
                val fmt = got?.let { sniff(it.first, b.format, it.second) }
                if (got != null && fmt != null) {
                    withContext(Dispatchers.IO) { got.first.copyTo(file(b), overwrite = true); got.first.delete() }
                    update(b.id) { it.copy(format = fmt) }
                    reading = ReadRequest(b.id, find, chapter)
                    return@launch
                }
                got?.first?.delete()
            }
            lastError = "“${b.title}” was removed from this phone. Libra is searching for it again: tap its download icon to get it back (your place and notes are kept)."
            Nav.search(b.title)
        }
    }

    // Downloads from catalogs
    suspend fun download(c: CatalogBook, preferred: BookFile? = null, openWhenDone: Boolean = true) {
        has(c)?.let { if (isDownloaded(it)) { if (openWhenDone) open(it); return } }
        downloads[c.id] = 0f
        try {
            c.wikisourceTitle?.let { t ->
                try {
                    val host = when { c.source == BookSource.WIKISOURCE_AR -> "ar"; c.source == BookSource.WIKISOURCE_OTHER && c.language.isNotEmpty() -> c.language; else -> "en" }
                    val tmp = Wikisource.build(t, host) { p -> scope.launch { downloads[c.id] = p } }
                    add(c, tmp, "wikisource", openWhenDone)
                } catch (e: Exception) { lastError = "Couldn't download from Wikisource: ${e.message}" }
                return
            }
            val candidates = mutableListOf<BookFile>()
            preferred?.let { candidates.add(it) }
            candidates.addAll(c.files.filter { it != preferred })
            c.iaIdentifier?.let { Catalogs.resolveIA(it) }?.let { candidates.add(if (preferred == null) 0 else 1, it) }
            for (f in candidates) {
                val got = try { fetch(f.url, c.id) } catch (e: Exception) { null } ?: continue
                val fmt = sniff(got.first, f.format, got.second)
                if (fmt != null) { add(c, got.first, fmt, openWhenDone); return }
                got.first.delete()
            }
            lastError = "“${c.title}” has no open, downloadable file right now (it may be lending-only or the source is busy)."
        } finally { downloads.remove(c.id) }
    }

    private fun add(c: CatalogBook, tmp: File, format: String, openWhenDone: Boolean) {
        val ext = if (format == "wikisource") "html" else format
        val name = TextTools.safeFileName(c.title) + "-" + (c.id.hashCode().toLong() and 0xFFFFF) + "." + ext
        val dest = File(booksDir, name)
        dest.delete(); tmp.copyTo(dest, overwrite = true); tmp.delete()
        // 1.3: a book whose download was deleted keeps its entry (progress, notes, favourite); only the file comes back.
        val i = books.indexOfFirst { it.id == c.id }
        if (i >= 0) {
            val old = books[i]
            if (old.fileName != name) file(old).delete()
            books[i] = old.copy(fileName = name, format = format); save(); afterAdd(books[i])
            if (openWhenDone) open(books[i])
            return
        }
        val b = LibraryBook(c.id, c.title, c.author, c.source, format, name, c.coverUrl, c.language, c.license, c.pageUrl ?: c.files.firstOrNull()?.url ?: "")
        books.add(0, b); save(); afterAdd(b)
        if (openWhenDone) open(b)
    }

    /** Prepare + index in the background (deep mine), read embedded metadata and cover, then fetch details (on-device AI only where sources are missing). */
    fun afterAdd(b: LibraryBook) {
        scope.launch {
            val dir = preparedDir(b)
            val coverOut = File(dir, "cover.jpg")
            val (doc, meta) = withContext(Dispatchers.IO) {
                val d = Formats.prepare(file(b), b.format, dir, b.origin)
                DeepMine.buildIndex(b.id, d, dir, file(b))
                var m = BookInfoService.LocalMeta()
                if (b.format == "pdf") m = BookInfoService.pdfMeta(file(b), coverOut)
                else d.cover?.let { c ->
                    try {
                        val bmp = android.graphics.BitmapFactory.decodeFile(File(dir, c).absolutePath)
                        if (bmp != null) { coverOut.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }; m = m.copy(cover = coverOut) }
                    } catch (_: Exception) {}
                }
                d to m.copy(isbn = m.isbn ?: d.isbn)
            }
            update(b.id) { x ->
                var y = x
                if (b.source == BookSource.IMPORTED || b.source == BookSource.WEB) y = y.copy(
                    title = doc.title.ifEmpty { meta.title.takeIf { it.length > 2 } ?: y.title },
                    author = doc.author.ifEmpty { meta.author.ifEmpty { y.author } },
                    language = doc.language.ifEmpty { if (doc.rtl && doc.kind != "comic") "ar" else y.language })
                if (y.coverUrl == null && meta.cover != null) y = y.copy(coverUrl = "file:" + coverOut.absolutePath)
                // 1.4: a manga whose ComicInfo.xml says right to left opens from the right.
                if (doc.kind == "comic" && doc.rtl && y.comicMode.isEmpty()) y = y.copy(comicMode = "rightToLeft")
                y
            }
            val cur = book(b.id) ?: return@launch
            val units = withContext(Dispatchers.IO) { DeepMine.units(b.id) }
            val local = (units.take(40).joinToString(" · ") { it.title } + "\n\n" + units.joinToString("\n") { it.text }).take(9000)
            val words = units.sumOf { u -> u.text.split(' ', '\n').count { it.isNotBlank() } }
            BookInfoStore.load(b.id, cur.title, cur.author, meta.isbn, cur.language, if (b.id.startsWith("pg-")) b.id.removePrefix("pg-") else null,
                local = local, localWords = if (words > 0) words else null)
            BookInfoStore.info(b.id)?.let { i -> update(b.id) { x -> x.copy(coverUrl = x.coverUrl ?: i.cover, author = x.author.ifEmpty { i.author }) } }
        }
    }

    /** Streams a download with progress; cookies come from the in-app browser for user-initiated site downloads. */
    suspend fun fetch(url: String, key: String, cookies: String? = null, headers: Map<String, String> = emptyMap()): Pair<File, String>? = withContext(Dispatchers.IO) {
        // 1.4: the pirate-site blocklist holds for every download, wherever it starts.
        if (SourceRegistry.blocked(url)) { scope.launch { lastError = Catalog.BLOCKED }; return@withContext null }
        val rb = Request.Builder().url(url).header("User-Agent", Net.UA)
        headers.forEach { (k, v) -> rb.header(k, v) }
        if (!cookies.isNullOrEmpty()) rb.header("Cookie", cookies)
        Net.client.newCall(rb.build()).execute().use { r ->
            if (!r.isSuccessful) return@withContext null
            val body = r.body ?: return@withContext null
            val total = body.contentLength()
            val name = r.request.url.pathSegments.lastOrNull()?.let { URLDecoder.decode(it, "UTF-8") } ?: "book"
            val tmp = File(root, "tmp-" + UUID.randomUUID() + "-" + TextTools.safeFileName(name).take(40))
            body.byteStream().use { inp ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var done = 0L; var last = 0L
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0 && done - last > 128 * 1024) { last = done; val p = done.toFloat() / total; scope.launch { downloads[key] = p } }
                    }
                }
            }
            tmp to (r.header("Content-Type") ?: "")
        }
    }

    /** Real format from the first bytes; null when the download is an HTML landing page. */
    fun sniff(f: File, claimed: String, mime: String): String? {
        val b = ByteArray(4096)
        val n = f.inputStream().use { it.read(b) }
        if (n < 5) return null
        val head = String(b, 0, minOf(n, 1024), Charsets.ISO_8859_1).lowercase()
        val name = f.name.lowercase()
        fun at(i: Int) = b[i].toInt() and 0xFF
        if (at(0) == 0x25 && at(1) == 0x50 && at(2) == 0x44 && at(3) == 0x46) return "pdf"
        if (at(0) == 0x50 && at(1) == 0x4B) return when {
            head.contains("application/epub+zip") || claimed == "epub" || name.endsWith(".epub") -> "epub"
            claimed == "docx" || name.endsWith(".docx") || head.contains("word/") -> "docx"
            claimed == "fb2" || name.endsWith(".fb2.zip") -> "fb2"
            else -> "cbz"
        }
        if (n > 68 && String(b, 60, 8, Charsets.ISO_8859_1) == "BOOKMOBI") return if (claimed == "azw3") "azw3" else "mobi"
        if (head.startsWith("at&tform") || name.endsWith(".djvu")) return "djvu"
        if (at(0) == 0x52 && at(1) == 0x61 && at(2) == 0x72) return "cbr"
        if (at(0) == 0x37 && at(1) == 0x7A && at(2) == 0xBC && at(3) == 0xAF) return "cb7"
        if (n > 262 && String(b, 257, 5, Charsets.ISO_8859_1) == "ustar") return "cbt"
        if (head.contains("<fictionbook")) return "fb2"
        if (at(0) == 0xD0 && at(1) == 0xCF) return "doc"
        val isHtml = head.contains("<html") || head.contains("<!doctype html")
        if (claimed == "html" && isHtml) return "html"
        if (claimed == "txt" && !isHtml) return "txt"
        if (mime.startsWith("text/plain") && !isHtml) return "txt"
        return null
    }

    // Imports and direct links
    suspend fun importUri(ctx: Context, uri: Uri) {
        val name = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (c.moveToFirst() && i >= 0) c.getString(i) else null
        } ?: uri.lastPathSegment ?: "book"
        val tmp = File(root, "tmp-" + UUID.randomUUID() + "-" + TextTools.safeFileName(name))
        withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { inp -> tmp.outputStream().use { inp.copyTo(it) } } }
        if (!tmp.exists()) { lastError = "Couldn't read that file."; return }
        val ext = Formats.formatForExtension(name.substringAfterLast('.', ""))
        val fmt = sniff(tmp, ext, "") ?: ext.takeIf { it == "txt" || it == "html" }
        if (fmt == null || fmt == "doc") { tmp.delete(); lastError = "Libra can't open this file type."; return }
        addFile(tmp, fmt, name.substringBeforeLast('.'), BookSource.IMPORTED, "")
    }

    suspend fun addByLink(url: String, title: String? = null, cookies: String? = null, open: Boolean = true, headers: Map<String, String> = emptyMap()) {
        books.firstOrNull { it.origin == url }?.let { if (open) open(it); return }
        downloads[url] = 0f
        try {
            val got = fetch(url, url, cookies, headers) ?: run { if (lastError == null) lastError = "Download failed."; return }
            val claimed = Formats.formatForMime(got.second) ?: Formats.formatForExtension(url.substringBefore('?').substringAfterLast('.', ""))
            val fmt = sniff(got.first, claimed, got.second)
            if (fmt == null) { got.first.delete(); lastError = "That link is a web page, not a book file. Open it in the browser and tap the site's own download link."; return }
            if (fmt == "doc") { got.first.delete(); lastError = "Old Word .doc files aren't supported; .docx is."; return }
            val name = title ?: URLDecoder.decode(url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.'), "UTF-8").ifEmpty { "Book" }
            addFile(got.first, fmt, name, BookSource.WEB, url, open)
        } catch (e: Exception) { lastError = "Download failed: ${e.message}" } finally { downloads.remove(url) }
    }

    /** 1.5: chapters of a novel from a plugin, saved as one HTML book and opened in Libra's reader. */
    fun addPluginChapters(html: String, title: String, author: String, origin: String) {
        books.firstOrNull { it.origin == origin }?.let { open(it); return }
        val id = "plugin-" + UUID.randomUUID()
        val name = TextTools.safeFileName(title) + "-" + id.takeLast(6) + ".html"
        File(booksDir, name).writeText(html)
        val b = LibraryBook(id, title, author, BookSource.WEB, "html", name, language = if (TextTools.looksArabic(title)) "ar" else "", origin = origin)
        books.add(0, b); save()
        open(b)
    }

    private fun addFile(tmp: File, format: String, title: String, source: BookSource, origin: String, openAfter: Boolean = true) {
        val id = "local-" + UUID.randomUUID()
        val name = TextTools.safeFileName(title) + "-" + id.takeLast(6) + "." + format
        val dest = File(booksDir, name)
        tmp.copyTo(dest, overwrite = true); tmp.delete()
        val b = LibraryBook(id, title, "", source, format, name, language = if (TextTools.looksArabic(title)) "ar" else "", origin = origin)
        books.add(0, b); save(); afterAdd(b)
        if (openAfter) open(b)
    }

    fun addCatalog(u: String) {
        if (SourceRegistry.blocked(u)) { lastError = Catalog.BLOCKED; return }
        if (u !in opdsCatalogs) { opdsCatalogs.add(u); save() }
    }
    fun removeCatalog(u: String) { opdsCatalogs.remove(u); save() }
    fun addSite(s: WebLibrary) { if (userSites.none { it.url == s.url }) { userSites.add(s); save() } }
    fun removeSite(s: WebLibrary) { userSites.removeAll { it.url == s.url }; save() }
    val allSites get() = WebLibraries.builtIn + userSites
}

/** Wikisource through the MediaWiki parse API; an index page (like the Arabic Bible) is assembled from its linked books. */
object Wikisource {
    suspend fun parse(title: String, host: String): String? {
        val o = Net.json(Net.url("https://$host.wikisource.org/w/api.php", mapOf("action" to "parse", "page" to title, "prop" to "text", "format" to "json",
            "formatversion" to "2", "redirects" to "1", "disableeditsection" to "1"))) ?: return null
        return o.optJSONObject("parse")?.optString("text")?.replace(Regex("(?is)<div id=\"toc\".*?</ul>\\s*</div>"), "")
    }

    suspend fun build(title: String, arabic: Boolean, progress: (Float) -> Unit): File = build(title, if (arabic) "ar" else "en", progress)

    suspend fun build(title: String, host: String, progress: (Float) -> Unit): File {
        val arabic = host == "ar"
        val main = parse(title, host) ?: throw Exception("page not found")
        val links = mutableListOf<String>()
        for (m in Regex("href=\"/wiki/([^\"#?]+)\"").findAll(main)) {
            val t = URLDecoder.decode(m.groupValues[1], "UTF-8").replace("_", " ")
            if (t.contains(":") || t == title || t in links) continue
            links.add(t)
        }
        var body = "<h1>${TextTools.escape(title)}</h1>$main"
        if (TextTools.plain(main).length < 6000 && links.size >= 3) {
            val list = links.take(120)
            val sem = Semaphore(4); var done = 0
            val parts = coroutineScope {
                list.map { t -> async { sem.withPermit { (parse(t, host) ?: "").also { done++; progress(done.toFloat() / list.size) } } } }.awaitAll()
            }
            body = "<h1>${TextTools.escape(title)}</h1><div>$main</div>" + list.zip(parts).filter { it.second.isNotEmpty() }
                .joinToString("\n") { "<h1>${TextTools.escape(it.first)}</h1>\n${it.second}" }
        }
        val f = File(LibraryStore.root, "tmp-" + UUID.randomUUID() + ".html")
        withContext(Dispatchers.IO) { f.writeText(Formats.page(body, title, arabic)) }
        return f
    }
}
