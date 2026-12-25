import SwiftUI

// MARK: - The server's dashboard (administrators only)

/// The pages under Settings › Server.
enum ServerPage: Hashable {
    case home, users, user(String), libraries, tasks, activity, logs, log(String), monarth

    var title: String {
        switch self {
        case .home: "Server"; case .users: "Users"; case .user: "User"; case .libraries: "Libraries"; case .tasks: "Tasks"
        case .activity: "Activity"; case .logs: "Logs"; case .log: "Log"; case .monarth: "Monarth features"
        }
    }
}

/// The server's admin calls. Nothing they answer is kept on the phone (logs and activity name people and addresses), and a
/// refusal never signs this account out.
enum Admin {
    static func raw(_ path: String, _ q: [String: Any?] = [:], _ method: String = "GET", body: Any? = nil) async throws -> Data {
        do { return try await Api.request(path, query: q, method: method, body: body, quiet: true, live: true, keep: false) }
        catch let e as ApiError where e.status == 401 || e.status == 403 { throw ApiError(status: e.status, message: "The server says this account may not do that.") }
    }
    static func get<T: Decodable>(_ path: String, _ q: [String: Any?] = [:]) async throws -> T { try jellyDecoder.decode(T.self, from: try await raw(path, q)) }
    static func dict(_ path: String) async throws -> [String: Any] { ((try? JSONSerialization.jsonObject(with: try await raw(path))) as? [String: Any]) ?? [:] }
    static func post(_ path: String, _ q: [String: Any?] = [:], body: Any? = nil) async throws { _ = try await raw(path, q, "POST", body: body) }
    static func delete(_ path: String, _ q: [String: Any?] = [:]) async throws { _ = try await raw(path, q, "DELETE") }

    struct Info: Decodable { var serverName: String?; var version: String?; var operatingSystemDisplayName: String?; var hasPendingRestart: Bool? }
    struct Counts: Decodable { var movieCount: Int?; var seriesCount: Int?; var episodeCount: Int?; var songCount: Int?; var bookCount: Int? }
    struct Watching: Decodable, Identifiable {
        struct Play: Decodable { var positionTicks: Int64?; var isPaused: Bool?; var playMethod: String? }
        struct Trans: Decodable { var videoCodec: String?; var bitrate: Int?; var height: Int?; var isVideoDirect: Bool?; var transcodeReasons: [String]? }
        var id: String; var userName: String?; var client: String?; var deviceName: String?; var supportsRemoteControl: Bool?
        var playState: Play?; var nowPlayingItem: Item?; var transcodingInfo: Trans?
    }
    struct User: Decodable, Identifiable {
        struct Policy: Decodable { var isAdministrator: Bool?; var isDisabled: Bool? }
        var id: String; var name: String?; var lastActivityDate: String?; var hasPassword: Bool?; var policy: Policy?
    }
    struct Folder: Decodable, Identifiable {
        var name: String?; var collectionType: String?; var locations: [String]?; var itemId: String?; var refreshProgress: Double?; var refreshStatus: String?
        var id: String { itemId ?? name ?? "" }
        var scanning: Bool { refreshStatus == "Active" }
    }
    struct Job: Decodable, Identifiable {
        struct R: Decodable { var status: String?; var endTimeUtc: String?; var errorMessage: String? }
        var id: String; var name: String?; var state: String?; var currentProgressPercentage: Double?; var category: String?; var description: String?; var lastExecutionResult: R?
    }
    struct Event: Decodable, Identifiable { var id: Int; var name: String?; var shortOverview: String?; var date: String?; var severity: String? }
    struct Events: Decodable { var items: [Event]?; var totalRecordCount: Int? }
    struct LogFile: Decodable, Identifiable { var name: String; var dateModified: String?; var size: Int64?; var id: String { name } }
    /// the Monarth plugin's own answer (missing until the server has it)
    struct Health: Decodable {
        struct Disk: Decodable { var name: String?; var free: Int64?; var total: Int64? }
        var cpu: Double?; var memoryUsed: Int64?; var memoryTotal: Int64?; var uptimeSeconds: Double?; var disks: [Disk]?
    }

    @MainActor static func ago(_ s: String?) -> String {
        guard let d = Notes.date(s) else { return "Never" }
        if abs(d.timeIntervalSinceNow) < 60 { return "Just now" }
        let f = RelativeDateTimeFormatter(); f.unitsStyle = .short
        return f.localizedString(for: d, relativeTo: Date())
    }
    static func bytes(_ b: Int64) -> String { ByteCountFormatter.string(fromByteCount: b, countStyle: .file) }
}

/// Runs one admin action and says so when it fails.
@MainActor private func attempt(_ failed: String, _ work: () async throws -> Void) async -> Bool {
    do { try await work(); return true }
    catch { Confirm.shared.ask(Notice(title: failed, message: error.localizedDescription)); return false }
}

private struct Ask: ConfirmRequest {
    let title: String
    let message: String
    let button: String
    let work: () async -> Void
    func run() async { await work() }
}

struct ServerScreen: View {
    let page: ServerPage
    var body: some View {
        // the account may have lost its rights since the page was opened
        if Session.shared.isAdmin {
            switch page {
            case .home: ServerHome()
            case .users: UsersPage()
            case .user(let id): UserPage(id: id)
            case .libraries: LibrariesPage()
            case .tasks: TasksPage()
            case .activity: ActivityPage()
            case .logs: LogsPage()
            case .log(let n): LogPage(name: n)
            case .monarth: MonarthPage()
            }
        } else { Page { PageTitle(text: page.title, plain: true); Note("Only administrators can open this.") } }
    }
}

/// The frame every Server page shares: its title, its rows, a spinner before the first answer, and the reason when there is none.
private struct ServerFrame<C: View>: View {
    let title: String
    var ready = true
    var error = ""
    let load: () async -> Void
    @ViewBuilder var content: () -> C
    var body: some View {
        Page(refresh: load) {
            PageTitle(text: title, plain: true)
            VStack(alignment: .leading, spacing: 0) {
                if ready { content() }
                else if !error.isEmpty {
                    Text(error).font(.q(16)).foregroundStyle(Color.dimText).frame(maxWidth: .infinity).multilineTextAlignment(.center).padding(.top, 30)
                    Btn(label: "Try again", action: { Task { await load() } }).padding(.top, 18)
                } else { ProgressView().tint(Color.dimText).frame(maxWidth: .infinity).padding(.top, 40) }
            }
            .padding(.horizontal, 20).padding(.top, 18)
        }
        .task { await load() }
    }
}

/// A row that opens another page: words on the left, a smaller line under them, a value and an arrow on the right.
private struct GoRow: View {
    let label: String
    var sub: String?
    var value: String?
    var icon: String?
    var tint = Color(hex: 0x5a5a62)
    var arrow = true
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                if let icon {
                    Image(systemName: icon).font(.system(size: 14, weight: .semibold)).foregroundStyle(.white)
                        .frame(width: 30, height: 30).background(tint.gradient, in: RoundedRectangle(cornerRadius: 8, style: .continuous)).accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).font(.q(16)).foregroundStyle(Color(hex: 0xececec)).lineLimit(1)
                    if let sub { Text(sub).font(.q(13)).foregroundStyle(Color.dimText).lineLimit(2).multilineTextAlignment(.leading) }
                }
                Spacer(minLength: 8)
                if let value { Text(value).font(.q(15)).foregroundStyle(Color.dimText).lineLimit(1) }
                if arrow { Chevron() }
            }
            .padding(.horizontal, 16).padding(.vertical, 9).frame(minHeight: 54)
        }
        .buttonStyle(RowPress())
    }
}

private struct Bar: View {
    let part: Double
    var body: some View {
        GeometryReader { g in
            Capsule().fill(Color.white.opacity(0.12))
            Capsule().fill(Color.pink).frame(width: g.size.width * max(0, min(1, part)))
        }
        .frame(height: 4).accessibilityHidden(true)
    }
}

// MARK: Overview

private struct ServerHome: View {
    @Environment(Nav.self) private var nav
    @State private var info: Admin.Info?
    @State private var counts: Admin.Counts?
    @State private var health: Admin.Health?
    @State private var watching: [Admin.Watching] = []
    @State private var hasMonarth = false
    @State private var error = ""
    @State private var restarting = false
    @State private var note = ""

    var body: some View {
        ServerFrame(title: "Server", ready: info != nil, error: error, load: load) {
            head
            SGroup(title: watching.isEmpty ? "Watching now" : "Watching now · \(watching.count)") {
                if watching.isEmpty { Text("Nobody is watching or listening.").font(.q(15)).foregroundStyle(Color.dimText).frame(maxWidth: .infinity, minHeight: 54, alignment: .leading).padding(.horizontal, 16) }
                ForEach(watching) { w in WatchRow(w: w, changed: { await look() }) }
            }
            if let h = health { machine(h) }
            SGroup(inset: 60) {
                GoRow(label: "Users", icon: "person.2.fill", tint: Color(hex: 0xb8606c)) { nav.go(.server(.users)) }
                GoRow(label: "Libraries", icon: "books.vertical.fill", tint: Color(hex: 0x4f6fc4)) { nav.go(.server(.libraries)) }
                GoRow(label: "Tasks", icon: "clock.fill", tint: Color(hex: 0x3f8f6b)) { nav.go(.server(.tasks)) }
                GoRow(label: "Activity", icon: "list.bullet", tint: Color(hex: 0xc47a45)) { nav.go(.server(.activity)) }
                GoRow(label: "Logs", icon: "doc.text.fill", tint: Color(hex: 0x77777f)) { nav.go(.server(.logs)) }
                if hasMonarth { GoRow(label: "Monarth features", icon: "slider.horizontal.3", tint: Color(hex: 0xc4475f)) { nav.go(.server(.monarth)) } }
            }
            SGroup(note: note.isEmpty ? "A restart stops everyone's film or song for a minute or two." : note) {
                ActRow(label: restarting ? "Restarting…" : "Restart server", danger: true, disabled: restarting) {
                    let n = Set(watching.map { $0.userName ?? $0.id }).count // one person on two devices is one person
                    Confirm.shared.ask(Ask(title: "Restart the server?", message: n == 0 ? "Monarth won't work for anyone until it is back, usually in a minute or two."
                                           : "\(n == 1 ? "1 person is" : "\(n) people are") watching or listening now and will be cut off.", button: "Restart") { await restart() })
                }
            }
        }
        // who is watching, asked again every five seconds while this page is the one on screen
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(5))
                await Front.wait()
                if nav.tab == .settings, nav.path.last == .server(.home), !restarting, info != nil { await look() }
            }
        }
    }

    private var head: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 10) {
                Circle().fill(restarting ? Color(hex: 0xe0a04a) : Color(hex: 0x58b987)).frame(width: 10, height: 10).accessibilityHidden(true)
                Text(info?.serverName ?? "Server").font(.qb(20)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.4).lineLimit(1)
                Spacer(minLength: 8)
                Text(info?.version ?? "").font(.q(14)).foregroundStyle(Color.dimText)
            }
            if info?.hasPendingRestart == true && !restarting { Text("Waiting for a restart to finish an update or a change.").font(.q(14)).foregroundStyle(Color(hex: 0xe0a04a)) }
            if let c = counts {
                let all: [(String, Int)] = [("Films", c.movieCount ?? 0), ("Shows", c.seriesCount ?? 0), ("Episodes", c.episodeCount ?? 0), ("Songs", c.songCount ?? 0)]
                HStack(alignment: .top, spacing: 0) {
                    ForEach(all, id: \.0) { n in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(n.1.formatted()).font(.q(20)).foregroundStyle(Color.pink).lineLimit(1).minimumScaleFactor(0.6)
                            Text(n.0).font(.q(13)).foregroundStyle(Color.dimText)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
                    }
                }
            }
        }
        .padding(16).background(CARD, in: RoundedRectangle(cornerRadius: 20, style: .continuous)).padding(.bottom, 28)
    }

    private func machine(_ h: Admin.Health) -> some View {
        SGroup(title: "Computer") {
            if let c = h.cpu { meter("Processor", "\(Int(c))%", c / 100) }
            if let u = h.memoryUsed, let t = h.memoryTotal, t > 0 { meter("Memory", "\(Admin.bytes(u)) of \(Admin.bytes(t))", Double(u) / Double(t)) }
            ForEach(Array((h.disks ?? []).enumerated()), id: \.offset) { _, d in
                if let f = d.free, let t = d.total, t > 0 { meter(d.name ?? "Disk", "\(Admin.bytes(f)) free", 1 - Double(f) / Double(t)) }
            }
        }
    }
    private func meter(_ name: String, _ value: String, _ part: Double) -> some View {
        VStack(spacing: 8) {
            HStack { Text(name).font(.q(16)).foregroundStyle(Color(hex: 0xececec)).lineLimit(1); Spacer(); Text(value).font(.q(15)).foregroundStyle(Color.dimText) }
            Bar(part: part)
        }
        .padding(.horizontal, 16).padding(.vertical, 12).accessibilityElement(children: .combine)
    }

    private func look() async {
        if let l: [Admin.Watching] = try? await Admin.get("/Sessions", ["activeWithinSeconds": 960]) { watching = l.filter { $0.nowPlayingItem != nil } }
        health = try? await Admin.get("/JellyUI/Admin/Health")
    }

    private func load() async {
        async let n: Admin.Counts? = try? Admin.get("/Items/Counts")
        async let m = try? Admin.raw("/JellyUI/Admin/Settings")
        do { info = try await Admin.get("/System/Info"); error = "" } catch { if info == nil { self.error = error.localizedDescription } }
        await look()
        if let c = await n { counts = c }
        hasMonarth = await m != nil
    }

    private func restart() async {
        guard await attempt("Couldn't restart", { try await Admin.post("/System/Restart") }) else { return }
        restarting = true; note = "Waiting for the server to come back…"
        try? await Task.sleep(for: .seconds(6))
        for _ in 0..<60 {
            if (try? await Admin.raw("/System/Info")) != nil { restarting = false; note = "The server is back."; await load(); return }
            try? await Task.sleep(for: .seconds(3))
        }
        restarting = false; note = "The server hasn't come back yet. It may need a look at the computer it runs on."
    }
}

/// One person watching or listening: what, on which device, how far, and whether the server has to convert it.
private struct WatchRow: View {
    let w: Admin.Watching
    let changed: () async -> Void
    @State private var messaging = false
    @State private var text = ""

    private var it: Item? { w.nowPlayingItem }
    private var how: String {
        guard w.playState?.playMethod == "Transcode" else { return "Playing the original file" }
        let t = w.transcodingInfo
        let q = [t?.height.map { "\($0)p" }, t?.bitrate.map { String(format: "%.1f Mbps", Double($0) / 1_000_000) }].compactMap { $0 }.joined(separator: ", ")
        return (t?.isVideoDirect == true ? "Converting the sound" : "Converting") + (q.isEmpty ? "" : " to \(q)")
    }

    var body: some View {
        let song = it?.type == "Audio"
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 12) {
                ZStack { Color(hex: 0x26262b); if let it, let u = Pic.poster(it, h: 200) { Pic_(u, radius: 0) } }
                    .frame(width: song ? 60 : 46, height: song ? 60 : 69).clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous)).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 3) {
                    Text(it?.seriesName ?? it?.title ?? "").font(.q(16)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(1)
                    if it?.seriesName != nil { Text(it?.title ?? "").font(.q(13)).foregroundStyle(Color.midText).lineLimit(1) }
                    else if song { Text(it?.artistLine ?? "").font(.q(13)).foregroundStyle(Color.midText).lineLimit(1) }
                    Text([w.userName, w.deviceName].compactMap { $0 }.joined(separator: " · ")).font(.q(13)).foregroundStyle(Color.pink).lineLimit(1)
                    Text(how).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1)
                }
                Spacer(minLength: 0)
                if w.supportsRemoteControl == true {
                    Menu {
                        Button { send("/Sessions/\(w.id)/Playing/PlayPause", "Couldn't do that") } label: { Label(w.playState?.isPaused == true ? "Resume" : "Pause", systemImage: w.playState?.isPaused == true ? "play.fill" : "pause.fill") }
                        Button { text = ""; messaging = true } label: { Label("Send a message", systemImage: "text.bubble") }
                        Button(role: .destructive) {
                            Confirm.shared.ask(Ask(title: "Stop this?", message: "It stops on \(w.userName ?? "their") · \(w.deviceName ?? "device").", button: "Stop") { send("/Sessions/\(w.id)/Playing/Stop", "Couldn't stop it") })
                        } label: { Label("Stop", systemImage: "stop.fill") }
                    } label: { Image(systemName: "ellipsis").font(.system(size: 17, weight: .semibold)).foregroundStyle(Color.pink).frame(width: 44, height: 44).contentShape(Rectangle()) }
                    .padding(.trailing, -10).accessibilityLabel("Actions")
                }
            }
            if let p = w.playState?.positionTicks, let t = it?.runTimeTicks, t > 0 {
                HStack(spacing: 8) {
                    if w.playState?.isPaused == true { Image(systemName: "pause.fill").font(.system(size: 10)).foregroundStyle(Color.dimText).accessibilityLabel("Paused") }
                    Bar(part: Double(p) / Double(t))
                }
            }
        }
        .padding(16)
        .alert("Message to \(w.userName ?? "this device")", isPresented: $messaging) {
            TextField("Message", text: $text)
            Button("Cancel", role: .cancel) {}
            Button("Send") {
                let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
                if !t.isEmpty { send("/Sessions/\(w.id)/Message", "Couldn't send it", ["Header": "Message", "Text": t, "TimeoutMs": 8000]) }
            }
        } message: { Text("It shows on their screen for a few seconds, if their app supports it.") }
    }

    private func send(_ path: String, _ failed: String, _ body: [String: Any]? = nil) {
        Task {
            guard await attempt(failed, { try await Admin.post(path, body: body) }) else { return }
            try? await Task.sleep(for: .seconds(1)); await changed()
        }
    }
}

// MARK: Users

private struct UsersPage: View {
    @Environment(Nav.self) private var nav
    @State private var users: [Admin.User]?
    @State private var error = ""
    @State private var adding = false
    var body: some View {
        ServerFrame(title: "Users", ready: users != nil, error: error, load: load) {
            SGroup {
                ForEach(users ?? []) { u in
                    let tag = u.policy?.isDisabled == true ? "Turned off" : u.policy?.isAdministrator == true ? "Admin" : nil
                    GoRow(label: u.name ?? "", sub: "Last here: " + Admin.ago(u.lastActivityDate), value: tag) { nav.go(.server(.user(u.id))) }
                }
            }
            SGroup { ActRow(label: "Add a user") { adding = true } }
        }
        .onChange(of: nav.path.last) { _, p in if p == .server(.users) { Task { await load() } } } // back from a user that was changed or removed
        .sheet(isPresented: $adding) { NameSheet(title: "Add a user", action: "Add") { name, pw in
            try await Admin.post("/Users/New", body: ["Name": name, "Password": pw]); await load()
        } }
    }
    private func load() async {
        do { let l: [Admin.User] = try await Admin.get("/Users"); users = l.sorted { ($0.name ?? "").localizedStandardCompare($1.name ?? "") == .orderedAscending }; error = "" }
        catch { if users == nil { self.error = error.localizedDescription } }
    }
}

/// A new user's name and password, or (no name asked) only a new password.
private struct NameSheet: View {
    let title: String
    let action: String
    var named = true
    let save: (String, String) async throws -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var pw = ""
    @State private var again = ""
    @State private var err = ""
    @State private var busy = false
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.q(20)).foregroundStyle(Color.pink).padding(.bottom, 4)
            if named { box(TextField("", text: $name, prompt: hint("Name")).autocorrectionDisabled()) }
            box(SecureField("", text: $pw, prompt: hint("Password")))
            box(SecureField("", text: $again, prompt: hint("Repeat password")))
            if !err.isEmpty { Text(err).font(.q(14)).foregroundStyle(Color.danger) }
            HStack(spacing: 10) {
                Btn(label: "Cancel") { dismiss() }
                Btn(label: action, kind: .primary, busy: busy, disabled: busy) { Task { await go() } }
            }
            .padding(.top, 8)
            Spacer()
        }
        .padding(20).background(Color(hex: 0x121214).ignoresSafeArea()).presentationDetents([.medium])
    }
    private func hint(_ t: String) -> Text { Text(t).foregroundStyle(Color(hex: 0x6f6262)) }
    private func box<V: View>(_ v: V) -> some View {
        v.font(.q(18)).foregroundStyle(Color.pink).textInputAutocapitalization(.never).padding(.horizontal, 18).frame(height: 46).background(Color.surfaceHi, in: Capsule())
    }
    private func go() async {
        let n = name.trimmingCharacters(in: .whitespaces)
        if named && n.isEmpty { err = "Enter a name"; return }
        if pw.isEmpty { err = "Enter a password"; return }
        if pw != again { err = "The passwords do not match"; return }
        busy = true; err = ""
        defer { busy = false }
        do { try await save(n, pw); dismiss() }
        catch let e as ApiError { err = e.status == 400 ? "The server refused that name or password. The name may be taken." : e.message }
        catch { err = error.localizedDescription }
    }
}

private let SPEEDS: [Option<Int>] = [.init(value: 0, label: "No limit"), .init(value: 20_000_000, label: "20 Mbps"), .init(value: 10_000_000, label: "10 Mbps"),
                                     .init(value: 6_000_000, label: "6 Mbps"), .init(value: 4_000_000, label: "4 Mbps"), .init(value: 2_000_000, label: "2 Mbps")]

private struct UserPage: View {
    let id: String
    @Environment(Nav.self) private var nav
    @State private var name = ""
    @State private var seen = ""
    /// everything the server keeps about what this user may do: sent back whole, with only the one thing changed
    @State private var policy: [String: Any]?
    @State private var folders: [Admin.Folder] = []
    @State private var error = ""
    @State private var changing = false
    @State private var saving = false
    @State private var note = ""
    private var me: Bool { Scores.norm(id) == Scores.norm(Api.uid) }

    var body: some View {
        ServerFrame(title: name.isEmpty ? "User" : name, ready: policy != nil, error: error, load: load) {
            SGroup(note: me ? "This is your own account, so it can't be turned off or lose its admin rights here." : nil) {
                InfoRow(label: "Last here", value: seen)
                toggle("Administrator", "IsAdministrator").disabled(me)
                toggle("Can sign in", "IsDisabled", flip: true).disabled(me)
            }
            SGroup(title: "What they can do") {
                toggle("Watch away from home", "EnableRemoteAccess")
                toggle("Download", "EnableContentDownloading")
                toggle("Delete from the library", "EnableContentDeletion")
                toggle("Watch Live TV", "EnableLiveTvAccess")
                toggle("Let the server convert video", "EnableVideoPlaybackTranscoding")
                SelectRow(label: "Speed limit away", options: speeds, value: Binding(get: { policy?["RemoteClientBitrateLimit"] as? Int ?? 0 }, set: { v in set { $0["RemoteClientBitrateLimit"] = v } }))
            }
            SGroup(title: "Libraries they can see") {
                ToggleRow(label: "All libraries", value: Binding(get: { policy?["EnableAllFolders"] as? Bool ?? true }, set: { on in
                    set { p in
                        p["EnableAllFolders"] = on
                        // choosing starts from what they could see until now: every library, not none
                        if !on, (p["EnabledFolders"] as? [String] ?? []).isEmpty { p["EnabledFolders"] = folders.compactMap(\.itemId) }
                    }
                }))
                if policy?["EnableAllFolders"] as? Bool == false {
                    ForEach(folders.filter { $0.itemId != nil }) { f in ToggleRow(label: f.name ?? "", value: folder(f.itemId!)) }
                }
            }
            SGroup(note: note.isEmpty ? nil : note) {
                ActRow(label: "Set a new password") { changing = true }
                if !me {
                    ActRow(label: "Delete user", danger: true) {
                        Confirm.shared.ask(Ask(title: "Delete \(name)?", message: "Their account, watch history, favourites and settings are removed for good. This can't be undone.", button: "Delete") {
                            if await attempt("Couldn't delete the user", { try await Admin.delete("/Users/\(id)") }), nav.path.last == .server(.user(id)) { nav.back() }
                        })
                    }
                }
            }
        }
        .disabled(saving)
        .sheet(isPresented: $changing) { NameSheet(title: "New password for \(name)", action: "Save", named: false) { _, pw in
            // the server asks an administrator for the old password only when it is their own: that is changed under Settings › Account
            try await Admin.post("/Users/\(id)/Password", body: ["NewPw": pw]); note = "Password changed."
        } }
    }

    private var speeds: [Option<Int>] {
        let v = policy?["RemoteClientBitrateLimit"] as? Int ?? 0
        return SPEEDS.contains { $0.value == v } ? SPEEDS : SPEEDS + [.init(value: v, label: String(format: "%.1f Mbps", Double(v) / 1_000_000))]
    }
    private func toggle(_ label: String, _ key: String, flip: Bool = false) -> ToggleRow {
        ToggleRow(label: label, value: Binding(get: { (policy?[key] as? Bool ?? false) != flip }, set: { on in set { $0[key] = on != flip } }))
    }
    private func folder(_ fid: String) -> Binding<Bool> {
        let same = { (a: String) in Scores.norm(a) == Scores.norm(fid) }
        return Binding(get: { (policy?["EnabledFolders"] as? [String] ?? []).contains(where: same) }, set: { on in
            set { p in
                let have = (p["EnabledFolders"] as? [String] ?? []).filter { !same($0) }
                p["EnabledFolders"] = on ? have + [fid] : have
            }
        })
    }
    /// shows the change at once, sends it, and puts the old value back if the server says no. One at a time: two sent together
    /// would each carry the other's old value.
    private func set(_ change: (inout [String: Any]) -> Void) {
        guard let old = policy, !saving else { return }
        var p = old; change(&p); policy = p
        saving = true
        Task {
            if await !attempt("Couldn't save that", { try await Admin.post("/Users/\(id)/Policy", body: p) }) { policy = old }
            saving = false
        }
    }
    private func load() async {
        async let f: [Admin.Folder]? = try? Admin.get("/Library/VirtualFolders")
        do {
            let u = try await Admin.dict("/Users/\(id)")
            let l = await f ?? []
            guard let p = u["Policy"] as? [String: Any], !p.isEmpty else { throw ApiError(status: 0, message: "The server didn't say what this user may do.") }
            name = u["Name"] as? String ?? ""; seen = Admin.ago(u["LastActivityDate"] as? String); if !l.isEmpty { folders = l }
            if !saving { policy = p }
            error = ""
        } catch { if policy == nil { self.error = error.localizedDescription } }
    }
}

// MARK: Libraries

private struct LibrariesPage: View {
    @Environment(Nav.self) private var nav
    @State private var all: [Admin.Folder]?
    @State private var error = ""
    @State private var asked: Set<String> = []
    private static let icons = ["movies": "film", "tvshows": "tv", "music": "music.note", "books": "book.fill", "homevideos": "photo.fill", "playlists": "music.note.list", "boxsets": "square.stack.fill"]
    var body: some View {
        ServerFrame(title: "Libraries", ready: all != nil, error: error, load: load) {
            SGroup(note: "A scan looks for files that were added, changed or removed.", inset: 60) {
                ForEach(all ?? []) { f in
                    HStack(spacing: 14) {
                        Image(systemName: Self.icons[f.collectionType ?? ""] ?? "folder.fill").font(.system(size: 14, weight: .semibold)).foregroundStyle(.white)
                            .frame(width: 30, height: 30).background(Color(hex: 0x4f6fc4).gradient, in: RoundedRectangle(cornerRadius: 8, style: .continuous)).accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(f.name ?? "").font(.q(16)).foregroundStyle(Color(hex: 0xececec)).lineLimit(1)
                            Text((f.locations ?? []).joined(separator: "\n")).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(3)
                        }
                        Spacer(minLength: 8)
                        if f.scanning { Text(f.refreshProgress.map { "\(Int($0))%" } ?? "Scanning").font(.q(15)).monospacedDigit().foregroundStyle(Color.dimText) }
                        else if let i = f.itemId {
                            Button { scan(i) } label: { Text(asked.contains(i) ? "Asked" : "Scan").font(.q(15)).foregroundStyle(Color.pink).padding(.horizontal, 14).frame(height: 34).background(Color.white.opacity(0.07), in: Capsule()).frame(minHeight: 44).contentShape(Rectangle()) }
                                .buttonStyle(PressStyle()).disabled(asked.contains(i)).accessibilityLabel("Scan \(f.name ?? "")")
                        }
                    }
                    .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 54)
                }
            }
            SGroup { ActRow(label: asked.contains("*") ? "Scan started" : "Scan all libraries", disabled: asked.contains("*")) {
                Task { if await attempt("Couldn't start the scan", { try await Admin.post("/Library/Refresh") }) { asked.insert("*"); await load() } }
            } }
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(4)); await Front.wait()
                if nav.tab == .settings, nav.path.last == .server(.libraries), !asked.isEmpty || all?.contains(where: \.scanning) == true { await load() }
            }
        }
    }
    private func scan(_ i: String) {
        Task {
            if await attempt("Couldn't start the scan", { try await Admin.post("/Items/\(i)/Refresh", ["Recursive": true, "ImageRefreshMode": "Default", "MetadataRefreshMode": "Default"]) }) {
                asked.insert(i); await load()
                try? await Task.sleep(for: .seconds(20)); asked.remove(i)
            }
        }
    }
    private func load() async {
        do { all = try await Admin.get("/Library/VirtualFolders"); error = "" } catch { if all == nil { self.error = error.localizedDescription } }
    }
}

// MARK: Tasks

private struct TasksPage: View {
    @Environment(Nav.self) private var nav
    @State private var all: [Admin.Job]?
    @State private var error = ""
    private var groups: [(String, [Admin.Job])] {
        let run = (all ?? []).filter { $0.state != "Idle" }, rest = (all ?? []).filter { $0.state == "Idle" }
        let byCat = Dictionary(grouping: rest) { $0.category ?? "Other" }
        return (run.isEmpty ? [] : [("Running now", run)]) + byCat.keys.sorted().map { ($0, byCat[$0]!.sorted { ($0.name ?? "") < ($1.name ?? "") }) }
    }
    var body: some View {
        ServerFrame(title: "Tasks", ready: all != nil, error: error, load: load) {
            ForEach(groups, id: \.0) { g in SGroup(title: g.0) { ForEach(g.1) { row($0) } } }
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(3)); await Front.wait()
                if nav.tab == .settings, nav.path.last == .server(.tasks), all?.contains(where: { $0.state != "Idle" }) == true { await load() }
            }
        }
    }
    private func row(_ j: Admin.Job) -> some View {
        let on = j.state != "Idle", r = j.lastExecutionResult
        let bad = r?.status == "Failed"
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(j.name ?? "Task").font(.q(16)).foregroundStyle(Color(hex: 0xececec))
                    Text(on ? (j.state == "Cancelling" ? "Stopping…" : "Running" + (j.currentProgressPercentage.map { " · \(Int($0))%" } ?? "")) : r == nil ? "Never run" : (bad ? "Failed " : r?.status == "Cancelled" ? "Stopped " : "Last run ") + Admin.ago(r?.endTimeUtc))
                        .font(.q(13)).foregroundStyle(!on && bad ? Color.danger : Color.dimText)
                }
                Spacer(minLength: 0)
                Button {
                    Task { if await attempt(on ? "Couldn't stop it" : "Couldn't start it", { if on { try await Admin.delete("/ScheduledTasks/Running/\(j.id)") } else { try await Admin.post("/ScheduledTasks/Running/\(j.id)") } }) { try? await Task.sleep(for: .milliseconds(400)); await load() } }
                } label: {
                    Image(systemName: on ? "stop.fill" : "play.fill").font(.system(size: 13)).foregroundStyle(Color.pink).frame(width: 36, height: 36).background(Color.white.opacity(0.07), in: Circle()).frame(width: 44, height: 44).contentShape(Rectangle())
                }
                .buttonStyle(PressStyle()).disabled(j.state == "Cancelling").accessibilityLabel((on ? "Stop " : "Run ") + (j.name ?? "task"))
            }
            if on, let p = j.currentProgressPercentage { Bar(part: p / 100) }
        }
        .padding(.horizontal, 16).padding(.vertical, 10)
    }
    private func load() async {
        do { all = try await Admin.get("/ScheduledTasks", ["isHidden": false]); error = "" } catch { if all == nil { self.error = error.localizedDescription } }
    }
}

// MARK: Activity and logs

private struct ActivityPage: View {
    @State private var all: [Admin.Event]?
    @State private var total = 0
    @State private var error = ""
    @State private var busy = false
    var body: some View {
        ServerFrame(title: "Activity", ready: all != nil, error: error, load: { await load(from: 0) }) {
            if all?.isEmpty == true { Text("Nothing has happened yet.").font(.q(15)).foregroundStyle(Color.dimText).padding(.leading, 16) }
            else {
                SGroup {
                    ForEach(all ?? []) { e in
                        VStack(alignment: .leading, spacing: 3) {
                            Text(e.name ?? "").font(.q(15)).foregroundStyle(e.severity == "Error" ? Color.danger : Color(hex: 0xececec)).fixedSize(horizontal: false, vertical: true)
                            if let s = e.shortOverview, !s.isEmpty { Text(s).font(.q(13)).foregroundStyle(Color.dimText).lineLimit(3) }
                            Text(Admin.ago(e.date)).font(.q(12)).foregroundStyle(Color.dimText)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.vertical, 11)
                    }
                    if let n = all?.count, n < total { ActRow(label: busy ? "Loading…" : "Show more", disabled: busy) { Task { await load(from: n) } } }
                }
            }
        }
    }
    private func load(from: Int) async {
        busy = true; defer { busy = false }
        do {
            let r: Admin.Events = try await Admin.get("/System/ActivityLog/Entries", ["startIndex": from, "limit": 50])
            let have = Set(from == 0 ? [] : (all ?? []).map(\.id))
            all = (from == 0 ? [] : all ?? []) + (r.items ?? []).filter { !have.contains($0.id) }
            total = r.totalRecordCount ?? 0; error = ""
        } catch { if all == nil { self.error = error.localizedDescription } else if from > 0 { Confirm.shared.ask(Notice(title: "Couldn't load more", message: error.localizedDescription)) } }
    }
}

private struct LogsPage: View {
    @Environment(Nav.self) private var nav
    @State private var all: [Admin.LogFile]?
    @State private var error = ""
    var body: some View {
        ServerFrame(title: "Logs", ready: all != nil, error: error, load: load) {
            SGroup { ForEach(all ?? []) { l in GoRow(label: l.name, sub: Admin.ago(l.dateModified), value: Admin.bytes(l.size ?? 0)) { nav.go(.server(.log(l.name))) } } }
        }
    }
    private func load() async {
        do { let l: [Admin.LogFile] = try await Admin.get("/System/Logs"); all = l.sorted { ($0.dateModified ?? "") > ($1.dateModified ?? "") }; error = "" }
        catch { if all == nil { self.error = error.localizedDescription } }
    }
}

/// The end of one log, newest line first, with only the problems if asked.
private struct LogPage: View {
    let name: String
    @State private var lines: [String]?
    @State private var problems = false
    @State private var error = ""
    private static let most = 600
    var body: some View {
        let shown = Array((lines ?? []).filter { !problems || $0.contains("[ERR]") || $0.contains("[WRN]") || $0.contains("[FTL]") }.prefix(Self.most))
        ServerFrame(title: "Log", ready: lines != nil, error: error, load: load) {
            SGroup(title: name, note: "Newest first, up to \(Self.most) lines.") { ToggleRow(label: "Only problems", value: $problems) }
            if shown.isEmpty { Text(problems ? "No problems in this log." : "This log is empty.").font(.q(15)).foregroundStyle(Color.dimText).padding(.leading, 16) }
            LazyVStack(alignment: .leading, spacing: 8) {
                ForEach(shown.indices, id: \.self) { i in
                    let l = shown[i]
                    Text(l).font(.system(size: 11, design: .monospaced)).textSelection(.enabled)
                        .foregroundStyle(l.contains("[ERR]") || l.contains("[FTL]") ? Color.danger : l.contains("[WRN]") ? Color(hex: 0xe0a04a) : Color(hex: 0xb8b8bc))
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
    }
    private func load() async {
        do {
            let d = try await Admin.raw("/System/Logs/Log", ["name": name])
            // a day's log can be tens of megabytes: only its end is read
            lines = await Task.detached { String(decoding: d.suffix(1_500_000), as: UTF8.self).split(whereSeparator: \.isNewline).suffix(6000).reversed().map { String($0.prefix(600)) } }.value
            error = ""
        } catch { if lines == nil { self.error = error.localizedDescription } }
    }
}

// MARK: Monarth features

/// Settings the server describes itself (GET /JellyUI/Admin/Settings), so a new one there shows here without a new app.
private struct MonarthPage: View {
    private struct Field: Identifiable {
        let key: String, label: String, type: String
        var value: Any?
        var options: [Option<String>] = []
        var min = 0.0, max = 100.0, step = 1.0, unit = "", confirm = ""
        var id: String { key }
        init?(_ d: [String: Any]) {
            guard let k = d["key"] as? String, let l = d["label"] as? String, let t = d["type"] as? String else { return nil }
            key = k; label = l; type = t; value = d["value"]
            options = (d["options"] as? [[String: Any]] ?? []).compactMap { o in (o["value"] as? String).map { .init(value: $0, label: o["label"] as? String ?? $0) } }
            min = d["min"] as? Double ?? 0; max = d["max"] as? Double ?? 100; step = d["step"] as? Double ?? 1
            unit = d["unit"] as? String ?? ""; confirm = d["confirm"] as? String ?? ""
        }
    }
    private struct Part: Identifiable { let id: Int; let title: String?; let note: String?; var fields: [Field] }
    @State private var parts: [Part]?
    @State private var error = ""
    @State private var editing: Field?
    @State private var text = ""
    @State private var asked = 0
    /// a stepper pressed several times sends only where it ends
    @State private var waiting: [String: Task<Void, Never>] = [:]

    var body: some View {
        ServerFrame(title: "Monarth features", ready: parts != nil, error: error, load: load) {
            ForEach(parts ?? []) { p in SGroup(title: p.title, note: p.note) { ForEach(p.fields) { row($0) } } }
        }
        .alert(editing?.label ?? "", isPresented: Binding(get: { editing != nil }, set: { if !$0 { editing = nil } })) {
            TextField("", text: $text)
            Button("Cancel", role: .cancel) {}
            Button("Save") { if let e = editing { put(e.key, text) } }
        }
    }
    @ViewBuilder private func row(_ f: Field) -> some View {
        switch f.type {
        case "toggle": ToggleRow(label: f.label, value: Binding(get: { f.value as? Bool ?? false }, set: { on in
            // turning on the storage limit can delete titles; the server may mark other switches the same way
            let warn = !f.confirm.isEmpty ? f.confirm : f.key == "storage.enabled" ? "The server may delete the oldest titles of anyone who is over their limit. Deleted titles can't be brought back." : ""
            if on, !warn.isEmpty {
                asked += 1 // draws the switch again, still off, until the answer
                Confirm.shared.ask(Ask(title: "Turn on “\(f.label)”?", message: warn, button: "Turn on") { put(f.key, true) })
            } else { put(f.key, on) }
        })).id("\(f.key)\(asked)")
        case "choice" where !f.options.isEmpty: SelectRow(label: f.label, options: f.options, value: Binding(get: { f.value as? String ?? "" }, set: { put(f.key, $0) }))
        case "number": StepperRow(label: f.label, value: Binding(get: { f.value as? Double ?? f.min }, set: { put(f.key, $0, wait: true) }), min: f.min, max: f.max, step: f.step) { $0.formatted() + (f.unit.isEmpty ? "" : " " + f.unit) }
        case "text": GoRow(label: f.label, value: f.value as? String) { text = f.value as? String ?? ""; editing = f }
        case "action": ActRow(label: f.label) { Confirm.shared.ask(Ask(title: f.label + "?", message: f.confirm, button: "Do it") {
            if await attempt("Couldn't do that", { try await Admin.post("/JellyUI/Admin/Action/\(f.key.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? f.key)") }) { Confirm.shared.ask(Notice(title: f.label, message: "Started on the server.")); await load() }
        }) }
        default: InfoRow(label: f.label, value: f.value.map { $0 is NSNull ? "" : "\($0)" } ?? "")
        }
    }
    private func put(_ key: String, _ v: Any, wait: Bool = false) {
        guard var ps = parts else { return }
        for i in ps.indices { for j in ps[i].fields.indices where ps[i].fields[j].key == key { ps[i].fields[j].value = v } }
        parts = ps
        waiting[key]?.cancel()
        waiting[key] = Task {
            if wait { try? await Task.sleep(for: .milliseconds(600)) }
            if Task.isCancelled { return }
            if await !attempt("Couldn't save that", { try await Admin.post("/JellyUI/Admin/Settings", body: [key: v]) }) { await load() } // shows what the server still has
        }
    }
    private func load() async {
        do {
            let d = try await Admin.dict("/JellyUI/Admin/Settings")
            parts = (d["sections"] as? [[String: Any]] ?? []).enumerated().map { i, s in
                Part(id: i, title: s["title"] as? String, note: s["note"] as? String, fields: (s["fields"] as? [[String: Any]] ?? []).compactMap(Field.init))
            }
            error = ""
        } catch { if parts == nil { self.error = error.localizedDescription } }
    }
}
