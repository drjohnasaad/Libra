import SwiftUI
import PDFKit

// MARK: - Model

struct BookEdition: Codable, Hashable, Identifiable {
    var id: String
    var title: String
    var year: String
    var publisher: String
    var language: String
    var isbn13: String
    var isbn10: String
    var editionName: String
}

/// Details gathered automatically for a book from keyless sources (Open Library, Google Books, Wikipedia/Wikidata, Gutendex),
/// the file itself, and — only where those are missing — the on-device model (marked "AI").
struct BookInfo: Codable {
    var version = 2
    var title = ""
    var author = ""
    var year = ""
    var originalLanguage = ""
    var about = ""
    var aboutSource = ""
    var subjects: [String] = []
    var pages: Int?
    var cover: URL?
    var isbn13 = ""
    var isbn10 = ""
    var ratingAverage: Double?
    var ratingCount: Int?
    var ratingSource = ""
    var editionCount: Int?
    var firstEdition = ""
    var latestEditionYear = ""
    var editionStatement = ""
    var editions: [BookEdition] = []
    var copiesSold = ""
    var wikipediaURL: URL?
    var olWorkURL: URL?
    var altTitles: [String: String] = [:]
    var wordCount: Int?
    // On-device AI (never used for covers, links, ratings, ISBNs or sales)
    var aiAbout = false
    var aiThemes = ""
    var aiAuthor = ""
    var aiEra = ""
    var aiLanguage = ""
    var aiGenre = ""
    var edited = false
    var fetched = Date()
    var queryTitle = ""
    var queryAuthor = ""

    var readingTime: String {
        let words = wordCount ?? pages.map { $0 * 275 }
        guard let w = words, w > 2000 else { return "" }
        let minutes = w / 230
        return minutes >= 60 ? "≈ \(minutes / 60) h \(minutes % 60) min" : "≈ \(minutes) min"
    }
    var ratingText: String {
        guard let a = ratingAverage, let c = ratingCount, c > 0 else { return "" }
        return String(format: "%.1f ★ · %d rating%@ · %@", a, c, c == 1 ? "" : "s", ratingSource)
    }
}

// MARK: - Store (cached on disk)

@MainActor
final class BookInfoStore: ObservableObject {
    static let shared = BookInfoStore()
    @Published private(set) var infos: [String: BookInfo] = [:]
    @Published var loading: Set<String> = []
    private let url: URL = {
        let d = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Libra", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d.appendingPathComponent("details.json")
    }()

    init() {
        if let d = try? Data(contentsOf: url), let m = try? JSONDecoder().decode([String: BookInfo].self, from: d) { infos = m }
    }
    func save() { if let d = try? JSONEncoder().encode(infos) { try? d.write(to: url, options: .atomic) } }
    func info(_ key: String) -> BookInfo? { infos[key] }
    func set(_ key: String, _ i: BookInfo) { infos[key] = i; save() }

    /// Fetches (or refreshes) details. `local` is text from the downloaded book (first pages / contents) for the AI fallback.
    func load(key: String, title: String, author: String, isbn: String? = nil, language: String = "", gutenbergID: String? = nil,
              base: BookInfo? = nil, local: String = "", localWords: Int? = nil, force: Bool = false) async {
        if !force, let i = infos[key], i.version == 2, Date().timeIntervalSince(i.fetched) < 60 * 60 * 24 * 30 { return }
        guard !loading.contains(key) else { return }
        loading.insert(key)
        defer { loading.remove(key) }
        var info = await BookInfoService.lookup(title: title, author: author, isbn: isbn, language: language, gutenbergID: gutenbergID)
        if let base {
            if info.cover == nil { info.cover = base.cover }
            if info.author.isEmpty { info.author = base.author }
            if info.about.isEmpty && !base.about.isEmpty { info.about = base.about; info.aboutSource = base.aboutSource }
            if info.isbn13.isEmpty { info.isbn13 = base.isbn13 }
            if info.isbn10.isEmpty { info.isbn10 = base.isbn10 }
            if info.pages == nil { info.pages = base.pages }
        }
        if let localWords { info.wordCount = localWords }
        if let old = infos[key], old.edited { info.about = old.about; info.aboutSource = old.aboutSource; info.edited = true }
        infos[key] = info
        save()
        // On-device AI runs silently afterwards: queued, low priority, one book at a time; results fade in when ready.
        guard OnDeviceAI.available else { return }
        let snapshot = info
        Task.detached(priority: .background) {
            await BookInfoStore.aiGate.wait()
            let enriched = await BookInfoService.enrichWithAI(snapshot, title: title, author: author, local: local)
            await BookInfoStore.aiGate.signal()
            await MainActor.run {
                guard var cur = BookInfoStore.shared.infos[key] else { return }
                if !cur.edited, enriched.aiAbout, cur.about.count < 120 { cur.about = enriched.about; cur.aboutSource = enriched.aboutSource; cur.aiAbout = true }
                cur.aiThemes = enriched.aiThemes; cur.aiAuthor = enriched.aiAuthor; cur.aiEra = enriched.aiEra
                cur.aiLanguage = enriched.aiLanguage; cur.aiGenre = enriched.aiGenre
                withAnimation(.easeIn(duration: 0.6)) { BookInfoStore.shared.infos[key] = cur }
                BookInfoStore.shared.save()
            }
        }
    }
    static let aiGate = Gate(1)
}

// MARK: - Sources

enum BookInfoService {
    static func appLanguage() -> String { Locale.preferredLanguages.first.map { String($0.prefix(2)) } ?? "en" }

    static let olLang: [String: String] = ["eng": "en", "ara": "ar", "fre": "fr", "fra": "fr", "ger": "de", "deu": "de", "spa": "es", "ita": "it",
                                           "por": "pt", "rus": "ru", "gre": "el", "ell": "el", "lat": "la", "heb": "he", "jpn": "ja", "chi": "zh",
                                           "zho": "zh", "dut": "nl", "nld": "nl", "pol": "pl", "tur": "tr", "per": "fa", "fas": "fa", "cop": "cop", "syr": "syr"]
    static func languageName(_ code: String) -> String {
        let c = olLang[code.lowercased()] ?? code
        return Locale(identifier: "en").localizedString(forLanguageCode: c) ?? code
    }

    /// Text that would show Islamic content when the user hid it (and the book itself isn't): treated as a wrong match.
    static func allowed(_ text: String, title: String, author: String) -> Bool {
        if ContentFilter.showIslamic { return true }
        if ContentFilter.isIslamic(title + " " + author) { return true }
        return !ContentFilter.isIslamic(text)
    }

    static func lookup(title rawTitle: String, author: String, isbn: String?, language: String, gutenbergID: String?) async -> BookInfo {
        let title = (rawTitle.components(separatedBy: CharacterSet(charactersIn: ":;(")).first ?? rawTitle).trimmingCharacters(in: .whitespaces)
        let firstAuthor = author.split(separator: ",").first.map(String.init) ?? author
        let arabic = TextTools.looksArabic(title) || language.hasPrefix("ar")
        async let ol = openLibrary(title: title, author: firstAuthor, isbn: isbn)
        async let gb = googleBooks(title: title, author: firstAuthor, isbn: isbn)
        async let wp = wikipedia(title: title, author: firstAuthor, lang: arabic ? "ar" : appLanguage())
        async let gd = gutendex(gutenbergID)
        let (o, g, w, gx) = await (ol, gb, wp, gd)

        var i = BookInfo()
        i.title = rawTitle
        i.author = author.isEmpty ? (o?.author ?? g?.author ?? "") : author
        i.queryTitle = rawTitle; i.queryAuthor = author
        // About: Wikipedia (the work's article) > Google Books > Open Library > Gutendex summary
        let abouts: [(String, String)] = [(w?.about ?? "", "Wikipedia"), (g?.about ?? "", "Google Books"), (o?.about ?? "", "Open Library"), (gx?.about ?? "", "Project Gutenberg")]
        if let a = abouts.first(where: { !$0.0.isEmpty && allowed($0.0, title: title, author: author) }) { i.about = a.0; i.aboutSource = a.1 }
        // Year: earliest of first-published / inception values
        let years = [o?.year, w?.year, g?.year].compactMap { $0 }.compactMap { Int($0) }.filter { $0 > 0 && $0 < 2100 }
        if let y = years.min() { i.year = String(y) }
        i.originalLanguage = w?.language ?? o?.language.map(languageName) ?? (language.isEmpty ? "" : languageName(language))
        var subj = (o?.subjects ?? []) + (g?.subjects ?? []) + (gx?.subjects ?? [])
        subj = subj.filter { allowed($0, title: title, author: author) }
        var seen = Set<String>()
        i.subjects = subj.filter { seen.insert($0.lowercased()).inserted }.prefix(10).map { $0 }
        i.pages = o?.pages ?? g?.pages
        i.cover = o?.cover ?? g?.cover ?? w?.cover
        i.isbn13 = o?.isbn13 ?? g?.isbn13 ?? ""
        i.isbn10 = o?.isbn10 ?? g?.isbn10 ?? ""
        if let isbn, !isbn.isEmpty { if isbn.count == 13 && i.isbn13.isEmpty { i.isbn13 = isbn } else if isbn.count == 10 && i.isbn10.isEmpty { i.isbn10 = isbn } }
        if let r = o?.rating, r.1 > 0 { i.ratingAverage = r.0; i.ratingCount = r.1; i.ratingSource = "Open Library" }
        else if let r = g?.rating, r.1 > 0 { i.ratingAverage = r.0; i.ratingCount = r.1; i.ratingSource = "Google Books" }
        i.editionCount = o?.editionCount
        i.editions = o?.editions ?? []
        let dated = i.editions.filter { Int($0.year) != nil }.sorted { Int($0.year)! < Int($1.year)! }
        if let f = dated.first { i.firstEdition = [f.year, f.publisher].filter { !$0.isEmpty }.joined(separator: " · ") }
        if let l = dated.last { i.latestEditionYear = l.year }
        i.editionStatement = i.editions.first(where: { !$0.editionName.isEmpty })?.editionName ?? (g?.edition ?? "")
        i.wikipediaURL = w?.url
        i.olWorkURL = o?.workURL
        var alt: [String: String] = w?.labels ?? [:]
        for e in i.editions where !e.title.isEmpty && !e.language.isEmpty && alt[e.language] == nil { alt[e.language] = e.title }
        i.altTitles = alt
        return i
    }

    struct Partial {
        var author: String?; var about = ""; var year: String?; var language: String?; var subjects: [String] = []; var pages: Int?
        var cover: URL?; var isbn13: String?; var isbn10: String?; var rating: (Double, Int)?; var editionCount: Int?
        var editions: [BookEdition] = []; var edition: String?; var url: URL?; var workURL: URL?; var labels: [String: String] = [:]
    }

    static func str(_ v: Any?) -> String? {
        if let s = v as? String { return s }
        if let d = v as? [String: Any] { return d["value"] as? String }
        return nil
    }

    // Open Library: search → work, ratings, editions
    static func openLibrary(title: String, author: String, isbn: String?) async -> Partial? {
        var q: [String: String] = ["limit": "6", "fields": "key,title,author_name,first_publish_year,language,subject,number_of_pages_median,cover_i,isbn,edition_count,ratings_average,ratings_count"]
        if let isbn, !isbn.isEmpty { q["q"] = "isbn:" + isbn } else { q["title"] = title; if !author.isEmpty { q["author"] = author } }
        guard let obj = try? await Net.json(Net.url("https://openlibrary.org/search.json", q)) as? [String: Any],
              let docs = obj["docs"] as? [[String: Any]] else { return nil }
        let pick = docs.first { d in
            let t = (d["title"] as? String) ?? ""
            let a = ((d["author_name"] as? [String]) ?? []).joined(separator: " ")
            return (isbn != nil && !(isbn ?? "").isEmpty) || (Matching.similar(title, t, threshold: 0.5) && Matching.sameAuthor(author, a))
        }
        guard let d = pick, let key = d["key"] as? String else { return nil }
        var p = Partial()
        p.author = ((d["author_name"] as? [String]) ?? []).prefix(2).joined(separator: ", ")
        if let y = d["first_publish_year"] as? Int { p.year = String(y) }
        p.language = (d["language"] as? [String])?.first
        p.subjects = Array(((d["subject"] as? [String]) ?? []).prefix(8))
        p.pages = d["number_of_pages_median"] as? Int
        if let c = d["cover_i"] as? Int { p.cover = URL(string: "https://covers.openlibrary.org/b/id/\(c)-L.jpg") }
        let isbns = (d["isbn"] as? [String]) ?? []
        p.isbn13 = isbns.first { $0.count == 13 }
        p.isbn10 = isbns.first { $0.count == 10 }
        p.editionCount = d["edition_count"] as? Int
        p.workURL = URL(string: "https://openlibrary.org" + key)
        async let work = try? Net.json(URL(string: "https://openlibrary.org\(key).json")!) as? [String: Any]
        async let ratings = try? Net.json(URL(string: "https://openlibrary.org\(key)/ratings.json")!) as? [String: Any]
        async let eds = try? Net.json(URL(string: "https://openlibrary.org\(key)/editions.json?limit=40")!) as? [String: Any]
        let (w, r, e) = await (work, ratings, eds)
        if let w {
            if let desc = str(w["description"]) { p.about = desc.replacingOccurrences(of: "\\[\\d+\\]|\\(\\[source\\]\\[\\d+\\]\\)|-{3,}.*", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines) }
            if p.subjects.isEmpty { p.subjects = Array(((w["subjects"] as? [String]) ?? []).prefix(8)) }
        }
        if let s = r?["summary"] as? [String: Any], let avg = s["average"] as? Double, let c = s["count"] as? Int, c > 0 { p.rating = (avg, c) }
        else if let avg = d["ratings_average"] as? Double, let c = d["ratings_count"] as? Int, c > 0 { p.rating = (avg, c) }
        for x in (e?["entries"] as? [[String: Any]]) ?? [] {
            let date = (x["publish_date"] as? String) ?? ""
            let year = Formats.matches(date, "(1[0-9]{3}|20[0-9]{2})", group: 1).first ?? ""
            let lang = ((x["languages"] as? [[String: Any]])?.first?["key"] as? String)?.split(separator: "/").last.map(String.init) ?? ""
            p.editions.append(BookEdition(id: (x["key"] as? String) ?? UUID().uuidString, title: (x["title"] as? String) ?? "", year: year,
                                          publisher: ((x["publishers"] as? [String]) ?? []).first ?? "", language: olLang[lang] ?? lang,
                                          isbn13: ((x["isbn_13"] as? [String]) ?? []).first ?? "", isbn10: ((x["isbn_10"] as? [String]) ?? []).first ?? "",
                                          editionName: (x["edition_name"] as? String) ?? ""))
        }
        p.editions.sort { (Int($0.year) ?? 9999) < (Int($1.year) ?? 9999) }
        if p.isbn13 == nil { p.isbn13 = p.editions.first { !$0.isbn13.isEmpty }?.isbn13 }
        if p.isbn10 == nil { p.isbn10 = p.editions.first { !$0.isbn10.isEmpty }?.isbn10 }
        return p
    }

    static func googleBooks(title: String, author: String, isbn: String?) async -> Partial? {
        var q = "intitle:\"\(title)\""
        if !author.isEmpty { q += " inauthor:\(author)" }
        if let isbn, !isbn.isEmpty { q = "isbn:" + isbn }
        guard let obj = try? await Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", ["q": q, "maxResults": "5"])) as? [String: Any],
              let items = obj["items"] as? [[String: Any]] else { return nil }
        guard let v = items.compactMap({ $0["volumeInfo"] as? [String: Any] }).first(where: { v in
            (isbn != nil && !(isbn ?? "").isEmpty) || (Matching.similar(title, (v["title"] as? String) ?? "", threshold: 0.5)
                                                     && Matching.sameAuthor(author, ((v["authors"] as? [String]) ?? []).joined(separator: " ")))
        }) else { return nil }
        var p = Partial()
        p.author = ((v["authors"] as? [String]) ?? []).joined(separator: ", ")
        p.about = TextTools.plain((v["description"] as? String) ?? "")
        p.year = (v["publishedDate"] as? String).map { String($0.prefix(4)) }
        p.language = v["language"] as? String
        p.subjects = (v["categories"] as? [String]) ?? []
        p.pages = v["pageCount"] as? Int
        if let img = (v["imageLinks"] as? [String: Any]).flatMap({ ($0["thumbnail"] ?? $0["smallThumbnail"]) as? String }) {
            p.cover = URL(string: img.replacingOccurrences(of: "http://", with: "https://"))
        }
        for id in (v["industryIdentifiers"] as? [[String: Any]]) ?? [] {
            if (id["type"] as? String) == "ISBN_13" { p.isbn13 = id["identifier"] as? String }
            if (id["type"] as? String) == "ISBN_10" { p.isbn10 = id["identifier"] as? String }
        }
        if let a = v["averageRating"] as? Double, let c = v["ratingsCount"] as? Int, c > 0 { p.rating = (a, c) }
        return p
    }

    /// Wikipedia summary of the work's article (only when it is about a written work), plus Wikidata labels, date and language.
    static func wikipedia(title: String, author: String, lang: String) async -> Partial? {
        for l in lang == "en" ? ["en"] : [lang, "en"] {
            let u = Net.url("https://\(l).wikipedia.org/w/api.php", ["action": "query", "list": "search", "srsearch": title + " " + author, "srlimit": "4", "format": "json", "utf8": "1"])
            guard let obj = try? await Net.json(u) as? [String: Any], let hits = (obj["query"] as? [String: Any])?["search"] as? [[String: Any]] else { continue }
            for h in hits.prefix(3) {
                guard let t = h["title"] as? String, Matching.similar(title, t, threshold: 0.5) else { continue }
                let enc = t.replacingOccurrences(of: " ", with: "_").addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? t
                guard let s = try? await Net.json(URL(string: "https://\(l).wikipedia.org/api/rest_v1/page/summary/\(enc)")!) as? [String: Any] else { continue }
                let desc = ((s["description"] as? String) ?? "").lowercased()
                var p = Partial()
                p.about = (s["extract"] as? String) ?? ""
                if let th = (s["thumbnail"] as? [String: Any])?["source"] as? String { p.cover = URL(string: th) }
                p.url = ((s["content_urls"] as? [String: Any])?["mobile"] as? [String: Any]).flatMap { $0["page"] as? String }.flatMap(URL.init(string:))
                var isWork = ["book", "novel", "poem", "play", "treatise", "work", "epic", "essay", "chronicle", "collection", "text", "gospel",
                              "كتاب", "رواية", "قصيدة", "مسرحية", "ملحمة", "ديوان", "مخطوط"].contains { desc.contains($0) }
                if let q = s["wikibase_item"] as? String, let wd = await wikidata(q) {
                    p.labels = wd.labels
                    if wd.isWork { isWork = true }
                    p.year = wd.year
                    p.language = wd.language
                }
                if isWork { return p }
            }
        }
        return nil
    }

    struct WD { var labels: [String: String]; var year: String?; var language: String?; var isWork: Bool }

    static func wikidata(_ q: String) async -> WD? {
        let u = Net.url("https://www.wikidata.org/w/api.php", ["action": "wbgetentities", "ids": q, "props": "labels|claims", "format": "json"])
        guard let obj = try? await Net.json(u) as? [String: Any], let e = (obj["entities"] as? [String: Any])?[q] as? [String: Any] else { return nil }
        var labels: [String: String] = [:]
        for (k, v) in (e["labels"] as? [String: Any]) ?? [:] { if let s = (v as? [String: Any])?["value"] as? String, k.count <= 3 { labels[k] = s } }
        let claims = (e["claims"] as? [String: Any]) ?? [:]
        func values(_ p: String) -> [[String: Any]] {
            ((claims[p] as? [[String: Any]]) ?? []).compactMap { (($0["mainsnak"] as? [String: Any])?["datavalue"] as? [String: Any])?["value"] as? [String: Any] }
        }
        let year = (values("P577") + values("P571")).compactMap { $0["time"] as? String }.compactMap { Formats.matches($0, "^[+-]0*([0-9]{1,4})-", group: 1).first }.first
        var language: String?
        if let lq = values("P407").first?["id"] as? String {
            let lu = Net.url("https://www.wikidata.org/w/api.php", ["action": "wbgetentities", "ids": lq, "props": "labels", "languages": "en", "format": "json"])
            if let lo = try? await Net.json(lu) as? [String: Any], let le = (lo["entities"] as? [String: Any])?[lq] as? [String: Any] {
                language = (((le["labels"] as? [String: Any])?["en"] as? [String: Any])?["value"] as? String)?.capitalized
            }
        }
        return WD(labels: labels, year: year, language: language, isWork: claims["P50"] != nil || claims["P577"] != nil || claims["P407"] != nil)
    }

    static func gutendex(_ id: String?) async -> Partial? {
        guard let id, let u = URL(string: "https://gutendex.com/books/\(id)"), let d = try? await Net.json(u) as? [String: Any] else { return nil }
        var p = Partial()
        p.about = ((d["summaries"] as? [String]) ?? []).first?.replacingOccurrences(of: "(This is an automatically generated summary.)", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        p.subjects = Array(((d["subjects"] as? [String]) ?? []).prefix(6))
        return p
    }

    // MARK: Local file metadata (PDF info dictionary, first-page cover)

    struct LocalMeta { var title = ""; var author = ""; var subject = ""; var cover: URL?; var isbn: String? }

    static func pdfMeta(file: URL, coverOut: URL) -> LocalMeta {
        var m = LocalMeta()
        guard let d = PDFDocument(url: file), !d.isLocked else { return m }
        let a = d.documentAttributes ?? [:]
        m.title = (a[PDFDocumentAttribute.titleAttribute] as? String) ?? ""
        m.author = (a[PDFDocumentAttribute.authorAttribute] as? String) ?? ""
        m.subject = (a[PDFDocumentAttribute.subjectAttribute] as? String) ?? ""
        if let pg = d.page(at: 0) {
            let img = pg.thumbnail(of: CGSize(width: 500, height: 750), for: .mediaBox)
            if let j = img.jpegData(compressionQuality: 0.8) { try? j.write(to: coverOut); m.cover = coverOut }
            let first = (0..<min(3, d.pageCount)).compactMap { d.page(at: $0)?.string }.joined(separator: " ")
            m.isbn = Formats.matches(first, "ISBN[-: ]*((?:97[89][- ]?)?[0-9][-0-9 ]{8,15}[0-9Xx])", group: 1).first
                .map { $0.uppercased().filter { $0.isNumber || $0 == "X" } }.flatMap { [10, 13].contains($0.count) ? $0 : nil }
        }
        return m
    }

    // MARK: On-device AI fallback (only from the book's own text and the fetched descriptions)

    static func enrichWithAI(_ info: BookInfo, title: String, author: String, local: String) async -> BookInfo {
        guard OnDeviceAI.available else { return info }
        let weak = info.about.count < 120 || info.author.isEmpty || info.year.isEmpty || info.originalLanguage.isEmpty
        guard weak else { return info }
        var material = ""
        if !info.about.isEmpty { material += "Description (\(info.aboutSource)): \(info.about)\n\n" }
        if !info.subjects.isEmpty { material += "Subjects: \(info.subjects.joined(separator: ", "))\n\n" }
        if !local.isEmpty { material += "Opening pages and contents of the book:\n\(String(local.prefix(6000)))" }
        guard material.count > 200 else { return info }
        let arabic = TextTools.looksArabic(title + String(local.prefix(400)))
        let ins = """
        You describe a book using ONLY the material given. Never invent facts, links, ratings or sales. If something is not in the material, write "unknown".
        Reply in \(arabic ? "Arabic" : "English") with exactly these lines:
        ABOUT: 2-4 sentences on what the book is about
        THEMES: 3-6 key themes, comma separated
        AUTHOR: the likely author
        ERA: the likely period it was written
        LANGUAGE: the language it was written in
        GENRE: the genre
        """
        guard let r = try? await OnDeviceAI.respond(instructions: ins, prompt: "Title: \(title)\nAuthor (as given): \(author)\n\n\(material)") else { return info }
        var i = info
        func line(_ k: String) -> String {
            let v = Formats.matches(r, "(?m)^\\s*\(k)\\s*:\\s*(.+)$", group: 1).first?.trimmingCharacters(in: .whitespaces) ?? ""
            return v.lowercased().hasPrefix("unknown") || v == "غير معروف" ? "" : v
        }
        let about = line("ABOUT")
        if i.about.count < 120 && !about.isEmpty { i.about = about; i.aboutSource = "On-device AI"; i.aiAbout = true }
        i.aiThemes = line("THEMES")
        i.aiAuthor = i.author.isEmpty ? line("AUTHOR") : ""
        i.aiEra = i.year.isEmpty ? line("ERA") : ""
        i.aiLanguage = i.originalLanguage.isEmpty ? line("LANGUAGE") : ""
        i.aiGenre = line("GENRE")
        return i
    }
}

// MARK: - ISBN helpers

enum ISBN {
    static func clean(_ s: String) -> String { s.uppercased().filter { $0.isNumber || $0 == "X" } }
    static func looksLike(_ s: String) -> Bool {
        let c = clean(s)
        let digitsOnly = s.trimmingCharacters(in: .whitespaces).allSatisfy { $0.isNumber || $0 == "-" || $0 == " " || $0 == "X" || $0 == "x" }
        return digitsOnly && (c.count == 10 || c.count == 13)
    }
    /// Title and author for an ISBN (Open Library, then Google Books).
    static func resolve(_ isbn: String) async -> (String, String)? {
        let i = clean(isbn)
        if let o = try? await Net.json(Net.url("https://openlibrary.org/search.json", ["q": "isbn:" + i, "fields": "title,author_name", "limit": "1"])) as? [String: Any],
           let d = (o["docs"] as? [[String: Any]])?.first, let t = d["title"] as? String {
            return (t, ((d["author_name"] as? [String]) ?? []).first ?? "")
        }
        if let g = try? await Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", ["q": "isbn:" + i])) as? [String: Any],
           let v = ((g["items"] as? [[String: Any]])?.first)?["volumeInfo"] as? [String: Any], let t = v["title"] as? String {
            return (t, ((v["authors"] as? [String]) ?? []).first ?? "")
        }
        return nil
    }
}
