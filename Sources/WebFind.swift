import SwiftUI
import Combine

/// One result of the multilingual web search: the page where the book was found, plus a direct file when Libra verified one.
struct WebResult: Identifiable, Hashable {
    enum Check: Hashable { case pending, direct, pageOnly }
    var id: String { key }
    var key: String
    var page: URL
    var title: String
    var snippet: String
    var domain: String
    var lang: String
    var engine: String
    var candidate: URL? = nil
    var iaID: String? = nil
    var direct: URL? = nil
    var format: String? = nil
    var size: Int64? = nil
    var check: Check = .pending
}

enum WebFind {
    static let languages: [(String, String)] = [("", "All"), ("ar", "العربية"), ("en", "English"), ("fr", "Français"), ("de", "Deutsch"),
                                                ("es", "Español"), ("it", "Italiano"), ("pt", "Português"), ("ru", "Русский"), ("el", "Ελληνικά"),
                                                ("tr", "Türkçe"), ("fa", "فارسی"), ("he", "עברית"), ("zh", "中文"), ("ja", "日本語")]
    static let fileExts = ["pdf", "epub", "mobi", "azw3", "fb2", "docx"]
    static let browserUA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

    /// Script-based language guess for a title/snippet (Latin text keeps the query's language).
    static func detect(_ s: String, fallback: String) -> String {
        var counts: [String: Int] = [:]
        for u in s.unicodeScalars.prefix(300) {
            switch u.value {
            case 0x0600...0x06FF, 0x0750...0x077F: counts["ar", default: 0] += 1
            case 0x0400...0x04FF: counts["ru", default: 0] += 1
            case 0x0370...0x03FF: counts["el", default: 0] += 1
            case 0x0590...0x05FF: counts["he", default: 0] += 1
            case 0x3040...0x30FF: counts["ja", default: 0] += 1
            case 0x4E00...0x9FFF: counts["zh", default: 0] += 1
            default: break
            }
        }
        if let best = counts.max(by: { $0.value < $1.value }), best.value >= 3 {
            if best.key == "ar" && (s.contains("پ") || s.contains("گ")) { return "fa" }
            return best.key
        }
        return fallback
    }

    static func normalizedKey(_ u: URL) -> String {
        var s = u.absoluteString.lowercased()
        for p in ["https://", "http://", "www."] where s.hasPrefix(p) { s = String(s.dropFirst(p.count)) }
        if let h = s.firstIndex(of: "#") { s = String(s[..<h]) }
        while s.hasSuffix("/") { s.removeLast() }
        return s
    }

    static func request(_ url: URL) -> URLRequest {
        var r = URLRequest(url: url, timeoutInterval: 12)
        r.setValue(browserUA, forHTTPHeaderField: "User-Agent")
        r.setValue("text/html,application/xhtml+xml", forHTTPHeaderField: "Accept")
        return r
    }

    static func html(_ url: URL) async -> String? {
        guard let (d, r) = try? await Net.session.data(for: request(url)), let h = r as? HTTPURLResponse, h.statusCode == 200 else { return nil }
        return String(data: d, encoding: .utf8) ?? String(decoding: d, as: UTF8.self)
    }

    static func make(_ u: URL, title: String, snippet: String, lang: String, engine: String) -> WebResult? {
        guard WebSearch.allowed(u), let host = u.host else { return nil }
        let t = TextTools.plain(title), sn = TextTools.plain(snippet)
        if !ContentFilter.showIslamic && ContentFilter.isIslamic(t + " " + sn) { return nil }
        let l = detect(t + " " + sn, fallback: lang)
        return WebResult(key: normalizedKey(u), page: u, title: t.isEmpty ? host : t, snippet: sn, domain: host.replacingOccurrences(of: "www.", with: ""), lang: l, engine: engine)
    }

    // MARK: Engines (keyless HTML pages)

    static func duck(_ q: String, lang: String) async -> [WebResult] {
        guard let page = await html(Net.url("https://html.duckduckgo.com/html/", ["q": q])) else { return [] }
        var out: [WebResult] = []
        for block in page.components(separatedBy: "result__body").dropFirst() {
            guard let a = Formats.matches(block, "<a[^>]*class=\"result__a\"[^>]*>.*?</a>").first, var href = Formats.attr(a, "href") else { continue }
            href = TextTools.decodeEntities(href)
            if href.hasPrefix("//") { href = "https:" + href }
            if let c = URLComponents(string: href), let ud = c.queryItems?.first(where: { $0.name == "uddg" })?.value { href = ud }
            if href.contains("duckduckgo.com/y.js") { continue }
            let snip = Formats.matches(block, "class=\"result__snippet\"[^>]*>(.*?)</a>", group: 1).first ?? ""
            if let u = URL(string: href), let r = make(u, title: a, snippet: snip, lang: lang, engine: "DuckDuckGo") { out.append(r) }
        }
        if out.isEmpty, let lite = await html(Net.url("https://lite.duckduckgo.com/lite/", ["q": q])) {
            let links = Formats.matches(lite, "<a[^>]*class=['\"]result-link['\"][^>]*>.*?</a>")
            let snips = Formats.matches(lite, "class=['\"]result-snippet['\"][^>]*>(.*?)</td>", group: 1)
            for (i, a) in links.enumerated() {
                guard var href = Formats.attr(a, "href") else { continue }
                href = TextTools.decodeEntities(href)
                if let c = URLComponents(string: href.hasPrefix("//") ? "https:" + href : href), let ud = c.queryItems?.first(where: { $0.name == "uddg" })?.value { href = ud }
                if let u = URL(string: href), let r = make(u, title: a, snippet: i < snips.count ? snips[i] : "", lang: lang, engine: "DuckDuckGo") { out.append(r) }
            }
        }
        return out
    }

    static func bing(_ q: String, lang: String) async -> [WebResult] {
        var params = ["q": q, "count": "30"]
        if !lang.isEmpty { params["setlang"] = lang }
        guard let page = await html(Net.url("https://www.bing.com/search", params)) else { return [] }
        var out: [WebResult] = []
        for block in page.components(separatedBy: "<li class=\"b_algo\"").dropFirst() {
            let title = Formats.matches(block, "<h2[^>]*>(.*?)</h2>", group: 1).first ?? ""
            var href = Formats.matches(block, "<h2[^>]*>\\s*<a[^>]*href=\"(https?://[^\"]+)\"", group: 1).first
                ?? Formats.matches(block, "class=\"b_algoheader\"[^>]*>\\s*<a[^>]*href=\"(https?://[^\"]+)\"", group: 1).first
                ?? Formats.matches(block, "href=\"(https?://[^\"]+)\"", group: 1).first ?? ""
            href = TextTools.decodeEntities(href)
            if let c = URLComponents(string: href), c.host?.contains("bing.com") == true, let u = c.queryItems?.first(where: { $0.name == "u" })?.value, u.hasPrefix("a1") {
                var b64 = String(u.dropFirst(2)).replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
                while b64.count % 4 != 0 { b64 += "=" }
                if let d = Data(base64Encoded: b64), let s = String(data: d, encoding: .utf8) { href = s }
            }
            let snip = Formats.matches(block, "<p[^>]*>(.*?)</p>", group: 1).first ?? ""
            if let u = URL(string: href), let r = make(u, title: title, snippet: snip, lang: lang, engine: "Bing") { out.append(r) }
        }
        return out
    }

    static func mojeek(_ q: String, lang: String) async -> [WebResult] {
        guard let page = await html(Net.url("https://www.mojeek.com/search", ["q": q])) else { return [] }
        var out: [WebResult] = []
        for block in page.components(separatedBy: "<li").dropFirst() where block.contains("class=\"title\"") {
            guard let a = Formats.matches(block, "<a[^>]*class=\"title\"[^>]*>.*?</a>").first, let href = Formats.attr(a, "href") else { continue }
            let snip = Formats.matches(block, "<p class=\"s\"[^>]*>(.*?)</p>", group: 1).first ?? ""
            if let u = URL(string: TextTools.decodeEntities(href)), let r = make(u, title: a, snippet: snip, lang: lang, engine: "Mojeek") { out.append(r) }
        }
        return out
    }

    static func archive(_ q: String, lang: String) async -> [WebResult] {
        let books = await Catalogs.internetArchive(query: Catalogs.iaQuote(q), rows: 25)
        return books.compactMap { b in
            guard let p = b.pageURL, var r = make(p, title: b.title, snippet: ([b.author] + b.subjects.prefix(3)).filter { !$0.isEmpty }.joined(separator: " · "),
                                                 lang: b.language.isEmpty ? lang : String(b.language.prefix(2)), engine: "Internet Archive") else { return nil }
            r.iaID = b.iaIdentifier
            return r
        }
    }

    static func google(_ q: String, lang: String) async -> [WebResult] {
        var params = ["q": q, "filter": "free-ebooks", "maxResults": "20"]
        if !lang.isEmpty { params["langRestrict"] = lang }
        guard let obj = try? await Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", params)) as? [String: Any],
              let items = obj["items"] as? [[String: Any]] else { return [] }
        return items.compactMap { it in
            guard let v = it["volumeInfo"] as? [String: Any], let title = v["title"] as? String,
                  let link = ((v["infoLink"] as? String) ?? (v["previewLink"] as? String)).flatMap(URL.init(string:)) else { return nil }
            let a = it["accessInfo"] as? [String: Any] ?? [:]
            let snippet = ((it["searchInfo"] as? [String: Any])?["textSnippet"] as? String) ?? ((v["authors"] as? [String]) ?? []).joined(separator: ", ")
            guard var r = make(link, title: title, snippet: snippet, lang: (v["language"] as? String) ?? lang, engine: "Google Books") else { return nil }
            r.candidate = (((a["epub"] as? [String: Any])?["downloadLink"]) ?? ((a["pdf"] as? [String: Any])?["downloadLink"])).flatMap { $0 as? String }.flatMap(URL.init(string:))
            return r
        }
    }

    // MARK: Direct-file verification (ranged GET: status, real file bytes, size)

    static func probe(_ url: URL) async -> (URL, String, Int64?)? {
        guard WebSearch.allowed(url) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 12)
        req.setValue("bytes=0-4095", forHTTPHeaderField: "Range")
        req.setValue(browserUA, forHTTPHeaderField: "User-Agent")
        guard let (d, r) = try? await Net.session.data(for: req), let http = r as? HTTPURLResponse,
              http.statusCode == 200 || http.statusCode == 206, let final = http.url, WebSearch.allowed(final) else { return nil }
        let b = [UInt8](d.prefix(4096))
        guard b.count > 8 else { return nil }
        let head = String(decoding: b, as: UTF8.self)
        var fmt: String?
        if b[0] == 0x25 && b[1] == 0x50 && b[2] == 0x44 && b[3] == 0x46 { fmt = "pdf" }
        else if b[0] == 0x50 && b[1] == 0x4B {
            if head.contains("application/epub+zip") { fmt = "epub" } else if head.contains("word/") || final.pathExtension.lowercased() == "docx" { fmt = "docx" }
        } else if b.count > 68, String(decoding: b[60..<68], as: UTF8.self) == "BOOKMOBI" { fmt = final.pathExtension.lowercased() == "azw3" ? "azw3" : "mobi" }
        else if head.contains("<FictionBook") { fmt = "fb2" }
        guard let fmt else { return nil }
        var size: Int64?
        if let cr = http.value(forHTTPHeaderField: "Content-Range"), let total = cr.split(separator: "/").last, let n = Int64(total) { size = n }
        else if http.statusCode == 200, http.expectedContentLength > 0 { size = http.expectedContentLength }
        return (final, fmt, size)
    }

    static func verify(_ r: WebResult, title: String) async -> WebResult {
        var out = r
        out.check = .pageOnly
        func done(_ p: (URL, String, Int64?)) -> WebResult { var x = out; x.direct = p.0; x.format = p.1; x.size = p.2; x.check = .direct; return x }
        if let ia = r.iaID {
            if let f = await Catalogs.resolveIA(ia), let p = await probe(f.url) { return done(p) }
            return out
        }
        if let c = r.candidate, let p = await probe(c) { return done(p) }
        if fileExts.contains(r.page.pathExtension.lowercased()), let p = await probe(r.page) { return done(p) }
        guard let page = await html(r.page) else { return out }
        if page.hasPrefix("%PDF"), let p = await probe(r.page) { return done(p) }
        var cands: [URL] = []
        for href in Formats.matches(page, "href\\s*=\\s*[\"']([^\"'#]+)[\"']", group: 1) {
            let h = TextTools.decodeEntities(href)
            guard let u = URL(string: h, relativeTo: r.page)?.absoluteURL, u.scheme?.hasPrefix("http") == true else { continue }
            let ext = u.pathExtension.lowercased()
            guard fileExts.contains(ext), WebSearch.allowed(u), !cands.contains(u) else { continue }
            cands.append(u)
        }
        let ranked = cands.sorted { a, b in
            let na = (a.deletingPathExtension().lastPathComponent.removingPercentEncoding ?? "").replacingOccurrences(of: "[-_+.]", with: " ", options: .regularExpression)
            let nb = (b.deletingPathExtension().lastPathComponent.removingPercentEncoding ?? "").replacingOccurrences(of: "[-_+.]", with: " ", options: .regularExpression)
            return (Matching.similar(title, na, threshold: 0.4) ? 0 : 1, a.pathExtension == "epub" ? 0 : 1) < (Matching.similar(title, nb, threshold: 0.4) ? 0 : 1, b.pathExtension == "epub" ? 0 : 1)
        }
        for u in ranked.prefix(4) { if let p = await probe(u) { return done(p) } }
        return out
    }
}

// MARK: - Screen

@MainActor
final class WebFindModel: ObservableObject {
    @Published var results: [WebResult] = []
    @Published var variants: [(String, String)] = []
    let progress = SearchProgress()
    private let gate = Gate(6)
    private var checks: [Task<Void, Never>] = []
    private var relay: AnyCancellable?

    init() { relay = progress.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() } }

    var directCount: Int { results.filter { $0.check == .direct }.count }

    func stop() { progress.stop(); checks.forEach { $0.cancel() }; checks = [] }

    func run(query: String, title: String, author: String, isbn: String?, language: String, altTitles: [String: String]) {
        stop()
        results = []
        // Title variants: as typed, then the book's other-language titles (Wikidata labels / Open Library editions).
        var v: [(String, String)] = [("", query)]
        let alts = altTitles
        if alts.isEmpty, !title.isEmpty {
            Task {
                let i = await BookInfoService.lookup(title: title, author: author, isbn: isbn, language: "", gutenbergID: nil)
                let before = self.variants.map(\.1)
                self.addVariants(i.altTitles, base: query, language: language, title: title)
                let fresh = self.variants.filter { !before.contains($0.1) }
                if !fresh.isEmpty { self.launch(fresh, author: author, title: title, language: language) }
            }
        }
        for (l, t) in alts.sorted(by: { $0.key < $1.key }) where (language.isEmpty || l == language) && !v.contains(where: { $0.1.lowercased() == t.lowercased() }) {
            v.append((l, t))
        }
        if !language.isEmpty, alts[language] == nil, v.count == 1 { v[0].0 = language }
        variants = Array(v.prefix(8))
        launch(variants, author: author, title: title, language: language, first: true, isbn: isbn)
    }

    private func addVariants(_ alts: [String: String], base: String, language: String, title: String) {
        for (l, t) in alts.sorted(by: { $0.key < $1.key }) where (language.isEmpty || l == language) && !variants.contains(where: { $0.1.lowercased() == t.lowercased() }) {
            if variants.count < 8 { variants.append((l, t)) }
        }
    }

    private func launch(_ vs: [(String, String)], author: String, title: String, language: String, first: Bool = false, isbn: String? = nil) {
        let a = author.split(separator: ",").first.map(String.init) ?? ""
        var jobs: [(String, String, () async -> [WebResult])] = []
        for (i, (l, t)) in vs.enumerated() {
            let lang = l.isEmpty ? language : l
            let tag = lang.isEmpty ? "" : " · " + lang
            let q1 = "\"\(t)\" \(TextTools.looksArabic(t) ? "" : a) (pdf OR epub)".trimmingCharacters(in: .whitespaces)
            jobs.append(("ddg\(t)", "DuckDuckGo" + tag, { await WebFind.duck(q1, lang: lang) }))
            if i < 3 {
                jobs.append(("bing\(t)", "Bing" + tag, { await WebFind.bing(q1, lang: lang) }))
                jobs.append(("mojeek\(t)", "Mojeek" + tag, { await WebFind.mojeek("\(t) \(a) pdf", lang: lang) }))
                jobs.append(("ia\(t)", "Internet Archive" + tag, { await WebFind.archive(t, lang: lang) }))
            }
            if TextTools.looksArabic(t) {
                jobs.append(("ddgar\(t)", "DuckDuckGo · كتاب pdf", { await WebFind.duck("\(t) كتاب pdf", lang: "ar") }))
            }
        }
        if first {
            let gq = isbn.map { "isbn:" + $0 } ?? vs.first?.1 ?? title
            jobs.append(("gb", "Google Books", { await WebFind.google(gq, lang: language) }))
        }
        for (id, label, _) in jobs { progress.add(id, label) }
        for (id, _, job) in jobs {
            Task {
                let r = await Timeout.run(12) { await job() }
                guard self.progress.sources.first(where: { $0.id == id })?.state == .running else { return }
                guard let r else { self.progress.fail(id); return }
                var added = 0
                for x in r where !self.results.contains(where: { $0.key == x.key }) {
                    withAnimation(.easeOut(duration: 0.25)) { self.results.append(x) }
                    added += 1
                    self.check(x, title: title)
                }
                self.progress.done(id, added)
            }
        }
    }

    private func check(_ r: WebResult, title: String) {
        let gate = self.gate
        let t = Task {
            await gate.wait()
            if Task.isCancelled { await gate.signal(); return }
            let v = await Timeout.run(20) { await WebFind.verify(r, title: title) }
            await gate.signal()
            guard let i = self.results.firstIndex(where: { $0.key == r.key }) else { return }
            withAnimation { self.results[i] = v ?? { var x = r; x.check = .pageOnly; return x }() }
            self.sortDirectFirst()
        }
        checks.append(t)
    }

    private func sortDirectFirst() {
        let rank: (WebResult) -> Int = { $0.check == .direct ? 0 : ($0.check == .pending ? 1 : 2) }
        let sorted = results.enumerated().sorted { (rank($0.element), $0.offset) < (rank($1.element), $1.offset) }.map(\.element)
        if sorted.map(\.key) != results.map(\.key) { withAnimation(.easeInOut(duration: 0.3)) { results = sorted } }
    }
}

struct WebSearchView: View {
    let title: String
    let author: String
    let isbn: String?
    let altTitles: [String: String]
    @EnvironmentObject var store: LibraryStore
    @StateObject private var model = WebFindModel()
    @State private var query = ""
    @State private var language = ""
    @State private var browse: BookDetailView.BrowseTarget?
    @State private var started = false

    var shown: [WebResult] { language.isEmpty ? model.results : model.results.filter { $0.lang == language || $0.lang.isEmpty } }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 10) {
                    TextField("Any language · أي لغة", text: $query).textFieldStyle(.roundedBorder).onSubmit(run)
                    HStack {
                        Menu {
                            ForEach(WebFind.languages, id: \.0) { l in Button { language = l.0 } label: { if language == l.0 { Label(l.1, systemImage: "checkmark") } else { Text(l.1) } } }
                        } label: {
                            Label(WebFind.languages.first { $0.0 == language }?.1 ?? "All", systemImage: "globe").font(.callout.bold())
                                .padding(.horizontal, 12).padding(.vertical, 7).background(Capsule().fill(Theme.card))
                        }
                        Spacer()
                        if model.progress.running {
                            Button { model.stop() } label: { Label("Stop", systemImage: "stop.fill") }.buttonStyle(.bordered).tint(Theme.accent)
                        } else {
                            Button(action: run) { Label("Search", systemImage: "magnifyingglass") }.buttonStyle(.borderedProminent).tint(Theme.accent).foregroundColor(Palette.onAccent)
                        }
                    }
                    if model.variants.count > 1 {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(model.variants, id: \.1) { v in
                                    Text((v.0.isEmpty ? "" : v.0.uppercased() + " · ") + v.1).font(.caption2).lineLimit(1)
                                        .padding(.horizontal, 8).padding(.vertical, 4).background(Capsule().stroke(Theme.ink.opacity(0.3)))
                                }
                            }
                        }
                    }
                    SearchProgressView(progress: model.progress, results: shown.count, extra: "\(model.directCount) direct file\(model.directCount == 1 ? "" : "s")")
                    Text("Shows every page where the book was found. “Direct file” means Libra checked the link: it answers, and it is a real PDF/EPUB/MOBI/FB2/DOCX file. Pirate sites (LibGen, Anna's Archive, Z-Library and mirrors) are hidden. Nothing downloads until you tap.")
                        .font(.caption2).foregroundColor(Theme.dim)
                }
            }.listRowBackground(Theme.bg)
            ForEach(shown) { r in row(r).listRowBackground(Theme.bg).transition(.move(edge: .bottom).combined(with: .opacity)) }
        }
        .listStyle(.plain)
        .background(Theme.bg)
        .navigationTitle("Search the web")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $browse) { b in BrowserView(start: b.url, siteName: b.name).environmentObject(store).asaScheme() }
        .onAppear {
            if !started { started = true; query = [title, author.split(separator: ",").first.map(String.init) ?? ""].filter { !$0.isEmpty }.joined(separator: " "); run() }
        }
        .onDisappear { model.stop() }
    }

    func run() {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return }
        let sameBook = q.hasPrefix(title) && !title.isEmpty
        model.run(query: sameBook ? title : q, title: sameBook ? title : q, author: sameBook ? author : "", isbn: sameBook ? isbn : nil,
                  language: language, altTitles: sameBook ? altTitles : [:])
    }

    func row(_ r: WebResult) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(r.title).font(.subheadline.bold()).lineLimit(2)
                    if !r.snippet.isEmpty { Text(r.snippet).font(.caption).foregroundColor(Theme.ink.opacity(0.75)).lineLimit(3) }
                }
                Spacer(minLength: 4)
                if r.check == .direct, let d = r.direct {
                    DownloadIconButton(key: d.absoluteString, have: store.books.first { $0.origin == d.absoluteString }, size: 30) {
                        Task { await store.addByLink(d, title: r.title, open: false) }
                    }
                }
            }
            HStack(spacing: 6) {
                if !r.lang.isEmpty { tag(r.lang.uppercased()) }
                switch r.check {
                case .pending: HStack(spacing: 3) { ProgressView().scaleEffect(0.5).frame(width: 10, height: 10); Text("Checking…") }.font(.caption2).foregroundColor(Theme.dim)
                case .direct:
                    tag("Direct file", filled: true)
                    if let f = r.format { FormatBadge(format: f) }
                    if let s = r.size { Text(WebSearch.sizeText(s)).font(.caption2).foregroundColor(Theme.dim) }
                case .pageOnly: tag("Page only")
                }
            }
            HStack {
                Image(systemName: "link").font(.caption2).foregroundColor(Theme.dim)
                Text(r.domain).font(.caption).foregroundColor(Theme.dim).lineLimit(1)
                Text("· \(r.engine)").font(.caption2).foregroundColor(Theme.dim.opacity(0.7)).lineLimit(1)
                Spacer()
                Button("Open page") { browse = BookDetailView.BrowseTarget(url: r.page, name: r.domain) }.font(.caption.bold()).buttonStyle(.borderless)
            }
        }
        .padding(.vertical, 6)
    }

    func tag(_ t: String, filled: Bool = false) -> some View {
        Text(t).font(.system(size: 10, weight: .bold)).padding(.horizontal, 6).padding(.vertical, 2)
            .background(Capsule().fill(filled ? Theme.accent : Theme.card)).foregroundColor(filled ? Palette.onAccent : Theme.ink)
    }
}
