import SwiftUI
import UIKit
import WebKit

// MARK: - Reflowable books as real pages (CSS columns in WKWebView), turned with the Apple Books curl.

/// WKWebView with Libra's items in the text edit menu (Highlight · Note · Translate), next to Copy / Look Up.
final class LibraWebView: WKWebView {
    var onHighlight: (() -> Void)?
    var onNote: (() -> Void)?
    var onTranslate: (() -> Void)?
    var onShareQuote: (() -> Void)?
    var onDefine: (() -> Void)?

    override func buildMenu(with builder: UIMenuBuilder) {
        var items: [UIMenuElement] = []
        if let d = onDefine { items.append(UIAction(title: "Define & Translate", image: UIImage(systemName: "character.book.closed")) { _ in d() }) }
        if let h = onHighlight { items.append(UIAction(title: "Highlight", image: UIImage(systemName: "highlighter")) { _ in h() }) }
        if let n = onNote { items.append(UIAction(title: "Note", image: UIImage(systemName: "note.text")) { _ in n() }) }
        if let t = onTranslate, Translate.available { items.append(UIAction(title: "Translate", image: UIImage(systemName: "character.bubble")) { _ in t() }) }
        if let s = onShareQuote { items.append(UIAction(title: "Share Quote", image: UIImage(systemName: "quote.bubble")) { _ in s() }) }
        if !items.isEmpty {
            let m = UIMenu(title: "", options: .displayInline, children: items)
            if builder.menu(for: .standardEdit) != nil { builder.insertSibling(m, beforeMenu: .standardEdit) }
            else { builder.insertChild(m, atStartOfMenu: .root) }
        }
        super.buildMenu(with: builder)
    }
}

enum PagedJS {
    static func script(rtl: Bool) -> String { """
    (function(){
      // 1.3 clipped-page fix: a book chapter without a viewport tag was laid out 980 px wide and zoomed,
      // so CSS-column pages did not line up with the screen. Force a 1:1 viewport the size of the page view.
      var h=document.head||document.documentElement;
      Array.prototype.slice.call(document.querySelectorAll('meta[name=viewport]')).forEach(function(m){ m.parentNode.removeChild(m); });
      var v=document.createElement('meta'); v.name='viewport'; v.content='width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=1,user-scalable=no'; h.appendChild(v);
      // Selecting text near the edge must never scroll the page sideways (that showed half of the next page).
      window.addEventListener('scroll', function(){ if(window.scrollX||window.scrollY){ window.scrollTo(0,0); } });
    })();
    window.libraRTL = \(rtl ? "true" : "false");
    window.libra = {
      style: function(css){ var s=document.getElementById('libra-style'); if(!s){ s=document.createElement('style'); s.id='libra-style'; (document.head||document.documentElement).appendChild(s);} s.textContent=css; },
      endMarker: function(){ var e=document.getElementById('libra-end'); if(!e){ e=document.createElement('span'); e.id='libra-end'; e.style.display='inline-block'; e.style.width='1px'; e.style.height='1px'; document.body.appendChild(e);} return e; },
      xOf: function(rect){ var w=window.innerWidth; return window.libraRTL ? (w - rect.right) : rect.left; },
      count: function(){ var b=document.body; var t=b.style.transform; b.style.transform='none'; var r=window.libra.endMarker().getBoundingClientRect(); var x=window.libra.xOf(r); b.style.transform=t; return Math.max(1, Math.floor((x + 1) / window.innerWidth) + 1); },
      go: function(p){ var w=window.innerWidth; document.body.style.transform='translate3d(' + (window.libraRTL ? p*w : -p*w) + 'px,0,0)'; },
      pageOfElement: function(el){ var b=document.body; var t=b.style.transform; b.style.transform='none'; var r=el.getBoundingClientRect(); var x=window.libra.xOf(r); b.style.transform=t; return Math.max(0, Math.floor((x + 1) / window.innerWidth)); },
      mark: function(t, cls){
        if(!t) return -1;
        var w=document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null); var n;
        while((n=w.nextNode())){
          var i=n.nodeValue.indexOf(t); if(i<0){ i=n.nodeValue.toLowerCase().indexOf(t.toLowerCase()); }
          if(i>=0){ var r=document.createRange(); r.setStart(n,i); r.setEnd(n,Math.min(n.nodeValue.length,i+t.length)); var m=document.createElement('mark'); m.className=cls; try{ r.surroundContents(m);}catch(e){ return -1; } return window.libra.pageOfElement(m); }
        }
        return -1;
      },
      selection: function(){ return window.getSelection().toString(); },
      clearSelection: function(){ window.getSelection().removeAllRanges(); },
      pageText: function(){
        var w=window.innerWidth, h=window.innerHeight;
        var a=document.caretRangeFromPoint(window.libraRTL ? w-3 : 3, 3), b=document.caretRangeFromPoint(window.libraRTL ? 3 : w-3, h-3);
        if(!a||!b){ return document.body.innerText.slice(0,4000); }
        var r=document.createRange(); try{ r.setStart(a.startContainer,a.startOffset); r.setEnd(b.endContainer,b.endOffset); }catch(e){ return ''; }
        return r.toString();
      },
      text: function(){ return document.body.innerText; }
    };
    document.addEventListener('selectionchange', function(){ var s=window.getSelection(); window.webkit.messageHandlers.libra.postMessage({sel: !!(s && s.toString().length)}); });
    """ }
}

/// One page of a reflowable chapter.
final class FlowPageVC: UIViewController, WKNavigationDelegate, WKScriptMessageHandler, UIScrollViewDelegate {
    let chapter: Int
    var page: Int                 // Int.max = last page of the chapter (resolved after load)
    private(set) var count: Int?
    weak var book: FlowBook?
    let isBlank: Bool
    private var web: LibraWebView?
    private let snapshot = UIImageView()
    private let header = UILabel()
    private let footerCenter = UILabel()
    private let footerSide = UILabel()
    private var loadedKey = ""
    var pendingFind: String?
    var pendingFraction: Double?
    // 1.3 paper feel
    private let grain = UIView()
    private let gutter = Paper.gutterLayer()
    var gutterOnLeft: Bool? { didSet { view.setNeedsLayout() } }

    init(book: FlowBook, chapter: Int, page: Int, blank: Bool = false) {
        self.book = book; self.chapter = chapter; self.page = page; self.isBlank = blank
        super.init(nibName: nil, bundle: nil)
    }
    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        super.viewDidLoad()
        guard let book else { return }
        view.backgroundColor = book.theme.bg
        grain.isUserInteractionEnabled = false
        grain.backgroundColor = UIColor(patternImage: Paper.texture)
        view.addSubview(grain)
        view.layer.addSublayer(gutter)
        applyPaper()
        for l in [header, footerCenter, footerSide] {
            l.font = UIFont(name: "Georgia-Italic", size: 11) ?? .italicSystemFont(ofSize: 11)
            l.textColor = book.theme.dim
            l.adjustsFontForContentSizeCategory = false
            view.addSubview(l)
        }
        header.textAlignment = .center
        footerCenter.textAlignment = .center
        footerSide.textAlignment = book.rtl ? .left : .right
        if isBlank { return }
        let cfg = WKWebViewConfiguration()
        cfg.processPool = FlowBook.pool
        cfg.userContentController.addUserScript(WKUserScript(source: PagedJS.script(rtl: book.rtl), injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        cfg.userContentController.add(WeakHandler(self), name: "libra")
        let w = LibraWebView(frame: .zero, configuration: cfg)
        w.isOpaque = false
        w.backgroundColor = .clear
        w.scrollView.backgroundColor = .clear
        w.scrollView.isScrollEnabled = false
        w.scrollView.bounces = false
        w.scrollView.contentInsetAdjustmentBehavior = .never
        w.scrollView.minimumZoomScale = 1
        w.scrollView.maximumZoomScale = 1
        w.scrollView.pinchGestureRecognizer?.isEnabled = false
        w.scrollView.delegate = self
        w.navigationDelegate = self
        w.alpha = 0
        w.onHighlight = { [weak self] in self?.selectionAction(.highlight) }
        w.onNote = { [weak self] in self?.selectionAction(.note) }
        w.onTranslate = { [weak self] in self?.selectionAction(.translate) }
        w.onShareQuote = { [weak self] in self?.selectionAction(.share) }
        w.onDefine = { [weak self] in self?.selectionAction(.define) }
        view.addSubview(w)
        web = w
        snapshot.contentMode = .scaleToFill
        snapshot.isHidden = true
        view.addSubview(snapshot)
    }

    /// Insets that do not change while the page is curling (see CurlPagerController.stableInsets).
    var insets: UIEdgeInsets {
        guard let p = book?.pager else { return view.safeAreaInsets }
        let s = p.stableInsets
        return s == .zero ? (p.view.window?.safeAreaInsets ?? view.safeAreaInsets) : s
    }

    /// Text block with margins like a printed page: a little more at the foot than at the head.
    var contentRect: CGRect {
        guard let book else { return view.bounds }
        let s = insets
        let h = max(20, 28 * book.style.margins) + (view.bounds.width > 600 ? 18 : 0)
        let top = max(s.top, 20) + 32, bottom = max(s.bottom, 14) + 36
        return CGRect(x: h + s.left, y: top, width: max(80, view.bounds.width - 2 * h - s.left - s.right), height: max(80, view.bounds.height - top - bottom))
    }

    func applyPaper() {
        guard let book else { return }
        grain.alpha = (book.style.paperTexture ?? true) ? Paper.textureAlpha(themeKey: book.theme.key, bg: book.theme.bg) : 0
        view.setNeedsLayout()
    }

    // The page never scrolls or zooms on its own: pages move only by turning.
    func scrollViewDidScroll(_ sv: UIScrollView) { if sv.contentOffset != .zero { sv.contentOffset = .zero } }
    func viewForZooming(in scrollView: UIScrollView) -> UIView? { nil }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let r = contentRect
        let s = insets
        grain.frame = view.bounds
        if let book { Paper.layoutGutter(gutter, in: view.bounds, onLeft: gutterOnLeft ?? !book.rtl, dark: Paper.isDark(book.theme.bg)) }
        header.frame = CGRect(x: r.minX, y: max(s.top, 20) + 4, width: r.width, height: 18)
        footerCenter.frame = CGRect(x: r.minX, y: view.bounds.height - max(s.bottom, 12) - 22, width: r.width, height: 16)
        footerSide.frame = footerCenter.frame
        if let w = web, w.frame != r {
            w.frame = r
            snapshot.frame = r
            snapshot.image = nil          // a picture taken at another size would be stretched / cut
            loadIfNeeded(force: !loadedKey.isEmpty)
        }
        if let w = web, w.scrollView.contentOffset != .zero || w.scrollView.zoomScale != 1 { w.scrollView.zoomScale = 1; w.scrollView.contentOffset = .zero }
        updateLabels()
    }

    func loadIfNeeded(force: Bool = false) {
        guard let book, let w = web, w.frame.width > 10, chapter < book.doc.chapters.count else { return }
        let key = book.layoutKey(w.frame.size)
        if !force && key == loadedKey { return }
        let url = book.dir.appendingPathComponent(book.doc.chapters[chapter].path)
        if w.url == url && !loadedKey.isEmpty { loadedKey = key; paginate(); return }
        loadedKey = key
        w.loadFileURL(url, allowingReadAccessTo: book.dir)
    }

    func webView(_ w: WKWebView, didFinish n: WKNavigation!) { paginate() }

    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if let u = a.request.url, a.navigationType == .linkActivated {
            if u.scheme == "http" || u.scheme == "https" { UIApplication.shared.open(u); decisionHandler(.cancel); return }
            if u.isFileURL, let b = book, let i = b.doc.chapters.firstIndex(where: { u.path.hasSuffix($0.path.components(separatedBy: "#")[0]) }) {
                decisionHandler(.cancel); b.jump(chapter: i, page: 0); return
            }
        }
        decisionHandler(.allow)
    }

    /// Restyle, count pages, place this page and draw highlights.
    func paginate() {
        guard let book, let w = web else { return }
        let css = ReaderCSS.css(book.style, rtl: book.rtl, paged: true)
        w.evaluateJavaScript("libra.style(\(WebController.q(css))); libra.count()") { [weak self] r, _ in
            guard let self else { return }
            let n = (r as? Int) ?? Int((r as? Double) ?? 1)
            self.count = max(1, n)
            book.counted(chapter: self.chapter, count: self.count!, size: w.frame.size)
            for h in book.highlights(chapter: self.chapter) { w.evaluateJavaScript("libra.mark(\(WebController.q(h)), 'libra-hl')") }
            if let f = self.pendingFind {
                self.pendingFind = nil
                w.evaluateJavaScript("libra.mark(\(WebController.q(f)), 'libra-find')") { r, _ in
                    if let p = r as? Int, p >= 0 { self.page = p }
                    self.place()
                }
                return
            }
            if let f = self.pendingFraction { self.pendingFraction = nil; self.page = Int((Double(self.count!) * f).rounded(.down)) }
            self.place()
        }
    }

    private func place() {
        guard let w = web, let count else { return }
        if page >= count { page = count - 1 }
        if page < 0 { page = 0 }
        w.evaluateJavaScript("libra.go(\(page))") { [weak self] _, _ in
            guard let self else { return }
            UIView.animate(withDuration: 0.12) { w.alpha = 1 }
            self.updateLabels()
            self.book?.pagePlaced(self)
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) { self.takeSnapshot() }
        }
    }

    func takeSnapshot() {
        guard let w = web, w.alpha > 0 else { return }
        let c = WKSnapshotConfiguration(); c.afterScreenUpdates = true
        c.rect = w.bounds
        let size = w.bounds.size
        w.takeSnapshot(with: c) { [weak self] img, _ in
            guard let self, let img, let cur = self.web?.bounds.size, abs(cur.width - size.width) < 1, abs(cur.height - size.height) < 1 else { return }
            self.snapshot.image = img
        }
    }

    /// While a turn animates the page is shown as a picture, so the curl always has content to draw.
    /// Only a picture of exactly this page at exactly this size is used; otherwise the live page stays.
    func freeze(_ on: Bool) {
        guard let w = web else { return }
        if on, let img = snapshot.image, abs(img.size.width - w.bounds.width) < 1, abs(img.size.height - w.bounds.height) < 1 {
            snapshot.frame = w.frame; snapshot.isHidden = false; w.isHidden = true
        } else if !on { snapshot.isHidden = true; w.isHidden = false }
    }

    func updateLabels() {
        guard let book else { return }
        header.text = book.doc.chapters.indices.contains(chapter) ? book.chapterTitle(chapter) : ""
        guard let count, !isBlank else { footerCenter.text = ""; footerSide.text = ""; return }
        let p = min(page, count - 1)
        footerCenter.text = book.absolutePage(chapter: chapter, page: p).map { "\($0)" } ?? "\(p + 1)"
        let left = count - p - 1
        footerSide.text = left == 0 ? "" : (left == 1 ? "1 page left" : "\(left) pages left")
    }

    func restyle() {
        guard let book else { return }
        view.backgroundColor = book.theme.bg
        for l in [header, footerCenter, footerSide] { l.textColor = book.theme.dim }
        applyPaper()
        view.setNeedsLayout()
        loadIfNeeded(force: true)
    }

    var fraction: Double { guard let c = count, c > 0 else { return 0 }; return Double(min(page, c - 1)) / Double(c) }

    // JS messages: selection state
    func userContentController(_ u: WKUserContentController, didReceive m: WKScriptMessage) {
        if let d = m.body as? [String: Any], let s = d["sel"] as? Bool { book?.selectionActive = s }
    }

    enum SelAction { case highlight, note, translate, share, define }
    func selectionAction(_ a: SelAction) {
        web?.evaluateJavaScript("libra.selection()") { [weak self] r, _ in
            guard let self, let t = (r as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty else { return }
            switch a {
            case .highlight: self.web?.evaluateJavaScript("libra.mark(\(WebController.q(t)), 'libra-hl'); libra.clearSelection()"); self.book?.onHighlight?(self.chapter, t, nil)
            case .note: self.book?.onNoteRequest?(self.chapter, t)
            case .translate: self.book?.onTranslate?(t)
            case .share: self.book?.onShareQuote?(t)
            case .define: self.book?.onDefine?(t)
            }
            self.book?.selectionActive = false
        }
    }
    func js(_ s: String, _ done: ((Any?) -> Void)? = nil) { web?.evaluateJavaScript(s) { r, _ in done?(r) } }
}

/// Avoids the retain cycle WKUserContentController → handler.
final class WeakHandler: NSObject, WKScriptMessageHandler {
    weak var target: WKScriptMessageHandler?
    init(_ t: WKScriptMessageHandler) { target = t }
    func userContentController(_ u: WKUserContentController, didReceive m: WKScriptMessage) { target?.userContentController(u, didReceive: m) }
}

/// The book being read: page source for the curl pager, page counts, and callbacks to the SwiftUI reader.
final class FlowBook: NSObject, CurlSource, ObservableObject {
    static let pool = WKProcessPool()
    let doc: BookDocument
    let dir: URL
    let rtl: Bool
    var style: ReaderStyle
    var theme: ReaderTheme
    var highlightTexts: [Int: [String]] = [:]
    @Published var current: (chapter: Int, page: Int, count: Int?) = (0, 0, nil)
    @Published var selectionActive = false
    private var counts: [Int: Int] = [:]
    private var countsKey = ""
    weak var pager: CurlPagerController?
    private let paginator = Paginator()
    var onChrome: (() -> Void)?
    var onHighlight: ((Int, String, String?) -> Void)?
    var onNoteRequest: ((Int, String) -> Void)?
    var onTranslate: ((String) -> Void)?
    var onShareQuote: ((String) -> Void)?
    var onDefine: ((String) -> Void)?
    var onMoved: ((Int, Double) -> Void)?

    init(doc: BookDocument, dir: URL, rtl: Bool, style: ReaderStyle) {
        self.doc = doc; self.dir = dir; self.rtl = rtl; self.style = style; self.theme = ReaderCSS.theme(style)
    }

    func chapterTitle(_ c: Int) -> String {
        let t = doc.chapters[c].title
        return t.isEmpty ? (doc.title.isEmpty ? "" : doc.title) : t
    }
    func highlights(chapter: Int) -> [String] { highlightTexts[chapter] ?? [] }

    func layoutKey(_ s: CGSize) -> String {
        "\(Int(s.width))x\(Int(s.height))|\(style.sizeIndex)|\(style.font)|\(style.bold)|\(style.lineSpacing)|\(style.charSpacing)|\(style.wordSpacing)|\(style.margins)|\(style.justify)|\(theme.key)"
    }

    func counted(chapter: Int, count: Int, size: CGSize) {
        let k = layoutKey(size)
        if k != countsKey { countsKey = k; counts = [:]; paginator.start(book: self, size: size) }
        counts[chapter] = count
        objectWillChange.send()
    }
    func paginatorCounted(chapter: Int, count: Int, key: String) {
        guard key == countsKey else { return }
        if counts[chapter] == nil { counts[chapter] = count }
        if counts.count == doc.chapters.count { (pager?.visible ?? []).compactMap { $0 as? FlowPageVC }.forEach { $0.updateLabels() } }
        objectWillChange.send()
    }
    var totalPages: Int? { counts.count == doc.chapters.count ? counts.values.reduce(0, +) : nil }
    var countedChapters: Int { counts.count }
    func absolutePage(chapter: Int, page: Int) -> Int? {
        var n = 0
        for c in 0..<chapter { guard let x = counts[c] else { return nil }; n += x }
        return n + page + 1
    }
    func pagesLeftInChapter() -> Int? { guard let c = current.count else { return nil }; return max(0, c - current.page - 1) }

    func makePage(chapter: Int, page: Int, find: String? = nil, fraction: Double? = nil) -> FlowPageVC {
        let v = FlowPageVC(book: self, chapter: chapter, page: page)
        v.pendingFind = find; v.pendingFraction = fraction
        return v
    }

    // MARK: CurlSource
    func page(after vc: UIViewController) -> UIViewController? {
        guard let p = vc as? FlowPageVC, !p.isBlank else { return nil }
        let count = p.count ?? counts[p.chapter]
        if let count, p.page + 1 < count { return makePage(chapter: p.chapter, page: p.page + 1) }
        if count == nil { return makePage(chapter: p.chapter, page: p.page + 1) }   // resolved on load
        return p.chapter + 1 < doc.chapters.count ? makePage(chapter: p.chapter + 1, page: 0) : nil
    }
    func page(before vc: UIViewController) -> UIViewController? {
        guard let p = vc as? FlowPageVC, !p.isBlank else { return nil }
        if p.page > 0 && p.page != Int.max { return makePage(chapter: p.chapter, page: p.page - 1) }
        return p.chapter > 0 ? makePage(chapter: p.chapter - 1, page: counts[p.chapter - 1].map { $0 - 1 } ?? Int.max) : nil
    }
    func blankPage() -> UIViewController { FlowPageVC(book: self, chapter: doc.chapters.count, page: 0, blank: true) }
    var turningBlocked: Bool { selectionActive }
    func toggleChrome() { onChrome?() }
    func willTurn(_ vcs: [UIViewController]) { vcs.compactMap { $0 as? FlowPageVC }.forEach { $0.freeze(true) } }
    func didSettle(on vcs: [UIViewController]) {
        vcs.compactMap { $0 as? FlowPageVC }.forEach { $0.freeze(false) }
        // Spine side: the binding edge of a single page, or the inner edges of a two-page spread.
        let pages = vcs.compactMap { $0 as? FlowPageVC }
        if pages.count == 2 { pages[0].gutterOnLeft = false; pages[1].gutterOnLeft = true }
        else { pages.forEach { $0.gutterOnLeft = !rtl } }
        guard let first = (rtl ? vcs.last : vcs.first) as? FlowPageVC, !first.isBlank else { return }
        publish(first)
    }
    func pagePlaced(_ vc: FlowPageVC) {
        if let v = pager?.visible, v.contains(where: { $0 === vc }), let first = (rtl ? v.last : v.first) as? FlowPageVC, first === vc { publish(vc) }
    }
    private func publish(_ vc: FlowPageVC) {
        current = (vc.chapter, vc.page == Int.max ? 0 : vc.page, vc.count)
        onMoved?(vc.chapter, vc.fraction)
    }

    func jump(chapter: Int, page: Int = 0, find: String? = nil, fraction: Double? = nil) {
        guard chapter >= 0, chapter < doc.chapters.count else { return }
        let forward = chapter > current.chapter || (chapter == current.chapter && page >= current.page)
        pager?.show(makePage(chapter: chapter, page: page, find: find, fraction: fraction), animated: true, forward: forward)
    }

    func restyle(_ s: ReaderStyle) {
        style = s; theme = ReaderCSS.theme(s)
        pager?.pageColor = theme.bg
        // Keep the reading position: reopen at the same fraction of the chapter.
        if let p = (rtl ? pager?.visible.last : pager?.visible.first) as? FlowPageVC, !p.isBlank {
            pager?.show(makePage(chapter: p.chapter, page: 0, fraction: p.fraction), animated: false)
        }
    }

    var visiblePage: FlowPageVC? { (rtl ? pager?.visible.last : pager?.visible.first) as? FlowPageVC }
}

/// Counts every chapter's pages in the background (hidden web view), for "page N" numbers like Apple Books.
final class Paginator: NSObject, WKNavigationDelegate {
    private var web: WKWebView?
    private weak var book: FlowBook?
    private var queue: [Int] = []
    private var key = ""
    private var size: CGSize = .zero

    func start(book: FlowBook, size: CGSize) {
        self.book = book; self.size = size
        key = book.layoutKey(size)
        queue = Array(0..<book.doc.chapters.count)
        if web == nil {
            let cfg = WKWebViewConfiguration()
            cfg.processPool = FlowBook.pool
            cfg.userContentController.addUserScript(WKUserScript(source: PagedJS.script(rtl: book.rtl).replacingOccurrences(of: "window.webkit.messageHandlers.libra.postMessage", with: "void"), injectionTime: .atDocumentEnd, forMainFrameOnly: true))
            let w = WKWebView(frame: CGRect(origin: CGPoint(x: -5000, y: 0), size: size), configuration: cfg)
            w.isHidden = false
            w.alpha = 0.01
            w.navigationDelegate = self
            book.pager?.view.insertSubview(w, at: 0)
            web = w
        }
        web?.frame = CGRect(origin: CGPoint(x: -5000, y: 0), size: size)
        next()
    }
    private func next() {
        guard let book, let w = web, !queue.isEmpty else { return }
        let c = queue.removeFirst()
        w.loadFileURL(book.dir.appendingPathComponent(book.doc.chapters[c].path), allowingReadAccessTo: book.dir)
        w.accessibilityIdentifier = "\(c)"
    }
    func webView(_ w: WKWebView, didFinish n: WKNavigation!) {
        guard let book, let c = Int(w.accessibilityIdentifier ?? "") else { return }
        let k = key
        let css = ReaderCSS.css(book.style, rtl: book.rtl, paged: true)
        w.evaluateJavaScript("libra.style(\(WebController.q(css))); libra.count()") { [weak self] r, _ in
            let n = (r as? Int) ?? Int((r as? Double) ?? 1)
            book.paginatorCounted(chapter: c, count: max(1, n), key: k)
            self?.next()
        }
    }
}
