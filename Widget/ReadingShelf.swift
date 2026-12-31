// Ported from Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko), Shared/ReadingShelf.swift.
// Copyright (C) 2026 Stiven Gjekaj. Modifications for Libra copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import Foundation

/// The books of Continue reading that the widget shows. The app writes them into the App Group,
/// and the widget reads them. With no App Group (some sideload signers), the shelf is empty.
struct ReadingShelf: Codable, Equatable {
    struct Item: Codable, Equatable, Identifiable {
        var id: String
        var title: String
        /// "Page 3" or "40% read".
        var place: String
        var progress: Double
        /// The file name of the small cover in the folder of the shelf.
        var cover: String?
    }

    var items: [Item] = []

    static let group = "group.com.johnsaad.libra"
    static let widgetKind = "ContinueReading"

    static var folder: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("ReadingShelf", isDirectory: true)
    }

    static func load() -> ReadingShelf {
        guard let file = folder?.appendingPathComponent("shelf.json"), let data = try? Data(contentsOf: file),
              let shelf = try? JSONDecoder().decode(ReadingShelf.self, from: data) else { return ReadingShelf() }
        return shelf
    }

    func save() throws {
        guard let folder = Self.folder else { return }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try JSONEncoder().encode(self).write(to: folder.appendingPathComponent("shelf.json"), options: .atomic)
    }

    static func coverName(_ id: String) -> String {
        let safe = id.unicodeScalars.map { CharacterSet.alphanumerics.contains($0) ? String($0) : "_" }.joined()
        return String(safe.suffix(60)) + ".jpg"
    }

    /// The link that opens a book in the app: libra://open?id=…
    static func link(to id: String) -> URL {
        var c = URLComponents()
        c.scheme = "libra"; c.host = "open"; c.queryItems = [URLQueryItem(name: "id", value: id)]
        return c.url ?? URL(string: "libra://open")!
    }

    /// The book of a link, or nil for another URL.
    static func book(in url: URL) -> String? {
        guard url.scheme == "libra", url.host == "open" else { return nil }
        return URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "id" }?.value
    }
}
