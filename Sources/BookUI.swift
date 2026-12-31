import SwiftUI
#if canImport(VisionKit)
import VisionKit
#endif

// MARK: - File-type badge

enum FormatStyle {
    static func color(_ f: String) -> Color {
        switch f.lowercased() {
        case "pdf": return Color(red: 0.62, green: 0.24, blue: 0.22)
        case "epub": return Color(red: 0.24, green: 0.38, blue: 0.62)
        case "txt": return Color(red: 0.38, green: 0.38, blue: 0.42)
        case "html", "htm", "wikisource": return Color(red: 0.64, green: 0.42, blue: 0.18)
        case "fb2": return Color(red: 0.45, green: 0.30, blue: 0.62)
        case "mobi", "azw3", "azw", "prc": return Color(red: 0.52, green: 0.36, blue: 0.22)
        case "cbz", "cbr": return Color(red: 0.62, green: 0.26, blue: 0.47)
        case "docx", "doc": return Color(red: 0.29, green: 0.31, blue: 0.62)
        case "djvu": return Color(red: 0.30, green: 0.36, blue: 0.44)
        default: return Color(red: 0.32, green: 0.32, blue: 0.36)
        }
    }
    static func icon(_ f: String) -> String {
        switch f.lowercased() {
        case "pdf": return "doc.richtext"
        case "epub": return "book.closed"
        case "txt": return "doc.plaintext"
        case "html", "htm": return "chevron.left.forwardslash.chevron.right"
        case "wikisource": return "globe"
        case "fb2": return "text.book.closed"
        case "mobi", "azw3", "azw", "prc": return "book"
        case "cbz", "cbr": return "photo.on.rectangle"
        case "docx", "doc": return "doc.text"
        case "djvu": return "doc.viewfinder"
        default: return "doc"
        }
    }
    static func label(_ f: String) -> String { f.lowercased() == "wikisource" ? "WIKI" : f.uppercased() }
}

/// Small rounded chip: icon + format (+N when a remote book has several formats).
struct FormatBadge: View {
    let format: String
    var extra = 0
    var body: some View {
        HStack(spacing: 3) {
            Image(systemName: FormatStyle.icon(format)).font(.system(size: 8, weight: .bold))
            Text(FormatStyle.label(format) + (extra > 0 ? " +\(extra)" : "")).font(.system(size: 9, weight: .heavy, design: .rounded))
        }
        .foregroundColor(.white)
        .padding(.horizontal, 5).padding(.vertical, 2.5)
        .background(RoundedRectangle(cornerRadius: 5).fill(FormatStyle.color(format).opacity(0.92)))
        .overlay(RoundedRectangle(cornerRadius: 5).stroke(Color.black.opacity(0.35), lineWidth: 0.5))
        .shadow(color: .black.opacity(0.45), radius: 2, y: 1)
    }
}

extension CatalogBook {
    /// The badge a catalog book shows: its best format, "+N" for the other formats.
    var badge: (String, Int)? {
        let l = formatList
        if let f = bestFile?.format ?? l.first { return (f, max(0, l.count - 1)) }
        return nil
    }
}

extension Work {
    var badge: (String, Int)? {
        var all: [String] = []
        for b in books { for f in b.formatList where !all.contains(f) { all.append(f) } }
        guard let first = books.compactMap({ $0.bestFile?.format }).first ?? all.first else { return nil }
        return (first, max(0, all.count - 1))
    }
}

// MARK: - Download icon (↓ → progress ring → ✓ Read)

struct ProgressRing: View {
    let value: Double
    var size: CGFloat = 26
    var body: some View {
        ZStack {
            Circle().stroke(Theme.ink.opacity(0.25), lineWidth: 3)
            Circle().trim(from: 0, to: max(0.03, value)).stroke(Theme.accent, style: StrokeStyle(lineWidth: 3, lineCap: .round)).rotationEffect(.degrees(-90))
                .animation(.easeOut(duration: 0.2), value: value)
        }.frame(width: size, height: size)
    }
}

struct DownloadIconButton: View {
    let key: String
    let have: LibraryBook?
    var size: CGFloat = 26
    var showsLabel = false
    let download: () -> Void
    @EnvironmentObject var store: LibraryStore

    var body: some View {
        Group {
            if let have {
                Button { store.open(have) } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "checkmark.circle.fill").font(.system(size: size * 0.85))
                        if showsLabel { Text("Read").font(.caption.bold()) }
                    }
                }
            } else if let p = store.downloads[key] {
                ProgressRing(value: p, size: size * 0.9)
            } else {
                Button(action: download) {
                    HStack(spacing: 4) {
                        Image(systemName: "arrow.down.circle.fill").font(.system(size: size * 0.85))
                        if showsLabel { Text("Download").font(.caption.bold()) }
                    }
                }
            }
        }
        .foregroundColor(Theme.ink)
        .buttonStyle(.borderless)
        .animation(.spring(response: 0.3), value: store.downloads[key] != nil)
    }
}

// MARK: - Rating

struct RatingLine: View {
    let info: BookInfo?
    var compact = false
    var body: some View {
        if let i = info, let a = i.ratingAverage, let c = i.ratingCount, c > 0 {
            HStack(spacing: 3) {
                stars(a)
                Text(compact ? String(format: "%.1f", a) : i.ratingText).font(compact ? .caption2 : .caption).foregroundColor(Theme.dim)
            }
        } else if !compact {
            Text("No ratings yet").font(.caption).foregroundColor(Theme.dim)
        }
    }
    func stars(_ a: Double) -> some View {
        HStack(spacing: 1) {
            ForEach(0..<5, id: \.self) { i in
                Image(systemName: Double(i) + 0.75 <= a ? "star.fill" : (Double(i) + 0.25 <= a ? "star.leadinghalf.filled" : "star"))
                    .font(.system(size: compact ? 8 : 11))
            }
        }.foregroundColor(Theme.ink.opacity(0.9))
    }
}

/// Little "AI" sparkle tag for text written by the on-device model.
struct AITag: View {
    var body: some View {
        HStack(spacing: 2) { Image(systemName: "sparkles"); Text("AI") }
            .font(.system(size: 9, weight: .bold)).foregroundColor(Theme.ink)
            .padding(.horizontal, 5).padding(.vertical, 2)
            .background(Capsule().stroke(Theme.ink.opacity(0.6), lineWidth: 0.8))
    }
}

// MARK: - ISBN barcode scanner (VisionKit, iOS 16+, devices with the Neural Engine)

#if canImport(VisionKit)
struct ISBNScanner: UIViewControllerRepresentable {
    let found: (String) -> Void
    static var isAvailable: Bool { DataScannerViewController.isSupported && DataScannerViewController.isAvailable }

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let vc = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.ean13, .ean8, .upce])], qualityLevel: .balanced,
                                           recognizesMultipleItems: false, isHighFrameRateTrackingEnabled: false, isHighlightingEnabled: true)
        vc.delegate = context.coordinator
        try? vc.startScanning()
        return vc
    }
    func updateUIViewController(_ vc: DataScannerViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(found) }

    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let found: (String) -> Void
        var done = false
        init(_ f: @escaping (String) -> Void) { found = f }
        func dataScanner(_ s: DataScannerViewController, didAdd items: [RecognizedItem], allItems: [RecognizedItem]) {
            for it in items {
                if case .barcode(let b) = it, let v = b.payloadStringValue, ISBN.looksLike(v), !done {
                    done = true; s.stopScanning(); found(ISBN.clean(v)); return
                }
            }
        }
    }
}
#endif
