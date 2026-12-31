import SwiftUI
import UIKit

// MARK: - Source registry (Shared/sources.json, bundled in both apps)

struct SourceEntry: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var type: String            // live · link
    var adapter: String         // builtin · opds · mediawiki · librivox · arxiv · otl · hal · storyweaver · hindawi · link
    var builtin: String = ""
    var url: String = ""
    var host: String = ""
    var site: String = ""
    var category: String = "general"
    var languages: [String] = ["*"]
    var flag: String = ""
    var defaultOn: Bool = true
    var islamic: Bool = false
    var verified: String?
    var check: String?
    var note: String = ""

    var isLive: Bool { type == "live" }
    var domain: String { URL(string: site.isEmpty ? url : site)?.host ?? "" }
    func link(_ q: String) -> URL? {
        let enc = q.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? q
        return URL(string: url.replacingOccurrences(of: "{q}", with: enc))
    }
}

private struct RegistryFile: Codable { var version: Int; var sources: [SourceEntry]; var blocklist: [String]? }

final class SourceRegistry: ObservableObject {
    static let shared = SourceRegistry()
    @Published private(set) var entries: [SourceEntry] = []
    @Published private var off: Set<String> = []
    @Published private var on: Set<String> = []
    private(set) var blocklist: [String] = []

    static let categories: [(String, String)] = [("general", "General · عام"), ("arabic", "Arabic · عربي"), ("christian", "Christian · مسيحي"), ("academic", "Academic · أكاديمي"),
                                                  ("national", "World libraries · مكتبات وطنية"), ("children", "Children · أطفال"), ("comics", "Comics · كوميكس"), ("audio", "Audio · صوتي"),
                                                  ("papers", "Papers · أبحاث"), ("islamic", "Islamic · إسلامي")]

    init() {
        if let u = Bundle.main.url(forResource: "sources", withExtension: "json"), let d = try? Data(contentsOf: u),
           let f = try? JSONDecoder().decode(RegistryFile.self, from: d) {
            entries = f.sources; blocklist = f.blocklist ?? []
        }
        off = Set(UserDefaults.standard.stringArray(forKey: "sources.off") ?? [])
        on = Set(UserDefaults.standard.stringArray(forKey: "sources.on") ?? [])
    }

    func isOn(_ e: SourceEntry) -> Bool {
        if e.islamic && !ContentFilter.showIslamic { return false }
        if off.contains(e.id) { return false }
        return e.defaultOn || on.contains(e.id)
    }
    func set(_ e: SourceEntry, _ v: Bool) {
        if v { off.remove(e.id); if !e.defaultOn { on.insert(e.id) } } else { off.insert(e.id); on.remove(e.id) }
        UserDefaults.standard.set(Array(off), forKey: "sources.off")
        UserDefaults.standard.set(Array(on), forKey: "sources.on")
    }
    func entry(_ id: String) -> SourceEntry? { entries.first { $0.id == id } }
    var liveCount: Int { entries.filter(\.isLive).count }

    /// Live sources for the language filter: a source whose languages don't include a chosen language is skipped.
    func wanted(_ e: SourceEntry) -> Bool {
        guard isOn(e) else { return false }
        let sel = LangFilter.active
        if sel.isEmpty || e.languages.contains("*") { return true }
        return !sel.isDisjoint(with: Set(e.languages))
    }
    var linkSources: [SourceEntry] { entries.filter { !$0.isLive && wanted($0) } }
    var extraLive: [SourceEntry] { entries.filter { $0.isLive && $0.adapter != "builtin" && wanted($0) } }
    func builtinOn(_ id: String) -> Bool { entries.first(where: { $0.builtin == id || $0.id == id }).map(wanted) ?? true }

    func blocked(_ url: URL?) -> Bool {
        guard let s = url?.absoluteString.lowercased() else { return false }
        return blocklist.contains { s.contains($0) } || WebSearch.blocked.contains { s.contains($0) }
    }
}

// MARK: - Book languages filter (Settings › Book languages)

enum LangFilter {
    static var selected: Set<String> {
        get { Set(UserDefaults.standard.stringArray(forKey: "bookLanguages") ?? []) }
        set { UserDefaults.standard.set(Array(newValue), forKey: "bookLanguages") }
    }
    static var hideUnknown: Bool {
        get { UserDefaults.standard.bool(forKey: "hideUnknownLanguage") }
        set { UserDefaults.standard.set(newValue, forKey: "hideUnknownLanguage") }
    }
    /// "Show all" chip: bypass for this session.
    static var bypass = false
    static var active: Set<String> { bypass ? [] : selected }

    static let codes3: [String: String] = ["eng": "en", "ara": "ar", "fre": "fr", "fra": "fr", "ger": "de", "deu": "de", "spa": "es", "ita": "it", "rus": "ru", "por": "pt",
        "lat": "la", "gre": "el", "ell": "el", "grc": "el", "pol": "pl", "chi": "zh", "zho": "zh", "jpn": "ja", "heb": "he", "per": "fa", "fas": "fa", "ukr": "uk", "dut": "nl",
        "nld": "nl", "swe": "sv", "cze": "cs", "ces": "cs", "tur": "tr", "arm": "hy", "hye": "hy", "kor": "ko", "hun": "hu", "rum": "ro", "ron": "ro", "srp": "sr", "ben": "bn",
        "tam": "ta", "vie": "vi", "cat": "ca", "dan": "da", "nor": "no", "fin": "fi", "cop": "cop", "syr": "syr", "hin": "hi", "urd": "ur", "ind": "id", "msa": "ms", "may": "ms"]
    static let names: [String: String] = ["english": "en", "arabic": "ar", "french": "fr", "german": "de", "spanish": "es", "italian": "it", "russian": "ru", "portuguese": "pt",
        "latin": "la", "greek": "el", "polish": "pl", "chinese": "zh", "japanese": "ja", "hebrew": "he", "persian": "fa", "dutch": "nl", "coptic": "cop", "syriac": "syr",
        "العربية": "ar", "عربي": "ar", "الإنجليزية": "en"]

    static func code(_ raw: String) -> String {
        let l = raw.lowercased().trimmingCharacters(in: .whitespaces)
        if l.isEmpty { return "" }
        if let n = names[l] { return n }
        let head = String(l.split(whereSeparator: { $0 == "-" || $0 == "_" || $0 == "," || $0 == ";" }).first ?? Substring(l))
        if head.count == 3, let c = codes3[head] { return c }
        if head.count == 2 { return head }
        return names.first { l.hasPrefix($0.key) }?.value ?? head
    }
    static func code(of b: CatalogBook) -> String {
        let c = code(b.language)
        if !c.isEmpty { return c }
        return TextTools.looksArabic(b.title) ? "ar" : ""
    }
    static func allows(_ b: CatalogBook) -> Bool {
        let sel = active
        if sel.isEmpty { return true }
        let c = code(of: b)
        if c.isEmpty { return !hideUnknown }
        return sel.contains(c)
    }
    static func allowsCode(_ raw: String) -> Bool {
        let sel = active
        if sel.isEmpty { return true }
        let c = code(raw)
        if c.isEmpty { return !hideUnknown }
        return sel.contains(c)
    }
    static let pinned = ["ar", "en"]
    static let all: [String] = ["ar", "en", "fr", "de", "es", "it", "ru", "pt", "el", "la", "cop", "syr", "pl", "nl", "sv", "da", "no", "fi", "cs", "hu", "ro", "sr", "uk",
                                "tr", "fa", "he", "hy", "hi", "ur", "bn", "ta", "zh", "ja", "ko", "vi", "id", "ms", "ca"]
    static func label(_ c: String) -> String {
        if c == "cop" { return "Coptic · القبطية" }
        if c == "syr" { return "Syriac · السريانية" }
        let en = Locale(identifier: "en").localizedString(forLanguageCode: c) ?? c
        let native = Locale(identifier: c).localizedString(forLanguageCode: c) ?? ""
        return native.isEmpty || native == en ? en : "\(en) · \(native)"
    }
    static var summary: String {
        let s = selected
        if s.isEmpty { return "All languages" }
        return s.sorted { (pinned.firstIndex(of: $0) ?? 99, $0) < (pinned.firstIndex(of: $1) ?? 99, $1) }
            .map { Locale(identifier: "en").localizedString(forLanguageCode: $0) ?? $0 }.joined(separator: ", ")
    }
}

/// "Filtered: Arabic, English · Show all" chip on result screens.
struct LanguageChip: View {
    var onChange: () -> Void
    @State private var bypass = LangFilter.bypass
    var body: some View {
        if !LangFilter.selected.isEmpty {
            Button {
                LangFilter.bypass.toggle(); bypass = LangFilter.bypass; onChange()
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "line.3.horizontal.decrease.circle")
                    Text(bypass ? "Showing all languages · Filter again" : "Filtered: \(LangFilter.summary) · Show all").lineLimit(1)
                }
                .font(.caption.weight(.semibold)).foregroundColor(Theme.ink)
                .padding(.horizontal, 12).padding(.vertical, 6)
                .background(Capsule().fill(Theme.ink.opacity(0.12)))
            }.buttonStyle(.plain)
        }
    }
}

struct LanguageSettingsView: View {
    @State private var selected = LangFilter.selected
    @State private var hideUnknown = LangFilter.hideUnknown
    @State private var q = ""
    var shown: [String] {
        let l = LangFilter.all.filter { q.isEmpty || LangFilter.label($0).lowercased().contains(q.lowercased()) }
        return l
    }
    var body: some View {
        List {
            Section {
                Button { selected = [] ; save() } label: {
                    HStack { Text("All languages"); Spacer(); if selected.isEmpty { Image(systemName: "checkmark") } }
                }.foregroundColor(Theme.ink)
                Toggle("Hide unknown language", isOn: $hideUnknown).tint(Theme.accent).onChange(of: hideUnknown) { v in LangFilter.hideUnknown = v }
            } footer: { Text("Lists show only books in the chosen languages. Books whose language is unknown stay visible unless you hide them. Books on My Shelf are never hidden.") }
            Section("Languages") {
                ForEach(shown, id: \.self) { c in
                    Button {
                        if selected.contains(c) { selected.remove(c) } else { selected.insert(c) }
                        save()
                    } label: {
                        HStack { Text(LangFilter.label(c)); Spacer(); if selected.contains(c) { Image(systemName: "checkmark") } }
                    }.foregroundColor(Theme.ink)
                }
            }
        }
        .searchable(text: $q, prompt: "Search languages")
        .navigationTitle("Book languages")
    }
    func save() { LangFilter.selected = selected; LangFilter.bypass = false }
}

struct SourcesSettingsView: View {
    @ObservedObject var reg = SourceRegistry.shared
    @State private var cat = "all"
    @State private var q = ""
    var list: [SourceEntry] {
        reg.entries.filter { (cat == "all" || $0.category == cat) && (q.isEmpty || $0.name.lowercased().contains(q.lowercased())) && (!$0.islamic || ContentFilter.showIslamic) }
    }
    var body: some View {
        List {
            Section {
                Text("\(reg.entries.count) sources · \(reg.liveCount) live").font(.headline)
                Text("Live sources are searched inside Libra. The others appear as “Search on …” rows in Where to find it. Free, legal sources only.").font(.caption).foregroundColor(Theme.dim)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        chip("all", "All")
                        ForEach(SourceRegistry.categories, id: \.0) { c in if c.0 != "islamic" || ContentFilter.showIslamic { chip(c.0, c.1) } }
                    }
                }
            }
            Section {
                ForEach(list) { e in
                    Toggle(isOn: Binding(get: { reg.isOn(e) }, set: { reg.set(e, $0) })) {
                        HStack(spacing: 10) {
                            SourceIcon(domain: e.domain, name: e.name, size: 22)
                            VStack(alignment: .leading, spacing: 2) {
                                Text((e.flag.isEmpty ? "" : e.flag + " ") + e.name).lineLimit(1)
                                Text((e.isLive ? "Live" : "Link") + " · " + (e.languages.contains("*") ? "all languages" : e.languages.joined(separator: ", ")) + (e.verified == nil ? " · unverified" : ""))
                                    .font(.caption2).foregroundColor(Theme.dim)
                            }
                        }
                    }.tint(Theme.accent)
                }
            }
        }
        .searchable(text: $q, prompt: "Search sources")
        .navigationTitle("Sources")
    }
    func chip(_ k: String, _ t: String) -> some View {
        Button(t) { cat = k }.font(.caption.weight(.semibold)).padding(.horizontal, 12).padding(.vertical, 6)
            .background(Capsule().fill(cat == k ? Theme.accent : Theme.ink.opacity(0.1))).foregroundColor(cat == k ? Palette.onAccent : Theme.ink).buttonStyle(.plain)
    }
}

// MARK: - Site icons (favicon fetched at runtime, cached; fallback: initial in a circle)

final class FaviconCache {
    static let shared = FaviconCache()
    private let mem = NSCache<NSString, UIImage>()
    private var misses = Set<String>()
    private let dir: URL = {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("favicons", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }()

    func cached(_ domain: String) -> UIImage? {
        if let i = mem.object(forKey: domain as NSString) { return i }
        if let i = UIImage(contentsOfFile: dir.appendingPathComponent(domain + ".png").path) { mem.setObject(i, forKey: domain as NSString); return i }
        return nil
    }

    func icon(_ domain: String) async -> UIImage? {
        guard !domain.isEmpty else { return nil }
        if let c = cached(domain) { return c }
        if misses.contains(domain) { return nil }
        var candidates = ["https://\(domain)/apple-touch-icon.png"]
        if let html = try? await Net.text(URL(string: "https://\(domain)/")!) {
            for tag in Formats.matches(html, "<link[^>]+rel=[\"'][^\"']*icon[^\"']*[\"'][^>]*>") {
                if let h = Formats.attr(tag, "href"), let u = URL(string: h, relativeTo: URL(string: "https://\(domain)/")) { candidates.append(u.absoluteString) }
            }
        }
        candidates.append("https://\(domain)/favicon.ico")
        for c in candidates {
            guard let u = URL(string: c), let d = try? await Net.data(u), d.count > 60, let img = UIImage(data: d), img.size.width >= 8 else { continue }
            let r = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 64)).image { _ in img.draw(in: CGRect(x: 0, y: 0, width: 64, height: 64)) }
            if let png = r.pngData() { try? png.write(to: dir.appendingPathComponent(domain + ".png")) }
            mem.setObject(r, forKey: domain as NSString)
            return r
        }
        misses.insert(domain)
        return nil
    }
}

struct SourceIcon: View {
    let domain: String
    let name: String
    var size: CGFloat = 18
    @State private var img: UIImage?
    var body: some View {
        Group {
            if let img { Image(uiImage: img).resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: size * 0.22)) }
            else {
                Circle().fill(Self.color(name)).overlay(Text(String(name.prefix(1)).uppercased()).font(.system(size: size * 0.5, weight: .bold)).foregroundColor(.white))
            }
        }
        .frame(width: size, height: size)
        .task(id: domain) { img = FaviconCache.shared.cached(domain); if img == nil { img = await FaviconCache.shared.icon(domain) } }
        .accessibilityHidden(true)
    }
    static func color(_ s: String) -> Color {
        let palette: [Color] = [Color(red: 0.36, green: 0.42, blue: 0.75), Color(red: 0.7, green: 0.35, blue: 0.35), Color(red: 0.55, green: 0.4, blue: 0.7),
                                Color(red: 0.75, green: 0.55, blue: 0.25), Color(red: 0.3, green: 0.5, blue: 0.65), Color(red: 0.6, green: 0.45, blue: 0.35)]
        let h = s.unicodeScalars.reduce(0) { ($0 &* 31 &+ Int($1.value)) & 0xffff }
        return palette[h % palette.count]
    }
}

extension BookSource {
    /// Site of each catalog source, for its icon.
    var domain: String {
        switch self {
        case .gutenberg: return "www.gutenberg.org"
        case .standardEbooks: return "standardebooks.org"
        case .openLibrary: return "openlibrary.org"
        case .internetArchive: return "archive.org"
        case .doab: return "directory.doabooks.org"
        case .oapen: return "library.oapen.org"
        case .wikisourceEn, .wikisourceAr, .wikisourceOther: return "wikisource.org"
        case .loc, .wdl: return "www.loc.gov"
        case .hathi: return "www.hathitrust.org"
        case .gallica: return "gallica.bnf.fr"
        case .ndl: return "ndlsearch.ndl.go.jp"
        case .googleBooks: return "books.google.com"
        case .hindawi: return "www.hindawi.org"
        case .librivox: return "librivox.org"
        case .arxiv: return "arxiv.org"
        case .registry, .opds, .web, .imported: return ""
        }
    }
}

extension CatalogBook {
    var sourceDomain: String { source == .registry || source == .opds || source == .web ? (pageURL?.host ?? "") : source.domain }
    var sourceName: String { source == .registry ? (license.isEmpty ? (pageURL?.host ?? "") : license) : source.label }
}

// MARK: - Live adapters for registry sources

extension Catalogs {
    /// Federated-search sources from the registry (keyless APIs / OPDS), beyond the built-in ones.
    static func registrySources(_ q: String) -> [Source] {
        SourceRegistry.shared.extraLive.map { e in
            Source(id: e.id, label: (e.flag.isEmpty ? "" : e.flag + " ") + e.name, world: e.category == "national") { await runLive(e, q) }
        }
    }

    static func runLive(_ e: SourceEntry, _ q: String) async -> [CatalogBook] {
        switch e.adapter {
        case "mediawiki": return await wikisource(search: q, host: e.host, limit: 8)
        case "opds": guard let u = e.link(q) else { return [] }; return await opdsDirect(u, entry: e)
        case "librivox": return await librivox(q)
        case "arxiv": return await arxiv(q)
        case "otl": return await openTextbooks(q)
        case "hal": return await hal(q)
        case "storyweaver": return await storyweaver(q)
        case "hindawi": return await hindawi(q)
        default: return []
        }
    }

    /// An OPDS search URL fetched directly (free acquisitions only; buy/borrow/sample links ignored).
    static func opdsDirect(_ url: URL, entry: SourceEntry) async -> [CatalogBook] {
        guard let d = try? await Net.data(url) else { return [] }
        let feed = AtomParser.parse(d)
        return feed.entries.compactMap { e -> CatalogBook? in
            var files: [BookFile] = []
            var cover: URL?
            for l in e.links {
                guard let u = URL(string: l.href, relativeTo: url)?.absoluteURL else { continue }
                if l.rel.contains("image") { if cover == nil || l.rel.hasSuffix("thumbnail") { cover = u }; continue }
                let r = l.rel
                guard r == "http://opds-spec.org/acquisition" || r == "http://opds-spec.org/acquisition/open-access" else { continue }
                if let f = Formats.format(forMime: l.type) { files.append(BookFile(url: u, format: f)) }
            }
            guard !files.isEmpty else { return nil }
            var b = CatalogBook(id: "\(entry.id)-" + (e.id.isEmpty ? e.title : e.id), title: e.title, author: e.author, source: .registry, coverURL: cover,
                                language: e.language.isEmpty ? (entry.languages.first == "*" ? "" : entry.languages.first ?? "") : e.language,
                                subjects: e.categories, summary: e.summary, license: entry.name, pageURL: URL(string: entry.site), files: files)
            b.registryID = entry.id
            return b
        }
    }

    static func librivox(_ q: String) async -> [CatalogBook] {
        let u = Net.url("https://librivox.org/api/feed/audiobooks/", ["title": "^" + q, "format": "json", "limit": "15"])
        guard let o = try? await Net.json(u) as? [String: Any], let books = o["books"] as? [[String: Any]] else { return [] }
        return books.compactMap { r in
            guard let id = r["id"] as? String, let t = r["title"] as? String else { return nil }
            let authors = ((r["authors"] as? [[String: Any]]) ?? []).map { "\($0["first_name"] as? String ?? "") \($0["last_name"] as? String ?? "")".trimmingCharacters(in: .whitespaces) }
            var b = CatalogBook(id: "lv-" + id, title: t, author: authors.joined(separator: ", "), source: .librivox, language: LangFilter.code((r["language"] as? String) ?? ""),
                                summary: TextTools.plain((r["description"] as? String) ?? ""), license: "Public domain audiobook (LibriVox)",
                                pageURL: (r["url_librivox"] as? String).flatMap(URL.init(string:)))
            b.readOnlineURL = b.pageURL
            b.isAudio = true
            return b
        }
    }

    static func arxiv(_ q: String) async -> [CatalogBook] {
        let u = Net.url("https://export.arxiv.org/api/query", ["search_query": "all:" + q, "max_results": "15"])
        guard let d = try? await Net.data(u) else { return [] }
        return AtomParser.parse(d).entries.compactMap { e in
            let pdf = e.links.first { $0.type == "application/pdf" || $0.href.contains("/pdf/") }.flatMap { URL(string: $0.href) }
            var b = CatalogBook(id: "arxiv-" + e.id, title: e.title.replacingOccurrences(of: "\n", with: " "), author: e.author, source: .arxiv, language: "en",
                                summary: e.summary, license: "arXiv (author licence)", pageURL: URL(string: e.id), files: pdf.map { [BookFile(url: $0, format: "pdf")] } ?? [])
            b.isPaper = true
            return b
        }
    }

    static func openTextbooks(_ q: String) async -> [CatalogBook] {
        guard let o = try? await Net.json(Net.url("https://open.umn.edu/opentextbooks/textbooks.json", ["term": q])) as? [String: Any],
              let data = o["data"] as? [[String: Any]] else { return [] }
        return data.prefix(15).compactMap { r in
            guard let t = r["title"] as? String, let page = (r["url"] as? String).flatMap(URL.init(string:)) else { return nil }
            let pdf = ((r["formats"] as? [[String: Any]]) ?? []).first { ($0["type"] as? String) == "PDF" && (($0["url"] as? String) ?? "").lowercased().hasSuffix(".pdf") }?["url"] as? String
            let authors = ((r["contributors"] as? [[String: Any]]) ?? []).compactMap { c -> String? in
                let n = "\(c["first_name"] as? String ?? "") \(c["last_name"] as? String ?? "")".trimmingCharacters(in: .whitespaces); return n.isEmpty ? nil : n }
            var b = CatalogBook(id: "otl-\(r["id"] ?? t)", title: t, author: authors.prefix(2).joined(separator: ", "), source: .registry, language: LangFilter.code((r["language"] as? String) ?? "en"),
                                summary: TextTools.plain((r["description"] as? String) ?? ""), license: "Open Textbook Library · " + ((r["license"] as? String) ?? "open licence"), pageURL: page,
                                files: pdf.flatMap(URL.init(string:)).map { [BookFile(url: $0, format: "pdf")] } ?? [])
            b.registryID = "otl"
            if b.files.isEmpty { b.readOnlineURL = page }
            return b
        }
    }

    static func hal(_ q: String) async -> [CatalogBook] {
        let u = Net.url("https://api.archives-ouvertes.fr/search/", ["q": q, "fq": "docType_s:OUV", "fl": "title_s,authFullName_s,files_s,uri_s,language_s,thumbId_i", "rows": "15", "wt": "json"])
        guard let o = try? await Net.json(u) as? [String: Any], let r = o["response"] as? [String: Any], let docs = r["docs"] as? [[String: Any]] else { return [] }
        return docs.compactMap { d in
            guard let t = (d["title_s"] as? [String])?.first, let uri = (d["uri_s"] as? String).flatMap(URL.init(string:)) else { return nil }
            let files = ((d["files_s"] as? [String]) ?? []).compactMap(URL.init(string:)).filter { $0.pathExtension.lowercased() == "pdf" }.prefix(1).map { BookFile(url: $0, format: "pdf") }
            var b = CatalogBook(id: "hal-" + uri.absoluteString, title: t, author: ((d["authFullName_s"] as? [String]) ?? []).prefix(2).joined(separator: ", "), source: .registry,
                                coverURL: (d["thumbId_i"] as? Int).flatMap { URL(string: "https://thumb.ccsd.cnrs.fr/\($0)/medium") },
                                language: (d["language_s"] as? [String])?.first ?? "", license: "HAL open archive", pageURL: uri, files: Array(files))
            b.registryID = "hal"
            if b.files.isEmpty { b.readOnlineURL = uri }
            return b
        }
    }

    static func storyweaver(_ q: String) async -> [CatalogBook] {
        guard let o = try? await Net.json(Net.url("https://storyweaver.org.in/api/v1/books-search", ["query": q, "per_page": "15"])) as? [String: Any],
              let data = o["data"] as? [[String: Any]] else { return [] }
        return data.compactMap { r in
            guard let t = r["title"] as? String, let slug = r["slug"] as? String else { return nil }
            let cover = ((r["coverImage"] as? [String: Any])?["sizes"] as? [[String: Any]])?.dropFirst(2).first?["url"] as? String
            var b = CatalogBook(id: "sw-" + slug, title: t, author: ((r["authors"] as? [[String: Any]]) ?? []).compactMap { $0["name"] as? String }.joined(separator: ", "),
                                source: .registry, coverURL: cover.flatMap(URL.init(string:)), language: LangFilter.code((r["language"] as? String) ?? ""),
                                summary: (r["description"] as? String) ?? "", license: "StoryWeaver · Creative Commons", pageURL: URL(string: "https://storyweaver.org.in/en/stories/\(slug)"))
            b.readOnlineURL = b.pageURL
            b.registryID = "storyweaver"
            return b
        }
    }

    /// Hindawi Foundation: free Arabic books it publishes itself, with its own EPUB/PDF downloads.
    static func hindawi(_ q: String) async -> [CatalogBook] {
        guard let enc = q.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed), let u = URL(string: "https://www.hindawi.org/search/keyword/\(enc)/"),
              let html = try? await Net.text(u) else { return [] }
        let section = html.components(separatedBy: "<h2>الكتب</h2>").dropFirst().first ?? html
        var out: [CatalogBook] = []
        for li in Formats.matches(section, "<li>(.*?)</li>", group: 1) {
            guard let id = Formats.matches(li, "href='/books/(\\d+)/'", group: 1).first,
                  let title = Formats.matches(li, "href='/books/\\d+/'>(.*?)</a>", group: 1).first else { continue }
            let author = Formats.matches(li, "href='/contributors/\\d+/'>(.*?)</a>", group: 1).map { TextTools.decodeEntities($0) }.joined(separator: "، ")
            var b = CatalogBook(id: "hindawi-" + id, title: TextTools.decodeEntities(title), author: author, source: .hindawi,
                                coverURL: URL(string: "https://downloads.hindawi.org/covers/304x406/\(id).jpg"), language: "ar",
                                license: "مؤسسة هنداوي · تنزيل مجاني من الناشر", pageURL: URL(string: "https://www.hindawi.org/books/\(id)/"),
                                files: [BookFile(url: URL(string: "https://downloads.hindawi.org/books/\(id).epub")!, format: "epub"),
                                        BookFile(url: URL(string: "https://downloads.hindawi.org/books/\(id).pdf")!, format: "pdf")])
            b.registryID = "hindawi"
            out.append(b)
            if out.count >= 30 { break }
        }
        return out
    }
}

extension Catalogs {
    /// One rule for every list: Islamic filter, book-language filter and the pirate blocklist.
    static func keep(_ b: CatalogBook) -> Bool {
        if ContentFilter.hides(b) { return false }
        if !LangFilter.allows(b) { return false }
        let reg = SourceRegistry.shared
        if reg.blocked(b.pageURL) || b.files.contains(where: { reg.blocked($0.url) }) { return false }
        return true
    }
}
