import PDFKit
import SwiftUI
import UIKit
import WebKit

// Reading a book: EPUBs a page at a time in the reader's own type and colours, PDFs and comics page by page.

enum ReadTheme: String, CaseIterable {
    case night, grey, sepia, paper
    var bg: UInt32 { switch self { case .night: 0x0c0c0e; case .grey: 0x2c2c30; case .sepia: 0xf3e9d6; case .paper: 0xfbfbf9 } }
    var ink: UInt32 { switch self { case .night: 0xd6d3d0; case .grey: 0xdedce0; case .sepia: 0x3f3222; case .paper: 0x1b1b1d } }
    var link: UInt32 { switch self { case .night, .grey: 0xf8cccc; case .sepia: 0x8a4b32; case .paper: 0x9a3b4a } }
    var name: String { switch self { case .night: "Night"; case .grey: "Grey"; case .sepia: "Sepia"; case .paper: "Paper" } }
}
enum ReadFont: String, CaseIterable {
    case serif, georgia, palatino, charter, sans, avenir, book
    var name: String { switch self { case .serif: "New York"; case .georgia: "Georgia"; case .palatino: "Palatino"; case .charter: "Charter"; case .sans: "San Francisco"; case .avenir: "Avenir"; case .book: "Book’s own" } }
    var css: String {
        switch self {
        case .serif: "'New York', ui-serif, Georgia, serif"; case .georgia: "Georgia, serif"; case .palatino: "Palatino, serif"; case .charter: "Charter, serif"
        case .sans: "-apple-system, system-ui, sans-serif"; case .avenir: "'Avenir Next', sans-serif"; case .book: ""
        }
    }
    var sample: Font {
        switch self {
        case .serif: .system(size: 15, design: .serif); case .georgia: .custom("Georgia", size: 15); case .palatino: .custom("Palatino", size: 15); case .charter: .custom("Charter", size: 15)
        case .sans: .system(size: 15); case .avenir: .custom("Avenir Next", size: 15); case .book: .q(15)
        }
    }
}
/// How the words are set.
struct ReadLook: Equatable {
    var theme = ReadTheme.night
    var font = ReadFont.serif
    var size = 115
    var lines = 1 // 0 close, 1 normal, 2 open
    var margin = 1 // 0 narrow, 1 normal, 2 wide
    var bold = false
    var justify = false
    var side: Int { [16, 26, 42][max(0, min(2, margin))] }
    var line: Double { [1.35, 1.55, 1.85][max(0, min(2, lines))] }
}

enum Comic {
    static func pages(_ dir: URL) -> [URL] {
        guard let e = FileManager.default.enumerator(at: dir, includingPropertiesForKeys: nil) else { return [] }
        return e.compactMap { $0 as? URL }.filter { ["jpg", "jpeg", "png", "webp", "gif"].contains($0.pathExtension.lowercased()) }
            .sorted { $0.path.compare($1.path, options: [.numeric, .caseInsensitive]) == .orderedAscending }
    }
}
enum PdfPages {
    static func cover(_ u: URL) -> UIImage? { PDFDocument(url: u)?.page(at: 0)?.thumbnail(of: CGSize(width: 600, height: 900), for: .cropBox) }
}

// MARK: - EPUB pages

/// The book's page: holding a word offers Highlight beside Copy and Look Up.
final class PageWeb: WKWebView {
    var onLight: () -> Void = {}
    override func buildMenu(with b: UIMenuBuilder) {
        super.buildMenu(with: b)
        guard b.system == .context else { return }
        b.insertChild(UIMenu(title: "", options: .displayInline, children: [UIAction(title: "Highlight", image: UIImage(systemName: "highlighter")) { [weak self] _ in self?.onLight() }]), atStartOfMenu: .root)
    }
}

@MainActor @Observable
final class EpubPager: NSObject, WKNavigationDelegate, UIScrollViewDelegate, UIGestureRecognizerDelegate {
    let book: Epub
    private(set) var part = 0
    private(set) var page = 0
    private(set) var pages = 1
    private(set) var ready = false
    var place: Double { book.whole(part, pages > 1 ? Double(page) / Double(pages) : 0) }
    var partPlace: Double { pages > 1 ? Double(page) / Double(pages) : 0 }
    /// the very last page of the last part
    var atEnd: Bool { ready && part == book.parts.count - 1 && page == pages - 1 }
    @ObservationIgnored var onTap: () -> Void = {}
    @ObservationIgnored var onMove: () -> Void = {}
    @ObservationIgnored let host = UIView()
    @ObservationIgnored private let hold = UIPanGestureRecognizer()
    private var chosen: Bool { web.canPerformAction(#selector(UIResponderStandardEditActions.copy(_:)), withSender: nil) }
    @ObservationIgnored let web: PageWeb
    /// a jump to somewhere else in the book is about to happen (a link inside it)
    @ObservationIgnored var onJump: () -> Void = {}
    /// a passage was chosen to be highlighted; one already highlighted was tapped
    @ObservationIgnored var onLight: (BookNote) -> Void = { _ in }
    @ObservationIgnored var onNote: (BookNote) -> Void = { _ in }
    /// this book's highlights
    @ObservationIgnored var lights: [BookNote] = [] { didSet { if ready, lights != oldValue { Task { await paint() } } } }
    @ObservationIgnored var fades = false
    @ObservationIgnored private var css = ""
    /// where in the part to stand once it is laid out
    private enum Goal { case part(Double), last, anchor(String), chars(Int, Int), found(String, Int) }
    @ObservationIgnored private var goal = Goal.part(0)
    @ObservationIgnored private var leaving: (view: UIView, forward: Bool)?
    @ObservationIgnored private var size = CGSize.zero
    @ObservationIgnored private var turning = false

    init(_ b: Epub) {
        book = b
        let c = WKWebViewConfiguration()
        c.defaultWebpagePreferences.allowsContentJavaScript = false // the book's own scripts never run
        c.websiteDataStore = .nonPersistent()
        c.dataDetectorTypes = []
        web = PageWeb(frame: .zero, configuration: c)
        super.init()
        web.onLight = { [weak self] in Task { await self?.light() } }
        web.isOpaque = false; web.backgroundColor = .clear; web.navigationDelegate = self; web.allowsLinkPreview = false
        let s = web.scrollView
        s.delegate = self; s.isPagingEnabled = true; s.showsHorizontalScrollIndicator = false; s.showsVerticalScrollIndicator = false
        s.contentInsetAdjustmentBehavior = .never; s.alwaysBounceHorizontal = true; s.alwaysBounceVertical = false; s.backgroundColor = .clear
        let t = UITapGestureRecognizer(target: self, action: #selector(tapped(_:))); t.delegate = self
        web.addGestureRecognizer(t)
        // with words chosen, a drag moves the ends of the choice, not the page
        hold.delegate = self; hold.cancelsTouchesInView = false
        web.addGestureRecognizer(hold)
        s.panGestureRecognizer.require(toFail: hold)
        host.addSubview(web); host.clipsToBounds = true
        // nothing in a book reaches out to the internet
        WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "book", encodedContentRuleList: #"[{"trigger":{"url-filter":"^(https?|wss?|ftp)://"},"action":{"type":"block"}}]"#) { [weak self] l, _ in
            if let l { self?.web.configuration.userContentController.add(l) }
        }
    }

    func resized(_ s: CGSize) {
        guard s.width > 0, s.height > 0, s != size else { return }
        size = s
        web.frame = CGRect(origin: .zero, size: s)
        if ready { goal = .part(partPlace); Task { await layout() } }
    }

    // MARK: moving

    func open(part p: Int, at f: Double) { load(p, .part(f)) }
    func open(_ m: Epub.Mark) {
        if m.part == part, ready { goal = m.anchor.map { .anchor($0) } ?? .part(0); Task { await stand() } }
        else { load(m.part, m.anchor.map { .anchor($0) } ?? .part(0)) }
    }
    func open(_ n: BookNote) { aim(n.part, n.start.map { .chars($0, n.end ?? $0 + 1) } ?? .part(n.partPlace)) }
    func open(found pattern: String, _ nth: Int, in p: Int) { aim(p, .found(pattern, nth)) }
    private func aim(_ p: Int, _ g: Goal) { if p == part, ready { goal = g; Task { await stand() } } else { load(p, g) } }
    func go(whole w: Double) { let p = book.place(w); if p.part == part, ready { goal = .part(p.f); Task { await stand() } } else { load(p.part, .part(p.f)) } }

    func turn(_ d: Int) {
        guard ready, !turning else { return }
        if (0..<pages).contains(page + d) {
            pace(d)
            page += d
            let to = CGPoint(x: CGFloat(page) * size.width, y: 0)
            if fades, let s = web.snapshotView(afterScreenUpdates: false) {
                s.frame = web.frame; host.addSubview(s)
                web.scrollView.setContentOffset(to, animated: false)
                UIView.animate(withDuration: 0.22, animations: { s.alpha = 0 }) { _ in s.removeFromSuperview() }
            } else { web.scrollView.setContentOffset(to, animated: true) }
            onMove()
        } else { cross(d) }
    }
    // MARK: how fast it is read

    @ObservationIgnored private var turned: Date?
    /// seconds for each byte of a part, learnt from the pages turned one by one
    @ObservationIgnored private var perByte = UserDefaults.standard.double(forKey: "readPace")
    private func pace(_ d: Int) {
        let now = Date()
        defer { turned = now }
        guard d == 1, let t = turned, pages > 1 else { return }
        let took = now.timeIntervalSince(t)
        guard took > 4, took < 180 else { return } // skimmed, or put down
        let v = took / (book.sizes[part] / Double(pages))
        perByte = perByte > 0 ? perByte * 0.85 + v * 0.15 : v
        UserDefaults.standard.set(perByte, forKey: "readPace")
    }
    /// minutes left in this part (nil until enough has been read to say)
    var minutesLeft: Int? { perByte > 0 ? Int((book.sizes[part] * (1 - Double(page + 1) / Double(pages)) * perByte / 60).rounded(.up)) : nil }

    /// into the part before or after: the old page slides away as the new one comes in
    private func cross(_ d: Int) {
        guard ready, !turning, book.parts.indices.contains(part + d) else { return }
        turning = true
        if let s = web.snapshotView(afterScreenUpdates: false) { s.frame = web.frame; host.addSubview(s); leaving = (s, d > 0) }
        load(part + d, d > 0 ? .part(0) : .last)
    }

    private func load(_ p: Int, _ g: Goal) {
        guard book.parts.indices.contains(p) else { return }
        ready = false; part = p; goal = g
        web.alpha = 0
        web.loadFileURL(book.parts[p], allowingReadAccessTo: book.root)
    }

    // MARK: laying out

    func style(_ l: ReadLook) {
        let hex = { (v: UInt32) in String(format: "#%06x", v) }, t = l.theme, f = l.font, m = l.side
        css = """
        html{height:100vh!important;margin:0!important;padding:0!important;background:transparent!important;-webkit-text-size-adjust:\(l.size)%!important}
        body{box-sizing:border-box!important;height:100vh!important;width:100vw!important;max-width:none!important;margin:0!important;padding:\(Int(Insets.top) + 54)px \(m)px \(Int(Insets.bottom) + 40)px!important;\
        column-width:calc(100vw - \(m * 2)px)!important;column-gap:\(m * 2)px!important;column-fill:auto!important;background:transparent!important;color:\(hex(t.ink))!important;line-height:\(l.line);overflow-wrap:break-word;-webkit-hyphens:auto;hyphens:auto\(f.css.isEmpty ? "" : ";font-family:" + f.css + "!important")}
        body *{\(f.css.isEmpty ? "" : "font-family:inherit!important;")background-color:transparent!important;color:inherit!important;max-width:100%!important}
        \(l.lines == 1 ? "" : "p,li,blockquote,dd,div{line-height:\(l.line)!important}")
        \(l.justify ? "p,li,blockquote,dd{text-align:justify!important}" : "")
        \(l.bold ? "body,p,li,blockquote,dd,span{font-weight:600!important}" : "")
        pre,code,pre *,code *{font-family:ui-monospace,monospace!important;white-space:pre-wrap!important}
        a,a *{color:\(hex(t.link))!important;text-decoration:none}
        img,svg,video{max-width:100%!important;max-height:calc(100vh - \(Int(Insets.top + Insets.bottom) + 110)px)!important;object-fit:contain;break-inside:avoid}
        h1,h2,h3,h4{break-after:avoid;line-height:1.25;hyphens:none;-webkit-hyphens:none} p{orphans:2;widows:2}
        ::highlight(mine){background-color:rgba(255,196,60,\(t == .night || t == .grey ? 0.34 : 0.5))}
        ::highlight(found){background-color:rgba(240,130,150,0.55)}
        """
        web.tintColor = UIColor(Color(hex: t.link)) // the ends of a chosen passage
        if ready { goal = .part(partPlace); Task { await layout() } }
    }

    // MARK: highlights

    /// for the scripts below: the part's text (T) and its pieces (N), the range of some of its characters, and where a range starts
    private static let tools = """
    var B=document.body,N=[],T='';(function(){var w=document.createTreeWalker(B,4),n;while(n=w.nextNode()){N.push([n,T.length]);T+=n.data}})();
    function R(a,b){var r=document.createRange(),s=0;for(var i=0;i<N.length;i++){var n=N[i][0],o=N[i][1],e=o+n.data.length;if(!s&&a<e){r.setStart(n,Math.max(0,a-o));s=1}if(s&&b<=e){r.setEnd(n,Math.max(0,b-o));return r}}return null}
    function X(r){var q=r.getClientRects(),x=q.length?q[0]:r.getBoundingClientRect();return x.left+window.scrollX}
    function O(n,o){var p=document.createRange();p.selectNodeContents(B);p.setEnd(n,o);return p.toString().length}
    function S(a,b){var o='';for(var i=0;i<N.length;i++){var n=N[i][0],k=N[i][1],e=k+n.data.length;if(e<=a||k>=b)continue;if(getComputedStyle(n.parentElement).display!='inline')o+=' ';o+=n.data.slice(Math.max(0,a-k),b-k)}return o}
    """
    private var mine: [BookNote] { lights.filter { $0.isLight && $0.part == part } }
    private var spans: String { "[" + mine.map { "[\($0.start!),\($0.end!)]" }.joined(separator: ",") + "]" }

    private func paint() async {
        _ = await js("(function(){\(Self.tools)var h=new Highlight();\(spans).forEach(function(a){var r=R(a[0],a[1]);if(r)h.add(r)});var o=CSS.highlights.get('mine');if(o)o.clear();CSS.highlights.delete('mine');if(h.size)CSS.highlights.set('mine',h);B.style.opacity='0.995';return 1})()")
        // (a highlight taken away stays on the screen until its page is drawn again)
        try? await Task.sleep(for: .milliseconds(40))
        _ = await js("(function(){document.body.style.opacity='';return 1})()")
    }
    /// the words chosen on the page become a highlight
    private func light() async {
        let r = await js("(function(){\(Self.tools)var s=getSelection();if(!s.rangeCount||s.isCollapsed)return null;var g=s.getRangeAt(0),a=O(g.startContainer,g.startOffset),b=O(g.endContainer,g.endOffset),w=/[\\p{L}\\p{N}]/u;while(a>0&&w.test(T[a])&&w.test(T[a-1]))a--;while(b<T.length&&w.test(T[b-1])&&w.test(T[b]))b++;var x=X(g),t=S(a,b);s.removeAllRanges();return [a,b,x,t]})()") as? [Any]
        guard let r, r.count == 4, let a = r[0] as? Int, let b = r[1] as? Int, b > a, let x = r[2] as? Double, let t = r[3] as? String else { return }
        let f = Double(max(0, min(pages - 1, Int(x / size.width)))) / Double(pages)
        onLight(BookNote(part: part, partPlace: f, place: book.whole(part, f), text: Self.tidy(t, 300), start: a, end: b))
    }
    static func tidy(_ s: String, _ n: Int) -> String {
        let t = s.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        return t.count > n ? t.prefix(n).trimmingCharacters(in: .whitespaces) + "…" : t
    }
    /// the first words on this page, to know a bookmark by
    func opening() async -> String {
        let t = await js("(function(){\(Self.tools)for(var y=\(Int(Insets.top) + 62);y<innerHeight-60;y+=14){var c=document.caretRangeFromPoint(\(Int(size.width * 0.12)),y);if(c&&c.startContainer.nodeType==3){var k=O(c.startContainer,c.startOffset);return S(k,k+160)}}return ''})()") as? String ?? ""
        return Self.tidy(t, 90)
    }

    private func js(_ s: String) async -> Any? { try? await web.evaluateJavaScript(s) }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { Task { await layout() } }

    private func layout() async {
        guard size.width > 0 else { return }
        let quoted = (try? JSONEncoder().encode(css)).map { String(decoding: $0, as: UTF8.self) } ?? "\"\""
        let r = await js("""
        (function(){var d=document,h=d.head||d.documentElement,ns='http://www.w3.org/1999/xhtml';
        if(!d.getElementById('jv')){d.querySelectorAll('meta[name=viewport]').forEach(function(x){x.remove()});var m=d.createElementNS(ns,'meta');m.id='jv';m.setAttribute('name','viewport');m.setAttribute('content','width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no');h.appendChild(m)}
        var s=d.getElementById('js');if(!s){s=d.createElementNS(ns,'style');s.id='js';h.appendChild(s)}s.textContent=\(quoted);return 1})()
        """)
        if r == nil { try? await Task.sleep(for: .milliseconds(100)) }
        // the new width takes effect a moment after the page is told of it
        var wide = 0.0
        for _ in 0..<25 {
            try? await Task.sleep(for: .milliseconds(30))
            guard let a = await js("[window.innerWidth,Math.max(document.documentElement.scrollWidth,document.body?document.body.scrollWidth:0)]") as? [NSNumber], a.count == 2 else { continue }
            let w = a[1].doubleValue
            if abs(a[0].doubleValue - size.width) < 2, w == wide { break }
            wide = w
        }
        let n = max(1, Int(((wide - 4) / size.width).rounded(.up)))
        pages = n
        // the last page keeps its right margin
        web.scrollView.contentInset.right = max(0, CGFloat(n) * size.width - CGFloat(wide))
        await stand()
        ready = true
        if !mine.isEmpty { await paint() }
        appear()
    }

    private func stand() async {
        switch goal {
        case .last: page = pages - 1
        case .part(let f): page = max(0, min(pages - 1, Int((f * Double(pages)).rounded())))
        case .anchor(let a):
            let q = (try? JSONEncoder().encode(a)).map { String(decoding: $0, as: UTF8.self) } ?? "\"\""
            let x = (await js("(function(){var e=document.getElementById(\(q))||document.getElementsByName(\(q))[0];return e?e.getBoundingClientRect().left+window.scrollX:0})()") as? NSNumber)?.doubleValue ?? 0
            page = max(0, min(pages - 1, Int(x / size.width)))
        case .chars(let a, let b):
            let x = (await js("(function(){\(Self.tools)var r=R(\(a),\(b));return r?X(r):0})()") as? NSNumber)?.doubleValue ?? 0
            page = max(0, min(pages - 1, Int(x / size.width)))
        case .found(let q, let n):
            let p = (try? JSONEncoder().encode(q)).map { String(decoding: $0, as: UTF8.self) } ?? "\"\""
            let x = (await js("(function(){\(Self.tools)var e=new RegExp(\(p),'gi'),m,l=null,i=0;while((m=e.exec(T))&&m[0].length){l=m;if(i++==\(n))break}if(!l)return 0;var r=R(l.index,l.index+l[0].length);if(!r)return 0;CSS.highlights.set('found',new Highlight(r));return X(r)})()") as? NSNumber)?.doubleValue ?? 0
            page = max(0, min(pages - 1, Int(x / size.width)))
        }
        goal = .part(partPlace)
        web.scrollView.setContentOffset(CGPoint(x: CGFloat(page) * size.width, y: 0), animated: false)
        onMove()
    }

    private func appear() {
        let out = leaving
        leaving = nil
        guard let out else { turning = false; UIView.animate(withDuration: 0.18) { self.web.alpha = 1 }; return }
        if fades {
            web.alpha = 1
            UIView.animate(withDuration: 0.22, animations: { out.view.alpha = 0 }) { _ in out.view.removeFromSuperview(); self.turning = false }
            return
        }
        let w = size.width * (out.forward ? 1 : -1)
        web.alpha = 1; web.transform = CGAffineTransform(translationX: w, y: 0)
        UIView.animate(withDuration: 0.3, delay: 0, options: [.curveEaseOut]) {
            self.web.transform = .identity; out.view.transform = CGAffineTransform(translationX: -w, y: 0)
        } completion: { _ in out.view.removeFromSuperview(); self.turning = false }
    }

    // MARK: touches

    func scrollViewDidEndDecelerating(_ s: UIScrollView) { settle() }
    func scrollViewDidEndDragging(_ s: UIScrollView, willDecelerate d: Bool) { if !d { settle() } }
    private func settle() {
        guard ready, size.width > 0 else { return }
        let p = max(0, min(pages - 1, Int((web.scrollView.contentOffset.x / size.width).rounded())))
        if p != page { pace(p - page); page = p; onMove() }
    }
    func scrollViewWillEndDragging(_ s: UIScrollView, withVelocity v: CGPoint, targetContentOffset t: UnsafeMutablePointer<CGPoint>) {
        guard ready else { return }
        let last = CGFloat(pages - 1) * size.width
        if s.contentOffset.x > last + 24, v.x > -0.1 { t.pointee = CGPoint(x: last, y: 0); page = pages - 1; cross(1) }
        else if s.contentOffset.x < -24, v.x < 0.1 { t.pointee = .zero; page = 0; cross(-1) }
    }
    func viewForZooming(in scrollView: UIScrollView) -> UIView? { nil }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith o: UIGestureRecognizer) -> Bool { true }
    func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool { g !== hold || chosen }
    @objc private func tapped(_ g: UITapGestureRecognizer) {
        let p = g.location(in: web)
        Task {
            // a link takes its own tap, a highlight offers what to do with it, and with words chosen a tap only lets go of them
            let r = await js("(function(){\(mine.isEmpty ? "var N=[]" : Self.tools);var e=document.elementFromPoint(\(p.x),\(p.y));if(e&&e.closest('a[href]'))return -2;if(!getSelection().isCollapsed)return -2;var s=\(spans);for(var i=0;i<s.length;i++){var g=R(s[i][0],s[i][1]);if(!g)continue;var q=g.getClientRects();for(var k=0;k<q.length;k++)if(\(p.x)>=q[k].left&&\(p.x)<=q[k].right&&\(p.y)>=q[k].top&&\(p.y)<=q[k].bottom)return i}return -1})()") as? Int ?? -1
            if r == -2 { return }
            if r >= 0, mine.indices.contains(r) { onNote(mine[r]); return }
            if p.x < size.width * 0.27 { turn(-1) } else if p.x > size.width * 0.73 { turn(1) } else { onTap() }
        }
    }

    func webView(_ webView: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard let u = a.request.url else { return .cancel }
        if a.navigationType != .linkActivated { return u.isFileURL || u.scheme == "about" ? .allow : .cancel }
        if u.isFileURL, let i = book.parts.firstIndex(where: { $0.path == u.standardizedFileURL.path }) {
            onJump()
            open(Epub.Mark(id: -1, title: "", part: i, anchor: u.fragment, depth: 0))
        } else if u.scheme == "http" || u.scheme == "https" { _ = await UIApplication.shared.open(u) }
        return .cancel
    }
}

private struct PagerView: UIViewRepresentable {
    let pager: EpubPager
    final class Host: UIView {
        var pager: EpubPager?
        override func layoutSubviews() { super.layoutSubviews(); if let p = pager { p.host.frame = bounds; p.resized(bounds.size) } }
    }
    func makeUIView(context: Context) -> Host { let h = Host(); h.pager = pager; h.addSubview(pager.host); return h }
    func updateUIView(_ v: Host, context: Context) {}
}

private struct PdfView: UIViewRepresentable {
    let doc: PDFDocument
    @Binding var page: Int
    let bg: UIColor
    var onTap: () -> Void
    final class C: NSObject {
        var p: PdfView
        weak var v: PDFView?
        init(_ p: PdfView) { self.p = p }
        @MainActor @objc func moved() { if let v, let c = v.currentPage, let i = v.document?.index(for: c), i != p.page { p.page = i } }
        @objc func tap() { p.onTap() }
    }
    func makeCoordinator() -> C { C(self) }
    func makeUIView(context: Context) -> PDFView {
        let v = PDFView()
        v.displayMode = .singlePage; v.displayDirection = .horizontal; v.usePageViewController(true, withViewOptions: [UIPageViewController.OptionsKey.interPageSpacing: 12])
        v.autoScales = true; v.document = doc; v.backgroundColor = bg; v.pageShadowsEnabled = false
        if let p = doc.page(at: page) { v.go(to: p) }
        context.coordinator.v = v
        NotificationCenter.default.addObserver(context.coordinator, selector: #selector(C.moved), name: .PDFViewPageChanged, object: v)
        let t = UITapGestureRecognizer(target: context.coordinator, action: #selector(C.tap)); v.addGestureRecognizer(t)
        return v
    }
    func updateUIView(_ v: PDFView, context: Context) {
        context.coordinator.p = self
        v.backgroundColor = bg
        if let c = v.currentPage, doc.index(for: c) != page, let p = doc.page(at: page) { v.go(to: p) }
    }
}

// MARK: - The reader

struct BookReader: View {
    let saved: SavedBook
    var close: () -> Void
    @AppStorage("readTheme") private var theme = ReadTheme.night
    @AppStorage("readFont") private var font = ReadFont.serif
    @AppStorage("readSize") private var size = 115
    @AppStorage("readLines") private var lines = 1
    @AppStorage("readMargin") private var margin = 1
    @AppStorage("readBold") private var bold = false
    @AppStorage("readJustify") private var justify = false
    @AppStorage("readFade") private var fades = false
    @AppStorage("readFoot") private var footTime = true
    @State private var pager: EpubPager?
    @State private var doc: PDFDocument?
    @State private var comic: [URL] = []
    @State private var outline: [Epub.Mark] = [] // a PDF's contents
    @State private var page = 0 // PDFs and comics
    @State private var failed = ""
    @State private var chrome = true
    @State private var panel: Panel?
    @State private var tab = Tab.contents
    @State private var drag: Double?
    @State private var send: Task<Void, Never>?
    @State private var back: Spot?
    @State private var tapped: BookNote?
    @State private var bright = 0.5
    @State private var brightBefore: CGFloat? // put back on the way out
    // finding
    @State private var query = ""
    @State private var hits: [Hit] = []
    @State private var looking = false
    @FocusState private var typing: Bool
    private let store = BookStore.shared
    private enum Panel { case contents, look, find }
    private enum Tab: String, CaseIterable { case contents = "Contents", marks = "Bookmarks", lights = "Highlights" }
    /// where a jump was made from
    private struct Spot { var part: Int; var f: Double; var place: Double; var turns = 0 }
    private struct Hit: Identifiable { var id: Int; var part: Int; var nth: Int; var before: String; var word: String; var after: String; var place: String }

    private var pages: Int { doc?.pageCount ?? comic.count }
    private var place: Double { pager.map { opened || $0.ready ? $0.place : saved.place } ?? (pages > 1 ? Double(page) / Double(pages - 1) : 0) }
    private var isComic: Bool { saved.kind == "cbz" }
    private var ink: Color { Color(hex: isComic ? ReadTheme.night.ink : theme.ink) }
    private var dark: Bool { isComic || theme == .night || theme == .grey }
    private var light: Color { dark ? Color(hex: 0xf2f2f2) : ink }
    private var accent: Color { dark ? Color.pink : Color(hex: theme.link) }
    private var look: ReadLook { ReadLook(theme: theme, font: font, size: size, lines: lines, margin: margin, bold: bold, justify: justify) }
    private var notes: [BookNote] { store.notes[saved.id] ?? [] }
    /// the bookmarks on the page being read
    private var here: [BookNote] {
        notes.filter { n in
            guard !n.isLight else { return false }
            if let p = pager { return n.part == p.part && Int((n.partPlace * Double(p.pages)).rounded()) == p.page }
            return n.part == page
        }
    }

    var body: some View {
        ZStack {
            (isComic ? Color.black : Color(hex: theme.bg)).animation(.easeOut(duration: 0.2), value: theme)
            if let pager { PagerView(pager: pager) }
            else if let doc { PdfView(doc: doc, page: $page, bg: UIColor(Color(hex: theme.bg)), onTap: tap).padding(.top, Insets.top).padding(.bottom, Insets.bottom) }
            else if !comic.isEmpty {
                let c = comic
                PhotoPager(src: PagerSource(count: c.count, low: { _ in nil }, load: { i, _ in await Task.detached { UIImage(contentsOfFile: c[i].path)?.preparingForDisplay() }.value }), index: $page,
                           onTap: { x in if x < 0.22 { page = max(0, page - 1) } else if x > 0.78 { page = min(c.count - 1, page + 1) } else { tap() } })
            } else if !failed.isEmpty {
                VStack(spacing: 18) { Text(failed).font(.q(16)).foregroundStyle(ink).multilineTextAlignment(.center); Btn(label: "Back", kind: .primary, action: close).frame(maxWidth: 200) }.padding(40)
            }
            // always there, quietly: how far through, and a ribbon on a bookmarked page
            if panel == nil, !chrome || saved.kind == "epub", failed.isEmpty {
                Text(foot).font(.q(12)).foregroundStyle(ink.opacity(0.5)).monospacedDigit().frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, Insets.bottom + 6).opacity(chrome ? 0 : 1).allowsHitTesting(false)
            }
            if !chrome, !here.isEmpty {
                Image(systemName: "bookmark.fill").font(.system(size: 20)).foregroundStyle(accent).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing).padding(.top, Insets.top + 8).padding(.trailing, 26).allowsHitTesting(false).accessibilityLabel("Bookmarked")
            }
            bars
            if let b = back, panel == nil {
                Button { jump(to: b) } label: {
                    Label("Back to \(pager != nil ? "\(Int((b.place * 100).rounded()))%" : "page \(b.part + 1)")", systemImage: "arrow.uturn.backward").font(.q(14)).foregroundStyle(light).padding(.horizontal, 16).frame(height: 40).background { glass(20) }.contentShape(Capsule())
                }
                .buttonStyle(PressStyle()).frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, Insets.bottom + (chrome ? 76 : 30)).transition(.opacity)
            }
        }
        .ignoresSafeArea()
        .statusBarHidden(true).persistentSystemOverlays(chrome ? .automatic : .hidden)
        .environment(\.colorScheme, dark ? .dark : .light)
        .confirmationDialog("Highlight", isPresented: Binding(get: { tapped != nil }, set: { if !$0 { tapped = nil } }), presenting: tapped) { n in
            Button("Copy") { UIPasteboard.general.string = n.text }
            Button("Remove highlight", role: .destructive) { drop(n) }
        } message: { n in Text(n.text) }
        .task { await open() }
        .task(id: query) { await search() }
        .onChange(of: page) { moved() }
        .onChange(of: look) { pager?.style(look) }
        .onChange(of: fades) { pager?.fades = fades }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true; bright = Double(screen?.brightness ?? 0.5) }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false; dim(false); send?.cancel(); Task { await store.sync() } }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { _ in dim(false); Task { await store.sync() } }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in dim(true) }
    }

    private var foot: String {
        if let p = pager {
            let left = p.pages - p.page - 1
            let rest = left == 0 ? "last page of this part" : footTime ? p.minutesLeft.map { "\(max(1, $0)) min left in this part" } : nil
            return "\(Int((p.place * 100).rounded()))%  ·  " + (rest ?? "\(left) \(left == 1 ? "page" : "pages") left in this part")
        }
        return pages > 0 ? "\(page + 1) of \(pages)" : ""
    }

    // MARK: the bars

    private var bars: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                disc("chevron.down", "Close", close)
                VStack(spacing: 1) {
                    Text(saved.title).font(.q(16)).lineLimit(1)
                    if let a = saved.author { Text(a).font(.q(12)).opacity(0.7).lineLimit(1) }
                }
                .foregroundStyle(light).frame(maxWidth: .infinity)
                disc(here.isEmpty ? "bookmark" : "bookmark.fill", here.isEmpty ? "Bookmark this page" : "Remove the bookmark", on: !here.isEmpty) { ribbon() }
                disc("textformat.size", "Reading settings", on: panel == .look) { flip(.look) }
            }
            .padding(.horizontal, 16).padding(.top, Insets.top + 4).padding(.bottom, 14)
            .background { LinearGradient(colors: [backing, backing, backing.opacity(0)], startPoint: .top, endPoint: .bottom) }
            if panel == .find { finder.background { glass(26) }.background { stop }.padding(.horizontal, 16) }
            Spacer(minLength: 0)
            if panel != .find {
                VStack(spacing: 10) {
                    if panel == .contents { contents } else if panel == .look { settings } else {
                        HStack(spacing: 6) {
                            tool("list.bullet", "Contents, bookmarks and highlights") { tab = marks.isEmpty ? .marks : .contents; flip(.contents) }
                            if !isComic { tool("magnifyingglass", "Search in the book") { flip(.find); typing = true } }
                            Slider(value: Binding(get: { drag ?? place }, set: { drag = $0 }), in: 0...1) { on in
                                guard !on, let d = drag else { return }
                                leave()
                                if let p = pager { p.go(whole: min(d, 0.9999)) } else { page = Int((d * Double(max(0, pages - 1))).rounded()) }
                                drag = nil
                            }
                            .tint(accent).padding(.leading, 6).accessibilityLabel("Place in the book")
                            Text(pager != nil ? "\(Int(((drag ?? place) * 100).rounded()))%" : "\((drag.map { Int(($0 * Double(max(0, pages - 1))).rounded()) } ?? page) + 1)/\(pages)")
                                .font(.q(14)).monospacedDigit().frame(minWidth: 44, alignment: .trailing)
                        }
                        .foregroundStyle(light).padding(.horizontal, 14).frame(height: 58)
                    }
                }
                .background { glass(26) }
                .background { stop } // a tap between the buttons isn't one on the page
                .padding(.horizontal, 16).padding(.bottom, Insets.bottom + 6)
            }
        }
        .opacity(chrome && failed.isEmpty ? 1 : 0).allowsHitTesting(chrome && failed.isEmpty)
        // a book that wouldn't open still has its way out, above
    }
    private var stop: some View { Color.clear.contentShape(Rectangle()).onTapGesture {}.accessibilityHidden(true) }
    private var backing: Color { (isComic ? Color.black : Color(hex: theme.bg)).opacity(0.94) }
    /// glass at night; on a light page (where glass turns a dull grey) a sheet of the same paper
    @ViewBuilder private func glass(_ r: CGFloat) -> some View {
        let s = RoundedRectangle(cornerRadius: r, style: .continuous)
        if dark { Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.5)), in: s).allowsHitTesting(false) }
        else { s.fill(Color(hex: theme.bg)).overlay(s.stroke(ink.opacity(0.14), lineWidth: 1)).shadow(color: .black.opacity(0.14), radius: 12, y: 3).allowsHitTesting(false) }
    }
    private func disc(_ sf: String, _ label: String, on: Bool = false, _ a: @escaping () -> Void) -> some View {
        Button(action: a) {
            Image(systemName: sf).font(.system(size: 17, weight: .semibold)).foregroundStyle(on ? accent : dark ? .white : ink).frame(width: 44, height: 44)
                .background { glass(22) }.contentShape(Circle())
        }
        .buttonStyle(PressStyle()).accessibilityLabel(label)
    }
    private func tool(_ sf: String, _ label: String, _ a: @escaping () -> Void) -> some View {
        Button(action: a) { Image(systemName: sf).font(.system(size: 18, weight: .medium)).frame(width: 40, height: 54).contentShape(Rectangle()) }.buttonStyle(PressStyle()).accessibilityLabel(label)
    }

    // MARK: contents, bookmarks, highlights

    private var marks: [Epub.Mark] { pager?.book.marks ?? outline }

    private var contents: some View {
        let now = pager?.part ?? page
        let at = marks.last { $0.part <= now }?.id
        let mine = notes.filter { $0.isLight == (tab == .lights) }
        let tabs = Tab.allCases.filter { $0 == .marks || ($0 == .contents ? !marks.isEmpty : pager != nil) }
        return VStack(spacing: 0) {
            HStack(spacing: 8) { ForEach(tabs, id: \.self) { t in pill(t.rawValue, tab == t) { tab = t } } }.padding(.horizontal, 14).padding(.top, 14).padding(.bottom, 4)
            if tab == .contents {
                ScrollViewReader { sr in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 0) {
                            ForEach(marks) { m in
                                Button { leave(); if let p = pager { p.open(m) } else { page = m.part }; shut() } label: {
                                    Text(m.title).font(.q(16)).foregroundStyle(m.id == at ? accent : light).lineLimit(2).multilineTextAlignment(.leading)
                                        .padding(.leading, 20 + CGFloat(min(3, m.depth)) * 16).padding(.trailing, 20).padding(.vertical, 11).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
                                }
                                .buttonStyle(PressStyle()).id(m.id)
                            }
                        }
                        .padding(.vertical, 8)
                    }
                    .onAppear { if let at { sr.scrollTo(at, anchor: .center) } }
                }
            } else if mine.isEmpty {
                Text(tab == .marks ? "Tap the ribbon at the top to bookmark a page." : "Hold a word, choose the passage, then tap Highlight.").font(.q(15)).foregroundStyle(light.opacity(0.7)).multilineTextAlignment(.center).padding(30).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(mine) { n in
                            HStack(spacing: 4) {
                                Button { leave(); if let p = pager { p.open(n) } else { page = n.part }; shut() } label: {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(n.text.isEmpty ? "Bookmark" : n.text).font(.q(15)).foregroundStyle(light).lineLimit(3).multilineTextAlignment(.leading)
                                        Text(pager != nil ? [marks.last { $0.part <= n.part }?.title, "\(Int((n.place * 100).rounded()))%"].compactMap { $0 }.joined(separator: " · ") : "Page \(n.part + 1)").font(.q(12)).foregroundStyle(light.opacity(0.6)).lineLimit(1)
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                                }
                                .buttonStyle(PressStyle())
                                Button { drop(n) } label: { Image(systemName: "xmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(light.opacity(0.6)).frame(width: 44, height: 44).contentShape(Rectangle()) }.buttonStyle(PressStyle()).accessibilityLabel("Remove")
                            }
                            .padding(.leading, 20).padding(.trailing, 6).padding(.vertical, 8)
                        }
                    }
                    .padding(.vertical, 6)
                }
            }
        }
        .frame(height: UIScreen.main.bounds.height * 0.52)
    }

    private func ribbon() {
        if !here.isEmpty { store.drop(Set(here.map(\.id)), from: saved.id); return }
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if let p = pager {
            let n = BookNote(part: p.part, partPlace: p.partPlace, place: p.place, text: "")
            Task { var n = n; n.text = await p.opening(); store.add(n, to: saved.id) }
        } else {
            store.add(BookNote(part: page, partPlace: 0, place: place, text: EpubPager.tidy(doc?.page(at: page)?.string ?? "", 90)), to: saved.id)
        }
    }
    private func drop(_ n: BookNote) { store.drop([n.id], from: saved.id); pager?.lights = notes }

    // MARK: going somewhere, and back

    private func leave() { back = pager.map { Spot(part: $0.part, f: $0.partPlace, place: $0.place) } ?? Spot(part: page, f: 0, place: place) }
    private func jump(to s: Spot) { if let p = pager { p.open(BookNote(part: s.part, partPlace: s.f, place: s.place, text: "")) } else { page = s.part }; withAnimation(.easeOut(duration: 0.2)) { back = nil } }
    private func shut() { typing = false; withAnimation(.easeOut(duration: 0.2)) { panel = nil; chrome = false } }

    // MARK: finding

    private var finder: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(light.opacity(0.6))
                TextField("Search in this book", text: $query).font(.q(16)).foregroundStyle(light).tint(accent).focused($typing).submitLabel(.search).autocorrectionDisabled()
                if looking { ProgressView().tint(light) }
                Button { typing = false; withAnimation(.easeOut(duration: 0.2)) { panel = nil } } label: { Image(systemName: "xmark").font(.system(size: 14, weight: .semibold)).foregroundStyle(light).frame(width: 40, height: 44).contentShape(Rectangle()) }.buttonStyle(PressStyle()).accessibilityLabel("Close search")
            }
            .padding(.leading, 18).padding(.trailing, 8).frame(height: 56)
            if query.trimmingCharacters(in: .whitespaces).count > 1, !hits.isEmpty || !looking {
                if hits.isEmpty { Text("Nothing found").font(.q(15)).foregroundStyle(light.opacity(0.7)).padding(.bottom, 18) } else {
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 0) {
                            ForEach(hits) { h in
                                Button { leave(); if let p = pager { p.open(found: Epub.pattern(query), h.nth, in: h.part) } else { page = h.part }; shut() } label: {
                                    VStack(alignment: .leading, spacing: 3) {
                                        (Text(h.before) + Text(h.word).foregroundStyle(accent).bold() + Text(h.after)).font(.q(15)).foregroundStyle(light).lineLimit(3).multilineTextAlignment(.leading)
                                        Text(h.place).font(.q(12)).foregroundStyle(light.opacity(0.6)).lineLimit(1)
                                    }
                                    .padding(.horizontal, 20).padding(.vertical, 9).frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                                }
                                .buttonStyle(PressStyle())
                            }
                        }
                        .padding(.bottom, 8)
                    }
                    .scrollDismissesKeyboard(.immediately).frame(height: UIScreen.main.bounds.height * 0.36)
                }
            }
        }
    }

    private func search() async {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard q.count > 1 else { hits = []; looking = false; return }
        looking = true
        defer { if !Task.isCancelled { looking = false } }
        try? await Task.sleep(for: .milliseconds(300))
        guard !Task.isCancelled, let re = try? NSRegularExpression(pattern: Epub.pattern(q), options: .caseInsensitive) else { return }
        var out: [Hit] = []
        for part in 0..<(pager?.book.parts.count ?? pages) {
            if Task.isCancelled { return }
            var text = ""
            if let u = pager?.book.parts[part] { text = await Task.detached { Epub.words(u) }.value } else { text = doc?.page(at: part)?.string ?? ""; await Task.yield() }
            let n = text as NSString, title = pager != nil ? marks.last { $0.part <= part }?.title ?? "Part \(part + 1)" : "Page \(part + 1)"
            for (k, m) in re.matches(in: text, range: NSRange(location: 0, length: n.length)).enumerated() {
                let a = max(0, m.range.location - 50), e = m.range.location + m.range.length, b = min(n.length, e + 80)
                let tidy = { (s: String) in s.replacingOccurrences(of: "[\\s\\u00a0\\ue000]+", with: " ", options: .regularExpression) }
                out.append(Hit(id: out.count, part: part, nth: k, before: (a > 0 ? "…" : "") + tidy(n.substring(with: NSRange(location: a, length: m.range.location - a))), word: tidy(n.substring(with: m.range)), after: tidy(n.substring(with: NSRange(location: e, length: b - e))) + "…", place: title))
                if out.count >= 300 { break }
            }
            if out.count >= 300 { break }
        }
        if !Task.isCancelled { hits = out }
    }

    // MARK: settings

    private var settings: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 14) {
                HStack(spacing: 12) {
                    Image(systemName: "sun.min").foregroundStyle(light)
                    Slider(value: Binding(get: { bright }, set: { bright = $0; if brightBefore == nil { brightBefore = screen?.brightness }; screen?.brightness = CGFloat($0) }), in: 0...1).tint(accent).accessibilityLabel("Brightness")
                    Image(systemName: "sun.max").foregroundStyle(light)
                }
                .frame(height: 40)
                if !isComic {
                    HStack(spacing: 8) {
                        ForEach(ReadTheme.allCases, id: \.self) { t in
                            Button { theme = t } label: {
                                Text(t.name).font(.q(15)).foregroundStyle(Color(hex: t.ink)).frame(maxWidth: .infinity).frame(height: 44).background(Color(hex: t.bg), in: Capsule())
                                    .overlay(Capsule().stroke(t == theme ? Color(hex: t.link) : Color(hex: t.ink).opacity(0.2), lineWidth: t == theme ? 2 : 1))
                            }
                            .buttonStyle(PressStyle()).accessibilityAddTraits(t == theme ? .isSelected : [])
                        }
                    }
                }
                if saved.kind == "epub" {
                    HStack(spacing: 8) {
                        sizeBtn("textformat.size.smaller", "Smaller text", -10)
                        Text("\(size)%").font(.q(15)).monospacedDigit().foregroundStyle(light).frame(width: 70)
                        sizeBtn("textformat.size.larger", "Larger text", 10)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(ReadFont.allCases, id: \.self) { f in
                                Button { font = f } label: {
                                    Text(f.name).font(f.sample).foregroundStyle(f == font ? Color(hex: theme.bg) : light).padding(.horizontal, 16).frame(height: 44)
                                        .background(f == font ? accent : light.opacity(0.1), in: Capsule())
                                }
                                .buttonStyle(PressStyle()).accessibilityAddTraits(f == font ? .isSelected : [])
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                    .padding(.horizontal, -16)
                    row("Line spacing") { pick(["Close", "Normal", "Open"], $lines) }
                    row("Margins") { pick(["Narrow", "Normal", "Wide"], $margin) }
                    row("Page turn") { pill("Slide", !fades) { fades = false }; pill("Fade", fades) { fades = true } }
                    row("At the bottom") { pill("Time left", footTime) { footTime = true }; pill("Pages left", !footTime) { footTime = false } }
                    Toggle("Bold text", isOn: $bold).font(.q(15)).foregroundStyle(light).tint(accent)
                    Toggle("Even right edge", isOn: $justify).font(.q(15)).foregroundStyle(light).tint(accent)
                    Button("Reset") { theme = .night; font = .serif; size = 115; lines = 1; margin = 1; bold = false; justify = false; fades = false; footTime = true }
                        .font(.q(15)).foregroundStyle(accent).frame(maxWidth: .infinity, minHeight: 44).buttonStyle(PressStyle())
                }
            }
            .padding(16)
        }
        .frame(height: isComic ? 72 : saved.kind == "epub" ? UIScreen.main.bounds.height * 0.5 : 130)
        .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
    }
    private func row(_ t: String, @ViewBuilder _ c: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 7) { Text(t).font(.q(13)).foregroundStyle(light.opacity(0.65)); HStack(spacing: 8) { c() } }.frame(maxWidth: .infinity, alignment: .leading)
    }
    @ViewBuilder private func pick(_ names: [String], _ v: Binding<Int>) -> some View { ForEach(names.indices, id: \.self) { i in pill(names[i], v.wrappedValue == i) { v.wrappedValue = i } } }
    private func pill(_ t: String, _ on: Bool, _ a: @escaping () -> Void) -> some View {
        Button(action: a) { Text(t).font(.q(15)).lineLimit(1).minimumScaleFactor(0.8).foregroundStyle(on ? Color(hex: isComic ? ReadTheme.night.bg : theme.bg) : light).frame(maxWidth: .infinity).frame(height: 42).background(on ? accent : light.opacity(0.1), in: Capsule()) }
            .buttonStyle(PressStyle()).accessibilityAddTraits(on ? .isSelected : [])
    }
    private func sizeBtn(_ sf: String, _ l: String, _ d: Int) -> some View {
        Button { size = max(70, min(220, size + d)) } label: {
            Image(systemName: sf).font(.system(size: 17)).foregroundStyle(light).frame(maxWidth: .infinity).frame(height: 44).background(light.opacity(0.1), in: Capsule())
        }
        .buttonStyle(PressStyle()).accessibilityLabel(l)
    }

    private var screen: UIScreen? { Insets.window?.windowScene?.screen }
    /// the brightness chosen here is only for reading: put back when the reader is left, taken up again on return
    private func dim(_ on: Bool) {
        guard let b = brightBefore else { return }
        screen?.brightness = on ? CGFloat(bright) : b
    }

    private func flip(_ p: Panel) { withAnimation(.spring(response: 0.34, dampingFraction: 0.88)) { panel = panel == p ? nil : p } }
    private func tap() {
        typing = false
        withAnimation(.easeOut(duration: 0.2)) { if panel != nil { panel = nil } else { chrome.toggle() } }
    }

    private func moved() {
        guard pager != nil || pages > 0 else { return }
        // opening it only lands where it was left: nothing for the server to hear (another device may be further on)
        let landing = !landed && (pager != nil || page == max(0, saved.part))
        landed = true
        if landing { store.landed(saved.id, part: pager?.part ?? page, partPlace: pager?.partPlace ?? 0, pages: pager == nil ? pages : nil) }
        else if let p = pager { store.moved(saved.id, place: p.atEnd ? 1 : p.place, part: p.part, partPlace: p.partPlace, pages: nil) }
        else { store.moved(saved.id, place: pages > 1 ? place : 1, part: page, partPlace: 0, pages: pages) }
        // the way back is offered until a few pages have been read here
        if let b = back { if b.turns >= 3 { withAnimation(.easeOut(duration: 0.2)) { back = nil } } else { back!.turns += 1 } }
        if panel == nil, chrome, drag == nil, opened { withAnimation(.easeOut(duration: 0.2)) { chrome = false } }
        // the server hears once the pages have stopped turning
        send?.cancel()
        send = Task { try? await Task.sleep(for: .seconds(8)); if !Task.isCancelled { await store.sync() } }
    }
    @State private var opened = false
    @State private var landed = false

    private func open() async {
        let dir = store.dir(saved.id), book = dir.appendingPathComponent("book")
        switch saved.kind {
        case "epub":
            guard let e = await Task.detached(operation: { try? Epub(book) }).value else { failed = BookError.bad.errorDescription!; return }
            let p = EpubPager(e)
            p.onTap = tap; p.onMove = moved; p.onJump = leave; p.fades = fades; p.lights = notes
            p.onLight = { n in store.add(n, to: saved.id); pager?.lights = notes }
            p.onNote = { tapped = $0 }
            p.style(look)
            pager = p
            // finished: from the start again
            if saved.done || saved.part >= e.parts.count { p.open(part: 0, at: 0) }
            else if saved.part < 0 { let w = e.place(saved.place); p.open(part: w.part, at: w.f) }
            else { p.open(part: saved.part, at: saved.partPlace) }
        case "pdf":
            guard let d = PDFDocument(url: dir.appendingPathComponent("book.pdf")), !d.isLocked, d.pageCount > 0 else { failed = BookError.locked.errorDescription!; return }
            page = saved.done ? 0 : max(0, min(d.pageCount - 1, saved.part))
            var out: [Epub.Mark] = []
            func walk(_ o: PDFOutline, _ depth: Int) {
                for i in 0..<o.numberOfChildren where out.count < 2000 {
                    guard let c = o.child(at: i) else { continue }
                    if let t = c.label, !t.isEmpty, let pg = c.destination?.page { out.append(Epub.Mark(id: out.count, title: t, part: d.index(for: pg), anchor: nil, depth: depth)) }
                    if depth < 6 { walk(c, depth + 1) }
                }
            }
            if let r = d.outlineRoot { walk(r, 0) }
            outline = out
            doc = d
        default:
            let c = Comic.pages(book)
            if c.isEmpty { failed = BookError.bad.errorDescription!; return }
            page = saved.done ? 0 : max(0, min(c.count - 1, saved.part))
            comic = c
        }
        try? await Task.sleep(for: .seconds(1.6))
        opened = true
        if panel == nil { withAnimation(.easeOut(duration: 0.3)) { chrome = false } }
    }
}
