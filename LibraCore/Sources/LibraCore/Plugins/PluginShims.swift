// Small helpers that the ported Asabunko plugin code uses from other Asabunko files (EPUBImporter, Novel).
// Adapted from Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko), GPL-3.0-or-later.
// Modifications for Libra copyright (C) 2026 John Saad. See LICENSE and NOTICE.

import Foundation
import SwiftSoup

enum EPUBImporter {
    /// The text of HTML on one line, with its entities read.
    static func stripTags(_ html: String) -> String {
        XHTML.unescape(html.replacingOccurrences(of: "<[^>]+>", with: " ", options: .regularExpression))
            .components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
    }
}

enum XHTML {
    /// Escapes the signs of XML, and leaves out the characters that XML does not permit.
    static func escape(_ text: String) -> String {
        var out = String.UnicodeScalarView()
        for scalar in text.unicodeScalars {
            switch scalar {
            case "&": out.append(contentsOf: "&amp;".unicodeScalars)
            case "<": out.append(contentsOf: "&lt;".unicodeScalars)
            case ">": out.append(contentsOf: "&gt;".unicodeScalars)
            case "\"": out.append(contentsOf: "&quot;".unicodeScalars)
            case "\t", "\n", "\r": out.append(scalar)
            case "\u{0}"..."\u{1F}", "\u{FFFE}", "\u{FFFF}": break
            default: out.append(scalar)
            }
        }
        return String(out)
    }

    static func unescape(_ text: String) -> String {
        (try? Entities.unescape(string: text, strict: true)) ?? text
    }
}

enum TextDecoding {
    /// Text in the encoding that it has: a byte order mark, UTF-8, or else Windows Latin 1.
    static func decode(_ data: Data) -> String {
        if data.starts(with: [0xEF, 0xBB, 0xBF]) { return String(decoding: data.dropFirst(3), as: UTF8.self) }
        if data.starts(with: [0xFF, 0xFE]) { return String(data: data.dropFirst(2), encoding: .utf16LittleEndian) ?? "" }
        if data.starts(with: [0xFE, 0xFF]) { return String(data: data.dropFirst(2), encoding: .utf16BigEndian) ?? "" }
        if let text = String(data: data, encoding: .utf8) { return text }
        return String(data: data, encoding: .windowsCP1252) ?? String(decoding: data, as: UTF8.self)
    }
}
