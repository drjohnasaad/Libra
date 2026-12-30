import Foundation

/// DRM-free MOBI / AZW3 text extraction (PalmDOC-compressed records). HUFF/CDIC-compressed and encrypted books are refused.
enum Mobi {
    enum Failure: Error { case notMobi, drm, unsupportedCompression }

    static func html(_ url: URL) throws -> String {
        let d = [UInt8](try Data(contentsOf: url))
        guard d.count > 100 else { throw Failure.notMobi }
        func u16(_ o: Int) -> Int { o + 1 < d.count ? Int(d[o]) << 8 | Int(d[o + 1]) : 0 }
        func u32(_ o: Int) -> Int { o + 3 < d.count ? u16(o) << 16 | u16(o + 2) : 0 }
        let type = String(decoding: d[60..<68], as: UTF8.self)
        guard type == "BOOKMOBI" || type == "TEXtREAd" else { throw Failure.notMobi }
        let n = u16(76)
        var offsets: [Int] = []
        for i in 0..<n { offsets.append(u32(78 + i * 8)) }
        guard let r0 = offsets.first else { throw Failure.notMobi }
        let compression = u16(r0), textRecords = u16(r0 + 8), encryption = u16(r0 + 12)
        guard encryption == 0 else { throw Failure.drm }
        guard compression == 1 || compression == 2 else { throw Failure.unsupportedCompression }
        var encodingUTF8 = true, extraFlags = 0
        if String(decoding: d[(r0 + 16)..<(r0 + 20)], as: UTF8.self) == "MOBI" {
            let headerLen = u32(r0 + 20)
            encodingUTF8 = u32(r0 + 28) == 65001
            if headerLen >= 0xE4 { extraFlags = u16(r0 + 16 + 0xF2) }
        }
        var out = [UInt8]()
        for i in 1...max(1, textRecords) where i < offsets.count {
            let end = i + 1 < offsets.count ? offsets[i + 1] : d.count
            guard offsets[i] < end, end <= d.count else { continue }
            var rec = Array(d[offsets[i]..<end])
            rec = trimTrailing(rec, flags: extraFlags)
            out += compression == 2 ? palmDoc(rec) : rec
        }
        let data = Data(out)
        return (encodingUTF8 ? String(data: data, encoding: .utf8) : String(data: data, encoding: .windowsCP1252)) ?? String(decoding: data, as: UTF8.self)
    }

    private static func trailingSize(_ r: [UInt8]) -> Int {
        var num = 0
        for v in r.suffix(4) {
            if v & 0x80 != 0 { num = 0 }
            num = (num << 7) | Int(v & 0x7F)
        }
        return num
    }

    static func trimTrailing(_ rec: [UInt8], flags: Int) -> [UInt8] {
        var r = rec
        var f = flags >> 1
        while f != 0 {
            if f & 1 != 0 { let s = trailingSize(r); if s > 0 && s <= r.count { r.removeLast(s) } }
            f >>= 1
        }
        if flags & 1 != 0, let last = r.last { let s = Int(last & 3) + 1; if s <= r.count { r.removeLast(s) } }
        return r
    }

    static func palmDoc(_ src: [UInt8]) -> [UInt8] {
        var out = [UInt8](); out.reserveCapacity(4096)
        var i = 0
        while i < src.count {
            let c = Int(src[i]); i += 1
            if c == 0 || (c >= 9 && c <= 0x7F) { out.append(UInt8(c)) }
            else if c >= 1 && c <= 8 {
                let e = min(src.count, i + c); out += src[i..<e]; i = e
            } else if c >= 0xC0 { out.append(0x20); out.append(UInt8(c ^ 0x80)) }
            else {
                guard i < src.count else { break }
                let v = (c << 8) | Int(src[i]); i += 1
                let dist = (v >> 3) & 0x7FF, len = (v & 7) + 3
                guard dist > 0, dist <= out.count else { continue }
                for _ in 0..<len { out.append(out[out.count - dist]) }
            }
        }
        return out
    }
}
