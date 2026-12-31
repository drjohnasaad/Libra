import SwiftUI
import UIKit

// MARK: - Page turning like Apple Books: UIPageViewController page curl (or slide / fast fade), interactive drag, tap edges.

protocol CurlSource: AnyObject {
    /// Next page in reading order (nil at the end).
    func page(after vc: UIViewController) -> UIViewController?
    /// Previous page in reading order (nil at the start).
    func page(before vc: UIViewController) -> UIViewController?
    /// Called when a turn finishes (visible pages, left to right on screen).
    func didSettle(on vcs: [UIViewController])
    /// A tap in the middle of the page: show or hide the reader chrome.
    func toggleChrome()
    /// A blank back page (two-page spread at the end of a book).
    func blankPage() -> UIViewController
    /// True while text is selected or the page is zoomed: no turning then.
    var turningBlocked: Bool { get }
    /// Pages are about to move: freeze live content into snapshots.
    func willTurn(_ vcs: [UIViewController])
}

final class CurlPagerController: UIViewController, UIPageViewControllerDataSource, UIPageViewControllerDelegate, UIGestureRecognizerDelegate {
    weak var source: CurlSource?
    private(set) var pvc: UIPageViewController!
    private(set) var turnStyle = "curl"
    private(set) var twoUp = false
    private(set) var rtl = false
    var pageColor: UIColor = .white { didSet { view.backgroundColor = backgroundForPages } }
    private var backgroundForPages: UIColor { turnStyle == "curl" ? UIColor(white: 0.05, alpha: 1) : pageColor }
    private var turning = false
    private let haptics = UIImpactFeedbackGenerator(style: .soft)
    /// 1.3: soft page-turn sound (off by default, Themes & Settings).
    var playSound = false
    /// 1.3: swipe down on the page to close the book (offset while dragging, ended).
    var onPull: ((CGFloat, Bool) -> Void)?
    private var pull: UIPanGestureRecognizer?

    /// 1.3 clipped-page fix: page layout uses the largest safe-area insets seen for the current size, never the transient
    /// zero insets a page gets while UIPageViewController is curling it (which re-laid the page out mid-turn and cut it off).
    private(set) var stableInsets: UIEdgeInsets = .zero
    private var insetsSize: CGSize = .zero
    private func refreshInsets() {
        let s = view.window?.safeAreaInsets ?? view.safeAreaInsets
        var n = stableInsets
        if view.bounds.size != insetsSize { insetsSize = view.bounds.size; n = s }
        else { n = UIEdgeInsets(top: max(n.top, s.top), left: max(n.left, s.left), bottom: max(n.bottom, s.bottom), right: max(n.right, s.right)) }
        if n != stableInsets {
            stableInsets = n
            visible.forEach { $0.view.setNeedsLayout() }
        }
    }
    override func viewSafeAreaInsetsDidChange() { super.viewSafeAreaInsetsDidChange(); refreshInsets() }
    override func viewDidLayoutSubviews() { super.viewDidLayoutSubviews(); refreshInsets() }

    /// Swap "after/before" when the visual direction is reversed (right-to-left slide / two-page curl).
    private var swapped: Bool { rtl && (turnStyle != "curl" || twoUp) }

    func configure(style: String, twoUp: Bool, rtl: Bool, initial: UIViewController) {
        turnStyle = style; self.twoUp = twoUp && style == "curl"; self.rtl = rtl
        if let old = pvc { old.willMove(toParent: nil); old.view.removeFromSuperview(); old.removeFromParent() }
        var opts: [UIPageViewController.OptionsKey: Any] = [:]
        let transition: UIPageViewController.TransitionStyle = style == "curl" ? .pageCurl : .scroll
        if style == "curl" {
            let spine: UIPageViewController.SpineLocation = self.twoUp ? .mid : (rtl ? .max : .min)
            opts[.spineLocation] = NSNumber(value: spine.rawValue)
        } else {
            opts[.interPageSpacing] = NSNumber(value: style == "slide" ? 12 : 0)
        }
        let p = UIPageViewController(transitionStyle: transition, navigationOrientation: .horizontal, options: opts)
        p.isDoubleSided = self.twoUp
        p.delegate = self
        p.dataSource = style == "fade" ? nil : self
        addChild(p)
        p.view.frame = view.bounds
        p.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.insertSubview(p.view, at: 0)
        p.didMove(toParent: self)
        pvc = p
        view.backgroundColor = backgroundForPages
        // Our own taps (edges turn, centre shows chrome); the curl's own edge taps are switched off so a tap never turns twice.
        for g in p.gestureRecognizers where g is UITapGestureRecognizer { g.isEnabled = false }
        for g in p.gestureRecognizers { g.delegate = self }
        if let pull { for g in p.gestureRecognizers where g is UIPanGestureRecognizer { g.require(toFail: pull) } }
        if style == "fade" {
            for d in [UISwipeGestureRecognizer.Direction.left, .right] {
                let s = UISwipeGestureRecognizer(target: self, action: #selector(swiped(_:)))
                s.direction = d; s.delegate = self
                p.view.addGestureRecognizer(s)
            }
        }
        show(initial, animated: false)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped(_:)))
        tap.delegate = self
        tap.cancelsTouchesInView = false
        view.addGestureRecognizer(tap)
        let pan = UIPanGestureRecognizer(target: self, action: #selector(pulled(_:)))
        pan.delegate = self
        view.addGestureRecognizer(pan)
        pull = pan
    }

    @objc private func pulled(_ g: UIPanGestureRecognizer) {
        let y = max(0, g.translation(in: view).y)
        switch g.state {
        case .changed: onPull?(y, false)
        case .ended: onPull?(g.velocity(in: view).y > 900 ? max(y, 200) : y, true)
        case .cancelled, .failed: onPull?(0, true)
        default: break
        }
    }

    // Show a page (and its facing page in a spread).
    func show(_ vc: UIViewController, animated: Bool, forward: Bool = true) {
        guard let pvc else { return }
        var vcs = [vc]
        if twoUp { vcs = rtl ? [source?.page(after: vc) ?? source?.blankPage() ?? vc, vc] : [vc, source?.page(after: vc) ?? source?.blankPage() ?? vc] }
        let dir: UIPageViewController.NavigationDirection = (forward != swapped) ? .forward : .reverse
        if animated && turnStyle == "fade" {
            UIView.transition(with: pvc.view, duration: UIAccessibility.isReduceMotionEnabled ? 0 : 0.18, options: .transitionCrossDissolve) {
                pvc.setViewControllers(vcs, direction: dir, animated: false)
            }
            settle()
        } else {
            if animated { source?.willTurn((pvc.viewControllers ?? []) + vcs) }
            pvc.setViewControllers(vcs, direction: dir, animated: animated && !UIAccessibility.isReduceMotionEnabled) { [weak self] _ in self?.settle() }
            if !animated { settle() }
        }
    }

    var visible: [UIViewController] { pvc?.viewControllers ?? [] }

    /// Programmatic turn (tap on an edge, arrow key, button). forward = reading order.
    func turn(forward: Bool) {
        guard !turning, let src = source, !src.turningBlocked, let cur = visible.first else { return }
        let lastInOrder = twoUp ? (rtl ? visible.first! : visible.last!) : cur
        let firstInOrder = twoUp ? (rtl ? visible.last! : visible.first!) : cur
        let target = forward ? src.page(after: lastInOrder) : src.page(before: firstInOrder)
        guard var t = target else { return }
        if twoUp && !forward { t = src.page(before: t) ?? t }
        haptics.impactOccurred(intensity: 0.5)
        if playSound && turnStyle != "fade" { PageSound.shared.play() }
        show(t, animated: true, forward: forward)
    }

    private func settle() {
        turning = false
        source?.didSettle(on: visible)
    }

    // MARK: Data source (reading order, mirrored when the visual direction is reversed)

    func pageViewController(_ p: UIPageViewController, viewControllerAfter vc: UIViewController) -> UIViewController? {
        guard let s = source, !s.turningBlocked else { return nil }
        return swapped ? s.page(before: vc) : s.page(after: vc)
    }
    func pageViewController(_ p: UIPageViewController, viewControllerBefore vc: UIViewController) -> UIViewController? {
        guard let s = source, !s.turningBlocked else { return nil }
        return swapped ? s.page(after: vc) : s.page(before: vc)
    }
    func pageViewController(_ p: UIPageViewController, willTransitionTo pending: [UIViewController]) {
        turning = true
        source?.willTurn(visible + pending)
    }
    func pageViewController(_ p: UIPageViewController, didFinishAnimating finished: Bool, previousViewControllers: [UIViewController], transitionCompleted completed: Bool) {
        if completed { haptics.impactOccurred(intensity: 0.45); if playSound && turnStyle == "curl" { PageSound.shared.play() } }
        settle()
    }

    // MARK: Gestures

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { g is UITapGestureRecognizer || other is UITapGestureRecognizer }
    func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
        if g is UITapGestureRecognizer { return true }
        if g === pull {
            // Only a clearly downward drag closes the book; sideways drags turn pages.
            guard onPull != nil, !(source?.turningBlocked ?? false), let p = g as? UIPanGestureRecognizer else { return false }
            let v = p.velocity(in: view)
            return v.y > 0 && v.y > abs(v.x) * 1.8
        }
        return !(source?.turningBlocked ?? false)
    }

    @objc private func tapped(_ g: UITapGestureRecognizer) {
        guard let src = source else { return }
        let x = g.location(in: view).x, w = view.bounds.width
        if src.turningBlocked { return }
        if x < w * 0.22 { turn(forward: rtl) }
        else if x > w * 0.78 { turn(forward: !rtl) }
        else { src.toggleChrome() }
    }
    @objc private func swiped(_ g: UISwipeGestureRecognizer) {
        let leftSwipe = g.direction == .left
        turn(forward: rtl ? !leftSwipe : leftSwipe)
    }

    override var keyCommands: [UIKeyCommand]? {
        [UIKeyCommand(input: UIKeyCommand.inputRightArrow, modifierFlags: [], action: #selector(keyRight)),
         UIKeyCommand(input: UIKeyCommand.inputLeftArrow, modifierFlags: [], action: #selector(keyLeft)),
         UIKeyCommand(input: " ", modifierFlags: [], action: #selector(keyRight))]
    }
    @objc private func keyRight() { turn(forward: !rtl) }
    @objc private func keyLeft() { turn(forward: rtl) }
    override var canBecomeFirstResponder: Bool { true }
}

/// SwiftUI wrapper. `make` builds the controller once; `config` changes rebuild the page view controller.
struct CurlPagerView: UIViewControllerRepresentable {
    struct Config: Equatable { var style: String; var twoUp: Bool; var rtl: Bool; var pageColor: UIColor }
    let config: Config
    let source: CurlSource
    let initial: () -> UIViewController
    let onMake: (CurlPagerController) -> Void
    var sound = false
    var onPull: ((CGFloat, Bool) -> Void)? = nil

    func makeUIViewController(context: Context) -> CurlPagerController {
        let c = CurlPagerController()
        c.source = source
        c.playSound = sound
        c.onPull = onPull
        _ = c.view
        c.pageColor = config.pageColor
        c.configure(style: config.style, twoUp: config.twoUp, rtl: config.rtl, initial: initial())
        context.coordinator.last = config
        onMake(c)
        return c
    }
    func updateUIViewController(_ c: CurlPagerController, context: Context) {
        c.source = source
        c.playSound = sound
        c.onPull = onPull
        guard context.coordinator.last != config else { return }
        context.coordinator.last = config
        c.pageColor = config.pageColor
        c.configure(style: config.style, twoUp: config.twoUp, rtl: config.rtl, initial: initial())
    }
    func makeCoordinator() -> Coordinator { Coordinator() }
    final class Coordinator { var last: Config? }
}
