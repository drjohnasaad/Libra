import Foundation
import SwiftUI

/// The user's books: downloads, imports, reading state, user catalogs and web-library bookmarks.
@MainActor
final class LibraryStore: ObservableObject {
    static let shared = LibraryStore()

    @Published private(set) var books: [LibraryBook] = []
    @Published var downloads: [String: Double] = [:]          // catalog id / url -> 0...1
    @Published var lastError: String?
    @Published var opdsCatalogs: [URL] = []
    @Published var userSites: [WebLibrary] = []
    @Published var reading: ReadRequest?

    struct ReadRequest: Identifiable { let id = UUID(); let bookID: String; var find: String? = nil; var chapter: Int? = nil }

    let root: URL
    var booksDir: URL { root.appendingPathComponent("Books") }
    var preparedRoot: URL { root.appendingPathComponent("Prepared") }
    var indexRoot: URL { root.appendingPathComponent("Index") }
    private var stateURL: URL { root.appendingPathComponent("library.json") }

    init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        root = docs.appendingPathComponent("Libra")
        for d in [booksDir, preparedRoot, indexRoot] { try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true) }
        if let d = try? Data(contentsOf: stateURL), let s = try? JSONDecoder().decode(Saved.self, from: d) {
            books = s.books; opdsCatalogs = s.opds; userSites = s.sites
        }
    }

    private struct Saved: Codable { var books: [LibraryBook]; var opds: [URL]; var sites: [WebLibrary] }
    func save() {
        if let d = try? JSONEncoder().encode(Saved(books: books, opds: opdsCatalogs, sites: userSites)) { try? d.write(to: stateURL, options: .atomic) }
        WidgetShelf.update(self)
    }

    func book(_ id: String) -> LibraryBook? { books.first { $0.id == id } }
    func fileURL(_ b: LibraryBook) -> URL { booksDir.appendingPathComponent(b.fileName) }
    func preparedDir(_ b: LibraryBook) -> URL { preparedRoot.appendingPathComponent(b.id.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? b.id) }
    func has(_ c: CatalogBook) -> LibraryBook? { books.first { $0.id == c.id } }

    var continueReading: [LibraryBook] {
        books.filter { $0.lastOpened != nil && $0.progress < 0.995 }.sorted { ($0.lastOpened ?? .distantPast) > ($1.lastOpened ?? .distantPast) }
    }

    func update(_ id: String, _ change: (inout LibraryBook) -> Void) {
        guard let i = books.firstIndex(where: { $0.id == id }) else { return }
        change(&books[i])
        save()
    }

    func remove(_ b: LibraryBook) {
        try? FileManager.default.removeItem(at: fileURL(b))
        try? FileManager.default.removeItem(at: preparedDir(b))
        DeepMine.removeIndex(b)
        books.removeAll { $0.id == b.id }
        save()
    }

    // MARK: 1.3 long-press actions: favourites, delete download (keeps the entry), sizes

    func isDownloaded(_ b: LibraryBook) -> Bool { FileManager.default.fileExists(atPath: fileURL(b).path) }
    var favorites: [LibraryBook] { books.filter(\.isFavorite) }
    var recentlyOpened: [LibraryBook] { books.filter { $0.lastOpened != nil }.sorted { ($0.lastOpened ?? .distantPast) > ($1.lastOpened ?? .distantPast) } }

    func toggleFavorite(_ b: LibraryBook) {
        update(b.id) { $0.favorite = !$0.isFavorite }
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }

    nonisolated static func folderSize(_ u: URL) -> Int64 {
        let fm = FileManager.default
        var isDir: ObjCBool = false
        guard fm.fileExists(atPath: u.path, isDirectory: &isDir) else { return 0 }
        if !isDir.boolValue { return Int64((try? fm.attributesOfItem(atPath: u.path)[.size] as? NSNumber)?.int64Value ?? 0) }
        var total: Int64 = 0
        if let e = fm.enumerator(at: u, includingPropertiesForKeys: [.fileSizeKey]) {
            for case let f as URL in e { total += Int64((try? f.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0) }
        }
        return total
    }
    /// Bytes freed by "Delete download": the book file, its prepared pages and its search index (the cover is kept).
    func downloadSize(_ b: LibraryBook) -> Int64 {
        Self.folderSize(fileURL(b)) + Self.folderSize(preparedDir(b)) - Self.folderSize(preparedDir(b).appendingPathComponent("cover.jpg"))
    }
    static func sizeText(_ n: Int64) -> String { ByteCountFormatter.string(fromByteCount: n, countStyle: .file) }

    /// Removes the downloaded file from the device but keeps the book on the shelf (title, cover, progress, notes).
    func deleteDownload(_ b: LibraryBook) {
        let fm = FileManager.default
        try? fm.removeItem(at: fileURL(b))
        let dir = preparedDir(b)
        if let items = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
            for i in items where i.lastPathComponent != "cover.jpg" { try? fm.removeItem(at: i) }
        }
        DeepMine.removeIndex(b)
        objectWillChange.send()
        save()
    }

    /// Opening a book whose download was deleted: fetch it again from where it came from, or search for it.
    private func reacquire(_ b: LibraryBook, find: String?, chapter: Int?) {
        Task {
            if let u = URL(string: b.origin), u.scheme?.hasPrefix("http") == true, let (tmp, mime) = try? await fetch(u, key: b.id),
               let fmt = Self.sniff(tmp, claimed: b.format, mime: mime) {
                downloads[b.id] = nil
                let dest = fileURL(b)
                try? FileManager.default.removeItem(at: dest)
                if (try? FileManager.default.moveItem(at: tmp, to: dest)) != nil {
                    update(b.id) { $0.format = fmt }
                    open(b, find: find, chapter: chapter)
                    return
                }
            }
            downloads[b.id] = nil
            lastError = "“\(b.title)” was removed from this iPhone. Libra is searching for it again: tap its download icon to get it back (your place and notes are kept)."
            Router.shared.search(b.title)
        }
    }

    /// Opens the reader; a sheet that is showing (book details, browser) is closed first so the reader can appear.
    func open(_ b: LibraryBook, find: String? = nil, chapter: Int? = nil) {
        guard isDownloaded(b) else { reacquire(b, find: find, chapter: chapter); return }
        let r = ReadRequest(bookID: b.id, find: find, chapter: chapter)
        if Router.shared.sheet != nil {
            Router.shared.sheet = nil
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { self.reading = r }
        } else { reading = r }
    }

    // MARK: Downloads from catalogs

    func download(_ c: CatalogBook, file preferred: BookFile? = nil, openWhenDone: Bool = true) async {
        if let have = has(c), isDownloaded(have) { if openWhenDone { open(have) }; return }
        downloads[c.id] = 0
        defer { downloads[c.id] = nil }
        var candidates: [BookFile] = preferred.map { [$0] } ?? []
        candidates += c.files.filter { $0 != preferred }
        if let ia = c.iaIdentifier, let f = await Catalogs.resolveIA(ia) { candidates.insert(f, at: preferred == nil ? 0 : 1) }
        if let ws = c.wikisourceTitle {
            do {
                let host = c.source == .wikisourceAr ? "ar" : (c.source == .wikisourceOther && !c.language.isEmpty ? c.language : "en")
                let tmp = try await Wikisource.build(title: ws, host: host) { p in Task { @MainActor in self.downloads[c.id] = p } }
                add(c, temp: tmp, format: "wikisource", openWhenDone: openWhenDone)
            } catch { lastError = "Couldn't download from Wikisource: \(error.localizedDescription)" }
            return
        }
        for f in candidates {
            guard let (tmp, mime) = try? await fetch(f.url, key: c.id) else { continue }
            let fmt = Self.sniff(tmp, claimed: f.format, mime: mime)
            if let fmt { add(c, temp: tmp, format: fmt, openWhenDone: openWhenDone); return }
            try? FileManager.default.removeItem(at: tmp)
        }
        lastError = "“\(c.title)” has no open, downloadable file right now (it may be lending-only or the source is busy)."
    }

    private func add(_ c: CatalogBook, temp: URL, format: String, openWhenDone: Bool) {
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        let ext = format == "wikisource" ? "html" : format
        let name = TextTools.safeFileName(c.title) + "-" + String(abs(c.id.hashValue) % 100000) + "." + ext
        let dest = booksDir.appendingPathComponent(name)
        try? FileManager.default.removeItem(at: dest)
        do { try FileManager.default.moveItem(at: temp, to: dest) } catch { lastError = error.localizedDescription; return }
        // 1.3: a book whose download was deleted keeps its shelf entry (progress, notes, favourite); only the file comes back.
        if let i = books.firstIndex(where: { $0.id == c.id }) {
            if books[i].fileName != name { try? FileManager.default.removeItem(at: fileURL(books[i])) }
            books[i].fileName = name; books[i].format = format
            save()
            let b = books[i]
            afterAdd(b)
            if openWhenDone { open(b) }
            return
        }
        let b = LibraryBook(id: c.id, title: c.title, author: c.author, source: c.source, format: format, fileName: name, coverURL: c.coverURL,
                            language: c.language, license: c.license, origin: (c.pageURL ?? c.files.first?.url)?.absoluteString ?? "")
        books.insert(b, at: 0)
        save()
        afterAdd(b)
        if openWhenDone { open(b) }
    }

    /// Cover to show: a remote cover, or the cover.jpg Libra saved from the file (path rebuilt, since the app folder moves on updates).
    func coverURL(_ b: LibraryBook) -> URL? {
        guard let u = b.coverURL else { return nil }
        return u.isFileURL ? preparedDir(b).appendingPathComponent("cover.jpg") : u
    }

    /// Prepares and indexes a new book in the background (deep mine), reads its embedded metadata and cover,
    /// then fetches its details (Open Library, Google Books, Wikipedia/Wikidata; on-device AI only where those are missing).
    func afterAdd(_ b: LibraryBook) {
        let file = fileURL(b), dir = preparedDir(b), fmt = b.format, origin = URL(string: b.origin), idxDir = indexRoot
        Task.detached(priority: .utility) {
            let doc = Formats.prepare(file: file, format: fmt, into: dir, origin: origin)
            DeepMine.buildIndex(bookID: b.id, doc: doc, dir: dir, file: file, indexRoot: idxDir)
            let coverOut = dir.appendingPathComponent("cover.jpg")
            var meta = BookInfoService.LocalMeta()
            if fmt == "pdf" { meta = BookInfoService.pdfMeta(file: file, coverOut: coverOut) }
            else if let c = doc.cover {
                let src = dir.appendingPathComponent(c)
                if let img = UIImage(contentsOfFile: src.path), let j = img.jpegData(compressionQuality: 0.85) { try? j.write(to: coverOut); meta.cover = coverOut }
            }
            meta.isbn = meta.isbn ?? doc.isbn
            let units = DeepMine.units(b.id, indexRoot: idxDir)
            let local = String((units.prefix(40).map(\.title).joined(separator: " · ") + "\n\n" + units.map(\.text).joined(separator: "\n")).prefix(9000))
            let words = units.reduce(0) { $0 + $1.text.split(whereSeparator: { $0 == " " || $0 == "\n" }).count }
            await MainActor.run {
                LibraryStore.shared.update(b.id) { x in
                    if b.title.isEmpty || b.source == .imported || b.source == .web {
                        if !doc.title.isEmpty { x.title = doc.title } else if meta.title.count > 2 { x.title = meta.title }
                        if !doc.author.isEmpty { x.author = doc.author } else if !meta.author.isEmpty { x.author = meta.author }
                        if !doc.language.isEmpty { x.language = doc.language } else if doc.rtl && doc.kind != "comic" { x.language = "ar" }
                    }
                    if x.coverURL == nil, meta.cover != nil { x.coverURL = coverOut }
                    // 1.4: a manga whose ComicInfo.xml says right to left opens from the right.
                    if doc.kind == "comic" && doc.rtl && x.comicMode == nil { x.comicMode = "rightToLeft" }
                }
            }
            guard let cur = await LibraryStore.shared.book(b.id) else { return }
            await BookInfoStore.shared.load(key: b.id, title: cur.title, author: cur.author, isbn: meta.isbn, language: cur.language,
                                            gutenbergID: b.id.hasPrefix("pg-") ? String(b.id.dropFirst(3)) : nil, local: local,
                                            localWords: words > 0 ? words : nil)
            await MainActor.run {
                guard let i = BookInfoStore.shared.info(b.id) else { return }
                LibraryStore.shared.update(b.id) { x in
                    if x.coverURL == nil, let c = i.cover { x.coverURL = c }
                    if x.author.isEmpty, !i.author.isEmpty { x.author = i.author }
                }
            }
        }
    }

    /// Downloads with progress (cookies may be passed from the in-app browser for user-initiated site downloads).
    func fetch(_ url: URL, key: String, cookies: [HTTPCookie] = [], headers: [String: String] = [:]) async throws -> (URL, String) {
        // 1.4: the pirate-site blocklist holds for every download, wherever it starts.
        if SourceRegistry.shared.blocked(url) { throw CatalogNet.Blocked() }
        var req = URLRequest(url: url)
        headers.forEach { req.setValue($0.value, forHTTPHeaderField: $0.key) }
        req.setValue("Libra/1.1 (iOS e-book reader)", forHTTPHeaderField: "User-Agent")
        if !cookies.isEmpty { HTTPCookie.requestHeaderFields(with: cookies).forEach { req.setValue($0.value, forHTTPHeaderField: $0.key) } }
        return try await withCheckedThrowingContinuation { cont in
            var observation: NSKeyValueObservation?
            let task = Net.session.downloadTask(with: req) { tmp, resp, err in
                observation?.invalidate()
                if let err { cont.resume(throwing: err); return }
                guard let tmp, let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { cont.resume(throwing: URLError(.badServerResponse)); return }
                let keep = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + "-" + (resp?.suggestedFilename ?? "book"))
                do { try FileManager.default.moveItem(at: tmp, to: keep); cont.resume(returning: (keep, http.mimeType ?? "")) }
                catch { cont.resume(throwing: error) }
            }
            observation = task.progress.observe(\.fractionCompleted) { p, _ in
                let v = p.fractionCompleted
                Task { @MainActor in LibraryStore.shared.downloads[key] = v }
            }
            task.resume()
        }
    }

    /// Detects the real format from the first bytes; nil when the download is an HTML landing page instead of the book.
    nonisolated static func sniff(_ url: URL, claimed: String, mime: String) -> String? {
        guard let h = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? h.close() }
        let d = h.readData(ofLength: 4096)
        guard d.count > 4 else { return nil }
        let b = [UInt8](d)
        let head = String(decoding: d.prefix(1024), as: UTF8.self).lowercased()
        let name = url.lastPathComponent.lowercased()
        if b[0] == 0x25 && b[1] == 0x50 && b[2] == 0x44 && b[3] == 0x46 { return "pdf" }
        if b[0] == 0x50 && b[1] == 0x4B {
            if head.contains("application/epub+zip") || claimed == "epub" || name.hasSuffix(".epub") { return "epub" }
            if claimed == "docx" || name.hasSuffix(".docx") || head.contains("word/") { return "docx" }
            if name.hasSuffix(".fb2.zip") || claimed == "fb2" { return "fb2" }
            return "cbz"
        }
        if b.count > 68, String(decoding: b[60..<68], as: UTF8.self) == "BOOKMOBI" { return claimed == "azw3" ? "azw3" : "mobi" }
        if head.hasPrefix("at&tform") || name.hasSuffix(".djvu") { return "djvu" }
        if b[0] == 0x52 && b[1] == 0x61 && b[2] == 0x72 { return "cbr" }
        if b[0] == 0x37 && b[1] == 0x7A && b[2] == 0xBC && b[3] == 0xAF { return "cb7" }
        if b.count > 262, String(decoding: b[257..<262], as: UTF8.self) == "ustar" { return "cbt" }
        if head.contains("<fictionbook") { return "fb2" }
        if b[0] == 0xD0 && b[1] == 0xCF { return "doc" }
        let isHTML = head.contains("<html") || head.contains("<!doctype html")
        if claimed == "html" && isHTML { return "html" }
        if claimed == "txt" && !isHTML { return "txt" }
        if mime.hasPrefix("text/plain") && !isHTML { return "txt" }
        return nil
    }

    // MARK: Imports and direct links

    func importFile(_ url: URL) {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + "-" + url.lastPathComponent)
        do { try FileManager.default.copyItem(at: url, to: tmp) } catch { lastError = error.localizedDescription; return }
        // 1.4: a folder of images is a comic (Asabunko).
        if (try? tmp.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true {
            addFile(tmp, format: "folder", title: url.lastPathComponent, source: .imported, origin: "")
            return
        }
        let ext = Formats.format(forExtension: url.pathExtension)
        let fmt = Self.sniff(tmp, claimed: ext, mime: "") ?? (["txt", "html"].contains(ext) ? ext : nil)
        guard let fmt else { lastError = "Libra can't open this file type."; return }
        addFile(tmp, format: fmt, title: url.deletingPathExtension().lastPathComponent, source: .imported, origin: "")
    }

    /// "Add by link" and downloads the user starts in the built-in browser.
    func addByLink(_ url: URL, title: String? = nil, cookies: [HTTPCookie] = [], open: Bool = true, headers: [String: String] = [:]) async {
        let key = url.absoluteString
        if let have = books.first(where: { $0.origin == key }) { if open { self.open(have) }; return }
        downloads[key] = 0
        defer { downloads[key] = nil }
        do {
            let (tmp, mime) = try await fetch(url, key: key, cookies: cookies, headers: headers)
            let claimed = Formats.format(forMime: mime) ?? Formats.format(forExtension: url.pathExtension)
            guard let fmt = Self.sniff(tmp, claimed: claimed, mime: mime) else {
                lastError = "That link is a web page, not a book file. Open it in the browser and tap the site's own download link."
                return
            }
            if fmt == "doc" { lastError = "Old Word .doc files aren't supported; .docx is."; return }
            let name = title ?? url.deletingPathExtension().lastPathComponent.removingPercentEncoding ?? "Book"
            addFile(tmp, format: fmt, title: name, source: .web, origin: key, openAfter: open)
        } catch { lastError = "Download failed: \(error.localizedDescription)" }
    }

    /// 1.5: chapters of a novel from a plugin, saved as one HTML book and opened in Libra's reader at `chapter`.
    func addPluginChapters(html: String, title: String, author: String, origin: String, chapter: Int) {
        if let have = books.first(where: { $0.origin == origin }) { open(have, chapter: chapter); return }
        let id = "plugin-" + UUID().uuidString
        let name = TextTools.safeFileName(title) + "-" + String(id.suffix(6)) + ".html"
        let dest = booksDir.appendingPathComponent(name)
        do { try Data(html.utf8).write(to: dest, options: .atomic) } catch { lastError = error.localizedDescription; return }
        let b = LibraryBook(id: id, title: title, author: author, source: .web, format: "html", fileName: name,
                            language: TextTools.looksArabic(title) ? "ar" : "", origin: origin)
        books.insert(b, at: 0)
        save()
        open(b, chapter: chapter)
    }

    private func addFile(_ tmp: URL, format: String, title: String, source: BookSource, origin: String, openAfter: Bool = true) {
        let id = "local-" + UUID().uuidString
        let name = TextTools.safeFileName(title) + "-" + String(id.suffix(6)) + "." + format
        let dest = booksDir.appendingPathComponent(name)
        do { try FileManager.default.moveItem(at: tmp, to: dest) } catch { lastError = error.localizedDescription; return }
        let b = LibraryBook(id: id, title: title, author: "", source: source, format: format, fileName: name,
                            language: TextTools.looksArabic(title) ? "ar" : "", origin: origin)
        books.insert(b, at: 0)
        save()
        afterAdd(b)
        if openAfter { open(b) }
    }

    // MARK: Settings lists

    func addCatalog(_ u: URL) {
        if SourceRegistry.shared.blocked(u) { lastError = CatalogNet.Blocked().errorDescription; return }
        if !opdsCatalogs.contains(u) { opdsCatalogs.append(u); save() }
    }
    func removeCatalog(_ u: URL) { opdsCatalogs.removeAll { $0 == u }; save() }
    func addSite(_ s: WebLibrary) { if !userSites.contains(where: { $0.url == s.url }) { userSites.append(s); save() } }
    func removeSite(_ s: WebLibrary) { userSites.removeAll { $0.url == s.url }; save() }
    var allSites: [WebLibrary] { WebLibraries.builtIn + userSites }
}

/// Wikisource pages through the MediaWiki parse API. An index page (like the Arabic Bible) is assembled from its linked books.
enum Wikisource {
    static func parse(_ title: String, host: String) async throws -> String {
        let u = Net.url("https://\(host).wikisource.org/w/api.php", ["action": "parse", "page": title, "prop": "text", "format": "json",
                                                                    "formatversion": "2", "redirects": "1", "disableeditsection": "1"])
        guard let o = try await Net.json(u) as? [String: Any], let p = o["parse"] as? [String: Any], let t = p["text"] as? String else {
            throw URLError(.cannotParseResponse)
        }
        return t.replacingOccurrences(of: "(?is)<div id=\"toc\".*?</ul>\\s*</div>", with: "", options: .regularExpression)
    }

    static func build(title: String, arabic: Bool, progress: @escaping (Double) -> Void) async throws -> URL {
        try await build(title: title, host: arabic ? "ar" : "en", progress: progress)
    }

    static func build(title: String, host: String, progress: @escaping (Double) -> Void) async throws -> URL {
        let arabic = host == "ar"
        let main = try await parse(title, host: host)
        var body = "<h1>\(TextTools.escape(title))</h1>" + main
        let plain = TextTools.plain(main)
        var links: [String] = []
        for href in Formats.matches(main, "href=\"/wiki/([^\"#?]+)\"", group: 1) {
            let t = (href.removingPercentEncoding ?? href).replacingOccurrences(of: "_", with: " ")
            if t.contains(":") || t == title || links.contains(t) { continue }
            links.append(t)
        }
        if plain.count < 6000 && links.count >= 3 {
            let list = Array(links.prefix(120))
            var parts = [String](repeating: "", count: list.count)
            var done = 0
            try await withThrowingTaskGroup(of: (Int, String).self) { g in
                var next = 0
                while next < min(4, list.count) {
                    let i = next; next += 1
                    g.addTask { (i, (try? await parse(list[i], host: host)) ?? "") }
                }
                while let (i, html) = try await g.next() {
                    parts[i] = html; done += 1; progress(Double(done) / Double(list.count))
                    if next < list.count {
                        let j = next; next += 1
                        g.addTask { (j, (try? await parse(list[j], host: host)) ?? "") }
                    }
                }
            }
            body = "<h1>\(TextTools.escape(title))</h1><div>\(main)</div>" + zip(list, parts).filter { !$0.1.isEmpty }
                .map { "<h1>\(TextTools.escape($0.0))</h1>\n\($0.1)" }.joined(separator: "\n")
        }
        let html = Formats.page(body, title: title, rtl: arabic)
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".html")
        try html.write(to: tmp, atomically: true, encoding: .utf8)
        return tmp
    }
}
