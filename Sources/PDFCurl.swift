import SwiftUI
import UIKit
import PDFKit

/// One PDF page for the curl pager: a single-page PDFView on the shared document, so selection, highlights and notes still work.
final class PDFPageVC: UIViewController {
    let index: Int
    let isBlank: Bool
    weak var controller: PDFController?
    let pdfView = LibraPDFView()
    private var scaleObserver: NSObjectProtocol?

    init(index: Int, controller: PDFController, blank: Bool = false) {
        self.index = index; self.controller = controller; self.isBlank = blank
        super.init(nibName: nil, bundle: nil)
    }
    required init?(coder: NSCoder) { fatalError() }
    deinit { if let o = scaleObserver { NotificationCenter.default.removeObserver(o) } }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = controller?.pageBackground ?? UIColor(white: 0.07, alpha: 1)
        guard !isBlank, let c = controller, let d = c.document else { return }
        pdfView.frame = view.bounds
        pdfView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        pdfView.displayMode = .singlePage
        pdfView.displayDirection = .horizontal
        pdfView.displaysPageBreaks = false
        pdfView.pageShadowsEnabled = false
        pdfView.backgroundColor = .clear
        pdfView.document = d
        pdfView.autoScales = true
        pdfView.minScaleFactor = pdfView.scaleFactorForSizeToFit
        pdfView.maxScaleFactor = 5
        if let pg = d.page(at: index) { pdfView.go(to: pg) }
        pdfView.onTap = { [weak self] pt in self?.tapped(pt) }
        pdfView.onDoubleTap = { [weak self] pt in self?.zoomToggle(pt) }
        pdfView.highlightedSelections = c.hits.filter { $0.page == index }.map(\.selection)
        view.addSubview(pdfView)
        scaleObserver = NotificationCenter.default.addObserver(forName: .PDFViewScaleChanged, object: pdfView, queue: .main) { [weak self] _ in self?.updateScroll() }
        updateScroll()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        guard !isBlank else { return }
        let fit = pdfView.scaleFactorForSizeToFit
        pdfView.minScaleFactor = fit
        if !zoomed { pdfView.scaleFactor = fit }
        if let d = pdfView.document, let pg = d.page(at: index), pdfView.currentPage !== pg { pdfView.go(to: pg) }
    }

    var zoomed: Bool { pdfView.scaleFactor > pdfView.scaleFactorForSizeToFit * 1.05 }

    /// At fit size the page view does not scroll, so the curl's drag reaches the pager; zoomed in, the page pans and turning pauses.
    func updateScroll() {
        let z = zoomed
        for v in pdfView.subviews { if let s = v as? UIScrollView { s.isScrollEnabled = z } }
        controller?.zoomedInCurl = z
    }

    private func tapped(_ pt: CGPoint) {
        guard let c = controller else { return }
        if !c.selectionText.isEmpty { pdfView.clearSelection(); c.selectionText = ""; return }
        // Edge taps and the centre tap are handled by the pager.
    }

    private func zoomToggle(_ pt: CGPoint) {
        let fit = pdfView.scaleFactorForSizeToFit
        if zoomed { UIView.animate(withDuration: 0.25) { self.pdfView.scaleFactor = fit } }
        else if let pg = pdfView.page(for: pt, nearest: true) {
            let p = pdfView.convert(pt, to: pg)
            UIView.animate(withDuration: 0.25) { self.pdfView.scaleFactor = fit * 2.2 }
            pdfView.go(to: CGRect(x: p.x - 60, y: p.y - 60, width: 120, height: 120), on: pg)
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
        guard let first = (c.view.displaysRTL ? pages.last : pages.first) else { return }
        c.activeView = first.pdfView
        if c.page != first.index { c.page = first.index }
    }
}
