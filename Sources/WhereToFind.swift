import Foundation

/// "Where to find it": every catalog that has a book (de-duplicated), links to each web library's own search,
/// and — only when the user asks — a web search that keeps just verified, working book files ("positive sources").
enum Matching {
    /// Arabic-normalized, punctuation-free key: strips tashkeel, unifies alef / ya / ta marbuta.
    static func key(_ s: String) -> String {
        var t = TextTools.normalize(s)
        t = t.replacingOccurrences(of: "[^\\p{L}\\p{N}]+", with: " ", options: .regularExpression)
        let stop: Set<String> = ["the", "a", "an", "of", "and", "or", "in", "ال", "و", "في", "من"]
        return t.split(separator: " ").map(String.init).filter { !stop.contains($0) }.joined(separator: " ")
    }

    static func tokens(_ s: String) -> Set<String> {
        Set(key(s).split(separator: " ").map { w -> String in
            var x = String(w)
            for p in ["وال", "بال", "فال", "ال"] where x.hasPrefix(p) && x.count > p.count + 2 { x = String(x.dropFirst(p.count)); break }
            return x
        }.filter { $0.count > 1 })
    }

    /// Fuzzy title match: most title words present (Jaccard-like on the shorter title).
    static func similar(_ a: String, _ b: String, threshold: Double = 0.6) -> Bool {
        let x = tokens(a.components(separatedBy: CharacterSet(charactersIn: ":;(")).first ?? a)
        let y = tokens(b.components(separatedBy: CharacterSet(charactersIn: ":;(")).first ?? b)
        guard !x.isEmpty, !y.isEmpty else { return false }
        let common = Double(x.intersection(y).count)
        return common / Double(min(x.count, y.count)) >= threshold && common / Double(max(x.count, y.count)) >= 0.34
    }

    static func sameAuthor(_ a: String, _ b: String) -> Bool {
        if a.isEmpty || b.isEmpty { return true }
        return !tokens(a).intersection(tokens(b)).isEmpty
    }

    static func sameWork(_ a: CatalogBook, _ b: CatalogBook) -> Bool { similar(a.title, b.title) && sameAuthor(a.author, b.author) }
}

/// One work found in one or more sources.
struct Work: Identifiable, Hashable {
    var id: String { books.first?.id ?? title }
    var title: String
    var author: String
    var books: [CatalogBook]
    var cover: URL? { books.first(where: { $0.coverURL != nil })?.coverURL }
    var sourceCount: Int { Set(books.map(\.source)).count }

    static func group(_ list: [CatalogBook]) -> [Work] {
        var works: [Work] = []
        for b in list {
            if let i = works.firstIndex(where: { Matching.sameWork($0.books[0], b) }) {
                if !works[i].books.contains(where: { $0.id == b.id }) { works[i].books.append(b) }
                if works[i].author.isEmpty { works[i].author = b.author }
            } else { works.append(Work(title: b.title, author: b.author, books: [b])) }
        }
        return works
    }
}

/// A verified direct file found on the web.
struct WebHit: Identifiable, Hashable {
    var id: String { url.absoluteString }
    var url: URL
    var title: String
    var domain: String
    var format: String
    var size: Int64?
}

enum WebSearch {
    /// Pirate / shadow libraries and file lockers are never searched or opened.
    static let blocked = ["libgen", "library.lol", "annas-archive", "anna's", "z-lib", "zlibrary", "z-library", "singlelogin", "1lib", "b-ok", "bookfi",
                          "pdfdrive", "sci-hub", "scihub", "ebook3000", "epdf.pub", "dokumen.pub", "vdoc.pub", "pdfcoffee", "ebin.pub",
                          "oceanofpdf", "freebookcentre", "mega.nz", "mediafire", "4shared", "rapidgator", "uploaded.net", "nitroflare", "1fichier",
                          "zippyshare", "ufile.io", "dl.free.fr", "kutubpdfbook", "foulabook", "noor-book"]
    static let shorteners = ["bit.ly", "t.co", "tinyurl", "goo.gl", "ow.ly", "cutt.ly", "shorturl", "is.gd", "buff.ly", "rebrand.ly", "t.ly", "adf.ly", "shorte.st"]

    static func allowed(_ u: URL) -> Bool {
        let s = u.absoluteString.lowercased(), host = u.host?.lowercased() ?? ""
        guard u.scheme == "https" || u.scheme == "http" else { return false }
        if blocked.contains(where: { s.contains($0) }) { return false }
        if shorteners.contains(where: { host == $0 || host.hasSuffix("." + $0) }) { return false }
        if host.contains("duckduckgo.com") || host.contains("bing.com/aclick") { return false }
        return true
    }

    /// DuckDuckGo's HTML results page (no API key). Returns (url, title) pairs with the redirect unwrapped.
    static func duck(_ query: String) async -> [(URL, String)] {
        var req = URLRequest(url: Net.url("https://html.duckduckgo.com/html/", ["q": query]))
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148", forHTTPHeaderField: "User-Agent")
        guard let (d, _) = try? await Net.session.data(for: req) else { return [] }
        let html = String(decoding: d, as: UTF8.self)
        var out: [(URL, String)] = []
        for a in Formats.matches(html, "<a[^>]*class=\"result__a\"[^>]*>.*?</a>") {
            guard var href = Formats.attr(a, "href") else { continue }
            href = TextTools.decodeEntities(href)
            if href.hasPrefix("//") { href = "https:" + href }
            if let c = URLComponents(string: href), let ud = c.queryItems?.first(where: { $0.name == "uddg" })?.value { href = ud }
            if href.contains("duckduckgo.com/y.js") { continue }   // ads
            if let u = URL(string: href), allowed(u) { out.append((u, TextTools.plain(a))) }
        }
        return out
    }

    /// Runs only when the user taps "Search the web". Each hit is checked on the phone with a small ranged GET.
    static func search(title: String, author: String, sites: [WebLibrary]) async -> [WebHit] {
        let t = title.components(separatedBy: CharacterSet(charactersIn: ":;(")).first ?? title
        let a = author.split(separator: ",").first.map(String.init) ?? ""
        var queries = ["\"\(t)\" \(a) filetype:pdf", "\"\(t)\" \(a) filetype:epub"]
        let domains = sites.compactMap { $0.url.host }.filter { !$0.contains("archive.org") }
        if !domains.isEmpty {
            queries.append("\(t) (pdf OR epub OR doc) (" + domains.prefix(6).map { "site:" + $0 }.joined(separator: " OR ") + ")")
        }
        if TextTools.looksArabic(t) { queries.append("\(t) كتاب pdf") }
        var candidates: [(URL, String)] = []
        for q in queries {
            for r in await duck(q) where !candidates.contains(where: { $0.0 == r.0 }) { candidates.append(r) }
        }
        let list = Array(candidates.prefix(24))
        return await withTaskGroup(of: WebHit?.self) { g in
            for (u, label) in list { g.addTask { await verify(u, label: label, title: t) } }
            var hits: [WebHit] = []
            for await h in g { if let h { hits.append(h) } }
            return hits.sorted { ($0.format == "epub" ? 0 : 1, $0.domain) < ($1.format == "epub" ? 0 : 1, $1.domain) }
        }
    }

    /// HTTP 200/206, real PDF/EPUB/DOCX/DOC bytes (not an HTML landing page) and a title that fuzzy-matches.
    static func verify(_ url: URL, label: String, title: String) async -> WebHit? {
        let nameText = (url.deletingPathExtension().lastPathComponent.removingPercentEncoding ?? "").replacingOccurrences(of: "[-_+.]", with: " ", options: .regularExpression)
        guard Matching.similar(title, label, threshold: 0.5) || Matching.similar(title, nameText, threshold: 0.5) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 15)
        req.setValue("bytes=0-2047", forHTTPHeaderField: "Range")
        guard let (d, r) = try? await Net.session.data(for: req), let http = r as? HTTPURLResponse,
              http.statusCode == 200 || http.statusCode == 206, let final = http.url, allowed(final) else { return nil }
        let b = [UInt8](d.prefix(2048))
        guard b.count > 8 else { return nil }
        var fmt: String?
        if b[0] == 0x25 && b[1] == 0x50 && b[2] == 0x44 && b[3] == 0x46 { fmt = "pdf" }
        else if b[0] == 0x50 && b[1] == 0x4B {
            let head = String(decoding: b, as: UTF8.self)
            fmt = head.contains("application/epub+zip") ? "epub" : (head.contains("word/") || url.pathExtension.lowercased() == "docx" ? "docx" : nil)
        }
        guard let fmt else { return nil }
        var size: Int64?
        if let cr = http.value(forHTTPHeaderField: "Content-Range"), let total = cr.split(separator: "/").last, let n = Int64(total) { size = n }
        else if http.statusCode == 200, http.expectedContentLength > 0 { size = http.expectedContentLength }
        return WebHit(url: final, title: label.isEmpty ? nameText : label, domain: final.host ?? "", format: fmt, size: size)
    }

    static func sizeText(_ n: Int64?) -> String {
        guard let n, n > 0 else { return "" }
        return ByteCountFormatter.string(fromByteCount: n, countStyle: .file)
    }
}
