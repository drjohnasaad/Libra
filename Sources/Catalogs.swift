import Foundation

/// Free, legal, no-API-key catalogs only. No LibGen, Anna's Archive, Z-Library or any other pirate site.
enum Catalogs {

    // MARK: Project Gutenberg (Gutendex, with Gutenberg's own OPDS search as fallback)

    static func gutenberg(search: String = "", topic: String = "", languages: String = "") async -> [CatalogBook] {
        var q: [String: String] = [:]
        if !search.isEmpty { q["search"] = search }
        if !topic.isEmpty { q["topic"] = topic }
        if !languages.isEmpty { q["languages"] = languages }
        else if !LangFilter.active.isEmpty { q["languages"] = LangFilter.active.filter { $0.count == 2 }.sorted().joined(separator: ",") }
        if let obj = try? await Net.json(Net.url("https://gutendex.com/books", q)) as? [String: Any],
           let results = obj["results"] as? [[String: Any]], !results.isEmpty {
            return results.compactMap(gutendexBook)
        }
        // Fallback: gutenberg.org OPDS search
        var query = search
        if query.isEmpty { query = topic }
        let u = query.isEmpty ? URL(string: "https://www.gutenberg.org/ebooks/search.opds/?sort_order=downloads")!
                              : Net.url("https://www.gutenberg.org/ebooks/search.opds/", ["query": query + (languages == "ar" ? " l.ar" : "")])
        guard let d = try? await Net.data(u) else { return [] }
        return AtomParser.parse(d).entries.compactMap { e -> CatalogBook? in
            guard let r = e.id.range(of: "ebooks/(\\d+)\\.opds", options: .regularExpression) else { return nil }
            let num = e.id[r].filter(\.isNumber)
            return pgBook(id: String(num), title: e.title, author: e.summary, language: languages, subjects: [])
        }
    }

    private static func pgBook(id: String, title: String, author: String, language: String, subjects: [String]) -> CatalogBook {
        CatalogBook(id: "pg-\(id)", title: title, author: author, source: .gutenberg,
                    coverURL: URL(string: "https://www.gutenberg.org/cache/epub/\(id)/pg\(id).cover.medium.jpg"),
                    language: language, subjects: subjects, license: "Public domain in the USA (Project Gutenberg)",
                    pageURL: URL(string: "https://www.gutenberg.org/ebooks/\(id)"),
                    files: [BookFile(url: URL(string: "https://www.gutenberg.org/ebooks/\(id).epub3.images")!, format: "epub"),
                            BookFile(url: URL(string: "https://www.gutenberg.org/ebooks/\(id).txt.utf-8")!, format: "txt")])
    }

    private static func gutendexBook(_ r: [String: Any]) -> CatalogBook? {
        guard let id = r["id"] as? Int, let title = r["title"] as? String else { return nil }
        if (r["copyright"] as? Bool) == true { return nil }
        let authors = (r["authors"] as? [[String: Any]])?.compactMap { $0["name"] as? String } ?? []
        let subjects = ((r["subjects"] as? [String]) ?? []) + ((r["bookshelves"] as? [String]) ?? [])
        let langs = (r["languages"] as? [String]) ?? []
        var b = pgBook(id: String(id), title: title, author: authors.joined(separator: ", "), language: langs.first ?? "", subjects: subjects)
        if let f = r["formats"] as? [String: String] {
            if let c = f["image/jpeg"], let u = URL(string: c) { b.coverURL = u }
            var files: [BookFile] = []
            if let e = f["application/epub+zip"], let u = URL(string: e) { files.append(BookFile(url: u, format: "epub")) }
            if let h = f.first(where: { $0.key.hasPrefix("text/html") })?.value, let u = URL(string: h) { files.append(BookFile(url: u, format: "html")) }
            if let t = f.first(where: { $0.key.hasPrefix("text/plain") })?.value, let u = URL(string: t) { files.append(BookFile(url: u, format: "txt")) }
            if !files.isEmpty { b.files = files }
        }
        return b
    }

    // MARK: Standard Ebooks (public Atom feed + catalog search page)

    static func standardEbooksNew() async -> [CatalogBook] {
        guard let d = try? await Net.data(URL(string: "https://standardebooks.org/feeds/atom/new-releases")!) else { return [] }
        return AtomParser.parse(d).entries.compactMap { e in
            guard let page = URL(string: e.id) else { return nil }
            var b = seBook(page: page, title: e.title, author: e.author)
            b.summary = e.summary
            b.subjects = e.categories
            if let t = e.thumbnail, let u = URL(string: t) { b.coverURL = u }
            return b
        }
    }

    static func standardEbooks(search: String) async -> [CatalogBook] {
        guard let html = try? await Net.text(Net.url("https://standardebooks.org/ebooks", ["query": search, "per-page": "24"])) else { return [] }
        var seen = Set<String>(), out: [CatalogBook] = []
        let re = try! NSRegularExpression(pattern: "href=\"/ebooks/([a-z0-9-]+/[a-z0-9/-]+)\"")
        let ns = html as NSString
        for m in re.matches(in: html, range: NSRange(location: 0, length: ns.length)) {
            let path = ns.substring(with: m.range(at: 1))
            guard path.split(separator: "/").count >= 2, !path.contains("downloads"), !path.hasSuffix("/text"), seen.insert(path).inserted,
                  let page = URL(string: "https://standardebooks.org/ebooks/" + path) else { continue }
            let parts = path.split(separator: "/").map(String.init)
            func nice(_ s: String) -> String { s.split(separator: "-").map { $0.prefix(1).uppercased() + $0.dropFirst() }.joined(separator: " ") }
            out.append(seBook(page: page, title: nice(parts[1]), author: nice(parts[0])))
        }
        return out
    }

    private static func seBook(page: URL, title: String, author: String) -> CatalogBook {
        let path = page.path.replacingOccurrences(of: "/ebooks/", with: "")
        let file = path.replacingOccurrences(of: "/", with: "_")
        return CatalogBook(id: "se-" + path, title: title, author: author, source: .standardEbooks,
                           coverURL: page.appendingPathComponent("downloads/cover-thumbnail.jpg"), language: "en",
                           license: "Public domain (CC0 1.0), Standard Ebooks", pageURL: page,
                           files: [BookFile(url: page.appendingPathComponent("text/single-page"), format: "html"),
                                   BookFile(url: page.appendingPathComponent("downloads/\(file).epub"), format: "epub")])
    }

    // MARK: Open Library (only works with a public, downloadable Internet Archive scan)

    static func openLibrary(search: String) async -> [CatalogBook] {
        let u = Net.url("https://openlibrary.org/search.json", ["q": search, "ebook_access": "public", "has_fulltext": "true", "limit": "20",
                                                                "fields": "key,title,author_name,cover_i,ia,language,subject"])
        guard let obj = try? await Net.json(u) as? [String: Any], let docs = obj["docs"] as? [[String: Any]] else { return [] }
        return docs.compactMap { d in
            guard let title = d["title"] as? String, let ia = d["ia"] as? [String], !ia.isEmpty, let key = d["key"] as? String else { return nil }
            var b = CatalogBook(id: "ol-" + key, title: title, author: ((d["author_name"] as? [String]) ?? []).prefix(2).joined(separator: ", "),
                                source: .openLibrary, language: ((d["language"] as? [String])?.first) ?? "",
                                subjects: Array(((d["subject"] as? [String]) ?? []).prefix(6)),
                                license: "Public domain / open access scan (Internet Archive)", pageURL: URL(string: "https://openlibrary.org" + key))
            if let c = d["cover_i"] as? Int { b.coverURL = URL(string: "https://covers.openlibrary.org/b/id/\(c)-M.jpg") }
            b.iaIdentifier = ia.filter { !$0.hasPrefix("bwb_") }.prefix(6).joined(separator: ",")
            if b.iaIdentifier?.isEmpty ?? true { return nil }
            return b
        }
    }

    // MARK: Internet Archive (public-domain by date, or an open licence; lending-only collections excluded)

    static let iaOpenFilter = "mediatype:texts AND -collection:(inlibrary OR printdisabled OR lendinglibrary) AND (licenseurl:* OR date:[0001-01-01 TO 1928-12-31])"
    static let arabicChristianQuery = "language:(ara OR Arabic) AND subject:(Christian OR Christianity OR Coptic OR Bible OR Church OR قبطي OR مسيحي OR المسيحية OR الكنيسة OR الكتاب المقدس)"

    static func internetArchive(query: String, rows: Int = 30) async -> [CatalogBook] {
        let q = "(\(query)) AND \(iaOpenFilter)"
        var c = URLComponents(string: "https://archive.org/advancedsearch.php")!
        c.queryItems = [URLQueryItem(name: "q", value: q), URLQueryItem(name: "rows", value: String(rows)), URLQueryItem(name: "output", value: "json"),
                        URLQueryItem(name: "sort[]", value: "downloads desc")]
            + ["identifier", "title", "creator", "language", "subject", "licenseurl", "date"].map { URLQueryItem(name: "fl[]", value: $0) }
        guard let u = c.url, let obj = try? await Net.json(u) as? [String: Any], let resp = obj["response"] as? [String: Any],
              let docs = resp["docs"] as? [[String: Any]] else { return [] }
        func strs(_ v: Any?) -> [String] { (v as? [String]) ?? ((v as? String).map { [$0] } ?? []) }
        return docs.compactMap { d in
            guard let id = d["identifier"] as? String else { return nil }
            let lic = (d["licenseurl"] as? String).map { "Open licence: " + $0 } ?? "Public domain (published before 1929)"
            let lang = strs(d["language"]).first ?? ""
            var b = CatalogBook(id: "ia-" + id, title: strs(d["title"]).first ?? id, author: strs(d["creator"]).prefix(2).joined(separator: ", "),
                                source: .internetArchive, coverURL: URL(string: "https://archive.org/services/img/" + id),
                                language: (lang.lowercased().hasPrefix("ar")) ? "ar" : lang, subjects: Array(strs(d["subject"]).prefix(8)),
                                license: lic, pageURL: URL(string: "https://archive.org/details/" + id))
            b.iaIdentifier = id
            return b
        }
    }

    /// Picks an open, downloadable file of an Internet Archive item. Returns nil for lending-only / restricted items.
    static func resolveIA(_ identifiers: String) async -> BookFile? {
        for id in identifiers.split(separator: ",").map(String.init) {
            guard let obj = try? await Net.json(URL(string: "https://archive.org/metadata/\(id)")!) as? [String: Any] else { continue }
            let meta = obj["metadata"] as? [String: Any] ?? [:]
            if (meta["access-restricted-item"] as? String) == "true" || (obj["is_dark"] as? Bool) == true { continue }
            let files = obj["files"] as? [[String: Any]] ?? []
            func find(_ test: (String, String) -> Bool) -> String? {
                files.first { f in
                    let n = (f["name"] as? String) ?? "", fmt = (f["format"] as? String) ?? ""
                    return (f["private"] as? String) != "true" && test(n.lowercased(), fmt)
                }?["name"] as? String
            }
            let picks: [(String, (String, String) -> Bool)] = [
                ("epub", { n, _ in n.hasSuffix(".epub") }),
                ("pdf", { n, f in n.hasSuffix(".pdf") && (f.contains("Text PDF") || f == "PDF") }),
                ("pdf", { n, _ in n.hasSuffix(".pdf") }),
                ("txt", { n, _ in n.hasSuffix("_djvu.txt") }),
                ("txt", { n, _ in n.hasSuffix(".txt") }),
            ]
            for (fmt, test) in picks {
                if let name = find(test), let enc = name.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed),
                   let u = URL(string: "https://archive.org/download/\(id)/\(enc)") { return BookFile(url: u, format: fmt) }
            }
        }
        return nil
    }

    // MARK: DOAB and OAPEN (DSpace REST, open-access academic books)

    static func dspace(base: String, source: BookSource, search: String) async -> [CatalogBook] {
        guard let arr = try? await Net.json(Net.url(base + "/rest/search", ["query": search, "expand": "metadata,bitstreams", "limit": "20"])) as? [[String: Any]] else { return [] }
        return arr.compactMap { item in
            let meta = (item["metadata"] as? [[String: Any]]) ?? []
            func m(_ k: String) -> [String] { meta.filter { ($0["key"] as? String) == k }.compactMap { $0["value"] as? String } }
            let title = m("dc.title").first ?? (item["name"] as? String) ?? ""
            guard !title.isEmpty else { return nil }
            var files: [BookFile] = []
            var cover: URL?
            for bs in (item["bitstreams"] as? [[String: Any]]) ?? [] {
                guard let link = bs["retrieveLink"] as? String, let u = URL(string: base + link) else { continue }
                let mime = (bs["mimeType"] as? String) ?? "", bundle = (bs["bundleName"] as? String) ?? ""
                if bundle == "THUMBNAIL" || mime.hasPrefix("image/") { cover = cover ?? u; continue }
                if mime == "application/pdf" { files.append(BookFile(url: u, format: "pdf")) }
                if mime == "application/epub+zip" { files.insert(BookFile(url: u, format: "epub"), at: 0) }
            }
            if files.isEmpty, let d = m("oapen.identifier.downloadUrl").first, let u = URL(string: d) { files.append(BookFile(url: u, format: "pdf")) }
            guard !files.isEmpty else { return nil }
            let handle = (item["handle"] as? String) ?? title
            return CatalogBook(id: "\(source.rawValue)-\(handle)", title: title, author: (m("dc.contributor.author") + m("dc.contributor.editor")).prefix(2).joined(separator: ", "),
                               source: source, coverURL: cover, language: m("dc.language").first ?? "", subjects: Array(m("dc.subject.other").prefix(6)),
                               summary: m("dc.description.abstract").first ?? "", license: m("dc.rights").first ?? "Open access",
                               pageURL: URL(string: base + "/handle/" + handle), files: files)
        }
    }

    // MARK: Wikisource (English and Arabic)

    static func wikisource(search: String, arabic: Bool) async -> [CatalogBook] {
        await wikisource(search: search, host: arabic ? "ar" : "en")
    }

    static func wikisource(search: String, host: String, limit: Int = 20) async -> [CatalogBook] {
        let u = Net.url("https://\(host).wikisource.org/w/api.php", ["action": "query", "list": "search", "srsearch": search, "srnamespace": "0",
                                                                    "srlimit": String(limit), "format": "json"])
        guard let obj = try? await Net.json(u) as? [String: Any], let q = obj["query"] as? [String: Any],
              let hits = q["search"] as? [[String: Any]] else { return [] }
        return hits.compactMap { h in
            guard let t = h["title"] as? String else { return nil }
            var b = wikisourceBook(t, host: host)
            b.summary = TextTools.plain((h["snippet"] as? String) ?? "")
            return b
        }
    }

    static func wikisourceBook(_ title: String, arabic: Bool, author: String = "", label: String = "") -> CatalogBook {
        wikisourceBook(title, host: arabic ? "ar" : "en", author: author, label: label)
    }

    static func wikisourceBook(_ title: String, host: String, author: String = "", label: String = "") -> CatalogBook {
        let enc = title.replacingOccurrences(of: " ", with: "_").addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? title
        let page = URL(string: "https://\(host).wikisource.org/wiki/\(enc)")!
        var b = CatalogBook(id: "ws-\(host)-\(title)", title: label.isEmpty ? title.replacingOccurrences(of: "/", with: " · ") : label,
                            author: author, source: host == "ar" ? .wikisourceAr : (host == "en" ? .wikisourceEn : .wikisourceOther), language: host,
                            license: "Public domain text on Wikisource", pageURL: page, files: [BookFile(url: page, format: "wikisource")])
        b.wikisourceTitle = title
        return b
    }

    // MARK: User OPDS catalogs

    static func opds(_ url: URL, search: String = "") async -> [CatalogBook] {
        guard let d = try? await Net.data(url) else { return [] }
        var feed = AtomParser.parse(d)
        if !search.isEmpty, let tpl = feed.feedLinks.first(where: { $0.rel == "search" && $0.href.contains("{searchTerms}") }),
           let q = search.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
           let su = URL(string: tpl.href.replacingOccurrences(of: "{searchTerms}", with: q), relativeTo: url),
           let sd = try? await Net.data(su.absoluteURL) {
            feed = AtomParser.parse(sd)
        }
        let books = feed.entries.compactMap { e -> CatalogBook? in
            var files: [BookFile] = []
            var cover: URL?
            for l in e.links {
                guard let u = URL(string: l.href, relativeTo: url)?.absoluteURL else { continue }
                if l.rel.contains("image") { if cover == nil || l.rel.hasSuffix("thumbnail") { cover = u } ; continue }
                guard l.rel.contains("acquisition") else { continue }
                if let f = Formats.format(forMime: l.type) { files.append(BookFile(url: u, format: f)) }
            }
            guard !files.isEmpty else { return nil }
            return CatalogBook(id: "opds-" + (e.id.isEmpty ? e.title : e.id), title: e.title, author: e.author, source: .opds, coverURL: cover,
                               language: e.language, subjects: e.categories, summary: e.summary, license: e.rights, pageURL: url, files: files)
        }
        if search.isEmpty || feed.feedLinks.contains(where: { $0.rel == "search" }) { return books }
        let n = TextTools.normalize(search)
        return books.filter { TextTools.normalize($0.title + " " + $0.author).contains(n) }
    }

    // MARK: Federated search

    struct SearchGroup: Identifiable { let id: String; let source: String; let books: [CatalogBook] }

    static func searchAll(_ q: String, opdsCatalogs: [URL]) async -> [SearchGroup] {
        let arabic = TextTools.looksArabic(q)
        return await withTaskGroup(of: SearchGroup.self) { g in
            g.addTask { SearchGroup(id: "pg", source: "Project Gutenberg", books: await gutenberg(search: q)) }
            if !arabic { g.addTask { SearchGroup(id: "se", source: "Standard Ebooks", books: await standardEbooks(search: q)) } }
            g.addTask { SearchGroup(id: "ol", source: "Open Library", books: await openLibrary(search: q)) }
            g.addTask { SearchGroup(id: "ia", source: "Internet Archive", books: await internetArchive(query: iaQuote(q))) }
            g.addTask { SearchGroup(id: "wsar", source: "ويكي مصدر (Arabic Wikisource)", books: await wikisource(search: q, arabic: true)) }
            if !arabic { g.addTask { SearchGroup(id: "wsen", source: "Wikisource", books: await wikisource(search: q, arabic: false)) } }
            g.addTask { SearchGroup(id: "oapen", source: "OAPEN", books: await dspace(base: "https://library.oapen.org", source: .oapen, search: q)) }
            g.addTask { SearchGroup(id: "doab", source: "DOAB", books: await dspace(base: "https://directory.doabooks.org", source: .doab, search: q)) }
            for (i, u) in opdsCatalogs.enumerated() {
                g.addTask { SearchGroup(id: "opds\(i)", source: u.host ?? "OPDS", books: await opds(u, search: q)) }
            }
            var out: [SearchGroup] = []
            for await r in g {
                let kept = r.books.filter { !ContentFilter.hides($0) }
                if !kept.isEmpty { out.append(SearchGroup(id: r.id, source: r.source, books: kept)) }
            }
            let order = ["wsar", "pg", "se", "ol", "ia", "wsen", "oapen", "doab"]
            return out.sorted { (order.firstIndex(of: $0.id) ?? 99) < (order.firstIndex(of: $1.id) ?? 99) }
        }
    }

    static func iaQuote(_ q: String) -> String {
        let clean = q.replacingOccurrences(of: "\"", with: " ").trimmingCharacters(in: .whitespaces)
        return "title:(\(clean)) OR creator:(\(clean)) OR subject:(\(clean))"
    }
}

// MARK: - Discover shelves

struct Shelf: Identifiable {
    let id: String
    let title: String
    let load: () async -> [CatalogBook]
}

enum Shelves {
    static let vanDyck = Catalogs.wikisourceBook("الكتاب المقدس", arabic: true, author: "ترجمة فان دايك (1865) · ويكي مصدر",
                                                 label: "الكتاب المقدس (ترجمة فان دايك)")
    static let arabicChristianCurated: [CatalogBook] = [vanDyck] + [
        ("إنجيل متى", "إنجيل متى"), ("إنجيل مرقس", "إنجيل مرقس"), ("إنجيل لوقا", "إنجيل لوقا"), ("إنجيل يوحنا", "إنجيل يوحنا"),
        ("سفر المزامير", "سفر المزامير"), ("سفر التكوين", "سفر التكوين"), ("سفر الأمثال", "سفر الأمثال"),
        ("رسالة بولس الرسول إلى أهل رومية", "رسالة رومية"),
    ].map { Catalogs.wikisourceBook($0.0, arabic: true, author: "فان دايك · ويكي مصدر", label: $0.1) }

    static let arabicClassicsCurated: [CatalogBook] = ["كليلة ودمنة", "ألف ليلة وليلة", "رسالة الغفران", "النظرات", "مقدمة ابن خلدون"]
        .map { Catalogs.wikisourceBook($0, arabic: true, author: "ويكي مصدر") }

    static var all: [Shelf] {
        [
            Shelf(id: "popular", title: "Popular") { await Catalogs.gutenberg() },
            Shelf(id: "se", title: "New on Standard Ebooks") { await Catalogs.standardEbooksNew() },
            Shelf(id: "classics", title: "Classics") { await Catalogs.gutenberg(topic: "literature") },
            Shelf(id: "arabic", title: "Arabic books · كتب عربية") {
                let a = await Catalogs.gutenberg(languages: "ar")
                let b = await Catalogs.internetArchive(query: "language:(ara OR Arabic) AND -subject:(Christian OR Coptic OR Bible)", rows: 24)
                return arabicClassicsCurated + a + b
            },
            Shelf(id: "arChristian", title: "Arabic Christian books · مكتبة مسيحية عربية") {
                arabicChristianCurated + (await Catalogs.internetArchive(query: Catalogs.arabicChristianQuery, rows: 12))
            },
            Shelf(id: "copticHistory", title: "تاريخ الكنيسة القبطية · Coptic History") { await Catalogs.copticHistory() },
            Shelf(id: "iaArChristian", title: "Internet Archive · كتب مسيحية عربية") {
                await Catalogs.internetArchive(query: Catalogs.arabicChristianQuery, rows: 40)
            },
            Shelf(id: "christian", title: "Christian & spiritual") { await Catalogs.gutenberg(topic: "christian") },
            Shelf(id: "children", title: "Children's") { await Catalogs.gutenberg(topic: "children") },
            Shelf(id: "science", title: "Science") { await Catalogs.gutenberg(topic: "science") },
            Shelf(id: "openaccess", title: "Open access (OAPEN)") { await Catalogs.dspace(base: "https://library.oapen.org", source: .oapen, search: "history") },
        ]
    }

    static let subjects = ["History", "Philosophy", "Poetry", "Adventure", "Mystery", "Romance", "Theology", "Psychology", "Travel", "Drama", "Coptic", "تاريخ", "شعر"]
}
