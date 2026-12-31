import Foundation

/// 1.1: world libraries (keyless APIs only), streamed catalog sources, and the Coptic History shelf.
extension Catalogs {

    // MARK: Library of Congress (loc.gov JSON; only digitized items with an online PDF, not access-restricted)

    static func loc(search: String, worldDigitalLibrary: Bool = false, rows: Int = 20) async -> [CatalogBook] {
        let base = worldDigitalLibrary ? "https://www.loc.gov/collections/world-digital-library/" : "https://www.loc.gov/books/"
        var q = ["q": search, "fo": "json", "c": String(rows)]
        if !worldDigitalLibrary { q["fa"] = "online-format:pdf" }
        guard let obj = try? await Net.json(Net.url(base, q)) as? [String: Any], let results = obj["results"] as? [[String: Any]] else { return [] }
        func strs(_ v: Any?) -> [String] { (v as? [String]) ?? ((v as? String).map { [$0] } ?? []) }
        return results.compactMap { r in
            guard let id = r["id"] as? String, var title = r["title"] as? String else { return nil }
            if (r["access_restricted"] as? Bool) == true { return nil }
            title = title.trimmingCharacters(in: CharacterSet(charactersIn: " ,./;:"))
            let res = (r["resources"] as? [[String: Any]]) ?? []
            var files: [BookFile] = []
            for x in res { if let p = x["pdf"] as? String, let u = URL(string: p) { files.append(BookFile(url: u, format: "pdf")) } }
            let lang = strs(r["language"]).first?.lowercased() ?? ""
            let author = strs(r["contributor"]).prefix(2).map { $0.capitalized }.joined(separator: ", ")
            var b = CatalogBook(id: "loc-" + id, title: title, author: author, source: worldDigitalLibrary ? .wdl : .loc,
                                coverURL: strs(r["image_url"]).first.flatMap { URL(string: $0.hasPrefix("//") ? "https:" + $0 : $0) },
                                language: lang.hasPrefix("arab") ? "ar" : lang, subjects: Array(strs(r["subject"]).prefix(6)),
                                summary: strs(r["description"]).first ?? "", license: "Library of Congress digital collection (no known restrictions on online items)",
                                pageURL: URL(string: id.replacingOccurrences(of: "http://", with: "https://")), files: files)
            if files.isEmpty { b.readOnlineURL = b.pageURL }
            return b
        }
    }

    // MARK: HathiTrust Bibliographic API (by ISBN / OCLC). Full-view items open online (HathiTrust PDFs need a member login).

    static func hathi(isbn: String? = nil, oclc: String? = nil) async -> [CatalogBook] {
        let key: String
        if let isbn, !isbn.isEmpty { key = "isbn/" + isbn } else if let oclc, !oclc.isEmpty { key = "oclc/" + oclc } else { return [] }
        guard let u = URL(string: "https://catalog.hathitrust.org/api/volumes/brief/\(key).json"),
              let obj = try? await Net.json(u) as? [String: Any] else { return [] }
        let records = obj["records"] as? [String: [String: Any]] ?? [:]
        let items = obj["items"] as? [[String: Any]] ?? []
        return items.compactMap { it in
            guard let url = (it["itemURL"] as? String).flatMap(URL.init(string:)) else { return nil }
            let rights = (it["rightsCode"] as? String) ?? ""
            let full = rights.hasPrefix("pd") || rights.hasPrefix("cc")
            let rec = records[(it["fromRecord"] as? String) ?? ""] ?? [:]
            let title = ((rec["titles"] as? [String])?.first) ?? "HathiTrust volume"
            var b = CatalogBook(id: "hathi-" + ((it["htid"] as? String) ?? url.absoluteString), title: title, author: (it["orig"] as? String) ?? "",
                                source: .hathi, license: (it["usRightsString"] as? String) ?? rights, pageURL: url)
            if full { b.readOnlineURL = url }
            b.summary = full ? "Full view (public domain / open licence) · read online at HathiTrust" : "Search-only at HathiTrust"
            return b
        }
    }

    // MARK: Gallica (BnF) SRU — public-domain documents open online

    static func gallica(search: String) async -> [CatalogBook] {
        let clean = search.replacingOccurrences(of: "\"", with: " ")
        let u = Net.url("https://gallica.bnf.fr/SRU", ["operation": "searchRetrieve", "version": "1.2", "maximumRecords": "15",
                                                       "query": "gallica all \"\(clean)\" and dc.type all \"monographie\""])
        guard let xml = try? await Net.text(u), xml.contains("searchRetrieveResponse") else { return [] }
        return Formats.matches(xml, "<srw:record>(.*?)</srw:record>", group: 1).compactMap { rec in
            func dc(_ n: String) -> [String] { Formats.matches(rec, "<dc:\(n)[^>]*>(.*?)</dc:\(n)>", group: 1).map { TextTools.decodeEntities($0) } }
            guard let title = dc("title").first, let ark = dc("identifier").first(where: { $0.contains("ark:") }), let page = URL(string: ark) else { return nil }
            let rights = dc("rights").joined(separator: " ")
            var b = CatalogBook(id: "gallica-" + ark, title: title, author: dc("creator").prefix(2).joined(separator: ", "), source: .gallica,
                                coverURL: URL(string: ark + ".thumbnail"), language: dc("language").first ?? "fr",
                                subjects: Array(dc("subject").prefix(5)), license: rights.isEmpty ? "Gallica" : rights, pageURL: page)
            b.readOnlineURL = page
            return b
        }
    }

    // MARK: National Diet Library (Japan) OpenSearch

    static func ndl(search: String) async -> [CatalogBook] {
        let u = Net.url("https://ndlsearch.ndl.go.jp/api/opensearch", ["any": search, "cnt": "15"])
        guard let xml = try? await Net.text(u), xml.contains("<rss") else { return [] }
        return Formats.matches(xml, "<item>(.*?)</item>", group: 1).compactMap { it in
            func tag(_ n: String) -> String? { Formats.matches(it, "<\(n)[^>]*>(.*?)</\(n)>", group: 1).first.map { TextTools.decodeEntities($0) } }
            guard let title = tag("title"), let link = tag("link"), let page = URL(string: link) else { return nil }
            var b = CatalogBook(id: "ndl-" + link, title: title, author: tag("author") ?? tag("dc:creator") ?? "", source: .ndl,
                                language: "ja", license: "National Diet Library catalogue", pageURL: page)
            b.readOnlineURL = page
            return b
        }
    }

    // MARK: Google Books (no key, filter=free-ebooks → public-domain downloads)

    static func googleBooks(search: String) async -> [CatalogBook] {
        var gq = ["q": search, "filter": "free-ebooks", "maxResults": "20", "printType": "books"]
        if LangFilter.active.count == 1, let l = LangFilter.active.first { gq["langRestrict"] = l }
        let u = Net.url("https://www.googleapis.com/books/v1/volumes", gq)
        guard let obj = try? await Net.json(u) as? [String: Any], let items = obj["items"] as? [[String: Any]] else { return [] }
        return items.compactMap { it in
            guard let id = it["id"] as? String, let v = it["volumeInfo"] as? [String: Any], let title = v["title"] as? String else { return nil }
            let a = it["accessInfo"] as? [String: Any] ?? [:]
            var files: [BookFile] = []
            if let e = (a["epub"] as? [String: Any])?["downloadLink"] as? String, let u = URL(string: e) { files.append(BookFile(url: u, format: "epub")) }
            if let p = (a["pdf"] as? [String: Any])?["downloadLink"] as? String, let u = URL(string: p) { files.append(BookFile(url: u, format: "pdf")) }
            let img = ((v["imageLinks"] as? [String: Any])?["thumbnail"] as? String)?.replacingOccurrences(of: "http://", with: "https://")
            let isbn = ((v["industryIdentifiers"] as? [[String: Any]]) ?? []).first { ($0["type"] as? String) == "ISBN_13" }?["identifier"] as? String
            var b = CatalogBook(id: "gb-" + id, title: title, author: ((v["authors"] as? [String]) ?? []).prefix(2).joined(separator: ", "),
                                source: .googleBooks, coverURL: img.flatMap(URL.init(string:)), language: (v["language"] as? String) ?? "",
                                subjects: (v["categories"] as? [String]) ?? [], summary: (v["description"] as? String) ?? "",
                                license: "Free public-domain e-book (Google Books)",
                                pageURL: ((v["infoLink"] as? String) ?? (v["previewLink"] as? String)).flatMap(URL.init(string:)), files: files)
            b.isbn = isbn
            if files.isEmpty { b.readOnlineURL = (a["webReaderLink"] as? String).flatMap(URL.init(string:)) }
            return b
        }
    }

    // MARK: Wikisource in other languages

    static let otherWikisources = ["fr", "de", "es", "it", "ru", "el", "la", "pt"]
    static func wikisourceOthers(search: String) async -> [CatalogBook] {
        await withTaskGroup(of: [CatalogBook].self) { g in
            for h in otherWikisources { g.addTask { await wikisource(search: search, host: h, limit: 5) } }
            var all: [CatalogBook] = []
            for await r in g { all += r }
            return all
        }
    }

    // MARK: Streamed sources (federated search and "Where to find it")

    struct Source: Identifiable {
        let id: String
        let label: String
        let world: Bool
        let run: () async -> [CatalogBook]
    }

    static func sources(_ q: String, opdsCatalogs: [URL], isbn: String? = nil, includeWorld: Bool = true) -> [Source] {
        let arabic = TextTools.looksArabic(q)
        var s: [Source] = [
            Source(id: "wsar", label: "ويكي مصدر", world: false) { await wikisource(search: q, arabic: true) },
            Source(id: "pg", label: "Gutenberg", world: false) { await gutenberg(search: q) },
            Source(id: "ol", label: "Open Library", world: true) { await openLibrary(search: q) },
            Source(id: "ia", label: "Internet Archive", world: true) { await internetArchive(query: iaQuote(q)) },
            Source(id: "oapen", label: "OAPEN", world: false) { await dspace(base: "https://library.oapen.org", source: .oapen, search: q) },
            Source(id: "doab", label: "DOAB", world: false) { await dspace(base: "https://directory.doabooks.org", source: .doab, search: q) },
        ]
        if !arabic {
            s.insert(Source(id: "se", label: "Standard Ebooks", world: false) { await standardEbooks(search: q) }, at: 2)
            s.append(Source(id: "wsen", label: "Wikisource", world: false) { await wikisource(search: q, arabic: false) })
        }
        if includeWorld {
            s += [
                Source(id: "gb", label: "🌐 Google Books", world: true) { await googleBooks(search: q) },
                Source(id: "loc", label: "🇺🇸 Library of Congress", world: true) { await loc(search: q) },
                Source(id: "wdl", label: "🇺🇸 World Digital Library", world: true) { await loc(search: q, worldDigitalLibrary: true) },
                Source(id: "gallica", label: "🇫🇷 Gallica", world: true) { await gallica(search: q) },
                Source(id: "ndl", label: "🇯🇵 NDL", world: true) { await ndl(search: q) },
                Source(id: "wsx", label: "Wikisource fr/de/es/it/ru…", world: true) { await wikisourceOthers(search: q) },
            ]
            if let isbn, !isbn.isEmpty { s.append(Source(id: "hathi", label: "🇺🇸 HathiTrust", world: true) { await hathi(isbn: isbn) }) }
        }
        for (i, u) in opdsCatalogs.enumerated() { s.append(Source(id: "opds\(i)", label: u.host ?? "OPDS", world: false) { await opds(u, search: q) }) }
        // 1.2: the source registry decides which built-in catalogs run (toggles + book languages) and adds its other live sources.
        let reg = SourceRegistry.shared
        let map = ["wsar": "ws-ar", "wsen": "ws-en"]
        s = s.filter { $0.id == "wsx" ? false : ($0.id.hasPrefix("opds") || reg.builtinOn(map[$0.id] ?? $0.id)) }
        let have = Set(s.map(\.id).map { map[$0] ?? $0 })
        s += registrySources(q).filter { !have.contains($0.id) }
        return s
    }

    /// Libraries without a keyless API: opened in the in-app browser ("Search on …").
    struct LinkLibrary: Identifiable { var id: String { name }; let name: String; let flag: String; let template: String }
    static let linkLibraries: [LinkLibrary] = [
        LinkLibrary(name: "HathiTrust full-text", flag: "🇺🇸", template: "https://babel.hathitrust.org/cgi/ls?q1={q};anyall1=phrase;lmt=ft"),
        LinkLibrary(name: "British Library", flag: "🇬🇧", template: "https://explore.bl.uk/search?q={q}"),
        LinkLibrary(name: "Europeana", flag: "🇪🇺", template: "https://www.europeana.eu/en/search?query={q}"),
        LinkLibrary(name: "DPLA", flag: "🇺🇸", template: "https://dp.la/search?q={q}"),
        LinkLibrary(name: "Trove (Australia)", flag: "🇦🇺", template: "https://trove.nla.gov.au/search/category/books?keyword={q}"),
        LinkLibrary(name: "Deutsche Digitale Bibliothek", flag: "🇩🇪", template: "https://www.deutsche-digitale-bibliothek.de/searchresults?query={q}"),
        LinkLibrary(name: "Polona (Poland)", flag: "🇵🇱", template: "https://polona.pl/search/?query={q}"),
        LinkLibrary(name: "Delpher (Netherlands)", flag: "🇳🇱", template: "https://www.delpher.nl/nl/boeken/results?query={q}"),
        LinkLibrary(name: "Qatar Digital Library", flag: "🇶🇦", template: "https://www.qdl.qa/en/search/site/{q}"),
        LinkLibrary(name: "Bibliotheca Alexandrina", flag: "🇪🇬", template: "https://www.bibalex.org/en/Search/Index?q={q}"),
        LinkLibrary(name: "Find in a library near you (WorldCat)", flag: "📍", template: "https://search.worldcat.org/search?q={q}"),
    ]
    static func linkURL(_ l: LinkLibrary, query: String, isbn: String? = nil) -> URL? {
        var q = query
        if let isbn, !isbn.isEmpty, l.name.contains("WorldCat") { q = "bn:" + isbn }
        let e = q.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? q
        return URL(string: l.template.replacingOccurrences(of: "{q}", with: e))
    }

    // MARK: Coptic History shelf (Internet Archive, public domain by date or open licence, not access-restricted)

    /// Reviewed items: all published before 1929 (public domain in the US), not in lending / print-disabled collections.
    static let copticHistoryCurated: [CatalogBook] = [
        ia("historyofpatriar0000beve_d4b4", "تاريخ البطاركة · History of the Patriarchs of the Coptic Church of Alexandria I", "Sawirus ibn al-Muqaffa · ed. B. Evetts (1904)", "1904"),
        ia("historyofpatriar0000beve", "تاريخ البطاركة · History of the Patriarchs of the Coptic Church of Alexandria III", "Sawirus ibn al-Muqaffa · ed. B. Evetts (1904)", "1904"),
        ia("AAlexandrina-149858", "تاريخ الكنيسة القبطية", "القمص منسى يوحنا (1924)", "1924"),
        ia("AAlexandrina-191583", "تاريخ الأمة القبطية", "مطبعة المقتطف (1925)", "1925"),
        ia("HistoryOfCopticNationChurch06HCM", "The Story of the Church of Egypt · History of the Coptic Nation", "Edith Louisa Butcher (1897)", "1897"),
    ]
    static let copticHistoryQuery = "language:(ara OR Arabic) AND (title:(تاريخ OR البطاركة) OR subject:(history OR تاريخ)) AND (title:(القبطية OR الأقباط OR البطاركة OR القبطي OR قبطي) OR subject:(Coptic OR قبطي OR الأقباط OR القبطية))"
    /// Items left out after review (a bundled file from a blocked site).
    static let copticExcluded: Set<String> = ["ia-Coptic-History"]

    static func ia(_ id: String, _ title: String, _ author: String, _ year: String) -> CatalogBook {
        var b = CatalogBook(id: "ia-" + id, title: title, author: author, source: .internetArchive,
                            coverURL: URL(string: "https://archive.org/services/img/" + id), language: "ar", subjects: ["Coptic history", "تاريخ الكنيسة القبطية"],
                            license: "Public domain (published \(year))", pageURL: URL(string: "https://archive.org/details/" + id))
        b.iaIdentifier = id
        return b
    }

    static func copticHistory() async -> [CatalogBook] {
        let live = await internetArchive(query: copticHistoryQuery, rows: 30)
        var out = copticHistoryCurated
        for b in live where !copticExcluded.contains(b.id) && !out.contains(where: { $0.id == b.id }) { out.append(b) }
        return out
    }
}
