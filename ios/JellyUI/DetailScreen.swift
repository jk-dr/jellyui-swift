import AVKit
import SwiftUI
import UIKit
import WebKit

/// One shape for a library item and a Seerr title.
struct DModel {
    var jf: String?
    var tmdb: String?
    var title: String
    var year: String?
    var runtime: String? // movies: minutes; shows: "3 seasons"
    var age: String?
    var score: Double?
    var genres: [String] = []
    var overview: String?
    var tagline: String?
    var director: String?
    var dirLabel: String
    var cast: [CastPerson] = []
    var poster: URL?
    var pct: Double = 0
    var left: Int = 0
    var trailer: String?
    var fav = false
    var inLib = false
    var canDelete = false
    var canPlayNow: Bool?
    var status: Int?
    var hasSeerr: Bool?
    var seasons: [TitleData.TSeason]?
}

struct CastPerson: Hashable { var name: String; var role: String?; var img: URL? }

private func runtimeText(_ min: Int) -> String { min >= 60 ? "\(min / 60)h \(min % 60)m" : "\(min)m" }

private func fromJf(_ it: Item, show: Bool) -> DModel {
    let ppl = it.people ?? []
    let dir = ppl.filter { $0.type == "Director" || $0.type == "Creator" }.compactMap { $0.name }.prefix(2).joined(separator: ", ")
    let pos = it.userData?.playbackPositionTicks ?? 0
    let total = it.runTimeTicks ?? 0
    let pct = total > 0 && pos > 0 ? Double(pos) / Double(total) * 100 : 0
    let mins = total > 0 ? Int((Double(total) / 600_000_000).rounded()) : 0
    return DModel(
        jf: it.id, tmdb: it.providerIds?["tmdb"], title: it.title, year: it.productionYear.map(String.init),
        runtime: show ? ((it.childCount ?? 0) > 0 ? "\(it.childCount!) \(it.childCount == 1 ? "season" : "seasons")" : "") : (mins > 0 ? String(mins) : nil),
        age: it.officialRating, score: it.communityRating, genres: it.genres ?? [], overview: it.overview, director: dir,
        dirLabel: show ? "Created by" : "Director",
        cast: ppl.filter { $0.type == "Actor" }.prefix(14).map { CastPerson(name: $0.name ?? "", role: $0.role, img: Pic.person($0)) },
        poster: Pic.poster(it, h: 600), pct: pct > 1 && pct < 95 ? pct : 0,
        left: total > 0 && pos > 0 ? Int((Double(total - pos) / 600_000_000).rounded()) : 0,
        trailer: it.remoteTrailers?.first?.url.flatMap { $0.lowercased().hasPrefix("http") ? $0 : nil },
        fav: it.userData?.isFavorite ?? false, inLib: true, canDelete: it.canDelete ?? false)
}

private func fromSeerr(_ t: TitleData, show: Bool) -> DModel {
    DModel(
        jf: t.jellyfinId, tmdb: t.tmdb, title: t.title ?? "", year: t.year,
        runtime: show ? ((t.seasons ?? []).isEmpty ? "" : "\(t.seasons!.count) \(t.seasons!.count == 1 ? "season" : "seasons")") : t.runtime,
        age: t.age, score: t.score, genres: t.genres ?? [], overview: t.overview, tagline: t.tagline, director: t.director,
        dirLabel: show ? "Created by" : "Director",
        cast: (t.cast ?? []).map { CastPerson(name: $0.name ?? "", role: $0.role, img: Pic.tmdb($0.photo, "w185")) },
        poster: Pic.tmdb(t.poster, "w342"), trailer: t.trailer.map { "https://www.youtube.com/watch?v=\($0)" },
        canPlayNow: t.canPlayNow, status: t.seerrStatus, hasSeerr: t.hasSeerrUser, seasons: t.seasons)
}

struct DetailScreen: View {
    let id: String
    let show: Bool
    @Environment(Nav.self) private var nav
    @Environment(Session.self) private var session
    @State private var item: Item?
    @State private var title: TitleData?
    @State private var error: String?
    @State private var favOverride: Bool?
    @State private var reqSent = false
    @State private var reqBusy = false
    @State private var reqErr = ""
    @State private var delBusy = false
    @State private var confirmDelete = false
    @State private var redirected = false
    @State private var next: Item?
    @State private var first: Item?
    @State private var nextLoaded = false
    @State private var waiting = false

    private var tmdbParam: String { id.hasPrefix("tmdb-") ? String(id.dropFirst(5)) : "" }

    static func playLabel(_ ep: Item?) -> String {
        guard let ep else { return "Play" }
        let verb = (ep.userData?.playbackPositionTicks ?? 0) > 0 ? "Resume" : "Play"
        let s = ep.parentIndexNumber.map { String($0) } ?? "?"
        let e = ep.indexNumber.map { String($0) } ?? "?"
        return "\(verb) S\(s) · E\(e)"
    }

    var body: some View {
        let model: DModel? = item.map { fromJf($0, show: show) } ?? ((title != nil && title?.jellyfinId == nil) ? fromSeerr(title!, show: show) : nil)
        Page {
            if let m = model { content(m) }
            else if let e = error { Note(e, error: true).padding(.horizontal, 12).padding(.top, 72) }
            else { ProgressView().tint(Color.dimText).frame(maxWidth: .infinity).padding(.top, 120) }
        }
        .task(id: id) { if item == nil && title == nil { await load() } }
        .onChange(of: nav.play) { _, n in if n == nil && item != nil { Task { await load() } } }
        .task(id: model?.tmdb) { await pollDownload(model) }
        .alert("Delete “\(model?.title ?? "")”?", isPresented: $confirmDelete) {
            Button("Cancel", role: .cancel) {}
            Button("Delete", role: .destructive) { Task { await delete(model) } }
        } message: { Text("This removes \(show ? "the show and all its episodes" : "the movie") and its files for everyone, stops any download, and stops anyone who is watching it right now.") }
    }

    // MARK: content

    @ViewBuilder private func content(_ m: DModel) -> some View {
        let fav = favOverride ?? m.fav
        let asked = reqSent || m.status == 2 || m.status == 3 || m.status == 4
        // the phone page: the search bar (with the Back button) sits above; a centred poster, then the text under it
        VStack(spacing: 0) {
            // the top: the episode or film being watched (muted, from where it was left), else the trailer, else the poster.
            // a tap plays from where the person was, or from the start (a show's first episode)
            DetailHero(poster: m.poster, title: m.title, preview: preview(m), trailer: m.trailer) { heroTap(m, asked: asked) }
            Text(m.title).font(.q(28)).foregroundStyle(Color.pink).multilineTextAlignment(.center).shadow(color: .black, radius: 4, y: 1)
                .frame(maxWidth: .infinity).padding(.top, 16)
            WrapCentered(spacing: 10) {
                if let y = m.year { Text(y).font(.q(14)).foregroundStyle(Color.midText) }
                if let r = m.runtime, !r.isEmpty { Text(show ? r : (Int(r).map(runtimeText) ?? r)).font(.q(14)).foregroundStyle(Color.midText) }
                if let a = m.age { Text(a).font(.q(12)).foregroundStyle(Color.midText).padding(.horizontal, 5).overlay(RoundedRectangle(cornerRadius: 6).stroke(Color(hex: 0x4a4a50), lineWidth: 1)) }
                if let s = m.score, s > 0 { Text("★ \(String(format: "%.1f", s))").font(.q(14)).foregroundStyle(Color.pink) }
                HStack(spacing: 5) {
                    Icon(name: show ? "tv" : "reel", size: 14, color: Color(hex: 0xf2f2f2))
                    Text(show ? "TV SHOW" : "MOVIE").font(.system(size: 11, weight: .bold)).tracking(0.9).foregroundStyle(Color(hex: 0xf2f2f2))
                }
                .padding(.horizontal, 8).padding(.vertical, 1).background(Color.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 6))
            }
            .padding(.top, 8)
            if !m.genres.isEmpty { Text(m.genres.joined(separator: " · ")).font(.q(13)).foregroundStyle(Color.dimText).multilineTextAlignment(.center).padding(.top, 8).frame(maxWidth: .infinity) }
            if let o = m.overview ?? m.tagline { Text(o).font(.q(15)).foregroundStyle(Color(hex: 0xd4d4d4)).lineSpacing(4).padding(.top, 14).frame(maxWidth: .infinity, alignment: .leading) }
            if let d = m.director, !d.isEmpty {
                (Text("\(m.dirLabel) ").foregroundStyle(Color.dimText) + Text(d).foregroundStyle(Color.midText)).font(.q(13)).padding(.top, 16).frame(maxWidth: .infinity, alignment: .leading)
            }
            if let t = m.tmdb, let r = PendingRequest.byTmdb[t] { RequestInfo(r: r).padding(.top, 18) }
        }
        .padding(.horizontal, 28).padding(.top, 72)

        VStack(alignment: .leading, spacing: 0) {
            if m.pct > 0 {
                Text("\(m.left) min left").font(.q(14)).foregroundStyle(Color.dimText).padding(.top, 18)
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.white.opacity(0.2))
                    GeometryReader { g in Capsule().fill(Color.pink).frame(width: g.size.width * min(1, m.pct / 100)) }
                }.frame(height: 8).padding(.top, 6)
            }
            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    playButton(m, asked: asked)
                    if m.inLib, let jf = m.jf {
                        Button {
                            favOverride = !fav
                            Task { await Api.setFavourite(jf, !fav) }
                        } label: {
                            Icon(name: "heart", size: 20, color: fav ? .pink : Color(hex: 0x8a8a90))
                                .frame(width: 44, height: 44).background(Color.surfaceHi, in: Circle())
                        }
                        .buttonStyle(PressStyle())
                        .accessibilityLabel(fav ? "Remove from favourites" : "Add to favourites")
                        if !show { DownloadButton(id: jf) }
                    }
                }
                if !show, m.inLib, let jf = m.jf { DownloadStatus(id: jf).frame(maxWidth: .infinity, alignment: .leading) }
                let extra = extras(m, fav: fav)
                if !extra.isEmpty { ActionRow(items: extra) }
            }
            .padding(.top, 18)
            let hint = hintText(m, asked: asked)
            if !hint.isEmpty || !reqErr.isEmpty {
                Text(reqErr.isEmpty ? hint : reqErr).font(.q(14)).foregroundStyle(reqErr.isEmpty ? Color(hex: 0xa9a9a9) : Color.danger).padding(.top, 10)
            }
        }
        .padding(.horizontal, 28)

        if show { SeasonsView(m: m) }

        if !m.cast.isEmpty || !(m.director ?? "").isEmpty {
            let crew: [CastPerson] = ((m.director ?? "").isEmpty ? [] : [CastPerson(name: String(m.director!.split(separator: ",").first ?? ""), role: m.dirLabel == "Created by" ? "Creator" : "Director", img: nil)]) + m.cast
            Text("Cast & Crew").font(.q(20)).foregroundStyle(Color.pink).shadow(color: .black, radius: 4, y: 1)
                .padding(.leading, 28).padding(.top, 28).frame(maxWidth: .infinity, alignment: .leading)
            HRow(height: 150, pad: 28) { ForEach(Array(crew.enumerated()), id: \.offset) { _, c in CastCard(c: c) } }
        }
    }

    private func extras(_ m: DModel, fav: Bool) -> [Act] {
        var out: [Act] = []
        // no Trailer button when the header is already playing the trailer
        let inHeader = preview(m) == nil && DetailHero.ytId(m.trailer) != nil
        if !inHeader, let t = m.trailer, let u = URL(string: t) { out.append(Act(id: "trailer", icon: "trailer", label: "Trailer", action: { UIApplication.shared.open(u) })) }
        if m.canDelete && session.isAdmin { out.append(Act(id: "del", icon: "trash", label: delBusy ? "Deleting…" : "Delete", kind: .danger, busy: delBusy, action: { confirmDelete = true })) }
        return out
    }

    /// what the top plays muted: the episode up next when the show is under way, the film when it was started
    private func preview(_ m: DModel) -> (id: String, start: Double)? {
        guard m.inLib else { return nil }
        if show {
            guard let n = next else { return nil }
            let pos = Double(n.userData?.playbackPositionTicks ?? 0) / 1e7
            let begun = pos > 0 || (n.parentIndexNumber ?? 1) > 1 || (n.indexNumber ?? 1) > 1
            return begun ? (n.id, pos) : nil
        }
        guard m.pct > 0, let jf = m.jf, let it = item else { return nil }
        return (jf, Double(it.userData?.playbackPositionTicks ?? 0) / 1e7)
    }

    private func heroTap(_ m: DModel, asked: Bool) {
        if m.inLib, let jf = m.jf {
            if show {
                // where they were, or season 1 episode 1
                if let p = preview(m) { nav.play = PlayRequest(itemId: p.id) }
                else if let f = first ?? next { nav.play = PlayRequest(itemId: f.id) }
                else { Task { await loadFirst(jf) } }
            } else { nav.play = PlayRequest(itemId: jf) }
        } else if !show, m.canPlayNow == true, let t = m.tmdb {
            nav.play = PlayRequest(tmdb: t)
        } else if let t = m.trailer, let u = URL(string: t) {
            UIApplication.shared.open(u)
        }
    }

    private func loadFirst(_ id: String) async {
        if let s = try? await Api.seasons(id), let sid = s.first?.id, let eps = try? await Api.episodes(id, season: sid), let e = eps.first {
            first = e; nav.play = PlayRequest(itemId: e.id)
        }
    }

    private func hintText(_ m: DModel, asked: Bool) -> String {
        if m.inLib { return "" }
        if !show && m.canPlayNow == true { return "Not in your library yet. It starts streaming as it downloads." }
        if m.hasSeerr == false { return "Sign in to Seerr once with this account to request titles." }
        if asked { return "Requested. It will appear in your library when it is ready." }
        return show ? "Shows are request only. Every season is requested." : "Your account can request this movie."
    }

    @ViewBuilder private func playButton(_ m: DModel, asked: Bool) -> some View {
        if m.inLib, let jf = m.jf {
            if show {
                let nu = next ?? first
                let label = Self.playLabel(nu)
                Btn(label: label, icon: "play", kind: .primary, disabled: nu == nil) { if let nu { nav.play = PlayRequest(itemId: nu.id) } }
            } else {
                Btn(label: waiting ? "Wait for download" : (m.pct > 0 ? "Resume" : "Play"), icon: "play", kind: .primary) { nav.play = PlayRequest(itemId: jf) }
            }
        } else if !show, m.canPlayNow == true, let t = m.tmdb {
            Btn(label: waiting ? "Wait for download" : "Play now", icon: "play", kind: .primary) { nav.play = PlayRequest(tmdb: t) }
        } else {
            Btn(label: asked ? "Requested" : "Request", kind: .primary, busy: reqBusy, disabled: asked || m.hasSeerr == false || m.tmdb == nil) {
                Task { await request(m) }
            }
        }
    }

    // MARK: loading and actions

    /// Replaces this page with a library copy of the same title. Pops this page only if it is still the top of the tab it opened in.
    private func redirectHere(_ dest: Route, _ route: Route, _ tab: RootTab) {
        if nav.tab == tab, nav.paths[tab]?.last == route { nav.paths[tab]?.removeLast() }
        if nav.tab == tab { nav.go(dest) } else { nav.paths[tab, default: []].append(dest) }
    }

    private func load() async {
        error = nil
        let tab = nav.tab
        let route: Route = show ? .show(id) : .movie(id)
        if !tmdbParam.isEmpty {
            do {
                let t = try await Plugin.title(show ? "tv" : "movie", tmdbParam)
                // a Seerr title that is in the library after all: open the library page instead
                if let jf = t.jellyfinId, !redirected {
                    redirected = true
                    redirectHere(show ? .show(jf) : .movie(jf), route, tab)
                    return
                }
                title = t
            } catch { self.error = (error as? ApiError)?.status == 404 ? "Not found" : error.localizedDescription }
        } else {
            do {
                let it = try await Api.item(id)
                let tm = it.providerIds?["tmdb"]
                // a library movie that is only an on-demand stub: open the title page
                if !show, it.mediaSources == nil, let tm, !redirected {
                    redirected = true
                    redirectHere(.movie("tmdb-" + tm), route, tab)
                    return
                }
                item = it
                if show { await loadNext(it.id) }
            } catch { self.error = error.localizedDescription }
        }
    }

    private func loadNext(_ id: String) async {
        let r: ItemsResult? = try? await Api.get("/Shows/NextUp", ["userId": Api.uid, "seriesId": id, "limit": 1])
        next = r?.items.first
        if next == nil || preview(fromJf(item!, show: true)) == nil {
            // nothing "up next": play from the first episode
            if let s = try? await Api.seasons(id), let sid = s.first?.id, let eps = try? await Api.episodes(id, season: sid) { first = eps.first }
        }
        nextLoaded = true
    }

    private func pollDownload(_ m: DModel?) async {
        guard !show, let tmdb = m?.tmdb, (m?.inLib ?? false) || (m?.canPlayNow ?? false) else { return }
        let names = ["Requested", "Grabbing", "Preparing", "Streaming", "Downloading", "InLibrary", "Failed", "Cancelled"]
        while !Task.isCancelled {
            if let r = await Plugin.onDemandStatus(tmdb) {
                let low = Dictionary(r.map { ($0.key.lowercased(), $0.value) }, uniquingKeysWith: { _, b in b })
                let st: String = (low["status"] as? Int).flatMap { names.indices.contains($0) ? names[$0] : nil } ?? (low["status"] as? String) ?? ""
                let gate = (low["gate"] as? [String: Any])?.first { $0.key.lowercased() == "open" }?.value as? Bool ?? false
                waiting = ["Requested", "Grabbing", "Preparing", "Streaming", "Downloading"].contains(st) && !gate
                // finished, failed or cancelled: nothing more to wait for, stop polling
                if ["InLibrary", "Failed", "Cancelled"].contains(st) { return }
            }
            try? await Task.sleep(nanoseconds: 5_000_000_000)
        }
    }

    private func request(_ m: DModel) async {
        guard let t = m.tmdb, let n = Int(t) else { return }
        reqBusy = true; reqErr = ""
        defer { reqBusy = false }
        do { try await Plugin.request(show ? "tv" : "movie", n); reqSent = true } catch { reqErr = error.localizedDescription }
    }

    private func delete(_ m: DModel?) async {
        guard let jf = m?.jf else { return }
        delBusy = true
        do { try await Plugin.deleteItem(jf); Mem.clear(); nav.back() } catch { delBusy = false; reqErr = error.localizedDescription }
    }
}

extension Session {
    var isAdmin: Bool { UserDefaults.standard.bool(forKey: "admin") }
}

/// Items wrap onto new lines and each line is centred (the web's flex-wrap + justify centre).
struct WrapCentered: Layout {
    var spacing: CGFloat = 10
    var lineSpacing: CGFloat = 4
    private func rows(_ proposal: ProposedViewSize, _ subviews: Subviews) -> [[(Int, CGSize)]] {
        let maxW = proposal.width ?? 300
        var out: [[(Int, CGSize)]] = [[]]
        var x: CGFloat = 0
        for (i, s) in subviews.enumerated() {
            let sz = s.sizeThatFits(.unspecified)
            if x > 0 && x + sz.width > maxW { out.append([]); x = 0 }
            out[out.count - 1].append((i, sz)); x += sz.width + spacing
        }
        return out
    }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let r = rows(proposal, subviews)
        let h = r.reduce(0) { $0 + ($1.map { $0.1.height }.max() ?? 0) } + lineSpacing * CGFloat(max(0, r.count - 1))
        return CGSize(width: proposal.width ?? 300, height: h)
    }
    func placeSubviews(in b: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = b.minY
        for row in rows(proposal, subviews) {
            let w = row.reduce(0) { $0 + $1.1.width } + spacing * CGFloat(row.count - 1)
            let h = row.map { $0.1.height }.max() ?? 0
            var x = b.minX + (b.width - w) / 2
            for (i, sz) in row { subviews[i].place(at: CGPoint(x: x, y: y + (h - sz.height) / 2), anchor: .topLeading, proposal: ProposedViewSize(sz)); x += sz.width + spacing }
            y += h + lineSpacing
        }
    }
}

struct CastCard: View {
    let c: CastPerson
    var body: some View {
        VStack(spacing: 0) {
            Group {
                if let u = c.img { Pic_(u, radius: 32) } else {
                    Color.surfaceHi.overlay(Text(String(c.name.prefix(1))).font(.q(26)).foregroundStyle(Color.pink))
                }
            }
            .frame(width: 64, height: 64).clipShape(Circle()).padding(.bottom, 10)
            Text(c.name).font(.q(12)).foregroundStyle(Color(hex: 0xd4d4d4)).multilineTextAlignment(.center).lineLimit(2)
            if let r = c.role { Text(r).font(.q(11)).foregroundStyle(Color.dimText).lineLimit(1) }
        }
        .padding(6).frame(width: 92)
    }
}

// MARK: - Seasons and episodes

struct Ep: Identifiable, Hashable {
    var id: String
    var jf: String?
    var n: Int?
    var name: String
    var overview: String?
    var min: Int?
    var pct: Double
    var img: URL?
}

struct SeasonsView: View {
    let m: DModel
    @Environment(Nav.self) private var nav
    @State private var seasons: [(id: String, name: String, n: Int?)] = []
    @State private var picked: Int?
    @State private var eps: [Ep] = []
    @State private var loading = true
    @State private var open = false
    @State private var startIdx = 0
    @State private var err: String?
    @State private var removeSeasonAsk = false

    private var lib: Bool { m.inLib && m.jf != nil }

    var body: some View {
        let cur = picked ?? startIdx
        VStack(alignment: .leading, spacing: 0) {
            if !seasons.isEmpty {
                HStack(spacing: 12) {
                    Button { open = true } label: {
                        HStack(spacing: 4) {
                            Text(seasons.indices.contains(cur) ? seasons[cur].name : "").font(.q(15)).foregroundStyle(Color.pink)
                            Icon(name: "chevronDown", size: 20, color: .pink)
                        }
                        .padding(.leading, 16).padding(.trailing, 10).frame(height: 40)
                        .background(Color.surfaceHi, in: Capsule())
                    }.buttonStyle(.plain)
                    Spacer(minLength: 0)
                    if lib, !loading, !eps.isEmpty { seasonDownload }
                }
                .padding(.top, 26).padding(.horizontal, 28).padding(.bottom, 12)
                if loading {
                    VStack(spacing: 12) { ForEach(0..<3, id: \.self) { _ in Skeleton(height: 84) } }.padding(.horizontal, 28)
                } else if let e = err {
                    Note(e, error: true).padding(.horizontal, 12)
                } else if eps.isEmpty {
                    Note("No episodes listed.").padding(.horizontal, 12)
                } else {
                    VStack(spacing: 0) {
                        ForEach(eps) { ep in EpisodeRow(ep: ep, download: lib) { if let id = ep.jf { nav.play = PlayRequest(itemId: id) } } }
                    }
                    .padding(.horizontal, 20)
                }
            } else if !loading {
                if lib { Note("No seasons in the library yet.").padding(.horizontal, 12) }
            }
        }
        .task { await loadSeasons() }
        .task(id: cur + (seasons.count << 8)) { await loadEpisodes(cur) }
        .sheet(isPresented: $open) {
            ScrollView {
                VStack(spacing: 0) {
                    ForEach(Array(seasons.enumerated()), id: \.offset) { i, s in
                        Button { picked = i; open = false } label: {
                            Text(s.name).font(.q(16)).foregroundStyle(i == cur ? Color.pink : Color.pink.opacity(0.9))
                                .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 14).padding(.horizontal, 24)
                                .background(i == cur ? Color.white.opacity(0.1) : .clear)
                        }.buttonStyle(.plain)
                    }
                }
            }
            .presentationDetents([.medium]).presentationBackground(Color(hex: 0x121214))
        }
    }

    /// Downloads every episode of the season shown (or removes them all once they are on the phone).
    private var seasonDownload: some View {
        let ids = eps.compactMap(\.jf)
        let store = VideoDownloads.shared
        let have = ids.filter { store.entry($0) != nil }
        let done = ids.filter { store.entry($0)?.done == true }
        let all = !ids.isEmpty && have.count == ids.count
        return Button {
            if all && done.count == ids.count { removeSeasonAsk = true } else { store.start(ids) }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: all ? (done.count == ids.count ? "checkmark" : "arrow.down") : "arrow.down").font(.system(size: 13, weight: .semibold))
                Text(all ? (done.count == ids.count ? "Downloaded" : "\(done.count) of \(ids.count)") : "Download season").font(.q(14))
            }
            .foregroundStyle(all ? Color.pink : Color(hex: 0xd4d4d4))
            .padding(.horizontal, 14).frame(height: 40).background(Color.surfaceHi, in: Capsule())
        }
        .buttonStyle(PressStyle())
        .confirmationDialog("Remove this season's downloads?", isPresented: $removeSeasonAsk, titleVisibility: .visible) {
            Button("Remove \(ids.count) episodes", role: .destructive) { ids.forEach(store.remove) }
        }
    }

    private func loadSeasons() async {
        if lib, let jf = m.jf {
            let s = (try? await Api.seasons(jf)) ?? []
            seasons = s.map { ($0.id, $0.title, $0.indexNumber) }
            // start at the season of the episode that is up next
            let nu: ItemsResult? = try? await Api.get("/Shows/NextUp", ["userId": Api.uid, "seriesId": jf, "limit": 1])
            if let sid = nu?.items.first?.seasonId, let i = s.firstIndex(where: { $0.id == sid }) { startIdx = i }
        } else {
            seasons = (m.seasons ?? []).map { (String($0.n), $0.name ?? "Season \($0.n)", $0.n) }
        }
        if seasons.isEmpty { loading = false }
    }

    private func loadEpisodes(_ cur: Int) async {
        guard seasons.indices.contains(cur) else { return }
        let s = seasons[cur]
        loading = true; err = nil
        // a cancelled load (the season changed) must not clear the state the new load is setting
        defer { if !Task.isCancelled { loading = false } }
        if lib, let jf = m.jf {
            do {
                let r = try await Api.episodes(jf, season: s.id)
                if Task.isCancelled { return }
                eps = r.map { ep in
                let pos = ep.userData?.playbackPositionTicks ?? 0
                let total = ep.runTimeTicks ?? 0
                let pct = ep.userData?.played == true ? 100 : (total > 0 && pos > 0 ? Double(pos) / Double(total) * 100 : 0)
                return Ep(id: ep.id, jf: ep.id, n: ep.indexNumber, name: ep.title, overview: ep.overview, min: total > 0 ? Int((Double(total) / 600_000_000).rounded()) : nil, pct: pct, img: Pic.episodeThumb(ep))
                }
            } catch {
                if Task.isCancelled { return }
                err = error.localizedDescription
            }
        } else if let t = m.tmdb, let n = s.n {
            let r = await Plugin.season(t, n)
            eps = r.map { e in
                let num = (e["n"] as? Int) ?? 0
                return Ep(id: String(num), jf: nil, n: num, name: e["name"] as? String ?? "", overview: e["overview"] as? String, min: e["runtime"] as? Int, pct: 0, img: Pic.tmdb(e["still"] as? String, "w300"))
            }
        }
    }
}

struct EpisodeRow: View {
    let ep: Ep
    var download = false
    var onTap: () -> Void
    var body: some View {
        HStack(spacing: 4) {
            row
            if download, let id = ep.jf { DownloadButton(id: id, size: 34).padding(.trailing, 4) }
        }
    }
    private var row: some View {
        Button(action: onTap) {
            HStack(spacing: 12) {
                ZStack {
                    Color(hex: 0x18181c)
                    // not on the server: the still in grey, with a "can't play" mark where the play button would be
                    if let u = ep.img { Pic_(u, radius: 0).grayscale(ep.jf == nil ? 1 : 0).opacity(ep.jf == nil ? 0.45 : 1) }
                    if ep.jf != nil {
                        Icon(name: "play", size: 22, color: .white).frame(width: 34, height: 34).background(Color.black.opacity(0.55), in: Circle())
                    } else {
                        Image(systemName: "nosign").font(.system(size: 17, weight: .semibold)).foregroundStyle(Color(hex: 0xb0b0b6))
                            .frame(width: 34, height: 34).background(Color.black.opacity(0.55), in: Circle())
                    }
                }
                .frame(width: 112, height: 63).clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                VStack(alignment: .leading, spacing: 0) {
                    Text("\(ep.n.map { "\($0). " } ?? "")\(ep.name)").font(.q(15)).foregroundStyle(ep.jf == nil ? Color(hex: 0x7a7a80) : Color(hex: 0xe6e6e6)).lineLimit(1)
                    Text(ep.overview ?? "").font(.q(12)).foregroundStyle(Color.dimText).lineLimit(2).padding(.top, 4)
                    if download, let id = ep.jf { DownloadStatus(id: id).padding(.top, 3) }
                    if ep.pct > 0 {
                        // the whole length of the episode, with the part already watched filled, so what is left shows
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color.white.opacity(0.22))
                            GeometryReader { g in Capsule().fill(Color.pink).frame(width: g.size.width * min(1, ep.pct / 100)) }
                        }.frame(height: 3).padding(.top, 6)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(8).padding(.bottom, 4)
        }
        .buttonStyle(PressStyle()).disabled(ep.jf == nil)
        .accessibilityHint(ep.jf == nil ? "Not on the server" : "")
    }
}

extension Pic {
    static func person(_ p: Person) -> URL? {
        guard let t = p.primaryImageTag else { return nil }
        return Api.url("/Items/\(p.id)/Images/Primary", ["maxHeight": 240, "quality": 85, "tag": t])
    }
    static func episodeThumb(_ it: Item, h: Int = 240) -> URL? {
        guard let t = it.imageTag("Primary") else { return nil }
        return Api.url("/Items/\(it.id)/Images/Primary", ["maxHeight": h, "quality": 85, "tag": t])
    }
}


/// on a title opened from a pending request: who asked for it, which seasons, when
private struct RequestInfo: View {
    let r: PendingRequest
    var body: some View {
        let seasons = r.seasons ?? []
        VStack(alignment: .leading, spacing: 6) {
            Text("Pending request").font(.q(13)).foregroundStyle(Color.pink)
            row("person", "Requested by", r.requestedBy ?? "Someone")
            if r.type == "tv" {
                row("square.stack", seasons.count == 1 ? "Season" : "Seasons", seasons.isEmpty ? "All" : seasons.map(String.init).joined(separator: ", "))
            }
            if r.is4k == true { row("4k.tv", "Quality", "4K") }
            if let d = when { row("clock", "Asked", d) }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private var when: String? {
        guard let c = r.created else { return nil }
        let f = ISO8601DateFormatter(); f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        guard let d = f.date(from: c) ?? ISO8601DateFormatter().date(from: c) else { return nil }
        return RelativeDateTimeFormatter().localizedString(for: d, relativeTo: .now)
    }

    private func row(_ icon: String, _ k: String, _ v: String) -> some View {
        HStack(spacing: 8) {
            Image(systemName: icon).font(.system(size: 13)).foregroundStyle(Color.dimText).frame(width: 18)
            Text(k).font(.q(14)).foregroundStyle(Color.dimText)
            Spacer(minLength: 8)
            Text(v).font(.q(14)).foregroundStyle(Color(hex: 0xd4d4d4)).multilineTextAlignment(.trailing)
        }
    }
}


// MARK: - The top of a title's page

private struct DetailHero: View {
    let poster: URL?
    let title: String
    let preview: (id: String, start: Double)?
    let trailer: String?
    let onTap: () -> Void

    private var ytId: String? { Self.ytId(trailer) }

    /// the YouTube id of a trailer link (the header can only play YouTube trailers)
    static func ytId(_ trailer: String?) -> String? {
        guard let t = trailer, let r = t.range(of: "(?:v=|youtu\\.be/|embed/)([A-Za-z0-9_-]{11})", options: .regularExpression) else { return nil }
        return String(t[r].suffix(11))
    }

    var body: some View {
        ZStack {
            // the poster's colours, blurred, while the video loads (and behind a trailer's letterbox)
            if let p = poster { Pic_(p, radius: 0).blur(radius: 30).overlay(Color.black.opacity(0.35)) } else { Color(hex: 0x181818) }
            if let p = preview { ItemPreview(id: p.id, start: p.start).id(p.id) }
            else if let y = ytId { TrailerPreview(id: y).allowsHitTesting(false) }
            else if let p = poster { Pic_(p, radius: 6, fit: .fit).padding(.vertical, 14) }
            else { Text(String(title.prefix(1))).font(.q(44)).foregroundStyle(Color(hex: 0x6a6a70)) }
        }
        // the play mark sits in the bottom left corner, out of the picture's way
        .overlay(alignment: .bottomLeading) {
            Image(systemName: "play.fill").font(.system(size: 15)).foregroundStyle(.white)
                .frame(width: 38, height: 38).background(.black.opacity(0.5), in: Circle())
                .padding(12)
        }
        .frame(maxWidth: .infinity).aspectRatio(16 / 9, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .onTapGesture(perform: onTap)
        .accessibilityAddTraits(.isButton)
        .accessibilityLabel("Play \(title)")
    }
}

/// A library episode or film, muted and looping, from where it was left (a low bitrate: it is only a preview)
private struct ItemPreview: View {
    let id: String
    let start: Double
    @State private var player = AVPlayer()
    @State private var shown = false

    var body: some View {
        PreviewSurface(player: player)
            .opacity(shown ? 1 : 0)
            .animation(.easeIn(duration: 0.4), value: shown)
            .task {
                player.isMuted = true
                player.preventsDisplaySleepDuringVideoPlayback = false
                player.allowsExternalPlayback = false
                let vm = VideoModel(PlayRequest(itemId: id))
                defer { vm.dispose() }
                guard (try? await vm.open(id, at: start, bitrate: 3_000_000)) != nil, let u = vm.source?.url, !Task.isCancelled else { return }
                player.replaceCurrentItem(with: AVPlayerItem(url: u))
                if start > 1 { await player.seek(to: CMTime(seconds: start, preferredTimescale: 600)) }
                guard !Task.isCancelled else { return }
                player.play()
                shown = true
            }
            .onDisappear { player.pause(); player.replaceCurrentItem(with: nil) }
    }
}

private struct PreviewSurface: UIViewRepresentable {
    let player: AVPlayer
    func makeUIView(context: Context) -> PlayerLayerView {
        let v = PlayerLayerView()
        v.playerLayer.player = player
        v.playerLayer.videoGravity = .resizeAspectFill
        v.backgroundColor = .clear
        return v
    }
    func updateUIView(_ v: PlayerLayerView, context: Context) {}
}

/// The trailer from YouTube, muted and looping (the web's hover preview). YouTube draws its own buttons, title and
/// captions over the picture whenever it is not plainly playing, so the picture is only shown once it has played a few
/// seconds (those have faded by then), and is hidden again while it pauses, buffers or loops back to the start.
private struct TrailerPreview: View {
    let id: String
    @State private var clean = false
    var body: some View {
        TrailerWeb(id: id) { playing in
            withAnimation(.easeInOut(duration: playing ? 0.6 : 0.2)) { clean = playing }
        }
        .opacity(clean ? 1 : 0)
    }
}

private struct TrailerWeb: UIViewRepresentable {
    let id: String
    var onClean: (Bool) -> Void

    final class Coord: NSObject, WKScriptMessageHandler {
        var onClean: (Bool) -> Void = { _ in }
        func userContentController(_ c: WKUserContentController, didReceive m: WKScriptMessage) {
            if let b = m.body as? Bool { DispatchQueue.main.async { self.onClean(b) } }
        }
    }
    func makeCoordinator() -> Coord { Coord() }

    func makeUIView(context: Context) -> WKWebView {
        context.coordinator.onClean = onClean
        let c = WKWebViewConfiguration()
        c.allowsInlineMediaPlayback = true
        c.mediaTypesRequiringUserActionForPlayback = []
        c.userContentController.add(context.coordinator, name: "clean")
        let w = WKWebView(frame: .zero, configuration: c)
        w.isOpaque = false
        w.backgroundColor = .clear
        w.scrollView.isScrollEnabled = false
        w.isUserInteractionEnabled = false
        let html = """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;top:50%;left:50%;width:100%;height:100%;transform:translate(-50%,-50%) scale(1.04);border:0;pointer-events:none}</style></head>
        <body><div id="p"></div><script>
        var t = null, P = null;
        function say(b) { try { webkit.messageHandlers.clean.postMessage(b) } catch (e) {} }
        function onYouTubeIframeAPIReady() {
          P = new YT.Player('p', { host: 'https://www.youtube-nocookie.com', videoId: '\(id)',
            playerVars: { autoplay: 1, mute: 1, controls: 0, playsinline: 1, rel: 0, modestbranding: 1, iv_load_policy: 3,
                          cc_load_policy: 0, disablekb: 1, fs: 0, showinfo: 0, origin: location.origin },
            events: {
              onReady: function (e) { e.target.mute(); try { e.target.unloadModule('captions'); e.target.unloadModule('cc') } catch (x) {} e.target.playVideo() },
              onStateChange: function (e) {
                clearTimeout(t)
                if (e.data === 1) { try { P.unloadModule('captions'); P.unloadModule('cc') } catch (x) {} t = setTimeout(function () { say(true) }, 3200) }
                else { say(false) }
                // the end: hidden, back to the start and on again (YouTube's own loop shows its end screen)
                if (e.data === 0) { P.seekTo(0, true); P.playVideo() }
              }
            } })
        }
        </script><script src="https://www.youtube.com/iframe_api"></script></body></html>
        """
        // a real https origin: YouTube refuses an embed with no referrer
        w.loadHTMLString(html, baseURL: URL(string: "https://jellyui.app/"))
        return w
    }
    func updateUIView(_ w: WKWebView, context: Context) { context.coordinator.onClean = onClean }
    static func dismantleUIView(_ w: WKWebView, coordinator: Coord) {
        w.configuration.userContentController.removeScriptMessageHandler(forName: "clean")
        w.loadHTMLString("", baseURL: nil)
    }
}
