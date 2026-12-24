import Compression
import Foundation
import UIKit

// Reading a book's file: unpacking it, and an EPUB's contents, order and cover.

enum BookError: LocalizedError {
    case bad, locked, kind(String)
    var errorDescription: String? {
        switch self {
        case .bad: "This book’s file is damaged or in a form the app can’t read"
        case .locked: "This book is copy protected, so only the shop’s own app can open it"
        case .kind(let k): "The app can’t open \(k.uppercased()) books yet. It opens EPUB, PDF and CBZ."
        }
    }
}

/// Just enough of ZIP for books: stored and deflated files.
enum Zip {
    /// Unpacks `file` into `dir`; `only`: which files to take.
    static func unpack(_ file: URL, to dir: URL, only: (String) -> Bool = { _ in true }) throws {
        let d = try Data(contentsOf: file, options: .mappedIfSafe)
        func u16(_ i: Int) throws -> Int { guard i >= 0, i + 2 <= d.count else { throw BookError.bad }; return Int(d[i]) | Int(d[i + 1]) << 8 }
        func u32(_ i: Int) throws -> Int { try u16(i) | u16(i + 2) << 16 }
        // the list of files is at the end, after which there is only a comment of up to 64 KB
        var e = d.count - 22
        while e >= 0, e > d.count - 65_560, try u32(e) != 0x06054b50 { e -= 1 }
        guard e >= 0, try u32(e) == 0x06054b50 else { throw BookError.bad }
        var at = try u32(e + 16), total = 0
        let fm = FileManager.default, root = dir.standardizedFileURL.path + "/"
        for _ in 0..<(try u16(e + 10)) {
            guard try u32(at) == 0x02014b50 else { throw BookError.bad }
            let how = try u16(at + 10), packed = try u32(at + 20), size = try u32(at + 24)
            let nl = try u16(at + 28), xl = try u16(at + 30), cl = try u16(at + 32), head = try u32(at + 42)
            guard at + 46 + nl <= d.count else { throw BookError.bad }
            let name = String(decoding: d[(at + 46)..<(at + 46 + nl)], as: UTF8.self)
            at += 46 + nl + xl + cl
            if name.hasSuffix("/") || !only(name) { continue }
            // a name that climbs out of the folder is not followed
            let to = dir.appendingPathComponent(name).standardizedFileURL
            guard to.path.hasPrefix(root) else { continue }
            total += size
            guard size < 400_000_000, total < 2_000_000_000 else { throw BookError.bad }
            let from = try head + 30 + u16(head + 26) + u16(head + 28)
            guard try u32(head) == 0x04034b50, from + packed <= d.count else { throw BookError.bad }
            let raw = d.subdata(in: from..<(from + packed))
            let out: Data
            if how == 0 { out = raw }
            else if how == 8 {
                if size == 0 { out = Data() } else {
                    var buf = Data(count: size)
                    let n = buf.withUnsafeMutableBytes { o in raw.withUnsafeBytes { i in
                        i.isEmpty ? 0 : compression_decode_buffer(o.bindMemory(to: UInt8.self).baseAddress!, size, i.bindMemory(to: UInt8.self).baseAddress!, packed, nil, COMPRESSION_ZLIB)
                    } }
                    guard n == size else { throw BookError.bad }
                    out = buf
                }
            } else { throw BookError.bad }
            try fm.createDirectory(at: to.deletingLastPathComponent(), withIntermediateDirectories: true)
            try out.write(to: to)
        }
    }
}

/// A small tree of an XML file, names without their prefixes.
final class XNode {
    let name: String
    let attrs: [String: String]
    var kids: [XNode] = []
    var text = ""
    init(_ n: String, _ a: [String: String]) { name = n; attrs = a }
    func all(_ n: String) -> [XNode] { kids.flatMap { ($0.name == n ? [$0] : []) + $0.all(n) } }
    func first(_ n: String) -> XNode? { for k in kids { if k.name == n { return k }; if let f = k.first(n) { return f } }; return nil }
    func child(_ n: String) -> XNode? { kids.first { $0.name == n } }
    var words: String { (text + kids.map(\.words).joined(separator: " ")).split(whereSeparator: \.isWhitespace).joined(separator: " ") }

    private final class P: NSObject, XMLParserDelegate {
        let root = XNode("", [:])
        lazy var stack = [root]
        static func short(_ s: String) -> String { s.split(separator: ":").last.map(String.init) ?? s }
        func parser(_ parser: XMLParser, didStartElement n: String, namespaceURI: String?, qualifiedName: String?, attributes a: [String: String]) {
            let x = XNode(Self.short(n), Dictionary(a.map { (Self.short($0.key), $0.value) }, uniquingKeysWith: { x, _ in x }))
            stack.last?.kids.append(x); stack.append(x)
        }
        func parser(_ parser: XMLParser, didEndElement n: String, namespaceURI: String?, qualifiedName: String?) { if stack.count > 1 { stack.removeLast() } }
        func parser(_ parser: XMLParser, foundCharacters s: String) { stack.last?.text += s }
    }
    static func read(_ u: URL) -> XNode? {
        guard let d = try? Data(contentsOf: u) else { return nil }
        let x = XMLParser(data: d), p = P()
        x.shouldResolveExternalEntities = false
        x.delegate = p
        x.parse() // a slip near the end still leaves what came before it
        return p.root.kids.isEmpty ? nil : p.root
    }
}

/// An unpacked EPUB.
struct Epub {
    struct Mark: Identifiable, Hashable { var id: Int; var title: String; var part: Int; var anchor: String?; var depth: Int }
    var root: URL
    var parts: [URL] = []
    /// how long each part is, for "how far through the book"
    var sizes: [Double] = []
    var marks: [Mark] = []
    var cover: URL?
    var title: String?
    var author: String?

    init(_ dir: URL) throws {
        root = dir
        let fm = FileManager.default
        if fm.fileExists(atPath: dir.appendingPathComponent("META-INF/rights.xml").path) || fm.fileExists(atPath: dir.appendingPathComponent("META-INF/sinf.xml").path) { throw BookError.locked }
        guard let opfPath = XNode.read(dir.appendingPathComponent("META-INF/container.xml"))?.first("rootfile")?.attrs["full-path"] else { throw BookError.bad }
        let opf = dir.appendingPathComponent(opfPath)
        guard let pkg = XNode.read(opf)?.first("package") else { throw BookError.bad }
        func file(_ href: String, _ base: URL) -> URL {
            let h = href.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? href
            return base.deletingLastPathComponent().appendingPathComponent(h.removingPercentEncoding ?? h).standardizedFileURL
        }
        let meta = pkg.child("metadata")
        title = meta?.first("title")?.words; author = meta?.all("creator").map(\.words).filter { !$0.isEmpty }.joined(separator: ", ")
        var byId: [String: XNode] = [:]
        for i in pkg.child("manifest")?.kids ?? [] { if let id = i.attrs["id"] { byId[id] = i } }
        for r in pkg.child("spine")?.kids ?? [] where r.attrs["linear"] != "no" {
            guard let i = byId[r.attrs["idref"] ?? ""], let h = i.attrs["href"] else { continue }
            let u = file(h, opf)
            guard u.path.hasPrefix(dir.standardizedFileURL.path), let n = try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize else { continue }
            parts.append(u); sizes.append(Double(max(n, 1)))
        }
        guard !parts.isEmpty else { throw BookError.bad }
        let coverId = meta?.all("meta").first { $0.attrs["name"] == "cover" }?.attrs["content"]
        let pic = byId.values.first { ($0.attrs["properties"] ?? "").contains("cover-image") } ?? coverId.flatMap { byId[$0] }
            ?? byId.values.first { ($0.attrs["media-type"] ?? "").hasPrefix("image/") && ($0.attrs["id"] ?? "").lowercased().contains("cover") }
        if let h = pic?.attrs["href"], (pic?.attrs["media-type"] ?? "").hasPrefix("image/") { cover = file(h, opf) }

        // the contents: EPUB 3's page, else EPUB 2's list
        var out: [Mark] = []
        let order = Dictionary(parts.enumerated().map { ($0.element.path, $0.offset) }, uniquingKeysWith: { a, _ in a })
        func add(_ t: String, _ href: String, _ base: URL, _ depth: Int) {
            guard !t.isEmpty, let p = order[file(href, base).path] else { return }
            out.append(Mark(id: out.count, title: t, part: p, anchor: href.contains("#") ? href.split(separator: "#").last.map(String.init)?.removingPercentEncoding : nil, depth: depth))
        }
        if let nav = byId.values.first(where: { ($0.attrs["properties"] ?? "").split(separator: " ").contains("nav") })?.attrs["href"] {
            let u = file(nav, opf), page = XNode.read(u)
            let toc = page?.all("nav").first { ($0.attrs["type"] ?? "") == "toc" } ?? page?.first("nav")
            func walk(_ ol: XNode, _ depth: Int) {
                for li in ol.kids where li.name == "li" {
                    if let a = li.child("a"), let h = a.attrs["href"] { add(a.words, h, u, depth) }
                    if let more = li.child("ol") { walk(more, depth + 1) }
                }
            }
            if let ol = toc?.first("ol") { walk(ol, 0) }
        }
        if out.isEmpty, let ncx = byId[pkg.child("spine")?.attrs["toc"] ?? ""] ?? byId.values.first(where: { $0.attrs["media-type"] == "application/x-dtbncx+xml" }), let h = ncx.attrs["href"] {
            let u = file(h, opf)
            func walk(_ n: XNode, _ depth: Int) {
                for p in n.kids where p.name == "navPoint" {
                    if let s = p.child("content")?.attrs["src"] { add(p.child("navLabel")?.words ?? "", s, u, depth) }
                    walk(p, depth + 1)
                }
            }
            if let m = XNode.read(u)?.first("navMap") { walk(m, 0) }
        }
        marks = out
    }

    /// A part's words in reading order, as the page holds them.
    static func words(_ u: URL) -> String {
        guard var s = (try? String(contentsOf: u, encoding: .utf8)) ?? (try? String(contentsOf: u, encoding: .isoLatin1)) else { return "" }
        if let b = s.range(of: "<body", options: .caseInsensitive) { s = String(s[b.lowerBound...]) }
        // (a mark where a paragraph ends, for showing: the page's own text has nothing there, so it must not count as a space)
        for (p, w) in [("<!--[\\s\\S]*?-->", ""), ("</(p|h[1-6]|li|div|blockquote|td|dd|dt)>|<br[^>]*>", "\u{e000}"), ("<[^>]+>", "")] { s = s.replacingOccurrences(of: p, with: w, options: [.regularExpression, .caseInsensitive]) }
        guard s.contains("&") else { return s }
        for (a, b) in ["nbsp": "\u{a0}", "lt": "<", "gt": ">", "quot": "\"", "apos": "'", "mdash": "—", "ndash": "–", "hellip": "…", "lsquo": "‘", "rsquo": "’", "ldquo": "“", "rdquo": "”"] { s = s.replacingOccurrences(of: "&\(a);", with: b) }
        if let re = try? NSRegularExpression(pattern: "&#(x?)([0-9a-fA-F]+);") {
            for m in re.matches(in: s, range: NSRange(s.startIndex..., in: s)).reversed() {
                guard let all = Range(m.range, in: s), let x = Range(m.range(at: 1), in: s), let n = Range(m.range(at: 2), in: s), let v = UInt32(s[n], radix: s[x].isEmpty ? 10 : 16), let c = Unicode.Scalar(v) else { continue }
                s.replaceSubrange(all, with: String(Character(c)))
            }
        }
        return s.replacingOccurrences(of: "&amp;", with: "&")
    }
    /// What to look for: any case, any spacing, straight or curly quotes. (Read the same way by Swift and by the page.)
    static func pattern(_ q: String) -> String {
        q.split(whereSeparator: \.isWhitespace).map { w in
            w.map { c -> String in
                if "'‘’".contains(c) { return "['‘’]" }
                if "\"“”".contains(c) { return "[\"“”]" }
                return "\\^$.|?*+()[]{}/-".contains(c) && c != "-" && c != "/" ? "\\" + String(c) : String(c)
            }.joined()
        }.joined(separator: "[\\s\\u00a0]+")
    }

    var length: Double { sizes.reduce(0, +) }
    /// how far through the whole book a place in one part is, and back again
    func whole(_ part: Int, _ f: Double) -> Double { (sizes.prefix(part).reduce(0, +) + sizes[part] * f) / length }
    func place(_ w: Double) -> (part: Int, f: Double) {
        var left = max(0, min(1, w)) * length
        for (i, s) in sizes.enumerated() { if left <= s || i == sizes.count - 1 { return (i, min(1, left / s)) }; left -= s }
        return (0, 0)
    }
}
