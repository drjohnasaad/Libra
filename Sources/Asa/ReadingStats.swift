// Libra 1.4: reading time, streak and history, in the look of Asabunko.
// The history list follows Asabunko's HistoryScreen (Stiven Gjekaj, GPL-3.0-or-later). Copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import SwiftUI
import WidgetKit

/// Seconds read on each day, on this device only.
enum ReadingStats {
    private static let key = "stats.secondsByDay"
    private static var started: Date?

    static func dayKey(_ d: Date) -> String {
        let c = Calendar.current.dateComponents([.year, .month, .day], from: d)
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }

    static var byDay: [String: Double] { (UserDefaults.standard.dictionary(forKey: key) as? [String: Double]) ?? [:] }

    static func start() { started = Date() }

    static func stop() {
        guard let s = started else { return }
        started = nil
        let secs = Date().timeIntervalSince(s)
        // A reader left open for hours is not reading: one session counts at most 3 hours.
        guard secs > 5 else { return }
        var all = byDay
        all[dayKey(Date()), default: 0] += min(secs, 3 * 3600)
        UserDefaults.standard.set(all, forKey: key)
    }

    static func seconds(on d: Date) -> Double { byDay[dayKey(d)] ?? 0 }

    static var streak: Int {
        var n = 0
        var d = Date()
        if seconds(on: d) < 60 { d = Calendar.current.date(byAdding: .day, value: -1, to: d) ?? d }
        while seconds(on: d) >= 60 {
            n += 1
            d = Calendar.current.date(byAdding: .day, value: -1, to: d) ?? d
        }
        return n
    }

    static func minutesText(_ s: Double) -> String {
        let m = Int(s / 60)
        return m >= 60 ? "\(m / 60) h \(m % 60) min" : "\(m) min"
    }
}

struct ReadingStatsView: View {
    @EnvironmentObject var store: LibraryStore

    private var last7: [(Date, Double)] {
        (0..<7).reversed().compactMap { i in Calendar.current.date(byAdding: .day, value: -i, to: Date()).map { ($0, ReadingStats.seconds(on: $0)) } }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                HStack(spacing: 12) {
                    stat("Today", ReadingStats.minutesText(ReadingStats.seconds(on: Date())))
                    stat("Streak", "\(ReadingStats.streak) day\(ReadingStats.streak == 1 ? "" : "s")")
                }
                HStack(spacing: 12) {
                    stat("This week", ReadingStats.minutesText(last7.reduce(0) { $0 + $1.1 }))
                    stat("All time", ReadingStats.minutesText(ReadingStats.byDay.values.reduce(0, +)))
                }
                VStack(alignment: .leading, spacing: 12) {
                    AsaSectionTitle(text: "The last 7 days")
                    let top = max(last7.map(\.1).max() ?? 0, 60)
                    HStack(alignment: .bottom, spacing: 10) {
                        ForEach(last7, id: \.0) { item in
                            let day = item.0, secs = item.1
                            VStack(spacing: 6) {
                                RoundedRectangle(cornerRadius: 6, style: .continuous)
                                    .fill(Calendar.current.isDateInToday(day) ? Palette.accent : Palette.accent.opacity(0.45))
                                    .frame(height: max(4, 120 * secs / top))
                                Text(day.formatted(.dateTime.weekday(.narrow))).font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
                            }
                            .frame(maxWidth: .infinity)
                            .accessibilityElement(children: .combine)
                            .accessibilityLabel("\(day.formatted(.dateTime.weekday(.wide))): \(ReadingStats.minutesText(secs))")
                        }
                    }
                    .frame(height: 150, alignment: .bottom)
                }
                .asaCard()
                HStack(spacing: 12) {
                    stat("Finished", "\(store.books.filter { $0.progress >= 0.995 }.count)")
                    stat("Reading now", "\(store.continueReading.count)")
                }
                Text("Reading time is counted while a book is open, on this device only.").font(Karla.font(13)).foregroundStyle(Palette.textSecondary)
            }
            .padding(asaGutter)
        }
        .asaScreen()
        .navigationTitle("Reading stats")
    }

    private func stat(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(Karla.font(13, .medium)).foregroundStyle(Palette.textSecondary)
            Text(value).font(Karla.font(24, .bold)).minimumScaleFactor(0.6).lineLimit(1)
        }
        .asaCard()
    }
}

/// The books that the user opened, by day, newest first.
struct HistoryView: View {
    @EnvironmentObject var store: LibraryStore

    var body: some View {
        List {
            ForEach(store.recentlyOpened.byDay { $0.lastOpened ?? .distantPast }, id: \.day) { group in
                Section(group.day.formatted(date: .complete, time: .omitted)) {
                    ForEach(group.items) { b in
                        Button { store.open(b) } label: {
                            HStack(spacing: 12) {
                                CoverView(title: b.title, author: b.author, url: store.coverURL(b), width: 44)
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(b.title).font(Karla.font(15, .bold)).lineLimit(2)
                                    Text((b.lastOpened ?? Date()).formatted(date: .omitted, time: .shortened) + " · \(Int(b.progress * 100))%")
                                        .font(Karla.font(12)).foregroundStyle(Palette.textSecondary)
                                    ProgressLine(value: b.progress)
                                }
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            if store.recentlyOpened.isEmpty {
                EmptyArt(covers: [], title: "No history yet", text: "The books that you open show here, day by day.")
            }
        }
        .asaForm()
        .navigationTitle("History")
        .asaScreen()
    }
}

/// Writes the first books of Continue reading for the widget, with small covers, into the App Group (Asabunko WidgetShelf).
@MainActor
enum WidgetShelf {
    private static var last: ReadingShelf?

    static func update(_ store: LibraryStore) {
        guard let folder = ReadingShelf.folder else { return }
        let books = Array(store.continueReading.prefix(3))
        let items = books.map { b -> ReadingShelf.Item in
            let place = ["comic", "pdf"].contains(b.format) || ["cbz", "cbr", "cb7", "cbt"].contains(b.format) ? "Page \(b.page + 1)" : "\(Int(b.progress * 100))% read"
            return ReadingShelf.Item(id: b.id, title: b.title, place: place, progress: b.progress, cover: ReadingShelf.coverName(b.id))
        }
        let new = ReadingShelf(items: items)
        if last == nil { last = ReadingShelf.load() }
        guard new != last else { return }
        last = new
        let covers = books.map { (store.coverURL($0), folder.appendingPathComponent(ReadingShelf.coverName($0.id))) }
        Task.detached(priority: .utility) {
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            for (source, target) in covers where !FileManager.default.fileExists(atPath: target.path) {
                guard let source else { continue }
                let data: Data? = source.isFileURL ? try? Data(contentsOf: source) : (try? await Net.session.data(from: source))?.0
                guard let data, let image = UIImage(data: data) else { continue }
                let scale = min(1, 300 / max(image.size.width, image.size.height, 1))
                let size = CGSize(width: image.size.width * scale, height: image.size.height * scale)
                let small = UIGraphicsImageRenderer(size: size).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
                try? small.jpegData(compressionQuality: 0.8)?.write(to: target)
            }
            let shown = Set(new.items.compactMap(\.cover))
            for name in (try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? [] where name.hasSuffix(".jpg") && !shown.contains(name) {
                try? FileManager.default.removeItem(at: folder.appendingPathComponent(name))
            }
            try? new.save()
            WidgetCenter.shared.reloadTimelines(ofKind: ReadingShelf.widgetKind)
        }
    }
}
