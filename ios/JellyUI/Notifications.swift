import SwiftUI

// MARK: - Notifications (the bell in the top bar)

/// One line in the notifications panel.
struct BellItem: Identifiable {
    enum Kind { case added, jobDone, jobFailed, running, approved, declined, available, info }
    var id: String
    var kind: Kind
    var title: String
    var sub: String
    var date: Date
    var img: URL?
    var route: Route?
}

/// What the bell shows. Admins: requests waiting for approval, titles newly added to the library, and the server's jobs.
/// Everyone: what the plugin's /JellyUI/Notifications says (their requests approved, declined or ready), once it has it.
@MainActor @Observable final class Notes {
    static let shared = Notes()
    var items: [BellItem] = []
    var pending: [PendingRequest] = []
    var loaded = false
    /// the panel is showing (drawn by the app over every tab, so it can be closed mid-slide, which a system sheet refuses)
    var open = false

    func show() { withAnimation(.spring(response: 0.38, dampingFraction: 0.9)) { open = true } }
    /// asks the panel to slide away from wherever it is (the layer animates it, then takes it off)
    func hide() { closing += 1 }
    var closing = 0
    private(set) var lastSeen = Date(timeIntervalSince1970: UserDefaults.standard.double(forKey: "notesSeen"))
    /// requests waiting for approval that were already on screen when the panel was last open
    private(set) var seenRequests = Set(UserDefaults.standard.array(forKey: "notesSeenReqs") as? [Int] ?? [])

    /// the red count on the bell: only what is new since the panel was last opened (requests not seen yet, and new lines;
    /// a job that simply finished is listed but not counted: some run every day)
    var unread: Int { pending.filter { !seenRequests.contains($0.id) }.count + items.filter(isNew).count }
    func isNew(_ n: BellItem) -> Bool { n.date > lastSeen && n.kind != .jobDone && n.kind != .running }
    func isNew(_ r: PendingRequest) -> Bool { !seenRequests.contains(r.id) }

    func markSeen() {
        lastSeen = Date()
        UserDefaults.standard.set(lastSeen.timeIntervalSince1970, forKey: "notesSeen")
        seenRequests = Set(pending.map(\.id))
        UserDefaults.standard.set(Array(seenRequests), forKey: "notesSeenReqs")
    }

    func drop(_ id: Int) { pending.removeAll { $0.id == id } }

    private struct Feed: Decodable {
        struct N: Decodable {
            var id: String?; var kind: String?; var title: String?; var body: String?; var date: String?
            var poster: String?; var itemId: String?; var mediaType: String?
        }
        var items: [N]?
    }
    private struct STask: Decodable {
        struct R: Decodable { var status: String?; var endTimeUtc: String?; var errorMessage: String? }
        var id: String?; var name: String?; var state: String?; var currentProgressPercentage: Double?
        var lastExecutionResult: R?
    }

    func load() async {
        // asked of the server each time, not only remembered from sign-in (a session from before that check never knew)
        if let d = try? await Api.request("/Users/Me", quiet: true),
           let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any],
           let pol = o["Policy"] as? [String: Any], let a = pol["IsAdministrator"] as? Bool {
            UserDefaults.standard.set(a, forKey: "admin")
        }
        let admin = UserDefaults.standard.bool(forKey: "admin")
        async let feed: Feed? = try? Api.get("/JellyUI/Notifications", quiet: true)
        async let reqs: RequestsData? = admin ? Plugin.requests() : nil
        async let added: [Item]? = admin ? (try? Api.items(["IncludeItemTypes": "Movie,Episode", "Recursive": true, "SortBy": "DateCreated",
                                                            "SortOrder": "Descending", "Limit": 40, "Fields": "DateCreated"])) : nil
        async let tasks: [STask]? = admin ? (try? Api.get("/ScheduledTasks", ["isHidden": false], quiet: true)) : nil
        var out: [BellItem] = []
        let week = Date().addingTimeInterval(-7 * 86400)

        // the plugin's own feed (each user's requests: approved, declined, now available)
        for n in await feed?.items ?? [] {
            let kind: BellItem.Kind = switch n.kind ?? "" {
            case "approved": .approved
            case "declined": .declined
            case "available": .available
            case "added": .added
            default: .info // "failed" (couldn't be sent for download) and anything newer: a plain notification
            }
            let route: Route? = n.itemId.map { n.mediaType == "tv" ? .show($0) : .movie($0) }
            out.append(BellItem(id: "f" + (n.id ?? UUID().uuidString), kind: kind, title: n.title ?? "", sub: n.body ?? "",
                            date: Self.date(n.date) ?? Date(), img: n.poster.flatMap { Pic.tmdb($0, "w185") }, route: route))
        }

        // a film the feed already says is ready to watch is not listed again as newly added
        func plain(_ id: String) -> String { id.replacingOccurrences(of: "-", with: "").lowercased() }
        let ready = Set((await feed?.items ?? []).filter { $0.kind == "available" }.compactMap { $0.itemId.map(plain) })

        // requests waiting for an admin's answer
        let r = await reqs
        pending = (r?.can ?? false) ? (r?.items ?? []) : []
        for p in pending { if let t = p.tmdbId { PendingRequest.byTmdb[t] = p } }

        // newly in the library: films one by one, episodes gathered per show and day
        var byShow: [String: [Item]] = [:]
        for it in await added ?? [] {
            guard let d = Self.date(it.dateCreated), d > week else { continue }
            if it.type == "Episode", let s = it.seriesId {
                byShow[s + Self.day(d), default: []].append(it)
            } else if !ready.contains(plain(it.id)) {
                out.append(BellItem(id: "a" + it.id, kind: .added, title: it.title, sub: "Added to Movies", date: d,
                                img: Pic.poster(it, h: 180), route: .movie(it.id)))
            }
        }
        for (key, eps) in byShow {
            guard let first = eps.first, let s = first.seriesId, let d = Self.date(first.dateCreated) else { continue }
            let codes = eps.reversed().compactMap { e in e.indexNumber.map { "S\(e.parentIndexNumber ?? 1)E\($0)" } }.joined(separator: ", ")
            out.append(BellItem(id: "e" + key, kind: .added, title: first.seriesName ?? "New episodes",
                            sub: (eps.count == 1 ? "New episode" : "\(eps.count) new episodes") + (codes.isEmpty ? "" : " · " + codes),
                            date: d, img: Api.keyed("/Items/\(s)/Images/Primary", ["fillHeight": 180]), route: .show(s)))
        }

        // the server's jobs: running now, or finished in the last two days
        let twoDays = Date().addingTimeInterval(-2 * 86400)
        for t in await tasks ?? [] {
            let name = t.name ?? "Task"
            if t.state == "Running" {
                out.append(BellItem(id: "r" + (t.id ?? name), kind: .running, title: name,
                                sub: "Running" + (t.currentProgressPercentage.map { " · \(Int($0))%" } ?? ""), date: Date(), img: nil, route: nil))
            } else if let res = t.lastExecutionResult, let d = Self.date(res.endTimeUtc), d > twoDays {
                let ok = res.status == "Completed"
                out.append(BellItem(id: "j" + (t.id ?? name) + Self.day(d), kind: ok ? .jobDone : .jobFailed, title: name,
                                sub: ok ? "Finished" : "\(res.status ?? "Failed")" + (res.errorMessage.map { " · \($0)" } ?? ""),
                                date: d, img: nil, route: nil))
            }
        }

        items = out.sorted { $0.date > $1.date }
        loaded = true
    }

    /// Jellyfin's dates carry up to 7 digits after the second, more than the system's reader takes
    static func date(_ s: String?) -> Date? {
        guard var s, !s.isEmpty else { return nil }
        if let dot = s.firstIndex(of: "."), let end = s[dot...].firstIndex(where: { !$0.isNumber && $0 != "." }) {
            let frac = s[s.index(after: dot)..<end].prefix(3)
            s = String(s[..<dot]) + "." + frac + String(s[end...])
        } else if let dot = s.firstIndex(of: ".") {
            s = String(s[..<dot]) + "." + s[s.index(after: dot)...].prefix(3) + "Z"
        }
        if !s.hasSuffix("Z") && !s.contains("+") { s += "Z" }
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f.date(from: s) { return d }
        f.formatOptions = [.withInternetDateTime]
        return f.date(from: s)
    }
    private static func day(_ d: Date) -> String { String(Int(d.timeIntervalSince1970 / 86400)) }
}

/// The bell: a red count when there is something new.
struct BellButton: View {
    let notes = Notes.shared
    var body: some View {
        Button { notes.show() } label: {
            // something new: the bell fills and gives a short shake each time the count goes up
            Image(systemName: notes.unread > 0 ? "bell.fill" : "bell").font(.system(size: 19, weight: .semibold)).foregroundStyle(Color.pink)
                .symbolEffect(.wiggle, value: notes.unread)
                .contentTransition(.symbolEffect(.replace))
                .frame(width: 40, height: 40)
                .overlay(alignment: .topTrailing) {
                    if notes.unread > 0 {
                        Text(notes.unread > 9 ? "9+" : "\(notes.unread)").font(.system(size: 10, weight: .bold)).foregroundStyle(.white)
                            .padding(.horizontal, 4).frame(minWidth: 16, minHeight: 16)
                            .background(Color(hex: 0xe0404a), in: Capsule())
                            .offset(x: -2, y: 4)
                    }
                }
        }
        .buttonStyle(PressStyle())
        .accessibilityLabel(notes.unread > 0 ? "Notifications, \(notes.unread) new" : "Notifications")
        // asked when the app opens, then every minute while it is in front
        .task {
            while !Task.isCancelled {
                await notes.load()
                try? await Task.sleep(for: .seconds(60))
                await Front.wait() // music keeps the app running in the background: nothing is asked there
            }
        }
    }
}

/// The list the bell opens.
struct NotificationsPanel: View {
    @Environment(Nav.self) private var nav
    private func dismiss() { notes.hide() }
    let notes = Notes.shared
    @State private var busy: Int?
    @State private var error = ""
    @State private var pull: CGFloat = 0 // how far the list is pulled down past its top

    var body: some View {
        // the title and close button stay put on their own background; only the list under them scrolls
        VStack(spacing: 0) {
            HStack {
                Text("Notifications").font(.qb(26)).foregroundStyle(Color.pink).heavy(0.8)
                Spacer()
                Button { dismiss() } label: {
                    Image(systemName: "xmark").font(.system(size: 15, weight: .bold)).foregroundStyle(Color.midText)
                        .frame(width: 34, height: 34).background(Color.surfaceHi, in: Circle())
                }.buttonStyle(PressStyle()).accessibilityLabel("Close")
            }
            .padding(.horizontal, 20).padding(.top, 22).padding(.bottom, 10)
            .background(Color.bg)
            .overlay(alignment: .bottom) { Rectangle().fill(Color.white.opacity(pull < -2 ? 0.07 : 0)).frame(height: 1) } // a hairline once the list is under it
            .zIndex(1)
            list
        }
        .background(Color.bg)
        .task { await notes.load() }
    }

    private var list: some View {
        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: 0) {
                if !Net.shared.online {
                    // nothing can be fetched without a connection
                    VStack(spacing: 12) {
                        Image(systemName: "wifi.slash").font(.system(size: 30, weight: .medium)).foregroundStyle(Color.dimText)
                        Text("Come back online to view notifications").font(.q(16)).foregroundStyle(Color.dimText).multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity).padding(.top, 80)
                } else {
                if !notes.pending.isEmpty {
                    ForEach(notes.pending) { r in requestRow(r) }
                }
                if !error.isEmpty { Text(error).font(.q(13)).foregroundStyle(Color.danger).padding(.vertical, 6) }

                if !notes.items.isEmpty {
                    Color.clear.frame(height: notes.pending.isEmpty ? 6 : 16) // no heading over the rest
                    ForEach(notes.items) { n in noteRow(n) }
                } else if notes.pending.isEmpty {
                    VStack(spacing: 10) {
                        if notes.loaded {
                            Image(systemName: "bell.slash").font(.system(size: 30)).foregroundStyle(Color.dimText)
                            Text("You're all caught up").font(.q(16)).foregroundStyle(Color.dimText)
                        } else { ProgressView().tint(Color.dimText) }
                    }
                    .frame(maxWidth: .infinity).padding(.top, 80)
                }
                }
            }
            .padding(.horizontal, 20).padding(.bottom, 40)
        }
        // the list takes the finger, so the panel's own drag never sees a swipe down: pulling the list down from its top
        // and letting go closes the panel instead
        .onScrollGeometryChange(for: CGFloat.self) { -($0.contentOffset.y + $0.contentInsets.top) } action: { _, v in pull = v }
        .onScrollPhaseChange { old, new in
            if old == .interacting && new != .interacting && pull > 60 { dismiss() }
        }
    }

    private func head(_ t: String) -> some View {
        Text(t).font(.qb(17)).foregroundStyle(Color.pink).heavy(0.5).padding(.top, 18).padding(.bottom, 8)
    }

    private func requestRow(_ r: PendingRequest) -> some View {
        let tv = r.type == "tv"
        let seasons = tv ? (r.seasons ?? []) : []
        let meta = (tv ? "Series" : "Movie") + ((r.year ?? "").isEmpty ? "" : " · " + (r.year ?? ""))
            + (seasons.isEmpty ? "" : " · Season" + (seasons.count > 1 ? "s " : " ") + seasons.map(String.init).joined(separator: ", "))
            + (r.is4k == true ? " · 4K" : "")
        return HStack(alignment: .top, spacing: 12) {
            Pic_(Pic.tmdb(r.poster, "w185"), radius: 8).frame(width: 54, height: 81)
            VStack(alignment: .leading, spacing: 3) {
                Text(r.title).font(.q(16)).foregroundStyle(Color.pink).lineLimit(1)
                Text(meta).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1)
                Text("Requested by \(r.requestedBy ?? "someone")").font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1)
                HStack(spacing: 8) {
                    pill("checkmark", "Approve", Color(red: 70 / 255, green: 180 / 255, blue: 110 / 255).opacity(0.25), Color(hex: 0x8fe0ae)) { await decide(r, "approve") }
                    pill("xmark", "Deny", Color(red: 224 / 255, green: 64 / 255, blue: 64 / 255).opacity(0.2), Color(hex: 0xff9a9a)) { await decide(r, "decline") }
                }
                .padding(.top, 5)
                .disabled(busy == r.id).opacity(busy == r.id ? 0.5 : 1)
            }
            Spacer(minLength: 0)
        }
        .padding(12)
        .background(Color(hex: 0x151517), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        // not seen before: a red dot and a thin edge
        .overlay(alignment: .topTrailing) { if notes.isNew(r) { Circle().fill(Color(hex: 0xe0404a)).frame(width: 8, height: 8).padding(10).accessibilityLabel("New") } }
        .overlay { if notes.isNew(r) { RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Color.pink.opacity(0.35), lineWidth: 1) } }
        .padding(.bottom, 8)
    }

    private func pill(_ icon: String, _ label: String, _ bg: Color, _ fg: Color, _ act: @escaping () async -> Void) -> some View {
        Button { Task { await act() } } label: {
            HStack(spacing: 5) { Image(systemName: icon).font(.system(size: 12, weight: .bold)); Text(label).font(.q(13)) }
                .foregroundStyle(fg).padding(.horizontal, 12).frame(height: 30).background(bg, in: Capsule())
        }
        .buttonStyle(PressStyle())
    }

    private func decide(_ r: PendingRequest, _ verb: String) async {
        busy = r.id; error = ""
        defer { busy = nil }
        do { try await Plugin.decide(r.id, verb); withAnimation { notes.drop(r.id) } }
        catch { self.error = "Could not \(verb == "approve" ? "approve" : "deny") \(r.title): \(error.localizedDescription)" }
    }

    private func noteRow(_ n: BellItem) -> some View {
        let (icon, tint): (String, UInt32) = switch n.kind {
        case .added, .available: ("sparkles", 0x8fe0ae)
        case .approved: ("checkmark.circle", 0x8fe0ae)
        case .declined: ("xmark.circle", 0xff9a9a)
        // the server's jobs: a server, grey when done, amber while running, red when it failed
        case .jobDone: ("server.rack", 0x9a9aa0)
        case .jobFailed: ("server.rack", 0xff9a9a)
        case .running: ("server.rack", 0xf2c46d)
        case .info: ("bell", 0xf8cccc)
        }
        return Button {
            if let r = n.route { dismiss(); nav.go(r) }
        } label: {
            HStack(spacing: 12) {
                ZStack {
                    Color(hex: 0x18181c)
                    if let u = n.img { Pic_(u, radius: 0) } else { Image(systemName: icon).font(.system(size: 16, weight: .semibold)).foregroundStyle(Color(hex: tint)) }
                }
                .frame(width: 44, height: n.img == nil ? 44 : 64)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                VStack(alignment: .leading, spacing: 3) {
                    Text(n.title).font(.q(15)).foregroundStyle(notes.isNew(n) ? Color.pink : Color.midText).lineLimit(1)
                    Text(n.sub).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(2)
                }
                Spacer(minLength: 8)
                VStack(alignment: .trailing, spacing: 6) {
                    Text(Self.ago(n.date)).font(.q(11)).foregroundStyle(Color.dimText)
                    if notes.isNew(n) { Circle().fill(Color(hex: 0xe0404a)).frame(width: 8, height: 8).accessibilityLabel("New") }
                }
            }
            .padding(.vertical, 7)
            // a new line stands out from the ones seen before
            .padding(.horizontal, notes.isNew(n) ? 10 : 0)
            .background(notes.isNew(n) ? Color.pink.opacity(0.07) : .clear, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .padding(.horizontal, notes.isNew(n) ? -10 : 0)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
        .disabled(n.route == nil)
    }

    private static func ago(_ d: Date) -> String {
        let s = max(0, Date().timeIntervalSince(d))
        if s < 60 { return "now" }
        if s < 3600 { return "\(Int(s / 60))m" }
        if s < 86400 { return "\(Int(s / 3600))h" }
        return "\(Int(s / 86400))d"
    }
}

/// The panel over the whole app: a dimmed page behind, the list sliding up from the bottom. Any tap on the dim, the close
/// button or a pull down closes it at once, even while it is still sliding in (the slide simply turns round).
struct NotificationsLayer: View {
    let notes = Notes.shared
    @State private var drag: CGFloat = 0
    private let H = UIScreen.main.bounds.height
    var body: some View {
        ZStack(alignment: .bottom) {
            if notes.open {
                // the dim lightens as the panel is pulled down
                Color.black.opacity(0.5 * Double(max(0, 1 - drag / H))).ignoresSafeArea()
                    .onTapGesture { notes.hide() }
                    .transition(.opacity)
                NotificationsPanel()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Color.bg)
                    .clipShape(UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28, style: .continuous))
                    .padding(.top, Insets.top + 8)
                    .offset(y: drag)
                    .gesture(DragGesture(minimumDistance: 12).onChanged { v in drag = max(0, v.translation.height) }
                        .onEnded { v in
                            if v.translation.height > 120 || v.predictedEndTranslation.height > 260 { close(from: v.velocity.height) }
                            else { withAnimation(.spring(response: 0.3, dampingFraction: 1)) { drag = 0 } }
                        })
                    .ignoresSafeArea(edges: .bottom)
                    .transition(.move(edge: .bottom))
                    .onDisappear { notes.markSeen() }
            }
        }
        .onChange(of: notes.closing) { _, _ in close(from: 0) }
    }

    /// Slides the panel the rest of the way down from where it is (carrying the finger's speed), then takes it off:
    /// no jump back to the top before it leaves.
    private func close(from velocity: CGFloat) {
        guard notes.open else { return }
        let left = max(1, H - drag)
        let v = max(0, velocity) / left // spring speed is in units of the distance left
        withAnimation(.interpolatingSpring(mass: 1, stiffness: 260, damping: 32, initialVelocity: v)) { drag = H } completion: {
            var t = Transaction(); t.disablesAnimations = true
            withTransaction(t) { notes.open = false; drag = 0 }
        }
    }
}
