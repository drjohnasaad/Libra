import SwiftUI
import UIKit
import WebKit
import Combine

/// EPUB and every format converted to reflowable HTML (TXT, HTML, FB2, MOBI/AZW3, DOCX, Wikisource):
/// paginated like Apple Books, page curl, Themes & Settings, highlights, notes, bookmarks, search, translate.
struct FlowReader: View {
    let book: LibraryBook
    let doc: BookDocument
    let dir: URL
    var find: String?
    var startChapter: Int?

    @EnvironmentObject var store: LibraryStore
    @EnvironmentObject var readerExit: ReaderExit
    @Environment(\.dismiss) var dismiss
    @ObservedObject private var speech = Speech.shared
    @StateObject private var holder = FlowHolder()
    @StateObject private var web = WebController()
    @State private var style = ReaderStyle.load()
    @State private var chrome = false
    @State private var sheet: Sheet?
    @State private var toast: String?
    @State private var translateText: String?
    @State private var noteFor: (chapter: Int, text: String)?
    @State private var noteDraft = ""
    @State private var showNote = false
    @State private var scrollChapter = 0
    @State private var scrollFraction = 0.0
    @State private var size: CGSize = .zero
    @State private var leftDrawer = false
    @State private var rightDrawer = false
    @State private var lookupText: String?

    enum Sheet: String, Identifiable { case toc, marks, style, search, mine; var id: String { rawValue } }

    var rtl: Bool { doc.rtl || book.isRTL }
    var current: LibraryBook { store.book(book.id) ?? book }
    var flow: FlowBook { holder.book(doc: doc, dir: dir, rtl: rtl, style: style) }
    var theme: ReaderTheme { ReaderCSS.theme(style) }
    var twoUp: Bool { style.multipleColumns && size.width > size.height && size.width >= 700 }
    var chapter: Int { style.turn == "scroll" ? scrollChapter : flow.current.chapter }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color(theme.bg).ignoresSafeArea()
                if style.turn == "scroll" { scrollBody } else { pagedBody }
                VStack(spacing: 0) {
                    if chrome { topBar.transition(.opacity) }
                    Spacer()
                    if chrome { bottomBar.transition(.opacity) }
                }
                if let toast { Text(toast).font(.callout.bold()).padding(12).background(.ultraThinMaterial).cornerRadius(12).transition(.opacity) }
                if !chrome { pullStrip }
                DrawerOverlay(left: $leftDrawer, right: $rightDrawer, edgesEnabled: !flow.selectionActive) {
                    ContentsDrawer(title: book.title, toc: tocRows, bookmarks: bookmarkRows, highlights: highlightRows) { leftDrawer = false }
                } rightContent: {
                    LibraryDrawer(book: current, onOpen: { b in switchBook(b) }, onCatalog: { c in showCatalog(c) }) { rightDrawer = false }
                }
            }
            .onAppear { size = geo.size }
            .onChange(of: geo.size) { s in size = s }
        }
        .statusBarHidden(!chrome)
        .persistentSystemOverlays(chrome ? .automatic : .hidden)
        .animation(UIAccessibility.isReduceMotionEnabled ? nil : .easeInOut(duration: 0.2), value: chrome)
        .onAppear(perform: setup)
        .onDisappear { saveNow(); ReaderScreenLock.end(); Speech.shared.stop() }
        .onChange(of: style) { s in s.save(); flow.restyle(s); ReaderScreenLock.apply(s); if s.turn == "scroll" { restyleScroll() } }
        .sheet(item: $sheet) { s in sheetView(s).preferredColorScheme(.dark) }
        .sheet(isPresented: Binding(get: { lookupText != nil }, set: { if !$0 { lookupText = nil } })) {
            WordLookupSheet(text: lookupText ?? "").presentationDetents([.medium, .large]).preferredColorScheme(.dark)
        }
        .modifier(TranslateModifier(text: $translateText))
        .alert("Note", isPresented: $showNote) {
            TextField("Your note", text: $noteDraft)
            Button("Save") { if let n = noteFor { addHighlight(n.chapter, n.text, note: noteDraft) }; noteFor = nil }
            Button("Cancel", role: .cancel) { noteFor = nil }
        } message: { Text(noteFor.map { String($0.text.prefix(140)) } ?? "") }
    }

    // MARK: Paged (curl / slide / fade)

    var pagedBody: some View {
        CurlPagerView(config: .init(style: style.turn, twoUp: twoUp, rtl: rtl, pageColor: theme.bg), source: flow, initial: {
            let ch = min(max(0, startChapter ?? book.chapter), doc.chapters.count - 1)
            if let f = find, !f.isEmpty { return flow.makePage(chapter: ch, page: 0, find: f) }
            return flow.makePage(chapter: ch, page: 0, fraction: startChapter == nil ? book.fraction : 0)
        }, onMake: { c in flow.pager = c }, sound: style.pageSound ?? false, onPull: { y, ended in readerExit.pull(y, ended: ended) })
        .ignoresSafeArea()
    }

    // MARK: Scroll

    var scrollBody: some View {
        FlowWebView(url: dir.appendingPathComponent(doc.chapters[min(scrollChapter, doc.chapters.count - 1)].path), root: dir, controller: web,
                    onLoad: scrollLoaded, onScroll: { f in scrollFraction = f; save(scrollChapter, f) },
                    onSelection: { a, t in selection(a, chapter: scrollChapter, text: t) })
            .ignoresSafeArea(edges: .bottom)
            .onTapGesture { chrome.toggle() }
    }
    func scrollLoaded() {
        restyleScroll()
        for h in current.highlights where h.chapter == scrollChapter { web.js("libra.mark(\(WebController.q(h.text)), 'libra-hl', false)") }
        let f = scrollFraction
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { web.js("libra.go(\(f))") }
    }
    func restyleScroll() { web.js("libra.style(\(WebController.q(ReaderCSS.css(style, rtl: rtl, paged: false))))") }

    // MARK: Setup

    func setup() {
        ReaderScreenLock.begin(style)
        scrollChapter = min(max(0, startChapter ?? book.chapter), doc.chapters.count - 1)
        scrollFraction = startChapter == nil ? book.fraction : 0
        let f = flow
        refreshHighlights()
        f.onChrome = { chrome.toggle() }
        f.onMoved = { c, frac in save(c, frac) }
        f.onHighlight = { c, t, n in addHighlight(c, t, note: n ?? "", alreadyMarked: true) }
        f.onNoteRequest = { c, t in noteFor = (c, t); noteDraft = ""; showNote = true }
        f.onTranslate = { t in if WordLookup.isWordLike(t) { lookupText = t } else { translateText = t } }
        f.onDefine = { t in if WordLookup.isWordLike(t) { lookupText = t } else { translateText = t } }
        f.onShareQuote = { t in shareQuote(t) }
    }

    func refreshHighlights() {
        var m: [Int: [String]] = [:]
        for h in current.highlights { m[h.chapter, default: []].append(h.text) }
        flow.highlightTexts = m
    }

    func selection(_ a: FlowPageVC.SelAction, chapter: Int, text: String) {
        switch a {
        case .highlight: addHighlight(chapter, text); web.js("libra.mark(\(WebController.q(text)), 'libra-hl', false)")
        case .note: noteFor = (chapter, text); noteDraft = ""; showNote = true
        case .translate: if WordLookup.isWordLike(text) { lookupText = text } else { translateText = text }
        case .share: shareQuote(text)
        case .define: if WordLookup.isWordLike(text) { lookupText = text } else { translateText = text }
        }
    }

    func shareQuote(_ t: String) {
        let img = store.coverURL(book).flatMap { $0.isFileURL ? UIImage(contentsOfFile: $0.path) : nil }
        ShareService.shareQuote(String(t.prefix(600)), book: book.title, author: book.author, cover: img)
    }

    func addHighlight(_ c: Int, _ t: String, note: String = "", alreadyMarked: Bool = false) {
        var h = Highlight(chapter: c, text: String(t.prefix(1000)))
        h.note = note; h.color = "yellow"; h.style = "highlight"
        store.update(book.id) { $0.highlights.append(h) }
        refreshHighlights()
        if !alreadyMarked, style.turn != "scroll" { flow.visiblePage?.js("libra.mark(\(WebController.q(t)), 'libra-hl')") }
        flash(note.isEmpty ? "Highlighted" : "Note saved")
    }

    func save(_ c: Int, _ f: Double) {
        let n = max(doc.chapters.count, 1)
        let p = (Double(c) + f) / Double(n)
        store.update(book.id) { $0.chapter = c; $0.fraction = f; $0.progress = p; $0.lastOpened = Date() }
    }

    func flash(_ s: String) {
        withAnimation { toast = s }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.4) { withAnimation { toast = nil } }
    }

    func go(chapter c: Int, find: String? = nil, fraction: Double? = nil) {
        if style.turn == "scroll" {
            if let find { DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { web.js("libra.mark(\(WebController.q(find)), 'libra-find', true)") } }
            scrollFraction = fraction ?? 0; scrollChapter = c
        } else {
            flow.jump(chapter: c, page: 0, find: find, fraction: fraction)
        }
    }

    // MARK: Chrome

    var topBar: some View {
        HStack(spacing: 16) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.backward").font(.title3.weight(.semibold)).frame(minWidth: 30, minHeight: 30).contentShape(Rectangle())
            }.accessibilityLabel("Close book")
            Button { chrome = false; leftDrawer = true } label: { Image(systemName: "list.bullet") }.accessibilityLabel("Contents")
            Spacer()
            Text(book.title).font(.subheadline.weight(.semibold)).lineLimit(1)
            Spacer()
            Button { chrome = false; rightDrawer = true } label: { Image(systemName: "books.vertical") }.accessibilityLabel("Library drawer")
            Button { sheet = .style } label: { Text("Aa").font(.body.weight(.semibold)) }.accessibilityLabel("Themes and settings")
            Button { sheet = .search } label: { Image(systemName: "magnifyingglass") }
            Button { toggleBookmark() } label: { Image(systemName: bookmarked ? "bookmark.fill" : "bookmark") }
            Menu {
                Button { exitTo(2) } label: { Label("Go to Library", systemImage: "books.vertical") }
                Button { exitTo(1) } label: { Label("Go to Search", systemImage: "magnifyingglass") }
                Button { sheet = .marks } label: { Label("Bookmarks & highlights", systemImage: "bookmark.fill") }
                ShareMenuItems(book: current, chapterTitles: doc.chapters.map(\.title))
                Button { translatePage() } label: { Label("Translate page", systemImage: "character.bubble") }.disabled(!Translate.available)
                Button { readAloud() } label: { Label(speech.speaking ? "Stop reading aloud" : "Read aloud", systemImage: speech.speaking ? "stop.fill" : "speaker.wave.2") }
                Button { sheet = .mine } label: { Label("Summarize / ask this book", systemImage: "sparkles") }
            } label: { Image(systemName: "ellipsis.circle") }
        }
        .foregroundColor(.white)
        .padding(.horizontal, 18).padding(.vertical, 12)
        .background(.ultraThinMaterial)
        .environment(\.colorScheme, .dark)
        .gesture(DragGesture(minimumDistance: 12).onChanged { v in readerExit.pull(v.translation.height, ended: false) }.onEnded { v in readerExit.pull(v.translation.height, ended: true) })
    }

    /// Swipe down from the top of the page to close the book (works in every page-turn mode).
    var pullStrip: some View {
        VStack {
            Color.clear.frame(height: 44).frame(maxWidth: .infinity).contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 12).onChanged { v in readerExit.pull(v.translation.height, ended: false) }.onEnded { v in readerExit.pull(v.translation.height, ended: true) })
            Spacer()
        }
    }

    func exitTo(_ tab: Int) { saveNow(); Router.shared.tab = tab; dismiss() }

    func saveNow() {
        if style.turn == "scroll" { save(scrollChapter, scrollFraction) }
        else if let p = flow.visiblePage, !p.isBlank { save(p.chapter, p.fraction) }
    }

    /// Another book from the Library drawer: close this one, then open that one.
    func switchBook(_ b: LibraryBook) {
        rightDrawer = false
        saveNow()
        store.reading = nil
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.55) { store.open(b) }
    }
    func showCatalog(_ c: CatalogBook) {
        rightDrawer = false
        saveNow()
        dismiss()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.55) { Router.shared.show(c) }
    }

    var tocRows: [DrawerRow] {
        let cur = chapter
        let currentEntry = doc.toc.lastIndex(where: { $0.chapter <= cur })
        return doc.toc.enumerated().map { i, t in
            DrawerRow(id: "t\(i)", title: t.title.isEmpty ? "Section \(t.chapter + 1)" : t.title, level: t.level, current: i == currentEntry) {
                leftDrawer = false; go(chapter: t.chapter)
            }
        }
    }
    var bookmarkRows: [DrawerRow] {
        current.bookmarks.map { m in
            DrawerRow(id: m.id.uuidString, title: m.label, subtitle: m.date.formatted(date: .abbreviated, time: .omitted)) { leftDrawer = false; go(chapter: m.chapter, fraction: m.fraction) }
        }
    }
    var highlightRows: [DrawerRow] {
        current.highlights.map { h in
            DrawerRow(id: h.id.uuidString, title: h.text, subtitle: (h.note.isEmpty ? "" : "✎ \(h.note) · ") + (doc.chapters.indices.contains(h.chapter) ? flow.chapterTitle(h.chapter) : ""),
                      color: HighlightColors.color(h.color)) { leftDrawer = false; go(chapter: h.chapter, find: h.text) }
        }
    }

    var bottomBar: some View {
        VStack(spacing: 6) {
            if doc.chapters.count > 1 {
                Slider(value: Binding(get: { Double(chapter) }, set: { v in let c = Int(v.rounded()); if c != chapter { go(chapter: c) } }),
                       in: 0...Double(doc.chapters.count - 1), step: 1)
                    .tint(.white)
                    .environment(\.layoutDirection, rtl ? .rightToLeft : .leftToRight)
            }
            Text(statusText).font(.caption).foregroundColor(.white.opacity(0.75)).monospacedDigit()
            HStack {
                quick("books.vertical", "Library") { exitTo(2) }
                quick("magnifyingglass", "Search") { exitTo(1) }
                quick("list.bullet", "Contents") { chrome = false; leftDrawer = true }
                quick("textformat.size", "Aa") { sheet = .style }
            }.padding(.top, 2)
        }
        .padding(.horizontal, 20).padding(.top, 10).padding(.bottom, 14)
        .background(.ultraThinMaterial)
        .environment(\.colorScheme, .dark)
    }

    func quick(_ icon: String, _ title: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 3) { Image(systemName: icon).font(.body); Text(title).font(.caption2) }.frame(maxWidth: .infinity)
        }.foregroundColor(.white).accessibilityLabel(title)
    }

    var statusText: String {
        let title = doc.chapters.indices.contains(chapter) ? flow.chapterTitle(chapter) : ""
        if style.turn == "scroll" { return "\(title) · \(Int(scrollFraction * 100))%" }
        var parts: [String] = []
        if let total = flow.totalPages, let n = flow.absolutePage(chapter: flow.current.chapter, page: flow.current.page) { parts.append("\(n) of \(total)") }
        if let left = flow.pagesLeftInChapter() { parts.append(left == 0 ? "Last page in chapter" : "\(left) page\(left == 1 ? "" : "s") left in chapter") }
        return parts.isEmpty ? title : parts.joined(separator: " · ")
    }

    var bookmarked: Bool {
        let c = chapter
        let f = style.turn == "scroll" ? scrollFraction : (flow.visiblePage?.fraction ?? 0)
        return current.bookmarks.contains { $0.chapter == c && abs($0.fraction - f) < 0.02 }
    }

    func toggleBookmark() {
        let c = chapter
        let f = style.turn == "scroll" ? scrollFraction : (flow.visiblePage?.fraction ?? 0)
        if bookmarked { store.update(book.id) { $0.bookmarks.removeAll { $0.chapter == c && abs($0.fraction - f) < 0.02 } }; flash("Bookmark removed") }
        else {
            let label = flow.chapterTitle(c) + " · \(Int(f * 100))%"
            store.update(book.id) { $0.bookmarks.append(Bookmark(chapter: c, fraction: f, label: label)) }
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            flash("Bookmarked")
        }
    }

    func translatePage() {
        let js = style.turn == "scroll" ? "document.body.innerText.slice(0, 3000)" : "libra.pageText()"
        let run: (Any?) -> Void = { r in if let t = (r as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty { translateText = String(t.prefix(3000)) } }
        if style.turn == "scroll" { web.js(js, run) } else { flow.visiblePage?.js(js, run) }
    }

    func readAloud() {
        if speech.speaking { speech.stop(); return }
        let run: (Any?) -> Void = { r in if let t = r as? String, !t.isEmpty { speech.speak(t) } }
        if style.turn == "scroll" { web.js("libra.text()", run) } else { flow.visiblePage?.js("libra.text()", run) }
    }

    // MARK: Sheets

    @ViewBuilder func sheetView(_ s: Sheet) -> some View {
        switch s {
        case .toc:
            NavigationView {
                List(Array(doc.toc.enumerated()), id: \.offset) { _, t in
                    Button { sheet = nil; go(chapter: t.chapter) } label: {
                        HStack {
                            Text(t.title.isEmpty ? "Section \(t.chapter + 1)" : t.title).padding(.leading, CGFloat(t.level) * 14)
                                .foregroundColor(t.chapter == chapter ? .white : .white.opacity(0.75))
                                .fontWeight(t.chapter == chapter ? .semibold : .regular)
                            Spacer()
                        }
                    }
                }
                .listStyle(.plain)
                .navigationTitle("Contents").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { sheet = nil } } }
            }
        case .marks:
            MarksView(bookID: book.id, chapterTitles: doc.chapters.map(\.title)) { c, f, text in
                sheet = nil
                go(chapter: c, find: text, fraction: text == nil ? f : nil)
            }
        case .style:
            ThemesSheet(style: $style, rtl: rtl).presentationDetents([.medium, .large])
        case .search:
            BookSearchView(book: book) { hit, term in sheet = nil; go(chapter: hit.chapter, find: term) }
        case .mine:
            BookMineView(book: book)
        }
    }
}

/// Keeps one FlowBook alive for the reader's lifetime.
final class FlowHolder: ObservableObject {
    private var b: FlowBook?
    private var sub: AnyCancellable?
    func book(doc: BookDocument, dir: URL, rtl: Bool, style: ReaderStyle) -> FlowBook {
        if let b { return b }
        let n = FlowBook(doc: doc, dir: dir, rtl: rtl, style: style)
        b = n
        sub = n.objectWillChange.sink { [weak self] _ in DispatchQueue.main.async { self?.objectWillChange.send() } }
        return n
    }
}
