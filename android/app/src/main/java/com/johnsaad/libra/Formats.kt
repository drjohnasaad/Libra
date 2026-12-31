package com.johnsaad.libra

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipFile

@Serializable
data class BookDocument(
    val kind: String,                       // flow, pdf, comic, unsupported
    val chapters: List<Chapter> = emptyList(),
    val toc: List<TocItem> = emptyList(),
    val images: List<String> = emptyList(),
    val message: String = "",
    val rtl: Boolean = false,
    val title: String = "",
    val author: String = "",
    val language: String = "",
    /** 1.1: embedded cover image (relative to the prepared folder) and ISBN from the EPUB package. */
    val cover: String? = null,
    val isbn: String? = null,
) {
    @Serializable data class Chapter(val title: String, val path: String)
    @Serializable data class TocItem(val title: String, val chapter: Int, val level: Int = 0)
}

class DrmException : Exception("DRM")
class CompressionException : Exception("HUFF/CDIC")

/** Turns any supported file into chapters (reflowable), a PDF, or comic pages. Stored as manifest.json next to generated files. */
object Formats {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun formatForExtension(e: String): String = when (e.lowercase()) { "htm", "xhtml", "html" -> "html"; "azw", "prc" -> "mobi"; else -> e.lowercase() }

    fun formatForMime(m: String): String? {
        val t = m.lowercase()
        return when {
            t.contains("epub") -> "epub"; t.contains("pdf") -> "pdf"; t.contains("mobipocket") || t.contains("x-mobi") -> "mobi"
            t.contains("fb2") || t.contains("fictionbook") -> "fb2"; t.contains("comicbook+zip") || t.contains("cbz") -> "cbz"
            t.contains("wordprocessingml") -> "docx"; t.startsWith("text/plain") -> "txt"; t.contains("html") -> "html"; t.contains("djvu") -> "djvu"
            else -> null
        }
    }

    fun prepare(file: File, format: String, dir: File, origin: String? = null): BookDocument {
        val manifest = File(dir, "manifest.json")
        if (manifest.exists()) try {
            val d = json.decodeFromString<BookDocument>(manifest.readText()); if (d.kind != "unsupported") return d
        } catch (_: Exception) {}
        dir.deleteRecursively(); dir.mkdirs()
        var doc = try {
            when (format) {
                "epub" -> epub(file, dir)
                "pdf" -> BookDocument("pdf")
                "txt" -> text(file, dir)
                "html", "wikisource" -> htmlBook(file, dir, origin)
                "fb2" -> fb2(file, dir)
                "mobi", "azw3" -> mobi(file, dir)
                "docx" -> docx(file, dir)
                "cbz", "cbr", "cb7", "cbt", "zip", "folder" -> comic(file, dir)
                "djvu" -> BookDocument("unsupported", message = "DjVu isn't supported in Libra 1.0. For Internet Archive books, download the PDF or plain-text version instead.")
                else -> BookDocument("unsupported", message = "This file type isn't supported.")
            }
        } catch (e: DrmException) { BookDocument("unsupported", message = "This book is DRM-protected. Libra opens DRM-free books only.") }
        catch (e: CompressionException) { BookDocument("unsupported", message = "This MOBI uses HUFF/CDIC compression, which Libra 1.0 can't read. Try the EPUB edition.") }
        catch (e: Exception) { BookDocument("unsupported", message = "Libra couldn't read this file (${e.message}).") }
        if (doc.kind == "flow" && doc.chapters.isEmpty()) doc = BookDocument("unsupported", message = "No readable text was found in this file.")
        if (doc.toc.isEmpty()) doc = doc.copy(toc = doc.chapters.mapIndexed { i, c -> BookDocument.TocItem(c.title, i) })
        manifest.writeText(json.encodeToString(doc))
        return doc
    }

    // helpers
    fun attr(tag: String, name: String): String? =
        Regex("\\b${Regex.escape(name)}\\s*=\\s*(\"([^\"]*)\"|'([^']*)')").find(tag)?.let { it.groupValues[2].ifEmpty { it.groupValues[3] } }
    fun tags(xml: String, name: String): List<String> = Regex("<(?:[a-zA-Z0-9]+:)?$name\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(xml).map { it.value }.toList()
    fun matches(s: String, pattern: String, group: Int = 0): List<String> =
        Regex(pattern, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(s).map { it.groupValues.getOrElse(group) { "" } }.toList()

    fun decode(b: ByteArray): String {
        val utf8 = Charsets.UTF_8.newDecoder()
        return try { utf8.decode(java.nio.ByteBuffer.wrap(b)).toString() } catch (e: Exception) {
            try { String(b, Charset.forName("windows-1256")) } catch (e2: Exception) { String(b, Charsets.ISO_8859_1) }
        }
    }

    fun page(body: String, title: String, rtl: Boolean, base: String? = null): String {
        val b = base?.let { "<base href=\"$it\">" } ?: ""
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">$b<title>${TextTools.escape(title)}</title></head><body dir=\"${if (rtl) "rtl" else "auto"}\">$body</body></html>"
    }

    fun bodyOf(html: String): String {
        Regex("(?is)<body[^>]*>(.*)</body>").find(html)?.let { return it.groupValues[1] }
        return html.replace(Regex("(?is)<head.*?</head>"), "")
    }

    fun split(body: String, maxSingle: Int = 60_000): List<Pair<String, String>> {
        for (level in listOf("h1", "h2", "h3")) {
            val starts = Regex("<$level\\b", RegexOption.IGNORE_CASE).findAll(body).map { it.range.first }.toList()
            if (starts.size < 2) continue
            if (level != "h1" && body.length < maxSingle) break
            val pre = body.substring(0, starts[0])
            return starts.mapIndexed { i, s ->
                val e = if (i + 1 < starts.size) starts[i + 1] else body.length
                var piece = body.substring(s, e)
                if (i == 0 && TextTools.plain(pre).length > 40) piece = pre + piece
                val t = TextTools.plain(matches(piece, "<$level\\b[^>]*>(.*?)</$level>", 1).firstOrNull() ?: "")
                (if (t.isEmpty()) "Chapter ${i + 1}" else t.take(80)) to piece
            }
        }
        return chunk(body)
    }

    fun chunk(body: String, size: Int = 40_000): List<Pair<String, String>> {
        if (body.length <= size * 3 / 2) return listOf("Text" to body)
        val out = mutableListOf<Pair<String, String>>()
        var start = 0; var n = 1
        while (start < body.length) {
            var end = minOf(body.length, start + size)
            if (end < body.length) { val p = body.indexOf("</p>", end, true); if (p >= 0) end = p + 4 }
            out.add("Part $n" to body.substring(start, end)); start = end; n++
        }
        return out
    }

    fun writeChapters(parts: List<Pair<String, String>>, dir: File, rtl: Boolean, base: String? = null): List<BookDocument.Chapter> =
        parts.mapIndexed { i, p ->
            val name = "c%04d.html".format(i)
            File(dir, name).writeText(page(p.second, p.first, rtl, base))
            BookDocument.Chapter(p.first, name)
        }

    private fun safeExtract(zip: ZipFile, root: File) {
        val rootPath = root.canonicalPath + File.separator
        for (e in zip.entries()) {
            if (e.isDirectory) continue
            val dest = File(root, e.name)
            if (!dest.canonicalPath.startsWith(rootPath)) continue
            dest.parentFile?.mkdirs()
            zip.getInputStream(e).use { inp -> dest.outputStream().use { inp.copyTo(it) } }
        }
    }

    private fun looksRtl(body: String) = TextTools.looksArabic(TextTools.plain(body.take(20000)).take(3000))

    // EPUB
    fun epub(file: File, dir: File): BookDocument {
        val root = File(dir, "epub")
        ZipFile(file).use { z ->
            z.getEntry("META-INF/encryption.xml")?.let { e ->
                val x = z.getInputStream(e).readBytes().toString(Charsets.UTF_8)
                if (x.contains("EncryptedData") && !x.contains("http://www.idpf.org/2008/embedding") && !x.contains("http://ns.adobe.com/pdf/enc#RC")) throw DrmException()
            }
            safeExtract(z, root)
        }
        val container = File(root, "META-INF/container.xml").takeIf { it.exists() }?.readText() ?: ""
        val opfPath = tags(container, "rootfile").firstNotNullOfOrNull { attr(it, "full-path") } ?: "content.opf"
        val opfFile = File(root, opfPath)
        val opf = decode(opfFile.readBytes())
        val opfDir = opfFile.parentFile!!
        data class Item(val href: String, val type: String, val props: String)
        val items = mutableMapOf<String, Item>()
        for (t in tags(opf, "item")) {
            val id = attr(t, "id") ?: continue; val href = attr(t, "href") ?: continue
            items[id] = Item(java.net.URLDecoder.decode(href.replace("+", "%2B"), "UTF-8"), attr(t, "media-type") ?: "", attr(t, "properties") ?: "")
        }
        val lang = TextTools.plain(matches(opf, "<dc:language[^>]*>(.*?)</dc:language>", 1).firstOrNull() ?: "")
        val spine = tags(opf, "itemref").mapNotNull { attr(it, "idref") }.mapNotNull { items[it] }.filter { it.type.contains("html") || it.type.contains("xml") }
        val dirPath = dir.canonicalPath + File.separator
        fun rel(f: File) = f.canonicalPath.removePrefix(dirPath)
        val chapters = spine.mapIndexed { i, it -> BookDocument.Chapter("Section ${i + 1}", rel(File(opfDir, it.href))) }.toMutableList()
        fun idx(href: String, base: File): Int? {
            val clean = java.net.URLDecoder.decode(href.substringBefore("#").replace("+", "%2B"), "UTF-8")
            val target = rel(File(base, clean))
            return chapters.indexOfFirst { it.path == target }.takeIf { it >= 0 }
        }
        val toc = mutableListOf<BookDocument.TocItem>()
        items.values.firstOrNull { it.props.contains("nav") }?.let { nav ->
            val f = File(opfDir, nav.href)
            if (f.exists()) {
                val html = decode(f.readBytes())
                val part = matches(html, "<nav[^>]*toc[^>]*>(.*?)</nav>", 1).firstOrNull() ?: html
                for (a in matches(part, "<a\\b[^>]*>.*?</a>")) {
                    val href = attr(a, "href") ?: continue
                    val i = idx(href, f.parentFile!!) ?: continue
                    toc.add(BookDocument.TocItem(TextTools.plain(a), i))
                }
            }
        }
        if (toc.isEmpty()) items.values.firstOrNull { it.type.contains("dtbncx") }?.let { ncx ->
            val f = File(opfDir, ncx.href)
            if (f.exists()) {
                val x = decode(f.readBytes())
                for (np in matches(x, "<navPoint\\b.*?<content[^>]*>")) {
                    val label = TextTools.plain(matches(np, "<text>(.*?)</text>", 1).lastOrNull() ?: "")
                    val src = tags(np, "content").lastOrNull()?.let { attr(it, "src") } ?: continue
                    val i = idx(src, f.parentFile!!) ?: continue
                    toc.add(BookDocument.TocItem(label, i))
                }
            }
        }
        for (t in toc) if (chapters[t.chapter].title.startsWith("Section ")) chapters[t.chapter] = chapters[t.chapter].copy(title = t.title)
        val coverId = tags(opf, "meta").firstOrNull { attr(it, "name") == "cover" }?.let { attr(it, "content") }
        val coverItem = items.values.firstOrNull { it.props.contains("cover-image") } ?: coverId?.let { items[it] }
        val cover = coverItem?.takeIf { it.type.startsWith("image") }?.let { rel(File(opfDir, it.href)) }
        val isbn = matches(opf, "<dc:identifier[^>]*>(.*?)</dc:identifier>", 1).map { TextTools.plain(it).uppercase().filter { c -> c.isDigit() || c == 'X' } }
            .firstOrNull { it.length == 13 || it.length == 10 }
        return BookDocument("flow", chapters, toc, cover = cover, isbn = isbn, rtl = lang.startsWith("ar") || opf.contains("page-progression-direction=\"rtl\""),
            title = TextTools.plain(matches(opf, "<dc:title[^>]*>(.*?)</dc:title>", 1).firstOrNull() ?: ""),
            author = TextTools.plain(matches(opf, "<dc:creator[^>]*>(.*?)</dc:creator>", 1).firstOrNull() ?: ""), language = lang)
    }

    // TXT
    fun text(file: File, dir: File): BookDocument {
        val s = decode(file.readBytes()).replace("\r\n", "\n")
        val rtl = TextTools.looksArabic(s.take(3000))
        val head = Regex("^\\s*(chapter|book|part|letter|الفصل|الباب|الإصحاح|اصحاح|الجزء)\\b.{0,70}$", RegexOption.IGNORE_CASE)
        val parts = mutableListOf<Pair<String, MutableList<String>>>()
        var cur = "Beginning" to mutableListOf<String>()
        val lines = s.split("\n")
        for (l in lines) {
            if (head.matches(l)) {
                if (cur.second.joinToString("").isNotBlank()) parts.add(cur)
                cur = l.trim() to mutableListOf()
            } else cur.second.add(l)
        }
        parts.add(cur)
        fun html(ls: List<String>) = ls.joinToString("\n").split("\n\n").joinToString("\n") { p ->
            val t = p.trim(); if (t.isEmpty()) "" else "<p>" + TextTools.escape(t).replace("\n", " ") + "</p>"
        }
        val out = if (parts.size >= 3) parts.map { it.first to "<h2>${TextTools.escape(it.first)}</h2>" + html(it.second) } else chunk(html(lines))
        return BookDocument("flow", writeChapters(out, dir, rtl), rtl = rtl)
    }

    // HTML / Wikisource
    fun htmlBook(file: File, dir: File, origin: String?): BookDocument {
        val html = decode(file.readBytes())
        val body = bodyOf(html).replace(Regex("(?is)<script.*?</script>"), "")
        val rtl = looksRtl(body)
        val base = origin?.takeIf { it.startsWith("http") }
        return BookDocument("flow", writeChapters(split(body), dir, rtl, base), rtl = rtl,
            title = TextTools.plain(matches(html, "<title>(.*?)</title>", 1).firstOrNull() ?: ""))
    }

    // FB2
    fun fb2(file: File, dir: File): BookDocument {
        var data = file.readBytes()
        if (data.size > 2 && data[0] == 0x50.toByte() && data[1] == 0x4B.toByte()) ZipFile(file).use { z ->
            z.entries().asSequence().firstOrNull { it.name.lowercase().endsWith(".fb2") }?.let { e -> data = z.getInputStream(e).readBytes() }
        }
        val head = String(data.copyOf(minOf(200, data.size)), Charsets.ISO_8859_1).lowercase()
        val xml = when {
            head.contains("windows-1251") -> String(data, Charset.forName("windows-1251"))
            head.contains("windows-1256") -> String(data, Charset.forName("windows-1256"))
            else -> decode(data)
        }
        val bins = mutableMapOf<String, String>()
        for (b in matches(xml, "<binary\\b[^>]*>.*?</binary>")) {
            val id = attr(b, "id") ?: continue
            val content = (matches(b, "<binary[^>]*>(.*?)</binary>", 1).firstOrNull() ?: "").replace(Regex("\\s"), "")
            bins[id] = "data:${attr(b, "content-type") ?: "image/jpeg"};base64,$content"
        }
        var body = matches(xml, "<body\\b[^>]*>(.*?)</body>", 1).joinToString("<hr/>")
        body = body.replace("<title>", "<h2>").replace("</title>", "</h2>").replace("<subtitle>", "<h3>").replace("</subtitle>", "</h3>")
            .replace("<emphasis>", "<em>").replace("</emphasis>", "</em>").replace("<empty-line/>", "<br/>")
            .replace(Regex("(?i)<(/?)(section|epigraph|cite|poem|stanza|annotation)\\b[^>]*>"), "<$1div>")
            .replace(Regex("(?i)<(/?)v>"), "<$1p>")
        for (img in tags(body, "image")) {
            val href = (attr(img, "l:href") ?: attr(img, "xlink:href") ?: attr(img, "href") ?: "").removePrefix("#")
            body = body.replace(img, bins[href]?.let { "<img src=\"$it\"/>" } ?: "")
        }
        val rtl = looksRtl(body)
        return BookDocument("flow", writeChapters(split(body, 30_000), dir, rtl), rtl = rtl,
            title = TextTools.plain(matches(xml, "<book-title>(.*?)</book-title>", 1).firstOrNull() ?: ""))
    }

    // MOBI / AZW3
    fun mobi(file: File, dir: File): BookDocument {
        var html = Mobi.html(file)
        html = html.replace(Regex("(?i)<mbp:pagebreak\\s*/?>"), "\u0001").replace(Regex("(?i)</?mbp:[^>]*>"), "").replace(Regex("(?i)<img[^>]*>"), "")
        val body = bodyOf(html)
        val rtl = looksRtl(body)
        val pieces = body.split("\u0001").filter { TextTools.plain(it).length > 20 }
        val parts = if (pieces.size >= 3) pieces.mapIndexed { i, p ->
            val h = TextTools.plain(matches(p, "<h[1-3][^>]*>(.*?)</h[1-3]>", 1).firstOrNull() ?: "")
            (if (h.isEmpty()) "Part ${i + 1}" else h.take(80)) to p
        } else split(body.replace("\u0001", ""))
        return BookDocument("flow", writeChapters(parts, dir, rtl), rtl = rtl)
    }

    // DOCX
    fun docx(file: File, dir: File): BookDocument {
        val xml = ZipFile(file).use { z -> z.getEntry("word/document.xml")?.let { decode(z.getInputStream(it).readBytes()) } } ?: throw Exception("not a .docx")
        val sb = StringBuilder()
        for (p in matches(xml, "<w:p\\b[^>]*>.*?</w:p>")) {
            val style = (tags(p, "pStyle").firstOrNull()?.let { attr(it, "w:val") } ?: "").lowercase()
            val t = StringBuilder()
            for (run in matches(p, "<w:t\\b[^>]*>(.*?)</w:t>|<w:tab/>|<w:br/>")) {
                when {
                    run.startsWith("<w:tab") -> t.append(' ')
                    run.startsWith("<w:br") -> t.append('\n')
                    else -> t.append(TextTools.decodeEntities(matches(run, "<w:t\\b[^>]*>(.*?)</w:t>", 1).firstOrNull() ?: ""))
                }
            }
            val txt = TextTools.escape(t.toString().trim()).replace("\n", "<br/>")
            if (txt.isEmpty()) continue
            when {
                style == "title" || style.startsWith("heading1") -> sb.append("<h1>$txt</h1>\n")
                style.startsWith("heading") -> sb.append("<h2>$txt</h2>\n")
                else -> sb.append("<p>$txt</p>\n")
            }
        }
        val body = sb.toString()
        val rtl = looksRtl(body)
        return BookDocument("flow", writeChapters(split(body, 30_000), dir, rtl), rtl = rtl)
    }

    /**
     * 1.4: CBZ and CBT comics with ComicInfo.xml, in the natural order of their paths (from Asabunko's ComicImporter).
     * CBR (RAR) and CB7 (7z) need decoders whose licenses or size Libra does not take on Android; they get a clear message.
     */
    private val pageExts = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "heic", "heif", "bmp")
    private fun isHidden(path: String) = path.split('/').any { it.startsWith(".") || it == "__MACOSX" } || path.contains("..")
    private fun isPage(path: String) = !isHidden(path) && path.substringAfterLast('.').lowercase() in pageExts

    fun comic(file: File, dir: File): BookDocument {
        val pages = File(dir, "pages").apply { deleteRecursively(); mkdirs() }
        if (file.isDirectory) return comicPages(dir, file.walkTopDown().filter { it.isFile }.map { f -> f.relativeTo(file).path to { f.readBytes() } }.toList(),
            File(file, "ComicInfo.xml").takeIf { it.exists() }?.readBytes())
        val head = file.inputStream().use { val b = ByteArray(265); val n = it.read(b); b.copyOf(maxOf(n, 0)) }
        fun at(i: Int) = if (i < head.size) head[i].toInt() and 0xFF else -1
        return when {
            at(0) == 0x50 && at(1) == 0x4B -> {
                val entries = mutableListOf<Pair<String, () -> ByteArray>>()
                var info: ByteArray? = null
                ZipFile(file).use { z ->
                    z.entries().asSequence().filter { !it.isDirectory }.forEach { e ->
                        if (e.name.substringAfterLast('/').equals("ComicInfo.xml", true) && !isHidden(e.name)) info = info ?: z.getInputStream(e).use { it.readBytes() }
                        else if (isPage(e.name)) { val bytes = z.getInputStream(e).use { it.readBytes() }; entries.add(e.name to { bytes }) }
                    }
                }
                comicPages(dir, entries, info)
            }
            head.size >= 262 && String(head, 257, 5, Charsets.ISO_8859_1) == "ustar" -> {
                val entries = mutableListOf<Pair<String, () -> ByteArray>>()
                var info: ByteArray? = null
                Tar.forEach(file) { name, bytes ->
                    if (name.substringAfterLast('/').equals("ComicInfo.xml", true)) info = info ?: bytes
                    else if (isPage(name)) entries.add(name to { bytes })
                }
                comicPages(dir, entries, info)
            }
            at(0) == 0x52 && at(1) == 0x61 && at(2) == 0x72 -> BookDocument("unsupported", message = "This CBR is RAR-compressed. Libra for Android opens CBZ and CBT comics (Libra for iPhone opens CBR too). Convert it to CBZ and import it again.")
            at(0) == 0x37 && at(1) == 0x7A -> BookDocument("unsupported", message = "This CB7 is 7-Zip-compressed. Libra for Android opens CBZ and CBT comics. Convert it to CBZ and import it again.")
            else -> BookDocument("unsupported", message = "This comic archive could not be read.")
        }
    }

    private fun comicPages(dir: File, entries: List<Pair<String, () -> ByteArray>>, info: ByteArray?): BookDocument {
        val pages = File(dir, "pages").apply { mkdirs() }
        val out = mutableListOf<String>()
        entries.filter { isPage(it.first) }.sortedWith { a, b -> naturalPathCompare(a.first, b.first) }.forEachIndexed { i, (path, read) ->
            val name = "%04d.".format(i + 1) + path.substringAfterLast('.').lowercase()
            File(pages, name).writeBytes(read())
            out.add("pages/$name")
        }
        if (out.isEmpty()) return BookDocument("unsupported", message = "No pages were found in this comic archive.")
        val ci = info?.let { ComicInfo.parse(it) }
        return BookDocument("comic", images = out, cover = out.first(), rtl = ci?.rtl == true, title = ci?.displayTitle ?: "",
            author = ci?.writer ?: "", language = ci?.language ?: "")
    }

    /** "page 2" before "page 10", one folder at a time; the extension does not change the order (Asabunko NaturalOrder). */
    fun naturalPathCompare(a: String, b: String): Int {
        val l = a.substringBeforeLast('.').split('/').filter { it.isNotEmpty() }
        val r = b.substringBeforeLast('.').split('/').filter { it.isNotEmpty() }
        for (i in 0 until minOf(l.size, r.size)) { val c = naturalCompare(l[i], r[i]); if (c != 0) return c }
        if (l.size != r.size) return l.size - r.size
        return a.compareTo(b)
    }

    fun naturalCompare(a: String, b: String): Int {
        val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) (x.toBigInteger().compareTo(y.toBigInteger())) else x.compareTo(y)
            if (c != 0) return c
        }
        return ra.size - rb.size
    }
}

/** DRM-free MOBI / AZW3 text (PalmDOC). */
object Mobi {
    fun html(file: File): String {
        val d = file.readBytes()
        if (d.size < 100) throw Exception("not a MOBI")
        fun u16(o: Int) = if (o + 1 < d.size) ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF) else 0
        fun u32(o: Int) = (u16(o) shl 16) or u16(o + 2)
        val type = String(d, 60, 8, Charsets.ISO_8859_1)
        if (type != "BOOKMOBI" && type != "TEXtREAd") throw Exception("not a MOBI")
        val n = u16(76)
        val offsets = (0 until n).map { u32(78 + it * 8) }
        val r0 = offsets.first()
        val compression = u16(r0); val textRecords = u16(r0 + 8); val encryption = u16(r0 + 12)
        if (encryption != 0) throw DrmException()
        if (compression != 1 && compression != 2) throw CompressionException()
        var utf8 = true; var extra = 0
        if (String(d, r0 + 16, 4, Charsets.ISO_8859_1) == "MOBI") {
            val hl = u32(r0 + 20)
            utf8 = u32(r0 + 28) == 65001
            if (hl >= 0xE4) extra = u16(r0 + 16 + 0xF2)
        }
        val out = java.io.ByteArrayOutputStream()
        for (i in 1..maxOf(1, textRecords)) {
            if (i >= offsets.size) break
            val end = if (i + 1 < offsets.size) offsets[i + 1] else d.size
            if (offsets[i] >= end || end > d.size) continue
            val rec = trim(d.copyOfRange(offsets[i], end), extra)
            out.write(if (compression == 2) palmDoc(rec) else rec)
        }
        return String(out.toByteArray(), if (utf8) Charsets.UTF_8 else Charset.forName("windows-1252"))
    }

    private fun trailingSize(r: ByteArray): Int {
        var num = 0
        for (b in r.takeLast(4)) { val v = b.toInt() and 0xFF; if (v and 0x80 != 0) num = 0; num = (num shl 7) or (v and 0x7F) }
        return num
    }

    fun trim(rec: ByteArray, flags: Int): ByteArray {
        var r = rec
        var f = flags shr 1
        while (f != 0) {
            if (f and 1 != 0) { val s = trailingSize(r); if (s in 1..r.size) r = r.copyOf(r.size - s) }
            f = f shr 1
        }
        if (flags and 1 != 0 && r.isNotEmpty()) { val s = (r.last().toInt() and 3) + 1; if (s <= r.size) r = r.copyOf(r.size - s) }
        return r
    }

    fun palmDoc(src: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(src.size * 2)
        val buf = ArrayList<Byte>()
        var i = 0
        fun put(b: Int) { buf.add(b.toByte()) }
        while (i < src.size) {
            val c = src[i].toInt() and 0xFF; i++
            when {
                c == 0 || c in 9..0x7F -> put(c)
                c in 1..8 -> { val e = minOf(src.size, i + c); for (k in i until e) put(src[k].toInt() and 0xFF); i = e }
                c >= 0xC0 -> { put(0x20); put(c xor 0x80) }
                else -> {
                    if (i >= src.size) break
                    val v = (c shl 8) or (src[i].toInt() and 0xFF); i++
                    val dist = (v shr 3) and 0x7FF; val len = (v and 7) + 3
                    if (dist == 0 || dist > buf.size) continue
                    repeat(len) { buf.add(buf[buf.size - dist]) }
                }
            }
        }
        out.write(buf.toByteArray())
        return out.toByteArray()
    }
}
