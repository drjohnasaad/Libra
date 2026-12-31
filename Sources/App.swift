import SwiftUI
import UniformTypeIdentifiers

@main
struct LibraApp: App {
    @StateObject private var store = LibraryStore.shared
    @StateObject private var router = Router.shared

    init() {
        UpdateChecker.register()
        // 1.4: the warm dark / paper look of Asabunko, with Karla in the bars.
        let a = UINavigationBarAppearance()
        a.configureWithOpaqueBackground()
        a.backgroundColor = Palette.uiBackground
        a.shadowColor = .clear
        a.titleTextAttributes = [.foregroundColor: Palette.uiText, .font: Karla.uiFont(17, .bold)]
        a.largeTitleTextAttributes = [.foregroundColor: Palette.uiText, .font: Karla.uiFont(32, .bold)]
        UINavigationBar.appearance().standardAppearance = a
        UINavigationBar.appearance().scrollEdgeAppearance = a
        UINavigationBar.appearance().compactAppearance = a
        let t = UITabBarAppearance()
        t.configureWithOpaqueBackground()
        t.backgroundColor = Palette.uiBackground
        for item in [t.stackedLayoutAppearance, t.inlineLayoutAppearance, t.compactInlineLayoutAppearance] {
            item.normal.titleTextAttributes = [.font: Karla.uiFont(10, .medium)]
            item.selected.titleTextAttributes = [.font: Karla.uiFont(10, .bold), .foregroundColor: Palette.uiAccent]
            item.selected.iconColor = Palette.uiAccent
        }
        UITabBar.appearance().standardAppearance = t
        UITabBar.appearance().scrollEdgeAppearance = t
        UITableView.appearance().backgroundColor = .clear
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(store)
                .environmentObject(router)
                .font(Karla.font(16))
                .asaScreen()
                .onOpenURL { url in
                    if let id = ReadingShelf.book(in: url) { if let b = store.book(id) { store.open(b) } }
                    else if url.isFileURL { store.importFile(url) }
                    else if url.scheme == "http" || url.scheme == "https" { Task { await store.addByLink(url) } }
                }
        }
    }
}

/// Central place for sheets, so the reader can always be presented (a showing sheet is closed first).
@MainActor
final class Router: ObservableObject {
    static let shared = Router()
    enum AppSheet: Identifiable {
        case detail(Work)
        case browser(URL, String)
        var id: String {
            switch self {
            case .detail(let w): return "d-" + w.id
            case .browser(let u, _): return "b-" + u.absoluteString
            }
        }
    }
    @Published var sheet: AppSheet?
    @Published var tab = 0
    @Published var searchQuery = ""
    @Published var searchTrigger = 0

    func show(_ b: CatalogBook) { sheet = .detail(Work(title: b.title, author: b.author, books: [b])) }
    func browse(_ u: URL, _ name: String = "") { sheet = .browser(u, name) }
    func search(_ q: String) { searchQuery = q; tab = 1; searchTrigger += 1 }
}

struct RootView: View {
    @EnvironmentObject var store: LibraryStore
    @EnvironmentObject var router: Router

    var body: some View {
        TabView(selection: $router.tab) {
            DiscoverView().tabItem { Label("Discover", systemImage: "books.vertical") }.tag(0)
            SearchView().tabItem { Label("Search", systemImage: "magnifyingglass") }.tag(1)
            MyShelfView().tabItem { Label("My Shelf", systemImage: "bookmark") }.tag(2)
            DeepMineView().tabItem { Label("Deep mine", systemImage: "text.magnifyingglass") }.tag(3)
            SettingsView().tabItem { Label("Settings", systemImage: "gearshape") }.tag(4)
        }
        .sheet(item: $router.sheet) { s in
            Group {
                switch s {
                case .detail(let w): BookDetailView(work: w)
                case .browser(let u, let n): BrowserView(start: u, siteName: n)
                }
            }
            .environmentObject(store).environmentObject(router).asaScheme()
        }
        .fullScreenCover(item: $store.reading) { r in ReaderHost(request: r).environmentObject(store) }
        .background(UpdateHost())
        .alert("Libra", isPresented: Binding(get: { store.lastError != nil }, set: { if !$0 { store.lastError = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(store.lastError ?? "") }
    }
}

/// Shows the update sheet when a newer release is found (checked at launch and daily in the background).
struct UpdateHost: View {
    @ObservedObject var checker = UpdateChecker.shared
    var body: some View {
        Color.clear
            .sheet(isPresented: Binding(get: { checker.available != nil }, set: { if !$0 { checker.available = nil } })) {
                if let r = checker.available { UpdateSheet(release: r).asaScheme() }
            }
            .task {
                try? await Task.sleep(nanoseconds: 2_000_000_000)
                UpdateChecker.shared.askPermissionIfNeeded()
                await UpdateChecker.shared.check()
                UpdateChecker.schedule()
            }
    }
}
