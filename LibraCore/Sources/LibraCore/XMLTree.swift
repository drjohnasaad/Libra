// Ported from Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko).
// Copyright (C) 2026 Stiven Gjekaj. Modifications for Libra copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import Foundation

/// A small tree of an XML document. The names are local names, with no prefix.
/// The keys of the attributes keep their prefix, such as "epub:type", and also have the local name.
public final class XMLElement: @unchecked Sendable {
    public let name: String
    public let attributes: [String: String]
    public private(set) var children: [XMLElement] = []
    /// The text and the children in the order of the document.
    private var content: [Part] = []
    public weak var parent: XMLElement?

    private enum Part {
        case text(String)
        case child(XMLElement)
    }

    /// The elements of XHTML and FB2 that mark words in a line. The text goes on through them with no space.
    private static let inlineNames: Set<String> = [
        "a", "abbr", "acronym", "b", "bdi", "bdo", "big", "cite", "code", "del", "dfn", "em", "emphasis", "font", "i", "ins",
        "kbd", "mark", "q", "rb", "ruby", "s", "samp", "small", "span", "strike", "strikethrough", "strong", "style", "sub", "sup",
        "time", "tt", "u", "var", "wbr",
    ]

    /// The reading above a word of Japanese or Chinese, and the brackets around it. It is a note and not a part of the line.
    private static let readingNames: Set<String> = ["rt", "rtc", "rp"]

    init(name: String, attributes: [String: String]) {
        self.name = name
        self.attributes = attributes
    }

    public subscript(attribute: String) -> String? { attributes[attribute] }

    /// The first child with the name.
    public func child(_ name: String) -> XMLElement? { children.first { $0.name == name } }

    public func children(_ name: String) -> [XMLElement] { children.filter { $0.name == name } }

    /// Each element below this one with the name, in the order of the document.
    public func descendants(_ name: String) -> [XMLElement] {
        var found: [XMLElement] = []
        for child in children {
            if child.name == name { found.append(child) }
            found += child.descendants(name)
        }
        return found
    }

    /// The text of this element only, without the text of its children.
    public var text: String {
        if content.count == 1, case let .text(text) = content[0] { return text }
        return content.map { if case let .text(text) = $0 { text } else { "" } }.joined()
    }

    /// The text of this element and of all elements below it, in the order of the document, with the spaces made one.
    /// The reading of a word in <ruby> is not in it.
    public var allText: String {
        var text = ""
        addText(to: &text)
        return text.onOneLine
    }

    private func addText(to text: inout String) {
        for part in content {
            switch part {
            case let .text(own): text += own
            case let .child(child):
                if Self.readingNames.contains(child.name) { continue }
                // An element such as a paragraph or a line break is apart from the text around it.
                let space = Self.inlineNames.contains(child.name) ? "" : " "
                text += space
                child.addText(to: &text)
                text += space
            }
        }
    }

    private func add(_ child: XMLElement) {
        children.append(child)
        content.append(.child(child))
    }

    /// The parser gives a long text in many pieces. The old piece leaves the list first, so that no piece makes a copy of it.
    private func add(_ more: String) {
        guard case var .text(text)? = content.last else { return content.append(.text(more)) }
        content.removeLast()
        text += more
        content.append(.text(text))
    }

    /// Parses a document. A document of XHTML can use the entities of HTML, such as &nbsp;, which XML does not know.
    /// The parser stops at them, or leaves them out when the document has a DOCTYPE. So they become characters first.
    public static func parse(_ data: Data) -> XMLElement? {
        // Libra: the text is UTF-8 or Latin-1. The entities of HTML become characters first.
        let raw = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .isoLatin1) ?? ""
        let text = raw.replacingOccurrences(of: #"^\s*<\?xml[^>]*\?>"#, with: "", options: .regularExpression)
        var out = ""
        var rest = Substring(text)
        while let r = rest.range(of: "&[a-zA-Z][a-zA-Z0-9]*;", options: .regularExpression) {
            out += rest[..<r.lowerBound]
            let name = String(rest[r].dropFirst().dropLast())
            if ["amp", "lt", "gt", "quot", "apos"].contains(name) { out += rest[r] }
            else if let value = entities[name] { out += value }
            rest = rest[r.upperBound...]
        }
        out += rest
        return Builder.parse(Data(out.utf8))
    }

    static let entities: [String: String] = [
        "nbsp": "\u{00A0}", "copy": "\u{00A9}", "reg": "\u{00AE}", "trade": "\u{2122}", "hellip": "\u{2026}", "mdash": "\u{2014}", "ndash": "\u{2013}",
        "lsquo": "\u{2018}", "rsquo": "\u{2019}", "ldquo": "\u{201C}", "rdquo": "\u{201D}", "laquo": "\u{00AB}", "raquo": "\u{00BB}", "bull": "\u{2022}",
        "middot": "\u{00B7}", "eacute": "\u{00E9}", "egrave": "\u{00E8}", "agrave": "\u{00E0}", "ccedil": "\u{00E7}", "uuml": "\u{00FC}", "ouml": "\u{00F6}",
        "auml": "\u{00E4}", "szlig": "\u{00DF}", "times": "\u{00D7}", "deg": "\u{00B0}",
    ]

    /// Libra: the entities of a text, as characters.
    public static func unescapeEntities(_ text: String) -> String {
        var t = text
        for (name, value) in entities { t = t.replacingOccurrences(of: "&\(name);", with: value) }
        for (a, b) in [("&lt;", "<"), ("&gt;", ">"), ("&quot;", "\""), ("&apos;", "'"), ("&#39;", "'"), ("&amp;", "&")] { t = t.replacingOccurrences(of: a, with: b) }
        return t
    }

    private final class Builder: NSObject, XMLParserDelegate {
        /// The code that reads a tree calls itself for each level, so a very deep document can fill the stack.
        static let maximumDepth = 200
        var root: XMLElement?
        var current: XMLElement?
        var depth = 0

        static func parse(_ data: Data) -> XMLElement? {
            let builder = Builder()
            let parser = XMLParser(data: data)
            parser.shouldProcessNamespaces = true
            parser.shouldResolveExternalEntities = false
            parser.delegate = builder
            guard parser.parse() else { return nil }
            return builder.root
        }

        func parser(_ parser: XMLParser, didStartElement name: String, namespaceURI: String?, qualifiedName: String?, attributes: [String: String] = [:]) {
            depth += 1
            guard depth <= Self.maximumDepth else { return parser.abortParsing() }
            var all = attributes
            for (key, value) in attributes {
                if let colon = key.firstIndex(of: ":") { all[String(key[key.index(after: colon)...])] = all[String(key[key.index(after: colon)...])] ?? value }
            }
            let element = XMLElement(name: name, attributes: all)
            element.parent = current
            current?.add(element)
            if root == nil { root = element }
            current = element
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) {
            current?.add(string)
        }

        func parser(_ parser: XMLParser, foundCDATA data: Data) {
            current?.add(String(decoding: data, as: UTF8.self))
        }

        func parser(_ parser: XMLParser, didEndElement name: String, namespaceURI: String?, qualifiedName: String?) {
            depth -= 1
            current = current?.parent
        }
    }
}
