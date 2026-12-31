import SwiftUI
import UIKit
import PDFKit

/// One PDF page for the curl pager: a single-page PDFView on the shared document, so selection, highlights and notes still work.
///
/// 1.3 clipped-page fix. Three things cut pages off during and after a curl:
///  1. PDFKit's inner scroll view added the safe-area insets as content insets on its own, and those insets changed while
///     UIPageViewController moved the page between its curl views, so the page was pushed down and its bottom cut off;
///  2. the "fit" scale was only re-applied when the page was not zoomed, but zoomed was judged against the *new* fit, so a
///     page that had been fitted to a taller frame looked "zoomed" and was never shrunk back;
///  3. the SwiftUI colour filters for Sepia/Gray/Night were applied over the whole UIKit curl, which renders the curl
///     through an offscreen layer and could clip it.
/// Now the page view sits inside fixed insets, the inner scroll view never adjusts insets, the fit is re-applied after
/// every layout and every finished turn unless the reader zoomed in, and themes are a blend layer inside each page.
final class PDFPageVC: UIViewController {
    let index: Int
    let isBlank: Bool
    weak var controller: PDFController?
    let pdfView = LibraPDFView()
    private var scaleObserver: NSObjectProtocol?
    private let tint = UIView()
    private let gutter = Paper.gutterLayer()
    var gutterOnLeft: Bool? { didSet { view.setNeedsLayout() } }
    private var userZoomed = false
    private var settingScale = false

    init(index: Int, controller: PDFController, blank: Bool = false) {
        self.index = index; self.controller = controller; self.isBlank = blank
        super.init(nibName: nil, bundle: nil)
    }
    required init?(coder: NSCoder) { fatalError() }
    deinit { if let o = scaleObserver { NotificationCenter.default.removeObserver(o) } }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = controller?.pageBackground ?? UIColor(white: 0.07, alpha: 1)
        view.clipsToBounds = true
        guard !isBlank, let c = controller, let d = c.document else { return }
        pdfView.frame = pageFrame
        pdfView.displayMode = .singlePage
        pdfView.displayDirection = .horizontal
        pdfView.displaysPageBreaks = false
        pdfView.pageShadowsEnabled = false
        pdfView.backgroundColor = .clear
        pdfView.document = d
        pdfView.autoScales = false
        if let pg = d.page(at: index) { pdfView.go(to: pg) }
        pdfView.onTap = { [weak self] pt in self?.tapped(pt) }
        pdfView.onDoubleTap = { [weak self] pt in self?.zoomToggle(pt) }
        pdfView.highlightedSelections = c.hits.filter { $0.page == index }.map(\.selection)
        view.addSubview(pdfView)
        Self.noInsetAdjustment(pdfView)
        tint.isUserInteractionEnabled = false
        view.addSubview(tint)
        view.layer.addSublayer(gutter)
        applyTheme()
        scaleObserver = NotificationCenter.default.addObserver(forName: .PDFViewScaleChanged, object: pdfView, queue: .main) { [weak self] _ in
            guard let self, !self.settingScale else { return }
            self.userZoomed = self.pdfView.scaleFactor > self.pdfView.scaleFactorForSizeToFit * 1.05
            self.updateScroll()
        }
        refit()
    }

    static func noInsetAdjustment(_ v: UIView) {
        if let s = v as? UIScrollView { s.contentInsetAdjustmentBehavior = .never; s.contentInset = .zero }
        v.subviews.forEach { noInsetAdjustment($0) }
    }

    /// The page area: below the status bar / notch and above the home indicator, using insets that stay put during a turn.
    var pageFrame: CGRect {
        let ins = controller?.curl?.stableInsets ?? .zero
        let top = max(ins.top, 12) + 4, bottom = max(ins.bottom, 10) + 4
        return CGRect(x: ins.left + 4, y: top, width: max(50, view.bounds.width - ins.left - ins.right - 8), height: max(50, view.bounds.height - top - bottom))
    }

    func applyTheme() {
        let theme = controller?.theme ?? "original"
        tint.layer.compositingFilter = nil
        switch theme {
        case "sepia": tint.backgroundColor = UIColor(red: 1.0, green: 0.93, blue: 0.80, alpha: 1); tint.layer.compositingFilter = "multiplyBlendMode"; tint.isHidden = false
        case "gray": tint.backgroundColor = UIColor(white: 0.74, alpha: 1); tint.layer.compositingFilter = "multiplyBlendMode"; tint.isHidden = false
        case "night": tint.backgroundColor = UIColor(white: 0.9, alpha: 1); tint.layer.compositingFilter = "differenceBlendMode"; tint.isHidden = false
        default: tint.isHidden = true
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        guard !isBlank else { return }
        let f = pageFrame
        if pdfView.frame != f { pdfView.frame = f }
        tint.frame = view.bounds
        Paper.layoutGutter(gutter, in: view.bounds, onLeft: gutterOnLeft ?? !(controller?.view.displaysRTL ?? false), dark: controller?.theme == "night")
        Self.noInsetAdjustment(pdfView)
        refit()
    }

    var zoomed: Bool { userZoomed }

    /// Whole page visible and centred: re-applied after every layout and finished turn unless the reader zoomed in.
    func refit() {
        guard !isBlank, !userZoomed, pdfView.bounds.width > 1 else { return }
        pdfView.layoutDocumentView()
        let fit = pdfView.scaleFactorForSizeToFit
        guard fit > 0 else { return }
        settingScale = true
        pdfView.minScaleFactor = fit
        pdfView.maxScaleFactor = max(fit * 5, fit)
        if abs(pdfView.scaleFactor - fit) > 0.0001 { pdfView.scaleFactor = fit }
        if let d = pdfView.document, let pg = d.page(at: index) {
            if pdfView.currentPage !== pg { pdfView.go(to: pg) }
            pdfView.go(to: pg.bounds(for: pdfView.displayBox), on: pg)
        }
        settingScale = false
        updateScroll()
    }

    /// At fit size the page view does not scroll, so the curl's drag reaches the pager; zoomed in, the page pans and turning pauses.
    func updateScroll() {
        let z = zoomed
        func walk(_ v: UIView) { if let s = v as? UIScrollView { s.isScrollEnabled = z }; v.subviews.forEach(walk) }
        walk(pdfView)
        controller?.zoomedInCurl = z
    }

    private func tapped(_ pt: CGPoint) {
        guard let c = controller else { return }
        if !c.selectionText.isEmpty { pdfView.clearSelection(); c.selectionText = ""; return }
        // Edge taps and the centre tap are handled by the pager.
    }

    private func zoomToggle(_ pt: CGPoint) {
        let fit = pdfView.scaleFactorForSizeToFit
        if userZoomed {
            userZoomed = false
            UIView.animate(withDuration: 0.25) { self.refit() }
        } else if let pg = pdfView.page(for: pt, nearest: true) {
            let p = pdfView.convert(pt, to: pg)
            userZoomed = true
            settingScale = true
            UIView.animate(withDuration: 0.25) { self.pdfView.scaleFactor = fit * 2.2 }
            pdfView.go(to: CGRect(x: p.x - 60, y: p.y - 60, width: 120, height: 120), on: pg)
            settingScale = false
        }
        updateScroll()
    }
}

/// Page source for PDFs in curl / fast-fade mode.
final class PDFCurlSource: NSObject, CurlSource {
    weak var controller: PDFController?
    var onChrome: (() -> Void)?
    init(_ c: PDFController) { controller = c }

    func make(_ i: Int) -> PDFPageVC? {
        guard let c = controller, i >= 0, i < c.count else { return nil }
        return PDFPageVC(index: i, controller: c)
    }
    func page(after vc: UIViewController) -> UIViewController? { (vc as? PDFPageVC).flatMap { $0.isBlank ? nil : make($0.index + 1) } }
    func page(before vc: UIViewController) -> UIViewController? { (vc as? PDFPageVC).flatMap { $0.isBlank ? nil : make($0.index - 1) } }
    func blankPage() -> UIViewController { PDFPageVC(index: -1, controller: controller!, blank: true) }
    var turningBlocked: Bool { (controller?.zoomedInCurl ?? false) || !(controller?.selectionText.isEmpty ?? true) }
    func toggleChrome() { onChrome?() }
    func willTurn(_ vcs: [UIViewController]) {}
    func didSettle(on vcs: [UIViewController]) {
        guard let c = controller else { return }
        let pages = vcs.compactMap { $0 as? PDFPageVC }.filter { !$0.isBlank }
        if pages.count == 2 { pages[0].gutterOnLeft = false; pages[1].gutterOnLeft = true }
        pages.forEach { $0.view.setNeedsLayout(); $0.refit() }
        guard let first = (c.view.displaysRTL ? pages.last : pages.first) else { return }
        c.activeView = first.pdfView
        if c.page != first.index { c.page = first.index }
    }
}
