import Foundation
import Compression

/// Minimal ZIP reader (stored + deflate). Used for EPUB, CBZ, DOCX and zipped FB2.
/// iOS has no public zip API, so this follows the PKWARE APPNOTE layout directly.
final class ZipArchive {
    struct Entry { let name: String; let method: Int; let csize: Int; let usize: Int; let local: Int }
    private let bytes: [UInt8]
    private(set) var entries: [Entry] = []

    init?(url: URL) {
        guard let d = try? Data(contentsOf: url, options: .mappedIfSafe), d.count > 22 else { return nil }
        bytes = [UInt8](d)
        guard readDirectory() else { return nil }
    }

    static func isZip(_ url: URL) -> Bool {
        guard let h = try? FileHandle(forReadingFrom: url) else { return false }
        defer { try? h.close() }
        let d = h.readData(ofLength: 4)
        return d.count == 4 && d[d.startIndex] == 0x50 && d[d.startIndex + 1] == 0x4B
    }

    private func u16(_ o: Int) -> Int { o + 1 < bytes.count ? Int(bytes[o]) | Int(bytes[o + 1]) << 8 : 0 }
    private func u32(_ o: Int) -> Int { o + 3 < bytes.count ? u16(o) | u16(o + 2) << 16 : 0 }

    private func readDirectory() -> Bool {
        var eocd = -1
        var i = bytes.count - 22
        while i >= max(0, bytes.count - 66000) { if u32(i) == 0x06054b50 { eocd = i; break }; i -= 1 }
        guard eocd >= 0 else { return false }
        let count = u16(eocd + 10)
        var p = u32(eocd + 16)
        for _ in 0..<count {
            guard u32(p) == 0x02014b50 else { break }
            let nlen = u16(p + 28), xlen = u16(p + 30), clen = u16(p + 32)
            guard p + 46 + nlen <= bytes.count else { break }
            let name = String(decoding: bytes[(p + 46)..<(p + 46 + nlen)], as: UTF8.self)
            entries.append(Entry(name: name, method: u16(p + 10), csize: u32(p + 20), usize: u32(p + 24), local: u32(p + 42)))
            p += 46 + nlen + xlen + clen
        }
        return !entries.isEmpty
    }

    func data(_ e: Entry) -> Data? {
        guard u32(e.local) == 0x04034b50, !e.name.hasSuffix("/") else { return nil }
        let start = e.local + 30 + u16(e.local + 26) + u16(e.local + 28)
        guard start + e.csize <= bytes.count else { return nil }
        let comp = Data(bytes[start..<(start + e.csize)])
        if e.method == 0 { return comp }
        if e.method == 8 { return Self.inflate(comp, size: e.usize) }
        return nil
    }

    func data(named n: String) -> Data? {
        if let e = entries.first(where: { $0.name == n }) { return data(e) }
        let l = n.lowercased()
        return entries.first(where: { $0.name.lowercased() == l }).flatMap { data($0) }
    }

    /// Extracts every file below `dir`, refusing paths that escape it.
    func extractAll(to dir: URL) throws {
        let root = dir.standardizedFileURL.path
        for e in entries where !e.name.hasSuffix("/") {
            let dest = dir.appendingPathComponent(e.name).standardizedFileURL
            guard dest.path.hasPrefix(root), let d = data(e) else { continue }
            try FileManager.default.createDirectory(at: dest.deletingLastPathComponent(), withIntermediateDirectories: true)
            try d.write(to: dest)
        }
    }

    static func inflate(_ d: Data, size: Int) -> Data? {
        guard size > 0 else { return Data() }
        var dst = Data(count: size)
        let n = dst.withUnsafeMutableBytes { (o: UnsafeMutableRawBufferPointer) -> Int in
            d.withUnsafeBytes { (s: UnsafeRawBufferPointer) -> Int in
                guard let ob = o.bindMemory(to: UInt8.self).baseAddress, let sb = s.bindMemory(to: UInt8.self).baseAddress else { return 0 }
                return compression_decode_buffer(ob, size, sb, d.count, nil, COMPRESSION_ZLIB)
            }
        }
        return n == size ? dst : nil
    }
}
