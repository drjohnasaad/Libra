import SwiftUI
import WebKit

/// Built-in browser for web libraries. Libra never scrapes, mirrors or bulk-downloads these sites: it only shows the
/// pages the user opens. When the user taps a file the site itself offers (PDF / EPUB / DOCX / MOBI / FB2…), Libra's
/// download manager saves it, adds it to My Shelf and the deep-mine index, and opens it in the reader.
final class BrowserModel: NSObject, ObservableObject, WKNavigationDelegate, WKUIDelegate {
    @Published var canBack = false
    @Published var canForward = false
    @Published var title = ""
    @Published var url: URL?
    @Published var loading = false
    @Published var lastFile: URL?
    let web: WKWebView

    static let fileExts = ["pdf", "epub", "doc", "docx", "mobi", "azw3", "fb2", "txt", "cbz", "djvu"]

    override init() {
        let cfg = WKWebViewConfiguration()
        cfg.websiteDataStore = .default()
        web = WKWebView(frame: .zero, configuration: cfg)
        super.init()
        web.navigationDelegate = self
        web.uiDelegate = self
        web.allowsBackForwardNavigationGestures = true
    }

    func load(_ u: URL) { web.load(URLRequest(url: u)) }

    private func refresh() {
        canBack = web.canGoBack; canForward = web.canGoForward
        title = web.title ?? ""; url = web.url; loading = web.isLoading
    }

    func webView(_ w: WKWebView, didStartProvisionalNavigation n: WKNavigation!) { refresh() }
    func webView(_ w: WKWebView, didFinish n: WKNavigation!) { refresh() }
    func webView(_ w: WKWebView, didFail n: WKNavigation!, withError e: Error) { refresh() }

    // target=_blank links open in the same view
    func webView(_ w: WKWebView, createWebViewWith c: WKWebViewConfiguration, for a: WKNavigationAction, windowFeatures f: WKWindowFeatures) -> WKWebView? {
        if a.targetFrame == nil { w.load(a.request) }
        return nil
    }

    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if let u = a.request.url, a.navigationType == .linkActivated, Self.fileExts.contains(u.pathExtension.lowercased()), WebSearch.allowed(u) {
            decisionHandler(.cancel); take(u); return
        }
        decisionHandler(.allow)
    }

    func webView(_ w: WKWebView, decidePolicyFor r: WKNavigationResponse, decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        let mime = (r.response.mimeType ?? "").lowercased()
        let http = r.response as? HTTPURLResponse
        let disp = (http?.value(forHTTPHeaderField: "Content-Disposition") ?? "").lowercased()
        let isFile = Formats.format(forMime: mime).map { $0 != "html" && $0 != "txt" } ?? false
            || mime.contains("msword") || (disp.contains("attachment") && !mime.contains("html"))
        if r.isForMainFrame, isFile, let u = r.response.url, WebSearch.allowed(u) {
            decisionHandler(.cancel); take(u); return
        }
        decisionHandler(.allow)
    }

    private func take(_ u: URL) {
        lastFile = u
        web.configuration.websiteDataStore.httpCookieStore.getAllCookies { all in
            let cookies = all.filter { c in u.host.map { $0.hasSuffix(c.domain.trimmingCharacters(in: CharacterSet(charactersIn: "."))) } ?? false }
            Task { @MainActor in await LibraryStore.shared.addByLink(u, cookies: cookies) }
        }
    }
}

struct BrowserWebView: UIViewRepresentable {
    let model: BrowserModel
    func makeUIView(context: Context) -> WKWebView { model.web }
    func updateUIView(_ v: WKWebView, context: Context) {}
}

struct BrowserView: View {
    let start: URL
    var siteName: String = ""
    @StateObject private var model = BrowserModel()
    @EnvironmentObject var store: LibraryStore
    @Environment(\.dismiss) var dismiss
    @State private var saved = false

    var body: some View {
        NavigationView {
            VStack(spacing: 0) {
                if model.loading { ProgressView().progressViewStyle(.linear).tint(.white) }
                BrowserWebView(model: model)
                if let f = model.lastFile, let p = store.downloads[f.absoluteString] {
                    HStack { Text("Saving to Libra…"); ProgressView(value: p).tint(.white) }.padding(10).background(Theme.card)
                }
                HStack(spacing: 28) {
                    Button { model.web.goBack() } label: { Image(systemName: "chevron.backward") }.disabled(!model.canBack)
                    Button { model.web.goForward() } label: { Image(systemName: "chevron.forward") }.disabled(!model.canForward)
                    Button { model.web.reload() } label: { Image(systemName: "arrow.clockwise") }
                    if let u = model.url { ShareLink(item: u) { Image(systemName: "square.and.arrow.up") } }
                    Button { if let u = model.url { UIApplication.shared.open(u) } } label: { Image(systemName: "safari") }
                    Button {
                        if let u = model.url {
                            store.addSite(WebLibrary(name: model.title.isEmpty ? (u.host ?? "Site") : model.title, arabicName: "", url: u, userAdded: true))
                            saved = true
                        }
                    } label: { Image(systemName: saved ? "bookmark.fill" : "bookmark") }
                }
                .font(.title3).padding(.vertical, 10).frame(maxWidth: .infinity).background(Theme.bg).foregroundColor(.white)
            }
            .navigationTitle(model.title.isEmpty ? siteName : model.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .navigationBarLeading) { Button("Done") { dismiss() } } }
        }
        .preferredColorScheme(.dark)
        .onAppear { if model.url == nil { model.load(start) } }
    }
}
