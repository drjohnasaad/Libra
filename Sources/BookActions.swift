import SwiftUI
import LibraCore

// MARK: - 1.3 Long-press menu on any shelf book: Favourites, Details, Share, Delete download, Remove from Library

struct LibraryBookMenu: ViewModifier {
    let book: LibraryBook
    @EnvironmentObject var store: LibraryStore
    @State private var confirmDelete = false
    @State private var confirmRemove = false
    @State private var size: Int64 = 0

    var current: LibraryBook { store.book(book.id) ?? book }

    func body(content: Content) -> some View {
        content
            .contextMenu {
                Button { store.toggleFavorite(current) } label: {
                    Label(current.isFavorite ? "Remove from Favorites" : "Add to Favorites", systemImage: current.isFavorite ? "heart.slash" : "heart")
                }
                Button { Router.shared.sheet = .detail(Work.from(current)) } label: { Label("Details", systemImage: "info.circle") }
                Menu { ShareMenuItems(book: current) } label: { Label("Share", systemImage: "square.and.arrow.up") }
                // 1.4: the comic reader of Asabunko for PDFs, and the reading mode of a comic.
                if current.format == "pdf" {
                    Button { store.update(current.id) { $0.pdfAsComic = !($0.pdfAsComic ?? false) } } label: {
                        Label(current.pdfAsComic == true ? "Read as a book (PDF reader)" : "Read as comic or manga", systemImage: current.pdfAsComic == true ? "book" : "photo.on.rectangle")
                    }
                }
                if ["cbz", "cbr", "cb7", "cbt", "zip", "folder"].contains(current.format) || current.pdfAsComic == true {
                    Menu {
                        ForEach(ReadingMode.allCases, id: \.self) { m in
                            Button { store.update(current.id) { $0.comicMode = m.rawValue } } label: { Label(m.name, systemImage: m.symbol) }
                        }
                    } label: { Label("Reading mode", systemImage: "arrow.left.arrow.right.square") }
                }
                if store.isDownloaded(current) {
                    Button(role: .destructive) { size = store.downloadSize(current); confirmDelete = true } label: { Label("Delete download", systemImage: "icloud.and.arrow.down") }
                }
                Button(role: .destructive) { confirmRemove = true } label: { Label("Remove from Library", systemImage: "trash") }
            } preview: {
                BookMenuPreview(book: current).environmentObject(store)
            }
            .confirmationDialog("Delete the downloaded file?", isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Delete download · frees \(LibraryStore.sizeText(size))", role: .destructive) { store.deleteDownload(current) }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("“\(current.title)” stays in your library with its cover, place, bookmarks and notes. Open it any time to download it again.")
            }
            .confirmationDialog("Remove from Library?", isPresented: $confirmRemove, titleVisibility: .visible) {
                Button("Remove “\(String(current.title.prefix(40)))”", role: .destructive) { store.remove(current) }
                Button("Cancel", role: .cancel) {}
            } message: { Text("The file, bookmarks, highlights and notes for this book are deleted from this iPhone.") }
    }
}

extension View {
    func libraryBookMenu(_ b: LibraryBook) -> some View { modifier(LibraryBookMenu(book: b)) }
}

/// The lifted preview shown with the long-press menu.
struct BookMenuPreview: View {
    let book: LibraryBook
    @EnvironmentObject var store: LibraryStore
    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            CoverView(title: book.title, author: book.author, url: store.coverURL(book), width: 110, badge: (book.format, 0), progress: book.progress)
            VStack(alignment: .leading, spacing: 6) {
                Text(book.title).font(.headline).foregroundColor(Theme.ink).lineLimit(3)
                if !book.author.isEmpty { Text(book.author).font(.subheadline).foregroundColor(Theme.ink.opacity(0.7)).lineLimit(2) }
                HStack(spacing: 6) {
                    if book.isFavorite { Image(systemName: "heart.fill").foregroundColor(Theme.ink) }
                    Text(book.format.uppercased()).font(.caption2.bold()).padding(.horizontal, 6).padding(.vertical, 2).background(Capsule().fill(Theme.ink.opacity(0.15)))
                    if book.progress > 0 { Text("\(Int(book.progress * 100))% read").font(.caption).foregroundColor(Theme.ink.opacity(0.7)) }
                }
                Text(store.isDownloaded(book) ? "Downloaded" : "Not on this iPhone (tap to get it again)").font(.caption).foregroundColor(Theme.ink.opacity(0.6))
            }
            Spacer(minLength: 0)
        }
        .padding(16)
        .frame(width: 330)
        .background(Palette.surface)
    }
}
