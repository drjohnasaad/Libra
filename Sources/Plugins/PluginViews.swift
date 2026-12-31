// Libra 1.5: Settings › Plugins and the Browse screens of a plugin. They follow Asabunko's SourcesScreens,
// OnlineSourceScreen and OnlineSeriesScreen (https://github.com/Stiven-Gjekaj/Asabunko, GPL-3.0-or-later).
// Copyright (C) 2026 Stiven Gjekaj; modifications copyright (C) 2026 John Saad. See LICENSE and NOTICE.

import LibraCore
import SwiftUI

/// The rule, said once, where the user adds plugins.
private let guardFooter = "Libra runs a plugin only for legal, licensed sources: the sites of Libra's source registry and a short list of official sites (for example Royal Road, Scribble Hub, Wuxiaworld, WebNovel, Wattpad, official WEBTOON, Tapas, MANGA Plus by Shueisha, Comikey, GlobalComix), or your own Kavita, Komga, Suwayomi or LANraragi server on your network. Every request a plugin makes is checked, including redirects and images. A plugin for any other site is installed as Blocked and never runs. This cannot be turned off."

struct PluginStatusBadge: View {
    let allowed: Bool
    var body: some View {
        Text(allowed ? "Allowed" : "Blocked")
            .font(Karla.font(11, .bold))
            .padding(.horizontal, 8).padding(.vertical, 3)
            .background((allowed ? Palette.accent : Palette.danger).opacity(0.18), in: Capsule())
            .foregroundStyle(allowed ? Palette.accent : Palette.danger)
    }
}

/// Settings › Plugins: repositories, installed plugins, updates.
struct PluginsSettingsView: View {
    @ObservedObject private var hub = PluginHub.shared
    @State private var newRepo = ""

    var body: some View {
        Form {
            Section {
                ForEach(hub.repos) { r in
                    NavigationLink { PluginRepoView(repoID: r.id) } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack {
                                Text(r.name ?? r.url.host ?? "List").font(Karla.font(15, .medium))
                                if let f = r.format { Text(f.name).font(Karla.font(11)).foregroundStyle(Palette.textSecondary) }
                                if hub.busy.contains("repo-" + r.id.uuidString) { ProgressView().scaleEffect(0.7) }
                            }
                            Text(r.url.absoluteString).font(Karla.font(11)).foregroundStyle(Palette.textSecondary).lineLimit(1)
                        }
                    }
                }
                .onDelete { idx in idx.map { hub.repos[$0] }.forEach(hub.removeRepo) }
                HStack {
                    TextField("Paste a repository URL", text: $newRepo).textInputAutocapitalization(.never).keyboardType(.URL).autocorrectionDisabled()
                    Button("Add") { let t = newRepo; newRepo = ""; Task { await hub.addRepo(t) } }.disabled(newRepo.isEmpty)
                }
                DisclosureGroup("Known repositories") {
                    ForEach(PluginHub.knownRepos, id: \.1) { name, url in
                        Button { Task { await hub.addRepo(url) } } label: {
                            HStack {
                                Text(name)
                                Spacer()
                                Image(systemName: hub.repos.contains { $0.url.absoluteString == url } ? "checkmark" : "plus.circle")
                            }
                        }
                        .foregroundStyle(Palette.textPrimary)
                    }
                }
            } header: { Text("Repositories") } footer: { Text("LNReader plugin lists, Aidoku source lists and Paperback 0.9 repositories, the same lists Asabunko accepts.") }

            Section {
                if hub.installed.isEmpty { Text("No plugins yet. Open a repository and install one.").foregroundStyle(Palette.textSecondary) }
                ForEach(hub.installed) { p in
                    if p.allowed {
                        NavigationLink { PluginBrowseView(pluginID: p.id) } label: { PluginRow(plugin: p, update: hub.hasUpdate(p)) }
                    } else {
                        PluginRow(plugin: p, update: false)
                    }
                }
                .onDelete { idx in idx.map { hub.installed[$0] }.forEach(hub.remove) }
                if !hub.installed.isEmpty {
                    Button("Check for updates") { Task { await hub.refreshAll(); await hub.updateAll() } }
                }
            } header: { Text("Installed") } footer: { Text(guardFooter) }
        }
        .asaForm()
        .navigationTitle("Plugins")
        .task { if hub.listings.isEmpty { await hub.refreshAll() } }
        .alert("Plugins", isPresented: Binding(get: { hub.message != nil }, set: { if !$0 { hub.message = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(hub.message ?? "") }
        .asaScreen()
    }
}

struct PluginRow: View {
    let plugin: InstalledPlugin
    let update: Bool
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                Text(plugin.info.name).font(Karla.font(15, .medium))
                PluginStatusBadge(allowed: plugin.allowed)
                if update { Text("Update").font(Karla.font(11, .bold)).foregroundStyle(Palette.accent) }
            }
            Text("\(plugin.format.name) · v\(plugin.info.version)\(plugin.site?.host.map { " · " + $0 } ?? "")")
                .font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
            if !plugin.allowed {
                Text(plugin.reason).font(Karla.font(12)).foregroundStyle(Palette.danger)
            } else {
                Text("Licensed source: \(plugin.reason)").font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
            }
        }
        .padding(.vertical, 2)
    }
}

/// The plugins of one repository list, by language, with the guard's answer before install.
struct PluginRepoView: View {
    let repoID: UUID
    @ObservedObject private var hub = PluginHub.shared
    @State private var query = ""
    @State private var onlyLicensed = true

    private var repo: PluginRepo? { hub.repos.first { $0.id == repoID } }

    private var shown: [PluginListing] {
        guard let repo else { return [] }
        return hub.listing(of: repo).filter { l in
            (query.isEmpty || l.info.name.localizedCaseInsensitiveContains(query)) && (!onlyLicensed || hub.preCheck(l)?.allowed != false)
        }
    }

    var body: some View {
        List {
            Section {
                Toggle("Hide sources that are not licensed", isOn: $onlyLicensed)
            } footer: { Text("Libra checks each plugin again when it is installed and on every request it makes.") }
            ForEach(Array(Dictionary(grouping: shown, by: { $0.info.language.isEmpty ? "Other" : $0.info.language }).sorted { $0.key < $1.key }), id: \.key) { group in
                Section(group.key) {
                    ForEach(group.value.sorted { $0.info.name < $1.info.name }) { l in row(l) }
                }
            }
            if let repo, hub.listing(of: repo).isEmpty {
                if hub.busy.contains("repo-" + repo.id.uuidString) { ProgressView().frame(maxWidth: .infinity) }
                else { Button("Load the list") { Task { var r = repo; await hub.refresh(&r) } } }
            }
        }
        .asaForm()
        .searchable(text: $query, prompt: "Find a plugin")
        .navigationTitle(repo?.name ?? "Repository")
        .refreshable { if var r = repo { await hub.refresh(&r) } }
        .alert("Plugins", isPresented: Binding(get: { hub.message != nil }, set: { if !$0 { hub.message = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(hub.message ?? "") }
        .asaScreen()
    }

    @ViewBuilder private func row(_ l: PluginListing) -> some View {
        let installed = hub.plugin(l.id)
        let pre = hub.preCheck(l)
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text(l.info.name).font(Karla.font(15, .medium))
                Text([l.site?.host, "v" + l.info.version, l.info.novels ? "Novels" : "Comics"].compactMap { $0 }.joined(separator: " · "))
                    .font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
                if let installed, !installed.allowed {
                    Text("Blocked — not a licensed source").font(Karla.font(12, .medium)).foregroundStyle(Palette.danger)
                } else if let pre, !pre.allowed {
                    Text("Not a licensed source (\(pre.reason)). It would install as Blocked.").font(Karla.font(12)).foregroundStyle(Palette.danger)
                } else if let pre {
                    Text("Licensed source: \(pre.reason)").font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
                } else {
                    Text("The code is checked when it is installed.").font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
                }
            }
            Spacer()
            if hub.busy.contains(l.id) {
                ProgressView()
            } else if let installed {
                if installed.info.version != l.info.version {
                    Button("Update") { if let repo { Task { await hub.install(l, repo: repo) } } }.buttonStyle(.borderless)
                } else {
                    PluginStatusBadge(allowed: installed.allowed)
                }
            } else {
                Button("Install") { if let repo { Task { await hub.install(l, repo: repo) } } }.buttonStyle(.borderless)
            }
        }
    }
}

/// The plugins that may run, for the Discover shortcut.
struct PluginsHomeView: View {
    @ObservedObject private var hub = PluginHub.shared
    var body: some View {
        List {
            if hub.allowedPlugins.isEmpty {
                Text("No plugins yet. Add one in Settings › Plugins.").foregroundStyle(Palette.textSecondary)
            }
            ForEach(hub.allowedPlugins) { p in
                NavigationLink { PluginBrowseView(pluginID: p.id) } label: { PluginRow(plugin: p, update: false) }
            }
            NavigationLink { PluginsSettingsView() } label: { Label("Manage plugins", systemImage: "puzzlepiece.extension") }
        }
        .asaForm()
        .navigationTitle("Plugins")
        .asaScreen()
    }
}

/// Browse one plugin: Popular, Latest and Search, with more pages.
struct PluginBrowseView: View {
    let pluginID: String
    @ObservedObject private var hub = PluginHub.shared
    @State private var source: (any OnlineSource)?
    @State private var list = "popular"
    @State private var items: [OnlineSeries] = []
    @State private var page = 1
    @State private var hasMore = false
    @State private var loading = false
    @State private var error: String?
    @State private var query = ""
    @State private var searching = false

    private var plugin: InstalledPlugin? { hub.plugin(pluginID) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let plugin, !plugin.allowed {
                    Text(plugin.reason).font(Karla.font(14)).foregroundStyle(Palette.danger)
                } else {
                    if !searching {
                        Picker("List", selection: $list) {
                            Text("Popular").tag("popular")
                            if source?.canShowLatest ?? true { Text("Latest").tag("latest") }
                        }.pickerStyle(.segmented)
                    }
                    if let error { Text(error).font(Karla.font(14)).foregroundStyle(Palette.danger) }
                    CoverGrid(items: items, title: \.title, subtitle: { _ in nil },
                              cover: { s in s.cover.map { PluginHub.mark(source?.imageRequest($0) ?? URLRequest(url: $0), pluginID) } },
                              destination: { PluginSeriesView(pluginID: pluginID, series: $0) })
                    if loading { ProgressView().frame(maxWidth: .infinity) }
                    if hasMore && !loading {
                        Button("Load more") { Task { await load(page + 1) } }.buttonStyle(PillButtonStyle()).frame(maxWidth: .infinity)
                    }
                }
            }
            .padding(asaGutter)
        }
        .asaScreen()
        .navigationTitle(plugin?.info.name ?? "Plugin")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search \(plugin?.info.name ?? "")")
        .onSubmit(of: .search) { searching = true; Task { await load(1) } }
        .onChange(of: query) { _, q in if q.isEmpty && searching { searching = false; Task { await load(1) } } }
        .onChange(of: list) { _, _ in Task { await load(1) } }
        .task { if items.isEmpty { await load(1) } }
    }

    private func load(_ p: Int) async {
        guard let plugin, plugin.allowed else { return }
        loading = true; error = nil
        defer { loading = false }
        do {
            let s: any OnlineSource
            if let existing = source { s = existing } else { s = try await hub.source(plugin) }
            source = s
            let result: OnlinePage
            if searching && !query.isEmpty { result = try await s.search(query, page: p) }
            else if list == "latest" { result = try await s.latest(page: p) }
            else { result = try await s.popular(page: p) }
            items = p == 1 ? result.items : items + result.items
            page = p
            hasMore = result.hasMore && !result.items.isEmpty
        } catch { self.error = error.localizedDescription }
    }
}

/// One series or novel of a plugin, with its chapters from the first to the last.
struct PluginSeriesView: View {
    let pluginID: String
    let series: OnlineSeries
    @ObservedObject private var hub = PluginHub.shared
    @EnvironmentObject private var store: LibraryStore
    @AppStorage("comics.defaultMode") private var defaultMode = ReadingMode.leftToRight.rawValue
    @State private var source: (any OnlineSource)?
    @State private var details: OnlineDetails?
    @State private var error: String?
    @State private var reading: OnlineChapter?
    @State private var preparing: String?

    private var plugin: InstalledPlugin? { hub.plugin(pluginID) }
    private var key: String { "plugin.progress.\(pluginID)/\(series.id)" }
    private var isNovel: Bool { details?.isNovel ?? plugin?.info.novels ?? false }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack(alignment: .top, spacing: 16) {
                    RemoteCover(request: (details?.series.cover ?? series.cover).map { PluginHub.mark(source?.imageRequest($0) ?? URLRequest(url: $0), pluginID) }, title: series.title)
                        .frame(width: 120)
                    VStack(alignment: .leading, spacing: 6) {
                        Text(details?.series.title ?? series.title).font(Karla.font(20, .bold))
                        if let a = details?.author { Text(a).font(Karla.font(15)).foregroundStyle(Palette.textSecondary) }
                        if let s = details?.status { FactChip(text: s) }
                        if let p = plugin { Text("From \(p.info.name) · \(p.reason)").font(Karla.font(12)).foregroundStyle(Palette.textSecondary) }
                    }
                }
                if let plugin, !plugin.allowed {
                    Text(plugin.reason).font(Karla.font(14)).foregroundStyle(Palette.danger)
                } else if let d = details {
                    if !d.genres.isEmpty { AsaFlowLayout(maxLines: 3) { ForEach(d.genres, id: \.self) { FactChip(text: $0) } } }
                    if let first = nextChapter(d) {
                        Button(UserDefaults.standard.string(forKey: key) == nil ? "Start reading" : "Continue: \(first.title)") { open(first, in: d) }
                            .buttonStyle(PillButtonStyle())
                    }
                    if let preparing { HStack { ProgressView(); Text(preparing).font(Karla.font(13)).foregroundStyle(Palette.textSecondary) } }
                    if let error { Text(error).font(Karla.font(14)).foregroundStyle(Palette.danger) }
                    if let s = d.summary { Text(s).font(Karla.font(15)).foregroundStyle(Palette.textPrimary.opacity(0.9)) }
                    AsaSectionTitle(text: "\(d.chapters.count) chapters")
                    LazyVStack(spacing: 0) {
                        ForEach(d.chapters) { c in
                            Button { open(c, in: d) } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(c.title).font(Karla.font(15, .medium)).lineLimit(2)
                                        Text([c.date, c.group].compactMap { $0 }.joined(separator: " · ")).font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
                                    }
                                    Spacer()
                                    if UserDefaults.standard.string(forKey: key) == c.id { Image(systemName: "bookmark.fill").foregroundStyle(Palette.accent) }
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
            guard details == nil, let plugin, plugin.allowed else { return }
            do {
                let s = try await hub.source(plugin)
                source = s
                details = try await s.details(of: series)
            } catch { self.error = error.localizedDescription }
        }
        .fullScreenCover(item: $reading) { c in
            PluginChapterReader(pluginID: pluginID, source: source, series: details?.series ?? series, chapter: c,
                                startMode: ReadingMode(rawValue: defaultMode) ?? .leftToRight)
        }
    }

    private func nextChapter(_ d: OnlineDetails) -> OnlineChapter? {
        if let id = UserDefaults.standard.string(forKey: key), let c = d.chapters.first(where: { $0.id == id }) { return c }
        return d.chapters.first
    }

    private func open(_ c: OnlineChapter, in d: OnlineDetails) {
        UserDefaults.standard.set(c.id, forKey: key)
        if isNovel { Task { await openNovel(from: c, in: d) } } else { reading = c }
    }

    /// A novel opens in Libra's own reader: this chapter and the next four become one HTML book on the shelf.
    private func openNovel(from c: OnlineChapter, in d: OnlineDetails) async {
        guard let source, let start = d.chapters.firstIndex(of: c) else { return }
        let end = min(start + 5, d.chapters.count)
        let origin = "plugin:\(pluginID):\(series.id):\(start)"
        if let have = store.books.first(where: { $0.origin == origin }) { store.open(have); return }
        var parts: [String] = []
        error = nil
        for i in start..<end {
            let chapter = d.chapters[i]
            preparing = "Loading \(chapter.title)…"
            do {
                let content = try await source.content(of: chapter, in: d.series)
                guard case let .html(html) = content else { reading = c; preparing = nil; return }
                let body = await PluginHTML.clean(html, pluginID: pluginID)
                parts.append("<h1>\(TextTools.escape(chapter.title))</h1>\n\(body)")
            } catch {
                if parts.isEmpty { self.error = error.localizedDescription; preparing = nil; return }
                break
            }
        }
        preparing = nil
        let last = d.chapters[start + parts.count - 1]
        let title = parts.count > 1 ? "\(d.series.title) · \(c.title) – \(last.title)" : "\(d.series.title) · \(c.title)"
        let html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>\(TextTools.escape(title))</title></head><body>\n" + parts.joined(separator: "\n") + "\n</body></html>"
        store.addPluginChapters(html: html, title: title, author: d.author ?? "", origin: origin, chapter: 0)
    }
}

/// Chapter HTML of a plugin, made safe for Libra's reader: no scripts or frames, and each image fetched through the
/// guard and kept inside the book, so the reader itself never contacts the site.
enum PluginHTML {
    static func clean(_ html: String, pluginID: String) async -> String {
        var s = html
        for tag in ["script", "iframe", "object", "embed", "style", "noscript", "form"] {
            s = s.replacingOccurrences(of: "(?is)<\(tag)\\b.*?</\(tag)>", with: "", options: .regularExpression)
            s = s.replacingOccurrences(of: "(?is)<\(tag)\\b[^>]*/?>", with: "", options: .regularExpression)
        }
        s = s.replacingOccurrences(of: "(?is)<link\\b[^>]*>", with: "", options: .regularExpression)
        s = s.replacingOccurrences(of: "(?i)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*')", with: "", options: .regularExpression)
        guard let re = try? NSRegularExpression(pattern: "(?is)<img\\b[^>]*>") else { return s }
        let ns = s as NSString
        var out = "", last = 0, count = 0, bytes = 0
        for m in re.matches(in: s, range: NSRange(location: 0, length: ns.length)) {
            out += ns.substring(with: NSRange(location: last, length: m.range.location - last))
            last = m.range.location + m.range.length
            let tag = ns.substring(with: m.range)
            guard count < 30, bytes < 8_000_000,
                  let src = tag.range(of: "(?i)src\\s*=\\s*[\"']([^\"']+)[\"']", options: .regularExpression)
                    .map({ String(tag[$0]).replacingOccurrences(of: "(?i)^src\\s*=\\s*[\"']|[\"']$", with: "", options: .regularExpression) }),
                  let url = URL(string: src.hasPrefix("//") ? "https:" + src : src),
                  let (data, response) = await PluginHub.loadImage(PluginHub.mark(URLRequest(url: url), pluginID)),
                  (200..<300).contains(response.statusCode)
            else { continue }
            count += 1; bytes += data.count
            let type = response.mimeType ?? "image/jpeg"
            out += "<img src=\"data:\(type);base64,\(data.base64EncodedString())\" alt=\"\">"
        }
        out += ns.substring(from: last)
        return out
    }
}

/// The pages of one comic chapter of a plugin, in Libra's comic reader. Each page goes through the guard.
struct PluginChapterReader: View {
    let pluginID: String
    let source: (any OnlineSource)?
    let series: OnlineSeries
    let chapter: OnlineChapter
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
                content = .images(requests.map { .remote(PluginHub.mark($0, pluginID)) })
            }
    }
}
