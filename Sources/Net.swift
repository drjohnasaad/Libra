import Foundation

enum Net {
    static let session: URLSession = {
        let c = URLSessionConfiguration.default
        c.timeoutIntervalForRequest = 25
        c.httpAdditionalHeaders = ["User-Agent": "Libra/1.0 (iOS e-book reader; free legal catalogs)"]
        return URLSession(configuration: c)
    }()

    static func data(_ url: URL) async throws -> Data {
        let (d, r) = try await session.data(from: url)
        if let h = r as? HTTPURLResponse, !(200..<300).contains(h.statusCode) { throw URLError(.badServerResponse) }
        return d
    }

    static func json(_ url: URL) async throws -> Any {
        try JSONSerialization.jsonObject(with: try await data(url))
    }

    static func text(_ url: URL) async throws -> String {
        let d = try await data(url)
        return String(data: d, encoding: .utf8) ?? String(decoding: d, as: UTF8.self)
    }

    static func url(_ base: String, _ query: [String: String]) -> URL {
        var c = URLComponents(string: base)!
        c.queryItems = query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
        return c.url!
    }
}

/// Small Atom / OPDS parser (Standard Ebooks feed, Project Gutenberg OPDS, user-added OPDS catalogs).
final class AtomParser: NSObject, XMLParserDelegate {
    struct Link { var href: String; var rel: String; var type: String; var title: String }
    struct Entry {
        var id = "", title = "", author = "", summary = "", language = "", rights = ""
        var links: [Link] = []
        var categories: [String] = []
        var thumbnail: String?
    }
    private(set) var entries: [Entry] = []
    private(set) var feedLinks: [Link] = []
    private var cur: Entry?
    private var text = ""
    private var inAuthor = false

    static func parse(_ data: Data) -> AtomParser {
        let p = AtomParser()
        let x = XMLParser(data: data)
        x.delegate = p
        x.parse()
        return p
    }

    func parser(_ parser: XMLParser, didStartElement name: String, namespaceURI: String?, qualifiedName q: String?, attributes a: [String: String] = [:]) {
        text = ""
        let local = name.split(separator: ":").last.map(String.init) ?? name
        switch local {
        case "entry": cur = Entry()
        case "author": inAuthor = true
        case "link":
            let l = Link(href: a["href"] ?? "", rel: a["rel"] ?? "", type: a["type"] ?? "", title: a["title"] ?? "")
            if cur != nil { cur?.links.append(l) } else { feedLinks.append(l) }
        case "category": if let t = a["label"] ?? a["term"] { cur?.categories.append(t) }
        case "thumbnail": if let u = a["url"] { cur?.thumbnail = u }
        default: break
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) { text += string }

    func parser(_ parser: XMLParser, didEndElement name: String, namespaceURI: String?, qualifiedName q: String?) {
        let local = name.split(separator: ":").last.map(String.init) ?? name
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard cur != nil else { return }
        switch local {
        case "entry": if let e = cur { entries.append(e) }; cur = nil
        case "author": inAuthor = false
        case "name": if inAuthor && (cur?.author.isEmpty ?? false) { cur?.author = t }
        case "title": if !inAuthor { cur?.title = t }
        case "id": cur?.id = t
        case "summary", "content": if cur?.summary.isEmpty ?? false { cur?.summary = TextTools.plain(t) }
        case "language": cur?.language = t
        case "rights": cur?.rights = t
        default: break
        }
        text = ""
    }
}
