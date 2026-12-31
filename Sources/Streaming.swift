import SwiftUI

/// Runs an async job with a hard deadline. The job keeps no caller waiting: after `seconds` the caller gets nil.
enum Timeout {
    final class Once {
        private var done = false
        private let lock = NSLock()
        func claim() -> Bool { lock.lock(); defer { lock.unlock() }; if done { return false }; done = true; return true }
    }

    static func run<T>(_ seconds: Double, _ op: @escaping () async -> T) async -> T? {
        let once = Once()
        return await withCheckedContinuation { (c: CheckedContinuation<T?, Never>) in
            let t = Task { let v = await op(); if once.claim() { c.resume(returning: v) } }
            Task {
                try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
                if once.claim() { t.cancel(); c.resume(returning: nil) }
            }
        }
    }
}

/// Small async gate: at most N jobs at a time (used for background link checks).
actor Gate {
    private var free: Int
    private var waiters: [CheckedContinuation<Void, Never>] = []
    init(_ n: Int) { free = n }
    func wait() async {
        if free > 0 { free -= 1; return }
        await withCheckedContinuation { waiters.append($0) }
    }
    func signal() {
        if waiters.isEmpty { free += 1 } else { waiters.removeFirst().resume() }
    }
}

/// Progress of a streamed search: one chip per source (spinner → count, or ✕ on failure / timeout), a Stop button.
@MainActor
final class SearchProgress: ObservableObject {
    enum State: Equatable { case running, done(Int), failed, stopped }
    struct Source: Identifiable, Equatable { let id: String; let label: String; var state: State }

    @Published var sources: [Source] = []
    @Published var running = false
    var task: Task<Void, Never>?

    var finished: Int { sources.filter { $0.state != .running }.count }
    var fraction: Double { sources.isEmpty ? 0 : Double(finished) / Double(sources.count) }

    func start(_ list: [(String, String)]) {
        task?.cancel()
        sources = list.map { Source(id: $0.0, label: $0.1, state: .running) }
        running = !list.isEmpty
    }
    func add(_ id: String, _ label: String) {
        if !sources.contains(where: { $0.id == id }) { sources.append(Source(id: id, label: label, state: .running)); running = true }
    }
    func done(_ id: String, _ count: Int) { set(id, .done(count)) }
    func fail(_ id: String) { set(id, .failed) }
    private func set(_ id: String, _ s: State) {
        guard let i = sources.firstIndex(where: { $0.id == id }), sources[i].state == .running else { return }
        sources[i].state = s
        if !sources.contains(where: { $0.state == .running }) { running = false }
    }
    func stop() {
        task?.cancel()
        for i in sources.indices where sources[i].state == .running { sources[i].state = .stopped }
        running = false
    }
    func reset() { task?.cancel(); sources = []; running = false }
}

/// "62% · 5 of 8 sources · 31 results" with a bar, Stop, and per-source chips.
struct SearchProgressView: View {
    @ObservedObject var progress: SearchProgress
    var results: Int
    var extra: String = ""

    var body: some View {
        if !progress.sources.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 10) {
                    ProgressView(value: progress.fraction).tint(Theme.accent).animation(.easeOut(duration: 0.25), value: progress.fraction)
                    if progress.running {
                        Button { progress.stop() } label: { Label("Stop", systemImage: "stop.circle.fill").labelStyle(.titleAndIcon).font(.caption.bold()) }
                            .buttonStyle(.bordered).tint(Theme.accent)
                    }
                }
                Text(summary).font(.caption).foregroundColor(Theme.dim)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(progress.sources) { s in chip(s) }
                    }
                }
            }
        }
    }

    var summary: String {
        var s = "\(Int(progress.fraction * 100))% · \(progress.finished) of \(progress.sources.count) sources · \(results) result\(results == 1 ? "" : "s")"
        if !extra.isEmpty { s += " · " + extra }
        return s
    }

    func chip(_ s: SearchProgress.Source) -> some View {
        HStack(spacing: 4) {
            switch s.state {
            case .running: ProgressView().scaleEffect(0.6).frame(width: 12, height: 12)
            case .done(let n): Text("\(n)").bold()
            case .failed: Image(systemName: "xmark").font(.caption2.bold())
            case .stopped: Image(systemName: "pause.fill").font(.caption2)
            }
            Text(s.label).lineLimit(1)
        }
        .font(.caption2)
        .padding(.horizontal, 8).padding(.vertical, 5)
        .background(Capsule().fill(Theme.card))
        .foregroundColor(s.state == .failed ? Theme.dim : Theme.ink)
        .transition(.scale.combined(with: .opacity))
    }
}
