import SwiftUI
import UniformTypeIdentifiers
import LibraCore

// MARK: - Covers

struct GeneratedCover: View {
    let title: String
    let author: String
    var body: some View {
        // Deep, dark-safe palettes (no green).
        let palettes: [[Color]] = [[Color(red: 0.42, green: 0.10, blue: 0.16), Color(red: 0.18, green: 0.05, blue: 0.10)],
                                   [Color(red: 0.12, green: 0.18, blue: 0.40), Color(red: 0.05, green: 0.07, blue: 0.20)],
                                   [Color(red: 0.32, green: 0.16, blue: 0.40), Color(red: 0.12, green: 0.06, blue: 0.20)],
                                   [Color(red: 0.50, green: 0.32, blue: 0.10), Color(red: 0.22, green: 0.12, blue: 0.04)],
                                   [Color(white: 0.28), Color(white: 0.10)],
                                   [Color(red: 0.20, green: 0.22, blue: 0.48), Color(red: 0.40, green: 0.12, blue: 0.30)]]
        let h = title.unicodeScalars.reduce(5381) { ($0 &* 33 &+ Int($1.value)) & 0x7fffffff }
        let p = palettes[h % palettes.count]
        let rtl = TextTools.looksArabic(title)
        ZStack {
            LinearGradient(colors: p, startPoint: .topLeading, endPoint: .bottomTrailing)
            VStack(spacing: 6) {
                Rectangle().fill(Color.white.opacity(0.35)).frame(width: 26, height: 1)
                Text(title).font(.system(size: 13, weight: .bold, design: .serif)).multilineTextAlignment(.center).lineLimit(5)
                if !author.isEmpty { Text(author).font(.system(size: 10)).opacity(0.85).lineLimit(2).multilineTextAlignment(.center) }
                Rectangle().fill(Color.white.opacity(0.35)).frame(width: 26, height: 1)
            }.foregroundColor(.white).padding(8)
            .environment(\.layoutDirection, rtl ? .rightToLeft : .leftToRight)
        }
    }
}

struct CoverView: View {
    let title: String
    let author: String
    let url: URL?
    var width: CGFloat = 110
    var badge: (String, Int)? = nil
    var progress: Double? = nil
    var body: some View {
        cover
            .overlay(alignment: .topLeading) {
                if let badge, width >= 50 { FormatBadge(format: badge.0, extra: badge.1).scaleEffect(width < 80 ? 0.8 : 1, anchor: .topLeading).padding(4) }
            }
            .overlay(alignment: .bottom) {
                if let progress, progress > 0.005 {
                    GeometryReader { g in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color.black.opacity(0.45))
                            Capsule().fill(Theme.accent).frame(width: g.size.width * min(1, progress))
                        }
                    }.frame(height: 3).padding(.horizontal, 6).padding(.bottom, 6)
                }
            }
    }
    var cover: some View {
        Group {
            if let url {
                AsyncImage(url: url, transaction: Transaction(animation: UIAccessibility.isReduceMotionEnabled ? nil : .easeIn(duration: 0.35))) { phase in
                    if let img = phase.image { img.resizable().scaledToFill().transition(.opacity) } else { GeneratedCover(title: title, author: author) }
                }
            } else { GeneratedCover(title: title, author: author) }
        }
        .frame(width: width, height: width * 1.5)
        // Spine and page-edge depth, like a real book.
        .overlay(alignment: .leading) {
            LinearGradient(colors: [Color.black.opacity(0.35), Theme.ink.opacity(0.10), Color.clear], startPoint: .leading, endPoint: .trailing).frame(width: max(6, width * 0.08))
        }
        .overlay(alignment: .trailing) {
            LinearGradient(colors: [Color.clear, Theme.ink.opacity(0.12)], startPoint: .leading, endPoint: .trailing).frame(width: 2)
        }
        .clipShape(UnevenRoundedCorners(leading: 2, trailing: max(4, width * 0.05)))
        .shadow(color: .black.opacity(0.55), radius: width > 100 ? 8 : 4, x: 2, y: width > 100 ? 6 : 3)
    }
}

/// Book-shaped corners: tight at the spine, rounder at the fore-edge.
struct UnevenRoundedCorners: Shape {
    var leading: CGFloat
    var trailing: CGFloat
    func path(in r: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: r.minX + leading, y: r.minY))
        p.addLine(to: CGPoint(x: r.maxX - trailing, y: r.minY))
        p.addQuadCurve(to: CGPoint(x: r.maxX, y: r.minY + trailing), control: CGPoint(x: r.maxX, y: r.minY))
        p.addLine(to: CGPoint(x: r.maxX, y: r.maxY - trailing))
        p.addQuadCurve(to: CGPoint(x: r.maxX - trailing, y: r.maxY), control: CGPoint(x: r.maxX, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX + leading, y: r.maxY))
        p.addQuadCurve(to: CGPoint(x: r.minX, y: r.maxY - leading), control: CGPoint(x: r.minX, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX, y: r.minY + leading))
        p.addQuadCurve(to: CGPoint(x: r.minX + leading, y: r.minY), control: CGPoint(x: r.minX, y: r.minY))
        return p
    }
}

/// Gentle press: books sink slightly when touched.
struct BookPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !UIAccessibility.isReduceMotionEnabled ? 0.95 : 1)
            .animation(.spring(response: 0.25, dampingFraction: 0.7), value: configuration.isPressed)
    }
}

struct BookTile: View {
    let book: CatalogBook
    @EnvironmentObject var router: Router
    @EnvironmentObject var store: LibraryStore
    @ObservedObject private var infos = BookInfoStore.shared
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Button { router.show(book) } label: {
                CoverView(title: book.title, author: book.author, url: book.coverURL ?? infos.info(book.id)?.cover, badge: store.has(book).map { ($0.format, 0) } ?? book.badge,
                          progress: store.has(book)?.progress)
            }.buttonStyle(BookPressStyle())
            .overlay(alignment: .bottomTrailing) {
                if book.hasDirect {
                    DownloadIconButton(key: book.id, have: store.has(book), size: 26) { Task { await store.download(book, openWhenDone: false) } }
                        .padding(4).background(Circle().fill(Color.black.opacity(0.55))).padding(5)
                }
            }
            Button { router.show(book) } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(book.title).font(.caption).bold().lineLimit(2).foregroundColor(Theme.ink)
                    HStack(spacing: 4) {
                        SourceIcon(domain: book.sourceDomain, name: book.sourceName, size: 12)
                        Text((book.source.flag.isEmpty ? "" : book.source.flag + " ") + book.sourceName).font(.caption2).foregroundColor(Theme.dim).lineLimit(1)
                    }
                    RatingLine(info: infos.info(book.id), compact: true)
                }
            }.buttonStyle(.plain)
        }.frame(width: 110, alignment: .leading)
    }
}

struct LibraryTile: View {
    let book: LibraryBook
    var width: CGFloat = 110
    @EnvironmentObject var store: LibraryStore
    var body: some View {
        Button { store.open(book) } label: {
            VStack(alignment: .leading, spacing: 4) {
                CoverView(title: book.title, author: book.author, url: store.coverURL(book), width: width, badge: (book.format, 0), progress: book.progress)
                if book.progress > 0 { Text("\(Int(book.progress * 100))%").font(.caption2).foregroundColor(Theme.dim) }
                Text(book.title).font(.caption).lineLimit(2).foregroundColor(Theme.ink).frame(width: width, alignment: .leading)
            }
        }
        .buttonStyle(BookPressStyle())
        .overlay(alignment: .topTrailing) {
            if book.isFavorite { Image(systemName: "heart.fill").font(.caption).foregroundColor(.white).padding(5).background(Circle().fill(Color.black.opacity(0.55))).padding(4) }
        }
        .libraryBookMenu(book)
    }
}

// MARK: - Discover

@MainActor
final class ShelfLoader: ObservableObject {
    @Published var shelves: [String: [CatalogBook]] = [:]
    @Published var loading: Set<String> = []
    private var loadedIslamic: Bool?

    func load(force: Bool = false) {
        if !force && loadedIslamic == ContentFilter.showIslamic && !shelves.isEmpty { return }
        loadedIslamic = ContentFilter.showIslamic
        for s in Shelves.all {
            loading.insert(s.id)
            Task {
                let r = await s.load()
                var seen = Set<String>()
                self.shelves[s.id] = r.filter { Catalogs.keep($0) && seen.insert($0.id).inserted }
                self.loading.remove(s.id)
            }
        }
    }
}

struct DiscoverView: View {
    @EnvironmentObject var store: LibraryStore
    @EnvironmentObject var router: Router
    @StateObject private var loader = ShelfLoader()
    @State private var addLink = false
    @State private var link = ""

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    LanguageChip { loader.load(force: true) }.padding(.horizontal)
                    if let first = store.continueReading.first { ContinueCard(book: first).padding(.horizontal) }
                    if store.continueReading.count > 1 {
                        section("Continue reading") {
                            ForEach(store.continueReading.dropFirst()) { LibraryTile(book: $0) }
                        }
                    }
                    FeaturedSection()
                    BecauseYouReadRows()
                    CollectionsGrid()
                    ForEach(Shelves.all) { s in
                        let items = loader.shelves[s.id] ?? []
                        if !items.isEmpty || loader.loading.contains(s.id) {
                            section(s.title) {
                                if items.isEmpty { ForEach(0..<4, id: \.self) { _ in RoundedRectangle(cornerRadius: 6).fill(Theme.card).frame(width: 110, height: 165) } }
                                ForEach(items) { BookTile(book: $0) }
                            }
                            if s.id == "arChristian" {
                                NavigationLink(destination: PopeShenoudaView()) {
                                    SourceRow(name: "كتب البابا شنودة الثالث · Pope Shenouda III", domain: "st-takla.org", detail: "\(PopeShenouda.file.books.count) عنوانًا مع روابط المواقع التي تنشرها")
                                }.buttonStyle(.plain).padding(.horizontal)
                            }
                        }
                    }
                    webLibraries
                    subjects
                    Text("Libra only uses free, legal sources: public-domain and openly licensed books.").font(.caption2).foregroundColor(Theme.dim).padding(.horizontal)
                }.padding(.vertical)
            }
            .background(Theme.bg)
            .navigationTitle("Libra")
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    NavigationLink { CatalogsHomeView() } label: { Image(systemName: "square.stack.3d.up") }.accessibilityLabel("Catalogs and servers")
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button { addLink = true } label: { Image(systemName: "link.badge.plus") }
                }
            }
            .refreshable { loader.load(force: true) }
            .onAppear { loader.load() }
            .alert("Add by link", isPresented: $addLink) {
                TextField("https://…/book.epub", text: $link).textInputAutocapitalization(.never).keyboardType(.URL)
                Button("Open") { if let u = URL(string: link.trimmingCharacters(in: .whitespaces)), u.scheme?.hasPrefix("http") == true { Task { await store.addByLink(u) } }; link = "" }
                Button("Cancel", role: .cancel) { link = "" }
            } message: { Text("Paste a direct link to a DRM-free book file (EPUB, PDF, MOBI, FB2, DOCX, TXT…).") }
        }
        .navigationViewStyle(.stack)
    }

    func section<C: View>(_ title: String, @ViewBuilder content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(Karla.font(20, .bold)).foregroundColor(Theme.ink).padding(.horizontal)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) { content() }.padding(.horizontal)
            }
        }
    }

    var webLibraries: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Arabic Christian web libraries · مكتبات مسيحية").font(Karla.font(20, .bold)).foregroundColor(Theme.ink).padding(.horizontal)
            Text("Opened in Libra's browser. Files a site offers for download are saved to My Shelf.").font(.caption).foregroundColor(Theme.dim).padding(.horizontal)
            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                ForEach(store.allSites) { site in
                    Button { router.browse(site.url, site.name) } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Image(systemName: site.userAdded ? "bookmark.fill" : "building.columns").foregroundColor(Theme.ink)
                            Text(site.name).font(.subheadline).bold().foregroundColor(Theme.ink).lineLimit(1)
                            Text(site.arabicName.isEmpty ? (site.url.host ?? "") : site.arabicName).font(.caption).foregroundColor(Theme.dim).lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading).padding(12)
                        .background(RoundedRectangle(cornerRadius: 12).fill(Theme.card))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Theme.gradient.opacity(0.5), lineWidth: 1))
                    }.buttonStyle(.plain)
                }
            }.padding(.horizontal)
        }
    }

    var subjects: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("By subject").font(Karla.font(20, .bold)).foregroundColor(Theme.ink).padding(.horizontal)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    ForEach(Shelves.subjects, id: \.self) { s in
                        Button(s) { router.search(s) }.padding(.horizontal, 14).padding(.vertical, 8)
                            .background(Capsule().fill(Theme.card)).foregroundColor(Theme.ink)
                    }
                }.padding(.horizontal)
            }
        }
    }
}

// MARK: - Search (federated, de-duplicated into works)

struct SearchView: View {
    @EnvironmentObject var store: LibraryStore
    @EnvironmentObject var router: Router
    @ObservedObject private var infos = BookInfoStore.shared
    @StateObject private var progress = SearchProgress()
    @State private var q = ""
    @State private var all: [CatalogBook] = []
    @State private var works: [Work] = []
    @State private var searched = false
    @State private var worldOnly = false
    @State private var scanning = false
    @State private var isbnNote = ""

    var shown: [Work] { worldOnly ? works.filter { $0.books.contains { $0.source.isWorldLibrary } } : works }

    var body: some View {
        NavigationView {
            List {
                if searched {
                    VStack(alignment: .leading, spacing: 8) {
                        SearchProgressView(progress: progress, results: works.count)
                        LanguageChip { run() }
                        HStack(spacing: 8) {
                            chip("All", !worldOnly) { worldOnly = false }
                            chip("🌍 World libraries", worldOnly) { worldOnly = true }
                        }
                        if !isbnNote.isEmpty { Text(isbnNote).font(.caption).foregroundColor(Theme.dim) }
                    }.listRowBackground(Theme.bg)
                }
                ForEach(shown) { w in
                    Button { router.sheet = .detail(w) } label: {
                        HStack(spacing: 12) {
                            CoverView(title: w.title, author: w.author, url: w.cover ?? infos.info(w.books[0].id)?.cover, width: 54)
                            VStack(alignment: .leading, spacing: 4) {
                                Text(w.title).bold().lineLimit(2)
                                if !w.author.isEmpty { Text(w.author).font(.subheadline).foregroundColor(Theme.dim).lineLimit(1) }
                                HStack(spacing: 6) {
                                    if let bd = w.badge { FormatBadge(format: bd.0, extra: bd.1) }
                                    RatingLine(info: infos.info(w.books[0].id), compact: true)
                                }
                                Text("Found in \(w.sourceCount) source\(w.sourceCount == 1 ? "" : "s") · " + Array(Set(w.books.map { ($0.source.flag.isEmpty ? "" : $0.source.flag + " ") + $0.source.label })).sorted().joined(separator: ", "))
                                    .font(.caption).foregroundColor(Theme.dim).lineLimit(2)
                            }
                            Spacer(minLength: 0)
                            if let b = w.books.first(where: { $0.hasDirect }) {
                                DownloadIconButton(key: b.id, have: w.books.lazy.compactMap { store.has($0) }.first) { Task { await store.download(b, openWhenDone: false) } }
                            }
                        }
                    }
                    .listRowBackground(Theme.bg)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
                if searched && !progress.running && works.isEmpty { Text("Nothing found in the free catalogs. Try another spelling, the web search on a book's page, or the web libraries on Discover.").foregroundColor(Theme.dim) }
            }
            .listStyle(.plain)
            .background(Theme.bg)
            .searchable(text: $q, placement: .navigationBarDrawer(displayMode: .always), prompt: "Title, author, subject or ISBN · عنوان أو مؤلف")
            .onSubmit(of: .search) { run() }
            .navigationTitle("Search")
            .toolbar {
                #if canImport(VisionKit)
                ToolbarItem(placement: .navigationBarTrailing) {
                    if ISBNScanner.isAvailable { Button { scanning = true } label: { Image(systemName: "barcode.viewfinder") } }
                }
                #endif
            }
            .sheet(isPresented: $scanning) {
                #if canImport(VisionKit)
                ISBNScanner { code in scanning = false; q = code; run() }.ignoresSafeArea()
                #endif
            }
            .onChange(of: router.searchTrigger) { _ in q = router.searchQuery; run() }
            .onAppear { if !router.searchQuery.isEmpty && q.isEmpty { q = router.searchQuery; run() } }
        }
        .navigationViewStyle(.stack)
    }

    func chip(_ t: String, _ on: Bool, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            Text(t).font(.caption.bold()).padding(.horizontal, 12).padding(.vertical, 6)
                .background(Capsule().fill(on ? Theme.accent : Theme.card)).foregroundColor(on ? Palette.onAccent : Theme.ink)
        }.buttonStyle(.borderless)
    }

    func run() {
        let query = q.trimmingCharacters(in: .whitespaces)
        guard !query.isEmpty else { return }
        progress.reset()
        searched = true; all = []; works = []; isbnNote = ""
        progress.task = Task {
            var text = query
            var isbn: String?
            if ISBN.looksLike(query) {
                isbn = ISBN.clean(query)
                progress.start([("isbn", "ISBN lookup")])
                if let (t, a) = await ISBN.resolve(query) { text = t + (a.isEmpty ? "" : " " + a); isbnNote = "ISBN \(isbn!) → \(t)\(a.isEmpty ? "" : " · " + a)"; progress.done("isbn", 1) }
                else { progress.fail("isbn"); isbnNote = "No book found for ISBN \(isbn!)." ; return }
            }
            if Task.isCancelled { return }
            let srcs = Catalogs.sources(text, opdsCatalogs: store.opdsCatalogs, isbn: isbn)
            for s in srcs { progress.add(s.id, s.label) }
            await withTaskGroup(of: Void.self) { g in
                for s in srcs {
                    g.addTask {
                        let r = await Timeout.run(12) { await s.run() }
                        await MainActor.run {
                            guard progress.sources.first(where: { $0.id == s.id })?.state == .running else { return }
                            guard let r else { progress.fail(s.id); return }
                            let kept = r.filter { Catalogs.keep($0) }
                            all += kept
                            withAnimation(.easeOut(duration: 0.3)) { works = Work.group(all) }
                            progress.done(s.id, kept.count)
                        }
                    }
                }
            }
        }
    }
}

// MARK: - My Shelf (grid or wooden shelf)

struct MyShelfView: View {
    @EnvironmentObject var store: LibraryStore
    @AppStorage("shelfStyle") private var style = "shelf"
    @AppStorage("shelfFilter") private var filter = "all"     // all · favorites · downloaded
    @State private var importing = false
    @State private var addLink = false
    @State private var link = ""

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    // 1.4: Asabunko's greeting and shortcuts.
                    VStack(alignment: .leading, spacing: 4) {
                        Text(Greeting.text()).font(Karla.font(15, .medium)).foregroundStyle(Palette.textSecondary)
                        Text("Your library").font(Karla.font(32, .bold, relativeTo: .largeTitle))
                    }
                    .padding(.horizontal).accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            NavigationLink { HistoryView() } label: { shortcut("History", "clock.arrow.circlepath") }
                            NavigationLink { ReadingStatsView() } label: { shortcut("Reading stats", "chart.bar.fill") }
                            NavigationLink { CatalogsHomeView() } label: { shortcut("Catalogs", "square.stack.3d.up") }
                            NavigationLink { PluginsHomeView() } label: { shortcut("Plugins", "puzzlepiece.extension") }
                        }.padding(.horizontal)
                    }
                    Picker("View", selection: $style) { Text("Shelf").tag("shelf"); Text("Grid").tag("grid") }.pickerStyle(.segmented).padding(.horizontal)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            filterChip("all", "All · الكل", "books.vertical")
                            filterChip("favorites", "Favorites · المفضلة", "heart.fill")
                            filterChip("downloaded", "Downloaded", "arrow.down.circle")
                        }.padding(.horizontal)
                    }
                    if !store.books.isEmpty && shown.isEmpty {
                        Text(filter == "favorites" ? "No favorites yet. Long-press a book and tap Add to Favorites." : "No downloaded books on this iPhone.")
                            .foregroundColor(Theme.dim).frame(maxWidth: .infinity).padding(30)
                    }
                    if store.books.isEmpty {
                        EmptyArt(covers: [], title: "Your shelf is empty",
                                 text: "Download a book from Discover or Search, or import an EPUB, a PDF, a comic (CBZ, CBR, CB7, CBT), a folder of images, or a TXT, FB2, MOBI or DOCX file.") {
                            Button("Import a book") { importing = true }.buttonStyle(PillButtonStyle())
                        }
                        .asaCard().padding(.horizontal)
                    } else if style == "grid" {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 14)], spacing: 18) {
                            ForEach(shown) { LibraryTile(book: $0, width: 104) }
                        }.padding(.horizontal)
                    } else { woodenShelf }
                }.padding(.vertical)
            }
            .background(Theme.bg)
            .navigationTitle("My Shelf")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Menu {
                        Button { importing = true } label: { Label("Import from Files", systemImage: "folder") }
                        Button { addLink = true } label: { Label("Add by link", systemImage: "link") }
                    } label: { Image(systemName: "plus") }
                }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: Self.types, allowsMultipleSelection: true) { r in
                if case .success(let urls) = r { urls.forEach { store.importFile($0) } }
            }
            .alert("Add by link", isPresented: $addLink) {
                TextField("https://…/book.pdf", text: $link).textInputAutocapitalization(.never).keyboardType(.URL)
                Button("Open") { if let u = URL(string: link.trimmingCharacters(in: .whitespaces)), u.scheme?.hasPrefix("http") == true { Task { await store.addByLink(u) } }; link = "" }
                Button("Cancel", role: .cancel) { link = "" }
            }
        }
        .navigationViewStyle(.stack)
    }

    var shown: [LibraryBook] {
        switch filter {
        case "favorites": return store.favorites
        case "downloaded": return store.books.filter { store.isDownloaded($0) }
        default: return store.books
        }
    }

    func shortcut(_ title: String, _ icon: String) -> some View {
        Label(title, systemImage: icon).font(Karla.font(14, .bold))
            .padding(.horizontal, 14).padding(.vertical, 10)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: asaCorner, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: asaCorner, style: .continuous).stroke(Palette.outline, lineWidth: 0.5))
            .foregroundStyle(Palette.textPrimary)
    }

    func filterChip(_ key: String, _ title: String, _ icon: String) -> some View {
        Button { withAnimation { filter = key } } label: {
            Label(title, systemImage: icon).font(.subheadline.weight(.semibold))
                .padding(.horizontal, 12).padding(.vertical, 7)
                .foregroundColor(filter == key ? Palette.onAccent : Theme.ink)
                .background(Capsule().fill(filter == key ? Theme.accent : Theme.ink.opacity(0.1)))
        }.buttonStyle(.plain)
    }

    static var types: [UTType] {
        var t: [UTType] = [.epub, .pdf, .plainText, .html, .zip, .folder, .data]
        for e in ["fb2", "mobi", "azw3", "azw", "cbz", "cbr", "cb7", "cbt", "docx", "djvu"] { if let x = UTType(filenameExtension: e) { t.append(x) } }
        return t
    }

    var woodenShelf: some View {
        let list = shown
        let rows = stride(from: 0, to: list.count, by: 3).map { Array(list[$0..<min($0 + 3, list.count)]) }
        return VStack(spacing: 0) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                VStack(spacing: 0) {
                    HStack(alignment: .bottom, spacing: 18) {
                        ForEach(row) { b in
                            Button { store.open(b) } label: { CoverView(title: b.title, author: b.author, url: store.coverURL(b), width: 92, badge: (b.format, 0), progress: b.progress) }
                                .buttonStyle(BookPressStyle())
                                .overlay(alignment: .topTrailing) {
                                    if b.isFavorite { Image(systemName: "heart.fill").font(.caption2).foregroundColor(.white).padding(4).background(Circle().fill(Color.black.opacity(0.55))).padding(3) }
                                }
                                .libraryBookMenu(b)
                        }
                        Spacer(minLength: 0)
                    }.padding(.horizontal, 22).padding(.top, 18)
                    LinearGradient(colors: [Color(red: 0.55, green: 0.36, blue: 0.2), Color(red: 0.36, green: 0.22, blue: 0.11)], startPoint: .top, endPoint: .bottom)
                        .frame(height: 16).shadow(color: .black.opacity(0.6), radius: 4, y: 4)
                }
                .background(LinearGradient(colors: [Color(red: 0.25, green: 0.16, blue: 0.09), Color(red: 0.18, green: 0.11, blue: 0.06)], startPoint: .top, endPoint: .bottom))
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 10)).padding(.horizontal)
    }
}

// MARK: - Deep mine

struct DeepMineView: View {
    @EnvironmentObject var store: LibraryStore
    @StateObject private var progress = SearchProgress()
    @State private var q = ""
    @State private var hits: [DeepMine.Hit] = []

    var body: some View {
        NavigationView {
            List {
                if !progress.sources.isEmpty {
                    Section {
                        SearchProgressView(progress: progress, results: hits.count)
                        ForEach(hits) { h in
                            Button {
                                if let b = store.book(h.bookID) { store.open(b, find: q, chapter: h.chapter) }
                            } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text("\(h.bookTitle) · \(h.chapterTitle)").font(.caption).foregroundColor(Theme.dim).lineLimit(1)
                                    Text(h.snippet).font(.callout).lineLimit(4)
                                }
                            }.transition(.opacity)
                        }
                    } header: { Text("\(hits.count) passages") }
                }
                Section {
                    Text(OnDeviceAI.statusText).font(.caption).foregroundColor(Theme.dim)
                    ForEach(store.books) { b in
                        NavigationLink(destination: BookMineView(book: b)) {
                            HStack { FormatBadge(format: b.format); Text(b.title).lineLimit(1) }
                        }
                    }
                } header: { Text("Summarize, extract chapters, ask a book") }
            }
            .searchable(text: $q, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search inside all your books")
            .onSubmit(of: .search) { run() }
            .navigationTitle("Deep mine")
        }
        .navigationViewStyle(.stack)
    }

    /// One source per book: passages appear book by book.
    func run() {
        let query = q.trimmingCharacters(in: .whitespaces)
        guard !query.isEmpty else { return }
        hits = []
        let root = store.indexRoot, books = store.books
        progress.start(books.map { ($0.id, String($0.title.prefix(18))) })
        progress.task = Task {
            await withTaskGroup(of: Void.self) { g in
                for b in books {
                    g.addTask {
                        let r = await Timeout.run(12) { await Task.detached(priority: .userInitiated) { DeepMine.search(query, books: [b], indexRoot: root) }.value }
                        await MainActor.run {
                            guard progress.sources.first(where: { $0.id == b.id })?.state == .running else { return }
                            guard let r else { progress.fail(b.id); return }
                            withAnimation { hits += r }
                            progress.done(b.id, r.count)
                        }
                    }
                }
            }
        }
    }
}

struct BookMineView: View {
    let book: LibraryBook
    @EnvironmentObject var store: LibraryStore
    @State private var units: [DeepMine.Unit] = []
    @State private var output = ""
    @State private var outputTitle = ""
    @State private var working = false
    @State private var question = ""

    var body: some View {
        List {
            Section {
                HStack {
                    TextField("Ask this book a question · اسأل الكتاب", text: $question).onSubmit { ask() }
                    Button { ask() } label: { Image(systemName: "paperplane.fill") }.disabled(question.isEmpty || working)
                }
                if working { ProgressView() }
                if !output.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(outputTitle).font(.caption).foregroundColor(Theme.dim)
                        Text(output).textSelection(.enabled)
                    }
                }
            } footer: { Text(OnDeviceAI.available ? "Answers are written on this iPhone by Apple Intelligence from the book's text." : "Extractive mode: answers quote the book's closest passages.") }
            Section("Chapters") {
                if units.isEmpty { Text("Indexing… open the book once if this stays empty.").foregroundColor(Theme.dim) }
                ForEach(Array(units.enumerated()), id: \.offset) { i, u in
                    HStack {
                        Button { store.open(book, chapter: i) } label: { Text(u.title).lineLimit(2) }
                        Spacer()
                        Button { summarize(u) } label: { Image(systemName: "sparkles") }.buttonStyle(.borderless)
                        ShareLink(item: export(u, i)) { Image(systemName: "square.and.arrow.up") }.buttonStyle(.borderless)
                    }
                }
            }
        }
        .navigationTitle(book.title)
        .task {
            let root = store.indexRoot, b = book, file = store.fileURL(book), dir = store.preparedDir(book)
            units = await Task.detached { () -> [DeepMine.Unit] in
                var u = DeepMine.units(b.id, indexRoot: root)
                if u.isEmpty {
                    let doc = Formats.prepare(file: file, format: b.format, into: dir, origin: URL(string: b.origin))
                    DeepMine.buildIndex(bookID: b.id, doc: doc, dir: dir, file: file, indexRoot: root)
                    u = DeepMine.units(b.id, indexRoot: root)
                }
                return u
            }.value
        }
    }

    func export(_ u: DeepMine.Unit, _ i: Int) -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(TextTools.safeFileName("\(book.title) - \(i + 1) \(u.title)") + ".txt")
        try? (u.title + "\n\n" + u.text).write(to: url, atomically: true, encoding: .utf8)
        return url
    }

    func summarize(_ u: DeepMine.Unit) {
        working = true; outputTitle = "Summary · \(u.title)"; output = ""
        Task { output = await OnDeviceAI.summarize(u.text, title: u.title); working = false }
    }

    func ask() {
        guard !question.isEmpty else { return }
        working = true; outputTitle = question; output = ""
        let q = question
        Task { output = await OnDeviceAI.answer(q, units: units, title: book.title); working = false }
    }
}

// MARK: - Settings

struct SettingsView: View {
    static let knownOPDS: [(String, String)] = [("Project Gutenberg", "https://www.gutenberg.org/ebooks.opds/"), ("Wolne Lektury (Polish)", "https://wolnelektury.pl/opds/"),
                                                 ("Ebooks libres et gratuits (French)", "https://www.ebooksgratuits.com/opds/"), ("ManyBooks", "https://manybooks.net/opds"),
                                                 ("Feedbooks", "https://catalog.feedbooks.com/catalog/index.atom")]
    @EnvironmentObject var store: LibraryStore
    @AppStorage("showIslamicContent") private var showIslamic = false
    @AppStorage(Appearance.key) private var appearance = Appearance.dark
    @AppStorage("comics.defaultMode") private var comicMode = ReadingMode.leftToRight.rawValue
    @AppStorage(ReaderSettings.keepAwakeKey) private var keepAwake = true
    @State private var showThemes = false
    @State private var readerStyle = ReaderStyle.load()
    @State private var checkUpdates = UpdateChecker.shared.enabled
    @State private var newCatalog = ""
    @State private var siteName = ""
    @State private var siteURL = ""

    var body: some View {
        NavigationView {
            Form {
                Section {
                    Picker("Look", selection: $appearance) { ForEach(Appearance.allCases) { Text($0.name).tag($0) } }
                } header: { Text("Appearance") } footer: { Text("Warm dark or Paper, the look of Asabunko. Readers keep their own themes.") }
                Section { Toggle("Show Islamic content", isOn: $showIslamic) } header: { Text("Content") }
                    footer: { Text("Off by default: Islamic books are left out of shelves and search results. Pull to refresh Discover after changing it.") }
                Section("Reader") {
                    Button { showThemes = true } label: { Label("Themes & Settings (Aa)", systemImage: "textformat.size") }.foregroundColor(Theme.ink)
                    Picker("Comics open", selection: $comicMode) {
                        ForEach(ReadingMode.allCases, id: \.self) { Label($0.name, systemImage: $0.symbol).tag($0.rawValue) }
                    }
                    Toggle("Keep the screen on in comics", isOn: $keepAwake)
                    NavigationLink { ReadingStatsView() } label: { Label("Reading stats", systemImage: "chart.bar.fill") }
                }
                Section {
                    NavigationLink { LanguageSettingsView() } label: { HStack { Text("Book languages"); Spacer(); Text(LangFilter.summary).foregroundColor(Theme.dim).lineLimit(1) } }
                    NavigationLink { SourcesSettingsView() } label: { HStack { Text("Sources"); Spacer(); Text("\(SourceRegistry.shared.entries.count) sources · \(SourceRegistry.shared.liveCount) live").foregroundColor(Theme.dim) } }
                } header: { Text("Books") }
                Section {
                    Toggle("Check for updates", isOn: $checkUpdates).tint(Theme.accent)
                        .onChange(of: checkUpdates) { v in UpdateChecker.shared.enabled = v; if v { Task { await UpdateChecker.shared.check() } } }
                } header: { Text("Updates") } footer: { Text("Libra asks GitHub once a day whether a newer version has been published and tells you with a notification.") }
                Section { 
                    ForEach(store.opdsCatalogs, id: \.self) { u in Text(u.absoluteString).font(.caption) }
                        .onDelete { idx in idx.map { store.opdsCatalogs[$0] }.forEach { store.removeCatalog($0) } }
                    HStack {
                        TextField("https://example.org/opds", text: $newCatalog).textInputAutocapitalization(.never).keyboardType(.URL)
                        Button("Add") { if let u = URL(string: newCatalog), u.scheme?.hasPrefix("http") == true { store.addCatalog(u); newCatalog = "" } }
                    }
                    DisclosureGroup("Known public catalogs") {
                        ForEach(Self.knownOPDS, id: \.1) { name, url in
                            Button { if let u = URL(string: url) { store.addCatalog(u) } } label: {
                                HStack { Text(name); Spacer(); Image(systemName: store.opdsCatalogs.contains { $0.absoluteString == url } ? "checkmark" : "plus.circle") }
                            }.foregroundColor(Theme.ink)
                        }
                    }
                    if !store.opdsCatalogs.isEmpty {
                        NavigationLink { CatalogsHomeView() } label: { Label("Browse my catalogs", systemImage: "square.stack.3d.up") }
                    }
                } header: { Text("OPDS catalogs") } footer: { Text("Add a free, legal OPDS catalog (Calibre-web, Komga, Kavita and others) by URL or from the list. It's included in Search and can be browsed page by page. For a private server use https://user:password@host/opds. Sites on Libra's pirate-site list are refused.") }
                Section {
                    NavigationLink { SuwayomiSettingsView() } label: { HStack { Text("Suwayomi server"); Spacer(); Text(SuwayomiSettings.shared.url?.host ?? "Not set").foregroundColor(Theme.dim) } }
                    if SuwayomiSettings.shared.url != nil {
                        NavigationLink { SuwayomiSourcesView() } label: { Label("Browse the server", systemImage: "server.rack") }
                    }
                } header: { Text("Your own server") } footer: { Text("Connect a Suwayomi server that you run yourself. Libra only talks to the address you enter.") }
                Section {
                    NavigationLink { PluginsSettingsView() } label: {
                        HStack { Label("Plugins", systemImage: "puzzlepiece.extension"); Spacer(); Text("\(PluginHub.shared.allowedPlugins.count) allowed").foregroundColor(Theme.dim) }
                    }
                } header: { Text("Plugins") } footer: { Text("Add LNReader, Aidoku and Paperback plugins, the formats Asabunko uses. Only licensed sources run; every request is checked.") }
                Section {
                    ForEach(store.userSites) { s in VStack(alignment: .leading) { Text(s.name); Text(s.url.absoluteString).font(.caption).foregroundColor(Theme.dim) } }
                        .onDelete { idx in idx.map { store.userSites[$0] }.forEach { store.removeSite($0) } }
                    TextField("Name", text: $siteName)
                    HStack {
                        TextField("https://…", text: $siteURL).textInputAutocapitalization(.never).keyboardType(.URL)
                        Button("Add") {
                            if let u = URL(string: siteURL), u.scheme?.hasPrefix("http") == true {
                                store.addSite(WebLibrary(name: siteName.isEmpty ? (u.host ?? "Site") : siteName, arabicName: "", url: u, userAdded: true))
                                siteName = ""; siteURL = ""
                            }
                        }
                    }
                } header: { Text("My web libraries") } footer: { Text("Bookmarks shown with the Arabic Christian web libraries on Discover. Libra opens them in its browser; it never copies their content.") }
                Section("About") {
                    LabeledContent("Version", value: (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0") + " (" + (Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1") + ")")
                    NavigationLink { AboutLicensesView() } label: { Label("License and credits", systemImage: "doc.text") }
                    Text("Libra searches only free, legal sources: Project Gutenberg, Standard Ebooks, Open Library and Internet Archive (open items only), DOAB, OAPEN, Wikisource and OPDS catalogs you add. It never uses LibGen, Anna's Archive, Z-Library or other pirate sites, and opens DRM-free files only. Web libraries are shown in a browser and are not copied.")
                        .font(.caption).foregroundColor(Theme.dim)
                    Link("Source code (GPL-3.0) on GitHub", destination: URL(string: "https://github.com/drjohnasaad/Libra")!)
                }
            }
            .navigationTitle("Settings")
            .asaForm()
            .sheet(isPresented: $showThemes) { ThemesSheet(style: $readerStyle).asaScheme() }
        }
        .navigationViewStyle(.stack)
    }
}
