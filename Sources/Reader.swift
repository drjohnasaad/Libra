import SwiftUI
import WebKit
import PDFKit
import AVFoundation

// MARK: - Read aloud (system TTS)

@MainActor
final class Speech: NSObject, ObservableObject, AVSpeechSynthesizerDelegate {
    static let shared = Speech()
    private let synth = AVSpeechSynthesizer()
    @Published var speaking = false
    override init() { super.init(); synth.delegate = self }

    func speak(_ text: String) {
        stop()
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
        try? AVAudioSession.sharedInstance().setActive(true)
        let u = AVSpeechUtterance(string: text)
        u.voice = AVSpeechSynthesisVoice(language: TextTools.looksArabic(String(text.prefix(500))) ? "ar-SA" : AVSpeechSynthesisVoice.currentLanguageCode())
        u.rate = AVSpeechUtteranceDefaultSpeechRate
        synth.speak(u)
        speaking = true
    }
    func stop() { synth.stopSpeaking(at: .immediate); speaking = false }
    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didFinish u: AVSpeechUtterance) { Task { @MainActor in self.speaking = false } }
}

// MARK: - Host: prepares the book, then shows the right reader

struct ReaderHost: View {
    let request: LibraryStore.ReadRequest
    @EnvironmentObject var store: LibraryStore
    @Environment(\.dismiss) var dismiss
    @State private var doc: BookDocument?

    var body: some View {
        Group {
            if let book = store.book(request.bookID) {
                if let doc {
                    switch doc.kind {
                    case "flow": FlowReader(book: book, doc: doc, dir: store.preparedDir(book), find: request.find, startChapter: request.chapter)
                    case "pdf": PDFReader(book: book, url: store.fileURL(book), find: request.find, startPage: request.chapter)
                    case "comic": ComicReader(book: book, doc: doc, dir: store.preparedDir(book))
                    default: unsupported(doc.message)
                    }
                } else {
                    VStack(spacing: 14) { ProgressView(); Text("Opening “\(book.title)”…").foregroundColor(Theme.dim) }
                        .frame(maxWidth: .infinity, maxHeight: .infinity).background(Theme.bg)
                        .task {
                            let file = store.fileURL(book), dir = store.preparedDir(book), fmt = book.format, origin = URL(string: book.origin)
                            let d = await Task.detached { Formats.prepare(file: file, format: fmt, into: dir, origin: origin) }.value
                            doc = d
                            store.update(book.id) { $0.lastOpened = Date(); if d.rtl && $0.language.isEmpty { $0.language = "ar" } }
                        }
                }
            } else { unsupported("This book was removed.") }
        }
        .preferredColorScheme(.dark)
        .onDisappear { Speech.shared.stop() }
    }

    func unsupported(_ msg: String) -> some View {
        VStack(spacing: 16) {
            Image(systemName: "doc.questionmark").font(.system(size: 44))
            Text(msg).multilineTextAlignment(.center).padding(.horizontal)
            Button("Close") { dismiss() }.buttonStyle(.borderedProminent).tint(.white).foregroundColor(.black)
        }.frame(maxWidth: .infinity, maxHeight: .infinity).background(Theme.bg).foregroundColor(.white)
    }
}

// MARK: - Reflowable reader (EPUB and converted formats)

final class WebController: ObservableObject {
    weak var web: WKWebView?
    func js(_ s: String, _ done: ((Any?) -> Void)? = nil) { web?.evaluateJavaScript(s) { r, _ in done?(r) } }
    static func q(_ s: String) -> String {
        let d = (try? JSONSerialization.data(withJSONObject: [s])) ?? Data("[\"\"]".utf8)
        let a = String(decoding: d, as: UTF8.self)
        return String(a.dropFirst().dropLast())
    }
}

struct FlowWebView: UIViewRepresentable {
    let url: URL
    let root: URL
    let controller: WebController
    let onLoad: () -> Void
    let onScroll: (Double) -> Void

    static let script = """
    window.libra = {
      style: function(css){ var s=document.getElementById('libra-style'); if(!s){ s=document.createElement('style'); s.id='libra-style'; (document.head||document.documentElement).appendChild(s);} s.textContent=css; },
      frac: function(){ var h=document.documentElement.scrollHeight-window.innerHeight; return h>0 ? window.scrollY/h : 0; },
      go: function(f){ var h=document.documentElement.scrollHeight-window.innerHeight; window.scrollTo(0, f*h); },
      mark: function(t, cls, scroll){
        if(!t) return false;
        var w=document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
        var n; while((n=w.nextNode())){
          var i=n.nodeValue.indexOf(t);
          if(i<0){ var low=n.nodeValue.toLowerCase(); i=low.indexOf(t.toLowerCase()); }
          if(i>=0){
            var r=document.createRange(); r.setStart(n,i); r.setEnd(n,i+t.length);
            var m=document.createElement('mark'); m.className=cls; r.surroundContents(m);
            if(scroll){ m.scrollIntoView({block:'center'}); }
            return true;
          }
        }
        if(scroll && window.find){ return window.find(t); }
        return false;
      },
      selection: function(){ return window.getSelection().toString(); },
      text: function(){ return document.body.innerText; }
    };
    var libraT=null;
    window.addEventListener('scroll', function(){ if(libraT) return; libraT=setTimeout(function(){ libraT=null; window.webkit.messageHandlers.libra.postMessage(window.libra.frac()); }, 400); });
    """

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.userContentController.addUserScript(WKUserScript(source: Self.script, injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        cfg.userContentController.add(context.coordinator, name: "libra")
        let w = WKWebView(frame: .zero, configuration: cfg)
        w.isOpaque = false
        w.backgroundColor = .clear
        w.navigationDelegate = context.coordinator
        controller.web = w
        context.coordinator.loaded = url
        w.loadFileURL(url, allowingReadAccessTo: root)
        return w
    }

    func updateUIView(_ w: WKWebView, context: Context) {
        context.coordinator.parent = self
        if context.coordinator.loaded != url {
            context.coordinator.loaded = url
            w.loadFileURL(url, allowingReadAccessTo: root)
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
        var parent: FlowWebView
        var loaded: URL?
        init(_ p: FlowWebView) { parent = p }
        func webView(_ w: WKWebView, didFinish n: WKNavigation!) { parent.onLoad() }
        func userContentController(_ u: WKUserContentController, didReceive m: WKScriptMessage) {
            if let f = m.body as? Double { parent.onScroll(f) } else if let i = m.body as? Int { parent.onScroll(Double(i)) }
        }
        func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            if let u = a.request.url, u.scheme == "http" || u.scheme == "https", a.navigationType == .linkActivated {
                UIApplication.shared.open(u); decisionHandler(.cancel); return
            }
            decisionHandler(.allow)
        }
    }
}

struct ReaderPrefs {
    static func css(size: Int, theme: String, font: String, rtl: Bool) -> String {
        let (bg, fg, link) : (String, String, String) = {
            switch theme {
            case "sepia": return ("#f4ecd8", "#3b2f2f", "#7a4b2a")
            case "light": return ("#ffffff", "#141414", "#3355aa")
            default: return ("#101012", "#e8e8ea", "#a9c4ff")
            }
        }()
        let family = font == "sans" ? "-apple-system, 'Helvetica Neue', 'Geeza Pro', sans-serif" : "Georgia, 'Times New Roman', 'Geeza Pro', serif"
        return """
        html,body{background:\(bg) !important;color:\(fg) !important;}
        body{font-family:\(family) !important;font-size:\(size)% !important;line-height:1.65 !important;padding:18px 20px 120px 20px !important;margin:0 !important;\(rtl ? "direction:rtl;text-align:right;" : "")word-wrap:break-word;}
        p,div,span,li,td{color:inherit !important;background:transparent !important;}
        a{color:\(link) !important;} img,svg{max-width:100% !important;height:auto !important;}
        mark.libra-hl{background:#ffd54a66;color:inherit;} mark.libra-find{background:#7fb2ff88;color:inherit;}
        pre{white-space:pre-wrap;}
        """
    }
}

struct FlowReader: View {
    let book: LibraryBook
    let doc: BookDocument
    let dir: URL
    var find: String?
    var startChapter: Int?

    @EnvironmentObject var store: LibraryStore
    @Environment(\.dismiss) var dismiss
    @StateObject private var web = WebController()
    @ObservedObject private var speech = Speech.shared
    @AppStorage("fontSize") private var fontSize = 110
    @AppStorage("readerTheme") private var theme = "dark"
    @AppStorage("readerFont") private var font = "serif"
    @State private var chapter = 0
    @State private var fraction = 0.0
    @State private var pendingFraction: Double?
    @State private var pendingFind: String?
    @State private var chrome = true
    @State private var sheet: Sheet?
    @State private var toast: String?

    enum Sheet: String, Identifiable { case toc, marks, style, search, mine; var id: String { rawValue } }

    var current: URL { dir.appendingPathComponent(doc.chapters[min(chapter, doc.chapters.count - 1)].path) }
    var bg: Color { theme == "sepia" ? Color(red: 0.96, green: 0.93, blue: 0.85) : theme == "light" ? .white : Color(red: 0.063, green: 0.063, blue: 0.07) }
    var rtl: Bool { doc.rtl || book.isRTL }

    var body: some View {
        ZStack(alignment: .top) {
            bg.ignoresSafeArea()
            FlowWebView(url: current, root: dir, controller: web, onLoad: loaded, onScroll: scrolled)
                .ignoresSafeArea(edges: .bottom)
                .padding(.top, chrome ? 50 : 0)
            if chrome { topBar }
            VStack { Spacer(); if chrome { bottomBar } }
            if let toast { Text(toast).padding(10).background(.ultraThinMaterial).cornerRadius(10).padding(.top, 60).transition(.opacity) }
        }
        .onAppear {
            chapter = min(max(0, startChapter ?? book.chapter), doc.chapters.count - 1)
            pendingFraction = startChapter == nil ? book.fraction : nil
            pendingFind = find
        }
        .onChange(of: fontSize) { _ in restyle() }
        .onChange(of: theme) { _ in restyle() }
        .onChange(of: font) { _ in restyle() }
        .sheet(item: $sheet) { s in sheetView(s).preferredColorScheme(.dark) }
    }

    var topBar: some View {
        HStack(spacing: 18) {
            Button { save(); dismiss() } label: { Image(systemName: "xmark") }
            Text(doc.chapters[min(chapter, doc.chapters.count - 1)].title).lineLimit(1).font(.subheadline).frame(maxWidth: .infinity)
            Button { sheet = .search } label: { Image(systemName: "magnifyingglass") }
            Button { sheet = .toc } label: { Image(systemName: "list.bullet") }
            Button { sheet = .style } label: { Image(systemName: "textformat.size") }
            Menu {
                Button { addBookmark() } label: { Label("Add bookmark", systemImage: "bookmark") }
                Button { highlight() } label: { Label("Highlight selection", systemImage: "highlighter") }
                Button { sheet = .marks } label: { Label("Bookmarks & highlights", systemImage: "bookmark.fill") }
                Button { readAloud() } label: { Label(speech.speaking ? "Stop reading aloud" : "Read aloud", systemImage: speech.speaking ? "stop.fill" : "speaker.wave.2") }
                Button { sheet = .mine } label: { Label("Summarize / ask this book", systemImage: "sparkles") }
            } label: { Image(systemName: "ellipsis.circle") }
        }
        .padding(.horizontal).frame(height: 50).background(Theme.bg.opacity(0.96)).foregroundColor(.white)
    }

    var bottomBar: some View {
        HStack {
            Button { go(chapter + (rtl ? 1 : -1)) } label: { Image(systemName: "chevron.left").padding(10) }
                .disabled(rtl ? chapter >= doc.chapters.count - 1 : chapter == 0)
            Spacer()
            Text("\(chapter + 1) / \(doc.chapters.count) · \(Int(progress * 100))%").font(.caption).foregroundColor(Theme.dim)
            Spacer()
            Button { go(chapter + (rtl ? -1 : 1)) } label: { Image(systemName: "chevron.right").padding(10) }
                .disabled(rtl ? chapter == 0 : chapter >= doc.chapters.count - 1)
        }
        .padding(.horizontal).padding(.bottom, 6).background(Theme.bg.opacity(0.96)).foregroundColor(.white)
    }

    var progress: Double { (Double(chapter) + fraction) / Double(max(doc.chapters.count, 1)) }

    func go(_ c: Int) {
        guard c >= 0, c < doc.chapters.count, c != chapter else { return }
        Speech.shared.stop()
        chapter = c; fraction = 0; pendingFraction = 0
        save()
    }

    func loaded() {
        restyle()
        for h in book.highlights where h.chapter == chapter { web.js("libra.mark(\(WebController.q(h.text)), 'libra-hl', false)") }
        if let f = pendingFind { pendingFind = nil; DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { web.js("libra.mark(\(WebController.q(f)), 'libra-find', true)") } }
        else if let f = pendingFraction { pendingFraction = nil; DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { web.js("libra.go(\(f))") } }
    }

    func restyle() { web.js("libra.style(\(WebController.q(ReaderPrefs.css(size: fontSize, theme: theme, font: font, rtl: rtl))))") }

    func scrolled(_ f: Double) {
        fraction = min(1, max(0, f))
        save()
    }

    func save() {
        let c = chapter, f = fraction, p = progress
        store.update(book.id) { $0.chapter = c; $0.fraction = f; $0.progress = p; $0.lastOpened = Date() }
    }

    func flash(_ s: String) {
        withAnimation { toast = s }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) { withAnimation { toast = nil } }
    }

    func addBookmark() {
        let c = chapter, f = fraction
        store.update(book.id) { $0.bookmarks.append(Bookmark(chapter: c, fraction: f, label: "\(doc.chapters[c].title) · \(Int(f * 100))%")) }
        flash("Bookmarked")
    }

    func highlight() {
        web.js("libra.selection()") { r in
            guard let t = (r as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty else { flash("Select some text first"); return }
            let c = chapter
            store.update(book.id) { $0.highlights.append(Highlight(chapter: c, text: String(t.prefix(1000)))) }
            web.js("libra.mark(\(WebController.q(t)), 'libra-hl', false)")
            flash("Highlighted")
        }
    }

    func readAloud() {
        if speech.speaking { speech.stop(); return }
        web.js("libra.text()") { r in
            guard let t = r as? String, !t.isEmpty else { return }
            let start = t.index(t.startIndex, offsetBy: Int(Double(t.count) * fraction * 0.98))
            speech.speak(String(t[start...]))
        }
    }

    @ViewBuilder func sheetView(_ s: Sheet) -> some View {
        switch s {
        case .toc:
            NavigationView {
                List(Array(doc.toc.enumerated()), id: \.offset) { _, t in
                    Button { go(t.chapter); sheet = nil } label: {
                        HStack { Text(t.title.isEmpty ? "Section \(t.chapter + 1)" : t.title).foregroundColor(t.chapter == chapter ? .white : Theme.dim); Spacer() }
                    }
                }.navigationTitle("Contents").navigationBarTitleDisplayMode(.inline)
            }
        case .marks:
            MarksView(bookID: book.id, chapterTitles: doc.chapters.map(\.title)) { c, f, text in
                sheet = nil
                if let text { pendingFind = text } else { pendingFraction = f }
                if c == chapter { loaded() } else { chapter = c }
            }
        case .style:
            StyleSheet(fontSize: $fontSize, theme: $theme, font: $font).presentationDetents([.height(260)])
        case .search:
            BookSearchView(book: book) { hit, term in
                sheet = nil
                pendingFind = term
                if hit.chapter == chapter { loaded() } else { chapter = hit.chapter }
            }
        case .mine:
            BookMineView(book: book)
        }
    }
}

struct StyleSheet: View {
    @Binding var fontSize: Int
    @Binding var theme: String
    @Binding var font: String
    var body: some View {
        VStack(spacing: 18) {
            HStack {
                Button { fontSize = max(70, fontSize - 10) } label: { Image(systemName: "textformat.size.smaller").frame(maxWidth: .infinity) }
                Text("\(fontSize)%").frame(width: 70)
                Button { fontSize = min(240, fontSize + 10) } label: { Image(systemName: "textformat.size.larger").frame(maxWidth: .infinity) }
            }.font(.title3)
            Picker("Theme", selection: $theme) { Text("Dark").tag("dark"); Text("Sepia").tag("sepia"); Text("Light").tag("light") }.pickerStyle(.segmented)
            Picker("Font", selection: $font) { Text("Serif").tag("serif"); Text("Sans").tag("sans") }.pickerStyle(.segmented)
        }.padding(24).foregroundColor(.white)
    }
}

struct MarksView: View {
    let bookID: String
    let chapterTitles: [String]
    let jump: (Int, Double, String?) -> Void
    @EnvironmentObject var store: LibraryStore
    var body: some View {
        NavigationView {
            List {
                if let b = store.book(bookID) {
                    Section("Bookmarks") {
                        if b.bookmarks.isEmpty { Text("No bookmarks yet").foregroundColor(Theme.dim) }
                        ForEach(b.bookmarks) { m in Button(m.label) { jump(m.chapter, m.fraction, nil) } }
                            .onDelete { idx in store.update(bookID) { $0.bookmarks.remove(atOffsets: idx) } }
                    }
                    Section("Highlights") {
                        if b.highlights.isEmpty { Text("Select text, then ⋯ › Highlight selection").foregroundColor(Theme.dim) }
                        ForEach(b.highlights) { h in
                            Button { jump(h.chapter, 0, h.text) } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(h.text).lineLimit(4)
                                    Text(h.chapter < chapterTitles.count ? chapterTitles[h.chapter] : "Page \(h.chapter + 1)").font(.caption).foregroundColor(Theme.dim)
                                }
                            }
                        }.onDelete { idx in store.update(bookID) { $0.highlights.remove(atOffsets: idx) } }
                    }
                }
            }.navigationTitle("Marks").navigationBarTitleDisplayMode(.inline)
        }
    }
}

/// Search inside one book (deep-mine index), with snippets and jump-to.
struct BookSearchView: View {
    let book: LibraryBook
    let jump: (DeepMine.Hit, String) -> Void
    @EnvironmentObject var store: LibraryStore
    @State private var q = ""
    @State private var hits: [DeepMine.Hit] = []
    var body: some View {
        NavigationView {
            List(hits) { h in
                Button { jump(h, q) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(h.chapterTitle).font(.caption).foregroundColor(Theme.dim)
                        Text(h.snippet).font(.callout).lineLimit(4)
                    }
                }
            }
            .searchable(text: $q, prompt: "Search in this book")
            .onSubmit(of: .search) { run() }
            .navigationTitle("Search in book").navigationBarTitleDisplayMode(.inline)
            .overlay { if hits.isEmpty && !q.isEmpty { Text("Press Search to look through the whole book").foregroundColor(Theme.dim) } }
        }
    }
    func run() {
        let root = store.indexRoot, b = book, query = q
        Task.detached {
            let r = DeepMine.search(query, books: [b], indexRoot: root)
            await MainActor.run { hits = r }
        }
    }
}

// MARK: - PDF

struct PDFKitView: UIViewRepresentable {
    let view: PDFView
    func makeUIView(context: Context) -> PDFView { view }
    func updateUIView(_ v: PDFView, context: Context) {}
}

struct PDFReader: View {
    let book: LibraryBook
    let url: URL
    var find: String?
    var startPage: Int?
    @EnvironmentObject var store: LibraryStore
    @Environment(\.dismiss) var dismiss
    @State private var pdfView = PDFView()
    @State private var page = 0
    @State private var count = 1
    @State private var sheet: FlowReader.Sheet?
    @ObservedObject private var speech = Speech.shared

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 18) {
                Button { dismiss() } label: { Image(systemName: "xmark") }
                Text(book.title).lineLimit(1).font(.subheadline).frame(maxWidth: .infinity)
                Button { sheet = .search } label: { Image(systemName: "magnifyingglass") }
                Menu {
                    Button { addBookmark() } label: { Label("Bookmark this page", systemImage: "bookmark") }
                    Button { highlight() } label: { Label("Highlight selection", systemImage: "highlighter") }
                    Button { sheet = .marks } label: { Label("Bookmarks & highlights", systemImage: "bookmark.fill") }
                    Button { readAloud() } label: { Label(speech.speaking ? "Stop reading aloud" : "Read this page aloud", systemImage: "speaker.wave.2") }
                    Button { sheet = .mine } label: { Label("Summarize / ask this book", systemImage: "sparkles") }
                } label: { Image(systemName: "ellipsis.circle") }
            }.padding(.horizontal).frame(height: 50).foregroundColor(.white)
            PDFKitView(view: pdfView)
            Text("Page \(page + 1) of \(count) · \(Int(Double(page + 1) / Double(max(count, 1)) * 100))%").font(.caption).foregroundColor(Theme.dim).padding(6)
        }
        .background(Theme.bg)
        .onAppear(perform: setup)
        .onReceive(NotificationCenter.default.publisher(for: .PDFViewPageChanged, object: pdfView)) { _ in pageChanged() }
        .sheet(item: $sheet) { s in
            Group {
                switch s {
                case .search: BookSearchView(book: book) { hit, term in sheet = nil; goTo(hit.chapter, find: term) }
                case .marks: MarksView(bookID: book.id, chapterTitles: []) { c, _, text in sheet = nil; goTo(c, find: text) }
                default: BookMineView(book: book)
                }
            }.preferredColorScheme(.dark)
        }
    }

    func setup() {
        guard pdfView.document == nil, let d = PDFDocument(url: url) else { return }
        if d.isLocked { return }
        pdfView.document = d
        pdfView.autoScales = true
        pdfView.displayMode = .singlePageContinuous
        pdfView.backgroundColor = UIColor(Theme.bg)
        if book.isRTL { pdfView.displaysRTL = true }
        count = d.pageCount
        for h in book.highlights { mark(h.text, page: h.chapter) }
        goTo(startPage ?? book.page, find: find)
    }

    func goTo(_ p: Int, find: String?) {
        guard let d = pdfView.document, let pg = d.page(at: min(max(0, p), d.pageCount - 1)) else { return }
        pdfView.go(to: pg)
        if let find, !find.isEmpty, let sel = d.findString(find, withOptions: [.caseInsensitive]).first(where: { $0.pages.contains(pg) }) {
            pdfView.setCurrentSelection(sel, animate: true)
            pdfView.go(to: sel)
        }
    }

    func pageChanged() {
        guard let d = pdfView.document, let p = pdfView.currentPage else { return }
        page = d.index(for: p)
        let pg = page, prog = Double(page + 1) / Double(max(count, 1))
        store.update(book.id) { $0.page = pg; $0.chapter = pg; $0.progress = prog; $0.lastOpened = Date() }
    }

    func addBookmark() {
        let pg = page
        store.update(book.id) { $0.bookmarks.append(Bookmark(chapter: pg, fraction: 0, label: "Page \(pg + 1)")) }
    }

    func mark(_ text: String, page p: Int) {
        guard let d = pdfView.document, let pg = d.page(at: p) else { return }
        for sel in d.findString(text, withOptions: []) where sel.pages.contains(pg) {
            for line in sel.selectionsByLine() {
                let a = PDFAnnotation(bounds: line.bounds(for: pg), forType: .highlight, withProperties: nil)
                a.color = UIColor.systemYellow.withAlphaComponent(0.45)
                pg.addAnnotation(a)
            }
            break
        }
    }

    func highlight() {
        guard let sel = pdfView.currentSelection, let t = sel.string, !t.isEmpty, let pg = sel.pages.first, let d = pdfView.document else { return }
        let idx = d.index(for: pg)
        for line in sel.selectionsByLine() {
            let a = PDFAnnotation(bounds: line.bounds(for: pg), forType: .highlight, withProperties: nil)
            a.color = UIColor.systemYellow.withAlphaComponent(0.45)
            pg.addAnnotation(a)
        }
        store.update(book.id) { $0.highlights.append(Highlight(chapter: idx, text: String(t.prefix(1000)))) }
    }

    func readAloud() {
        if speech.speaking { speech.stop(); return }
        if let t = pdfView.currentPage?.string, !t.isEmpty { speech.speak(t) }
    }
}

// MARK: - Comics (CBZ)

struct ComicReader: View {
    let book: LibraryBook
    let doc: BookDocument
    let dir: URL
    @EnvironmentObject var store: LibraryStore
    @Environment(\.dismiss) var dismiss
    @State private var page = 0

    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.black.ignoresSafeArea()
            TabView(selection: $page) {
                ForEach(Array(doc.images.enumerated()), id: \.offset) { i, p in
                    Group {
                        if let img = UIImage(contentsOfFile: dir.appendingPathComponent(p).path) { Image(uiImage: img).resizable().scaledToFit() }
                        else { Color.black }
                    }.tag(i)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .environment(\.layoutDirection, book.isRTL ? .rightToLeft : .leftToRight)
            HStack {
                Button { dismiss() } label: { Image(systemName: "xmark").padding(12).background(.ultraThinMaterial).clipShape(Circle()) }
                Spacer()
                Text("\(page + 1) / \(doc.images.count)").font(.caption).padding(8).background(.ultraThinMaterial).cornerRadius(8)
            }.padding().foregroundColor(.white)
        }
        .onAppear { page = min(book.page, max(0, doc.images.count - 1)) }
        .onChange(of: page) { p in
            let prog = Double(p + 1) / Double(max(doc.images.count, 1))
            store.update(book.id) { $0.page = p; $0.progress = prog; $0.lastOpened = Date() }
        }
    }
}
