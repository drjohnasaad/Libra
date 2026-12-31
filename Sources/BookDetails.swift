import SwiftUI

extension Work {
    /// A shelf book shown in the details sheet (same id, so Read / progress match).
    static func from(_ b: LibraryBook) -> Work {
        var c = CatalogBook(id: b.id, title: b.title, author: b.author, source: b.source, coverURL: b.coverURL, language: b.language,
                            license: b.license, pageURL: URL(string: b.origin).flatMap { $0.scheme?.hasPrefix("http") == true ? $0 : nil })
        c.files = []
        return Work(title: b.title, author: b.author, books: [c])
    }
}

// MARK: - Book details · Where to find it

struct BookDetailView: View {
    @State var work: Work
    @EnvironmentObject var store: LibraryStore
    @EnvironmentObject var router: Router
    @Environment(\.dismiss) var dismiss
    @ObservedObject private var infos = BookInfoStore.shared
    @StateObject private var progress = SearchProgress()
    @State private var sizes: [String: Int64] = [:]
    @State private var expanded = false
    @State private var showEditions = false
    @State private var question = ""
    @State private var answer = ""
    @State private var asking = false
    @State private var correcting = false
    @State private var fixTitle = ""
    @State private var fixAuthor = ""
    @State private var editingAbout = false
    @State private var aboutDraft = ""
    @State private var worldOnly = false
    @State private var copied: String?
    @State private var browse: BrowseTarget?
    @StateObject private var similar = SimilarLoader()
    @StateObject private var buy = BuyLoader()
    @StateObject private var coverImg = CoverImageLoader()

    struct BrowseTarget: Identifiable { var id: String { url.absoluteString }; let url: URL; let name: String }

    var main: CatalogBook { work.books[0] }
    var key: String { main.id }
    var info: BookInfo? { infos.info(key) }
    var owned: LibraryBook? { work.books.lazy.compactMap { store.has($0) }.first }
    var cover: URL? { owned.flatMap { store.coverURL($0) } ?? work.cover ?? info?.cover }
    var isbn: String? { (info?.isbn13).flatMap { $0.isEmpty ? nil : $0 } ?? (info?.isbn10).flatMap { $0.isEmpty ? nil : $0 } ?? main.isbn }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    header
                    summary
                    isbnRow
                    facts
                    editions
                    BookRow(title: "Similar books · كتب مشابهة", books: similar.similar, loading: similar.loading && similar.similar.isEmpty)
                    BookRow(title: "More by this author · المزيد للمؤلف", books: similar.byAuthor)
                    whereToFind
                    linkLibraries
                    webLibraries
                    VStack(alignment: .leading, spacing: 8) {
                        BuySection(loader: buy, title: work.title, author: work.author, isbn: isbn) { u, n in browse = BrowseTarget(url: u, name: n) }
                    }
                    NavigationLink {
                        WebSearchView(title: work.title, author: work.author, isbn: isbn, altTitles: info?.altTitles ?? [:])
                    } label: {
                        Label("Search the web in every language", systemImage: "globe").frame(maxWidth: .infinity).padding(12)
                            .background(RoundedRectangle(cornerRadius: 12).fill(Theme.card))
                    }.buttonStyle(.plain)
                    askBox
                    sourceFooter
                    Spacer(minLength: 30)
                }
                .padding().foregroundColor(Theme.ink)
            }
            .background(HeroBackground(loader: coverImg))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) { Button("Close") { progress.stop(); dismiss() } }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Menu {
                        Button { Task { await loadInfo(force: true) } } label: { Label("Refresh details", systemImage: "arrow.clockwise") }
                        Button { fixTitle = info?.queryTitle.isEmpty == false ? info!.queryTitle : work.title; fixAuthor = work.author; correcting = true } label: {
                            Label("Correct the match", systemImage: "pencil")
                        }
                        Button { aboutDraft = info?.about ?? ""; editingAbout = true } label: { Label("Edit “About”", systemImage: "text.alignleft") }
                        if let b = owned { ShareMenuItems(book: b) }
                        else { Button { ShareService.shareLink(work.title, author: work.author, url: main.pageURL) } label: { Label("Share link", systemImage: "link") } }
                    } label: { Image(systemName: "ellipsis.circle") }
                }
            }
            .alert("Correct the match", isPresented: $correcting) {
                TextField("Title", text: $fixTitle)
                TextField("Author", text: $fixAuthor)
                Button("Search again") { Task { await loadInfo(force: true, title: fixTitle, author: fixAuthor) } }
                Button("Cancel", role: .cancel) {}
            } message: { Text("Libra looks the book up again with this title and author.") }
            .sheet(isPresented: $editingAbout) { aboutEditor }
            .sheet(item: $browse) { b in BrowserView(start: b.url, siteName: b.name).environmentObject(store).asaScheme() }
            .task {
                coverImg.load(cover)
                findMore()
                await loadInfo()
                coverImg.load(cover)
                similar.load(.init(title: work.title, author: work.author.isEmpty ? (info?.author ?? "") : work.author,
                                   subjects: (info?.subjects ?? []) + main.subjects, language: LangFilter.code(of: main), isbn: isbn))
                await buy.load(title: work.title, author: work.author, isbn: isbn)
            }
            .animation(.easeIn(duration: 0.5), value: info?.aiThemes)
            .animation(.easeIn(duration: 0.5), value: info?.about)
            .overlay(alignment: .top) {
                if let copied { Text("Copied \(copied)").font(.caption.bold()).padding(10).background(.ultraThinMaterial).cornerRadius(10).padding(.top, 8).transition(.opacity) }
            }
        }
    }

    // MARK: Header

    var headerBadge: (String, Int)? {
        if let o = owned { return (o.format, 0) }
        return work.badge
    }
    @ViewBuilder var authorLine: some View {
        let author: String = work.author.isEmpty ? (info?.author ?? "") : work.author
        if !author.isEmpty { Text(author).foregroundColor(Theme.dim) }
        else if let a = info?.aiAuthor, !a.isEmpty { Text(a).foregroundColor(Theme.dim).transition(.opacity) }
    }

    var chips: [String] {
        let fmt: String = owned?.format.uppercased() ?? main.bestFile?.format.uppercased() ?? ""
        let lang: String = info?.originalLanguage ?? LangFilter.label(LangFilter.code(of: main))
        let year: String = info?.year ?? ""
        let pages: String = info?.pages.map { "\($0) pages" } ?? ""
        let time: String = info?.readingTime ?? ""
        return [fmt, lang, year, pages, time].filter { !$0.isEmpty }
    }

    @ViewBuilder var chipsRow: some View {
        if !chips.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(chips, id: \.self) { c in
                        Text(c).font(.caption.weight(.semibold)).foregroundColor(Theme.ink.opacity(0.9))
                            .padding(.horizontal, 10).padding(.vertical, 5).background(Capsule().fill(Theme.ink.opacity(0.12)))
                    }
                }.padding(.horizontal, 2)
            }.fixedSize(horizontal: false, vertical: true)
        }
    }

    var header: some View {
        VStack(spacing: 18) {
            Cover3D(title: work.title, author: work.author, url: cover, width: 170, badge: headerBadge)
                .padding(.top, 8)
            VStack(alignment: .center, spacing: 6) {
                Text(work.title).font(.system(.title2, design: .serif).weight(.bold)).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
                authorLine
                chipsRow
                RatingLine(info: info)
                HStack(spacing: 10) {
                    primaryButton
                    if owned == nil && main.hasDirect {
                        DownloadIconButton(key: main.id, have: nil, size: 30) { Task { await store.download(main, openWhenDone: false) } }
                    }
                }.padding(.top, 4)
                if infos.loading.contains(key) { HStack(spacing: 6) { ProgressView().scaleEffect(0.7); Text("Fetching details…").font(.caption2).foregroundColor(Theme.dim) } }
            }
        }
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder var primaryButton: some View {
        if let have = owned {
            Button { store.open(have) } label: { Label("Read", systemImage: "book") }.buttonStyle(.borderedProminent).tint(Theme.accent).foregroundColor(Palette.onAccent)
        } else if main.hasDirect {
            if let p = store.downloads[main.id] { ProgressView(value: p).tint(Theme.accent).frame(width: 90) }
            else { Button("Download & read") { Task { await store.download(main) } }.buttonStyle(.borderedProminent).tint(Theme.accent).foregroundColor(Palette.onAccent) }
        } else if let r = main.readOnlineURL ?? main.pageURL {
            Button { browse = BrowseTarget(url: r, name: main.source.label) } label: { Label("Read online", systemImage: "safari") }.buttonStyle(.bordered)
        }
    }

    // MARK: Summary (2–4 lines, More)

    @ViewBuilder var summary: some View {
        let text = info?.about.isEmpty == false ? info!.about : main.summary
        if !text.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Text("About").font(.headline)
                    Spacer()
                }
                Text(text).font(.callout).foregroundColor(Theme.ink.opacity(0.88)).lineLimit(expanded ? nil : 4)
                    .environment(\.layoutDirection, TextTools.looksArabic(String(text.prefix(200))) ? .rightToLeft : .leftToRight)
                    .frame(maxWidth: .infinity, alignment: TextTools.looksArabic(String(text.prefix(200))) ? .trailing : .leading)
                if text.count > 220 { Button(expanded ? "Less" : "More") { withAnimation { expanded.toggle() } }.font(.caption.bold()) }
            }
            .id(text).transition(.opacity)
        } else if !infos.loading.contains(key) {
            Text("No description found yet.").font(.caption).foregroundColor(Theme.dim)
        }
    }

    @ViewBuilder var isbnRow: some View {
        if let i = info, !(i.isbn13.isEmpty && i.isbn10.isEmpty) {
            HStack(spacing: 10) {
                if !i.isbn13.isEmpty { isbnChip("ISBN-13", i.isbn13) }
                if !i.isbn10.isEmpty { isbnChip("ISBN-10", i.isbn10) }
            }
        }
    }

    func isbnChip(_ label: String, _ v: String) -> some View {
        Button {
            UIPasteboard.general.string = v
            withAnimation { copied = v }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.4) { withAnimation { copied = nil } }
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(label).font(.caption2).foregroundColor(Theme.dim)
                HStack(spacing: 4) { Text(v).font(.system(.callout, design: .monospaced)).bold(); Image(systemName: "doc.on.doc").font(.caption2) }
            }.padding(10).background(RoundedRectangle(cornerRadius: 10).fill(Theme.card))
        }.buttonStyle(.plain)
    }

    @ViewBuilder var facts: some View {
        if let i = info {
            VStack(alignment: .leading, spacing: 8) {
                fact("First published", i.year, ai: false)
                if i.year.isEmpty { fact("Era", i.aiEra, ai: true) }
                fact("Original language", i.originalLanguage.isEmpty ? i.aiLanguage : i.originalLanguage, ai: i.originalLanguage.isEmpty)
                fact("Genre", i.aiGenre, ai: true)
                fact("Key themes", i.aiThemes, ai: true)
                fact("Reading time", i.readingTime, ai: false)
                if !i.copiesSold.isEmpty { fact("Copies sold", i.copiesSold, ai: false) }
                if !i.subjects.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack { ForEach(i.subjects, id: \.self) { s in Text(s).font(.caption).padding(.horizontal, 10).padding(.vertical, 5).background(Capsule().fill(Theme.card)) } }
                    }
                }
                HStack(spacing: 14) {
                    if let w = i.wikipediaURL { Button("Wikipedia") { browse = BrowseTarget(url: w, name: "Wikipedia") }.font(.caption) }
                    if let o = i.olWorkURL { Button("Open Library") { browse = BrowseTarget(url: o, name: "Open Library") }.font(.caption) }
                }
            }
        }
    }

    @ViewBuilder func fact(_ label: String, _ value: String, ai: Bool) -> some View {
        if !value.isEmpty {
            HStack(alignment: .top) {
                Text(label).font(.caption).foregroundColor(Theme.dim).frame(width: 120, alignment: .leading).transition(.opacity)
                Text(value).font(.caption)
                Spacer()
            }
        }
    }

    // MARK: Editions

    @ViewBuilder var editions: some View {
        if let i = info, (i.editionCount ?? 0) > 0 || !i.editions.isEmpty {
            DisclosureGroup(isExpanded: $showEditions) {
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(i.editions.prefix(40)) { e in
                        VStack(alignment: .leading, spacing: 2) {
                            Text([e.year, e.publisher, e.language.uppercased()].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption.bold())
                            if !e.editionName.isEmpty || !e.title.isEmpty { Text([e.title, e.editionName].filter { !$0.isEmpty }.joined(separator: " — ")).font(.caption2).foregroundColor(Theme.dim) }
                            let isbns = [e.isbn13, e.isbn10].filter { !$0.isEmpty }
                            if !isbns.isEmpty {
                                Button { UIPasteboard.general.string = isbns[0]; withAnimation { copied = isbns[0] }; DispatchQueue.main.asyncAfter(deadline: .now() + 1.4) { withAnimation { copied = nil } } } label: {
                                    Text("ISBN " + isbns.joined(separator: " / ")).font(.system(.caption2, design: .monospaced))
                                }.buttonStyle(.plain).foregroundColor(Theme.ink.opacity(0.8))
                            }
                        }
                        Divider().background(Theme.ink.opacity(0.1))
                    }
                }.padding(.top, 6)
            } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text("Editions: \(i.editionCount ?? i.editions.count)").font(.headline)
                    let line = [i.firstEdition.isEmpty ? "" : "First edition \(i.firstEdition)", i.latestEditionYear.isEmpty ? "" : "latest \(i.latestEditionYear)"].filter { !$0.isEmpty }
                    if !line.isEmpty { Text(line.joined(separator: " · ")).font(.caption).foregroundColor(Theme.dim) }
                    if !i.editionStatement.isEmpty { Text(i.editionStatement).font(.caption2).foregroundColor(Theme.dim) }
                }
            }.tint(Theme.accent)
        }
    }

    // MARK: Ask about this book

    @State private var askOpen = false
    var askBox: some View {
        DisclosureGroup(isExpanded: $askOpen) {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    TextField("Ask about this book · اسأل عن الكتاب", text: $question).textFieldStyle(.roundedBorder).onSubmit(ask)
                    Button(action: ask) { Image(systemName: "arrow.up.circle.fill").font(.title3) }.disabled(question.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                if !answer.isEmpty { Text(answer).font(.callout).padding(10).frame(maxWidth: .infinity, alignment: .leading).background(RoundedRectangle(cornerRadius: 10).fill(Theme.card)).transition(.opacity) }
                Text(owned != nil ? "Answers come only from this book's text." : "Answers come only from the descriptions Libra found.").font(.caption2).foregroundColor(Theme.dim)
            }.padding(.top, 6)
        } label: { Label("Ask about this book", systemImage: "questionmark.bubble").font(.subheadline) }
        .tint(Theme.accent)
    }

    /// Small, honest note on where each part came from.
    @ViewBuilder var sourceFooter: some View {
        if let i = info {
            let parts: [String] = [
                i.about.isEmpty ? "" : "Summary: " + (i.aiAbout ? "on-device AI" : i.aboutSource),
                (i.aiThemes.isEmpty && i.aiGenre.isEmpty && i.aiEra.isEmpty && i.aiLanguage.isEmpty && i.aiAuthor.isEmpty) ? "" : "Themes, genre and guesses: on-device AI (from the book's text and descriptions)",
                i.ratingSource.isEmpty ? "" : "Rating: " + i.ratingSource,
                i.editions.isEmpty ? "" : "Editions: Open Library",
            ].filter { !$0.isEmpty }
            if !parts.isEmpty { Text(parts.joined(separator: " · ")).font(.system(size: 10)).foregroundColor(Theme.dim.opacity(0.8)).fixedSize(horizontal: false, vertical: true) }
        }
    }

    func ask() {
        let q = question.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return }
        asking = true; answer = ""
        let root = store.indexRoot, title = work.title
        var units: [DeepMine.Unit] = []
        if let b = owned { units = DeepMine.units(b.id, indexRoot: root) }
        if units.isEmpty, let i = info {
            units = [DeepMine.Unit(title: i.aboutSource.isEmpty ? "About" : i.aboutSource, text: ([i.about, main.summary] + i.subjects).joined(separator: "\n\n"))]
        }
        Task {
            answer = await OnDeviceAI.answer(q, units: units, title: title)
            asking = false
        }
    }

    var aboutEditor: some View {
        NavigationView {
            TextEditor(text: $aboutDraft).padding().background(Theme.bg)
                .navigationTitle("About").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel") { editingAbout = false } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Save") {
                            var i = info ?? BookInfo()
                            i.about = aboutDraft; i.aboutSource = "Edited by you"; i.aiAbout = false; i.edited = true
                            infos.set(key, i); editingAbout = false
                        }
                    }
                }
        }.asaScheme()
    }

    // MARK: Where to find it (streamed)

    var whereToFind: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Where to find it").font(.headline)
                Spacer()
                Text("Found in \(work.sourceCount) source\(work.sourceCount == 1 ? "" : "s")").font(.caption).foregroundColor(Theme.dim)
            }
            SearchProgressView(progress: progress, results: work.books.count)
            HStack(spacing: 8) {
                filterChip("All", !worldOnly) { worldOnly = false }
                filterChip("🌍 World libraries", worldOnly) { worldOnly = true }
            }
            ForEach(work.books.filter { !worldOnly || $0.source.isWorldLibrary }) { b in
                sourceRow(b).transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
    }

    func filterChip(_ t: String, _ on: Bool, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            Text(t).font(.caption.bold()).padding(.horizontal, 12).padding(.vertical, 6)
                .background(Capsule().fill(on ? Theme.accent : Theme.card)).foregroundColor(on ? Palette.onAccent : Theme.ink)
        }.buttonStyle(.plain)
    }

    func formats(_ b: CatalogBook) -> String {
        if b.wikisourceTitle != nil { return "Web text → reader" }
        if b.iaIdentifier != nil && b.files.isEmpty { return "EPUB / PDF / text (checked on download)" }
        if b.files.isEmpty { return b.readOnlineURL != nil ? "Read online" : "Catalogue record" }
        return b.formatList.map { $0.uppercased() }.joined(separator: " · ")
    }

    func sourceRow(_ b: CatalogBook) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                SourceIcon(domain: b.sourceDomain, name: b.sourceName, size: 20)
                Text((b.source.flag.isEmpty ? "" : b.source.flag + " ") + b.sourceName).bold()
                if let bd = b.badge { FormatBadge(format: bd.0, extra: bd.1) }
                Spacer()
                if let s = sizes[b.id] { Text(WebSearch.sizeText(s)).font(.caption).foregroundColor(Theme.dim) }
                if b.hasDirect { DownloadIconButton(key: b.id, have: store.has(b)) { Task { await store.download(b, openWhenDone: false) } } }
            }
            Text(formats(b)).font(.caption).foregroundColor(Theme.dim)
            if b.title != work.title { Text(b.title).font(.caption).lineLimit(2) }
            HStack {
                if let have = store.has(b) { Button("Read") { store.open(have) }.buttonStyle(.bordered) }
                else if let r = b.readOnlineURL { Button("Read online") { browse = BrowseTarget(url: r, name: b.source.label) }.buttonStyle(.bordered) }
                Spacer()
                if let p = b.pageURL { Button("Open page") { browse = BrowseTarget(url: p, name: b.source.label) }.font(.caption) }
            }
        }
        .padding(12).background(RoundedRectangle(cornerRadius: 10).fill(Theme.card))
        .task { await size(b) }
    }

    var linkLibraries: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("More world libraries").font(.headline).padding(.top, 6)
            Text("These libraries have no free API; Libra opens their own search.").font(.caption).foregroundColor(Theme.dim)
            ForEach(SourceRegistry.shared.linkSources.filter { $0.category != "papers" }) { e in
                if let u = e.link(work.title + (work.author.isEmpty ? "" : " " + work.author)) {
                    Button { browse = BrowseTarget(url: u, name: e.name) } label: {
                        SourceRow(name: (e.flag.isEmpty ? "" : e.flag + " ") + "Search on \(e.name)", domain: e.domain, trailing: "arrow.up.right.square")
                    }.buttonStyle(.plain)
                }
            }
            ForEach(Catalogs.linkLibraries.filter { l in !SourceRegistry.shared.entries.contains { $0.name.hasPrefix(l.name.components(separatedBy: " (").first ?? l.name) } }) { l in
                if let u = Catalogs.linkURL(l, query: work.title + (work.author.isEmpty ? "" : " " + work.author), isbn: isbn) {
                    Button { browse = BrowseTarget(url: u, name: l.name) } label: {
                        HStack { Text(l.flag); Text(l.name.contains("WorldCat") ? l.name : "Search on \(l.name)"); Spacer(); Image(systemName: "arrow.up.right.square").foregroundColor(Theme.dim) }
                            .padding(12).background(RoundedRectangle(cornerRadius: 10).fill(Theme.card))
                    }.buttonStyle(.plain)
                }
            }
        }
    }

    var webLibraries: some View {
        VStack(alignment: .leading, spacing: 8) {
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
        }
    }

    func size(_ b: CatalogBook) async {
        guard sizes[b.id] == nil, let f = b.bestFile, f.format != "wikisource" else { return }
        var r = URLRequest(url: f.url, timeoutInterval: 12); r.httpMethod = "HEAD"
        if let (_, resp) = try? await Net.session.data(for: r), resp.expectedContentLength > 0 { sizes[b.id] = resp.expectedContentLength }
    }

    // MARK: Loading

    func loadInfo(force: Bool = false, title: String? = nil, author: String? = nil) async {
        let t = title ?? work.title, a = author ?? work.author
        var local = "", words: Int?
        if let b = owned {
            let units = DeepMine.units(b.id, indexRoot: store.indexRoot)
            if !units.isEmpty {
                local = (units.prefix(40).map(\.title).joined(separator: " · ") + "\n\n" + units.map(\.text).joined(separator: "\n")).prefix(9000).description
                words = units.reduce(0) { $0 + $1.text.split(whereSeparator: { $0 == " " || $0 == "\n" }).count }
            }
        }
        let gid = main.id.hasPrefix("pg-") ? String(main.id.dropFirst(3)) : nil
        var base = BookInfo()
        base.cover = work.cover; base.author = a; base.about = main.summary; base.aboutSource = main.summary.isEmpty ? "" : main.source.label
        if let i = main.isbn { if i.count == 13 { base.isbn13 = i } else { base.isbn10 = i } }
        await infos.load(key: key, title: t, author: a, isbn: main.isbn, language: main.language, gutenbergID: gid, base: base, local: local, localWords: words, force: force)
        if let b = owned, let i = infos.info(key) {
            store.update(b.id) { x in
                if x.coverURL == nil, let c = i.cover { x.coverURL = c }
                if x.author.isEmpty, !i.author.isEmpty { x.author = i.author }
            }
        }
    }

    /// Streams every catalog and world library; matching editions appear as they arrive.
    func findMore() {
        let q = (work.title.components(separatedBy: CharacterSet(charactersIn: ":;(")).first ?? work.title).trimmingCharacters(in: .whitespaces)
        let srcs = Catalogs.sources(q, opdsCatalogs: store.opdsCatalogs, isbn: isbn)
        progress.start(srcs.map { ($0.id, $0.label) })
        let m = main
        progress.task = Task {
            await withTaskGroup(of: Void.self) { g in
                for s in srcs {
                    g.addTask {
                        let r = await Timeout.run(12) { await s.run() }
                        await MainActor.run {
                            guard let r else { progress.fail(s.id); return }
                            let matches = r.filter { Catalogs.keep($0) && (Matching.sameWork(m, $0) || (s.id == "hathi")) }
                            var added = 0
                            for b in matches where !work.books.contains(where: { $0.id == b.id }) {
                                withAnimation(.easeOut(duration: 0.3)) { work.books.append(b) }
                                added += 1
                            }
                            progress.done(s.id, added)
                        }
                    }
                }
            }
        }
    }
}
