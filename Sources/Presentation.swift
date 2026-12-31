import SwiftUI
import UIKit

// MARK: - Premium book presentation: hero details, 3D cover, continue-reading card, cover-open into the reader

/// Loads a cover image once (memory cache) so colours and hero backgrounds can be derived from it.
@MainActor
final class CoverImageLoader: ObservableObject {
    @Published var image: UIImage?
    @Published var tint: UIColor?
    private static let cache = NSCache<NSURL, UIImage>()
    private var loaded: URL?
    func load(_ url: URL?) {
        guard let url, url != loaded else { return }
        loaded = url
        if let c = Self.cache.object(forKey: url as NSURL) { set(c); return }
        Task {
            let data: Data? = url.isFileURL ? (try? Data(contentsOf: url)) : (try? await Net.data(url))
            if let d = data, let img = UIImage(data: d) { Self.cache.setObject(img, forKey: url as NSURL); set(img) }
        }
    }
    private func set(_ i: UIImage) {
        withAnimation(.easeIn(duration: 0.4)) { image = i; tint = CoverColor.dominant(i) }
    }
}

/// Blurred, darkened cover behind the details hero (dark-safe; no accent colour added).
struct HeroBackground: View {
    @ObservedObject var loader: CoverImageLoader
    var body: some View {
        ZStack {
            // 1.4: Asabunko's splash art: the cover, blurred and a little more saturated, fading into the warm background.
            Palette.surface
            if let img = loader.image {
                Image(uiImage: img).resizable().scaledToFill().blur(radius: 30).saturation(1.2).opacity(0.7).clipped()
            }
            LinearGradient(colors: [Theme.bg.opacity(0.35), Theme.bg.opacity(0.9), Theme.bg], startPoint: .top, endPoint: .bottom)
        }
        .ignoresSafeArea()
    }
}

/// Large cover with a gentle 3D tilt that follows the finger (and settles back); respects Reduce Motion.
struct Cover3D: View {
    let title: String
    let author: String
    let url: URL?
    var width: CGFloat = 170
    var badge: (String, Int)? = nil
    @State private var tilt: CGSize = .zero
    var body: some View {
        CoverView(title: title, author: author, url: url, width: width, badge: badge)
            .shadow(color: .black.opacity(0.6), radius: 22, x: 0, y: 16)
            .rotation3DEffect(.degrees(Double(tilt.width) / 12), axis: (x: 0, y: 1, z: 0), perspective: 0.6)
            .rotation3DEffect(.degrees(Double(-tilt.height) / 14), axis: (x: 1, y: 0, z: 0), perspective: 0.6)
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { v in if !UIAccessibility.isReduceMotionEnabled { tilt = CGSize(width: max(-80, min(80, v.translation.width)), height: max(-80, min(80, v.translation.height))) } }
                    .onEnded { _ in withAnimation(.spring(response: 0.45, dampingFraction: 0.6)) { tilt = .zero } }
            )
            .accessibilityLabel("Cover of \(title)")
    }
}

/// "Continue reading" big card: cover, percent and an estimate of the time left.
struct ContinueCard: View {
    let book: LibraryBook
    @EnvironmentObject var store: LibraryStore
    @ObservedObject private var infos = BookInfoStore.shared
    @StateObject private var cover = CoverImageLoader()
    var timeLeft: String? {
        guard let words = infos.info(book.id)?.wordCount, words > 0 else { return nil }
        let minutes = Int(Double(words) * (1 - book.progress) / 230)
        if minutes < 60 { return "\(max(1, minutes)) min left" }
        return "\(minutes / 60) h \(minutes % 60) min left"
    }
    var body: some View {
        Button { UIImpactFeedbackGenerator(style: .light).impactOccurred(); store.open(book) } label: {
            HStack(spacing: 16) {
                CoverView(title: book.title, author: book.author, url: store.coverURL(book), width: 84)
                VStack(alignment: .leading, spacing: 6) {
                    Text("Continue reading · تابع القراءة").font(.caption.weight(.semibold)).foregroundColor(.white.opacity(0.7))
                    Text(book.title).font(.headline).foregroundColor(.white).lineLimit(2)
                    if !book.author.isEmpty { Text(book.author).font(.subheadline).foregroundColor(.white.opacity(0.7)).lineLimit(1) }
                    HStack(spacing: 8) {
                        ProgressRing(value: book.progress, size: 22)
                        Text("\(Int(book.progress * 100))%" + (timeLeft.map { " · \($0)" } ?? "")).font(.caption).foregroundColor(.white.opacity(0.8))
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").foregroundColor(.white.opacity(0.5))
            }
            .padding(14)
            .background(
                RoundedRectangle(cornerRadius: 18).fill(
                    LinearGradient(colors: [Color(cover.tint ?? UIColor(white: 0.16, alpha: 1)), Color(white: 0.09)], startPoint: .topLeading, endPoint: .bottomTrailing))
            )
            .overlay(RoundedRectangle(cornerRadius: 18).stroke(Color.white.opacity(0.1), lineWidth: 1))
        }
        .buttonStyle(BookPressStyle())
        .libraryBookMenu(book)
        .onAppear { cover.load(store.coverURL(book)) }
    }
}

/// While a book opens, its cover grows from the centre and opens like a book's front board, then the first page shows.
struct CoverOpening: View {
    let title: String
    let author: String
    let url: URL?
    @State private var open = false
    var body: some View {
        GeometryReader { g in
            let w = min(g.size.width * 0.55, 260)
            ZStack {
                RoundedRectangle(cornerRadius: 4).fill(Color(white: 0.96)).frame(width: w, height: w * 1.5)
                    .shadow(color: .black.opacity(0.5), radius: 20, y: 10)
                CoverView(title: title, author: author, url: url, width: w)
                    .rotation3DEffect(.degrees(open ? -80 : 0), axis: (x: 0, y: 1, z: 0), anchor: .leading, perspective: 0.5)
                    .opacity(open ? 0.2 : 1)
            }
            .scaleEffect(open ? 1.08 : 0.9)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .onAppear {
            guard !UIAccessibility.isReduceMotionEnabled else { return }
            withAnimation(.easeInOut(duration: 0.75).delay(0.15)) { open = true }
        }
    }
}
