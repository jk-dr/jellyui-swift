import PDFKit
import SwiftUI
import UIKit
import WebKit

// Reading a book: EPUBs a page at a time in the reader's own type and colours, PDFs and comics page by page.

enum ReadTheme: String, CaseIterable {
    case night, sepia, paper
    var bg: UInt32 { switch self { case .night: 0x0c0c0e; case .sepia: 0xf3e9d6; case .paper: 0xfbfbf9 } }
    var ink: UInt32 { switch self { case .night: 0xd6d3d0; case .sepia: 0x3f3222; case .paper: 0x1b1b1d } }
    var link: UInt32 { switch self { case .night: 0xf8cccc; case .sepia: 0x8a4b32; case .paper: 0x9a3b4a } }
    var name: String { switch self { case .night: "Night"; case .sepia: "Sepia"; case .paper: "Paper" } }
}
enum ReadFont: String, CaseIterable {
    case serif, sans, book
    var name: String { switch self { case .serif: "Serif"; case .sans: "Sans"; case .book: "Book’s own" } }
    var css: String { switch self { case .serif: "'New York', ui-serif, Georgia, serif"; case .sans: "-apple-system, system-ui, sans-serif"; case .book: "" } }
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
    @ObservationIgnored let web: WKWebView
    @ObservationIgnored private var css = ""
    /// where in the part to stand once it is laid out
    private enum Goal { case part(Double), last, anchor(String) }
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
        web = WKWebView(frame: .zero, configuration: c)
        super.init()
        web.isOpaque = false; web.backgroundColor = .clear; web.navigationDelegate = self; web.allowsLinkPreview = false
        let s = web.scrollView
        s.delegate = self; s.isPagingEnabled = true; s.showsHorizontalScrollIndicator = false; s.showsVerticalScrollIndicator = false
        s.contentInsetAdjustmentBehavior = .never; s.alwaysBounceHorizontal = true; s.alwaysBounceVertical = false; s.backgroundColor = .clear
        let t = UITapGestureRecognizer(target: self, action: #selector(tapped(_:))); t.delegate = self
        web.addGestureRecognizer(t)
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
    func go(whole w: Double) { let p = book.place(w); if p.part == part, ready { goal = .part(p.f); Task { await stand() } } else { load(p.part, .part(p.f)) } }

    func turn(_ d: Int) {
        guard ready, !turning else { return }
        if (0..<pages).contains(page + d) {
            page += d
            web.scrollView.setContentOffset(CGPoint(x: CGFloat(page) * size.width, y: 0), animated: true)
            onMove()
        } else { cross(d) }
    }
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

    func style(_ t: ReadTheme, _ f: ReadFont, _ pct: Int) {
        let hex = { (v: UInt32) in String(format: "#%06x", v) }
        css = """
        html{height:100vh!important;margin:0!important;padding:0!important;background:transparent!important;-webkit-text-size-adjust:\(pct)%!important}
        body{box-sizing:border-box!important;height:100vh!important;width:100vw!important;max-width:none!important;margin:0!important;padding:\(Int(Insets.top) + 54)px 26px \(Int(Insets.bottom) + 40)px!important;\
        column-width:calc(100vw - 52px)!important;column-gap:52px!important;column-fill:auto!important;background:transparent!important;color:\(hex(t.ink))!important;line-height:1.55;overflow-wrap:break-word;-webkit-hyphens:auto;hyphens:auto\(f.css.isEmpty ? "" : ";font-family:" + f.css + "!important")}
        body *{\(f.css.isEmpty ? "" : "font-family:inherit!important;")background-color:transparent!important;color:inherit!important;max-width:100%!important}
        pre,code,pre *,code *{font-family:ui-monospace,monospace!important;white-space:pre-wrap!important}
        a,a *{color:\(hex(t.link))!important;text-decoration:none}
        img,svg,video{max-width:100%!important;max-height:calc(100vh - \(Int(Insets.top + Insets.bottom) + 110)px)!important;object-fit:contain;break-inside:avoid}
        h1,h2,h3,h4{break-after:avoid;line-height:1.25;hyphens:none;-webkit-hyphens:none} p{orphans:2;widows:2}
        """
        if ready { goal = .part(partPlace); Task { await layout() } }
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
        }
        web.scrollView.setContentOffset(CGPoint(x: CGFloat(page) * size.width, y: 0), animated: false)
        onMove()
    }

    private func appear() {
        let out = leaving
        leaving = nil
        guard let out else { turning = false; UIView.animate(withDuration: 0.18) { self.web.alpha = 1 }; return }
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
        if p != page { page = p; onMove() }
    }
    func scrollViewWillEndDragging(_ s: UIScrollView, withVelocity v: CGPoint, targetContentOffset t: UnsafeMutablePointer<CGPoint>) {
        guard ready else { return }
        let last = CGFloat(pages - 1) * size.width
        if s.contentOffset.x > last + 24, v.x > -0.1 { t.pointee = CGPoint(x: last, y: 0); page = pages - 1; cross(1) }
        else if s.contentOffset.x < -24, v.x < 0.1 { t.pointee = .zero; page = 0; cross(-1) }
    }
    func viewForZooming(in scrollView: UIScrollView) -> UIView? { nil }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith o: UIGestureRecognizer) -> Bool { true }
    @objc private func tapped(_ g: UITapGestureRecognizer) {
        let p = g.location(in: web)
        Task {
            // a link takes its own tap
            if let l = await js("(function(){var e=document.elementFromPoint(\(p.x),\(p.y));return !!(e&&e.closest('a[href]'))})()") as? Bool, l { return }
            if p.x < size.width * 0.27 { turn(-1) } else if p.x > size.width * 0.73 { turn(1) } else { onTap() }
        }
    }

    func webView(_ webView: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard let u = a.request.url else { return .cancel }
        if a.navigationType != .linkActivated { return u.isFileURL || u.scheme == "about" ? .allow : .cancel }
        if u.isFileURL, let i = book.parts.firstIndex(where: { $0.path == u.standardizedFileURL.path }) {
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
    @State private var pager: EpubPager?
    @State private var doc: PDFDocument?
    @State private var comic: [URL] = []
    @State private var page = 0 // PDFs and comics
    @State private var failed = ""
    @State private var chrome = true
    @State private var panel: Panel?
    @State private var drag: Double?
    @State private var send: Task<Void, Never>?
    private enum Panel { case contents, look }

    private var pages: Int { doc?.pageCount ?? comic.count }
    private var place: Double { pager.map { opened || $0.ready ? $0.place : saved.place } ?? (pages > 1 ? Double(page) / Double(pages - 1) : 0) }
    private var ink: Color { Color(hex: saved.kind == "cbz" ? ReadTheme.night.ink : theme.ink) }
    private var dark: Bool { saved.kind == "cbz" || theme == .night }

    var body: some View {
        ZStack {
            (saved.kind == "cbz" ? Color.black : Color(hex: theme.bg)).animation(.easeOut(duration: 0.2), value: theme)
            if let pager { PagerView(pager: pager) }
            else if let doc { PdfView(doc: doc, page: $page, bg: UIColor(Color(hex: theme.bg)), onTap: tapped).padding(.top, Insets.top).padding(.bottom, Insets.bottom) }
            else if !comic.isEmpty {
                let c = comic
                PhotoPager(src: PagerSource(count: c.count, low: { _ in nil }, load: { i, _ in await Task.detached { UIImage(contentsOfFile: c[i].path)?.preparingForDisplay() }.value }), index: $page,
                           onTap: { x in if x < 0.22 { page = max(0, page - 1) } else if x > 0.78 { page = min(c.count - 1, page + 1) } else { tapped() } })
            } else if !failed.isEmpty {
                VStack(spacing: 18) { Text(failed).font(.q(16)).foregroundStyle(ink).multilineTextAlignment(.center); Btn(label: "Back", kind: .primary, action: close).frame(maxWidth: 200) }.padding(40)
            }
            // always there, quietly: how far through
            if panel == nil, !chrome || saved.kind == "epub", failed.isEmpty {
                Text(foot).font(.q(12)).foregroundStyle(ink.opacity(0.5)).monospacedDigit().frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, Insets.bottom + 6).opacity(chrome ? 0 : 1).allowsHitTesting(false)
            }
            bars
        }
        .ignoresSafeArea()
        .statusBarHidden(true).persistentSystemOverlays(chrome ? .automatic : .hidden)
        .environment(\.colorScheme, dark ? .dark : .light)
        .task { await open() }
        .onChange(of: page) { moved() }
        .onChange(of: theme) { restyle() }.onChange(of: font) { restyle() }.onChange(of: size) { restyle() }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false; send?.cancel(); Task { await BookStore.shared.sync() } }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { _ in Task { await BookStore.shared.sync() } }
    }

    private var foot: String {
        if let p = pager {
            let left = p.pages - p.page - 1
            return "\(Int((p.place * 100).rounded()))%  ·  " + (left == 0 ? "last page of this part" : "\(left) \(left == 1 ? "page" : "pages") left in this part")
        }
        return pages > 0 ? "\(page + 1) of \(pages)" : ""
    }

    private var bars: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                disc("chevron.down", "Close", close)
                VStack(spacing: 1) {
                    Text(saved.title).font(.q(16)).lineLimit(1)
                    if let a = saved.author { Text(a).font(.q(12)).opacity(0.7).lineLimit(1) }
                }
                .foregroundStyle(dark ? Color(hex: 0xf2f2f2) : ink).frame(maxWidth: .infinity)
                if saved.kind == "cbz" { Color.clear.frame(width: 44, height: 44) } else { disc("textformat.size", "Text and colours", on: panel == .look) { flip(.look) } }
            }
            .padding(.horizontal, 16).padding(.top, Insets.top + 4).padding(.bottom, 14)
            .background { LinearGradient(colors: [backing, backing, backing.opacity(0)], startPoint: .top, endPoint: .bottom) }
            Spacer(minLength: 0)
            VStack(spacing: 10) {
                if panel == .contents, let p = pager { contents(p) } else if panel == .look { look } else {
                    HStack(spacing: 12) {
                        if let p = pager, !p.book.marks.isEmpty {
                            Button { flip(.contents) } label: { Image(systemName: "list.bullet").font(.system(size: 18, weight: .medium)).frame(width: 40, height: 54).contentShape(Rectangle()) }
                                .buttonStyle(PressStyle()).accessibilityLabel("Contents")
                        }
                        Slider(value: Binding(get: { drag ?? place }, set: { drag = $0 }), in: 0...1) { on in
                            guard !on, let d = drag else { return }
                            if let p = pager { p.go(whole: min(d, 0.9999)) } else { page = Int((d * Double(max(0, pages - 1))).rounded()) }
                            drag = nil
                        }
                        .tint(dark ? Color.pink : Color(hex: theme.link))
                        Text(pager != nil ? "\(Int(((drag ?? place) * 100).rounded()))%" : "\((drag.map { Int(($0 * Double(max(0, pages - 1))).rounded()) } ?? page) + 1)/\(pages)")
                            .font(.q(14)).monospacedDigit().frame(minWidth: 44, alignment: .trailing)
                    }
                    .foregroundStyle(dark ? Color(hex: 0xf2f2f2) : ink).padding(.horizontal, 18).frame(height: 58)
                }
            }
            .background { glass(26) }
            .background { Color.clear.contentShape(Rectangle()).onTapGesture {}.accessibilityHidden(true) } // a tap between the buttons isn't one on the page
            .padding(.horizontal, 16).padding(.bottom, Insets.bottom + 6)
        }
        .opacity(chrome && failed.isEmpty ? 1 : 0).allowsHitTesting(chrome && failed.isEmpty)
        // a book that wouldn't open still has its way out, above
    }
    private var backing: Color { (saved.kind == "cbz" ? Color.black : Color(hex: theme.bg)).opacity(0.94) }
    /// glass at night; on a light page (where glass turns a dull grey) a sheet of the same paper
    @ViewBuilder private func glass(_ r: CGFloat) -> some View {
        let s = RoundedRectangle(cornerRadius: r, style: .continuous)
        if dark { Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.5)), in: s).allowsHitTesting(false) }
        else { s.fill(Color(hex: theme.bg)).overlay(s.stroke(ink.opacity(0.14), lineWidth: 1)).shadow(color: .black.opacity(0.14), radius: 12, y: 3).allowsHitTesting(false) }
    }
    private func disc(_ sf: String, _ label: String, on: Bool = false, _ a: @escaping () -> Void) -> some View {
        Button(action: a) {
            Image(systemName: sf).font(.system(size: 17, weight: .semibold)).foregroundStyle(on ? (dark ? Color.pink : Color(hex: theme.link)) : dark ? .white : ink).frame(width: 44, height: 44)
                .background { glass(22) }.contentShape(Circle())
        }
        .buttonStyle(PressStyle()).accessibilityLabel(label)
    }

    private func contents(_ p: EpubPager) -> some View {
        let here = p.book.marks.last { $0.part <= p.part }?.id
        return ScrollViewReader { sr in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    ForEach(p.book.marks) { m in
                        Button { p.open(m); withAnimation(.easeOut(duration: 0.2)) { panel = nil; chrome = false } } label: {
                            Text(m.title).font(.q(16)).foregroundStyle(m.id == here ? (dark ? Color.pink : Color(hex: theme.link)) : dark ? Color(hex: 0xe6e6e6) : ink).lineLimit(2).multilineTextAlignment(.leading)
                                .padding(.leading, 20 + CGFloat(min(3, m.depth)) * 16).padding(.trailing, 20).padding(.vertical, 11).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
                        }
                        .buttonStyle(PressStyle()).id(m.id)
                    }
                }
                .padding(.vertical, 8)
            }
            .frame(height: min(UIScreen.main.bounds.height * 0.55, CGFloat(p.book.marks.count) * 44 + 16))
            .onAppear { if let here { sr.scrollTo(here, anchor: .center) } }
        }
    }

    private var look: some View {
        VStack(spacing: 14) {
            HStack(spacing: 8) {
                ForEach(ReadTheme.allCases, id: \.self) { t in
                    Button { theme = t } label: {
                        Text(t.name).font(.q(15)).foregroundStyle(Color(hex: t.ink)).frame(maxWidth: .infinity).frame(height: 44).background(Color(hex: t.bg), in: Capsule())
                            .overlay(Capsule().stroke(t == theme ? Color(hex: t.link) : Color(hex: t.ink).opacity(0.2), lineWidth: t == theme ? 2 : 1))
                    }
                    .buttonStyle(PressStyle())
                }
            }
            if saved.kind == "epub" {
                HStack(spacing: 8) {
                    ForEach(ReadFont.allCases, id: \.self) { f in
                        Button { font = f } label: {
                            Text(f.name).font(f == .serif ? .system(size: 15, design: .serif) : f == .sans ? .system(size: 15) : .q(15))
                                .foregroundStyle(f == font ? (dark ? Color.bg : Color(hex: theme.bg)) : dark ? Color(hex: 0xf2f2f2) : ink).frame(maxWidth: .infinity).frame(height: 44)
                                .background(f == font ? (dark ? Color.pink : Color(hex: theme.link)) : (dark ? Color.white : ink).opacity(0.1), in: Capsule())
                        }
                        .buttonStyle(PressStyle())
                    }
                }
                HStack(spacing: 8) {
                    sizeBtn("textformat.size.smaller", "Smaller text", -10)
                    Text("\(size)%").font(.q(15)).monospacedDigit().foregroundStyle(dark ? Color(hex: 0xf2f2f2) : ink).frame(width: 70)
                    sizeBtn("textformat.size.larger", "Larger text", 10)
                }
            }
        }
        .padding(16)
    }
    private func sizeBtn(_ sf: String, _ l: String, _ d: Int) -> some View {
        Button { size = max(70, min(220, size + d)) } label: {
            Image(systemName: sf).font(.system(size: 17)).foregroundStyle(dark ? Color(hex: 0xf2f2f2) : ink).frame(maxWidth: .infinity).frame(height: 44).background((dark ? Color.white : ink).opacity(0.1), in: Capsule())
        }
        .buttonStyle(PressStyle()).accessibilityLabel(l)
    }

    private func flip(_ p: Panel) { withAnimation(.spring(response: 0.34, dampingFraction: 0.88)) { panel = panel == p ? nil : p } }
    private func tapped() {
        withAnimation(.easeOut(duration: 0.2)) { if panel != nil { panel = nil } else { chrome.toggle() } }
    }
    private func restyle() { pager?.style(theme, font, size) }

    private func moved() {
        guard pager != nil || pages > 0 else { return }
        if let p = pager { BookStore.shared.moved(saved.id, place: p.atEnd ? 1 : p.place, part: p.part, partPlace: p.partPlace, pages: nil) }
        else { BookStore.shared.moved(saved.id, place: pages > 1 ? place : 1, part: page, partPlace: 0, pages: pages) }
        if panel == nil, chrome, drag == nil, opened { withAnimation(.easeOut(duration: 0.2)) { chrome = false } }
        // the server hears once the pages have stopped turning
        send?.cancel()
        send = Task { try? await Task.sleep(for: .seconds(8)); if !Task.isCancelled { await BookStore.shared.sync() } }
    }
    @State private var opened = false

    private func open() async {
        let dir = BookStore.shared.dir(saved.id), book = dir.appendingPathComponent("book")
        switch saved.kind {
        case "epub":
            guard let e = await Task.detached(operation: { try? Epub(book) }).value else { failed = BookError.bad.errorDescription!; return }
            let p = EpubPager(e)
            p.onTap = tapped; p.onMove = moved
            p.style(theme, font, size)
            pager = p
            // finished: from the start again
            if saved.done || saved.part >= e.parts.count { p.open(part: 0, at: 0) }
            else if saved.part < 0 { let w = e.place(saved.place); p.open(part: w.part, at: w.f) }
            else { p.open(part: saved.part, at: saved.partPlace) }
        case "pdf":
            guard let d = PDFDocument(url: dir.appendingPathComponent("book.pdf")), !d.isLocked, d.pageCount > 0 else { failed = BookError.locked.errorDescription!; return }
            page = saved.done ? 0 : max(0, min(d.pageCount - 1, saved.part))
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
