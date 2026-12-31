import SwiftUI

// MARK: - Curated sections (Shared/sections.json): Heritage, Stories & Novels, Literature, Egyptology

struct SectionQuery: Codable, Hashable {
    var type: String            // hindawi · wikisource · gutenberg · ia · standardebooks · storyweaver · wdl
    var q: String?
    var host: String?
    var titles: [String]?
    var topic: String?
    var search: String?
    var languages: String?
    var rows: Int?
}
struct SectionRow: Codable, Hashable, Identifiable {
    var id: String { titleEn }
    var titleAr: String
    var titleEn: String
    var islamic: Bool = false
    var lang: String = ""
    var queries: [SectionQuery]
}
struct SectionLink: Codable, Hashable { var site: String; var url: String }
struct LibraSection: Codable, Hashable, Identifiable {
    var id: String
    var titleAr: String
    var titleEn: String
    var featured: Bool?
    var rows: [SectionRow]
    var links: [SectionLink]?
}
private struct SectionsFile: Codable { var sections: [LibraSection] }

enum Sections {
    static let all: [LibraSection] = {
        guard let u = Bundle.main.url(forResource: "sections", withExtension: "json"), let d = try? Data(contentsOf: u),
              let f = try? JSONDecoder().decode(SectionsFile.self, from: d) else { return [] }
        return f.sections
    }()
    static func visibleRows(_ s: LibraSection) -> [SectionRow] {
        s.rows.filter { (!$0.islamic || ContentFilter.showIslamic) && ($0.lang.isEmpty || LangFilter.active.isEmpty || LangFilter.active.contains($0.lang)) }
    }

    static func run(_ q: SectionQuery) async -> [CatalogBook] {
        switch q.type {
        case "hindawi": return await Catalogs.hindawi(q.q ?? "")
        case "wikisource": return (q.titles ?? []).map { Catalogs.wikisourceBook($0, host: q.host ?? "ar", author: "ويكي مصدر") }
        case "gutenberg": return await Catalogs.gutenberg(search: q.search ?? "", topic: q.topic ?? "", languages: q.languages ?? "")
        case "ia": return await Catalogs.internetArchive(query: q.q ?? "", rows: q.rows ?? 24)
        case "standardebooks": return await Catalogs.standardEbooks(search: q.q ?? "")
        case "storyweaver": return await Catalogs.storyweaver(q.q ?? "")
        case "wdl": return await Catalogs.loc(search: q.q ?? "", worldDigitalLibrary: true)
        default: return []
        }
    }
}

/// Streams one row: each query's results appear as they arrive.
@MainActor
final class RowLoader: ObservableObject {
    @Published var books: [CatalogBook] = []
    @Published var loading = false
    private var started = false
    func load(_ row: SectionRow) {
        guard !started else { return }
        started = true; loading = true
        Task {
            await withTaskGroup(of: [CatalogBook].self) { g in
                for q in row.queries { g.addTask { await Timeout.run(15) { await Sections.run(q) } ?? [] } }
                for await r in g {
                    var seen = Set(books.map(\.id))
                    let add = r.filter { Catalogs.keep($0) && seen.insert($0.id).inserted }
                    withAnimation(.easeOut(duration: 0.3)) { books += add }
                }
            }
            loading = false
        }
    }
}

struct SectionRowView: View {
    let row: SectionRow
    @StateObject private var loader = RowLoader()
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text(row.titleAr == row.titleEn ? row.titleEn : "\(row.titleAr) · \(row.titleEn)").font(.headline).foregroundColor(.white)
                if loader.loading { ProgressView().scaleEffect(0.6) }
                Spacer()
                if !loader.books.isEmpty { Text("\(loader.books.count)").font(.caption).foregroundColor(Theme.dim) }
            }.padding(.horizontal)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) {
                    if loader.books.isEmpty && loader.loading { ForEach(0..<4, id: \.self) { _ in ShimmerTile() } }
                    ForEach(loader.books) { BookTile(book: $0) }
                    if loader.books.isEmpty && !loader.loading { Text("Nothing found in the chosen languages.").font(.caption).foregroundColor(Theme.dim).padding() }
                }.padding(.horizontal)
            }
        }
        .onAppear { loader.load(row) }
    }
}

struct SectionScreen: View {
    let section: LibraSection
    @EnvironmentObject var router: Router
    @State private var refresh = 0
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                LanguageChip { refresh += 1 }.padding(.horizontal)
                ForEach(Sections.visibleRows(section)) { r in SectionRowView(row: r) }
                if let links = section.links, !links.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("More on the web · المزيد").font(.headline)
                        ForEach(links, id: \.url) { l in
                            Button { if let u = URL(string: l.url) { router.browse(u, l.site) } } label: { SourceRow(name: l.site, domain: URL(string: l.url)?.host ?? "", trailing: "arrow.up.right.square") }.buttonStyle(.plain)
                        }
                    }.padding(.horizontal)
                }
            }.padding(.vertical).id(refresh)
        }
        .background(Theme.bg)
        .navigationTitle(section.titleAr)
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// A row with the site's icon and name (Where to find it, Buy, sources).
struct SourceRow: View {
    let name: String
    let domain: String
    var detail: String = ""
    var trailing: String = "chevron.right"
    var body: some View {
        HStack(spacing: 10) {
            SourceIcon(domain: domain, name: name, size: 22)
            VStack(alignment: .leading, spacing: 2) {
                Text(name).foregroundColor(.white).lineLimit(1)
                if !detail.isEmpty { Text(detail).font(.caption).foregroundColor(Theme.dim).lineLimit(2) }
            }
            Spacer()
            Image(systemName: trailing).foregroundColor(Theme.dim)
        }
        .padding(12).background(RoundedRectangle(cornerRadius: 10).fill(Theme.card))
    }
}

struct ShimmerTile: View {
    @State private var phase: CGFloat = -1
    var body: some View {
        RoundedRectangle(cornerRadius: 6).fill(Theme.card).frame(width: 110, height: 165)
            .overlay(
                LinearGradient(colors: [.clear, Color.white.opacity(0.08), .clear], startPoint: .leading, endPoint: .trailing)
                    .offset(x: phase * 140).mask(RoundedRectangle(cornerRadius: 6))
            )
            .onAppear {
                guard !UIAccessibility.isReduceMotionEnabled else { return }
                withAnimation(.linear(duration: 1.2).repeatForever(autoreverses: false)) { phase = 1 }
            }
    }
}

/// Discover: the collections grid.
struct CollectionsGrid: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Collections · مجموعات").font(.title3).bold().foregroundColor(.white).padding(.horizontal)
            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                ForEach(Sections.all.filter { $0.featured != true }) { s in
                    NavigationLink(destination: SectionScreen(section: s)) { card(s.titleAr, s.titleEn, icon(s.id)) }.buttonStyle(.plain)
                }
                NavigationLink(destination: PopeShenoudaView()) { card("كتب البابا شنودة الثالث", "Pope Shenouda III", "cross") }.buttonStyle(.plain)
                NavigationLink(destination: BookFairView()) { card("كتب معرض الكتاب", "Book Fair books", "building.columns") }.buttonStyle(.plain)
                NavigationLink(destination: ComicsView()) { card("كوميكس وروايات الجيب", "Comics & Pocket novels", "book.closed") }.buttonStyle(.plain)
            }.padding(.horizontal)
        }
    }
    func icon(_ id: String) -> String {
        switch id { case "heritage": return "scroll"; case "literature": return "text.book.closed"; case "egyptology": return "triangle"; default: return "books.vertical" }
    }
    func card(_ ar: String, _ en: String, _ icon: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Image(systemName: icon).font(.title3).foregroundColor(.white)
            Text(ar).font(.subheadline.bold()).foregroundColor(.white).lineLimit(1)
            Text(en).font(.caption).foregroundColor(Theme.dim).lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(14)
        .background(RoundedRectangle(cornerRadius: 14).fill(LinearGradient(colors: [Color.white.opacity(0.10), Color.white.opacity(0.04)], startPoint: .topLeading, endPoint: .bottomTrailing)))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(Color.white.opacity(0.12), lineWidth: 1))
    }
}

/// Discover: the featured "Stories & Novels" section shown inline near the top.
struct FeaturedSection: View {
    var body: some View {
        if let s = Sections.all.first(where: { $0.featured == true }) {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("\(s.titleAr) · \(s.titleEn)").font(.title3).bold().foregroundColor(.white)
                    Spacer()
                    NavigationLink("See all") { SectionScreen(section: s) }.font(.subheadline)
                }.padding(.horizontal)
                ForEach(Sections.visibleRows(s).prefix(3)) { r in SectionRowView(row: r) }
            }
        }
    }
}

// MARK: - Metadata catalogs (copyrighted books: links only)

struct CatalogSourceLink: Codable, Hashable { var site: String; var url: String; var kind: String?; var lang: String?; var verified: Bool? }

struct PSBook: Codable, Hashable, Identifiable {
    var id: String
    var title: String
    var titleEn: String?
    var category: String
    var year: String
    var sources: [CatalogSourceLink]
    var note: String?
    var lang: String?
}
private struct PSFile: Codable { var author: String; var note: String; var searchSites: [CatalogSourceLink]; var books: [PSBook] }

enum PopeShenouda {
    static let file: (books: [PSBook], search: [CatalogSourceLink], note: String) = {
        guard let u = Bundle.main.url(forResource: "pope_shenouda", withExtension: "json"), let d = try? Data(contentsOf: u),
              let f = try? JSONDecoder().decode(PSFile.self, from: d) else { return ([], [], "") }
        return (f.books, f.searchSites, f.note)
    }()
    static let order = ["روحيات", "لاهوت وعقيدة", "تأملات في الكتاب المقدس", "مناسبات كنسية", "صلوات ومزامير", "شخصيات الكتاب المقدس", "شخصيات كنسية",
                        "الخدمة والرعاية", "أسئلة وأجوبة", "مقالات ومحاضرات", "قصص", "مسابقات", "شعر"]
}

struct PopeShenoudaView: View {
    @State private var q = ""
    @State private var selected: PSBook?
    var books: [PSBook] {
        let n = TextTools.normalize(q)
        return PopeShenouda.file.books.filter { q.isEmpty || TextTools.normalize($0.title + " " + ($0.titleEn ?? "")).contains(n) }
    }
    var body: some View {
        List {
            Section {
                Text("فهرس كتب قداسة البابا شنودة الثالث مع روابط المواقع التي تنشرها. الكتب محفوظة الحقوق؛ يفتح ليبرا صفحة الكتاب في موقعه ولا ينسخ النص.")
                    .font(.caption).foregroundColor(Theme.dim)
                Text("\(PopeShenouda.file.books.count) عنوانًا · \(PopeShenouda.file.books.filter { $0.sources.contains { $0.verified == true } }.count) برابط مُتحقق منه").font(.caption2).foregroundColor(Theme.dim)
            }
            ForEach(PopeShenouda.order, id: \.self) { cat in
                let items = books.filter { $0.category == cat }
                if !items.isEmpty {
                    Section(cat) {
                        ForEach(items) { b in
                            Button { selected = b } label: {
                                HStack(spacing: 12) {
                                    GeneratedCover(title: b.title, author: "البابا شنودة الثالث").frame(width: 38, height: 56).clipShape(RoundedRectangle(cornerRadius: 4))
                                    VStack(alignment: .trailing, spacing: 3) {
                                        Text(b.title).foregroundColor(.white).multilineTextAlignment(.trailing)
                                        if let en = b.titleEn, en != b.title { Text(en).font(.caption).foregroundColor(Theme.dim) }
                                        Text(b.sources.isEmpty ? (b.year.isEmpty ? "" : b.year) : "موجود في \(b.sources.count) \(b.sources.count == 1 ? "مصدر" : "مصادر")" + (b.year.isEmpty ? "" : " · \(b.year)"))
                                            .font(.caption2).foregroundColor(Theme.dim)
                                    }.frame(maxWidth: .infinity, alignment: .trailing)
                                }
                            }
                        }
                    }
                }
            }
        }
        .environment(\.layoutDirection, .rightToLeft)
        .searchable(text: $q, prompt: "ابحث في كتب البابا شنودة")
        .navigationTitle("كتب البابا شنودة الثالث")
        .sheet(item: $selected) { b in MetaBookSheet(title: b.title, subtitle: [b.titleEn ?? "", b.year, b.category].filter { !$0.isEmpty }.joined(separator: " · "),
                                                     author: "البابا شنودة الثالث", links: b.sources, searchSites: PopeShenouda.file.search, rtl: true).preferredColorScheme(.dark) }
    }
}

/// Details for a metadata-only book: every place it is found, plus site searches and buy rows. No downloads.
struct MetaBookSheet: View {
    let title: String
    var subtitle: String = ""
    var author: String = ""
    var links: [CatalogSourceLink] = []
    var searchSites: [CatalogSourceLink] = []
    var stores: [CatalogSourceLink] = []
    var rtl = false
    @State private var browse: BookDetailView.BrowseTarget?
    @StateObject private var buy = BuyLoader()
    var body: some View {
        NavigationView {
            List {
                Section {
                    HStack(spacing: 14) {
                        GeneratedCover(title: title, author: author).frame(width: 90, height: 135).clipShape(RoundedRectangle(cornerRadius: 6)).shadow(radius: 8)
                        VStack(alignment: .leading, spacing: 6) {
                            Text(title).font(.title3.bold())
                            if !author.isEmpty { Text(author).foregroundColor(Theme.dim) }
                            if !subtitle.isEmpty { Text(subtitle).font(.caption).foregroundColor(Theme.dim) }
                            if !links.isEmpty { Text("Found in \(links.count) source\(links.count == 1 ? "" : "s")").font(.caption.bold()) }
                        }
                    }
                }
                if !links.isEmpty {
                    Section("Read · اقرأ") {
                        ForEach(links, id: \.url) { l in
                            Button { if let u = URL(string: l.url) { browse = .init(url: u, name: l.site) } } label: {
                                SourceRow(name: l.site, domain: URL(string: l.url)?.host ?? "", detail: (l.lang == "en" ? "English · " : "") + (l.verified == true ? "Link checked" : "Open page"), trailing: "safari")
                            }.buttonStyle(.plain)
                        }
                    }
                }
                Section("Search on · ابحث في") {
                    ForEach(searchSites + stores, id: \.url) { s in
                        Button { if let u = URL(string: s.url.replacingOccurrences(of: "{q}", with: title.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? title)) { browse = .init(url: u, name: s.site) } } label: {
                            SourceRow(name: s.site, domain: URL(string: s.url)?.host ?? "", trailing: "magnifyingglass")
                        }.buttonStyle(.plain)
                    }
                }
                BuySection(loader: buy, title: title, author: author, isbn: nil) { u, n in browse = .init(url: u, name: n) }
            }
            .environment(\.layoutDirection, rtl ? .rightToLeft : .leftToRight)
            .navigationBarTitleDisplayMode(.inline)
            .sheet(item: $browse) { b in BrowserView(start: b.url, siteName: b.name).environmentObject(LibraryStore.shared).preferredColorScheme(.dark) }
            .task { await buy.load(title: title, author: author, isbn: nil) }
        }
    }
}

// MARK: Book fairs

struct FairBook: Codable, Hashable, Identifiable { var id: String { title + author }; var title: String; var author: String; var publisher: String; var category: String; var source: String }
struct FairYear: Codable, Hashable { var year: String; var books: [FairBook] }
struct Fair: Codable, Hashable, Identifiable { var id: String; var name: String; var years: [FairYear]; var upcoming: String? }
private struct FairsFile: Codable { var note: String; var fairs: [Fair]; var stores: [CatalogSourceLink] }

enum BookFairs {
    static let file: (fairs: [Fair], stores: [CatalogSourceLink], note: String) = {
        guard let u = Bundle.main.url(forResource: "book_fairs", withExtension: "json"), let d = try? Data(contentsOf: u),
              let f = try? JSONDecoder().decode(FairsFile.self, from: d) else { return ([], [], "") }
        return (f.fairs, f.stores, f.note)
    }()
}

struct BookFairView: View {
    @State private var fair = BookFairs.file.fairs.first?.id ?? ""
    @State private var year = BookFairs.file.fairs.first?.years.last?.year ?? ""
    @State private var q = ""
    @State private var selected: FairBook?
    var current: Fair? { BookFairs.file.fairs.first { $0.id == fair } }
    var books: [FairBook] {
        let all = current?.years.first { $0.year == year }?.books ?? []
        let n = TextTools.normalize(q)
        return all.filter { q.isEmpty || TextTools.normalize($0.title + " " + $0.author).contains(n) }
    }
    var body: some View {
        List {
            Section {
                if BookFairs.file.fairs.count > 1 {
                    Picker("Fair", selection: $fair) { ForEach(BookFairs.file.fairs) { Text($0.name).tag($0.id) } }
                }
                Picker("Year", selection: $year) { ForEach(current?.years.map(\.year) ?? [], id: \.self) { Text($0).tag($0) } }.pickerStyle(.segmented)
                if let up = current?.upcoming { Text(up).font(.caption).foregroundColor(Theme.dim) }
                Text("Best-seller lists from news coverage. These books are under copyright: Libra links to stores and never downloads them.").font(.caption2).foregroundColor(Theme.dim)
            }
            ForEach(Array(Set(books.map(\.category))).sorted(), id: \.self) { cat in
                Section(cat) {
                    ForEach(books.filter { $0.category == cat }) { b in
                        Button { selected = b } label: {
                            HStack(spacing: 12) {
                                GeneratedCover(title: b.title, author: b.author).frame(width: 38, height: 56).clipShape(RoundedRectangle(cornerRadius: 4))
                                VStack(alignment: .trailing, spacing: 2) {
                                    Text(b.title).foregroundColor(.white)
                                    Text([b.author, b.publisher].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption).foregroundColor(Theme.dim)
                                }.frame(maxWidth: .infinity, alignment: .trailing)
                            }
                        }
                    }
                }
            }
        }
        .environment(\.layoutDirection, .rightToLeft)
        .searchable(text: $q, prompt: "ابحث في كتب المعرض")
        .navigationTitle("كتب معرض الكتاب")
        .sheet(item: $selected) { b in
            MetaBookSheet(title: b.title, subtitle: [b.publisher, "معرض \(year)"].filter { !$0.isEmpty }.joined(separator: " · "), author: b.author,
                          links: [CatalogSourceLink(site: "Source list (news)", url: b.source, kind: "page", lang: nil, verified: nil)], stores: BookFairs.file.stores, rtl: true)
                .preferredColorScheme(.dark)
        }
    }
}

// MARK: Comics & pocket novels

struct ComicIssue: Codable, Hashable { var n: Int; var title: String; var series: String }
struct ComicSeries: Codable, Hashable, Identifiable {
    var id: String; var name: String; var nameEn: String; var author: String; var publisher: String; var years: String; var line: String; var genre: String; var wiki: String
    var issues: [ComicIssue]; var data: String
}
struct PDComicSite: Codable, Hashable { var site: String; var url: String; var search: String?; var note: String?; var iaQuery: String? }
private struct ComicsFile: Codable { var note: String; var stores: [CatalogSourceLink]; var series: [ComicSeries]; var pdComics: [PDComicSite] }

enum Comics {
    static let file: ComicsFileBox = {
        guard let u = Bundle.main.url(forResource: "comics", withExtension: "json"), let d = try? Data(contentsOf: u),
              let f = try? JSONDecoder().decode(ComicsFile.self, from: d) else { return ComicsFileBox(stores: [], series: [], pd: []) }
        return ComicsFileBox(stores: f.stores, series: f.series, pd: f.pdComics)
    }()
}
struct ComicsFileBox { var stores: [CatalogSourceLink]; var series: [ComicSeries]; var pd: [PDComicSite] }

struct ComicsView: View {
    @EnvironmentObject var router: Router
    @StateObject private var pd = RowLoader()
    var body: some View {
        List {
            Section {
                Text("هذه السلاسل محفوظة الحقوق؛ النسخ المصورة المنتشرة على المنتديات غير مصرح بها، لذلك لا يوفر ليبرا تنزيلها. اشترِها من المتاجر الرسمية.").font(.caption).foregroundColor(Theme.dim)
            }
            Section("روايات مصرية للجيب ومجلات") {
                ForEach(Comics.file.series) { s in
                    NavigationLink(destination: SeriesView(series: s)) {
                        HStack(spacing: 12) {
                            GeneratedCover(title: s.name, author: s.author).frame(width: 42, height: 62).clipShape(RoundedRectangle(cornerRadius: 4))
                            VStack(alignment: .trailing, spacing: 2) {
                                Text(s.name).foregroundColor(.white).font(.headline)
                                Text([s.author, s.publisher, s.years].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption).foregroundColor(Theme.dim)
                                if !s.issues.isEmpty { Text("\(s.issues.count) عددًا").font(.caption2).foregroundColor(Theme.dim) }
                            }.frame(maxWidth: .infinity, alignment: .trailing)
                        }
                    }
                }
            }
            Section("Public-domain comics · كوميكس الملكية العامة") {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) { ForEach(pd.books) { BookTile(book: $0) } }
                }.frame(height: pd.books.isEmpty ? 0 : 240)
                ForEach(Comics.file.pd, id: \.url) { s in
                    Button { if let u = URL(string: s.url) { router.browse(u, s.site) } } label: { SourceRow(name: s.site, domain: URL(string: s.url)?.host ?? "", detail: s.note ?? "", trailing: "arrow.up.right.square") }.buttonStyle(.plain)
                }
            }
        }
        .environment(\.layoutDirection, .rightToLeft)
        .navigationTitle("كوميكس وروايات الجيب")
        .onAppear {
            if let q = Comics.file.pd.first(where: { $0.iaQuery != nil })?.iaQuery {
                pd.load(SectionRow(titleAr: "", titleEn: "pd", queries: [SectionQuery(type: "ia", q: q, rows: 30)]))
            }
        }
    }
}

struct SeriesView: View {
    let series: ComicSeries
    @State private var selected: ComicIssue?
    @State private var browse: BookDetailView.BrowseTarget?
    @StateObject private var buy = BuyLoader()
    var body: some View {
        List {
            Section {
                VStack(alignment: .trailing, spacing: 6) {
                    Text(series.name).font(.title2.bold())
                    Text(series.nameEn).font(.caption).foregroundColor(Theme.dim)
                    Text([series.author, series.publisher, series.years, series.genre].filter { !$0.isEmpty }.joined(separator: " · ")).font(.subheadline).foregroundColor(Theme.dim)
                    Text("البيانات: " + series.data).font(.caption2).foregroundColor(Theme.dim)
                }.frame(maxWidth: .infinity, alignment: .trailing)
                if let u = URL(string: series.wiki), !series.wiki.isEmpty {
                    Button { browse = .init(url: u, name: "Wikipedia") } label: { SourceRow(name: "ويكيبيديا", domain: "ar.wikipedia.org", trailing: "safari") }.buttonStyle(.plain)
                }
            }
            BuySection(loader: buy, title: series.name, author: series.author, isbn: nil) { u, n in browse = .init(url: u, name: n) }
            Section("المتاجر") {
                ForEach(Comics.file.stores, id: \.url) { s in
                    Button { if let u = URL(string: s.url.replacingOccurrences(of: "{q}", with: series.name.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "")) { browse = .init(url: u, name: s.site) } } label: {
                        SourceRow(name: s.site, domain: URL(string: s.url)?.host ?? "", trailing: "cart")
                    }.buttonStyle(.plain)
                }
            }
            if !series.issues.isEmpty {
                ForEach(Array(Set(series.issues.map(\.series))).sorted(), id: \.self) { group in
                    Section(group) {
                        ForEach(series.issues.filter { $0.series == group }, id: \.self) { i in
                            Button { selected = i } label: {
                                HStack { Text("\(i.n)").font(.caption.monospacedDigit()).foregroundColor(Theme.dim).frame(width: 30); Text(i.title).foregroundColor(.white); Spacer() }
                            }
                        }
                    }
                }
            }
        }
        .environment(\.layoutDirection, .rightToLeft)
        .navigationTitle(series.name)
        .task { await buy.load(title: series.name, author: series.author, isbn: nil) }
        .sheet(item: $browse) { b in BrowserView(start: b.url, siteName: b.name).environmentObject(LibraryStore.shared).preferredColorScheme(.dark) }
        .sheet(item: Binding(get: { selected.map { IssueBox(i: $0) } }, set: { selected = $0?.i })) { box in
            MetaBookSheet(title: "\(series.name) \(box.i.n): \(box.i.title)", subtitle: series.publisher, author: series.author, stores: Comics.file.stores, rtl: true).preferredColorScheme(.dark)
        }
    }
    struct IssueBox: Identifiable { var id: String { "\(i.series)-\(i.n)" }; let i: ComicIssue }
}
