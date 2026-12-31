import SwiftUI

// MARK: - Similar books · More by this author · Because you read

enum Similar {
    struct Seed { var title: String; var author: String; var subjects: [String]; var language: String; var isbn: String? }

    static func cleanSubjects(_ s: [String]) -> [String] {
        var out: [String] = []
        for x in s {
            let t = x.components(separatedBy: " -- ").first?.trimmingCharacters(in: .whitespaces) ?? x
            if t.count < 3 || t.count > 40 || t.lowercased().contains("fiction in english") { continue }
            if !out.contains(where: { $0.lowercased() == t.lowercased() }) { out.append(t) }
        }
        return Array(out.prefix(4))
    }

    /// Open Library subject page.
    static func openLibrarySubject(_ subject: String) async -> [CatalogBook] {
        let slug = subject.lowercased().replacingOccurrences(of: " ", with: "_").addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? subject
        guard let u = URL(string: "https://openlibrary.org/subjects/\(slug).json?limit=20"), let o = try? await Net.json(u) as? [String: Any],
              let works = o["works"] as? [[String: Any]] else { return [] }
        return works.compactMap { w in
            guard let t = w["title"] as? String, let key = w["key"] as? String else { return nil }
            var b = CatalogBook(id: "ol-" + key, title: t, author: ((w["authors"] as? [[String: Any]]) ?? []).compactMap { $0["name"] as? String }.prefix(2).joined(separator: ", "),
                                source: .openLibrary, subjects: ((w["subject"] as? [String]) ?? []).prefix(8).map { $0 }, license: "Open Library record",
                                pageURL: URL(string: "https://openlibrary.org" + key))
            if let c = w["cover_id"] as? Int { b.coverURL = URL(string: "https://covers.openlibrary.org/b/id/\(c)-M.jpg") }
            if let ia = w["ia"] as? String, (w["public_scan"] as? Bool) == true { b.iaIdentifier = ia } else if (w["has_fulltext"] as? Bool) != true { b.readOnlineURL = b.pageURL }
            if b.iaIdentifier == nil { b.readOnlineURL = b.pageURL }
            return b
        }
    }

    static func openLibraryAuthor(_ author: String) async -> [CatalogBook] {
        let u = Net.url("https://openlibrary.org/search.json", ["author": author, "limit": "20", "fields": "key,title,author_name,cover_i,ia,ebook_access,language,subject"])
        guard let o = try? await Net.json(u) as? [String: Any], let docs = o["docs"] as? [[String: Any]] else { return [] }
        return docs.compactMap { d in
            guard let t = d["title"] as? String, let key = d["key"] as? String else { return nil }
            var b = CatalogBook(id: "ol-" + key, title: t, author: ((d["author_name"] as? [String]) ?? []).prefix(2).joined(separator: ", "), source: .openLibrary,
                                language: LangFilter.code(((d["language"] as? [String])?.first) ?? ""), subjects: Array(((d["subject"] as? [String]) ?? []).prefix(8)),
                                license: "Open Library record", pageURL: URL(string: "https://openlibrary.org" + key))
            if let c = d["cover_i"] as? Int { b.coverURL = URL(string: "https://covers.openlibrary.org/b/id/\(c)-M.jpg") }
            if (d["ebook_access"] as? String) == "public", let ia = (d["ia"] as? [String])?.first(where: { !$0.hasPrefix("bwb_") }) { b.iaIdentifier = ia } else { b.readOnlineURL = b.pageURL }
            return b
        }
    }

    static func googleBooks(_ q: String) async -> [CatalogBook] {
        var p = ["q": q, "maxResults": "20", "printType": "books"]
        if LangFilter.active.count == 1, let l = LangFilter.active.first { p["langRestrict"] = l }
        guard let o = try? await Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", p)) as? [String: Any], let items = o["items"] as? [[String: Any]] else { return [] }
        return items.compactMap { it in
            guard let id = it["id"] as? String, let v = it["volumeInfo"] as? [String: Any], let t = v["title"] as? String else { return nil }
            let a = it["accessInfo"] as? [String: Any] ?? [:]
            var files: [BookFile] = []
            if (a["accessViewStatus"] as? String) == "FULL_PUBLIC_DOMAIN" {
                if let e = (a["epub"] as? [String: Any])?["downloadLink"] as? String, let u = URL(string: e) { files.append(BookFile(url: u, format: "epub")) }
                if let pdf = (a["pdf"] as? [String: Any])?["downloadLink"] as? String, let u = URL(string: pdf) { files.append(BookFile(url: u, format: "pdf")) }
            }
            let img = ((v["imageLinks"] as? [String: Any])?["thumbnail"] as? String)?.replacingOccurrences(of: "http://", with: "https://")
            var b = CatalogBook(id: "gb-" + id, title: t, author: ((v["authors"] as? [String]) ?? []).prefix(2).joined(separator: ", "), source: .googleBooks,
                                coverURL: img.flatMap(URL.init(string:)), language: (v["language"] as? String) ?? "", subjects: (v["categories"] as? [String]) ?? [],
                                summary: (v["description"] as? String) ?? "", license: files.isEmpty ? "Google Books record" : "Free public-domain e-book (Google Books)",
                                pageURL: (v["infoLink"] as? String).flatMap(URL.init(string:)), files: files)
            if files.isEmpty { b.readOnlineURL = b.pageURL }
            return b
        }
    }

    /// Wikidata: works sharing genre (P136), main subject (P921) or movement (P135) with the book.
    static func wikidata(title: String, lang: String) async -> [CatalogBook] {
        let l = lang.isEmpty ? "en" : lang
        let t = title.replacingOccurrences(of: "\"", with: "").replacingOccurrences(of: "\\", with: "")
        let sparql = """
        SELECT DISTINCT ?item ?itemLabel ?authorLabel WHERE {
          ?w rdfs:label "\(t)"@\(l) . ?w wdt:P50 ?a0 .
          ?w (wdt:P136|wdt:P921|wdt:P135) ?g .
          ?item (wdt:P136|wdt:P921|wdt:P135) ?g ; wdt:P50 ?author . FILTER(?item != ?w)
          SERVICE wikibase:label { bd:serviceParam wikibase:language "\(l),en,ar". }
        } LIMIT 25
        """
        let u = Net.url("https://query.wikidata.org/sparql", ["query": sparql, "format": "json"])
        guard let o = try? await Net.json(u) as? [String: Any], let r = (o["results"] as? [String: Any])?["bindings"] as? [[String: Any]] else { return [] }
        return r.compactMap { b in
            func v(_ k: String) -> String? { (b[k] as? [String: Any])?["value"] as? String }
            guard let item = v("item"), let label = v("itemLabel"), !label.hasPrefix("Q") else { return nil }
            var c = CatalogBook(id: "wd-" + item, title: label, author: v("authorLabel") ?? "", source: .registry, license: "Wikidata", pageURL: URL(string: item))
            c.readOnlineURL = c.pageURL
            return c
        }
    }

    static func rank(_ list: [CatalogBook], seed: Seed, infos: [String: BookInfo]) -> [CatalogBook] {
        let seedSubs = Set(seed.subjects.map { $0.lowercased() })
        func score(_ b: CatalogBook) -> Double {
            let subs = Set(b.subjects.map { $0.lowercased() })
            var s = Double(subs.intersection(seedSubs).count) * 2
            for x in subs { for y in seedSubs where x.contains(y) || y.contains(x) { s += 0.5 } }
            if let r = infos[b.id]?.ratingAverage { s += r / 2 }
            if b.hasDirect { s += 3 }
            if !seed.language.isEmpty && LangFilter.code(of: b) == seed.language { s += 1 }
            return s
        }
        var seen: [CatalogBook] = []
        for b in list.sorted(by: { score($0) > score($1) }) where !seen.contains(where: { Matching.sameWork($0, b) }) && !Matching.similar(b.title, seed.title, threshold: 0.8) {
            seen.append(b)
        }
        return seen
    }
}

@MainActor
final class SimilarLoader: ObservableObject {
    @Published var similar: [CatalogBook] = []
    @Published var byAuthor: [CatalogBook] = []
    @Published var loading = false
    private var raw: [CatalogBook] = []
    private var seed: Similar.Seed?

    func load(_ seed: Similar.Seed) {
        guard self.seed == nil else { return }
        self.seed = seed
        loading = true
        let subs = Similar.cleanSubjects(seed.subjects)
        Task {
            await withTaskGroup(of: (Bool, [CatalogBook]).self) { g in
                for s in subs.prefix(3) {
                    g.addTask { (false, await Timeout.run(12) { await Similar.openLibrarySubject(s) } ?? []) }
                    g.addTask { (false, await Timeout.run(12) { await Catalogs.gutenberg(topic: s) } ?? []) }
                }
                if let s = subs.first { g.addTask { (false, await Timeout.run(12) { await Similar.googleBooks("subject:\"\(s)\"") } ?? []) } }
                g.addTask { (false, await Timeout.run(15) { await Similar.wikidata(title: seed.title, lang: seed.language) } ?? []) }
                if !seed.author.isEmpty {
                    g.addTask { (true, await Timeout.run(12) { await Similar.openLibraryAuthor(seed.author) } ?? []) }
                    g.addTask { (true, await Timeout.run(12) { await Similar.googleBooks("inauthor:\"\(seed.author)\"") } ?? []) }
                    g.addTask { (true, await Timeout.run(12) { await Catalogs.gutenberg(search: seed.author) } ?? []) }
                }
                for await (author, r) in g {
                    let kept = r.filter { Catalogs.keep($0) }
                    if author {
                        let mine = kept.filter { Matching.key($0.author).contains(Matching.key(seed.author).split(separator: " ").last.map(String.init) ?? "") }
                        var out = byAuthor
                        for b in mine where !out.contains(where: { Matching.sameWork($0, b) }) && !Matching.similar(b.title, seed.title, threshold: 0.8) { out.append(b) }
                        withAnimation { byAuthor = out.sorted { $0.hasDirect && !$1.hasDirect } }
                    } else {
                        raw += kept
                        withAnimation { similar = Similar.rank(raw, seed: seed, infos: BookInfoStore.shared.infos).filter { b in !byAuthor.contains { $0.id == b.id } }.prefix(30).map { $0 } }
                    }
                }
            }
            loading = false
            await rerankWithAI(seed)
        }
    }

    /// Optional, silent: Apple Intelligence (on device) reorders by description similarity. It only reorders the books found; it never adds any.
    private func rerankWithAI(_ seed: Similar.Seed) async {
        guard OnDeviceAI.available, similar.count > 4 else { return }
        let list = similar.prefix(20).enumerated().map { "\($0.offset + 1). \($0.element.title) — \($0.element.author) — \(String($0.element.summary.prefix(160)))" }.joined(separator: "\n")
        let ins = "Order these books by how similar they are to the given book. Answer only with the numbers, comma-separated. Do not add books."
        guard let r = try? await OnDeviceAI.respond(instructions: ins, prompt: "Book: \(seed.title) by \(seed.author). Subjects: \(seed.subjects.joined(separator: ", "))\n\n\(list)") else { return }
        let nums = r.components(separatedBy: CharacterSet.decimalDigits.inverted).compactMap(Int.init).filter { $0 >= 1 && $0 <= min(20, similar.count) }
        var seen = Set<Int>(), order: [CatalogBook] = []
        for n in nums where seen.insert(n).inserted { order.append(similar[n - 1]) }
        if order.count >= similar.prefix(20).count / 2 {
            withAnimation(.easeInOut(duration: 0.6)) { similar = order + similar.filter { b in !order.contains { $0.id == b.id } } }
        }
    }
}

struct BookRow: View {
    let title: String
    let books: [CatalogBook]
    var loading = false
    var body: some View {
        if !books.isEmpty || loading {
            VStack(alignment: .leading, spacing: 10) {
                HStack { Text(title).font(.headline); if loading { ProgressView().scaleEffect(0.6) } }
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 14) {
                        if books.isEmpty { ForEach(0..<3, id: \.self) { _ in ShimmerTile() } }
                        ForEach(books) { BookTile(book: $0) }
                    }
                }
            }
        }
    }
}

/// Home: "Because you read …" from the most recently opened books.
struct BecauseYouReadRows: View {
    @EnvironmentObject var store: LibraryStore
    var body: some View {
        let recent = store.books.filter { $0.lastOpened != nil }.sorted { ($0.lastOpened ?? .distantPast) > ($1.lastOpened ?? .distantPast) }.prefix(2)
        ForEach(Array(recent)) { b in BecauseRow(book: b) }
    }
}
struct BecauseRow: View {
    let book: LibraryBook
    @StateObject private var loader = SimilarLoader()
    @ObservedObject private var infos = BookInfoStore.shared
    var body: some View {
        BookRow(title: "Because you read “\(book.title)” · لأنك قرأت", books: loader.similar.isEmpty ? loader.byAuthor : loader.similar, loading: loader.loading)
            .padding(.horizontal)
            .onAppear {
                let i = infos.info(book.id)
                loader.load(.init(title: book.title, author: book.author, subjects: i?.subjects ?? [], language: LangFilter.code(book.language), isbn: i?.isbn13))
            }
    }
}

// MARK: - Buy · شراء (prices only from keyless public APIs: Google Books and Apple Books; the rest are store links)

struct BuyOption: Identifiable, Hashable {
    var id: String { store + url.absoluteString }
    var store: String
    var domain: String
    var url: URL
    var price: Double?
    var currency: String?
    var free = false
    var note = ""
    var label: String {
        if free { return "Free" }
        guard let p = price, let c = currency else { return "See price" }
        let f = NumberFormatter(); f.numberStyle = .currency; f.currencyCode = c
        return f.string(from: NSNumber(value: p)) ?? String(format: "%.2f %@", p, c)
    }
}

@MainActor
final class BuyLoader: ObservableObject {
    @Published var options: [BuyOption] = []
    @Published var checked: Date?
    @Published var loading = false
    private var started = false

    static var country: String { Locale.current.region?.identifier ?? "US" }

    func load(title: String, author: String, isbn: String?) async {
        guard !started else { return }
        started = true; loading = true
        let q = isbn.map { "isbn:\($0)" } ?? ("intitle:\"\(title)\"" + (author.isEmpty ? "" : " inauthor:\"\(author)\""))
        async let g = googlePrices(q)
        async let a = applePrices(isbn ?? (title + " " + author))
        let live = await g + a
        var links = storeLinks(title: title, author: author, isbn: isbn)
        links.removeAll { l in live.contains { $0.store == l.store } }
        options = (live.sorted { ($0.free ? -1 : ($0.price ?? 1e9)) < ($1.free ? -1 : ($1.price ?? 1e9)) }) + links
        checked = Date()
        loading = false
    }

    private func googlePrices(_ q: String) async -> [BuyOption] {
        let u = Net.url("https://www.googleapis.com/books/v1/volumes", ["q": q, "maxResults": "5", "country": Self.country])
        guard let o = try? await Net.json(u) as? [String: Any], let items = o["items"] as? [[String: Any]] else { return [] }
        var out: [BuyOption] = []
        for it in items {
            guard let s = it["saleInfo"] as? [String: Any] else { continue }
            let link = (s["buyLink"] as? String).flatMap(URL.init(string:)) ?? ((it["volumeInfo"] as? [String: Any])?["infoLink"] as? String).flatMap(URL.init(string:))
            guard let link else { continue }
            if (s["saleability"] as? String) == "FREE" { out.append(BuyOption(store: "Google Play Books", domain: "play.google.com", url: link, free: true, note: "Free e-book")); break }
            if let p = (s["retailPrice"] as? [String: Any]) ?? (s["listPrice"] as? [String: Any]), let amount = p["amount"] as? Double, let c = p["currencyCode"] as? String {
                out.append(BuyOption(store: "Google Play Books", domain: "play.google.com", url: link, price: amount, currency: c, note: "E-book")); break
            }
        }
        return out
    }

    private func applePrices(_ term: String) async -> [BuyOption] {
        let u = Net.url("https://itunes.apple.com/search", ["term": term, "media": "ebook", "limit": "3", "country": Self.country])
        guard let o = try? await Net.json(u) as? [String: Any], let r = o["results"] as? [[String: Any]], let first = r.first,
              let link = (first["trackViewUrl"] as? String).flatMap(URL.init(string:)) else { return [] }
        let price = first["price"] as? Double
        return [BuyOption(store: "Apple Books", domain: "books.apple.com", url: link, price: price, currency: first["currency"] as? String, free: price == 0, note: "E-book")]
    }

    private func storeLinks(title: String, author: String, isbn: String?) -> [BuyOption] {
        let q = (isbn ?? (title + " " + author)).addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        let amazon: String = {
            switch Self.country { case "EG": return "www.amazon.eg"; case "SA": return "www.amazon.sa"; case "AE": return "www.amazon.ae"; case "GB": return "www.amazon.co.uk"; default: return "www.amazon.com" }
        }()
        var l: [(String, String, String)] = [
            ("Amazon", amazon, "https://\(amazon)/s?k=\(q)&i=stripbooks"),
            ("Kindle", amazon, "https://\(amazon)/s?k=\(q)&i=digital-text"),
            ("Kobo", "www.kobo.com", "https://www.kobo.com/search?query=\(q)"),
            ("Barnes & Noble", "www.barnesandnoble.com", "https://www.barnesandnoble.com/s/\(q)"),
            ("Jamalon · جملون", "jamalon.com", "https://jamalon.com/ar/catalogsearch/result/?q=\(q)"),
            ("Neel wa Furat · نيل وفرات", "www.neelwafurat.com", "https://www.neelwafurat.com/search.aspx?search=books&keyword=\(q)"),
            ("Kotobna · كتبنا", "www.kotobna.net", "https://www.kotobna.net/search?q=\(q)"),
            ("Abjjad · أبجد", "www.abjjad.com", "https://www.abjjad.com/search?q=\(q)"),
            ("Open Library · borrow", "openlibrary.org", "https://openlibrary.org/search?q=\(q)&mode=ebooks&has_fulltext=true"),
        ]
        if Self.country != "SA" { l.insert(("Kindle Arabic (amazon.sa)", "www.amazon.sa", "https://www.amazon.sa/s?k=\(q)&i=digital-text"), at: 2) }
        return l.compactMap { n, d, u in URL(string: u).map { BuyOption(store: n, domain: d, url: $0) } }
    }
}

struct BuySection: View {
    @ObservedObject var loader: BuyLoader
    let title: String
    let author: String
    let isbn: String?
    let open: (URL, String) -> Void
    var body: some View {
        Section {
            if loader.loading { HStack { ProgressView(); Text("Checking prices…").font(.caption).foregroundColor(Theme.dim) } }
            ForEach(loader.options) { o in
                Button { open(o.url, o.store) } label: {
                    HStack(spacing: 10) {
                        SourceIcon(domain: o.domain, name: o.store, size: 22)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(o.store).foregroundColor(Theme.ink)
                            if !o.note.isEmpty { Text(o.note).font(.caption2).foregroundColor(Theme.dim) }
                        }
                        Spacer()
                        Text(o.label).font(.subheadline.weight(o.price != nil || o.free ? .bold : .regular)).foregroundColor(o.price != nil || o.free ? Theme.ink : Theme.dim)
                        Image(systemName: "arrow.up.right.square").foregroundColor(Theme.dim)
                    }
                }.buttonStyle(.plain)
            }
        } header: { Text("Buy · شراء") } footer: {
            if let d = loader.checked { Text("Prices from Google Play Books and Apple Books, as of today \(d.formatted(date: .omitted, time: .shortened)). Other stores open their own page. No affiliate links; nothing is bought inside Libra.") }
        }
    }
}
