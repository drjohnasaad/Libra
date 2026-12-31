import SwiftUI
import UIKit
#if canImport(Translation)
import Translation
#endif

// MARK: - 1.3 Define & Translate: translation, part of speech, definitions, examples, origin (etymology) and same-language meanings.
// Sources (free, legal): Wiktionary (CC BY-SA, en REST definitions + TextExtracts; ar.wiktionary for Arabic→Arabic),
// the iPhone's own dictionary (UIReferenceLibraryViewController) and Apple Translation on device. Results are cached on the phone.

struct WordSense: Codable, Hashable { var text: String; var examples: [String] = [] }
struct WordEntry: Codable, Hashable { var pos: String; var language: String; var senses: [WordSense] }

struct WordResult: Codable {
    var word: String
    var isArabic: Bool
    var entries: [WordEntry] = []          // en.wiktionary (English glosses; for an English word this is the English→English meaning)
    var etymology: String = ""             // en.wiktionary "Etymology"
    var pronunciation: String = ""
    var arabicHeader: String = ""          // ar.wiktionary first line (e.g. "الكِتَاب اسْم. مُفْرَد مُذَكَّر. الجمع كُتُب.")
    var arabicMeanings: [String] = []      // ar.wiktionary المعاني (Arabic→Arabic)
    var arabicOrigin: String = ""          // الأصل
    var arabicRoot: String = ""            // الجذر
    var enTitle: String?
    var arTitle: String?
    var offline = false
    var hasAnything: Bool { !entries.isEmpty || !etymology.isEmpty || !arabicMeanings.isEmpty || !arabicOrigin.isEmpty }
}

enum WordLookup {
    static let ua = "Libra/1.3 (https://github.com/drjohnasaad/Libra; free e-book reader)"
    static var cacheDir: URL {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("WordLookup")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    /// The word or short phrase to look up (punctuation and quotes trimmed).
    static func clean(_ s: String) -> String {
        let trimmed = s.trimmingCharacters(in: .whitespacesAndNewlines.union(.punctuationCharacters).union(CharacterSet(charactersIn: "«»“”‘’\"'()[]{}<>،؛؟")))
        return String(trimmed.split(whereSeparator: { $0.isWhitespace || $0.isNewline }).prefix(4).joined(separator: " "))
    }
    static func stripDiacritics(_ s: String) -> String { s.replacingOccurrences(of: "[\\u064B-\\u0652\\u0640\\u0670]", with: "", options: .regularExpression) }
    static func isWordLike(_ s: String) -> Bool { let c = clean(s); return !c.isEmpty && c.split(separator: " ").count <= 4 && c.count <= 60 }

    private static func cacheURL(_ w: String) -> URL {
        var h: UInt64 = 5381
        for b in w.utf8 { h = (h &* 33) ^ UInt64(b) }
        return cacheDir.appendingPathComponent(String(h, radix: 36) + ".json")
    }

    static func lookup(_ raw: String) async -> WordResult {
        let w = clean(raw)
        let arabic = TextTools.looksArabic(w)
        if let d = try? Data(contentsOf: cacheURL(w)), let r = try? JSONDecoder().decode(WordResult.self, from: d), r.hasAnything { return r }
        var r = WordResult(word: w, isArabic: arabic)
        var networkFailed = 0
        // 1) en.wiktionary structured definitions (try as typed, then lower-case).
        let enTitles = arabic ? [w, stripDiacritics(w)] : [w, w.lowercased()]
        var tried = Set<String>()
        for t in enTitles where tried.insert(t).inserted {
            switch await enDefinitions(t, arabic: arabic) {
            case .ok(let e): if !e.isEmpty { r.entries = e; r.enTitle = t }
            case .offline: networkFailed += 1
            case .missing: break
            }
            if !r.entries.isEmpty { break }
        }
        // 2) Etymology and pronunciation from the en.wiktionary page text.
        if let t = r.enTitle ?? (arabic ? nil : w.lowercased()) {
            if let x = await extract(host: "en.wiktionary.org", title: t) {
                let block = languageBlock(x, names: arabic ? ["Arabic"] : ["English"]) ?? languageBlock(x, names: nil) ?? x
                r.etymology = section(block, starting: "Etymology")
                r.pronunciation = section(block, starting: "Pronunciation").split(separator: "\n").first(where: { $0.contains("IPA") || $0.contains("/") }).map(String.init) ?? ""
            }
        }
        // 3) Arabic → Arabic from ar.wiktionary (with diacritics found through search when needed).
        if arabic {
            var candidates = [w]
            if w.hasPrefix("ال") && w.count > 3 { candidates.append(String(w.dropFirst(2))) }
            outer: for c in candidates {
                for title in await arTitles(c) {
                    guard let x = await extract(host: "ar.wiktionary.org", title: title) else { networkFailed += 1; continue }
                    guard let block = languageBlock(x, names: ["عربية", "العربية"]) else { continue }
                    let meanings = section(block, starting: "المعاني").split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                    if meanings.isEmpty { continue }
                    if let first = meanings.first, first.contains("اسم") || first.contains("فعل") || first.contains("صفة") || first.contains("حرف") || first.contains("الجمع") {
                        r.arabicHeader = first; r.arabicMeanings = Array(meanings.dropFirst().prefix(30))
                    } else { r.arabicMeanings = Array(meanings.prefix(30)) }
                    r.arabicOrigin = section(block, starting: "الأصل")
                    r.arabicRoot = section(block, starting: "الجذر")
                    r.arTitle = title
                    break outer
                }
            }
        }
        r.offline = !r.hasAnything && networkFailed > 0
        if r.hasAnything, let d = try? JSONEncoder().encode(r) { try? d.write(to: cacheURL(w)) }
        return r
    }

    enum Fetch { case ok([WordEntry]), offline, missing }

    private static func get(_ url: URL) async -> (Data?, Bool) {
        var req = URLRequest(url: url, timeoutInterval: 12)
        req.setValue(ua, forHTTPHeaderField: "User-Agent")
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        do {
            let (d, resp) = try await URLSession.shared.data(for: req)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            return ((200..<300).contains(code) ? d : nil, false)
        } catch {
            let offline = (error as? URLError).map { [.notConnectedToInternet, .networkConnectionLost, .timedOut, .cannotFindHost, .dataNotAllowed].contains($0.code) } ?? false
            return (nil, offline)
        }
    }

    static func enDefinitions(_ word: String, arabic: Bool) async -> Fetch {
        guard let e = word.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/?#"))),
              let url = URL(string: "https://en.wiktionary.org/api/rest_v1/page/definition/\(e)?redirect=true") else { return .missing }
        let (d, offline) = await get(url)
        if offline { return .offline }
        guard let d, let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return .missing }
        let order = arabic ? ["ar", "arz", "apc", "acm"] : ["en"] + obj.keys.filter { $0 != "en" }.sorted()
        var out: [WordEntry] = []
        for k in order {
            guard let list = obj[k] as? [[String: Any]] else { continue }
            for item in list {
                let pos = item["partOfSpeech"] as? String ?? ""
                let lang = item["language"] as? String ?? k
                let defs = (item["definitions"] as? [[String: Any]] ?? []).compactMap { d -> WordSense? in
                    let t = plain(d["definition"] as? String ?? "")
                    guard !t.isEmpty else { return nil }
                    let ex = (d["examples"] as? [String] ?? []).map(plain).filter { !$0.isEmpty }.prefix(2)
                    return WordSense(text: t, examples: Array(ex))
                }
                if !defs.isEmpty { out.append(WordEntry(pos: pos, language: lang, senses: Array(defs.prefix(8)))) }
            }
            if !out.isEmpty && (arabic || k == "en") { break }
            if out.count >= 3 { break }
        }
        return .ok(out)
    }

    /// Plain text of a whole Wiktionary page (TextExtracts).
    static func extract(host: String, title: String) async -> String? {
        var c = URLComponents(string: "https://\(host)/w/api.php")!
        c.queryItems = [.init(name: "action", value: "query"), .init(name: "prop", value: "extracts"), .init(name: "explaintext", value: "1"),
                        .init(name: "redirects", value: "1"), .init(name: "format", value: "json"), .init(name: "formatversion", value: "2"), .init(name: "titles", value: title)]
        guard let u = c.url else { return nil }
        let (d, _) = await get(u)
        guard let d, let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let pages = (o["query"] as? [String: Any])?["pages"] as? [[String: Any]], let x = pages.first?["extract"] as? String, x.count > 20 else { return nil }
        return x
    }

    /// Arabic titles to try: as typed, then search results whose letters match without diacritics.
    static func arTitles(_ w: String) async -> [String] {
        var out = [w]
        var c = URLComponents(string: "https://ar.wiktionary.org/w/api.php")!
        c.queryItems = [.init(name: "action", value: "query"), .init(name: "list", value: "search"), .init(name: "srsearch", value: w),
                        .init(name: "srlimit", value: "6"), .init(name: "format", value: "json")]
        if let u = c.url {
            let (d, _) = await get(u)
            if let d, let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any], let s = (o["query"] as? [String: Any])?["search"] as? [[String: Any]] {
                let base = stripDiacritics(w)
                let titles = s.compactMap { $0["title"] as? String }
                out += titles.filter { stripDiacritics($0) == base && $0 != w }
                if out.count == 1, let f = titles.first { out.append(f) }
            }
        }
        return out
    }

    /// The part of the page for one language ("== English ==" … next "== X ==").
    static func languageBlock(_ text: String, names: [String]?) -> String? {
        let lines = text.components(separatedBy: "\n")
        var start: Int?
        for (i, l) in lines.enumerated() {
            let t = l.trimmingCharacters(in: .whitespaces)
            guard t.hasPrefix("== "), t.hasSuffix(" =="), !t.hasPrefix("===") else { continue }
            if start != nil { return lines[start!..<i].joined(separator: "\n") }
            let name = t.trimmingCharacters(in: CharacterSet(charactersIn: "= "))
            if names == nil || names!.contains(name) { start = i + 1 }
        }
        return start.map { lines[$0...].joined(separator: "\n") }
    }

    /// Text under the first heading that starts with `starting` (any level), up to the next heading.
    static func section(_ block: String, starting: String) -> String {
        let lines = block.components(separatedBy: "\n")
        var out: [String] = []
        var inside = false
        for l in lines {
            let t = l.trimmingCharacters(in: .whitespaces)
            if t.hasPrefix("==") && t.hasSuffix("==") {
                if inside { break }
                if t.trimmingCharacters(in: CharacterSet(charactersIn: "= ")).hasPrefix(starting) { inside = true }
                continue
            }
            if inside && !t.isEmpty { out.append(t) }
        }
        return out.joined(separator: "\n")
    }

    static func plain(_ html: String) -> String {
        TextTools.decodeEntities(html.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression))
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
    }
}

// MARK: - The sheet

struct WordLookupSheet: View {
    let text: String
    @Environment(\.dismiss) var dismiss
    @State private var result: WordResult?
    @State private var target = "ar"
    @State private var popoverText: String?
    @State private var showDictionary = false

    var word: String { WordLookup.clean(text) }
    var arabic: Bool { TextTools.looksArabic(word) }
    var hasSystemDictionary: Bool { UIReferenceLibraryViewController.dictionaryHasDefinition(forTerm: word) }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: arabic ? .trailing : .leading, spacing: 4) {
                        Text(word).font(.system(size: 30, weight: .bold, design: .serif)).textSelection(.enabled)
                        if let p = result?.pronunciation, !p.isEmpty { Text(p).font(.caption).foregroundColor(.white.opacity(0.6)) }
                    }.frame(maxWidth: .infinity, alignment: arabic ? .trailing : .leading)

                    translationCard

                    if hasSystemDictionary {
                        Button { showDictionary = true } label: {
                            Label("Dictionary on this iPhone", systemImage: "book.closed").frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12).background(RoundedRectangle(cornerRadius: 12).fill(Color.white.opacity(0.08)))
                        }.buttonStyle(.plain)
                    }

                    if let r = result {
                        if r.offline {
                            Label("No internet connection. Definitions and word origins come from Wiktionary online; the iPhone dictionary and on-device translation still work.", systemImage: "wifi.slash")
                                .font(.callout).foregroundColor(.white.opacity(0.75))
                        } else if !r.hasAnything {
                            Text("No dictionary entry found for “\(word)”. Try the base form of the word (without prefixes or endings).").font(.callout).foregroundColor(.white.opacity(0.7))
                        }
                        if !r.arabicMeanings.isEmpty { arabicCard(r) }
                        ForEach(Array(r.entries.enumerated()), id: \.offset) { _, e in entryCard(e, english: !r.isArabic) }
                        if !r.etymology.isEmpty { card(title: "Origin · الأصل", icon: "clock.arrow.circlepath") { Text(r.etymology).font(.callout) } }
                        sources(r)
                    } else {
                        HStack(spacing: 10) { ProgressView().tint(.white); Text("Looking up meaning, origin and examples…").foregroundColor(.white.opacity(0.7)) }
                    }
                }
                .padding(20).foregroundColor(.white)
            }
            .background(Color(white: 0.09).ignoresSafeArea())
            .navigationTitle("Define & Translate").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .navigationViewStyle(.stack)
        .sheet(isPresented: $showDictionary) { SystemDictionaryView(term: word).ignoresSafeArea() }
        .modifier(TranslateModifier(text: $popoverText))
        .task {
            target = arabic ? "en" : "ar"
            let w = text
            result = await WordLookup.lookup(w)
        }
    }

    @ViewBuilder var translationCard: some View {
        card(title: "Translation · ترجمة", icon: "character.bubble") {
            VStack(alignment: .leading, spacing: 10) {
                Picker("To", selection: $target) { Text("English").tag("en"); Text("العربية").tag("ar") }.pickerStyle(.segmented)
                if (target == "ar") == arabic {
                    Text(arabic ? "Same language: the Arabic meanings are below." : "Same language: the English meanings are below.").font(.callout).foregroundColor(.white.opacity(0.7))
                } else {
                    inlineTranslation
                }
            }
        }
    }

    @ViewBuilder var inlineTranslation: some View {
        #if canImport(Translation)
        if #available(iOS 18.0, *) {
            InlineTranslation(text: word, target: target).id(target)
        } else if Translate.available {
            Button { popoverText = word } label: { Label("Translate with Apple Translate", systemImage: "character.bubble") }
        } else {
            Text("Translation needs iOS 17.4 or later; use Look Up in the text menu.").font(.caption).foregroundColor(.white.opacity(0.6))
        }
        #else
        Text("Use Look Up in the text menu to translate.").font(.caption).foregroundColor(.white.opacity(0.6))
        #endif
    }

    func arabicCard(_ r: WordResult) -> some View {
        card(title: "المعنى · Arabic dictionary", icon: "text.book.closed") {
            VStack(alignment: .trailing, spacing: 8) {
                if !r.arabicHeader.isEmpty { Text(r.arabicHeader).font(.callout.weight(.semibold)).foregroundColor(.white.opacity(0.85)) }
                ForEach(Array(r.arabicMeanings.enumerated()), id: \.offset) { i, m in
                    Text(m).font(.body).multilineTextAlignment(.trailing).frame(maxWidth: .infinity, alignment: .trailing)
                }
                if !r.arabicOrigin.isEmpty { Text("الأصل: " + r.arabicOrigin).font(.callout).foregroundColor(.white.opacity(0.8)).multilineTextAlignment(.trailing) }
                if !r.arabicRoot.isEmpty { Text("الجذر: " + r.arabicRoot).font(.callout).foregroundColor(.white.opacity(0.8)) }
            }
            .frame(maxWidth: .infinity, alignment: .trailing)
            .environment(\.layoutDirection, .rightToLeft)
        }
    }

    func entryCard(_ e: WordEntry, english: Bool) -> some View {
        card(title: e.pos.isEmpty ? e.language : "\(e.pos) · \(e.language)", icon: "list.number") {
            VStack(alignment: .leading, spacing: 10) {
                ForEach(Array(e.senses.enumerated()), id: \.offset) { i, s in
                    VStack(alignment: .leading, spacing: 4) {
                        Text("\(i + 1). \(s.text)").font(.body)
                        ForEach(s.examples, id: \.self) { ex in Text("“\(ex)”").font(.callout.italic()).foregroundColor(.white.opacity(0.7)) }
                    }
                }
            }
        }
    }

    func sources(_ r: WordResult) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if let t = r.enTitle, let u = URL(string: "https://en.wiktionary.org/wiki/" + (t.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? t)) {
                Link("Wiktionary: \(t)", destination: u)
            }
            if let t = r.arTitle, let u = URL(string: "https://ar.wiktionary.org/wiki/" + (t.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? t)) {
                Link("ويكاموس: \(t)", destination: u)
            }
            if r.hasAnything { Text("Definitions from Wiktionary (CC BY-SA 4.0). Saved on this iPhone for next time.").font(.caption2).foregroundColor(.white.opacity(0.5)) }
        }.font(.caption).tint(.white)
    }

    func card<C: View>(title: String, icon: String, @ViewBuilder _ c: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(title, systemImage: icon).font(.subheadline.weight(.semibold)).foregroundColor(.white.opacity(0.7))
            c()
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 14).fill(Color.white.opacity(0.07)))
    }
}

#if canImport(Translation)
@available(iOS 18.0, *)
struct InlineTranslation: View {
    let text: String
    let target: String
    @State private var config: TranslationSession.Configuration?
    @State private var output: String?
    @State private var failed = false
    var body: some View {
        Group {
            if let output { Text(output).font(.title3.weight(.semibold)).textSelection(.enabled) }
            else if failed { Text("Translation isn't available for this word right now.").font(.callout).foregroundColor(.white.opacity(0.6)) }
            else { HStack(spacing: 8) { ProgressView().tint(.white); Text("Translating on this iPhone…").font(.callout).foregroundColor(.white.opacity(0.7)) } }
        }
        .frame(maxWidth: .infinity, alignment: target == "ar" ? .trailing : .leading)
        .translationTask(config) { session in
            do {
                let r = try await session.translate(text)
                await MainActor.run { output = r.targetText }
            } catch {
                await MainActor.run { failed = true }
            }
        }
        .onAppear { config = TranslationSession.Configuration(source: nil, target: Locale.Language(identifier: target)) }
    }
}
#endif

struct SystemDictionaryView: UIViewControllerRepresentable {
    let term: String
    func makeUIViewController(context: Context) -> UIReferenceLibraryViewController { UIReferenceLibraryViewController(term: term) }
    func updateUIViewController(_ vc: UIReferenceLibraryViewController, context: Context) {}
}
