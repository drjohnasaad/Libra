import UIKit
import AVFoundation

// MARK: - 1.3 Paper feel: a subtle paper grain per theme, a gutter shadow on the spine side, and an optional soft page-turn sound.

enum Paper {
    /// Fine grain + a few fibres, drawn once and tiled (no image assets).
    static let texture: UIImage = {
        let size = CGSize(width: 192, height: 192)
        let r = UIGraphicsImageRenderer(size: size)
        return r.image { ctx in
            var g = SystemRandomNumberGenerator()
            let c = ctx.cgContext
            for _ in 0..<5200 {
                let x = CGFloat.random(in: 0..<size.width, using: &g), y = CGFloat.random(in: 0..<size.height, using: &g)
                let dark = Bool.random(using: &g)
                c.setFillColor(UIColor(white: dark ? 0 : 1, alpha: CGFloat.random(in: 0.25...0.9, using: &g)).cgColor)
                let s = CGFloat.random(in: 0.5...1.4, using: &g)
                c.fill(CGRect(x: x, y: y, width: s, height: s))
            }
            c.setLineWidth(0.5)
            for _ in 0..<26 {
                let x = CGFloat.random(in: 0..<size.width, using: &g), y = CGFloat.random(in: 0..<size.height, using: &g)
                c.setStrokeColor(UIColor(white: 0, alpha: CGFloat.random(in: 0.15...0.35, using: &g)).cgColor)
                c.move(to: CGPoint(x: x, y: y))
                c.addQuadCurve(to: CGPoint(x: x + .random(in: -14...14, using: &g), y: y + .random(in: -14...14, using: &g)),
                               control: CGPoint(x: x + .random(in: -8...8, using: &g), y: y + .random(in: -8...8, using: &g)))
                c.strokePath()
            }
        }
    }()

    static func isDark(_ c: UIColor) -> Bool {
        var w: CGFloat = 0, a: CGFloat = 0
        c.getWhite(&w, alpha: &a)
        return w < 0.45
    }

    /// How visible the grain is: strongest on the warm "paper" themes, faint on pure white / black.
    static func textureAlpha(themeKey: String, bg: UIColor) -> CGFloat {
        switch themeKey {
        case "paper", "calm", "focus": return isDark(bg) ? 0.05 : 0.09
        case "quiet": return 0.05
        default: return isDark(bg) ? 0.035 : 0.045
        }
    }

    static func gutterLayer() -> CAGradientLayer {
        let g = CAGradientLayer()
        g.startPoint = CGPoint(x: 0, y: 0.5); g.endPoint = CGPoint(x: 1, y: 0.5)
        return g
    }
    /// Shadow along the spine: dark at the binding, fading into the page.
    static func layoutGutter(_ g: CAGradientLayer, in bounds: CGRect, onLeft: Bool, dark: Bool) {
        let w: CGFloat = min(26, bounds.width * 0.06)
        let a: CGFloat = dark ? 0.35 : 0.13
        let colors = [UIColor(white: 0, alpha: a).cgColor, UIColor(white: 0, alpha: a * 0.35).cgColor, UIColor(white: 0, alpha: 0).cgColor]
        g.colors = onLeft ? colors : colors.reversed()
        g.locations = onLeft ? [0, 0.3, 1] : [0, 0.7, 1]
        CATransaction.begin(); CATransaction.setDisableActions(true)
        g.frame = CGRect(x: onLeft ? 0 : bounds.width - w, y: 0, width: w, height: bounds.height)
        CATransaction.commit()
    }
}

/// Soft paper rustle synthesised at launch (filtered noise with a quick swell and decay), played quietly; mixes with other audio.
final class PageSound {
    static let shared = PageSound()
    private var player: AVAudioPlayer?

    private init() {
        let rate = 22050, n = Int(Double(rate) * 0.26)
        var samples = [Int16](repeating: 0, count: n)
        var lp: Double = 0, hp: Double = 0, prev: Double = 0
        for i in 0..<n {
            let t = Double(i) / Double(rate)
            let white = Double.random(in: -1...1)
            lp += 0.32 * (white - lp)                 // soften
            hp = 0.94 * (hp + lp - prev); prev = lp   // remove rumble
            let env = min(1, t / 0.035) * exp(-t * 13) * (0.75 + 0.25 * sin(t * 90))
            samples[i] = Int16(max(-1, min(1, hp * env * 0.9)) * 32767 * 0.5)
        }
        var d = Data()
        func u32(_ v: UInt32) { var x = v.littleEndian; d.append(Data(bytes: &x, count: 4)) }
        func u16(_ v: UInt16) { var x = v.littleEndian; d.append(Data(bytes: &x, count: 2)) }
        d.append("RIFF".data(using: .ascii)!); u32(UInt32(36 + n * 2)); d.append("WAVE".data(using: .ascii)!)
        d.append("fmt ".data(using: .ascii)!); u32(16); u16(1); u16(1); u32(UInt32(rate)); u32(UInt32(rate * 2)); u16(2); u16(16)
        d.append("data".data(using: .ascii)!); u32(UInt32(n * 2))
        samples.withUnsafeBufferPointer { d.append(Data(buffer: $0)) }
        player = try? AVAudioPlayer(data: d)
        player?.volume = 0.35
        player?.prepareToPlay()
    }

    func play() {
        let s = AVAudioSession.sharedInstance()
        if s.category != .playback { try? s.setCategory(.ambient, options: [.mixWithOthers]) }
        player?.currentTime = 0
        player?.play()
    }
}
