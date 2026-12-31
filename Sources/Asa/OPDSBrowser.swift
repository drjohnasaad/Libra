// Ported from Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko), App/Sources/Screens/OPDSScreens.swift.
// Copyright (C) 2026 Stiven Gjekaj. Modifications for Libra copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import LibraCore
import SwiftUI

/// The network calls of the catalogs and servers that the user adds. Each call obeys the pirate-site blocklist.
/// A user name and a password in a catalog URL (https://user:pass@host/opds) go as HTTP Basic sign-in.
enum CatalogNet {
    struct Blocked: LocalizedError {
        var errorDescription: String? { "Libra doesn't open this site: it is on the list of sites that share books without permission." }
    }

    /// The request for a URL, without the user name and the password in the URL and with them as a header.
    static func request(_ url: URL) -> URLRequest {
        guard var parts = URLComponents(url: url, resolvingAgainstBaseURL: false), let user = parts.user else { return URLRequest(url: url) }
        let password = parts.password ?? ""
        parts.user = nil
        parts.password = nil
        var r = URLRequest(url: parts.url ?? url)
        r.setValue("Basic " + Data("\(user.removingPercentEncoding ?? user):\(password.removingPercentEncoding ?? password)".utf8).base64EncodedString(), forHTTPHeaderField: "Authorization")
        return r
    }

    /// A request for a link found inside a catalog. It keeps the sign-in of the catalog when it is on the same server.
    static func request(_ url: URL, catalog: URL) -> URLRequest {
        var r = URLRequest(url: url)
        let base = request(catalog)
        if let auth = base.value(forHTTPHeaderField: "Authorization"), let host = base.url, url.isOnServer(of: host) {
            r.setValue(auth, forHTTPHeaderField: "Authorization")
        }
        return r
    }

    static func data(for request: URLRequest) async throws -> Data {
        if SourceRegistry.shared.blocked(request.url) { throw Blocked() }
        var r = request
        r.setValue("Libra/1.4 (iOS e-book reader)", forHTTPHeaderField: "User-Agent")
        let (data, response) = try await Net.session.data(for: r)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw URLError(http.statusCode == 401 ? .userAuthenticationRequired : .badServerResponse)
        }
        return data
    }

    /// The catalog URL as the user sees it, with no password.
    static func display(_ url: URL) -> String {
        guard var parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return url.absoluteString }
        parts.password = nil
        return parts.string ?? url.absoluteString
    }
}

extension OPDSError: LocalizedError {
    public var errorDescription: String? { "The address does not give an OPDS feed. Check the URL of the catalog." }
}

/// The OPDS catalogs and the Suwayomi server, in one list (Discover and Settings open it).
struct CatalogsHomeView: View {
    @EnvironmentObject var store: LibraryStore
    @ObservedObject private var suwayomi = SuwayomiSettings.shared

    var body: some View {
        List {
            Section {
                if store.opdsCatalogs.isEmpty {
                    Text("Add a catalog in Settings › OPDS catalogs: Calibre-web, Komga, Kavita, Project Gutenberg and other OPDS 1.2 or 2.0 feeds.")
                        .font(Karla.font(14)).foregroundStyle(Palette.textSecondary)
                }
                ForEach(store.opdsCatalogs, id: \.self) { u in
                    NavigationLink { OPDSFeedScreen(catalog: u, url: u, title: u.host ?? "Catalog") } label: {
                        Label { VStack(alignment: .leading, spacing: 2) {
                            Text(u.host ?? "Catalog").font(Karla.font(16, .medium))
                            Text(CatalogNet.display(u)).font(Karla.font(12)).foregroundStyle(Palette.textSecondary).lineLimit(1)
                        } } icon: { Image(systemName: "books.vertical") }
                    }
                }
            } header: { Text("OPDS catalogs") } footer: {
                Text("Browse your catalogs page by page, search them, download books to My Shelf, and read comics from Komga or Kavita page by page.")
            }
            Section {
                if let url = suwayomi.url {
                    NavigationLink { SuwayomiSourcesView() } label: {
                        Label { VStack(alignment: .leading, spacing: 2) {
                            Text("Suwayomi server").font(Karla.font(16, .medium))
                            Text(url.absoluteString).font(Karla.font(12)).foregroundStyle(Palette.textSecondary).lineLimit(1)
                        } } icon: { Image(systemName: "server.rack") }
                    }
                } else {
                    NavigationLink { SuwayomiSettingsView() } label: { Label("Connect your Suwayomi server", systemImage: "server.rack") }
                }
            } header: { Text("Your own server") } footer: {
                Text("Suwayomi runs on your own computer. Libra only talks to the server you enter; it has no plugin or extension store.")
            }
        }
        .asaForm()
        .navigationTitle("Catalogs")
        .asaScreen()
    }
}

/// One page of an OPDS catalog: links, groups, books, the next page and the search of the catalog.
struct OPDSFeedScreen: View {
    let catalog: URL
    let url: URL
    let title: String
    @State private var feed: OPDSFeed?
    @State private var results: OPDSFeed?
    @State private var loading = false
    @State private var loadingMore = false
    @State private var error: String?
    @State private var query = ""

    private var shown: OPDSFeed? { results ?? feed }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                if let error, shown == nil {
                    VStack(spacing: 12) {
                        Text("The catalog did not open").font(Karla.font(18, .bold))
                        Text(error).font(Karla.font(14)).foregroundStyle(Palette.textSecondary).multilineTextAlignment(.center)
                        Button("Try again") { Task { await load() } }.buttonStyle(PillButtonStyle())
                    }.frame(maxWidth: .infinity).padding(.top, 60)
                }
                if loading && shown == nil { ProgressView().frame(maxWidth: .infinity).padding(.top, 80) }
                if let shown { content(shown) }
                if let next = shown?.next {
                    Button { Task { await loadMore(next) } } label: {
                        if loadingMore { ProgressView() } else { Text("Load more") }
                    }
                    .buttonStyle(PillButtonStyle()).frame(maxWidth: .infinity)
                    .disabled(loadingMore)
                }
            }
            .padding(.top, 8)
            .padding(.horizontal, asaGutter)
            .padding(.bottom, 32)
        }
        .asaScreen()
        .navigationTitle(results != nil ? "Results" : feed?.title ?? title)
        .navigationBarTitleDisplayMode(.inline)
        .modifier(OPDSSearchModifier(enabled: feed?.search != nil, query: $query, onSubmit: { Task { await search() } }, onClear: { results = nil }))
        .task { if feed == nil && !loading { await load() } }
        .refreshable { await load() }
    }

    @ViewBuilder
    private func content(_ feed: OPDSFeed) -> some View {
        VStack(alignment: .leading, spacing: 24) {
            if !feed.navigation.isEmpty { links(feed.navigation) }
            ForEach(Array(feed.groups.enumerated()), id: \.offset) { _, group in
                VStack(alignment: .leading, spacing: 12) {
                    if !group.title.isEmpty { AsaSectionTitle(text: group.title) }
                    if !group.navigation.isEmpty { links(group.navigation) }
                    if !group.publications.isEmpty { grid(group.publications) }
                }
            }
            if !feed.publications.isEmpty { grid(feed.publications) }
            if feed.navigation.isEmpty && feed.publications.isEmpty && feed.groups.isEmpty {
                ContentUnavailableView("Nothing here", systemImage: "tray", description: Text("This page of the catalog is empty."))
            }
        }
    }

    private func links(_ links: [OPDSLink]) -> some View {
        VStack(spacing: 0) {
            ForEach(links.filter { !SourceRegistry.shared.blocked($0.url) }, id: \.self) { link in
                NavigationLink { OPDSFeedScreen(catalog: catalog, url: link.url, title: link.title) } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(link.title).font(Karla.font(16, .medium))
                            if let summary = link.summary {
                                Text(summary).font(Karla.font(13)).foregroundStyle(Palette.textSecondary).lineLimit(1)
                            }
                        }
                        Spacer()
                        Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.textSecondary)
                    }
                    .padding(.vertical, 12)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                if link != links.last { Divider().overlay(Palette.outline) }
            }
        }
        .padding(.horizontal, 16)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: asaCorner, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: asaCorner, style: .continuous).stroke(Palette.outline, lineWidth: 0.5))
    }

    private func grid(_ publications: [OPDSPublication]) -> some View {
        CoverGrid(
            items: publications.filter { p in !p.acquisitions.contains { SourceRegistry.shared.blocked($0.url) } },
            title: \.title,
            subtitle: \.author,
            cover: { $0.image.map { CatalogNet.request($0, catalog: catalog) } },
            destination: { PublicationScreen(catalog: catalog, publication: $0) }
        )
    }

    private func fetch(_ u: URL) async throws -> OPDSFeed {
        let r = u == catalog ? CatalogNet.request(u) : CatalogNet.request(u, catalog: catalog)
        return try OPDS.parse(try await CatalogNet.data(for: r), base: r.url ?? u)
    }

    private func load() async {
        loading = true; error = nil
        defer { loading = false }
        do { feed = try await fetch(url) } catch { self.error = error.localizedDescription }
    }

    private func loadMore(_ next: URL) async {
        loadingMore = true
        defer { loadingMore = false }
        guard let more = try? await fetch(next) else { return }
        if results != nil {
            results?.publications += more.publications; results?.navigation += more.navigation; results?.next = more.next
        } else {
            feed?.publications += more.publications; feed?.navigation += more.navigation; feed?.next = more.next
        }
    }

    private func search() async {
        guard let search = feed?.search, !query.isEmpty else { return }
        loading = true
        defer { loading = false }
        do {
            let template: String?
            switch search {
            case let .template(text): template = text
            case let .description(u): template = OPDS.openSearchTemplate(try await CatalogNet.data(for: CatalogNet.request(u, catalog: catalog)))
            }
            guard let template, let u = OPDS.searchURL(template: template, query: query) else { throw OPDSError.notAFeed }
            results = try await fetch(u)
        } catch { self.error = error.localizedDescription }
    }
}

/// The search field, only when the page of the catalog can search.
private struct OPDSSearchModifier: ViewModifier {
    let enabled: Bool
    @Binding var query: String
    let onSubmit: () -> Void
    let onClear: () -> Void

    func body(content: Content) -> some View {
        if enabled {
            content
                .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always))
                .onSubmit(of: .search, onSubmit)
                .onChange(of: query) { _, text in if text.isEmpty { onClear() } }
        } else {
            content
        }
    }
}

/// One book of a catalog, with a button to read it now (page streaming) and a button to download it to My Shelf.
struct PublicationScreen: View {
    let catalog: URL
    let publication: OPDSPublication
    @EnvironmentObject var store: LibraryStore
    @AppStorage("comics.defaultMode") private var defaultMode = ReadingMode.leftToRight.rawValue
    @State private var reading = false
    @State private var page = 0
    @State private var mode = ReadingMode.leftToRight

    private var key: String? { publication.download.map { CatalogNet.request($0.url, catalog: catalog).url?.absoluteString ?? $0.url.absoluteString } }
    private var downloaded: Bool { key.map { k in store.books.contains { $0.origin == k } } ?? false }
    private var downloading: Bool { key.map { store.downloads[$0] != nil } ?? false }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack(alignment: .top, spacing: 16) {
                    RemoteCover(request: publication.image.map { CatalogNet.request($0, catalog: catalog) }, title: publication.title)
                        .frame(width: 120)
                    VStack(alignment: .leading, spacing: 6) {
                        Text(publication.title).font(Karla.font(20, .bold))
                        if let author = publication.author { Text(author).font(Karla.font(15)).foregroundStyle(Palette.textSecondary) }
                        if let stream = publication.stream, stream.count > 0 {
                            Text("\(stream.count) pages").font(Karla.font(13)).foregroundStyle(Palette.textSecondary)
                        }
                    }
                }
                HStack(spacing: 12) {
                    if publication.stream != nil { Button("Read now") { reading = true }.buttonStyle(PillButtonStyle()) }
                    if let download = publication.download {
                        Button(downloaded ? "On My Shelf" : downloading ? "Downloading…" : "Download") {
                            let r = CatalogNet.request(download.url, catalog: catalog)
                            Task {
                                await store.addByLink(r.url ?? download.url, title: publication.title, open: false,
                                                      headers: r.value(forHTTPHeaderField: "Authorization").map { ["Authorization": $0] } ?? [:])
                            }
                        }
                        .buttonStyle(PillButtonStyle())
                        .disabled(downloading || downloaded)
                    }
                }
                if publication.stream == nil && publication.download == nil {
                    Text("Libra cannot read the files of this book.").font(Karla.font(14)).foregroundStyle(Palette.textSecondary)
                }
                if let summary = publication.summary { Text(summary).font(Karla.font(15)).foregroundStyle(Palette.textPrimary.opacity(0.9)) }
            }
            .padding(asaGutter)
        }
        .asaScreen()
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            mode = ReadingMode(rawValue: defaultMode) ?? .leftToRight
            if let stream = publication.stream { page = stream.startPage }
        }
        .fullScreenCover(isPresented: $reading) {
            PageReader(title: publication.title, content: streamContent, page: $page, mode: $mode)
        }
        // A short time after the last turn, a Komga server gets the page. Kavita keeps it by itself.
        .task(id: page) {
            guard reading, let base = publication.stream?.komgaProgress(page: page), let u = base.url else { return }
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            guard !Task.isCancelled else { return }
            var r = CatalogNet.request(u, catalog: catalog)
            r.httpMethod = base.httpMethod
            r.httpBody = base.httpBody
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            _ = try? await CatalogNet.data(for: r)
        }
    }

    private var streamContent: PageContent? {
        guard let stream = publication.stream else { return nil }
        return .images((0..<stream.count).compactMap { stream.url(page: $0) }.map { .remote(CatalogNet.request($0, catalog: catalog)) })
    }
}
