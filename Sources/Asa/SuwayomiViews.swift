// Suwayomi client screens for Libra 1.4. The server code (LibraCore/Suwayomi.swift) is ported from Asabunko by
// Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko); these screens follow Asabunko's OnlineSourceScreen and
// OnlineSeriesScreen. Copyright (C) 2026 Stiven Gjekaj; modifications copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import LibraCore
import Security
import SwiftUI

/// The user's own Suwayomi server: its address, the user name, and the password in the Keychain.
@MainActor
final class SuwayomiSettings: ObservableObject {
    static let shared = SuwayomiSettings()
    @Published var urlText: String { didSet { UserDefaults.standard.set(urlText, forKey: "suwayomi.url") } }
    @Published var user: String { didSet { UserDefaults.standard.set(user, forKey: "suwayomi.user") } }
    @Published var showAdult: Bool { didSet { UserDefaults.standard.set(showAdult, forKey: "suwayomi.adult") } }

    init() {
        urlText = UserDefaults.standard.string(forKey: "suwayomi.url") ?? ""
        user = UserDefaults.standard.string(forKey: "suwayomi.user") ?? ""
        showAdult = UserDefaults.standard.bool(forKey: "suwayomi.adult")
    }

    var url: URL? {
        let t = urlText.trimmingCharacters(in: .whitespaces)
        guard !t.isEmpty, let u = URL(string: t.contains("://") ? t : "http://" + t), u.host != nil else { return nil }
        return u
    }

    var password: String {
        get { Keychain.read("suwayomi.password") ?? "" }
        set { Keychain.write("suwayomi.password", newValue); objectWillChange.send() }
    }

    nonisolated static func authorize(_ request: URLRequest, user: String, password: String) -> URLRequest {
        guard !user.isEmpty else { return request }
        var r = request
        r.setValue("Basic " + Data("\(user):\(password)".utf8).base64EncodedString(), forHTTPHeaderField: "Authorization")
        return r
    }

    /// The server, with the sign-in added to each call. Nil when no address is set or the address is blocked.
    func server() -> SuwayomiServer? {
        guard let url, !SourceRegistry.shared.blocked(url) else { return nil }
        let user = self.user, password = self.password
        return SuwayomiServer(base: url) { request in
            let r = SuwayomiSettings.authorize(request, user: user, password: password)
            let (data, response) = try await Net.session.data(for: r)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            return (data, http)
        }
    }

    func source(_ info: SourceInfo) -> SuwayomiSource? {
        guard let server = server() else { return nil }
        let user = self.user, password = self.password
        return SuwayomiSource(info: info, server: server) { SuwayomiSettings.authorize($0, user: user, password: password) }
    }

    /// The last chapter and page that the user read in a series, on this device.
    func progress(_ series: String) -> (chapter: String, page: Int)? {
        guard let d = UserDefaults.standard.dictionary(forKey: "suwayomi.progress")?[series] as? [String: Any],
              let c = d["c"] as? String else { return nil }
        return (c, d["p"] as? Int ?? 0)
    }

    func setProgress(_ series: String, chapter: String, page: Int) {
        var all = UserDefaults.standard.dictionary(forKey: "suwayomi.progress") ?? [:]
        all[series] = ["c": chapter, "p": page]
        UserDefaults.standard.set(all, forKey: "suwayomi.progress")
    }
}

/// A small wrapper of the Keychain for one password.
enum Keychain {
    static func read(_ key: String) -> String? {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: key, kSecReturnData as String: true,
                                kSecMatchLimit as String: kSecMatchLimitOne]
        var out: AnyObject?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }

    static func write(_ key: String, _ value: String) {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: key]
        SecItemDelete(q as CFDictionary)
        guard !value.isEmpty else { return }
        var add = q
        add[kSecValueData as String] = Data(value.utf8)
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(add as CFDictionary, nil)
    }
}

/// Libra's pirate-site blocklist also hides a Suwayomi source whose name is a blocked site (for example "mangakakalot").
enum SourceNameFilter {
    static func blocked(_ name: String) -> Bool {
        let n = name.lowercased().replacingOccurrences(of: " ", with: "").replacingOccurrences(of: "-", with: "")
        let labels = (SourceRegistry.shared.blocklist + WebSearch.blocked).compactMap { entry -> String? in
            let host = entry.lowercased().replacingOccurrences(of: "https://", with: "").replacingOccurrences(of: "http://", with: "")
                .replacingOccurrences(of: "www.", with: "")
            let label = host.split(separator: ".").first.map(String.init) ?? host
            return label.count >= 5 ? label.replacingOccurrences(of: "-", with: "") : nil
        }
        return labels.contains { n.contains($0) }
    }
}

struct SuwayomiSettingsView: View {
    @ObservedObject private var settings = SuwayomiSettings.shared
    @State private var password = SuwayomiSettings.shared.password
    @State private var status: String?
    @State private var checking = false

    var body: some View {
        Form {
            Section {
                TextField("http://192.168.1.10:4567", text: $settings.urlText).textInputAutocapitalization(.never).keyboardType(.URL).autocorrectionDisabled()
                TextField("User name (optional)", text: $settings.user).textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Password (optional)", text: $password).onSubmit { settings.password = password }
            } header: { Text("Server") } footer: {
                Text("The address of the Suwayomi server that you run yourself. The password stays in the Keychain of this iPhone.")
            }
            Section {
                Button {
                    settings.password = password
                    checking = true
                    Task {
                        defer { checking = false }
                        guard let server = settings.server() else { status = settings.url == nil ? "Enter the address of the server." : CatalogNet.Blocked().errorDescription; return }
                        do { let s = try await server.sources(); status = "Connected: \(s.count) sources." } catch { status = error.localizedDescription }
                    }
                } label: { if checking { ProgressView() } else { Text("Check the connection") } }
                if let status { Text(status).font(Karla.font(14)).foregroundStyle(Palette.textSecondary) }
                Toggle("Show adult sources", isOn: $settings.showAdult)
            }
        }
        .asaForm()
        .navigationTitle("Suwayomi")
        .onDisappear { settings.password = password }
        .asaScreen()
    }
}

/// The sources of the server, by language.
struct SuwayomiSourcesView: View {
    @ObservedObject private var settings = SuwayomiSettings.shared
    @State private var sources: [SourceInfo] = []
    @State private var error: String?
    @State private var loading = false

    private var shown: [SourceInfo] {
        sources.filter { (settings.showAdult || !$0.adult) && !SourceNameFilter.blocked($0.name) }
    }

    var body: some View {
        List {
            if let error {
                Section { Text(error).foregroundStyle(Palette.danger); Button("Try again") { Task { await load() } } }
            }
            ForEach(Array(Dictionary(grouping: shown, by: \.language).sorted { $0.key < $1.key }), id: \.key) { group in
                Section(Locale.current.localizedString(forIdentifier: group.key) ?? group.key) {
                    ForEach(group.value.sorted { $0.name < $1.name }) { info in
                        NavigationLink { SuwayomiSourceView(info: info) } label: {
                            HStack(spacing: 12) {
                                AsyncImage(url: info.icon) { p in (p.image?.resizable() ?? Image(systemName: "book.closed")).scaledToFit() }
                                    .frame(width: 28, height: 28).clipShape(RoundedRectangle(cornerRadius: 6))
                                Text(info.name).font(Karla.font(16, .medium))
                            }
                        }
                    }
                }
            }
            if loading && sources.isEmpty { ProgressView().frame(maxWidth: .infinity) }
        }
        .asaForm()
        .navigationTitle("Suwayomi")
        .toolbar { ToolbarItem(placement: .topBarTrailing) { NavigationLink { SuwayomiSettingsView() } label: { Image(systemName: "gearshape") } } }
        .task { if sources.isEmpty { await load() } }
        .refreshable { await load() }
        .asaScreen()
    }

    private func load() async {
        guard let server = settings.server() else { error = "Set the address of your server first."; return }
        loading = true; error = nil
        defer { loading = false }
        do { sources = try await server.sources() } catch { self.error = error.localizedDescription }
    }
}

/// The titles of one source: popular, latest, or a search, with more pages.
struct SuwayomiSourceView: View {
    let info: SourceInfo
    @State private var list = "POPULAR"
    @State private var items: [OnlineSeries] = []
    @State private var page = 1
    @State private var hasMore = false
    @State private var loading = false
    @State private var error: String?
    @State private var query = ""
    @State private var searching = false

    private var source: SuwayomiSource? { SuwayomiSettings.shared.source(info) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if !searching && source?.canShowLatest == true {
                    Picker("List", selection: $list) { Text("Popular").tag("POPULAR"); Text("Latest").tag("LATEST") }.pickerStyle(.segmented)
                }
                if let error { Text(error).font(Karla.font(14)).foregroundStyle(Palette.danger) }
                CoverGrid(items: items, title: \.title, subtitle: { _ in nil }, cover: { s in s.cover.map { source?.imageRequest($0) ?? URLRequest(url: $0) } },
                          destination: { SuwayomiSeriesView(info: info, series: $0) })
                if loading { ProgressView().frame(maxWidth: .infinity) }
                if hasMore && !loading {
                    Button("Load more") { Task { await load(page + 1) } }.buttonStyle(PillButtonStyle()).frame(maxWidth: .infinity)
                }
            }
            .padding(asaGutter)
        }
        .asaScreen()
        .navigationTitle(info.name)
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search \(info.name)")
        .onSubmit(of: .search) { searching = true; Task { await load(1) } }
        .onChange(of: query) { _, q in if q.isEmpty && searching { searching = false; Task { await load(1) } } }
        .onChange(of: list) { _, _ in Task { await load(1) } }
        .task { if items.isEmpty { await load(1) } }
    }

    private func load(_ p: Int) async {
        guard let source else { error = "The server is not set."; return }
        loading = true; error = nil
        defer { loading = false }
        do {
            let result: OnlinePage
            if searching && !query.isEmpty { result = try await source.search(query, page: p) }
            else if list == "LATEST" { result = try await source.latest(page: p) }
            else { result = try await source.popular(page: p) }
            items = p == 1 ? result.items : items + result.items
            page = p
            hasMore = result.hasMore
        } catch { self.error = error.localizedDescription }
    }
}

/// One series of the server: its facts and its chapters, from the first to the last.
struct SuwayomiSeriesView: View {
    let info: SourceInfo
    let series: OnlineSeries
    @AppStorage("comics.defaultMode") private var defaultMode = ReadingMode.leftToRight.rawValue
    @State private var details: OnlineDetails?
    @State private var error: String?
    @State private var reading: OnlineChapter?

    private var source: SuwayomiSource? { SuwayomiSettings.shared.source(info) }
    private var key: String { "\(info.id)/\(series.id)" }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Group {
                    HStack(alignment: .top, spacing: 16) {
                        RemoteCover(request: (details?.series.cover ?? series.cover).map { source?.imageRequest($0) ?? URLRequest(url: $0) }, title: series.title)
                            .frame(width: 120)
                        VStack(alignment: .leading, spacing: 6) {
                            Text(details?.series.title ?? series.title).font(Karla.font(20, .bold))
                            if let a = details?.author { Text(a).font(Karla.font(15)).foregroundStyle(Palette.textSecondary) }
                            if let s = details?.status { FactChip(text: s) }
                        }
                    }
                }
                if let d = details {
                    if !d.genres.isEmpty { AsaFlowLayout(maxLines: 3) { ForEach(d.genres, id: \.self) { FactChip(text: $0) } } }
                    if let next = nextChapter(d) {
                        Button(SuwayomiSettings.shared.progress(key) == nil ? "Start reading" : "Continue: \(next.title)") { reading = next }
                            .buttonStyle(PillButtonStyle())
                    }
                    if let s = d.summary { Text(s).font(Karla.font(15)).foregroundStyle(Palette.textPrimary.opacity(0.9)) }
                    AsaSectionTitle(text: "\(d.chapters.count) chapters")
                    LazyVStack(spacing: 0) {
                        ForEach(d.chapters) { c in
                            Button { reading = c } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(c.title).font(Karla.font(15, .medium)).lineLimit(2)
                                        Text([c.date, c.group].compactMap { $0 }.joined(separator: " · ")).font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
                                    }
                                    Spacer()
                                    if SuwayomiSettings.shared.progress(key)?.chapter == c.id { Image(systemName: "bookmark.fill").foregroundStyle(Palette.accent) }
                                }
                                .padding(.vertical, 10).contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            Divider().overlay(Palette.outline)
                        }
                    }
                } else if let error {
                    Text(error).font(Karla.font(14)).foregroundStyle(Palette.danger)
                } else {
                    ProgressView().frame(maxWidth: .infinity)
                }
            }
            .padding(asaGutter)
        }
        .asaScreen()
        .navigationBarTitleDisplayMode(.inline)
        .task {
            guard details == nil, let source else { return }
            do { details = try await source.details(of: series) } catch { self.error = error.localizedDescription }
        }
        .fullScreenCover(item: $reading) { c in
            SuwayomiChapterReader(source: source, series: details?.series ?? series, chapter: c, key: key,
                                  startMode: ReadingMode(rawValue: defaultMode) ?? .leftToRight)
        }
    }

    private func nextChapter(_ d: OnlineDetails) -> OnlineChapter? {
        if let p = SuwayomiSettings.shared.progress(key), let c = d.chapters.first(where: { $0.id == p.chapter }) { return c }
        return d.chapters.first
    }
}

/// The pages of one chapter of the server, in the comic reader.
struct SuwayomiChapterReader: View {
    let source: SuwayomiSource?
    let series: OnlineSeries
    let chapter: OnlineChapter
    let key: String
    let startMode: ReadingMode
    @State private var content: PageContent?
    @State private var page = 0
    @State private var mode = ReadingMode.leftToRight

    var body: some View {
        PageReader(title: series.title, content: content, page: $page, mode: $mode, subtitle: chapter.title)
            .task {
                mode = startMode
                guard let source, let c = try? await source.content(of: chapter, in: series), case let .pages(requests) = c else {
                    content = .images([]); return
                }
                if let p = SuwayomiSettings.shared.progress(key), p.chapter == chapter.id { page = min(p.page, max(requests.count - 1, 0)) }
                content = .images(requests.map { .remote($0) })
            }
            .onChange(of: page) { _, p in SuwayomiSettings.shared.setProgress(key, chapter: chapter.id, page: p) }
    }
}
