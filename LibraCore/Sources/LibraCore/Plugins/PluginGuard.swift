// Libra 1.5: the legal-sources guard for plugins. Copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.
//
// John's standing rule: no pirate or unlicensed sources. A plugin may run only while every host it contacts is a host of
// Libra's legal source registry (Shared/sources.json) or of the curated allowlist (Shared/plugin_allowlist.json), and is
// not on the pirate blocklist. The check runs on every request a plugin makes, on every redirect, and on every image the
// app loads for it. There is deliberately no setting that turns it off.

import Foundation

/// The answer of the guard for one address.
public struct PluginVerdict: Sendable, Equatable {
    public let allowed: Bool
    /// Why, in a few words: the name of the licensed source, "your own server", or why it is refused.
    public let reason: String
    public let host: String

    public init(allowed: Bool, reason: String, host: String) {
        self.allowed = allowed
        self.reason = reason
        self.host = host
    }
}

/// The error of a request that the guard refused.
public struct PluginRefusal: Error, LocalizedError, Sendable, Equatable {
    public let host: String
    public let reason: String
    public init(host: String, reason: String) {
        self.host = host
        self.reason = reason
    }
    public var errorDescription: String? { "Blocked by Libra: \(host.isEmpty ? "this address" : host) is not a licensed source (\(reason))." }
}

public final class PluginGuard: @unchecked Sendable {
    private struct Allowlist: Decodable {
        struct Source: Decodable { let id: String; let name: String; let hosts: [String]; let note: String }
        struct Hosts: Decodable { let hosts: [String] }
        struct Suffixes: Decodable { let suffixes: [String] }
        struct IDs: Decodable { let ids: [String] }
        struct Entries: Decodable { let entries: [String] }
        let sources: [Source]
        let ownServers: Suffixes
        let selfHosted: IDs
        let registryExclude: Hosts
        let codeHosts: Hosts
        let blocklist: Entries
    }
    private struct Registry: Decodable {
        struct Entry: Decodable { let name: String; let url: String?; let site: String? }
        let sources: [Entry]
        let blocklist: [String]?
    }

    /// One licensed host and the source it belongs to.
    public struct LicensedHost: Sendable, Hashable { public let host: String; public let source: String; public let note: String }

    public let licensed: [LicensedHost]
    public let blocklist: [String]
    public let codeHosts: [String]
    public let selfHostedIDs: Set<String>
    private let localSuffixes: [String]

    /// `allowlist` is plugin_allowlist.json, `registry` is sources.json. `extraBlocked` adds the app's other pirate lists.
    public init(allowlist: Data, registry: Data, extraBlocked: [String] = []) {
        let list = try? JSONDecoder().decode(Allowlist.self, from: allowlist)
        let reg = try? JSONDecoder().decode(Registry.self, from: registry)
        let exclude = Set((list?.registryExclude.hosts ?? []).map { $0.lowercased() })
        var hosts: [LicensedHost] = []
        for source in list?.sources ?? [] {
            for host in source.hosts { hosts.append(LicensedHost(host: host.lowercased(), source: source.name, note: source.note)) }
        }
        for entry in reg?.sources ?? [] {
            for text in [entry.url, entry.site].compactMap({ $0 }) {
                guard let host = URL(string: text.replacingOccurrences(of: "{q}", with: ""))?.host?.lowercased(), !exclude.contains(host) else { continue }
                let bare = host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
                hosts.append(LicensedHost(host: bare, source: entry.name, note: "Libra's legal source registry"))
            }
        }
        var seen = Set<String>()
        licensed = hosts.filter { seen.insert($0.host).inserted }
        // An empty list would let everything through, so a broken file falls back to Libra's own pirate list.
        let fallback = ["libgen", "annas-archive", "z-lib", "zlibrary", "mangadex", "mangakakalot", "manganato", "bato.to", "novelfull", "lightnovelpub"]
        blocklist = Array(Set(((list?.blocklist.entries ?? fallback) + (reg?.blocklist ?? []) + extraBlocked).map { $0.lowercased() }.filter { !$0.isEmpty }))
        codeHosts = (list?.codeHosts.hosts ?? ["raw.githubusercontent.com", "github.com", "github.io"]).map { $0.lowercased() }
        selfHostedIDs = Set(list?.selfHosted.ids ?? [])
        localSuffixes = list?.ownServers.suffixes ?? [".local", ".lan", ".home.arpa"]
    }

    private static func under(_ host: String, _ domain: String) -> Bool { host == domain || host.hasSuffix("." + domain) }

    /// The blocklist entry that the address holds, or nil.
    public func pirateMatch(_ text: String) -> String? {
        let s = text.lowercased()
        return blocklist.first { s.contains($0) }
    }

    /// True for an address of the user's own network: a private or local IP address, or a local name.
    public func isOwnServer(_ host: String) -> Bool {
        let h = host.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
        if h == "localhost" || h == "::1" { return true }
        if localSuffixes.contains(where: { h.hasSuffix($0) }) { return true }
        let parts = h.split(separator: ".").compactMap { Int($0) }
        if parts.count == 4, h.split(separator: ".").count == 4 {
            switch (parts[0], parts[1]) {
            case (10, _), (127, _), (192, 168): return true
            case (172, 16...31): return true
            case (100, 64...127): return true
            case (169, 254): return true
            default: return false
            }
        }
        if h.contains(":") { return h.hasPrefix("fc") || h.hasPrefix("fd") || h.hasPrefix("fe80") }
        return false
    }

    /// The verdict for one address that a plugin wants to contact.
    public func verdict(for url: URL?) -> PluginVerdict {
        guard let url, let scheme = url.scheme?.lowercased() else { return PluginVerdict(allowed: false, reason: "not a web address", host: "") }
        let host = url.host?.lowercased() ?? ""
        // Files the plugin itself wrote (Aidoku's processed pages) stay on the device.
        if scheme == "file" { return PluginVerdict(allowed: true, reason: "on this device", host: "") }
        guard scheme == "https" || scheme == "http", !host.isEmpty else { return PluginVerdict(allowed: false, reason: "not a web address", host: host) }
        if let match = pirateMatch(url.absoluteString) { return PluginVerdict(allowed: false, reason: "on the pirate-site blocklist (\(match))", host: host) }
        if isOwnServer(host) { return PluginVerdict(allowed: true, reason: "your own server", host: host) }
        if let hit = licensed.first(where: { Self.under(host, $0.host) }) { return PluginVerdict(allowed: true, reason: hit.source, host: host) }
        return PluginVerdict(allowed: false, reason: "not on Libra's list of licensed sources", host: host)
    }

    /// Throws when a plugin may not contact the address.
    public func check(_ url: URL?) throws {
        let v = verdict(for: url)
        if !v.allowed { throw PluginRefusal(host: v.host, reason: v.reason) }
    }

    /// True for a place that a repository list or plugin code may be downloaded from (code, never content).
    public func isCodeHost(_ url: URL?) -> Bool {
        guard let host = url?.host?.lowercased(), url?.scheme?.lowercased() == "https" || url?.scheme?.lowercased() == "http" else { return false }
        if let url, pirateMatch(url.absoluteString) != nil { return false }
        return codeHosts.contains { Self.under(host, $0) } || verdict(for: url).allowed
    }

    // MARK: Install check

    /// The hosts of the web addresses written in plugin code (JavaScript text or the strings of a WebAssembly file).
    public static func hosts(inCode data: Data) -> [String] {
        let text = String(decoding: data.map { (32...126).contains($0) ? $0 : 32 }, as: UTF8.self)
        guard let re = try? NSRegularExpression(pattern: "https?://([A-Za-z0-9.-]+\\.[A-Za-z]{2,})", options: []) else { return [] }
        let ns = text as NSString
        var out: [String] = []
        var seen = Set<String>()
        for m in re.matches(in: text, range: NSRange(location: 0, length: ns.length)) {
            let host = ns.substring(with: m.range(at: 1)).lowercased()
            if seen.insert(host).inserted { out.append(host) }
        }
        return out
    }

    /// Whether a plugin may be installed and run. `sites` are the sites its list or manifest names (empty for Paperback).
    /// `codeHosts` are the hosts written in its code. A plugin that passes still meets `verdict(for:)` on every request.
    public func installVerdict(id: String, sites: [URL], codeHosts: [String]) -> PluginVerdict {
        for site in sites {
            if let match = pirateMatch(site.absoluteString) {
                return PluginVerdict(allowed: false, reason: "its site is on the pirate-site blocklist (\(match))", host: site.host ?? "")
            }
        }
        for host in codeHosts {
            if let match = pirateMatch(host) { return PluginVerdict(allowed: false, reason: "its code contacts a pirate site (\(match))", host: host) }
        }
        if selfHostedIDs.contains(id) {
            return PluginVerdict(allowed: true, reason: "your own server only", host: "")
        }
        if !sites.isEmpty {
            for site in sites {
                let v = verdict(for: site)
                if !v.allowed { return PluginVerdict(allowed: false, reason: "\(v.host) is not on Libra's list of licensed sources", host: v.host) }
            }
            return verdict(for: sites[0])
        }
        let named = codeHosts.map { verdict(for: URL(string: "https://\($0)/")) }
        if let first = named.first(where: \.allowed) { return first }
        return PluginVerdict(allowed: false, reason: "it names no licensed site", host: codeHosts.first ?? "")
    }

    // MARK: The guarded network

    private static let session: URLSession = {
        let c = URLSessionConfiguration.default
        c.timeoutIntervalForRequest = 30
        c.httpAdditionalHeaders = ["User-Agent": "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"]
        return URLSession(configuration: c)
    }()

    /// Checks each redirect of one request with the guard.
    private final class RedirectCheck: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
        let guardian: PluginGuard
        var refusal: PluginRefusal?
        init(_ guardian: PluginGuard) { self.guardian = guardian }
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            let v = guardian.verdict(for: request.url)
            if v.allowed { completionHandler(request) } else {
                refusal = PluginRefusal(host: v.host, reason: v.reason)
                completionHandler(nil)
            }
        }
    }

    /// Loads a request of a plugin: the address and every redirect must pass the guard. `refused` hears each refusal.
    public func load(_ request: URLRequest, refused: (@Sendable (PluginRefusal) -> Void)? = nil) async throws -> (Data, HTTPURLResponse) {
        let v = verdict(for: request.url)
        if !v.allowed {
            let r = PluginRefusal(host: v.host, reason: v.reason)
            refused?(r)
            throw r
        }
        if request.url?.isFileURL == true {
            let data = try Data(contentsOf: request.url!)
            return (data, HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!)
        }
        let check = RedirectCheck(self)
        let (data, response) = try await Self.session.data(for: request, delegate: check)
        if let r = check.refusal { refused?(r); throw r }
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        return (data, http)
    }

    /// The fetcher that a plugin runtime gets: every request goes through `load`.
    public func fetcher(refused: @escaping @Sendable (PluginRefusal) -> Void) -> Fetcher {
        { [self] request in try await self.load(request, refused: refused) }
    }
}

/// What the install check reads from a plugin before it may run.
public enum PluginInspect {
    /// An Aidoku package (.aix): the sites of its source.json and the hosts written in its main.wasm.
    public static func aidoku(_ file: URL) throws -> (sites: [URL], codeHosts: [String]) {
        var manifest: Data?, wasm: Data?
        try ArchiveReader.forEachFile(in: file) { entry, read in
            let path = entry.path.hasPrefix("Payload/") ? String(entry.path.dropFirst(8)) : entry.path
            if path == "source.json" { manifest = try read() }
            if path == "main.wasm" { wasm = try read() }
        }
        guard let manifest, let wasm else { throw PluginRefusal(host: "", reason: "the package has no main.wasm or source.json") }
        struct Manifest: Decodable { struct Info: Decodable { let url: String?; let urls: [String]? }; let info: Info }
        let info = try JSONDecoder().decode(Manifest.self, from: manifest).info
        let sites = ((info.urls ?? []) + [info.url].compactMap { $0 }).compactMap { URL(string: $0) }
        return (sites, PluginGuard.hosts(inCode: wasm))
    }

    /// A JavaScript plugin (LNReader or Paperback): the hosts written in its code.
    public static func script(_ code: Data) -> [String] { PluginGuard.hosts(inCode: code) }
}
