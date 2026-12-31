import SwiftUI
import PDFKit

// MARK: - Per-book PDF settings

struct PDFPrefs: Codable, Equatable {
    var mode = "curl"           // curl (Apple Books page curl) · fade · paged (slide) · scroll (vertical continuous)
    var theme = "original"      // original · sepia · gray · night
    var spread = true           // two pages side by side in landscape on iPad

    static func load(_ id: String) -> PDFPrefs {
        let ud = UserDefaults.standard
        if let d = ud.data(forKey: "pdfprefs." + id) ?? ud.data(forKey: "pdfprefs.default"), let p = try? JSONDecoder().decode(PDFPrefs.self, from: d) { return p }
        return PDFPrefs()
    }
    func save(_ id: String) {
        if let d = try? JSONEncoder().encode(self) {
            UserDefaults.standard.set(d, forKey: "pdfprefs." + id)
            UserDefaults.standard.set(d, forKey: "pdfprefs.default")
        }
    }
}

enum HighlightColors {
    static let all: [(String, Color)] = [("yellow", Color(red: 1, green: 0.84, blue: 0.29)), ("pink", Color(red: 1, green: 0.50, blue: 0.66)),
                                         ("blue", Color(red: 0.50, green: 0.70, blue: 1)), ("purple", Color(red: 0.71, green: 0.55, blue: 1)),
                                         ("orange", Color(red: 1, green: 0.69, blue: 0.38))]
    static func ui(_ name: String?) -> UIColor { UIColor(all.first { $0.0 == name }?.1 ?? all[0].1) }
    static func color(_ name: String?) -> Color { all.first { $0.0 == name }?.1 ?? all[0].1 }
}

// MARK: - PDFView subclass and controller

final class LibraPDFView: PDFView {
    var onTap: ((CGPoint) -> Void)?
    var onDoubleTap: ((CGPoint) -> Void)?
    var onSwipe: ((Bool) -> Void)?    // true = towards next page (left swipe in LTR)
    static var onTranslateSelection: ((String) -> Void)?

    override func buildMenu(with builder: UIMenuBuilder) {
        if Translate.available, let t = Self.onTranslateSelection {
            let a = UIAction(title: "Translate", image: UIImage(systemName: "character.bubble")) { [weak self] _ in
                if let s = self?.currentSelection?.string, !s.isEmpty { t(s) }
            }
            let m = UIMenu(title: "", options: .displayInline, children: [a])
            if builder.menu(for: .standardEdit) != nil { builder.insertSibling(m, afterMenu: .standardEdit) } else { builder.insertChild(m, atStartOfMenu: .root) }
        }
        super.buildMenu(with: builder)
    }
    private var installed = false
    private let gestureDelegate = SimultaneousGestures()

    override func didMoveToWindow() {
        super.didMoveToWindow()
        guard !installed, window != nil else { return }
        installed = true
        let double = UITapGestureRecognizer(target: self, action: #selector(doubleTapped(_:)))
        double.numberOfTapsRequired = 2
        double.delegate = gestureDelegate
        addGestureRecognizer(double)
        let single = UITapGestureRecognizer(target: self, action: #selector(tapped(_:)))
        single.require(toFail: double)
        single.delegate = gestureDelegate
        single.cancelsTouchesInView = false
        addGestureRecognizer(single)
        for dir in [UISwipeGestureRecognizer.Direction.left, .right] {
            let s = UISwipeGestureRecognizer(target: self, action: #selector(swiped(_:)))
            s.direction = dir
            s.delegate = gestureDelegate
            addGestureRecognizer(s)
        }
    }
    @objc func tapped(_ g: UITapGestureRecognizer) { onTap?(g.location(in: self)) }
    @objc func doubleTapped(_ g: UITapGestureRecognizer) { onDoubleTap?(g.location(in: self)) }
    @objc func swiped(_ g: UISwipeGestureRecognizer) {
        guard !isUsingPageViewController, displayMode == .singlePage || displayMode == .twoUp, scaleFactor <= scaleFactorForSizeToFit * 1.05 else { return }
        let left = g.direction == .left
        onSwipe?(displaysRTL ? !left : left)
    }
}

final class SimultaneousGestures: NSObject, UIGestureRecognizerDelegate {
    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
}

struct OutlineItem: Identifiable, Hashable { let id: Int; let title: String; let page: Int; let level: Int }
struct PDFHit: Identifiable { let id: Int; let page: Int; let label: String; let snippet: String; let selection: PDFSelection }

final class PDFController: NSObject, ObservableObject, PDFDocumentDelegate {
    let view = LibraPDFView()
    @Published var page = 0
    @Published var count = 1
    @Published var outline: [OutlineItem] = []
    @Published var selectionText = ""
    @Published var hits: [PDFHit] = []
    @Published var searching = false
    @Published var searchedPages = 0
    private var observers: [NSObjectProtocol] = []
    // 1.2: page-curl mode shows each page in its own single-page PDFView; `active` is the one on screen.
    @Published var curlMode = false
    var activeView: LibraPDFView?
    var zoomedInCurl = false
    weak var curl: CurlPagerController?
    var pageBackground = UIColor(white: 0.07, alpha: 1)
    var theme = "original"
    func retheme() { curl?.visible.compactMap { $0 as? PDFPageVC }.forEach { $0.applyTheme() } }
    lazy var curlSource = PDFCurlSource(self)
    var active: LibraPDFView { (curlMode ? activeView : nil) ?? view }

    var document: PDFDocument? { view.document }

    func open(_ url: URL, rtl: Bool) -> Bool {
        guard view.document == nil else { return true }
        guard let d = PDFDocument(url: url), !d.isLocked else { return false }
        view.document = d
        view.autoScales = true
        view.displaysRTL = rtl
        view.pageShadowsEnabled = true
        view.backgroundColor = UIColor(white: 0.07, alpha: 1)
        count = d.pageCount
        outline = Self.flatten(d)
        let nc = NotificationCenter.default
        observers.append(nc.addObserver(forName: .PDFViewPageChanged, object: view, queue: .main) { [weak self] _ in self?.pageChanged() })
        observers.append(nc.addObserver(forName: .PDFViewSelectionChanged, object: nil, queue: .main) { [weak self] n in
            guard let self, let v = n.object as? LibraPDFView, v === self.active else { return }
            self.selectionText = v.currentSelection?.string?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        })
        observers.append(nc.addObserver(forName: .PDFDocumentDidEndPageFind, object: d, queue: .main) { [weak self] n in
            if let i = n.userInfo?["PDFDocumentPageIndex"] as? Int { self?.searchedPages = i + 1 }
        })
        observers.append(nc.addObserver(forName: .PDFDocumentDidEndFind, object: d, queue: .main) { [weak self] _ in self?.searching = false })
        return true
    }

    deinit { observers.forEach { NotificationCenter.default.removeObserver($0) } }

    static func flatten(_ d: PDFDocument) -> [OutlineItem] {
        var out: [OutlineItem] = []
        func walk(_ o: PDFOutline, _ level: Int) {
            for i in 0..<o.numberOfChildren {
                guard let c = o.child(at: i) else { continue }
                if let pg = c.destination?.page { out.append(OutlineItem(id: out.count, title: c.label ?? "", page: d.index(for: pg), level: level)) }
                if level < 4 { walk(c, level + 1) }
            }
        }
        if let r = d.outlineRoot { walk(r, 0) }
        return out
    }

    func pageChanged() {
        guard let d = view.document, let p = view.currentPage else { return }
        page = d.index(for: p)
    }

    func go(_ p: Int, animated: Bool = false) {
        guard let d = view.document else { return }
        let i = min(max(0, p), d.pageCount - 1)
        if curlMode, let curl, let vc = curlSource.make(i) {
            curl.show(vc, animated: animated, forward: i >= page)
            return
        }
        guard let pg = d.page(at: i) else { return }
        view.go(to: pg)
    }

    func chapter(at p: Int) -> OutlineItem? { outline.filter { $0.page <= p }.max { ($0.page, $0.id) < ($1.page, $1.id) } }
    func pagesLeftInChapter(_ p: Int) -> Int? {
        guard !outline.isEmpty else { return nil }
        let next = outline.map(\.page).filter { $0 > p }.min() ?? count
        return max(0, next - p - 1)
    }

    // Layout: horizontal page-by-page (page view controller), vertical scroll, two-page spread in landscape
    func apply(_ prefs: PDFPrefs, wide: Bool) {
        pageBackground = prefs.theme == "night" ? UIColor(white: 0.93, alpha: 1) : UIColor(white: 0.07, alpha: 1)
        theme = prefs.theme
        curlMode = prefs.mode == "curl" || prefs.mode == "fade"
        if curlMode { return }
        let current = view.currentPage
        let spread = prefs.spread && wide
        if prefs.mode == "scroll" {
            view.usePageViewController(false, withViewOptions: nil)
            view.displayDirection = .vertical
            view.displayMode = spread ? .twoUpContinuous : .singlePageContinuous
        } else if spread {
            view.usePageViewController(false, withViewOptions: nil)
            view.displayDirection = .horizontal
            view.displayMode = .twoUp
        } else {
            view.displayMode = .singlePage
            view.displayDirection = .horizontal
            view.usePageViewController(true, withViewOptions: [UIPageViewController.OptionsKey.interPageSpacing: 16])
        }
        view.displaysAsBook = spread
        view.autoScales = true
        view.backgroundColor = prefs.theme == "night" ? UIColor(white: 0.93, alpha: 1) : UIColor(white: 0.07, alpha: 1)
        if let current { DispatchQueue.main.async { self.view.go(to: current) } }
    }

    func zoomToggle(at pt: CGPoint) {
        let fit = view.scaleFactorForSizeToFit
        if view.scaleFactor > fit * 1.05 {
            UIView.animate(withDuration: 0.25) { self.view.scaleFactor = fit }
            view.autoScales = true
        } else if let pg = view.page(for: pt, nearest: true) {
            let p = view.convert(pt, to: pg)
            view.autoScales = false
            UIView.animate(withDuration: 0.25) { self.view.scaleFactor = fit * 2.2 }
            view.go(to: CGRect(x: p.x - 60, y: p.y - 60, width: 120, height: 120), on: pg)
        }
    }

    // Search (PDFKit streams matches page by page)
    func search(_ q: String) {
        guard let d = view.document else { return }
        d.cancelFindString()
        hits = []; searchedPages = 0
        view.highlightedSelections = nil
        active.highlightedSelections = nil
        let t = q.trimmingCharacters(in: .whitespaces)
        guard t.count >= 2 else { searching = false; return }
        searching = true
        d.delegate = self
        d.beginFindString(t, withOptions: [.caseInsensitive, .diacriticInsensitive])
    }
    func stopSearch() { document?.cancelFindString(); searching = false }

    func didMatchString(_ instance: PDFSelection) {
        DispatchQueue.main.async { [weak self] in
            guard let self, self.hits.count < 600, let d = self.view.document, let pg = instance.pages.first else { return }
            let line = (instance.copy() as? PDFSelection) ?? instance
            line.extendForLineBoundaries()
            let idx = d.index(for: pg)
            instance.color = UIColor(red: 1, green: 0.75, blue: 0.2, alpha: 0.55)
            self.hits.append(PDFHit(id: self.hits.count, page: idx, label: pg.label ?? "\(idx + 1)", snippet: (line.string ?? "").trimmingCharacters(in: .whitespacesAndNewlines), selection: instance))
            self.view.highlightedSelections = self.hits.prefix(300).map(\.selection)
            if self.curlMode, let v = self.activeView { v.highlightedSelections = self.hits.filter { $0.page == self.page }.map(\.selection) }
        }
    }

    func show(_ h: PDFHit) {
        if curlMode {
            go(h.page)
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { self.active.setCurrentSelection(h.selection, animate: true) }
            return
        }
        view.setCurrentSelection(h.selection, animate: true)
        view.go(to: h.selection)
    }

    // Highlights / underline / notes (stored per book; drawn as PDFKit annotations from saved line boxes)
    func draw(_ h: Highlight) {
        guard let d = view.document, let pg = d.page(at: h.chapter) else { return }
        let rects: [CGRect]
        if let r = h.rects, !r.isEmpty { rects = r.compactMap { $0.count == 4 ? CGRect(x: $0[0], y: $0[1], width: $0[2], height: $0[3]) : nil } }
        else {
            // 1.0 highlights: find the text on its page
            guard let sel = d.findString(h.text, withOptions: []).first(where: { $0.pages.contains(pg) }) else { return }
            rects = sel.selectionsByLine().map { $0.bounds(for: pg) }
        }
        let underline = h.style == "underline"
        for r in rects where r.width > 0.5 {
            let a = PDFAnnotation(bounds: r, forType: underline ? .underline : .highlight, withProperties: nil)
            a.color = HighlightColors.ui(h.color).withAlphaComponent(underline ? 0.95 : 0.45)
            a.userName = h.id.uuidString
            if !h.note.isEmpty { a.contents = h.note }
            pg.addAnnotation(a)
        }
        if !h.note.isEmpty, let f = rects.first {
            let n = PDFAnnotation(bounds: CGRect(x: f.maxX + 2, y: f.maxY - 12, width: 12, height: 12), forType: .text, withProperties: nil)
            n.contents = h.note
            n.color = HighlightColors.ui(h.color)
            n.userName = h.id.uuidString
            pg.addAnnotation(n)
        }
    }

    func erase(_ id: UUID) {
        guard let d = view.document else { return }
        for i in 0..<d.pageCount { if let pg = d.page(at: i) { for a in pg.annotations where a.userName == id.uuidString { pg.removeAnnotation(a) } } }
    }

    /// Turns the current selection into highlights (one per page it spans).
    func makeHighlights(color: String, style: String, note: String) -> [Highlight] {
        guard let sel = active.currentSelection, let d = view.document else { return [] }
        var out: [Highlight] = []
        let lines = sel.selectionsByLine()
        for pg in sel.pages {
            let mine = lines.filter { $0.pages.contains(pg) }
            let rects = mine.map { $0.bounds(for: pg) }.filter { $0.width > 0.5 && $0.height > 0.5 }
            guard !rects.isEmpty else { continue }
            let text = mine.compactMap(\.string).joined(separator: " ").trimmingCharacters(in: .whitespacesAndNewlines)
            var h = Highlight(chapter: d.index(for: pg), text: String(text.prefix(1000)))
            h.note = note; h.color = color; h.style = style
            h.rects = rects.map { [Double($0.minX), Double($0.minY), Double($0.width), Double($0.height)] }
            out.append(h)
        }
        active.clearSelection()
        selectionText = ""
        return out
    }
}

struct PDFKitView: UIViewRepresentable {
    let controller: PDFController
    func makeUIView(context: Context) -> LibraPDFView { controller.view }
    func updateUIView(_ v: LibraPDFView, context: Context) {}
}

struct ThumbStrip: UIViewRepresentable {
    let pdfView: PDFView
    func makeUIView(context: Context) -> PDFThumbnailView {
        let t = PDFThumbnailView()
        t.pdfView = pdfView
        t.layoutMode = .horizontal
        t.thumbnailSize = CGSize(width: 26, height: 36)
        t.backgroundColor = .clear
        return t
    }
    func updateUIView(_ v: PDFThumbnailView, context: Context) {}
}

/// Page thumbnails for the contents grid, rendered off the main thread from a second copy of the document.
final class ThumbCache {
    private let doc: PDFDocument?
    private let cache = NSCache<NSNumber, UIImage>()
    private let queue = DispatchQueue(label: "libra.thumbs")
    init(url: URL) { doc = PDFDocument(url: url) }
    func image(_ i: Int, done: @escaping (UIImage?) -> Void) {
        if let c = cache.object(forKey: NSNumber(value: i)) { done(c); return }
        queue.async { [weak self] in
            let img = self?.doc?.page(at: i)?.thumbnail(of: CGSize(width: 180, height: 250), for: .cropBox)
            if let img { self?.cache.setObject(img, forKey: NSNumber(value: i)) }
            DispatchQueue.main.async { done(img) }
        }
    }
}

struct ThumbCell: View {
    let cache: ThumbCache
    let index: Int
    let current: Bool
    var compact = false
    @State private var img: UIImage?
    var body: some View {
        if compact {
            Group {
                if let img { Image(uiImage: img).resizable().scaledToFit() } else { Rectangle().fill(Color.white.opacity(0.08)).aspectRatio(0.72, contentMode: .fit) }
            }
            .frame(height: 40)
            .overlay(RoundedRectangle(cornerRadius: 2).stroke(current ? Color.white : Color.clear, lineWidth: 2))
            .onAppear { cache.image(index) { img = $0 } }
        } else { full }
    }
    var full: some View {
        VStack(spacing: 4) {
            Group {
                if let img { Image(uiImage: img).resizable().scaledToFit() } else { Rectangle().fill(Color.white.opacity(0.08)).aspectRatio(0.72, contentMode: .fit) }
            }
            .overlay(RoundedRectangle(cornerRadius: 3).stroke(current ? Color.white : Color.clear, lineWidth: 2))
            Text("\(index + 1)").font(.caption2).foregroundColor(current ? .white : Theme.dim)
        }
        .onAppear { cache.image(index) { img = $0 } }
    }
}

// MARK: - Reader

struct PDFReader: View {
    let book: LibraryBook
    let url: URL
    var find: String?
    var startPage: Int?

    @EnvironmentObject var store: LibraryStore
    @EnvironmentObject var readerExit: ReaderExit
    @Environment(\.dismiss) var dismiss
    @StateObject private var c = PDFController()
    @ObservedObject private var speech = Speech.shared
    @State private var prefs = PDFPrefs()
    @State private var chrome = false
    @State private var sheet: Sheet?
    @State private var failed = false
    @State private var scrub: Double = 0
    @State private var scrubbing = false
    @State private var brightness = Double(UIScreen.main.brightness)
    @State private var rstyle = ReaderStyle.load()
    @State private var leftDrawer = false
    @State private var rightDrawer = false
    @State private var lookupText: String?
    @State private var wide = false
    @State private var noteDraft = ""
    @State private var noteFor: UUID?
    @State private var newNote = false
    @State private var editing: Highlight?
    @State private var toast: String?
    @State private var thumbs: ThumbCache?
    @State private var translateText: String?

    enum Sheet: String, Identifiable { case contents, search, view, mine; var id: String { rawValue } }

    var rtl: Bool { book.isRTL }
    var current: LibraryBook { store.book(book.id) ?? book }
    var bookmarked: Bool { current.bookmarks.contains { $0.chapter == c.page } }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                (prefs.theme == "night" ? Color.black : Color(white: 0.07)).ignoresSafeArea()
                if failed {
                    VStack(spacing: 14) {
                        Image(systemName: "lock.doc").font(.system(size: 44))
                        Text("This PDF couldn't be opened (it may be password-protected).").multilineTextAlignment(.center)
                        Button("Close") { dismiss() }.buttonStyle(.borderedProminent).tint(.white).foregroundColor(.black)
                    }.foregroundColor(.white).padding()
                } else if c.curlMode {
                    // Themes are drawn inside each page (see PDFPageVC.applyTheme), not as SwiftUI filters over the curl.
                    CurlPagerView(config: .init(style: prefs.mode == "fade" ? "fade" : "curl", twoUp: wide && prefs.spread, rtl: rtl, pageColor: c.pageBackground),
                                  source: c.curlSource, initial: { c.curlSource.make(c.page) ?? c.curlSource.blankPage() },
                                  onMake: { p in c.curl = p }, sound: rstyle.pageSound ?? false,
                                  onPull: { y, ended in readerExit.pull(y, ended: ended) }).ignoresSafeArea()
                } else {
                    themed(PDFKitView(controller: c)).ignoresSafeArea()
                }
                VStack(spacing: 0) {
                    if chrome { topBar.transition(.move(edge: .top).combined(with: .opacity)) }
                    Spacer()
                    if !c.selectionText.isEmpty { selectionBar.transition(.scale(scale: 0.9).combined(with: .opacity)).padding(.bottom, 10) }
                    if chrome { bottomBar.transition(.move(edge: .bottom).combined(with: .opacity)) }
                }
                if let toast { Text(toast).font(.callout.bold()).padding(12).background(.ultraThinMaterial).cornerRadius(12).transition(.opacity) }
                if !chrome { pullStrip }
                DrawerOverlay(left: $leftDrawer, right: $rightDrawer, edgesEnabled: c.selectionText.isEmpty) {
                    ContentsDrawer(title: book.title, toc: tocRows, bookmarks: bookmarkRows, highlights: highlightRows) { leftDrawer = false }
                } rightContent: {
                    LibraryDrawer(book: current, onOpen: { b in switchBook(b) }, onCatalog: { cb in showCatalog(cb) }) { rightDrawer = false }
                }
            }
            .onAppear { setup(geo.size) }
            .onChange(of: geo.size) { s in updateWide(s) }
        }
        .statusBarHidden(!chrome)
        .persistentSystemOverlays(chrome ? .automatic : .hidden)
        .animation(.easeInOut(duration: 0.22), value: chrome)
        .animation(.easeInOut(duration: 0.2), value: c.selectionText.isEmpty)
        .onChange(of: c.page) { p in pageChanged(p) }
        .onChange(of: prefs) { p in p.save(book.id); c.apply(p, wide: wide); c.retheme() }
        .onChange(of: rstyle) { s in s.save(); ReaderScreenLock.apply(s) }
        .onDisappear { save(); ReaderScreenLock.end(); Speech.shared.stop(); c.stopSearch() }
        .sheet(isPresented: Binding(get: { lookupText != nil }, set: { if !$0 { lookupText = nil } })) {
            WordLookupSheet(text: lookupText ?? "").presentationDetents([.medium, .large]).preferredColorScheme(.dark)
        }
        .onReceive(NotificationCenter.default.publisher(for: .PDFViewAnnotationHit, object: nil)) { n in
            if let a = n.userInfo?["PDFAnnotationHit"] as? PDFAnnotation, let id = a.userName, let h = current.highlights.first(where: { $0.id.uuidString == id }) { editing = h }
        }
        .sheet(item: $sheet) { s in sheetView(s).preferredColorScheme(.dark) }
        .modifier(TranslateModifier(text: $translateText))
        .confirmationDialog("Highlight", isPresented: Binding(get: { editing != nil }, set: { if !$0 { editing = nil } }), presenting: editing) { h in
            ForEach(HighlightColors.all, id: \.0) { col in Button(col.0.capitalized) { update(h) { $0.color = col.0 } } }
            Button(h.style == "underline" ? "Highlight instead" : "Underline instead") { update(h) { $0.style = $0.style == "underline" ? "highlight" : "underline" } }
            Button(h.note.isEmpty ? "Add note" : "Edit note") { noteDraft = h.note; noteFor = h.id; newNote = true }
            Button("Copy text") { UIPasteboard.general.string = h.text }
            Button("Delete", role: .destructive) { c.erase(h.id); store.update(book.id) { $0.highlights.removeAll { $0.id == h.id } } }
        } message: { h in Text(h.note.isEmpty ? String(h.text.prefix(120)) : h.note) }
        .alert("Note", isPresented: $newNote) {
            TextField("Your note", text: $noteDraft)
            Button("Save") { saveNote() }
            Button("Cancel", role: .cancel) { noteFor = nil }
        }
    }

    @ViewBuilder func themed<V: View>(_ v: V) -> some View {
        switch prefs.theme {
        case "sepia": v.colorMultiply(Color(red: 1.0, green: 0.93, blue: 0.80))
        case "gray": v.colorMultiply(Color(white: 0.74))
        case "night": v.colorInvert().hueRotation(.degrees(180)).colorMultiply(Color(white: 0.86))
        default: v
        }
    }

    // MARK: Chrome

    var topBar: some View {
        HStack(spacing: 14) {
            Button { save(); dismiss() } label: {
                Image(systemName: "chevron.backward").font(.title3.weight(.semibold)).frame(minWidth: 30, minHeight: 30).contentShape(Rectangle())
            }.accessibilityLabel("Close book")
            VStack(spacing: 1) {
                Text(book.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                if let ch = c.chapter(at: c.page) { Text(ch.title).font(.caption2).foregroundColor(Theme.dim).lineLimit(1) }
            }.frame(maxWidth: .infinity)
            Button { chrome = false; leftDrawer = true } label: { Image(systemName: "list.bullet") }.accessibilityLabel("Contents")
            Button { chrome = false; rightDrawer = true } label: { Image(systemName: "books.vertical") }.accessibilityLabel("Library drawer")
            Button { sheet = .search } label: { Image(systemName: "magnifyingglass") }
            Button { toggleBookmark() } label: { Image(systemName: bookmarked ? "bookmark.fill" : "bookmark") }
            Button { sheet = .view } label: { Text("Aa").font(.body.weight(.semibold)) }
            Menu {
                Button { exitTo(2) } label: { Label("Go to Library", systemImage: "books.vertical") }
                Button { exitTo(1) } label: { Label("Go to Search", systemImage: "magnifyingglass") }
                Button { sheet = .contents } label: { Label("Pages & notes", systemImage: "square.grid.2x2") }
                Button { readAloud() } label: { Label(speech.speaking ? "Stop reading aloud" : "Read this page aloud", systemImage: speech.speaking ? "stop.fill" : "speaker.wave.2") }
                Button { if let t = c.document?.page(at: c.page)?.string, !t.isEmpty { translateText = String(t.prefix(3000)) } } label: { Label("Translate page", systemImage: "character.bubble") }.disabled(!Translate.available)
                Button { sheet = .mine } label: { Label("Summarize / ask this book", systemImage: "sparkles") }
                ShareMenuItems(book: current)
            } label: { Image(systemName: "ellipsis.circle") }
        }
        .foregroundColor(.white)
        .padding(.horizontal, 16).padding(.vertical, 10)
        .background(.ultraThinMaterial.opacity(0.98))
        .environment(\.colorScheme, .dark)
        .gesture(DragGesture(minimumDistance: 12).onChanged { v in readerExit.pull(v.translation.height, ended: false) }.onEnded { v in readerExit.pull(v.translation.height, ended: true) })
    }

    var pullStrip: some View {
        VStack {
            Color.clear.frame(height: 44).frame(maxWidth: .infinity).contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 12).onChanged { v in readerExit.pull(v.translation.height, ended: false) }.onEnded { v in readerExit.pull(v.translation.height, ended: true) })
            Spacer()
        }
    }

    func exitTo(_ tab: Int) { save(); Router.shared.tab = tab; dismiss() }
    func switchBook(_ b: LibraryBook) {
        rightDrawer = false; save()
        store.reading = nil
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.55) { store.open(b) }
    }
    func showCatalog(_ cb: CatalogBook) {
        rightDrawer = false; save(); dismiss()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.55) { Router.shared.show(cb) }
    }
    var tocRows: [DrawerRow] {
        let cur = c.chapter(at: c.page)?.id
        if c.outline.isEmpty {
            // No outline: every page, so the drawer still jumps.
            return (0..<c.count).map { i in DrawerRow(id: "p\(i)", title: "Page \(i + 1)", current: i == c.page) { leftDrawer = false; c.go(i, animated: true) } }
        }
        return c.outline.map { o in
            DrawerRow(id: "o\(o.id)", title: o.title.isEmpty ? "Page \(o.page + 1)" : o.title, subtitle: "Page \(o.page + 1)", level: o.level, current: o.id == cur) {
                leftDrawer = false; c.go(o.page, animated: true)
            }
        }
    }
    var bookmarkRows: [DrawerRow] {
        current.bookmarks.map { m in DrawerRow(id: m.id.uuidString, title: m.label, subtitle: m.date.formatted(date: .abbreviated, time: .omitted)) { leftDrawer = false; c.go(m.chapter, animated: true) } }
    }
    var highlightRows: [DrawerRow] {
        current.highlights.sorted { $0.chapter < $1.chapter }.map { h in
            DrawerRow(id: h.id.uuidString, title: h.text, subtitle: (h.note.isEmpty ? "" : "✎ \(h.note) · ") + "Page \(h.chapter + 1)", color: HighlightColors.color(h.color)) {
                leftDrawer = false; c.go(h.chapter, animated: true)
            }
        }
    }

    var bottomBar: some View {
        VStack(spacing: 8) {
            if c.curlMode, let thumbs {
                ScrollViewReader { proxy in
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(spacing: 4) {
                            ForEach(0..<c.count, id: \.self) { i in
                                Button { c.go(i, animated: true) } label: { ThumbCell(cache: thumbs, index: i, current: i == c.page, compact: true) }.buttonStyle(.plain).id(i)
                            }
                        }.padding(.horizontal, 10)
                    }
                    .frame(height: 46)
                    .onAppear { proxy.scrollTo(c.page, anchor: .center) }
                    .onChange(of: c.page) { p in withAnimation { proxy.scrollTo(p, anchor: .center) } }
                }
            } else {
                ThumbStrip(pdfView: c.view).frame(height: 44).padding(.horizontal, 8)
            }
            Slider(value: $scrub, in: 0...Double(max(1, c.count - 1)), step: 1, onEditingChanged: { e in
                scrubbing = e
                if !e { c.go(Int(scrub)) }
            })
            .tint(.white)
            .environment(\.layoutDirection, rtl ? .rightToLeft : .leftToRight)
            .padding(.horizontal, 16)
            Text(statusText).font(.caption).foregroundColor(Theme.dim).monospacedDigit()
            HStack {
                quick("books.vertical", "Library") { exitTo(2) }
                quick("magnifyingglass", "Search") { exitTo(1) }
                quick("list.bullet", "Contents") { chrome = false; leftDrawer = true }
                quick("textformat.size", "Aa") { sheet = .view }
            }.padding(.horizontal, 16)
        }
        .padding(.top, 8).padding(.bottom, 12)
        .background(.ultraThinMaterial.opacity(0.98))
        .environment(\.colorScheme, .dark)
    }

    func quick(_ icon: String, _ title: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { VStack(spacing: 3) { Image(systemName: icon).font(.body); Text(title).font(.caption2) }.frame(maxWidth: .infinity) }
            .foregroundColor(.white).accessibilityLabel(title)
    }

    var statusText: String {
        let p = scrubbing ? Int(scrub) : c.page
        var s = "Page \(p + 1) of \(c.count)"
        if let left = c.pagesLeftInChapter(p) { s += " · " + (left == 0 ? "last page in chapter" : "\(left) page\(left == 1 ? "" : "s") left in chapter") }
        else { s += " · \(max(0, c.count - p - 1)) left" }
        return s
    }

    var selectionBar: some View {
        HStack(spacing: 14) {
            ForEach(HighlightColors.all, id: \.0) { col in
                Button { highlight(col.0, "highlight") } label: { Circle().fill(col.1).frame(width: 24, height: 24).overlay(Circle().stroke(Color.white.opacity(0.7), lineWidth: 1)) }
            }
            Divider().frame(height: 22).background(Color.white.opacity(0.3))
            Button { highlight("yellow", "underline") } label: { Image(systemName: "underline") }
            Button { noteDraft = ""; noteFor = nil; newNote = true } label: { Image(systemName: "note.text.badge.plus") }
            Button { let t = c.selectionText; if WordLookup.isWordLike(t) { lookupText = t } else { translateText = t } } label: { Image(systemName: "character.book.closed") }.accessibilityLabel("Define and translate")
            if Translate.available { Button { translateText = c.selectionText } label: { Image(systemName: "character.bubble") }.accessibilityLabel("Translate") }
            Button { ShareService.shareQuote(String(c.selectionText.prefix(600)), book: book.title, author: book.author, cover: nil) } label: { Image(systemName: "quote.bubble") }.accessibilityLabel("Share quote")
            Button { UIPasteboard.general.string = c.selectionText; c.active.clearSelection(); flash("Copied") } label: { Image(systemName: "doc.on.doc") }
            Button { c.active.clearSelection(); c.selectionText = "" } label: { Image(systemName: "xmark.circle.fill") }
        }
        .font(.body.weight(.semibold))
        .foregroundColor(.white)
        .padding(.horizontal, 16).padding(.vertical, 10)
        .background(Capsule().fill(Color(white: 0.12)).shadow(color: .black.opacity(0.5), radius: 10, y: 4))
    }

    // MARK: Setup and actions

    func setup(_ size: CGSize) {
        guard c.document == nil else { return }
        prefs = PDFPrefs.load(book.id)
        guard c.open(url, rtl: rtl) else { failed = true; return }
        thumbs = ThumbCache(url: url)
        wide = UIDevice.current.userInterfaceIdiom == .pad && size.width > size.height
        c.apply(prefs, wide: wide)
        if c.curlMode { c.page = min(max(0, startPage ?? book.page), max(0, c.count - 1)) }
        c.view.onTap = { pt in tap(pt) }
        c.view.onDoubleTap = { pt in c.zoomToggle(at: pt) }
        c.view.onSwipe = { next in next ? c.view.goToNextPage(nil) : c.view.goToPreviousPage(nil) }
        c.curlSource.onChrome = { chrome.toggle() }
        LibraPDFView.onTranslateSelection = { t in if WordLookup.isWordLike(t) { lookupText = t } else { translateText = t } }
        ReaderScreenLock.begin(rstyle)
        for h in current.highlights { c.draw(h) }
        let start = startPage ?? book.page
        DispatchQueue.main.async {
            c.go(start)
            scrub = Double(start)
            if let find, !find.isEmpty, let d = c.document, let pg = d.page(at: start),
               let sel = d.findString(find, withOptions: [.caseInsensitive]).first(where: { $0.pages.contains(pg) }) {
                c.view.setCurrentSelection(sel, animate: true); c.view.go(to: sel)
            }
        }
    }

    func updateWide(_ s: CGSize) {
        let w = UIDevice.current.userInterfaceIdiom == .pad && s.width > s.height
        if w != wide { wide = w; c.apply(prefs, wide: w) }
    }

    func tap(_ pt: CGPoint) {
        if !c.selectionText.isEmpty { c.view.clearSelection(); c.selectionText = ""; return }
        let w = c.view.bounds.width
        let paged = prefs.mode == "paged"
        if paged && c.view.scaleFactor <= c.view.scaleFactorForSizeToFit * 1.05 {
            if pt.x < w * 0.18 { rtl ? c.view.goToNextPage(nil) : c.view.goToPreviousPage(nil); return }
            if pt.x > w * 0.82 { rtl ? c.view.goToPreviousPage(nil) : c.view.goToNextPage(nil); return }
        }
        chrome.toggle()
    }

    func pageChanged(_ p: Int) {
        if !scrubbing { scrub = Double(p) }
        save()
    }

    func save() {
        let pg = c.page, prog = Double(pg + 1) / Double(max(c.count, 1))
        store.update(book.id) { $0.page = pg; $0.chapter = pg; $0.progress = prog; $0.lastOpened = Date() }
    }

    func flash(_ s: String) {
        withAnimation { toast = s }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.4) { withAnimation { toast = nil } }
    }

    func toggleBookmark() {
        let pg = c.page
        if bookmarked { store.update(book.id) { $0.bookmarks.removeAll { $0.chapter == pg } }; flash("Bookmark removed") }
        else {
            let label = "Page \(pg + 1)" + (c.chapter(at: pg).map { " · " + $0.title } ?? "")
            store.update(book.id) { $0.bookmarks.append(Bookmark(chapter: pg, fraction: 0, label: label)) }
            flash("Bookmarked")
        }
    }

    func highlight(_ color: String, _ style: String, note: String = "") {
        let hs = c.makeHighlights(color: color, style: style, note: note)
        guard !hs.isEmpty else { return }
        hs.forEach { c.draw($0) }
        store.update(book.id) { $0.highlights += hs }
    }

    func saveNote() {
        if let id = noteFor, let h = current.highlights.first(where: { $0.id == id }) {
            update(h) { $0.note = noteDraft }
        } else if !c.selectionText.isEmpty {
            highlight("yellow", "highlight", note: noteDraft)
        }
        noteFor = nil
    }

    func update(_ h: Highlight, _ change: (inout Highlight) -> Void) {
        var n = h
        change(&n)
        c.erase(h.id)
        c.draw(n)
        store.update(book.id) { b in if let i = b.highlights.firstIndex(where: { $0.id == h.id }) { b.highlights[i] = n } }
    }

    func readAloud() {
        if speech.speaking { speech.stop(); return }
        if let t = c.document?.page(at: c.page)?.string, !t.isEmpty { speech.speak(t) }
    }

    // MARK: Sheets

    @ViewBuilder func sheetView(_ s: Sheet) -> some View {
        switch s {
        case .contents: contentsSheet
        case .search: searchSheet
        case .view: viewSheet.presentationDetents([.medium, .large])
        case .mine: BookMineView(book: book)
        }
    }

    var viewSheet: some View {
        NavigationView {
            Form {
                Section("Page turn") {
                    Picker("Layout", selection: $prefs.mode) {
                        Text("Curl").tag("curl")
                        Text("Slide").tag("paged")
                        Text("Fast fade").tag("fade")
                        Text("Scroll").tag("scroll")
                    }.pickerStyle(.segmented)
                    if UIDevice.current.userInterfaceIdiom == .pad { Toggle("Two pages in landscape", isOn: $prefs.spread) }
                }
                Section("Theme") {
                    HStack(spacing: 18) {
                        themeDot("original", "Original", .white, .black)
                        themeDot("sepia", "Sepia", Color(red: 0.97, green: 0.91, blue: 0.79), Color(red: 0.3, green: 0.22, blue: 0.15))
                        themeDot("gray", "Gray", Color(white: 0.62), .black)
                        themeDot("night", "Night", Color(white: 0.1), .white)
                    }.frame(maxWidth: .infinity)
                }
                Section("Brightness") {
                    BrightnessControls(style: $rstyle, brightness: $brightness)
                }
                Section {
                    Toggle("Page-turn sound", isOn: Binding(get: { rstyle.pageSound ?? false }, set: { rstyle.pageSound = $0; if $0 { PageSound.shared.play() } })).tint(.white)
                }
            }
            .navigationTitle("View").navigationBarTitleDisplayMode(.inline)
        }
    }

    func themeDot(_ key: String, _ label: String, _ bg: Color, _ fg: Color) -> some View {
        Button { prefs.theme = key } label: {
            VStack(spacing: 6) {
                Text("Aa").font(.system(size: 16, weight: .semibold, design: .serif)).foregroundColor(fg)
                    .frame(width: 50, height: 50).background(Circle().fill(bg))
                    .overlay(Circle().stroke(prefs.theme == key ? Color.white : Color.white.opacity(0.25), lineWidth: prefs.theme == key ? 3 : 1))
                Text(label).font(.caption2).foregroundColor(.white)
            }
        }.buttonStyle(.plain)
    }

    @State private var contentsTab = 0
    var contentsSheet: some View {
        NavigationView {
            VStack(spacing: 0) {
                Picker("", selection: $contentsTab) {
                    Text("Contents").tag(0); Text("Bookmarks").tag(1); Text("Notes").tag(2); Text("Pages").tag(3)
                }.pickerStyle(.segmented).padding()
                switch contentsTab {
                case 0:
                    List {
                        if c.outline.isEmpty { Text("This PDF has no table of contents. Use Pages to jump.").foregroundColor(Theme.dim) }
                        ForEach(c.outline) { o in
                            Button { sheet = nil; c.go(o.page) } label: {
                                HStack {
                                    Text(o.title.isEmpty ? "Page \(o.page + 1)" : o.title).padding(.leading, CGFloat(o.level) * 14)
                                        .foregroundColor(c.chapter(at: c.page)?.id == o.id ? .white : .white.opacity(0.8))
                                        .fontWeight(c.chapter(at: c.page)?.id == o.id ? .semibold : .regular)
                                    Spacer()
                                    Text("\(o.page + 1)").font(.caption).foregroundColor(Theme.dim)
                                }
                            }
                        }
                    }.listStyle(.plain)
                case 1:
                    List {
                        if current.bookmarks.isEmpty { Text("Tap the bookmark at the top to save a page.").foregroundColor(Theme.dim) }
                        ForEach(current.bookmarks) { m in
                            Button { sheet = nil; c.go(m.chapter) } label: {
                                HStack { Image(systemName: "bookmark.fill"); Text(m.label); Spacer(); Text(m.date, style: .date).font(.caption2).foregroundColor(Theme.dim) }
                            }
                        }.onDelete { idx in store.update(book.id) { $0.bookmarks.remove(atOffsets: idx) } }
                    }.listStyle(.plain)
                case 2:
                    List {
                        if current.highlights.isEmpty { Text("Select text on a page, then pick a colour, underline or note.").foregroundColor(Theme.dim) }
                        ForEach(current.highlights.sorted { $0.chapter < $1.chapter }) { h in
                            Button { sheet = nil; c.go(h.chapter) } label: {
                                HStack(alignment: .top, spacing: 10) {
                                    RoundedRectangle(cornerRadius: 2).fill(HighlightColors.color(h.color)).frame(width: 4)
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(h.text).lineLimit(4).underline(h.style == "underline")
                                            .multilineTextAlignment(TextTools.looksArabic(h.text) ? .trailing : .leading)
                                        if !h.note.isEmpty { Label(h.note, systemImage: "note.text").font(.caption).foregroundColor(.white.opacity(0.85)) }
                                        Text("Page \(h.chapter + 1)").font(.caption2).foregroundColor(Theme.dim)
                                    }
                                }
                            }
                        }.onDelete { idx in
                            let sorted = current.highlights.sorted { $0.chapter < $1.chapter }
                            let ids = idx.map { sorted[$0].id }
                            ids.forEach { c.erase($0) }
                            store.update(book.id) { $0.highlights.removeAll { ids.contains($0.id) } }
                        }
                    }.listStyle(.plain)
                default:
                    ScrollView {
                        if let thumbs {
                            LazyVGrid(columns: [GridItem(.adaptive(minimum: 92), spacing: 14)], spacing: 16) {
                                ForEach(0..<c.count, id: \.self) { i in
                                    Button { sheet = nil; c.go(i) } label: { ThumbCell(cache: thumbs, index: i, current: i == c.page) }.buttonStyle(.plain)
                                }
                            }.padding()
                        }
                    }
                }
            }
            .background(Theme.bg)
            .navigationTitle(book.title).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { sheet = nil } } }
        }
    }

    @State private var query = ""
    var searchSheet: some View {
        NavigationView {
            List {
                if c.searching || !c.hits.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        ProgressView(value: Double(c.searchedPages), total: Double(max(1, c.count))).tint(.white)
                        HStack {
                            Text("\(Int(Double(c.searchedPages) / Double(max(1, c.count)) * 100))% · \(c.hits.count) result\(c.hits.count == 1 ? "" : "s")").font(.caption).foregroundColor(Theme.dim)
                            Spacer()
                            if c.searching { Button("Stop") { c.stopSearch() }.font(.caption.bold()).buttonStyle(.borderless) }
                        }
                    }
                }
                ForEach(c.hits) { h in
                    Button { sheet = nil; DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { c.show(h) } } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Page \(h.label)").font(.caption).foregroundColor(Theme.dim)
                            highlighted(h.snippet, query).font(.callout).lineLimit(3)
                        }
                    }
                }
                if !c.searching && c.hits.isEmpty && !query.isEmpty && c.searchedPages > 0 { Text("No matches.").foregroundColor(Theme.dim) }
            }
            .listStyle(.plain)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search in this PDF")
            .onSubmit(of: .search) { c.search(query) }
            .navigationTitle("Search").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { sheet = nil } } }
        }
    }

    func highlighted(_ s: String, _ q: String) -> Text {
        guard !q.isEmpty, let r = s.range(of: q, options: [.caseInsensitive, .diacriticInsensitive]) else { return Text(s) }
        return Text(String(s[..<r.lowerBound])) + Text(String(s[r])).bold().foregroundColor(Color(red: 1, green: 0.8, blue: 0.4)) + Text(String(s[r.upperBound...]))
    }
}
