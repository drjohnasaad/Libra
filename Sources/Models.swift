import Foundation
import SwiftUI

// MARK: - Catalog (search results, shelves)

enum BookSource: String, Codable, CaseIterable {
    case gutenberg, standardEbooks, openLibrary, internetArchive, doab, oapen, wikisourceEn, wikisourceAr, opds, web, imported
    case loc, wdl, hathi, gallica, ndl, googleBooks, wikisourceOther
    case hindawi, librivox, arxiv, registry

    var label: String {
        switch self {
        case .gutenberg: return "Project Gutenberg"
        case .standardEbooks: return "Standard Ebooks"
        case .openLibrary: return "Open Library"
        case .internetArchive: return "Internet Archive"
        case .doab: return "DOAB"
        case .oapen: return "OAPEN"
        case .wikisourceEn: return "Wikisource"
        case .wikisourceAr: return "ويكي مصدر"
        case .opds: return "OPDS catalog"
        case .web: return "Web library"
        case .imported: return "Imported"
        case .loc: return "Library of Congress"
        case .wdl: return "World Digital Library (LoC)"
        case .hathi: return "HathiTrust"
        case .gallica: return "Gallica · BnF"
        case .ndl: return "National Diet Library"
        case .googleBooks: return "Google Books"
        case .wikisourceOther: return "Wikisource (other languages)"
        case .hindawi: return "مؤسسة هنداوي · Hindawi"
        case .librivox: return "LibriVox"
        case .arxiv: return "arXiv"
        case .registry: return "Libra sources"
        }
    }

    /// Country flag for world libraries (empty for the rest).
    var flag: String {
        switch self {
        case .loc, .wdl, .hathi: return "🇺🇸"
        case .gallica: return "🇫🇷"
        case .ndl: return "🇯🇵"
        default: return ""
        }
    }
    var isWorldLibrary: Bool { [.loc, .wdl, .hathi, .gallica, .ndl, .googleBooks, .internetArchive, .openLibrary, .wikisourceOther].contains(self) }
}

/// One downloadable file of a catalog book.
struct BookFile: Codable, Hashable {
    var url: URL
    var format: String      // epub, pdf, txt, html, fb2, mobi, azw3, cbz, docx, djvu, wikisource, ia
}

struct CatalogBook: Identifiable, Codable, Hashable {
    var id: String
    var title: String
    var author: String
    var source: BookSource
    var coverURL: URL?
    var language: String = ""
    var subjects: [String] = []
    var summary: String = ""
    var license: String = ""
    var pageURL: URL?
    var files: [BookFile] = []
    /// Internet Archive identifier: files are looked up from archive.org/metadata when downloading.
    var iaIdentifier: String?
    /// Wikisource page title (downloaded through the MediaWiki parse API).
    var wikisourceTitle: String?
    /// HathiTrust full-view page etc.: readable online only (no download icon).
    var readOnlineURL: URL?
    var isbn: String?
    /// 1.2: registry source id (sources.json), audiobook / paper flags.
    var registryID: String?
    var isAudio: Bool?
    var isPaper: Bool?

    var isArabic: Bool { language.hasPrefix("ar") || TextTools.looksArabic(title) }
    /// A file Libra can download directly (catalog file, open Internet Archive item, Wikisource text).
    var hasDirect: Bool { !files.isEmpty || iaIdentifier != nil || wikisourceTitle != nil }
    var formatList: [String] {
        let order = ["epub", "pdf", "html", "fb2", "txt", "azw3", "mobi", "docx", "cbz", "wikisource"]
        var out: [String] = []
        for f in files.map(\.format).sorted(by: { (order.firstIndex(of: $0) ?? 99) < (order.firstIndex(of: $1) ?? 99) }) where !out.contains(f) { out.append(f) }
        return out
    }
    var bestFile: BookFile? {
        let order = ["epub", "html", "pdf", "fb2", "txt", "azw3", "mobi", "docx", "cbz", "wikisource"]
        for f in order { if let x = files.first(where: { $0.format == f }) { return x } }
        return files.first
    }
}

// MARK: - Library (downloaded / imported books)

struct Bookmark: Codable, Identifiable, Hashable {
    var id = UUID()
    var chapter: Int
    var fraction: Double
    var label: String
    var date = Date()
}

struct Highlight: Codable, Identifiable, Hashable {
    var id = UUID()
    var chapter: Int
    var text: String
    var note: String = ""
    var date = Date()
    // 1.1 (PDF reader): colour, style and the exact line boxes on the page (PDF page space). Optional so 1.0 libraries still load.
    var color: String?
    var style: String?
    var rects: [[Double]]?
}

struct LibraryBook: Codable, Identifiable, Hashable {
    var id: String
    var title: String
    var author: String
    var source: BookSource
    var format: String
    var fileName: String
    var coverURL: URL?
    var language: String = ""
    var license: String = ""
    var origin: String = ""          // where it came from (catalog page or web library)
    var added = Date()
    var lastOpened: Date?
    var chapter: Int = 0
    var fraction: Double = 0         // inside the chapter (flow) or 0 for pdf
    var page: Int = 0                // pdf / comic page
    var progress: Double = 0         // 0...1 whole book
    var bookmarks: [Bookmark] = []
    var highlights: [Highlight] = []
    /// 1.3: heart from the long-press menu (optional so older libraries still load).
    var favorite: Bool?
    /// 1.4: comic reading mode (leftToRight · rightToLeft · vertical) and "Read as comic" for a PDF.
    var comicMode: String?
    var pdfAsComic: Bool?

    var isFavorite: Bool { favorite ?? false }
    var isRTL: Bool { language.hasPrefix("ar") || TextTools.looksArabic(title) }
}

// MARK: - Web libraries (opened in the built-in browser only; never scraped)

struct WebLibrary: Codable, Identifiable, Hashable {
    var id: String { url.absoluteString }
    var name: String
    var arabicName: String
    var url: URL
    var userAdded = false
    /// The site's own search page with {q} for the query; nil = a DuckDuckGo "site:" search.
    var searchTemplate: String? = nil

    /// Link to the site's own search results for a title (opened in the built-in browser; never fetched by Libra).
    func searchURL(_ query: String) -> URL {
        let q = query.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? query
        if let t = searchTemplate, let u = URL(string: t.replacingOccurrences(of: "{q}", with: q)) { return u }
        let host = url.host ?? ""
        let dq = ("site:" + host + " " + query).addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? query
        return URL(string: "https://duckduckgo.com/?q=" + dq)!
    }
}

enum WebLibraries {
    static let builtIn: [WebLibrary] = [
        WebLibrary(name: "St-Takla", arabicName: "موقع الأنبا تكلا", url: URL(string: "https://st-takla.org/faq/site/sitemap.html")!),
        WebLibrary(name: "Jesox", arabicName: "جيزوكس", url: URL(string: "https://jesox.com/")!, searchTemplate: "https://jesox.com/?s={q}"),
        WebLibrary(name: "Pope Shenouda III writings", arabicName: "كتابات البابا شنوده الثالث", url: URL(string: "https://popeshenouda.org.eg/articles-and-other-writings/")!, searchTemplate: "https://popeshenouda.org.eg/?s={q}"),
        WebLibrary(name: "Christian Library", arabicName: "المكتبة المسيحية", url: URL(string: "https://www.christianlib.com/42670.html/")!, searchTemplate: "https://www.christianlib.com/?s={q}"),
        WebLibrary(name: "Qenshrin", arabicName: "قنشرين", url: URL(string: "https://www.qenshrin.com/archives/16283")!, searchTemplate: "https://www.qenshrin.com/?s={q}"),
        WebLibrary(name: "Coptology Theology", arabicName: "كوبتولوجي - لاهوت", url: URL(string: "https://www.coptology.com/Theology/index.html")!),
        WebLibrary(name: "CopticChurch.net Books", arabicName: "كتب كوبتك تشيرش", url: URL(string: "https://copticchurch.net/books")!),
        WebLibrary(name: "Open Internet Archive", arabicName: "أرشيف الإنترنت", url: URL(string: "https://archive.org/download/")!, searchTemplate: "https://archive.org/search?query={q}"),
    ]
}

// MARK: - Theme

enum Theme {
    // Libra 1.4: the warm dark and paper palette of Asabunko (see Asa/AsaTheme.swift).
    static let bg = Palette.background
    static let card = Palette.surface
    static let accent = Palette.accent
    static let dim = Palette.textSecondary
    static let ink = Palette.textPrimary
    static let gradient = LinearGradient(colors: [Palette.accent, Palette.accent.opacity(0.55), Palette.outline],
                                         startPoint: .topLeading, endPoint: .bottomTrailing)
}

// MARK: - Text helpers

enum TextTools {
    static func looksArabic(_ s: String) -> Bool {
        var ar = 0, latin = 0
        for u in s.unicodeScalars.prefix(400) {
            if (0x0600...0x06FF).contains(u.value) || (0x0750...0x077F).contains(u.value) { ar += 1 }
            else if (0x41...0x7A).contains(u.value) { latin += 1 }
        }
        return ar > 0 && ar >= latin / 2
    }

    static func escape(_ s: String) -> String {
        s.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;").replacingOccurrences(of: ">", with: "&gt;")
    }

    static func decodeEntities(_ s: String) -> String {
        var t = s
        for (a, b) in [("&nbsp;", " "), ("&quot;", "\""), ("&#39;", "'"), ("&apos;", "'"), ("&lt;", "<"), ("&gt;", ">"), ("&#8217;", "’"),
                       ("&#8220;", "“"), ("&#8221;", "”"), ("&mdash;", "—"), ("&ndash;", "–"), ("&hellip;", "…"), ("&amp;", "&")] {
            t = t.replacingOccurrences(of: a, with: b)
        }
        return t
    }

    /// HTML -> plain text (paragraph breaks kept).
    static func plain(_ html: String) -> String {
        var s = html.replacingOccurrences(of: "(?is)<(script|style|head)[^>]*>.*?</\\1>", with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: "(?i)<br ?/?>|</p>|</div>|</h[1-6]>|</li>|</tr>", with: "\n", options: .regularExpression)
        s = s.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        s = decodeEntities(s)
        s = s.replacingOccurrences(of: "[ \\t\\r]+", with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: "\\n\\s*\\n+", with: "\n\n", options: .regularExpression)
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Lower-case, Arabic letters unified (alef/yaa/taa marbuta), diacritics removed.
    static func normalize(_ s: String) -> String {
        var t = s.lowercased()
        t = t.replacingOccurrences(of: "[\\u064B-\\u0652\\u0640]", with: "", options: .regularExpression)
        t = t.replacingOccurrences(of: "[أإآ]", with: "ا", options: .regularExpression)
        t = t.replacingOccurrences(of: "ى", with: "ي").replacingOccurrences(of: "ة", with: "ه")
        return t
    }

    static func safeFileName(_ s: String) -> String {
        let bad = CharacterSet(charactersIn: "/\\:?%*|\"<>\n\r\t")
        let t = s.components(separatedBy: bad).joined(separator: " ").trimmingCharacters(in: .whitespaces)
        return String((t.isEmpty ? "book" : t).prefix(80))
    }
}
