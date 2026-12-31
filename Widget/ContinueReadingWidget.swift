// Ported from Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko), Widget/ContinueReadingWidget.swift.
// Copyright (C) 2026 Stiven Gjekaj. Modifications for Libra copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import SwiftUI
import WidgetKit

@main
struct LibraWidgets: WidgetBundle {
    var body: some Widget { ContinueReadingWidget() }
}

/// The books that the user reads now, with their covers. A tap on a book opens it in the app.
struct ContinueReadingWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: ReadingShelf.widgetKind, provider: ShelfProvider()) { entry in
            ShelfView(entry: entry)
                .containerBackground(for: .widget) { Color("WidgetBackground") }
        }
        .configurationDisplayName("Continue reading")
        .description("The books that you read now.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct ShelfEntry: TimelineEntry {
    let date: Date
    let shelf: ReadingShelf
}

/// The app reloads the widget when the shelf changes, so the timeline has one entry and no time to reload.
struct ShelfProvider: TimelineProvider {
    func placeholder(in context: Context) -> ShelfEntry {
        ShelfEntry(date: .now, shelf: ReadingShelf(items: [ReadingShelf.Item(id: "sample", title: String(localized: "A quiet morning"), place: "Page 12", progress: 0.3)]))
    }

    func getSnapshot(in context: Context, completion: @escaping (ShelfEntry) -> Void) {
        let shelf = ReadingShelf.load()
        completion(shelf.items.isEmpty ? placeholder(in: context) : ShelfEntry(date: .now, shelf: shelf))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ShelfEntry>) -> Void) {
        completion(Timeline(entries: [ShelfEntry(date: .now, shelf: ReadingShelf.load())], policy: .never))
    }
}

struct ShelfView: View {
    let entry: ShelfEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        if entry.shelf.items.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                Image(systemName: "books.vertical").font(.title2).foregroundStyle(Color("WidgetAccent"))
                Text("Open a book in Libra to see it here.").font(.system(.footnote, design: .rounded))
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        } else if family == .systemSmall, let item = entry.shelf.items.first {
            BookCell(item: item, large: true)
                .widgetURL(ReadingShelf.link(to: item.id))
        } else {
            HStack(alignment: .top, spacing: 10) {
                ForEach(entry.shelf.items.prefix(3)) { item in
                    Link(destination: ReadingShelf.link(to: item.id)) { BookCell(item: item, large: false) }
                }
                ForEach(0..<max(0, 3 - entry.shelf.items.count), id: \.self) { _ in Color.clear }
            }
        }
    }
}

private struct BookCell: View {
    let item: ReadingShelf.Item
    let large: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            // The cover fills only the space that the text leaves. A filled image alone asks for its full size.
            Color.clear
                .overlay { cover }
                .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            Group {
                Text(item.title).font(.system(size: large ? 13 : 11, weight: .bold, design: .rounded)).lineLimit(1)
                if large { Text(item.place).font(.system(size: 11, design: .rounded)).foregroundStyle(.secondary).lineLimit(1) }
                ProgressView(value: item.progress).tint(Color("WidgetAccent"))
            }
            .layoutPriority(1)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Text(verbatim: "\(item.title), \(item.place)"))
    }

    @ViewBuilder
    private var cover: some View {
        if let name = item.cover, let file = ReadingShelf.folder?.appendingPathComponent(name), let image = UIImage(contentsOfFile: file.path) {
            Image(uiImage: image).resizable().scaledToFill()
        } else {
            Color("WidgetAccent").opacity(0.25).overlay(Image(systemName: "book.closed").foregroundStyle(Color("WidgetAccent")))
        }
    }
}
