import Foundation
import LibraCore

/// A book turned into something the readers can show: reflowable chapters (EPUB, TXT, HTML, FB2, MOBI/AZW3, DOCX, Wikisource),
/// a PDF, or comic pages (CBZ). Stored as manifest.json next to the generated files.
struct BookDocument: Codable {
    struct Chapter: Codable, Hashable { var title: String; var path: String }
    struct TocItem: Codable, Hashable { var title: String; var chapter: Int; var level: Int }
    var kind: String            // flow, pdf, comic, unsupported
    var chapters: [Chapter] = []
    var toc: [TocItem] = []
    var images: [String] = []
    var message: String = ""
    var rtl = false
    var title = ""
    var author = ""
    var language = ""
    /// 1.1: embedded cover image (relative to the prepared folder) and ISBN from the EPUB package.
    var cover: String?
    var isbn: String?
}

enum Formats {
    static let supported = ["epub", "pdf", "txt", "html", "htm", "xhtml", "fb2", "mobi", "azw3", "azw", "prc", "cbz", "cbr", "cb7", "cbt", "docx", "djvu", "zip"]

    static func format(forExtension e: String) -> String {
        switch e.lowercased() {
        case "htm", "xhtml", "html": return "html"
        case "azw", "prc": return "mobi"
        case let x: return x
        }
    }

    static func format(forMime m: String) -> String? {
        let t = m.lowercased()
        if t.contains("epub") { return "epub" }
        if t.contains("pdf") { return "pdf" }
        if t.contains("mobipocket") || t.contains("x-mobi") { return "mobi" }
        if t.contains("fb2") || t.contains("fictionbook") { return "fb2" }
        if t.contains("comicbook+zip") || t.contains("cbz") { return "cbz" }
        if t.contains("wordprocessingml") { return "docx" }
        if t.hasPrefix("text/plain") { return "txt" }
        if t.contains("html") { return "html" }
        if t.contains("djvu") { return "djvu" }
        return nil
    }

    // MARK: entry point

    static func prepare(file: URL, format: String, into dir: URL, origin: URL? = nil) -> BookDocument {
        let fm = FileManager.default
        let manifest = dir.appendingPathComponent("manifest.json")
        if let d = try? Data(contentsOf: manifest), let doc = try? JSONDecoder().decode(BookDocument.self, from: d), doc.kind != "unsupported" { return doc }
        try? fm.removeItem(at: dir)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        var doc: BookDocument
        do {
            switch format {
            case "epub": doc = try epub(file, dir)
            case "pdf": doc = BookDocument(kind: "pdf")
            case "txt": doc = try text(file, dir)
            case "html", "wikisource": doc = try htmlBook(file, dir, origin: origin)
            case "fb2": doc = try fb2(file, dir)
            case "mobi", "azw3": doc = try mobi(file, dir)
            case "docx": doc = try docx(file, dir)
            case "cbz", "cbr", "cb7", "cbt", "zip", "folder": doc = try comic(file, dir)
            case "djvu": doc = BookDocument(kind: "unsupported", message: "DjVu isn't supported in Libra 1.0. For Internet Archive books, download the PDF or plain-text version instead.")
            default: doc = BookDocument(kind: "unsupported", message: "This file type isn't supported.")
            }
        } catch Mobi.Failure.drm {
            doc = BookDocument(kind: "unsupported", message: "This book is DRM-protected. Libra opens DRM-free books only.")
        } catch Mobi.Failure.unsupportedCompression {
            doc = BookDocument(kind: "unsupported", message: "This MOBI uses HUFF/CDIC compression, which Libra 1.0 can't read. Try the EPUB edition.")
        } catch {
            doc = BookDocument(kind: "unsupported", message: "Libra couldn't read this file (\(error.localizedDescription)).")
        }
        if doc.kind == "flow" && doc.chapters.isEmpty { doc = BookDocument(kind: "unsupported", message: "No readable text was found in this file.") }
        if doc.toc.isEmpty { doc.toc = doc.chapters.enumerated().map { BookDocument.TocItem(title: $0.element.title, chapter: $0.offset, level: 0) } }
        if let d = try? JSONEncoder().encode(doc) { try? d.write(to: manifest) }
        return doc
    }

    // MARK: helpers

    static func attr(_ tag: String, _ name: String) -> String? {
        guard let r = tag.range(of: "\\b\(name)\\s*=\\s*(\"[^\"]*\"|'[^']*')", options: .regularExpression) else { return nil }
        let m = String(tag[r])
        guard let q = m.firstIndex(where: { $0 == "\"" || $0 == "'" }) else { return nil }
        return String(m[m.index(after: q)..<m.index(before: m.endIndex)])
    }

    static func tags(_ xml: String, _ name: String) -> [String] {
        matches(xml, "<(?:[a-zA-Z0-9]+:)?\(name)\\b[^>]*>")
    }

    static func matches(_ s: String, _ pattern: String, group: Int = 0) -> [String] {
        guard let re = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive, .dotMatchesLineSeparators]) else { return [] }
        let ns = s as NSString
        return re.matches(in: s, range: NSRange(location: 0, length: ns.length)).compactMap {
            let r = $0.range(at: group); return r.location == NSNotFound ? nil : ns.substring(with: r)
        }
    }

    static func decode(_ d: Data) -> String {
        if let s = String(data: d, encoding: .utf8) { return s }
        let arabic = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.windowsArabic.rawValue)))
        if let s = String(data: d, encoding: arabic) { return s }
        return String(data: d, encoding: .windowsCP1252) ?? String(decoding: d, as: UTF8.self)
    }

    static func page(_ body: String, title: String, rtl: Bool, base: URL? = nil) -> String {
        let b = base.map { "<base href=\"\($0.absoluteString)\">" } ?? ""
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\(b)<title>\(TextTools.escape(title))</title></head><body dir=\"\(rtl ? "rtl" : "auto")\">\(body)</body></html>"
    }

    static func bodyOf(_ html: String) -> String {
        if let r = html.range(of: "(?is)<body[^>]*>(.*)</body>", options: .regularExpression) {
            let s = String(html[r])
            if let a = s.firstIndex(of: ">"), let e = s.range(of: "</body>", options: [.caseInsensitive, .backwards]) {
                return String(s[s.index(after: a)..<e.lowerBound])
            }
        }
        return html.replacingOccurrences(of: "(?is)<head.*?</head>", with: "", options: .regularExpression)
    }

    /// Splits an HTML body at <h1> (or <h2>) headings into chapters.
    static func split(_ body: String, maxSingle: Int = 60_000) -> [(String, String)] {
        for level in ["h1", "h2", "h3"] {
            guard let re = try? NSRegularExpression(pattern: "<\(level)\\b", options: .caseInsensitive) else { continue }
            let ns = body as NSString
            let starts = re.matches(in: body, range: NSRange(location: 0, length: ns.length)).map { $0.range.location }
            if starts.count < 2 { continue }
            if level != "h1" && body.utf16.count < maxSingle { break }
            var out: [(String, String)] = []
            let pre = ns.substring(to: starts[0])
            for (i, s) in starts.enumerated() {
                let e = i + 1 < starts.count ? starts[i + 1] : ns.length
                var piece = ns.substring(with: NSRange(location: s, length: e - s))
                if i == 0 && TextTools.plain(pre).count > 40 { piece = pre + piece }
                let head = matches(piece, "<\(level)\\b[^>]*>(.*?)</\(level)>", group: 1).first ?? ""
                let t = TextTools.plain(head)
                out.append((t.isEmpty ? "Chapter \(i + 1)" : String(t.prefix(80)), piece))
            }
            return out
        }
        return chunk(body)
    }

    /// Long text with no headings: cut at paragraph boundaries every ~40k characters.
    static func chunk(_ body: String, size: Int = 40_000) -> [(String, String)] {
        if body.utf16.count <= size * 3 / 2 { return [("Text", body)] }
        var out: [(String, String)] = []
        var rest = body[...]
        var n = 1
        while !rest.isEmpty {
            var end = rest.index(rest.startIndex, offsetBy: min(size, rest.count))
            if end < rest.endIndex, let p = rest[end...].range(of: "</p>", options: .caseInsensitive) { end = p.upperBound }
            out.append(("Part \(n)", String(rest[..<end])))
            rest = rest[end...]
            n += 1
        }
        return out
    }

    static func writeChapters(_ parts: [(String, String)], _ dir: URL, rtl: Bool, base: URL? = nil) throws -> [BookDocument.Chapter] {
        try parts.enumerated().map { i, p in
            let name = String(format: "c%04d.html", i)
            try page(p.1, title: p.0, rtl: rtl, base: base).write(to: dir.appendingPathComponent(name), atomically: true, encoding: .utf8)
            return BookDocument.Chapter(title: p.0, path: name)
        }
    }

    // MARK: EPUB

    static func epub(_ file: URL, _ dir: URL) throws -> BookDocument {
        guard let zip = ZipArchive(url: file) else { throw CocoaError(.fileReadCorruptFile) }
        if zip.data(named: "META-INF/encryption.xml").map({ decode($0).contains("EncryptedData") && !decode($0).contains("http://www.idpf.org/2008/embedding") && !decode($0).contains("http://ns.adobe.com/pdf/enc#RC") }) == true {
            throw Mobi.Failure.drm
        }
        let root = dir.appendingPathComponent("epub")
        try zip.extractAll(to: root)
        let container = (try? String(contentsOf: root.appendingPathComponent("META-INF/container.xml"), encoding: .utf8)) ?? ""
        let opfPath = tags(container, "rootfile").compactMap { attr($0, "full-path") }.first ?? "content.opf"
        let opfURL = root.appendingPathComponent(opfPath)
        let opf = decode(try Data(contentsOf: opfURL))
        let opfDir = opfURL.deletingLastPathComponent()
        var items: [String: (href: String, type: String, props: String)] = [:]
        for t in tags(opf, "item") {
            if let id = attr(t, "id"), let href = attr(t, "href") {
                items[id] = (href.removingPercentEncoding ?? href, attr(t, "media-type") ?? "", attr(t, "properties") ?? "")
            }
        }
        var doc = BookDocument(kind: "flow")
        doc.title = TextTools.plain(matches(opf, "<dc:title[^>]*>(.*?)</dc:title>", group: 1).first ?? "")
        doc.author = TextTools.plain(matches(opf, "<dc:creator[^>]*>(.*?)</dc:creator>", group: 1).first ?? "")
        doc.language = TextTools.plain(matches(opf, "<dc:language[^>]*>(.*?)</dc:language>", group: 1).first ?? "")
        doc.rtl = doc.language.hasPrefix("ar") || opf.contains("page-progression-direction=\"rtl\"")
        let spine = tags(opf, "itemref").compactMap { attr($0, "idref") }.compactMap { items[$0] }
            .filter { $0.type.contains("html") || $0.type.contains("xml") }
        let rootPath = dir.path + "/"
        func rel(_ u: URL) -> String { u.standardizedFileURL.path.replacingOccurrences(of: dir.standardizedFileURL.path + "/", with: "").replacingOccurrences(of: rootPath, with: "") }
        let coverID = tags(opf, "meta").first(where: { attr($0, "name") == "cover" }).flatMap { attr($0, "content") }
        if let it = items.values.first(where: { $0.props.contains("cover-image") }) ?? coverID.flatMap({ items[$0] }), it.type.hasPrefix("image") {
            doc.cover = rel(opfDir.appendingPathComponent(it.href))
        }
        doc.isbn = matches(opf, "<dc:identifier[^>]*>(.*?)</dc:identifier>", group: 1).map { TextTools.plain($0).uppercased().filter { $0.isNumber || $0 == "X" } }
            .first { $0.count == 13 || $0.count == 10 }
        doc.chapters = spine.enumerated().map { i, it in
            BookDocument.Chapter(title: "Section \(i + 1)", path: rel(opfDir.appendingPathComponent(it.href)))
        }
        // Table of contents: EPUB 3 nav, else NCX
        func chapterIndex(_ href: String, base: URL) -> Int? {
            let clean = (href.components(separatedBy: "#").first ?? href).removingPercentEncoding ?? href
            let target = rel(base.appendingPathComponent(clean))
            return doc.chapters.firstIndex { $0.path == target }
        }
        if let nav = items.values.first(where: { $0.props.contains("nav") }) {
            let navURL = opfDir.appendingPathComponent(nav.href)
            let html = decode((try? Data(contentsOf: navURL)) ?? Data())
            let tocPart = matches(html, "<nav[^>]*toc[^>]*>(.*?)</nav>", group: 1).first ?? html
            for a in matches(tocPart, "<a\\b[^>]*>.*?</a>") {
                guard let href = attr(a, "href"), let idx = chapterIndex(href, base: navURL.deletingLastPathComponent()) else { continue }
                doc.toc.append(.init(title: TextTools.plain(a), chapter: idx, level: 0))
            }
        }
        if doc.toc.isEmpty, let ncx = items.values.first(where: { $0.type.contains("dtbncx") }) {
            let ncxURL = opfDir.appendingPathComponent(ncx.href)
            let x = decode((try? Data(contentsOf: ncxURL)) ?? Data())
            for np in matches(x, "<navPoint\\b.*?<content[^>]*>") {
                let label = TextTools.plain(matches(np, "<text>(.*?)</text>", group: 1).last ?? "")
                guard let src = tags(np, "content").last.flatMap({ attr($0, "src") }),
                      let idx = chapterIndex(src, base: ncxURL.deletingLastPathComponent()) else { continue }
                doc.toc.append(.init(title: label, chapter: idx, level: 0))
            }
        }
        for t in doc.toc where doc.chapters[t.chapter].title.hasPrefix("Section ") { doc.chapters[t.chapter].title = t.title }
        return doc
    }

    // MARK: TXT

    static func text(_ file: URL, _ dir: URL) throws -> BookDocument {
        let s = decode(try Data(contentsOf: file)).replacingOccurrences(of: "\r\n", with: "\n")
        let rtl = TextTools.looksArabic(String(s.prefix(3000)))
        let lines = s.components(separatedBy: "\n")
        let headRe = try NSRegularExpression(pattern: "^\\s*(chapter|book|part|letter|الفصل|الباب|الإصحاح|اصحاح|الجزء)\\b.{0,70}$", options: .caseInsensitive)
        var parts: [(String, [String])] = []
        var cur: (String, [String]) = ("Beginning", [])
        for l in lines {
            let ns = l as NSString
            if headRe.firstMatch(in: l, range: NSRange(location: 0, length: ns.length)) != nil {
                if !cur.1.joined().trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { parts.append(cur) }
                cur = (l.trimmingCharacters(in: .whitespaces), [])
            } else { cur.1.append(l) }
        }
        parts.append(cur)
        func html(_ ls: [String]) -> String {
            ls.joined(separator: "\n").components(separatedBy: "\n\n").map { p in
                let t = p.trimmingCharacters(in: .whitespacesAndNewlines)
                return t.isEmpty ? "" : "<p>" + TextTools.escape(t).replacingOccurrences(of: "\n", with: " ") + "</p>"
            }.joined(separator: "\n")
        }
        var out: [(String, String)]
        if parts.count >= 3 {
            out = parts.map { ($0.0, "<h2>\(TextTools.escape($0.0))</h2>" + html($0.1)) }
        } else {
            out = chunk(html(lines))
        }
        var doc = BookDocument(kind: "flow", rtl: rtl)
        doc.chapters = try writeChapters(out, dir, rtl: rtl)
        return doc
    }

    // MARK: HTML / Wikisource

    static func htmlBook(_ file: URL, _ dir: URL, origin: URL?) throws -> BookDocument {
        let html = decode(try Data(contentsOf: file))
        var body = bodyOf(html)
        body = body.replacingOccurrences(of: "(?is)<script.*?</script>", with: "", options: .regularExpression)
        let rtl = TextTools.looksArabic(String(TextTools.plain(String(body.prefix(20000))).prefix(3000)))
        var doc = BookDocument(kind: "flow", rtl: rtl)
        let base = origin?.scheme?.hasPrefix("http") == true ? origin : nil
        doc.chapters = try writeChapters(split(body), dir, rtl: rtl, base: base)
        doc.title = TextTools.plain(matches(html, "<title>(.*?)</title>", group: 1).first ?? "")
        return doc
    }

    // MARK: FB2

    static func fb2(_ file: URL, _ dir: URL) throws -> BookDocument {
        var data = try Data(contentsOf: file)
        if ZipArchive.isZip(file), let z = ZipArchive(url: file), let e = z.entries.first(where: { $0.name.lowercased().hasSuffix(".fb2") }), let d = z.data(e) { data = d }
        var xml = String(data: data, encoding: .utf8) ?? ""
        let head = String(decoding: data.prefix(200), as: UTF8.self).lowercased()
        if head.contains("windows-1251") { xml = String(data: data, encoding: .windowsCP1251) ?? xml }
        else if head.contains("windows-1256") { xml = decode(data) }
        if xml.isEmpty { xml = decode(data) }
        var binaries: [String: String] = [:]
        for b in matches(xml, "<binary\\b[^>]*>.*?</binary>") {
            if let id = attr(b, "id") {
                let type = attr(b, "content-type") ?? "image/jpeg"
                let content = matches(b, "<binary[^>]*>(.*?)</binary>", group: 1).first?.replacingOccurrences(of: "\\s", with: "", options: .regularExpression) ?? ""
                binaries[id] = "data:\(type);base64,\(content)"
            }
        }
        var body = matches(xml, "<body\\b[^>]*>(.*?)</body>", group: 1).joined(separator: "<hr/>")
        body = body.replacingOccurrences(of: "<title>", with: "<h2>").replacingOccurrences(of: "</title>", with: "</h2>")
        body = body.replacingOccurrences(of: "<subtitle>", with: "<h3>").replacingOccurrences(of: "</subtitle>", with: "</h3>")
        body = body.replacingOccurrences(of: "<emphasis>", with: "<em>").replacingOccurrences(of: "</emphasis>", with: "</em>")
        body = body.replacingOccurrences(of: "<empty-line/>", with: "<br/>")
        body = body.replacingOccurrences(of: "(?i)<(/?)(section|epigraph|cite|poem|stanza|annotation)\\b[^>]*>", with: "<$1div>", options: .regularExpression)
        body = body.replacingOccurrences(of: "(?i)<(/?)v>", with: "<$1p>", options: .regularExpression)
        for img in tags(body, "image") {
            let href = (attr(img, "l:href") ?? attr(img, "xlink:href") ?? attr(img, "href") ?? "").replacingOccurrences(of: "#", with: "")
            body = body.replacingOccurrences(of: img, with: binaries[href].map { "<img src=\"\($0)\"/>" } ?? "")
        }
        let rtl = TextTools.looksArabic(String(TextTools.plain(String(body.prefix(20000))).prefix(2000)))
        var doc = BookDocument(kind: "flow", rtl: rtl)
        doc.title = TextTools.plain(matches(xml, "<book-title>(.*?)</book-title>", group: 1).first ?? "")
        doc.chapters = try writeChapters(split(body, maxSingle: 30_000), dir, rtl: rtl)
        return doc
    }

    // MARK: MOBI / AZW3

    static func mobi(_ file: URL, _ dir: URL) throws -> BookDocument {
        var html = try Mobi.html(file)
        html = html.replacingOccurrences(of: "(?i)<mbp:pagebreak\\s*/?>", with: "\u{1}", options: .regularExpression)
        html = html.replacingOccurrences(of: "(?i)</?mbp:[^>]*>", with: "", options: .regularExpression)
        html = html.replacingOccurrences(of: "(?i)<img[^>]*>", with: "", options: .regularExpression)
        let body = bodyOf(html)
        let rtl = TextTools.looksArabic(String(TextTools.plain(String(body.prefix(20000))).prefix(2000)))
        var pieces = body.components(separatedBy: "\u{1}").filter { TextTools.plain($0).count > 20 }
        var parts: [(String, String)]
        if pieces.count >= 3 {
            parts = pieces.enumerated().map { i, p in
                let h = TextTools.plain(matches(p, "<h[1-3][^>]*>(.*?)</h[1-3]>", group: 1).first ?? "")
                return (h.isEmpty ? "Part \(i + 1)" : String(h.prefix(80)), p)
            }
        } else {
            pieces = []
            parts = split(body.replacingOccurrences(of: "\u{1}", with: ""))
        }
        var doc = BookDocument(kind: "flow", rtl: rtl)
        doc.chapters = try writeChapters(parts, dir, rtl: rtl)
        return doc
    }

    // MARK: DOCX (text and headings)

    static func docx(_ file: URL, _ dir: URL) throws -> BookDocument {
        guard let z = ZipArchive(url: file), let d = z.data(named: "word/document.xml") else { throw CocoaError(.fileReadCorruptFile) }
        let xml = decode(d)
        var body = ""
        for p in matches(xml, "<w:p\\b[^>]*>.*?</w:p>") {
            let style = tags(p, "pStyle").first.flatMap { attr($0, "w:val") } ?? ""
            var text = ""
            for run in matches(p, "<w:t\\b[^>]*>(.*?)</w:t>|<w:tab/>|<w:br/>") {
                if run.hasPrefix("<w:tab") { text += " " } else if run.hasPrefix("<w:br") { text += "\n" }
                else { text += TextTools.decodeEntities(matches(run, "<w:t\\b[^>]*>(.*?)</w:t>", group: 1).first ?? "") }
            }
            let t = TextTools.escape(text.trimmingCharacters(in: .whitespaces)).replacingOccurrences(of: "\n", with: "<br/>")
            if t.isEmpty { continue }
            let s = style.lowercased()
            if s == "title" || s.hasPrefix("heading1") || s == "heading 1" { body += "<h1>\(t)</h1>\n" }
            else if s.hasPrefix("heading") { body += "<h2>\(t)</h2>\n" }
            else { body += "<p>\(t)</p>\n" }
        }
        let rtl = TextTools.looksArabic(String(TextTools.plain(String(body.prefix(10000))).prefix(2000)))
        var doc = BookDocument(kind: "flow", rtl: rtl)
        doc.chapters = try writeChapters(split(body, maxSingle: 30_000), dir, rtl: rtl)
        return doc
    }

    // MARK: CBZ (CBR only when it is really a zip)

    /// 1.4: CBZ, CBR (RAR and RAR5), CB7 and CBT through the libarchive of iOS, with ComicInfo.xml (code from Asabunko).
    static func comic(_ file: URL, _ dir: URL) throws -> BookDocument {
        let pages = dir.appendingPathComponent("pages")
        try? FileManager.default.removeItem(at: pages)
        // The importer reads the kind of the archive from its extension.
        var source = file
        let ext = file.pathExtension.lowercased()
        let isFolder = (try? file.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true
        if !isFolder && !ComicImporter.archiveExtensions.contains(ext) {
            source = dir.appendingPathComponent("archive.cbz")
            try? FileManager.default.removeItem(at: source)
            try FileManager.default.createSymbolicLink(at: source, withDestinationURL: file)
        }
        defer { if source != file { try? FileManager.default.removeItem(at: source) } }
        let imported: ImportedComic
        do { imported = try ComicImporter.importComic(from: source, into: pages) }
        catch ImportError.noPages { return BookDocument(kind: "unsupported", message: "No pages were found in this comic archive.") }
        catch { return BookDocument(kind: "unsupported", message: "Libra couldn't open this comic archive (\(error.localizedDescription)).") }
        var doc = BookDocument(kind: "comic")
        doc.images = ComicImporter.pages(in: pages).map { "pages/" + $0.lastPathComponent }
        if doc.images.isEmpty { return BookDocument(kind: "unsupported", message: "No pages were found in this comic archive.") }
        doc.cover = doc.images.first
        if let info = imported.info {
            doc.title = info.displayTitle ?? ""
            doc.author = info.writer ?? ""
            doc.language = info.languageISO ?? ""
            doc.rtl = info.readingMode == .rightToLeft
        }
        return doc
    }
}
