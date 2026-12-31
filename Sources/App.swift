import SwiftUI
import UniformTypeIdentifiers

@main
struct LibraApp: App {
    @StateObject private var store = LibraryStore.shared
    @StateObject private var router = Router.shared

    init() {
        UpdateChecker.register()
        let a = UINavigationBarAppearance()
        a.configureWithOpaqueBackground()
        a.backgroundColor = UIColor(Theme.bg)
        a.titleTextAttributes = [.foregroundColor: UIColor.white]
        a.largeTitleTextAttributes = [.foregroundColor: UIColor.white]
        UINavigationBar.appearance().standardAppearance = a
        UINavigationBar.appearance().scrollEdgeAppearance = a
        let t = UITabBarAppearance()
        t.configureWithOpaqueBackground()
        t.backgroundColor = UIColor(Theme.bg)
        UITabBar.appearance().standardAppearance = t
        UITabBar.appearance().scrollEdgeAppearance = t
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(store)
                .environmentObject(router)
                .preferredColorScheme(.dark)
                .tint(.white)
                .onOpenURL { url in
                    if url.isFileURL { store.importFile(url) }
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
            .environmentObject(store).environmentObject(router).preferredColorScheme(.dark)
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
                if let r = checker.available { UpdateSheet(release: r).preferredColorScheme(.dark) }
            }
            .task {
                try? await Task.sleep(nanoseconds: 2_000_000_000)
                UpdateChecker.shared.askPermissionIfNeeded()
                await UpdateChecker.shared.check()
                UpdateChecker.schedule()
            }
    }
}
