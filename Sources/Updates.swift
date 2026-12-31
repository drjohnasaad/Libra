import SwiftUI
import UIKit
import UserNotifications
import BackgroundTasks

/// Checks GitHub's latest Libra release (keyless, ETag-cached). The release body starts with "ios: X.Y" and "android: X.Y" lines.
@MainActor
final class UpdateChecker: ObservableObject {
    static let shared = UpdateChecker()
    nonisolated static let taskID = "com.johnsaad.libra.updatecheck"
    struct Release: Equatable { var version: String; var notes: String; var page: URL; var ipa: URL? }
    @Published var available: Release?

    var enabled: Bool {
        get { UserDefaults.standard.object(forKey: "checkUpdates") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "checkUpdates") }
    }
    nonisolated static var current: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0" }

    nonisolated static func newer(_ a: String, than b: String) -> Bool {
        let x = a.split(separator: ".").map { Int($0) ?? 0 }, y = b.split(separator: ".").map { Int($0) ?? 0 }
        for i in 0..<max(x.count, y.count) { let p = i < x.count ? x[i] : 0, q = i < y.count ? y[i] : 0; if p != q { return p > q } }
        return false
    }

    /// Returns the release when it is newer than this build and not skipped / snoozed.
    nonisolated static func fetch() async -> Release? {
        guard let url = URL(string: "https://api.github.com/repos/drjohnasaad/Libra/releases/latest") else { return nil }
        var r = URLRequest(url: url, timeoutInterval: 15)
        r.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        r.setValue("Libra-iOS", forHTTPHeaderField: "User-Agent")
        let ud = UserDefaults.standard
        if let e = ud.string(forKey: "update.etag") { r.setValue(e, forHTTPHeaderField: "If-None-Match") }
        guard let (data, resp) = try? await URLSession.shared.data(for: r), let http = resp as? HTTPURLResponse else { return nil }
        var body: Data?
        if http.statusCode == 304 { body = ud.data(forKey: "update.body") }
        else if http.statusCode == 200 {
            body = data
            ud.set(data, forKey: "update.body")
            if let e = http.value(forHTTPHeaderField: "ETag") { ud.set(e, forKey: "update.etag") }
        } else { return nil }   // 403/429 rate limit: try again next time
        guard let b = body, let o = try? JSONSerialization.jsonObject(with: b) as? [String: Any], (o["draft"] as? Bool) != true,
              let text = o["body"] as? String, let page = (o["html_url"] as? String).flatMap(URL.init(string:)) else { return nil }
        var ios: String?
        for line in text.components(separatedBy: .newlines).prefix(6) {
            let l = line.trimmingCharacters(in: .whitespaces).lowercased()
            if l.hasPrefix("ios:") { ios = String(l.dropFirst(4)).trimmingCharacters(in: .whitespaces) }
        }
        guard let v = ios, newer(v, than: current) else { return nil }
        if ud.string(forKey: "update.skip") == v { return nil }
        if let snooze = ud.object(forKey: "update.snooze") as? Date, snooze > Date() { return nil }
        let assets = (o["assets"] as? [[String: Any]]) ?? []
        let ipa = assets.first { (($0["name"] as? String) ?? "").lowercased().hasSuffix(".ipa") }?["browser_download_url"] as? String
        let notes = text.components(separatedBy: .newlines).filter { l in let x = l.lowercased(); return !x.hasPrefix("ios:") && !x.hasPrefix("android:") }.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        return Release(version: v, notes: notes, page: page, ipa: ipa.flatMap(URL.init(string:)))
    }

    func check() async {
        guard enabled else { return }
        if let rel = await Self.fetch() {
            available = rel
            Self.notifyOnce(rel)
        }
    }

    nonisolated static func notifyOnce(_ rel: Release) {
        let ud = UserDefaults.standard
        guard ud.string(forKey: "update.notified") != rel.version else { return }
        ud.set(rel.version, forKey: "update.notified")
        let c = UNMutableNotificationContent()
        c.title = "Libra \(rel.version) is available"
        c.body = "Tap to see what's new."
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "libra-update-\(rel.version)", content: c, trigger: nil))
    }

    /// Asked once, politely, after the first launch.
    func askPermissionIfNeeded() {
        guard enabled, !UserDefaults.standard.bool(forKey: "update.askedPermission") else { return }
        UserDefaults.standard.set(true, forKey: "update.askedPermission")
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    func remindLater() { UserDefaults.standard.set(Date().addingTimeInterval(3 * 86400), forKey: "update.snooze"); available = nil }
    func skip() { if let v = available?.version { UserDefaults.standard.set(v, forKey: "update.skip") }; available = nil }

    // Background refresh (BGAppRefreshTask)
    nonisolated static func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: taskID, using: nil) { task in
            schedule()
            let t = Task {
                if UserDefaults.standard.object(forKey: "checkUpdates") as? Bool ?? true, let rel = await fetch() { notifyOnce(rel) }
                task.setTaskCompleted(success: true)
            }
            task.expirationHandler = { t.cancel() }
        }
    }
    nonisolated static func schedule() {
        let r = BGAppRefreshTaskRequest(identifier: taskID)
        r.earliestBeginDate = Date().addingTimeInterval(12 * 3600)
        try? BGTaskScheduler.shared.submit(r)
    }
}

struct UpdateSheet: View {
    let release: UpdateChecker.Release
    @ObservedObject var checker = UpdateChecker.shared
    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Libra \(release.version) is available").font(.title2.bold())
                    Text("You have \(UpdateChecker.current).").foregroundColor(Theme.dim)
                    if !release.notes.isEmpty { Text(release.notes).font(.callout) }
                    Button { UIApplication.shared.open(release.ipa ?? release.page); checker.available = nil } label: {
                        Label(release.ipa == nil ? "Open release page" : "Download the new IPA", systemImage: "arrow.down.circle.fill").frame(maxWidth: .infinity).padding(6)
                    }.buttonStyle(.borderedProminent).tint(Theme.accent).foregroundColor(Palette.onAccent)
                    Text("Libra is installed outside the App Store, so the update opens in Safari; install it the same way you installed Libra.").font(.caption).foregroundColor(Theme.dim)
                    HStack {
                        Button("Remind me later") { checker.remindLater() }
                        Spacer()
                        Button("Skip this version") { checker.skip() }
                    }.foregroundColor(Theme.ink)
                }.padding(22).foregroundColor(Theme.ink)
            }
            .background(Theme.bg)
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}
