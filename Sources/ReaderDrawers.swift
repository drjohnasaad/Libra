import SwiftUI

// MARK: - 1.3 Reader drawers. Swipe in from the left screen edge (finger moving right) → Contents; from the right edge
// (finger moving left) → Library. The same mapping for every book, Arabic or English. Page turning is untouched:
// only a drag that starts in the thin strip at the very edge opens a drawer; the buttons in the controls open them too.

struct DrawerRow: Identifiable {
    let id: String
    let title: String
    var subtitle: String = ""
    var level: Int = 0
    var current: Bool = false
    var color: Color? = nil
    let action: () -> Void
}

/// Pull-down-to-close for the reader (it is a full-screen cover).
final class ReaderExit: ObservableObject {
    @Published var offset: CGFloat = 0
    var dismiss: (() -> Void)?
    func pull(_ y: CGFloat, ended: Bool) {
        if ended {
            if y > 150 { UIImpactFeedbackGenerator(style: .light).impactOccurred(); dismiss?() }
            else { withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { offset = 0 } }
        } else { offset = max(0, y) * 0.9 }
    }
}

struct DrawerOverlay<Left: View, Right: View>: View {
    @Binding var left: Bool
    @Binding var right: Bool
    var edgesEnabled = true
    @ViewBuilder var leftContent: () -> Left
    @ViewBuilder var rightContent: () -> Right

    var body: some View {
        GeometryReader { geo in
            let w = min(370, geo.size.width * 0.86)
            ZStack(alignment: .topLeading) {
                if left || right {
                    Color.black.opacity(0.4).ignoresSafeArea()
                        .onTapGesture { close() }
                        .transition(.opacity)
                }
                HStack(spacing: 0) {
                    if left {
                        leftContent()
                            .frame(width: w).frame(maxHeight: .infinity)
                            .background(Color(white: 0.09).ignoresSafeArea())
                            .shadow(color: .black.opacity(0.5), radius: 16)
                            .gesture(DragGesture(minimumDistance: 20).onEnded { v in if v.translation.width < -60 { close() } })
                            .transition(.move(edge: .leading))
                    }
                    Spacer(minLength: 0)
                    if right {
                        rightContent()
                            .frame(width: w).frame(maxHeight: .infinity)
                            .background(Color(white: 0.09).ignoresSafeArea())
                            .shadow(color: .black.opacity(0.5), radius: 16)
                            .gesture(DragGesture(minimumDistance: 20).onEnded { v in if v.translation.width > 60 { close() } })
                            .transition(.move(edge: .trailing))
                    }
                }
                if edgesEnabled && !left && !right {
                    HStack(spacing: 0) {
                        edgeStrip(towardsRight: true)
                        Spacer(minLength: 0)
                        edgeStrip(towardsRight: false)
                    }
                    .padding(.vertical, 90)       // leave the top and bottom bars and their buttons alone
                }
            }
            .environment(\.layoutDirection, .leftToRight)
        }
        .animation(UIAccessibility.isReduceMotionEnabled ? nil : .spring(response: 0.32, dampingFraction: 0.86), value: left)
        .animation(UIAccessibility.isReduceMotionEnabled ? nil : .spring(response: 0.32, dampingFraction: 0.86), value: right)
    }

    func close() { left = false; right = false }

    /// A thin strip at the very screen edge. Finger moving right from the left edge = Contents; moving left from the right edge = Library.
    func edgeStrip(towardsRight: Bool) -> some View {
        Color.clear
            .frame(width: 18)
            .frame(maxHeight: .infinity)
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 8).onChanged { v in
                let dx = v.translation.width, dy = abs(v.translation.height)
                guard abs(dx) > 34, abs(dx) > dy else { return }
                if towardsRight && dx > 0 && !left { UIImpactFeedbackGenerator(style: .light).impactOccurred(); left = true }
                if !towardsRight && dx < 0 && !right { UIImpactFeedbackGenerator(style: .light).impactOccurred(); right = true }
            })
            .accessibilityHidden(true)
    }
}

/// Left drawer: Contents (current chapter highlighted), Bookmarks, Highlights.
struct ContentsDrawer: View {
    let title: String
    let toc: [DrawerRow]
    let bookmarks: [DrawerRow]
    let highlights: [DrawerRow]
    var close: () -> Void
    @State private var tab = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(title).font(.headline).lineLimit(2)
                Spacer()
                Button { close() } label: { Image(systemName: "xmark.circle.fill").font(.title3).foregroundColor(.white.opacity(0.6)) }.accessibilityLabel("Close")
            }
            Picker("", selection: $tab) {
                Text("Contents").tag(0); Text("Bookmarks").tag(1); Text("Highlights").tag(2)
            }.pickerStyle(.segmented)
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        let rows = tab == 0 ? toc : (tab == 1 ? bookmarks : highlights)
                        if rows.isEmpty {
                            Text(tab == 0 ? "This book has no table of contents." : (tab == 1 ? "No bookmarks yet. Tap the bookmark at the top of the page." : "No highlights yet. Select text and choose Highlight."))
                                .font(.callout).foregroundColor(.white.opacity(0.6)).padding(.vertical, 20)
                        }
                        ForEach(rows) { r in
                            Button { r.action() } label: {
                                HStack(alignment: .top, spacing: 10) {
                                    if let c = r.color { RoundedRectangle(cornerRadius: 2).fill(c).frame(width: 4) }
                                    VStack(alignment: TextTools.looksArabic(r.title) ? .trailing : .leading, spacing: 3) {
                                        Text(r.title).font(r.current ? .body.weight(.semibold) : .body).lineLimit(tab == 2 ? 4 : 2)
                                            .multilineTextAlignment(TextTools.looksArabic(r.title) ? .trailing : .leading)
                                        if !r.subtitle.isEmpty { Text(r.subtitle).font(.caption).foregroundColor(.white.opacity(0.55)) }
                                    }
                                    .frame(maxWidth: .infinity, alignment: TextTools.looksArabic(r.title) ? .trailing : .leading)
                                    if r.current { Image(systemName: "book.fill").font(.caption).foregroundColor(.white) }
                                }
                                .padding(.vertical, 10).padding(.leading, CGFloat(r.level) * 14).padding(.horizontal, 10)
                                .background(RoundedRectangle(cornerRadius: 10).fill(r.current ? Color.white.opacity(0.14) : Color.clear))
                                .foregroundColor(r.current ? .white : .white.opacity(0.85))
                            }
                            .buttonStyle(.plain)
                            .id(r.id)
                        }
                    }
                }
                .onAppear { if let c = toc.first(where: \.current) { DispatchQueue.main.async { proxy.scrollTo(c.id, anchor: .center) } } }
            }
        }
        .padding(16)
        .foregroundColor(.white)
    }
}

/// Right drawer: Similar books, Recently opened, My Library.
struct LibraryDrawer: View {
    let book: LibraryBook
    var onOpen: (LibraryBook) -> Void
    var onCatalog: (CatalogBook) -> Void
    var close: () -> Void
    @EnvironmentObject var store: LibraryStore
    @StateObject private var similar = SimilarLoader()
    @ObservedObject private var infos = BookInfoStore.shared

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Library · المكتبة").font(.headline)
                Spacer()
                Button { close() } label: { Image(systemName: "xmark.circle.fill").font(.title3).foregroundColor(.white.opacity(0.6)) }.accessibilityLabel("Close")
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    let sim = similar.similar.isEmpty ? similar.byAuthor : similar.similar
                    section("Similar books · كتب مشابهة", loading: similar.loading) {
                        if sim.isEmpty && !similar.loading { Text("No similar books found yet.").font(.caption).foregroundColor(.white.opacity(0.6)) }
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack(alignment: .top, spacing: 12) {
                                ForEach(sim.prefix(20)) { c in
                                    Button { onCatalog(c) } label: { tile(title: c.title, author: c.author, url: c.coverURL ?? infos.info(c.id)?.cover) }.buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    let recent = store.recentlyOpened.filter { $0.id != book.id }.prefix(8)
                    if !recent.isEmpty {
                        section("Recently opened · فُتحت مؤخرًا") {
                            ForEach(Array(recent)) { b in
                                Button { onOpen(b) } label: {
                                    HStack(spacing: 12) {
                                        CoverView(title: b.title, author: b.author, url: store.coverURL(b), width: 40)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(b.title).font(.subheadline.weight(.semibold)).lineLimit(2)
                                            Text("\(Int(b.progress * 100))% read").font(.caption).foregroundColor(.white.opacity(0.6))
                                        }
                                        Spacer(minLength: 0)
                                    }
                                }.buttonStyle(.plain)
                            }
                        }
                    }
                    section("My Library · مكتبتي") {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 12)], spacing: 14) {
                            ForEach(store.books.filter { $0.id != book.id }) { b in
                                Button { onOpen(b) } label: { tile(title: b.title, author: b.author, url: store.coverURL(b), width: 84, heart: b.isFavorite) }.buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
        }
        .padding(16)
        .foregroundColor(.white)
        .onAppear {
            let i = infos.info(book.id)
            similar.load(.init(title: book.title, author: book.author, subjects: i?.subjects ?? [], language: LangFilter.code(book.language), isbn: i?.isbn13))
        }
    }

    func section<C: View>(_ title: String, loading: Bool = false, @ViewBuilder _ c: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 6) { Text(title).font(.subheadline.weight(.semibold)).foregroundColor(.white.opacity(0.75)); if loading { ProgressView().scaleEffect(0.6).tint(.white) } }
            c()
        }
    }

    func tile(title: String, author: String, url: URL?, width: CGFloat = 92, heart: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            CoverView(title: title, author: author, url: url, width: width)
                .overlay(alignment: .topTrailing) { if heart { Image(systemName: "heart.fill").font(.caption2).padding(4).background(Circle().fill(Color.black.opacity(0.55))).padding(3) } }
            Text(title).font(.caption).lineLimit(2).frame(width: width, alignment: .leading)
        }
    }
}
