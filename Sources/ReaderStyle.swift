import SwiftUI
import UIKit

// MARK: - Apple Books–style reading settings (global, like Books)

struct ReaderStyle: Codable, Equatable {
    var sizeIndex = 4                 // index into ReaderStyle.sizes
    var theme = "original"            // original · quiet · paper · bold · calm · focus
    var matchSurroundings = true      // "Night auto": themes go dark when the system is dark
    var font = "original"             // original (publisher) or a font key
    var bold = false
    var lineSpacing = 1.0             // multiplier on 1.5
    var charSpacing = 0.0             // em
    var wordSpacing = 0.0             // em
    var margins = 1.0                 // 0.5 … 2
    var justify = true
    var multipleColumns = true        // two columns in landscape on iPad
    var turn = "curl"                 // curl · slide · fade · scroll
    var brightness: Double?
    // 1.3 (optional so saved settings from 1.2 still load)
    var lockBrightness: Bool?          // keep the screen awake and the chosen brightness fixed while reading
    var pageSound: Bool?               // soft page-turn sound, off by default
    var paperTexture: Bool?            // subtle paper grain, on by default

    static let sizes = [75, 85, 92, 100, 108, 116, 125, 135, 148, 162, 180, 200]   // 12 steps (percent)
    var sizePercent: Int { Self.sizes[min(max(0, sizeIndex), Self.sizes.count - 1)] }

    static func load() -> ReaderStyle {
        if let d = UserDefaults.standard.data(forKey: "readerStyle.v12"), let s = try? JSONDecoder().decode(ReaderStyle.self, from: d) { return s }
        return ReaderStyle()
    }
    func save() { if let d = try? JSONEncoder().encode(self) { UserDefaults.standard.set(d, forKey: "readerStyle.v12") } }

    // Fonts installed on iOS (Apple Books' set) plus Arabic faces.
    static let fonts: [(key: String, name: String, css: String)] = [
        ("original", "Original", ""),
        ("athelas", "Athelas", "Athelas"),
        ("charter", "Charter", "Charter"),
        ("georgia", "Georgia", "Georgia"),
        ("iowan", "Iowan", "'Iowan Old Style'"),
        ("palatino", "Palatino", "Palatino"),
        ("sf", "San Francisco", "-apple-system, 'SF Pro Text'"),
        ("seravek", "Seravek", "Seravek"),
        ("times", "Times New Roman", "'Times New Roman'"),
        ("newyork", "New York", "ui-serif, 'New York'"),
        ("karla", "Karla", "'Karla', -apple-system"),
    ]
    static let arabicFonts: [(key: String, name: String, css: String)] = [
        ("original", "Original", ""),
        ("geeza", "Geeza Pro", "'Geeza Pro'"),
        ("damascus", "Damascus", "Damascus"),
        ("alnile", "Al Nile", "'Al Nile'"),
        ("baghdad", "Baghdad", "Baghdad"),
        ("sf", "San Francisco", "-apple-system"),
    ]
    static func uiFont(_ key: String, size: CGFloat) -> Font {
        switch key {
        case "athelas": return .custom("Athelas-Regular", size: size)
        case "charter": return .custom("Charter-Roman", size: size)
        case "georgia": return .custom("Georgia", size: size)
        case "iowan": return .custom("IowanOldStyle-Roman", size: size)
        case "palatino": return .custom("Palatino-Roman", size: size)
        case "seravek": return .custom("Seravek", size: size)
        case "times": return .custom("TimesNewRomanPSMT", size: size)
        case "newyork": return .system(size: size, design: .serif)
        case "karla": return Karla.font(size)
        case "geeza": return .custom("GeezaPro", size: size)
        case "damascus": return .custom("Damascus", size: size)
        case "alnile": return .custom("AlNile", size: size)
        case "baghdad": return .custom("Baghdad", size: size)
        default: return .system(size: size)
        }
    }
}

/// Apple Books' six themes, with a dark variant used when "Match Surroundings" is on and the system is dark.
struct ReaderTheme {
    let key: String, name: String
    let bg: UIColor, fg: UIColor, dim: UIColor, link: UIColor
    let bold: Bool, fontCSS: String?

    static func hex(_ v: UInt32) -> UIColor { UIColor(red: CGFloat((v >> 16) & 255) / 255, green: CGFloat((v >> 8) & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: 1) }

    static func make(_ key: String, dark: Bool) -> ReaderTheme {
        switch (key, dark) {
        case ("quiet", _): return ReaderTheme(key: key, name: "Quiet", bg: hex(0x4A4A4D), fg: hex(0xD3D3D6), dim: hex(0xA0A0A4), link: hex(0xE6E6E9), bold: false, fontCSS: nil)
        case ("paper", false): return ReaderTheme(key: key, name: "Paper", bg: hex(0xEFEDE8), fg: hex(0x2B2A28), dim: hex(0x8A8780), link: hex(0x3A3936), bold: false, fontCSS: nil)
        case ("paper", true): return ReaderTheme(key: key, name: "Paper", bg: hex(0x1E1E1D), fg: hex(0xE2E0DB), dim: hex(0x8C8A86), link: hex(0xF0EEE9), bold: false, fontCSS: nil)
        case ("bold", false): return ReaderTheme(key: key, name: "Bold", bg: .white, fg: .black, dim: hex(0x8E8E93), link: .black, bold: true, fontCSS: nil)
        case ("bold", true): return ReaderTheme(key: key, name: "Bold", bg: .black, fg: .white, dim: hex(0x8E8E93), link: .white, bold: true, fontCSS: nil)
        case ("calm", false): return ReaderTheme(key: key, name: "Calm", bg: hex(0xF3E7D1), fg: hex(0x4E3B28), dim: hex(0x9C8667), link: hex(0x6B4F33), bold: false, fontCSS: nil)
        case ("calm", true): return ReaderTheme(key: key, name: "Calm", bg: hex(0x2A241D), fg: hex(0xE6D8C2), dim: hex(0x9B8B74), link: hex(0xF0E3CE), bold: false, fontCSS: nil)
        case ("focus", false): return ReaderTheme(key: key, name: "Focus", bg: hex(0xFBF5E6), fg: hex(0x1F1C16), dim: hex(0x8F8877), link: hex(0x2E2A22), bold: false, fontCSS: "Charter")
        case ("focus", true): return ReaderTheme(key: key, name: "Focus", bg: hex(0x191712), fg: hex(0xEFE6D0), dim: hex(0x8E8676), link: hex(0xF7EEDA), bold: false, fontCSS: "Charter")
        // 1.4: Asabunko's warm theme: paper by day, warm charcoal at night.
        case ("warm", false): return ReaderTheme(key: key, name: "Warm", bg: hex(0xF6F0E4), fg: hex(0x2B231C), dim: hex(0x6A5C4E), link: hex(0xB8303F), bold: false, fontCSS: nil)
        case ("warm", true): return ReaderTheme(key: key, name: "Warm", bg: hex(0x17130F), fg: hex(0xEDE3D6), dim: hex(0xA89B8C), link: hex(0xEE6271), bold: false, fontCSS: nil)
        case (_, true): return ReaderTheme(key: "original", name: "Original", bg: .black, fg: hex(0xE8E8EA), dim: hex(0x8E8E93), link: hex(0xFFFFFF), bold: false, fontCSS: nil)
        default: return ReaderTheme(key: "original", name: "Original", bg: .white, fg: .black, dim: hex(0x8E8E93), link: hex(0x1A1A1A), bold: false, fontCSS: nil)
        }
    }
    static let all = ["original", "quiet", "paper", "bold", "calm", "focus", "warm"]
}

extension UIColor {
    var css: String {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        getRed(&r, green: &g, blue: &b, alpha: &a)
        return String(format: "#%02X%02X%02X", Int(r * 255), Int(g * 255), Int(b * 255))
    }
}

enum ReaderCSS {
    static var systemDark: Bool { UIScreen.main.traitCollection.userInterfaceStyle == .dark }

    static func theme(_ s: ReaderStyle) -> ReaderTheme { ReaderTheme.make(s.theme, dark: s.matchSurroundings && systemDark) }

    /// Karla in base64 for the web view, which runs in another process and does not see the fonts of the app (Asabunko TextStyle).
    static let karlaFace: String = {
        guard let url = Bundle.main.url(forResource: "Karla", withExtension: "ttf"), let data = try? Data(contentsOf: url) else { return "" }
        return "@font-face{font-family:'Karla';src:url(data:font/ttf;base64,\(data.base64EncodedString())) format('truetype');font-weight:200 800;}"
    }()

    /// Styles for one paginated page (CSS columns) or the scroll view.
    static func css(_ s: ReaderStyle, rtl: Bool, paged: Bool, columns: Int = 1) -> String {
        let t = theme(s)
        var family = ""
        let list = rtl ? ReaderStyle.arabicFonts + ReaderStyle.fonts : ReaderStyle.fonts + ReaderStyle.arabicFonts
        if let f = list.first(where: { $0.key == s.font }), !f.css.isEmpty { family = f.css + ", 'Geeza Pro', serif" }
        else if let tf = t.fontCSS, s.font == "original" { family = tf + ", 'Geeza Pro', serif" }
        let fam = family.isEmpty ? "" : "font-family:\(family) !important;"
        let weight = (s.bold || t.bold) ? "font-weight:600 !important;" : ""
        let lh = String(format: "%.2f", 1.45 * s.lineSpacing)
        let ls = String(format: "%.3fem", s.charSpacing)
        let ws = String(format: "%.3fem", s.wordSpacing)
        let align = s.justify ? "text-align:justify;-webkit-hyphens:auto;hyphens:auto;" : ""
        var out = s.font == "karla" ? karlaFace : ""
        out += """
        html{-webkit-text-size-adjust:none;text-size-adjust:none;background:\(paged ? "transparent" : t.bg.css) !important;margin:0 !important;padding:0 !important;border:0 !important;}
        body{max-width:none !important;min-width:0 !important;box-sizing:border-box !important;background:transparent !important;color:\(t.fg.css) !important;font-size:\(s.sizePercent)% !important;line-height:\(lh) !important;letter-spacing:\(ls);word-spacing:\(ws);\(fam)\(weight)\(rtl ? "direction:rtl;" : "")margin:0 !important;word-wrap:break-word;overflow-wrap:break-word;}
        p,li,dd,blockquote{\(align)line-height:\(lh) !important;}
        p,div,span,li,td,h1,h2,h3,h4,h5,h6,blockquote,em,i,b,strong,small,sup,sub,dd,dt{color:inherit !important;background-color:transparent !important;\(fam)\(weight)}
        a{color:\(t.link.css) !important;text-decoration:underline;text-decoration-color:\(t.dim.css);}
        img,svg,video{max-width:100% !important;height:auto !important;}
        pre{white-space:pre-wrap;}
        mark.libra-hl{background:#ffd54a66;color:inherit;border-radius:2px;} mark.libra-find{background:#7fb2ff88;color:inherit;}
        ::selection{background:rgba(120,160,255,0.35);}
        """
        if paged {
            out += """
            html,body{height:100vh !important;overflow:hidden !important;}
            body{padding:0 !important;column-width:\(columns > 1 ? "calc((100vw - 48px) / 2)" : "100vw") !important;column-gap:\(columns > 1 ? "48px" : "0px") !important;column-fill:auto !important;width:100vw !important;}
            img,svg,video{max-height:92vh !important;object-fit:contain;break-inside:avoid;}
            h1,h2,h3{break-after:avoid;}
            """
        } else {
            out += "body{padding:24px 22px 120px 22px !important;}"
        }
        return out
    }
}

// MARK: - Themes & Settings sheet (the Aa button), modelled on Apple Books

struct ThemesSheet: View {
    @Binding var style: ReaderStyle
    var isPDF = false
    var rtl = false
    @State private var brightness = Double(UIScreen.main.brightness)

    var theme: ReaderTheme { ReaderCSS.theme(style) }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    BrightnessControls(style: $style, brightness: $brightness)
                    if !isPDF {
                        HStack(spacing: 0) {
                            Button { if style.sizeIndex > 0 { style.sizeIndex -= 1; haptic() } } label: {
                                Text("A").font(.system(size: 15, weight: .medium)).frame(maxWidth: .infinity, minHeight: 44)
                            }.disabled(style.sizeIndex == 0)
                            Divider().frame(height: 26).background(Color.white.opacity(0.25))
                            Button { if style.sizeIndex < ReaderStyle.sizes.count - 1 { style.sizeIndex += 1; haptic() } } label: {
                                Text("A").font(.system(size: 24, weight: .medium)).frame(maxWidth: .infinity, minHeight: 44)
                            }.disabled(style.sizeIndex == ReaderStyle.sizes.count - 1)
                        }
                        .foregroundColor(.white)
                        .background(RoundedRectangle(cornerRadius: 12).fill(Color.white.opacity(0.1)))
                        HStack(spacing: 4) {
                            ForEach(0..<ReaderStyle.sizes.count, id: \.self) { i in
                                Capsule().fill(i <= style.sizeIndex ? Color.white : Color.white.opacity(0.2)).frame(height: 3)
                            }
                        }.accessibilityLabel("Text size \(style.sizeIndex + 1) of \(ReaderStyle.sizes.count)")
                        preview
                    }
                    Text("Themes").font(.subheadline.weight(.semibold)).foregroundColor(.white.opacity(0.7))
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                        ForEach(ReaderTheme.all, id: \.self) { k in themeTile(k) }
                    }
                    if !isPDF {
                        Text("Font").font(.subheadline.weight(.semibold)).foregroundColor(.white.opacity(0.7))
                        ScrollViewReader { proxy in
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 10) { ForEach(fontList, id: \.key) { f in fontCard(f.key, f.name).id(f.key) } }.padding(.vertical, 2)
                            }
                            .onAppear { proxy.scrollTo(style.font, anchor: .center) }
                        }
                    }
                    Toggle(isOn: $style.matchSurroundings) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Match Surroundings")
                            Text("Themes turn dark at night (follows Dark Mode)").font(.caption).foregroundColor(.white.opacity(0.6))
                        }
                    }.tint(.white)
                    Text("Page turn").font(.subheadline.weight(.semibold)).foregroundColor(.white.opacity(0.7))
                    Picker("Page turn", selection: $style.turn) {
                        Text("Curl").tag("curl"); Text("Slide").tag("slide"); Text("Fast fade").tag("fade"); Text("Scroll").tag("scroll")
                    }.pickerStyle(.segmented)
                    if !isPDF {
                        Toggle(isOn: Binding(get: { style.paperTexture ?? true }, set: { style.paperTexture = $0 })) {
                            VStack(alignment: .leading, spacing: 2) { Text("Paper texture"); Text("A faint paper grain and a shadow at the spine").font(.caption).foregroundColor(.white.opacity(0.6)) }
                        }.tint(.white)
                    }
                    Toggle(isOn: Binding(get: { style.pageSound ?? false }, set: { style.pageSound = $0; if $0 { PageSound.shared.play() } })) {
                        VStack(alignment: .leading, spacing: 2) { Text("Page-turn sound"); Text("A soft paper sound when a page turns").font(.caption).foregroundColor(.white.opacity(0.6)) }
                    }.tint(.white)
                    if !isPDF {
                        NavigationLink(destination: CustomizeView(style: $style, rtl: rtl)) {
                            HStack {
                                Image(systemName: "gearshape")
                                Text("Customize")
                                Spacer()
                                Text("Spacing, margins, bold").foregroundColor(.white.opacity(0.6))
                                Image(systemName: "chevron.right").font(.caption).foregroundColor(.white.opacity(0.5))
                            }
                            .padding(14).background(RoundedRectangle(cornerRadius: 12).fill(Color.white.opacity(0.08)))
                        }.buttonStyle(.plain)
                    }
                }
                .padding(20).foregroundColor(.white)
            }
            .background(Color(white: 0.11).ignoresSafeArea())
            .navigationTitle("Themes & Settings").navigationBarTitleDisplayMode(.inline)
        }
        .navigationViewStyle(.stack)
        .onChange(of: style) { s in s.save() }
    }

    /// The fonts for this book first (Arabic faces for an Arabic book), then the rest.
    var fontList: [(key: String, name: String)] {
        let first = rtl ? ReaderStyle.arabicFonts : ReaderStyle.fonts
        let second = rtl ? ReaderStyle.fonts : ReaderStyle.arabicFonts
        var seen = Set<String>(), out: [(key: String, name: String)] = []
        for f in first + second where seen.insert(f.key).inserted { out.append((f.key, f.name)) }
        return out
    }

    func haptic() { UIImpactFeedbackGenerator(style: .light).impactOccurred() }

    /// Live preview: a small page in the chosen theme, font, size and spacing (the book itself also changes behind the sheet).
    var preview: some View {
        let t = theme
        let size = 15 * CGFloat(style.sizePercent) / 100
        let key = style.font == "original" ? (t.fontCSS == nil ? "original" : "charter") : style.font
        return VStack(alignment: rtl ? .trailing : .leading, spacing: CGFloat(6 * style.lineSpacing)) {
            Text(rtl ? "الفصل الأول" : "Chapter One").font(ReaderStyle.uiFont(key, size: size * 0.8)).foregroundColor(Color(t.dim))
            Text(rtl ? "في البدء كانت الكلمة، وكان الكتاب رفيق الطريق." : "It was the best of times; the book lay open, its pages warm in the lamplight.")
                .font(ReaderStyle.uiFont(key, size: size)).fontWeight((style.bold || t.bold) ? .semibold : .regular)
                .tracking(CGFloat(style.charSpacing) * size)
                .lineSpacing(size * 0.45 * CGFloat(style.lineSpacing - 0.6))
                .multilineTextAlignment(rtl ? .trailing : .leading)
            Text(rtl ? "Libra · ليبرا" : "كتاب · Libra").font(ReaderStyle.uiFont(key, size: size * 0.85)).foregroundColor(Color(t.dim))
        }
        .foregroundColor(Color(t.fg))
        .frame(maxWidth: .infinity, alignment: rtl ? .trailing : .leading)
        .padding(.horizontal, CGFloat(10 + 8 * style.margins)).padding(.vertical, 14)
        .background(
            ZStack {
                Color(t.bg)
                if style.paperTexture ?? true { Image(uiImage: Paper.texture).resizable(resizingMode: .tile).opacity(Double(Paper.textureAlpha(themeKey: t.key, bg: t.bg))) }
            }
        )
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color.white.opacity(0.15), lineWidth: 1))
        .environment(\.layoutDirection, rtl ? .rightToLeft : .leftToRight)
        .animation(.easeInOut(duration: 0.2), value: style)
        .accessibilityLabel("Preview")
    }

    func themeTile(_ k: String) -> some View {
        let t = ReaderTheme.make(k, dark: style.matchSurroundings && ReaderCSS.systemDark)
        let selected = style.theme == k
        return Button { style.theme = k; haptic() } label: {
            VStack(spacing: 4) {
                Text("Aa").font(t.fontCSS == nil ? .system(size: 26, weight: t.bold ? .bold : .regular, design: .serif) : ReaderStyle.uiFont("charter", size: 26))
                Text(t.name).font(.caption2)
            }
            .foregroundColor(Color(t.fg))
            .frame(maxWidth: .infinity, minHeight: 74)
            .background(RoundedRectangle(cornerRadius: 12).fill(Color(t.bg)))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(selected ? Color.white : Color.white.opacity(0.15), lineWidth: selected ? 3 : 1))
        }.buttonStyle(.plain).accessibilityLabel("\(t.name) theme\(selected ? ", selected" : "")")
    }

    /// Each font shown in itself, on the current theme's paper, with a Latin and an Arabic sample.
    func fontCard(_ key: String, _ name: String) -> some View {
        let t = theme
        let selected = style.font == key
        return Button { style.font = key; haptic() } label: {
            VStack(spacing: 3) {
                Text("Aa أب").font(ReaderStyle.uiFont(key, size: 24))
                Text(name).font(ReaderStyle.uiFont(key, size: 12)).lineLimit(1).minimumScaleFactor(0.7)
                Text("Book · كتاب").font(ReaderStyle.uiFont(key, size: 11)).foregroundColor(Color(t.dim))
            }
            .foregroundColor(Color(t.fg))
            .frame(width: 112, height: 88)
            .background(RoundedRectangle(cornerRadius: 12).fill(Color(t.bg)))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(selected ? Color.white : Color.white.opacity(0.15), lineWidth: selected ? 3 : 1))
        }.buttonStyle(.plain).accessibilityLabel("\(name) font\(selected ? ", selected" : "")")
    }
}

/// Brightness slider and "Lock brightness" (keeps the screen awake and holds the chosen brightness while reading).
struct BrightnessControls: View {
    @Binding var style: ReaderStyle
    @Binding var brightness: Double
    var body: some View {
        VStack(spacing: 10) {
            HStack(spacing: 12) {
                Image(systemName: "sun.min").foregroundColor(.white.opacity(0.7))
                Slider(value: $brightness, in: 0.03...1).tint(.white)
                    .onChange(of: brightness) { v in UIScreen.main.brightness = CGFloat(v); style.brightness = v }
                Image(systemName: "sun.max.fill").foregroundColor(.white.opacity(0.9))
            }
            Toggle(isOn: Binding(get: { style.lockBrightness ?? false }, set: { v in
                style.lockBrightness = v
                if v { style.brightness = brightness }
                ReaderScreenLock.apply(style)
            })) {
                HStack(spacing: 8) {
                    Image(systemName: (style.lockBrightness ?? false) ? "lock.fill" : "lock.open")
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Lock brightness")
                        Text("Screen stays on at this brightness while reading").font(.caption).foregroundColor(.white.opacity(0.6))
                    }
                }
            }.tint(.white)
        }
        .foregroundColor(.white)
    }
}

/// Keeps the screen awake and the reader's brightness fixed while a book is open; restores both when it closes.
enum ReaderScreenLock {
    private static var saved: CGFloat?
    private static var observer: NSObjectProtocol?

    static func begin(_ s: ReaderStyle) {
        if saved == nil { saved = UIScreen.main.brightness }
        apply(s)
        if observer == nil {
            // The system can reset brightness when the app comes back; put the locked value back.
            observer = NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
                apply(ReaderStyle.load())
            }
        }
    }
    static func apply(_ s: ReaderStyle) {
        let lock = s.lockBrightness ?? false
        UIApplication.shared.isIdleTimerDisabled = lock
        if let b = s.brightness, lock || saved != nil { UIScreen.main.brightness = CGFloat(b) }
    }
    static func end() {
        UIApplication.shared.isIdleTimerDisabled = false
        if let o = observer { NotificationCenter.default.removeObserver(o); observer = nil }
        if let b = saved { UIScreen.main.brightness = b }
        saved = nil
    }
}

struct CustomizeView: View {
    @Binding var style: ReaderStyle
    var rtl: Bool
    var body: some View {
        Form {
            Section("Font") {
                ForEach(rtl ? ReaderStyle.arabicFonts : ReaderStyle.fonts, id: \.key) { f in
                    Button { style.font = f.key } label: {
                        HStack {
                            Text(f.name).font(ReaderStyle.uiFont(f.key, size: 18)).foregroundColor(.white)
                            Spacer()
                            if style.font == f.key { Image(systemName: "checkmark").foregroundColor(.white) }
                        }
                    }
                }
                if !rtl {
                    DisclosureGroup("Arabic fonts") {
                        ForEach(ReaderStyle.arabicFonts.dropFirst(), id: \.key) { f in
                            Button { style.font = f.key } label: {
                                HStack { Text(f.name + " · نص عربي").font(ReaderStyle.uiFont(f.key, size: 17)).foregroundColor(.white); Spacer()
                                    if style.font == f.key { Image(systemName: "checkmark") } }
                            }
                        }
                    }
                }
            }
            Section {
                Toggle("Bold Text", isOn: $style.bold).tint(.white)
                slider("Line Spacing", $style.lineSpacing, 0.8...1.6)
                slider("Character Spacing", $style.charSpacing, 0...0.12)
                slider("Word Spacing", $style.wordSpacing, 0...0.5)
                slider("Margins", $style.margins, 0.4...2.0)
                Toggle("Justify Text", isOn: $style.justify).tint(.white)
                Toggle("Allow Multiple Columns", isOn: $style.multipleColumns).tint(.white)
            }
            Section {
                Button("Reset to Publisher Defaults") {
                    let keepTheme = style.theme, keepSize = style.sizeIndex, keepTurn = style.turn
                    style = ReaderStyle(); style.theme = keepTheme; style.sizeIndex = keepSize; style.turn = keepTurn
                }.foregroundColor(.white)
            }
        }
        .navigationTitle("Customize").navigationBarTitleDisplayMode(.inline)
    }
    func slider(_ title: String, _ v: Binding<Double>, _ r: ClosedRange<Double>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.subheadline)
            Slider(value: v, in: r).tint(.white)
        }
    }
}
