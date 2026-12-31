import SwiftUI
import UIKit

// MARK: - Share: file, link, quote card, highlights export, Open in…

enum ShareService {
    static func present(_ items: [Any]) {
        guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first(where: { $0.activationState == .foregroundActive }),
              var top = scene.windows.first(where: \.isKeyWindow)?.rootViewController else { return }
        while let p = top.presentedViewController { top = p }
        let vc = UIActivityViewController(activityItems: items, applicationActivities: nil)
        vc.popoverPresentationController?.sourceView = top.view
        vc.popoverPresentationController?.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.maxY - 80, width: 1, height: 1)
        top.present(vc, animated: true)
    }

    static func niceName(_ b: LibraryBook) -> String {
        let base = TextTools.safeFileName(b.author.isEmpty ? b.title : "\(b.title) - \(b.author)")
        let ext = b.format == "wikisource" ? "html" : b.format
        return base + "." + ext
    }

    /// The downloaded file under a readable name ("Title - Author.epub"); Open in… / Save to Files / Books come with the share sheet.
    @MainActor static func shareFile(_ b: LibraryBook) {
        let src = LibraryStore.shared.fileURL(b)
        guard FileManager.default.fileExists(atPath: src.path) else { shareLink(b.title, author: b.author, url: URL(string: b.origin)); return }
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("share", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let dst = dir.appendingPathComponent(niceName(b))
        try? FileManager.default.removeItem(at: dst)
        do { try FileManager.default.copyItem(at: src, to: dst); present([dst]) } catch { present([src]) }
    }

    static func linkText(_ title: String, author: String, url: URL?) -> String {
        var s = "📖 \(title)"
        if !author.isEmpty { s += " — \(author)" }
        if let url { s += "\n\(url.absoluteString)" }
        s += "\n\nFound with Libra · free, legal books"
        return s
    }
    static func shareLink(_ title: String, author: String, url: URL?) {
        var items: [Any] = [linkText(title, author: author, url: url)]
        if let url, url.scheme?.hasPrefix("http") == true { items.append(url) }
        present(items)
    }

    @MainActor static func shareQuote(_ text: String, book: String, author: String, cover: UIImage?) {
        let card = QuoteCard(text: text, book: book, author: author, tint: cover.flatMap(CoverColor.dominant) ?? UIColor(white: 0.15, alpha: 1))
        let r = ImageRenderer(content: card.frame(width: 1080 / 3, height: 1350 / 3))
        r.scale = 3
        var items: [Any] = ["“\(text)”\n— \(book)\(author.isEmpty ? "" : ", \(author)")"]
        if let img = r.uiImage { items.insert(img, at: 0) }
        present(items)
    }

    static func exportHighlights(_ b: LibraryBook, chapterTitles: [String] = []) {
        var md = "# \(b.title)\n"
        if !b.author.isEmpty { md += "_\(b.author)_\n" }
        md += "\n"
        for h in b.highlights.sorted(by: { ($0.chapter, $0.date) < ($1.chapter, $1.date) }) {
            let where_ = h.chapter < chapterTitles.count && !chapterTitles[h.chapter].isEmpty ? chapterTitles[h.chapter] : "Page/section \(h.chapter + 1)"
            md += "> \(h.text.replacingOccurrences(of: "\n", with: " "))\n\n— \(where_)\n"
            if !h.note.isEmpty { md += "\n**Note:** \(h.note)\n" }
            md += "\n---\n\n"
        }
        let u = FileManager.default.temporaryDirectory.appendingPathComponent(TextTools.safeFileName(b.title) + " - highlights.md")
        try? md.write(to: u, atomically: true, encoding: .utf8)
        present([u])
    }
}

enum CoverColor {
    /// Average colour of a cover, darkened so white text stays readable (no green tint added).
    static func dominant(_ img: UIImage) -> UIColor? {
        guard let cg = img.cgImage else { return nil }
        var px = [UInt8](repeating: 0, count: 4)
        guard let ctx = CGContext(data: &px, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
        ctx.interpolationQuality = .medium
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        var h: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        UIColor(red: CGFloat(px[0]) / 255, green: CGFloat(px[1]) / 255, blue: CGFloat(px[2]) / 255, alpha: 1).getHue(&h, saturation: &s, brightness: &b, alpha: &a)
        return UIColor(hue: h, saturation: min(s, 0.55), brightness: min(max(b * 0.55, 0.12), 0.32), alpha: 1)
    }
}

struct QuoteCard: View {
    let text: String
    let book: String
    let author: String
    let tint: UIColor
    var rtl: Bool { TextTools.looksArabic(text) }
    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(tint), Color(tint).opacity(0.75), .black], startPoint: .topLeading, endPoint: .bottomTrailing)
            VStack(alignment: rtl ? .trailing : .leading, spacing: 14) {
                Text(rtl ? "”" : "“").font(.system(size: 64, weight: .bold, design: .serif)).foregroundColor(.white.opacity(0.5)).frame(height: 40)
                Text(text).font(.system(size: text.count > 280 ? 15 : 19, weight: .regular, design: .serif)).foregroundColor(.white)
                    .multilineTextAlignment(rtl ? .trailing : .leading).lineLimit(14)
                Spacer(minLength: 0)
                Text(book).font(.system(size: 14, weight: .semibold)).foregroundColor(.white)
                if !author.isEmpty { Text(author).font(.system(size: 12)).foregroundColor(.white.opacity(0.75)) }
                Text("Libra").font(.system(size: 10, weight: .bold)).foregroundColor(.white.opacity(0.5))
            }
            .padding(26)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: rtl ? .topTrailing : .topLeading)
            .environment(\.layoutDirection, rtl ? .rightToLeft : .leftToRight)
        }
    }
}

/// Share menu items for a book on the shelf / details / reader.
struct ShareMenuItems: View {
    let book: LibraryBook
    var chapterTitles: [String] = []
    var body: some View {
        Button { ShareService.shareFile(book) } label: { Label("Share file / Open in…", systemImage: "square.and.arrow.up") }
        Button { ShareService.shareLink(book.title, author: book.author, url: URL(string: book.origin)) } label: { Label("Share link", systemImage: "link") }
        if !book.highlights.isEmpty {
            Button { ShareService.exportHighlights(book, chapterTitles: chapterTitles) } label: { Label("Export highlights & notes", systemImage: "doc.text") }
        }
    }
}
