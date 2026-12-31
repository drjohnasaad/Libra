// Libra 1.5: plugins in the formats of Asabunko (LNReader JavaScript plugins, Aidoku sources, Paperback 0.9 extensions),
// behind the legal-sources guard. The loaders are ported from Asabunko by Stiven Gjekaj
// (https://github.com/Stiven-Gjekaj/Asabunko, GPL-3.0-or-later); this store and its rules copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import Foundation
import LibraCore
import SwiftUI

enum PluginFormat: String, Codable, CaseIterable, Sendable {
    case lnreader, aidoku, paperback
    var name: String {
        switch self {
        case .lnreader: "LNReader"
        case .aidoku: "Aidoku"
        case .paperback: "Paperback"
        }
    }
}

/// A repository list that the user pasted.
struct PluginRepo: Codable, Identifiable, Hashable {
    var id = UUID()
    var url: URL
    var format: PluginFormat?
    var name: String?
}

/// One plugin of a repository list, before it is installed.
struct PluginListing: Identifiable, Hashable {
    var info: SourceInfo
    var format: PluginFormat
    /// The site that the list names (LNReader, Aidoku). Paperback lists name none: the code is read at install.
    var site: URL?
    var id: String { format.rawValue + "/" + info.id }
}

/// A plugin on this iPhone. A blocked plugin keeps only this entry: its code is deleted and it never runs.
struct InstalledPlugin: Codable, Identifiable, Hashable {
    var info: SourceInfo
    var format: PluginFormat
    var repo: URL
    var site: URL?
    var allowed: Bool
    /// The licensed source it is allowed for, or why it is blocked.
    var reason: String
    var installed = Date()
    var id: String { format.rawValue + "/" + info.id }
}

@MainActor
final class PluginHub: ObservableObject {
    static let shared = PluginHub()

    /// The guard. Built from Shared/plugin_allowlist.json and Shared/sources.json; there is no way to turn it off.
    nonisolated static let guardian: PluginGuard = {
        func data(_ name: String) -> Data { Bundle.main.url(forResource: name, withExtension: "json").flatMap { try? Data(contentsOf: $0) } ?? Data() }
        return PluginGuard(allowlist: data("plugin_allowlist"), registry: data("sources"), extraBlocked: WebSearch.blocked)
    }()

    /// The public repository lists that Asabunko documents. Libra installs from them only what passes the guard.
    static let knownRepos: [(String, String)] = [
        ("LNReader plugins", "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json"),
        ("Aidoku Community sources", "https://aidoku-community.github.io/sources/index.min.json"),
        ("Paperback (Inkdex) 0.9 extensions", "https://inkdex.github.io/extensions/0.9/stable/versioning.json"),
    ]

    @Published private(set) var repos: [PluginRepo] = []
    @Published private(set) var installed: [InstalledPlugin] = []
    @Published var listings: [UUID: [PluginListing]] = [:]
    @Published var busy: Set<String> = []
    @Published var message: String?

    private var loaded: [String: any OnlineSource] = [:]
    private let folder: URL
    private var stateFile: URL { folder.appendingPathComponent("plugins.json") }

    private struct Saved: Codable { var repos: [PluginRepo]; var installed: [InstalledPlugin] }

    init() {
        folder = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Plugins", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        if let d = try? Data(contentsOf: stateFile), let s = try? JSONDecoder().decode(Saved.self, from: d) {
            repos = s.repos
            installed = s.installed
        }
    }

    private func save() {
        if let d = try? JSONEncoder().encode(Saved(repos: repos, installed: installed)) { try? d.write(to: stateFile, options: .atomic) }
    }

    private func dir(_ p: InstalledPlugin) -> URL {
        let name = p.id.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? p.info.id
        return folder.appendingPathComponent(name, isDirectory: true)
    }
    private func codeFile(_ p: InstalledPlugin) -> URL { dir(p).appendingPathComponent(p.format == .aidoku ? "package.aix" : "index.js") }

    var allowedPlugins: [InstalledPlugin] { installed.filter(\.allowed) }
    func plugin(_ id: String) -> InstalledPlugin? { installed.first { $0.id == id } }

    // MARK: Repositories

    func addRepo(_ text: String) async {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: t.contains("://") ? t : "https://" + t), url.host != nil else { message = "That is not a web address."; return }
        if let m = Self.guardian.pirateMatch(url.absoluteString) { message = "Refused: the address is on Libra's pirate-site list (\(m))."; return }
        if repos.contains(where: { $0.url == url }) { message = "That list is already added."; return }
        var repo = PluginRepo(url: url)
        repos.append(repo)
        save()
        await refresh(&repo)
    }

    func refreshAll() async {
        for var r in repos { await refresh(&r) }
    }

    func removeRepo(_ r: PluginRepo) {
        repos.removeAll { $0.id == r.id }
        listings[r.id] = nil
        save()
    }

    /// Reads a repository list. The list itself is code metadata, so it may come from a code host (GitHub and such).
    func refresh(_ repo: inout PluginRepo) async {
        let key = "repo-" + repo.id.uuidString
        busy.insert(key)
        defer { busy.remove(key) }
        do {
            var request = URLRequest(url: repo.url)
            request.cachePolicy = .reloadIgnoringLocalCacheData
            let (data, _) = try await Net.session.data(for: request)
            let format = repo.format ?? Self.detect(repo.url, data)
            guard let format else { message = "Libra cannot read this list. It must be an LNReader, Aidoku or Paperback 0.9 repository."; return }
            repo.format = format
            listings[repo.id] = try Self.parse(format, data, url: repo.url)
            repo.name = repo.name ?? Self.knownRepos.first { $0.1 == repo.url.absoluteString }?.0 ?? repo.url.host
            if let i = repos.firstIndex(where: { $0.id == repo.id }) { repos[i] = repo }
            save()
        } catch { message = "The list did not load: \(error.localizedDescription)" }
    }

    func listing(of repo: PluginRepo) -> [PluginListing] { listings[repo.id] ?? [] }

    nonisolated static func detect(_ url: URL, _ data: Data) -> PluginFormat? {
        let path = url.path.lowercased()
        if path.hasSuffix("plugins.min.json") || path.hasSuffix("plugins.json") { return .lnreader }
        if path.hasSuffix("versioning.json") { return .paperback }
        if path.hasSuffix("index.min.json") || path.hasSuffix("index.json") { return .aidoku }
        guard let json = try? JSONSerialization.jsonObject(with: data) else { return nil }
        if let o = json as? [String: Any] {
            if o["builtWith"] != nil || (o["repository"] != nil && o["sources"] != nil) { return .paperback }
            if o["sources"] is [Any] { return .aidoku }
        }
        if let a = json as? [[String: Any]], let first = a.first {
            if first["site"] != nil || (first["url"] as? String)?.hasSuffix(".js") == true { return .lnreader }
            if first["file"] != nil || first["downloadURL"] != nil { return .aidoku }
        }
        return nil
    }

    nonisolated static func parse(_ format: PluginFormat, _ data: Data, url: URL) throws -> [PluginListing] {
        let raw = (try? JSONSerialization.jsonObject(with: data))
        func items() -> [[String: Any]] { (raw as? [[String: Any]]) ?? ((raw as? [String: Any])?["sources"] as? [[String: Any]]) ?? [] }
        var sites: [String: URL] = [:]
        for item in items() {
            guard let id = item["id"] as? String else { continue }
            if let s = (item["site"] as? String) ?? (item["baseURL"] as? String) ?? (item["websiteBaseURL"] as? String), let u = URL(string: s) { sites[id] = u }
        }
        let infos: [SourceInfo]
        switch format {
        case .lnreader: infos = try LNReaderIndex.parse(data)
        case .aidoku: infos = try AidokuIndex.parse(data, url: url)
        case .paperback: infos = try PaperbackIndex.parse(data, url: url)
        }
        return infos.map { PluginListing(info: $0, format: format, site: sites[$0.id]) }
    }

    /// What the list alone says about a plugin before its code is read.
    func preCheck(_ l: PluginListing) -> PluginVerdict? {
        guard let site = l.site else { return nil }
        if Self.guardian.selfHostedIDs.contains(l.info.id) { return PluginVerdict(allowed: true, reason: "your own server only", host: "") }
        return Self.guardian.verdict(for: site)
    }

    // MARK: Install, update, remove

    func install(_ l: PluginListing, repo: PluginRepo) async {
        let key = l.id
        busy.insert(key)
        defer { busy.remove(key) }
        var p = InstalledPlugin(info: l.info, format: l.format, repo: repo.url, site: l.site, allowed: false, reason: "")
        unload(p.id)
        try? FileManager.default.removeItem(at: dir(p))
        do {
            // The code may come only from a code host or a licensed host, never from a pirate site.
            guard Self.guardian.isCodeHost(l.info.code) else {
                throw PluginRefusal(host: l.info.code.host ?? "", reason: "its code is not on a known code host")
            }
            let (data, response) = try await Net.session.data(from: l.info.code)
            if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) { throw URLError(.badServerResponse) }
            try FileManager.default.createDirectory(at: dir(p), withIntermediateDirectories: true)
            let file = codeFile(p)
            try data.write(to: file, options: .atomic)
            let sites: [URL], hosts: [String]
            switch l.format {
            case .aidoku:
                let inspected = try PluginInspect.aidoku(file)
                sites = inspected.sites.isEmpty ? [l.site].compactMap { $0 } : inspected.sites
                hosts = inspected.codeHosts
            case .lnreader:
                sites = [l.site].compactMap { $0 }
                hosts = PluginInspect.script(data)
            case .paperback:
                sites = []
                hosts = PluginInspect.script(data)
            }
            let v = Self.guardian.installVerdict(id: l.info.id, sites: sites, codeHosts: hosts)
            p.allowed = v.allowed
            p.reason = v.allowed ? v.reason : Self.blockText(v.reason)
            if p.site == nil, let first = sites.first { p.site = first }
            // A blocked plugin never runs, so its code is not kept.
            if !v.allowed { try? FileManager.default.removeItem(at: dir(p)) }
        } catch {
            p.allowed = false
            p.reason = Self.blockText((error as? PluginRefusal)?.reason ?? "it could not be checked: \(error.localizedDescription)")
            try? FileManager.default.removeItem(at: dir(p))
        }
        installed.removeAll { $0.id == p.id }
        installed.append(p)
        installed.sort { $0.info.name.localizedCaseInsensitiveCompare($1.info.name) == .orderedAscending }
        save()
        message = p.allowed ? "\(p.info.name) installed (\(p.reason))." : "\(p.info.name): Blocked — not a licensed source."
    }

    static func blockText(_ reason: String) -> String {
        "Blocked — not a licensed source: \(reason). Libra runs plugins only for sites on its list of legal, licensed sources."
    }

    func update(_ p: InstalledPlugin) async {
        guard let repo = repos.first(where: { $0.url == p.repo }) else { message = "Its repository list was removed; add it again to update."; return }
        var r = repo
        await refresh(&r)
        guard let l = listing(of: r).first(where: { $0.id == p.id }) else { message = "\(p.info.name) is no longer in its list."; return }
        await install(l, repo: r)
    }

    func updateAll() async {
        for p in installed { await update(p) }
    }

    func remove(_ p: InstalledPlugin) {
        unload(p.id)
        try? FileManager.default.removeItem(at: dir(p))
        installed.removeAll { $0.id == p.id }
        save()
    }

    func hasUpdate(_ p: InstalledPlugin) -> Bool {
        guard let repo = repos.first(where: { $0.url == p.repo }), let l = listing(of: repo).first(where: { $0.id == p.id }) else { return false }
        return l.info.version != p.info.version
    }

    // MARK: The guard at run time

    /// Called on the first request that the guard refuses: the plugin is stopped, marked Blocked, and its code deleted.
    func block(_ id: String, _ r: PluginRefusal) {
        guard let i = installed.firstIndex(where: { $0.id == id }), installed[i].allowed else { return }
        installed[i].allowed = false
        installed[i].reason = Self.blockText("it contacted \(r.host.isEmpty ? "an address" : r.host), which is \(r.reason)")
        unload(id)
        try? FileManager.default.removeItem(at: dir(installed[i]))
        save()
        message = "\(installed[i].info.name) was stopped: it contacted \(r.host), which is not a licensed source."
    }

    private func unload(_ id: String) { loaded[id] = nil }

    /// The running source of an allowed plugin. Every request it makes goes through the guard.
    func source(_ p: InstalledPlugin) async throws -> any OnlineSource {
        guard let current = plugin(p.id), current.allowed else { throw PluginRefusal(host: p.site?.host ?? "", reason: "the plugin is blocked") }
        if let s = loaded[p.id] { return s }
        let id = p.id
        let fetcher = Self.guardian.fetcher { refusal in Task { @MainActor in PluginHub.shared.block(id, refusal) } }
        let secrets = SourceSecrets(read: { Keychain.read("plugin." + id) }, write: { Keychain.write("plugin." + id, $0 ?? "") })
        let file = codeFile(p), settings = dir(p).appendingPathComponent("settings.json"), info = p.info
        let source: any OnlineSource
        switch p.format {
        case .lnreader:
            let code = try String(contentsOf: file, encoding: .utf8)
            source = try await LNReaderPlugin(info: info, code: code, settings: settings, secrets: secrets, fetcher: fetcher)
        case .paperback:
            let code = try String(contentsOf: file, encoding: .utf8)
            source = try await PaperbackExtension(info: info, code: code, stateFile: settings, secrets: secrets, userAgent: WebFind.browserUA, fetcher: fetcher)
        case .aidoku:
            source = try await Task.detached { try AidokuSource(info: info, package: file, settings: settings, secrets: secrets, fetcher: fetcher) }.value
        }
        guard plugin(p.id)?.allowed == true else { throw PluginRefusal(host: "", reason: "the plugin was blocked") }
        loaded[p.id] = source
        return source
    }

    /// The header that tells the image loader that a request belongs to a plugin, so the guard checks it.
    nonisolated static let header = "X-Libra-Plugin"

    nonisolated static func mark(_ request: URLRequest, _ id: String) -> URLRequest {
        var r = request
        r.setValue(id, forHTTPHeaderField: header)
        return r
    }

    /// Loads an image request of a plugin (a cover or a page) through the guard. A refusal blocks the plugin.
    nonisolated static func loadImage(_ request: URLRequest) async -> (Data, HTTPURLResponse)? {
        guard let id = request.value(forHTTPHeaderField: header) else { return nil }
        var r = request
        r.setValue(nil, forHTTPHeaderField: header)
        return try? await guardian.load(r) { refusal in Task { @MainActor in PluginHub.shared.block(id, refusal) } }
    }
}
