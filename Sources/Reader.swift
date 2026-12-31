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
    @StateObject private var readerExit = ReaderExit()

    var body: some View {
        Group {
            if let book = store.book(request.bookID) {
                if let doc {
                    Group { switch doc.kind {
                    case "flow": FlowReader(book: book, doc: doc, dir: store.preparedDir(book), find: request.find, startChapter: request.chapter)
                    case "pdf": PDFReader(book: book, url: store.fileURL(book), find: request.find, startPage: request.chapter)
                    case "comic": ComicReader(book: book, doc: doc, dir: store.preparedDir(book))
                    default: unsupported(doc.message)
                    } }.transition(.opacity.combined(with: .scale(scale: 1.04)))
                } else {
                    CoverOpening(title: book.title, author: book.author, url: store.coverURL(book))
                        .frame(maxWidth: .infinity, maxHeight: .infinity).background(Theme.bg)
                        .task {
                            let file = store.fileURL(book), dir = store.preparedDir(book), fmt = book.format, origin = URL(string: book.origin)
                            let d = await Task.detached { Formats.prepare(file: file, format: fmt, into: dir, origin: origin) }.value
                            try? await Task.sleep(nanoseconds: UIAccessibility.isReduceMotionEnabled ? 0 : 450_000_000)
                            withAnimation(.easeOut(duration: 0.35)) { doc = d }
                            store.update(book.id) { $0.lastOpened = Date(); if d.rtl && $0.language.isEmpty { $0.language = "ar" } }
                        }
                }
            } else { unsupported("This book was removed.") }
        }
        .environmentObject(readerExit)
        .offset(y: readerExit.offset)
        .scaleEffect(1 - min(readerExit.offset, 300) / 3000)
        .background(Color.black.opacity(0.0001))
        .preferredColorScheme(.dark)
        .onAppear { readerExit.dismiss = { dismiss() } }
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
    var onSelection: ((FlowPageVC.SelAction, String) -> Void)? = nil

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
        let w = LibraWebView(frame: .zero, configuration: cfg)
        if let sel = onSelection {
            func run(_ a: FlowPageVC.SelAction) { w.evaluateJavaScript("window.getSelection().toString()") { r, _ in if let t = r as? String, !t.isEmpty { sel(a, t) } } }
            w.onHighlight = { run(.highlight) }; w.onNote = { run(.note) }; w.onTranslate = { run(.translate) }; w.onShareQuote = { run(.share) }
            w.onDefine = { run(.define) }
        }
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
