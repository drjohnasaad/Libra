import Foundation
import PDFKit
#if canImport(FoundationModels)
import FoundationModels
#endif

/// "Deep mine": a full-text index of every downloaded book, search inside one book or the whole library,
/// chapter extraction, and on-device summaries / answers.
enum DeepMine {
    struct Unit: Codable { var title: String; var text: String }
    struct Hit: Identifiable, Hashable {
        let id = UUID()
        let bookID: String
        let bookTitle: String
        let chapter: Int
        let chapterTitle: String
        let snippet: String
    }

    private static var cache: [String: [Unit]] = [:]
    private static let lock = NSLock()

    static func indexURL(_ id: String, root: URL) -> URL {
        root.appendingPathComponent((id.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? id) + ".json")
    }

    static func buildIndex(bookID: String, doc: BookDocument, dir: URL, file: URL, indexRoot: URL) {
        let url = indexURL(bookID, root: indexRoot)
        if FileManager.default.fileExists(atPath: url.path) { return }
        var units: [Unit] = []
        switch doc.kind {
        case "flow":
            for c in doc.chapters {
                let html = (try? String(contentsOf: dir.appendingPathComponent(c.path), encoding: .utf8))
                    ?? (try? Data(contentsOf: dir.appendingPathComponent(c.path))).map { Formats.decode($0) } ?? ""
                units.append(Unit(title: c.title, text: TextTools.plain(html)))
            }
        case "pdf":
            if let pdf = PDFDocument(url: file) {
                for i in 0..<pdf.pageCount { units.append(Unit(title: "Page \(i + 1)", text: pdf.page(at: i)?.string ?? "")) }
            }
        default: break
        }
        if let d = try? JSONEncoder().encode(units) { try? d.write(to: url) }
        lock.lock(); cache[bookID] = units; lock.unlock()
    }

    static func units(_ bookID: String, indexRoot: URL) -> [Unit] {
        lock.lock(); let c = cache[bookID]; lock.unlock()
        if let c { return c }
        guard let d = try? Data(contentsOf: indexURL(bookID, root: indexRoot)), let u = try? JSONDecoder().decode([Unit].self, from: d) else { return [] }
        lock.lock(); cache[bookID] = u; lock.unlock()
        return u
    }

    @MainActor static func removeIndex(_ b: LibraryBook) {
        try? FileManager.default.removeItem(at: indexURL(b.id, root: LibraryStore.shared.indexRoot))
        lock.lock(); cache[b.id] = nil; lock.unlock()
    }

    /// Every passage containing all query words (Arabic-normalized), with a snippet. Searches one book or many.
    static func search(_ query: String, books: [LibraryBook], indexRoot: URL, limit: Int = 300) -> [Hit] {
        let terms = Matching.key(query).split(separator: " ").map(String.init).filter { !$0.isEmpty }
        guard let first = terms.first else { return [] }
        var hits: [Hit] = []
        for b in books {
            for (i, u) in units(b.id, indexRoot: indexRoot).enumerated() {
                let norm = TextTools.normalize(u.text)
                guard terms.allSatisfy({ norm.contains($0) }) else { continue }
                var searchRange = norm.startIndex..<norm.endIndex
                var perUnit = 0
                while let r = norm.range(of: first, range: searchRange), perUnit < 5 {
                    let pos = norm.distance(from: norm.startIndex, to: r.lowerBound)
                    let ratio = Double(u.text.count) / Double(max(norm.count, 1))
                    let approx = min(u.text.count - 1, max(0, Int(Double(pos) * ratio)))
                    let s = u.text.index(u.text.startIndex, offsetBy: max(0, approx - 90))
                    let e = u.text.index(u.text.startIndex, offsetBy: min(u.text.count, approx + 130))
                    let snip = String(u.text[s..<e]).replacingOccurrences(of: "\n", with: " ")
                    hits.append(Hit(bookID: b.id, bookTitle: b.title, chapter: i, chapterTitle: u.title, snippet: "…" + snip + "…"))
                    perUnit += 1
                    searchRange = r.upperBound..<norm.endIndex
                    if hits.count >= limit { return hits }
                }
            }
        }
        return hits
    }

    // MARK: Extractive fallback

    static func sentences(_ text: String) -> [String] {
        var out: [String] = []
        text.enumerateSubstrings(in: text.startIndex..<text.endIndex, options: .bySentences) { s, _, _, _ in
            if let s = s?.trimmingCharacters(in: .whitespacesAndNewlines), s.count > 25 { out.append(s) }
        }
        if out.count < 3 { out = text.components(separatedBy: CharacterSet(charactersIn: ".!?؟\n")).map { $0.trimmingCharacters(in: .whitespaces) }.filter { $0.count > 25 } }
        return out
    }

    /// The most representative sentences (word-frequency scoring), kept in reading order.
    static func extractiveSummary(_ text: String, count: Int = 6) -> String {
        let ss = sentences(text)
        guard ss.count > count else { return ss.joined(separator: " ") }
        var freq: [String: Int] = [:]
        for s in ss { for w in Matching.tokens(s) where w.count > 3 { freq[w, default: 0] += 1 } }
        let scored = ss.enumerated().map { i, s -> (Int, Double) in
            let ws = Matching.tokens(s)
            let score = ws.reduce(0.0) { $0 + Double(freq[$1] ?? 0) } / Double(max(ws.count, 4)) + (i == 0 ? 1 : 0)
            return (i, score)
        }
        let top = scored.sorted { $0.1 > $1.1 }.prefix(count).map(\.0).sorted()
        return top.map { "• " + ss[$0] }.joined(separator: "\n")
    }

    /// Best-matching passages for a question.
    static func passages(for question: String, units: [Unit], count: Int = 4) -> [(Int, String)] {
        let q = Matching.tokens(question)
        var scored: [(Int, String, Double)] = []
        for (i, u) in units.enumerated() {
            for p in u.text.components(separatedBy: "\n\n") where p.count > 40 {
                let s = Double(Matching.tokens(p).intersection(q).count)
                if s > 0 { scored.append((i, p, s / sqrt(Double(p.count) / 400 + 1))) }
            }
        }
        return scored.sorted { $0.2 > $1.2 }.prefix(count).map { ($0.0, String($0.1.prefix(700))) }
    }
}

/// On-device language model: Apple Foundation Models on iOS 26 (Apple Intelligence iPhones). Weak-linked; everywhere else
/// Libra falls back to extractive summaries and passage search.
enum OnDeviceAI {
    static var available: Bool {
        #if canImport(FoundationModels)
        if #available(iOS 26.0, *) {
            if case .available = SystemLanguageModel.default.availability { return true }
        }
        #endif
        return false
    }

    static var statusText: String {
        available ? "Apple Intelligence (on device)" : "Extractive mode: summaries and answers come from the book's own sentences. Apple Intelligence (iOS 26, iPhone 15 Pro or newer) writes them instead when available."
    }

    static func respond(instructions: String, prompt: String) async throws -> String {
        #if canImport(FoundationModels)
        if #available(iOS 26.0, *) {
            let session = LanguageModelSession(instructions: instructions)
            let r = try await session.respond(to: prompt)
            return r.content
        }
        #endif
        throw CocoaError(.featureUnsupported)
    }

    static func summarize(_ text: String, title: String) async -> String {
        let arabic = TextTools.looksArabic(String(text.prefix(2000)))
        if available {
            let clipped = String(text.prefix(7000))
            let ins = arabic ? "لخّص النص التالي بالعربية في نقاط قصيرة دقيقة. لا تضف معلومات من خارج النص."
                             : "Summarize the following book chapter in 5-8 short, accurate bullet points. Use only the text given."
            if let r = try? await respond(instructions: ins, prompt: "\(title)\n\n\(clipped)") { return r }
        }
        return DeepMine.extractiveSummary(text)
    }

    static func answer(_ question: String, units: [DeepMine.Unit], title: String) async -> String {
        let ps = DeepMine.passages(for: question, units: units, count: 5)
        if ps.isEmpty { return TextTools.looksArabic(question) ? "لم أجد في الكتاب ما يجيب عن هذا السؤال." : "I couldn't find anything in this book about that." }
        let context = ps.map { "[\(units[$0.0].title)] \($0.1)" }.joined(separator: "\n\n")
        if available {
            let ins = "You answer questions about the book “\(title)” using only the excerpts provided. Name the chapter in brackets. If the excerpts don't answer it, say so. Answer in the language of the question."
            if let r = try? await respond(instructions: ins, prompt: "Excerpts:\n\(String(context.prefix(7000)))\n\nQuestion: \(question)") { return r }
        }
        return (TextTools.looksArabic(question) ? "أقرب المقاطع في الكتاب:\n\n" : "Closest passages in the book:\n\n") + ps.map { "[\(units[$0.0].title)] \($0.1)" }.joined(separator: "\n\n")
    }
}
