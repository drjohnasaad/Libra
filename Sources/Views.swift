import SwiftUI
import UniformTypeIdentifiers

// MARK: - Covers

struct GeneratedCover: View {
    let title: String
    let author: String
    var body: some View {
        let palettes: [[Color]] = [[.pink, .purple], [.purple, .blue], [.blue, .cyan], [Color(red: 0.9, green: 0.3, blue: 0.5), .indigo], [.indigo, .teal]]
        let p = palettes[abs(title.hashValue) % palettes.count]
        ZStack {
            LinearGradient(colors: p, startPoint: .topLeading, endPoint: .bottomTrailing)
            VStack(spacing: 6) {
                Text(title).font(.system(size: 13, weight: .bold, design: .serif)).multilineTextAlignment(.center).lineLimit(5)
                if !author.isEmpty { Text(author).font(.system(size: 10)).opacity(0.85).lineLimit(2).multilineTextAlignment(.center) }
            }.foregroundColor(.white).padding(8)
        }
    }
}

struct CoverView: View {
    let title: String
    let author: String
    let url: URL?
    var width: CGFloat = 110
    var body: some View {
        Group {
            if let url {
                AsyncImage(url: url) { phase in
                    if let img = phase.image { img.resizable().scaledToFill() } else { GeneratedCover(title: title, author: author) }
                }
            } else { GeneratedCover(title: title, author: author) }
        }
        .frame(width: width, height: width * 1.5)
        .clipShape(RoundedRectangle(cornerRadius: 6))
        .shadow(color: .black.opacity(0.5), radius: 4, y: 3)
    }
}

struct BookTile: View {
    let book: CatalogBook
    @EnvironmentObject var router: Router
    var body: some View {
        Button { router.show(book) } label: {
            VStack(alignment: .leading, spacing: 4) {
                CoverView(title: book.title, author: book.author, url: book.coverURL)
                Text(book.title).font(.caption).bold().lineLimit(2).foregroundColor(.white)
                Text(book.source.label).font(.caption2).foregroundColor(Theme.dim).lineLimit(1)
            }.frame(width: 110, alignment: .leading)
        }.buttonStyle(.plain)
    }
}

struct LibraryTile: View {
    let book: LibraryBook
    var width: CGFloat = 110
    @EnvironmentObject var store: LibraryStore
    var body: some View {
        Button { store.open(book) } label: {
            VStack(alignment: .leading, spacing: 4) {
                CoverView(title: book.title, author: book.author, url: book.coverURL, width: width)
                ProgressView(value: book.progress).tint(.white).frame(width: width)
                Text(book.title).font(.caption).lineLimit(2).foregroundColor(.white).frame(width: width, alignment: .leading)
            }
        }
        .buttonStyle(.plain)
        .contextMenu { Button(role: .destructive) { store.remove(book) } label: { Label("Remove from Libra", systemImage: "trash") } }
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
                self.shelves[s.id] = r.filter { !ContentFilter.hides($0) && seen.insert($0.id).inserted }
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
                    if !store.continueReading.isEmpty {
                        section("Continue reading") {
                            ForEach(store.continueReading) { LibraryTile(book: $0) }
                        }
                    }
                    ForEach(Shelves.all) { s in
                        let items = loader.shelves[s.id] ?? []
                        if !items.isEmpty || loader.loading.contains(s.id) {
                            section(s.title) {
                                if items.isEmpty { ForEach(0..<4, id: \.self) { _ in RoundedRectangle(cornerRadius: 6).fill(Theme.card).frame(width: 110, height: 165) } }
                                ForEach(items) { BookTile(book: $0) }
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
            Text(title).font(.title3).bold().foregroundColor(.white).padding(.horizontal)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) { content() }.padding(.horizontal)
            }
        }
    }

    var webLibraries: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Arabic Christian web libraries · مكتبات مسيحية").font(.title3).bold().foregroundColor(.white).padding(.horizontal)
            Text("Opened in Libra's browser. Files a site offers for download are saved to My Shelf.").font(.caption).foregroundColor(Theme.dim).padding(.horizontal)
            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                ForEach(store.allSites) { site in
                    Button { router.browse(site.url, site.name) } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Image(systemName: site.userAdded ? "bookmark.fill" : "building.columns").foregroundColor(.white)
                            Text(site.name).font(.subheadline).bold().foregroundColor(.white).lineLimit(1)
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
            Text("By subject").font(.title3).bold().foregroundColor(.white).padding(.horizontal)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    ForEach(Shelves.subjects, id: \.self) { s in
                        Button(s) { router.search(s) }.padding(.horizontal, 14).padding(.vertical, 8)
                            .background(Capsule().fill(Theme.card)).foregroundColor(.white)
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
    @State private var q = ""
    @State private var works: [Work] = []
    @State private var busy = false
    @State private var searched = false

    var body: some View {
        NavigationView {
            List {
                if busy { HStack { ProgressView(); Text("Searching free catalogs…").foregroundColor(Theme.dim) } }
                ForEach(works) { w in
                    Button { router.sheet = .detail(w) } label: {
                        HStack(spacing: 12) {
                            CoverView(title: w.title, author: w.author, url: w.cover, width: 54)
                            VStack(alignment: .leading, spacing: 4) {
                                Text(w.title).bold().lineLimit(2)
                                if !w.author.isEmpty { Text(w.author).font(.subheadline).foregroundColor(Theme.dim).lineLimit(1) }
                                Text("Found in \(w.sourceCount) source\(w.sourceCount == 1 ? "" : "s") · " + Array(Set(w.books.map(\.source.label))).sorted().joined(separator: ", "))
                                    .font(.caption).foregroundColor(Theme.dim).lineLimit(2)
                            }
                        }
                    }.listRowBackground(Theme.bg)
                }
                if searched && !busy && works.isEmpty { Text("Nothing found in the free catalogs. Try another spelling, or the web libraries on Discover.").foregroundColor(Theme.dim) }
            }
            .listStyle(.plain)
            .background(Theme.bg)
            .searchable(text: $q, placement: .navigationBarDrawer(displayMode: .always), prompt: "Title, author or subject · عنوان أو مؤلف")
            .onSubmit(of: .search) { run() }
            .navigationTitle("Search")
            .onChange(of: router.searchTrigger) { _ in q = router.searchQuery; run() }
            .onAppear { if !router.searchQuery.isEmpty && q.isEmpty { q = router.searchQuery; run() } }
        }
        .navigationViewStyle(.stack)
    }

    func run() {
        let query = q.trimmingCharacters(in: .whitespaces)
        guard !query.isEmpty else { return }
        busy = true; searched = true; works = []
        Task {
            let groups = await Catalogs.searchAll(query, opdsCatalogs: store.opdsCatalogs)
            works = Work.group(groups.flatMap(\.books))
            busy = false
        }
    }
}

// MARK: - Book detail · Where to find it

struct BookDetailView: View {
    @State var work: Work
    @EnvironmentObject var store: LibraryStore
    @EnvironmentObject var router: Router
    @Environment(\.dismiss) var dismiss
    @State private var findingMore = false
    @State private var sizes: [String: Int64] = [:]
    @State private var webHits: [WebHit] = []
    @State private var webBusy = false
    @State private var webDone = false

    var main: CatalogBook { work.books[0] }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    HStack(alignment: .top, spacing: 16) {
                        CoverView(title: work.title, author: work.author, url: work.cover, width: 120)
                        VStack(alignment: .leading, spacing: 6) {
                            Text(work.title).font(.title3).bold()
                            if !work.author.isEmpty { Text(work.author).foregroundColor(Theme.dim) }
                            Text(main.license).font(.caption).foregroundColor(Theme.dim)
                            primaryButton.padding(.top, 6)
                        }
                    }
                    if !main.summary.isEmpty { Text(main.summary).font(.callout).foregroundColor(.white.opacity(0.85)).lineLimit(8) }

                    HStack {
                        Text("Where to find it").font(.headline)
                        Spacer()
                        if findingMore { ProgressView() }
                        Text("Found in \(work.sourceCount) source\(work.sourceCount == 1 ? "" : "s")").font(.caption).foregroundColor(Theme.dim)
                    }
                    ForEach(work.books) { b in sourceRow(b) }

                    Text("Search the web libraries").font(.headline).padding(.top, 6)
                    ForEach(store.allSites) { site in
                        Button { router.browse(site.searchURL(work.title), site.name) } label: {
                            HStack {
                                Image(systemName: "magnifyingglass")
                                Text("Search on \(site.name)")
                                Spacer()
                                Text(site.url.host ?? "").font(.caption).foregroundColor(Theme.dim)
                            }.padding(12).background(RoundedRectangle(cornerRadius: 10).fill(Theme.card))
                        }.buttonStyle(.plain)
                    }

                    Text("Search the web").font(.headline).padding(.top, 6)
                    Text("Looks for PDF/EPUB files of this title and keeps only links Libra checked: working, a real book file, matching title. Pirate sites are blocked.")
                        .font(.caption).foregroundColor(Theme.dim)
                    if webBusy { HStack { ProgressView(); Text("Searching and checking links…").foregroundColor(Theme.dim) } }
                    else if !webDone {
                        Button { runWeb() } label: { Label("Search the web for verified files", systemImage: "globe").frame(maxWidth: .infinity) }
                            .buttonStyle(.bordered)
                    } else if webHits.isEmpty { Text("No verified files found.").foregroundColor(Theme.dim) }
                    ForEach(webHits) { h in
                        HStack {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(h.domain).bold()
                                Text("\(h.format.uppercased()) \(WebSearch.sizeText(h.size)) · \(h.title)").font(.caption).foregroundColor(Theme.dim).lineLimit(2)
                            }
                            Spacer()
                            dlButton(key: h.url.absoluteString, label: "Open") { Task { await store.addByLink(h.url, title: work.title) } }
                        }.padding(12).background(RoundedRectangle(cornerRadius: 10).fill(Theme.card))
                    }
                }
                .padding().foregroundColor(.white)
            }
            .background(Theme.bg)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .navigationBarLeading) { Button("Close") { dismiss() } } }
            .task { await findMore() }
        }
    }

    @ViewBuilder var primaryButton: some View {
        if let have = work.books.lazy.compactMap({ store.has($0) }).first {
            Button { store.open(have) } label: { Label("Read", systemImage: "book") }.buttonStyle(.borderedProminent).tint(.white).foregroundColor(.black)
        } else {
            dlButton(key: main.id, label: "Download & read", prominent: true) { Task { await store.download(main) } }
        }
    }

    @ViewBuilder func dlButton(key: String, label: String, prominent: Bool = false, action: @escaping () -> Void) -> some View {
        if let p = store.downloads[key] {
            ProgressView(value: p).tint(.white).frame(width: 90)
        } else if prominent {
            Button(label, action: action).buttonStyle(.borderedProminent).tint(.white).foregroundColor(.black)
        } else {
            Button(label, action: action).buttonStyle(.bordered)
        }
    }

    func formats(_ b: CatalogBook) -> String {
        if b.wikisourceTitle != nil { return "Web text → EPUB-style reader" }
        if b.iaIdentifier != nil && b.files.isEmpty { return "EPUB / PDF / text (checked on download)" }
        return Array(Set(b.files.map { $0.format.uppercased() })).sorted().joined(separator: " · ")
    }

    func sourceRow(_ b: CatalogBook) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(b.source.label).bold()
                Spacer()
                if let s = sizes[b.id] { Text(WebSearch.sizeText(s)).font(.caption).foregroundColor(Theme.dim) }
            }
            Text(formats(b)).font(.caption).foregroundColor(Theme.dim)
            if b.title != work.title { Text(b.title).font(.caption).lineLimit(1) }
            HStack {
                if let have = store.has(b) {
                    Button("Read") { store.open(have) }.buttonStyle(.bordered)
                } else {
                    dlButton(key: b.id, label: "Download") { Task { await store.download(b) } }
                    if let f = b.files.first(where: { $0.format != "wikisource" }) {
                        Button("Open") { Task { await store.download(b, file: f) } }.buttonStyle(.bordered)
                    }
                }
                Spacer()
                if let p = b.pageURL { Button("Open page") { router.browse(p, b.source.label) }.font(.caption) }
            }
        }
        .padding(12).background(RoundedRectangle(cornerRadius: 10).fill(Theme.card))
        .task { await size(b) }
    }

    func size(_ b: CatalogBook) async {
        guard sizes[b.id] == nil, let f = b.bestFile, f.format != "wikisource" else { return }
        var r = URLRequest(url: f.url); r.httpMethod = "HEAD"
        if let (_, resp) = try? await Net.session.data(for: r), resp.expectedContentLength > 0 { sizes[b.id] = resp.expectedContentLength }
    }

    /// Looks up the same title in every catalog and merges matches (fuzzy, Arabic-normalized title + author).
    func findMore() async {
        guard !findingMore else { return }
        findingMore = true
        let q = (work.title.components(separatedBy: CharacterSet(charactersIn: ":;(")).first ?? work.title).trimmingCharacters(in: .whitespaces)
        let groups = await Catalogs.searchAll(q, opdsCatalogs: store.opdsCatalogs)
        for b in groups.flatMap(\.books) where Matching.sameWork(main, b) && !work.books.contains(where: { $0.id == b.id }) {
            work.books.append(b)
        }
        findingMore = false
    }

    func runWeb() {
        webBusy = true
        Task {
            webHits = await WebSearch.search(title: work.title, author: work.author, sites: store.allSites)
            webBusy = false; webDone = true
        }
    }
}

// MARK: - My Shelf (grid or wooden shelf)

struct MyShelfView: View {
    @EnvironmentObject var store: LibraryStore
    @AppStorage("shelfStyle") private var style = "shelf"
    @State private var importing = false
    @State private var addLink = false
    @State private var link = ""

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Picker("View", selection: $style) { Text("Shelf").tag("shelf"); Text("Grid").tag("grid") }.pickerStyle(.segmented).padding(.horizontal)
                    if store.books.isEmpty {
                        VStack(spacing: 12) {
                            Image(systemName: "books.vertical").font(.system(size: 48)).foregroundColor(Theme.dim)
                            Text("Your shelf is empty. Download a book from Discover or Search, or import a file.").multilineTextAlignment(.center).foregroundColor(Theme.dim)
                        }.frame(maxWidth: .infinity).padding(40)
                    } else if style == "grid" {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 14)], spacing: 18) {
                            ForEach(store.books) { LibraryTile(book: $0, width: 104) }
                        }.padding(.horizontal)
                    } else { woodenShelf }
                }.padding(.vertical)
            }
            .background(Theme.bg)
            .navigationTitle("My Shelf")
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

    static var types: [UTType] {
        var t: [UTType] = [.epub, .pdf, .plainText, .html, .zip, .data]
        for e in ["fb2", "mobi", "azw3", "azw", "cbz", "cbr", "docx", "djvu"] { if let x = UTType(filenameExtension: e) { t.append(x) } }
        return t
    }

    var woodenShelf: some View {
        let rows = stride(from: 0, to: store.books.count, by: 3).map { Array(store.books[$0..<min($0 + 3, store.books.count)]) }
        return VStack(spacing: 0) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                VStack(spacing: 0) {
                    HStack(alignment: .bottom, spacing: 18) {
                        ForEach(row) { b in
                            Button { store.open(b) } label: { CoverView(title: b.title, author: b.author, url: b.coverURL, width: 92) }
                                .buttonStyle(.plain)
                                .contextMenu { Button(role: .destructive) { store.remove(b) } label: { Label("Remove", systemImage: "trash") } }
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
    @State private var q = ""
    @State private var hits: [DeepMine.Hit] = []
    @State private var busy = false

    var body: some View {
        NavigationView {
            List {
                if !hits.isEmpty || busy {
                    Section("\(hits.count) passages") {
                        if busy { ProgressView() }
                        ForEach(hits) { h in
                            Button {
                                if let b = store.book(h.bookID) { store.open(b, find: q, chapter: h.chapter) }
                            } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text("\(h.bookTitle) · \(h.chapterTitle)").font(.caption).foregroundColor(Theme.dim).lineLimit(1)
                                    Text(h.snippet).font(.callout).lineLimit(4)
                                }
                            }
                        }
                    }
                }
                Section {
                    Text(OnDeviceAI.statusText).font(.caption).foregroundColor(Theme.dim)
                    ForEach(store.books) { b in
                        NavigationLink(destination: BookMineView(book: b)) {
                            VStack(alignment: .leading) { Text(b.title).lineLimit(1); Text(b.format.uppercased()).font(.caption2).foregroundColor(Theme.dim) }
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

    func run() {
        busy = true
        let root = store.indexRoot, books = store.books, query = q
        Task.detached {
            let r = DeepMine.search(query, books: books, indexRoot: root)
            await MainActor.run { hits = r; busy = false }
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
    @EnvironmentObject var store: LibraryStore
    @AppStorage("showIslamicContent") private var showIslamic = false
    @AppStorage("fontSize") private var fontSize = 110
    @AppStorage("readerTheme") private var theme = "dark"
    @State private var newCatalog = ""
    @State private var siteName = ""
    @State private var siteURL = ""

    var body: some View {
        NavigationView {
            Form {
                Section { Toggle("Show Islamic content", isOn: $showIslamic) } header: { Text("Content") }
                    footer: { Text("Off by default: Islamic books are left out of shelves and search results. Pull to refresh Discover after changing it.") }
                Section("Reader") {
                    Stepper("Text size \(fontSize)%", value: $fontSize, in: 70...240, step: 10)
                    Picker("Theme", selection: $theme) { Text("Dark").tag("dark"); Text("Sepia").tag("sepia"); Text("Light").tag("light") }
                }
                Section { 
                    ForEach(store.opdsCatalogs, id: \.self) { u in Text(u.absoluteString).font(.caption) }
                        .onDelete { idx in idx.map { store.opdsCatalogs[$0] }.forEach { store.removeCatalog($0) } }
                    HStack {
                        TextField("https://example.org/opds", text: $newCatalog).textInputAutocapitalization(.never).keyboardType(.URL)
                        Button("Add") { if let u = URL(string: newCatalog), u.scheme?.hasPrefix("http") == true { store.addCatalog(u); newCatalog = "" } }
                    }
                } header: { Text("OPDS catalogs") } footer: { Text("Add a free, legal OPDS catalog by URL. It's included in Search.") }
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
                    Text("Libra searches only free, legal sources: Project Gutenberg, Standard Ebooks, Open Library and Internet Archive (open items only), DOAB, OAPEN, Wikisource and OPDS catalogs you add. It never uses LibGen, Anna's Archive, Z-Library or other pirate sites, and opens DRM-free files only. Web libraries are shown in a browser and are not copied.")
                        .font(.caption).foregroundColor(Theme.dim)
                    Link("Source code on GitHub", destination: URL(string: "https://github.com/drjohnasaad/Libra")!)
                }
            }
            .navigationTitle("Settings")
        }
        .navigationViewStyle(.stack)
    }
}
