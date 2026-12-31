// Ported from Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko), App/Sources/Theme and Components/Flair.
// Copyright (C) 2026 Stiven Gjekaj. Modifications for Libra copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import SwiftUI
import UIKit

/// The palette of Libra 1.4, from Asabunko: warm charcoal in the dark form, paper (cream) in the light form.
enum Palette {
    static let background = dynamic(dark: 0x17130F, light: 0xF6F0E4)
    static let surface = dynamic(dark: 0x211C17, light: 0xFBF7EE)
    static let surfaceHigh = dynamic(dark: 0x2C251F, light: 0xEFE6D6)
    static let outline = dynamic(dark: 0x3A3129, light: 0xE2D6C2)
    static let accent = dynamic(dark: 0xEE6271, light: 0xB8303F)
    static let onAccent = dynamic(dark: 0x1E0A0E, light: 0xFFF8EE)
    static let textPrimary = dynamic(dark: 0xF3EADF, light: 0x2B231C)
    static let textSecondary = dynamic(dark: 0xA89B8C, light: 0x6A5C4E)
    static let danger = dynamic(dark: 0xE5746A, light: 0xB23A30)
    /// The space around a page in the comic reader. It is darker than the background, so the page stands out.
    static let readerBackground = dynamic(dark: readerDark, light: readerLight)
    static let readerDark: UInt32 = 0x0F0C0A, readerLight: UInt32 = 0xEDE5D6

    static func uiColor(dark: UInt32, light: UInt32) -> UIColor {
        UIColor { $0.userInterfaceStyle == .dark ? UIColor(asaHex: dark) : UIColor(asaHex: light) }
    }

    static var uiBackground: UIColor { uiColor(dark: 0x17130F, light: 0xF6F0E4) }
    static var uiText: UIColor { uiColor(dark: 0xF3EADF, light: 0x2B231C) }
    static var uiAccent: UIColor { uiColor(dark: 0xEE6271, light: 0xB8303F) }

    private static func dynamic(dark: UInt32, light: UInt32) -> Color {
        Color(uiColor: uiColor(dark: dark, light: light))
    }
}

extension UIColor {
    convenience init(asaHex hex: UInt32) {
        self.init(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
    }
}

/// The corner radius of cards, buttons and covers (softer than 8 points).
let asaCorner: CGFloat = 14
/// The space at the left and the right of the content of a screen.
let asaGutter: CGFloat = 18

/// Karla, under the SIL Open Font License. One variable file gives each weight.
enum Karla {
    private static let weightAxis = 0x7767_6874

    static func font(_ size: CGFloat, _ weight: Font.Weight = .regular, relativeTo style: Font.TextStyle = .body) -> Font {
        Font.custom("Karla-Regular", size: size, relativeTo: style).weight(weight)
    }

    static func uiFont(_ size: CGFloat, _ weight: Font.Weight) -> UIFont {
        let descriptor = UIFontDescriptor(fontAttributes: [
            .name: "Karla-Regular",
            kCTFontVariationAttribute as UIFontDescriptor.AttributeName: [weightAxis: weight.asaAxisValue],
        ])
        return UIFont(descriptor: descriptor, size: size)
    }
}

private extension Font.Weight {
    var asaAxisValue: CGFloat {
        switch self {
        case .ultraLight, .thin: return 200
        case .light: return 300
        case .medium: return 500
        case .semibold: return 600
        case .bold: return 700
        case .heavy, .black: return 800
        default: return 400
        }
    }
}

/// The look that the user chooses in Settings: the device, warm dark, or paper.
enum Appearance: String, CaseIterable, Identifiable {
    case system, dark, paper

    var id: String { rawValue }
    var name: String {
        switch self {
        case .system: return "Same as the device"
        case .dark: return "Warm dark"
        case .paper: return "Paper"
        }
    }
    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .dark: return .dark
        case .paper: return .light
        }
    }
    static let key = "appearance"
    static var current: Appearance { Appearance(rawValue: UserDefaults.standard.string(forKey: key) ?? "") ?? .dark }
}

/// The warm background and the chosen appearance on a screen or a sheet.
private struct AsaScreen: ViewModifier {
    @AppStorage(Appearance.key) private var appearance = Appearance.dark

    func body(content: Content) -> some View {
        content
            .background(Palette.background.ignoresSafeArea())
            .foregroundStyle(Palette.textPrimary)
            .tint(Palette.accent)
            .preferredColorScheme(appearance.colorScheme)
    }
}

/// Only the chosen appearance (for sheets that draw their own background).
private struct AsaScheme: ViewModifier {
    @AppStorage(Appearance.key) private var appearance = Appearance.dark
    func body(content: Content) -> some View { content.tint(Palette.accent).preferredColorScheme(appearance.colorScheme) }
}

extension View {
    func asaScreen() -> some View { modifier(AsaScreen()) }
    func asaScheme() -> some View { modifier(AsaScheme()) }

    /// A card with a soft fill and a thin outline.
    func asaCard() -> some View {
        padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: asaCorner, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: asaCorner, style: .continuous).stroke(Palette.outline, lineWidth: 0.5))
    }

    /// A form with the colours of the app in place of the grey of the system.
    func asaForm() -> some View {
        scrollContentBackground(.hidden)
            .background(Palette.background.ignoresSafeArea())
    }
}

/// The main button: a soft pill in the accent colour.
struct PillButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(Karla.font(16, .bold))
            .padding(.horizontal, 22)
            .padding(.vertical, 12)
            .foregroundStyle(Palette.onAccent)
            .background(Palette.accent, in: Capsule())
            .opacity(configuration.isPressed ? 0.8 : 1)
            .scaleEffect(configuration.isPressed ? 0.98 : 1)
            .animation(.easeOut(duration: 0.15), value: configuration.isPressed)
    }
}

/// A soft glow of the accent colour behind the art of a screen.
struct AccentGlow: View {
    var body: some View {
        RadialGradient(colors: [Palette.accent.opacity(0.28), Palette.accent.opacity(0)], center: .center, startRadius: 4, endRadius: 190)
            .blur(radius: 18)
            .accessibilityHidden(true)
    }
}

/// Three covers in a fan, on a glow. An empty screen shows it, so it does not look bare. With no covers, it shows a book.
struct CoverFan: View {
    let covers: [URL]
    @State private var lifted = false

    var body: some View {
        ZStack {
            AccentGlow().frame(maxWidth: 320).frame(height: 240)
            if covers.count >= 3 {
                ForEach(0..<3, id: \.self) { index in
                    let turn = Double(index - 1)
                    AsyncImage(url: covers[index]) { phase in
                        if let image = phase.image { image.resizable().scaledToFill() } else { Palette.surfaceHigh }
                    }
                    .frame(width: index == 1 ? 104 : 88, height: (index == 1 ? 104 : 88) * 1.5)
                    .clipShape(RoundedRectangle(cornerRadius: asaCorner - 4, style: .continuous))
                    .shadow(color: .black.opacity(0.18), radius: 8, y: 4)
                    .rotationEffect(.degrees(turn * (lifted ? 11 : 8)))
                    .offset(x: turn * (lifted ? 74 : 64), y: index == 1 ? (lifted ? -10 : -4) : 10)
                    .zIndex(index == 1 ? 1 : 0)
                }
            } else {
                Image(systemName: "books.vertical.fill")
                    .font(.system(size: 54, weight: .semibold))
                    .foregroundStyle(Palette.accent)
                    .frame(width: 120, height: 120)
                    .background(Palette.surface, in: RoundedRectangle(cornerRadius: 27, style: .continuous))
                    .shadow(color: Palette.accent.opacity(0.3), radius: 18, y: 6)
            }
        }
        .frame(height: 190)
        .onAppear {
            guard !UIAccessibility.isReduceMotionEnabled else { return }
            withAnimation(.easeInOut(duration: 3.2).repeatForever(autoreverses: true)) { lifted = true }
        }
        .accessibilityHidden(true)
    }
}

/// The art and a message of an empty screen.
struct EmptyArt<Actions: View>: View {
    let covers: [URL]
    let title: String
    let text: String
    @ViewBuilder var actions: () -> Actions

    var body: some View {
        VStack(spacing: 14) {
            CoverFan(covers: covers)
            Text(title).font(Karla.font(22, .bold, relativeTo: .title2)).multilineTextAlignment(.center)
            Text(text).font(Karla.font(15)).foregroundStyle(Palette.textSecondary).multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            actions().padding(.top, 4)
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 20)
        .frame(maxWidth: .infinity)
    }
}

extension EmptyArt where Actions == EmptyView {
    init(covers: [URL], title: String, text: String) {
        self.init(covers: covers, title: title, text: text) { EmptyView() }
    }
}

/// A small fact, such as a genre, in a thin frame.
struct FactChip: View {
    let text: String
    var body: some View {
        Text(text)
            .font(Karla.font(13))
            .foregroundStyle(Palette.textPrimary.opacity(0.9))
            .lineLimit(1)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Palette.background.opacity(0.6), in: RoundedRectangle(cornerRadius: asaCorner, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: asaCorner, style: .continuous).stroke(Palette.outline))
    }
}

/// Puts the views in lines from the left, and starts a new line when a view does not fit.
struct AsaFlowLayout: Layout {
    var spacing: CGFloat = 8
    var maxLines = Int.max

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let frames = place(subviews, width: proposal.width ?? .infinity)
        return CGSize(width: frames.compactMap { $0?.maxX }.max() ?? 0, height: frames.compactMap { $0?.maxY }.max() ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (subview, frame) in zip(subviews, place(subviews, width: bounds.width)) {
            if let frame {
                subview.place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size))
            } else {
                subview.place(at: CGPoint(x: bounds.minX, y: bounds.minY), proposal: .zero)
            }
        }
    }

    private func place(_ subviews: Subviews, width: CGFloat) -> [CGRect?] {
        var frames: [CGRect?] = []
        var x: CGFloat = 0, y: CGFloat = 0, lineHeight: CGFloat = 0, line = 1
        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > width {
                line += 1; x = 0; y += lineHeight + spacing; lineHeight = 0
            }
            if line > maxLines { frames.append(nil); continue }
            frames.append(CGRect(origin: CGPoint(x: x, y: y), size: CGSize(width: min(size.width, width), height: size.height)))
            x += size.width + spacing
            lineHeight = max(lineHeight, size.height)
        }
        return frames
    }
}

/// A cover filled and blurred, as the splash art behind the header of a book.
struct SplashArt: View {
    let url: URL?
    var body: some View {
        ZStack {
            Palette.surface
            if let url {
                AsyncImage(url: url) { phase in
                    if let image = phase.image {
                        image.resizable().scaledToFill().blur(radius: 26).saturation(1.2).opacity(0.75)
                    } else { Color.clear }
                }
            }
            LinearGradient(colors: [Palette.background.opacity(0), Palette.background], startPoint: .center, endPoint: .bottom)
        }
        .clipped()
        .accessibilityHidden(true)
    }
}

/// A thin bar that shows the part of a book that the user read.
struct ProgressLine: View {
    let value: Double
    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(Palette.outline)
                Capsule().fill(Palette.accent).frame(width: proxy.size.width * min(max(value, 0), 1))
            }
        }
        .frame(height: 3)
        .accessibilityElement()
        .accessibilityLabel("Progress")
        .accessibilityValue(Text("\(Int(value * 100)) percent"))
    }
}

/// A section title in Karla.
struct AsaSectionTitle: View {
    let text: String
    var body: some View {
        Text(text).font(Karla.font(19, .bold)).accessibilityAddTraits(.isHeader)
    }
}

/// "Good morning" and the other greetings of the library, as in Asabunko.
enum Greeting {
    static func text(at date: Date = Date()) -> String {
        switch Calendar.current.component(.hour, from: date) {
        case 5..<12: return "Good morning"
        case 12..<18: return "Good afternoon"
        case 18..<23: return "Good evening"
        default: return "A quiet night for reading"
        }
    }
}

extension Sequence {
    /// The elements in groups of one day each, in their order (Asabunko DayGroups).
    func byDay(_ date: (Element) -> Date) -> [(day: Date, items: [Element])] {
        var groups: [(day: Date, items: [Element])] = []
        for element in self {
            let day = Calendar.current.startOfDay(for: date(element))
            if groups.last?.day == day { groups[groups.count - 1].items.append(element) } else { groups.append((day, [element])) }
        }
        return groups
    }
}
