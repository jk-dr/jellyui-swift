import PhotosUI
import SwiftUI

// MARK: - Making and editing playlists

/// What the playlist sheet is open on: a playlist to edit, or a new one starting with these songs.
struct PlaylistTarget: Identifiable, Hashable {
    var playlist: Item?
    var songs: [Item] = []
    var adding = false // straight to choosing songs
    var id: String { playlist?.id ?? "new" }
}

@Observable
final class PlaylistEditor {
    static let shared = PlaylistEditor()
    var target: PlaylistTarget?
    /// (a moment later: a sheet asked for while the menu it was chosen from is still closing is dropped)
    func open(_ t: PlaylistTarget) { DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { self.target = t } }
}

extension Notification.Name {
    /// a playlist was made, changed or deleted: `object` is its id, `userInfo["gone"]` true when it was deleted
    static let playlistChanged = Notification.Name("playlistChanged")
}

/// A few words at the bottom of the screen for a moment ("Added to Gym").
@MainActor @Observable final class Toast {
    static let shared = Toast()
    private(set) var text: String?
    @ObservationIgnored private var n = 0
    func say(_ t: String) {
        n += 1; let mine = n
        withAnimation(.easeOut(duration: 0.2)) { text = t }
        UIAccessibility.post(notification: .announcement, argument: t)
        Task { try? await Task.sleep(for: .seconds(2)); if mine == n { withAnimation(.easeIn(duration: 0.25)) { text = nil } } }
    }
}

struct ToastLayer: View {
    var body: some View {
        if let t = Toast.shared.text {
            Text(t).font(.q(14)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(1)
                .padding(.horizontal, 18).frame(height: 40).background(Color(hex: 0x26262a), in: Capsule())
                .overlay(Capsule().strokeBorder(Color.white.opacity(0.1), lineWidth: 0.5)).shadow(color: .black.opacity(0.4), radius: 12, y: 4)
                .padding(.horizontal, 32).padding(.bottom, 150).frame(maxHeight: .infinity, alignment: .bottom)
                .allowsHitTesting(false).transition(.opacity.combined(with: .offset(y: 10)))
        }
    }
}

enum Playlists {
    /// Putting an order right with as few moves as possible: the songs already in the right order among themselves stay, the rest are
    /// moved one by one. Each move takes the song out and puts it back at `to`. Both lists hold the same things, each once.
    static func moves(_ now: [String], _ want: [String]) -> [(id: String, to: Int)] {
        let place = Dictionary(want.enumerated().map { ($1, $0) }, uniquingKeysWith: { a, _ in a })
        let seq = now.compactMap { place[$0] }
        // the longest run already in order
        var tails: [Int] = [], prev = [Int](repeating: -1, count: seq.count)
        for i in seq.indices {
            var a = 0, b = tails.count
            while a < b { let m = (a + b) / 2; if seq[tails[m]] < seq[i] { a = m + 1 } else { b = m } }
            if a > 0 { prev[i] = tails[a - 1] }
            if a == tails.count { tails.append(i) } else { tails[a] = i }
        }
        var stay = Set<Int>(), k = tails.last ?? -1
        while k >= 0 { stay.insert(seq[k]); k = prev[k] }
        var cur = now, out: [(id: String, to: Int)] = []
        for (i, w) in want.enumerated() where !stay.contains(i) {
            guard let from = cur.firstIndex(of: w) else { continue }
            cur.remove(at: from)
            let to = i == 0 ? 0 : (cur.firstIndex(of: want[i - 1]) ?? -1) + 1
            cur.insert(w, at: to)
            if to != from { out.append((w, to)) }
        }
        return out
    }

    /// whether this account may change it (its owner, or someone it is shared with for editing)
    static func canEdit(_ id: String) async -> Bool {
        struct May: Decodable { var canEdit: Bool? }
        return ((try? await Api.get("/Playlists/\(id)/Users/\(Api.uid)", quiet: true, live: true) as May)?.canEdit) ?? false
    }
    /// whether everyone on the server sees it (nil: the server doesn't say)
    static func isOpen(_ id: String) async -> Bool? {
        struct P: Decodable { var openAccess: Bool? }
        return (try? await Api.get("/Playlists/\(id)", quiet: true, live: true) as P)?.openAccess
    }
    /// its songs as they are on the server now, never a copy from the phone
    static func now(_ id: String) async throws -> [Item] {
        let r: ItemsResult = try await Api.get("/Playlists/\(id)/Items", ["userId": Api.uid, "Fields": "RunTimeTicks,AlbumArtist"], live: true)
        return r.items
    }
    static func add(_ id: String, _ songs: [String]) async throws {
        // (in parts: a long list of ids doesn't fit in one address)
        for i in stride(from: 0, to: songs.count, by: 60) {
            _ = try await Api.request("/Playlists/\(id)/Items", query: ["ids": songs[i..<min(i + 60, songs.count)].joined(separator: ","), "userId": Api.uid], method: "POST")
        }
    }
    static func remove(_ id: String, entries: [String]) async throws {
        for i in stride(from: 0, to: entries.count, by: 60) {
            _ = try await Api.request("/Playlists/\(id)/Items", query: ["entryIds": entries[i..<min(i + 60, entries.count)].joined(separator: ",")], method: "DELETE")
        }
    }

    /// Makes the playlist on the server hold these songs in this order. Works from what the server has at this moment, so doing it again
    /// after a lost connection only does what is left. `had`: the entries it had when it was opened (one added elsewhere since is kept).
    static func apply(_ id: String, _ want: [PlaylistRow], had: Set<String>) async throws {
        var cur = try await now(id)
        // an old list can have a song twice under one entry: taking one away takes both, so the one to keep is added again
        var count: [String: Int] = [:], wanted: [String: Int] = [:]
        for c in cur { if let e = c.playlistItemId { count[e, default: 0] += 1 } }
        for w in want { if let e = w.entry { wanted[e, default: 0] += 1 } }
        let out = Set(count.filter { had.contains($0.key) && $0.value > wanted[$0.key, default: 0] }.keys)
        if !out.isEmpty { try await remove(id, entries: Array(out)); cur.removeAll { $0.playlistItemId.map(out.contains) ?? false } }
        var left = Dictionary(grouping: cur, by: \.id).mapValues(\.count), new: [String] = []
        for w in want { if let n = left[w.song.id], n > 0 { left[w.song.id] = n - 1 } else { new.append(w.song.id) } }
        if !new.isEmpty { try await add(id, new) }
        if !new.isEmpty || !out.isEmpty { cur = try await now(id) }
        for _ in 0..<2 {
            // each wanted song's entry as the server has it now; anything else it has stays behind them
            var free = Dictionary(grouping: cur, by: \.id), order: [String] = []
            for w in want { if var l = free[w.song.id], !l.isEmpty { if let e = l.removeFirst().playlistItemId { order.append(e) }; free[w.song.id] = l } }
            let have = cur.compactMap(\.playlistItemId)
            guard Set(have).count == have.count else { return } // (the same song twice under one entry can't be told apart to move)
            let placed = Set(order)
            order += have.filter { !placed.contains($0) }
            let m = moves(have, order)
            if m.isEmpty { return }
            for x in m { _ = try await Api.request("/Playlists/\(id)/Items/\(x.id)/Move/\(x.to)", method: "POST") }
            cur = try await now(id)
        }
    }

    /// Takes one song off, from its row's menu.
    @MainActor static func drop(_ s: Item, from p: Item) async -> Bool {
        do {
            guard let e = s.playlistItemId else { throw ApiError(status: 0, message: "Open the playlist again and try once more.") }
            try await remove(p.id, entries: [e])
            changed(p.id); Toast.shared.say("Removed from \(p.title)")
            return true
        } catch { Confirm.shared.ask(Notice(title: "Couldn’t remove the song", message: why(error))); return false }
    }

    @MainActor static func changed(_ id: String, gone: Bool = false) {
        PlaylistCache.shared.reset()
        NotificationCenter.default.post(name: .playlistChanged, object: id, userInfo: ["gone": gone])
    }
    @MainActor static func why(_ e: Error) -> String {
        if !Net.shared.online || e is URLError { return "The server can’t be reached. Try again when you’re back online." }
        let c = (e as? ApiError)?.status
        if c == 401 || c == 403 { return "This account isn’t allowed to change this playlist." }
        if c == 404 { return "This playlist isn’t on the server any more." }
        return (e as? ApiError)?.message ?? e.localizedDescription
    }
}

struct DeletePlaylist: ConfirmRequest {
    let it: Item
    var title: String { "Delete \u{201C}\(it.title)\u{201D}?" }
    var message: String { "The playlist is deleted from the server. Its songs stay in the library." }
    var button: String { "Delete" }
    func run() async {
        do {
            _ = try await Api.request("/Items/\(it.id)", method: "DELETE")
            await MainActor.run { KeptPlaylists.drop(it.id); Playlists.changed(it.id, gone: true); Toast.shared.say("Playlist deleted") }
        } catch { await MainActor.run { Confirm.shared.ask(Notice(title: "Couldn’t delete it", message: Playlists.why(error))) } }
    }
}

/// A song in the sheet: `entry` is its place on the server (nil for one just added).
struct PlaylistRow: Identifiable, Equatable {
    let id = UUID()
    let song: Item
    var entry: String?
}

struct PlaylistSheet: View {
    let target: PlaylistTarget
    @Environment(\.dismiss) private var dismiss
    @State private var made: String? // a new one that is already on the server (its songs or picture failed): trying again finishes it
    @State private var name = ""
    @State private var open = true
    @State private var wasOpen: Bool? = true
    @State private var rows: [PlaylistRow] = []
    @State private var was: [PlaylistRow] = []
    @State private var ready = false
    @State private var error = ""
    @State private var busy = false
    @State private var discard = false
    @State private var adding = false
    @State private var photo: PhotosPickerItem?
    @State private var newPhoto: UIImage?
    @State private var picking = false
    @FocusState private var typing: Bool

    private var old: Item? { target.playlist }
    private var clean: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var dirty: Bool {
        if old == nil { return !clean.isEmpty || rows != was || newPhoto != nil }
        return clean != old?.title || rows != was || newPhoto != nil || wasOpen != nil && open != wasOpen
    }
    private var ok: Bool { !clean.isEmpty && ready && (old == nil || dirty) }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Button("Cancel") { if dirty { discard = true } else { dismiss() } }.font(.q(16)).foregroundStyle(Color.midText).disabled(busy)
                Spacer()
                Button { Task { await save() } } label: {
                    ZStack {
                        Text(old == nil ? "Create" : "Save").font(.qb(16)).foregroundStyle(Color.bg).opacity(busy ? 0 : 1)
                        if busy { ProgressView().tint(Color.bg) }
                    }
                    .padding(.horizontal, 20).frame(height: 38).background(Color.pink, in: Capsule())
                }
                .buttonStyle(PressStyle()).disabled(!ok || busy).opacity(ok ? 1 : 0.4)
            }
            .overlay { Text(old == nil ? "New playlist" : "Edit playlist").font(.qb(18)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.5) }
            .padding(.horizontal, 20).padding(.top, 18).padding(.bottom, 12).zIndex(1)
            if !error.isEmpty {
                Text(error).font(.q(14)).foregroundStyle(Color.danger).frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 24).padding(.bottom, 10).transition(.opacity)
            }
            if ready { list.disabled(busy) }
            else if error.isEmpty {
                VStack(spacing: 14) { Skeleton(width: 130, height: 130, radius: 12); ForEach(0..<5, id: \.self) { _ in Skeleton(height: 54, radius: 16) } }
                    .padding(20).frame(maxHeight: .infinity, alignment: .top)
            } else {
                Button("Try again") { Task { await load() } }.font(.q(16)).foregroundStyle(Color.pink).frame(maxHeight: .infinity, alignment: .top).padding(.top, 20)
            }
        }
        .background(Color.bg.ignoresSafeArea())
        .presentationDetents([.large]).presentationDragIndicator(.hidden)
        .interactiveDismissDisabled(dirty || busy)
        .task { await load() }
        .photosPicker(isPresented: $picking, selection: $photo, matching: .images)
        .onChange(of: photo) { _, p in
            guard let p else { return }
            Task {
                if let d = try? await p.loadTransferable(type: Data.self), let i = await EditScreen.shrink(d) { newPhoto = i }
                else { error = "That photo couldn't be opened." }
                photo = nil
            }
        }
        .sheet(isPresented: $adding) { AddSongs(rows: $rows) }
        .alert("Discard your changes?", isPresented: $discard) {
            Button("Keep editing", role: .cancel) {}
            Button("Discard", role: .destructive) { dismiss() }
        }
    }

    // MARK: the page

    private var list: some View {
        List {
            Group {
                picture
                VStack(spacing: 0) {
                    VStack(alignment: .leading, spacing: 5) {
                        Text("Name").font(.q(13)).foregroundStyle(Color.dimText)
                        TextField("", text: $name, prompt: Text("Name your playlist").foregroundStyle(Color(hex: 0x5a5a60)))
                            .font(.q(16)).foregroundStyle(Color(hex: 0xececec)).focused($typing).submitLabel(.done).accessibilityLabel("Name")
                    }
                    .padding(.horizontal, 16).padding(.vertical, 11).frame(maxWidth: .infinity, alignment: .leading)
                    if wasOpen != nil {
                        Rectangle().fill(Color.white.opacity(0.08)).frame(height: 0.5).padding(.leading, 16)
                        Toggle(isOn: $open) { Text("Public Playlist").font(.q(16)).foregroundStyle(Color(hex: 0xececec)) }
                            .tint(Color(hex: 0xE07F8B)).padding(.horizontal, 16).frame(height: 54)
                    }
                }
                .modifier(EditCard())
                HStack {
                    Text(rows.isEmpty ? "Songs" : "Songs \u{2022} \(rows.count)").font(.qb(18)).foregroundStyle(Color.pink).heavy(0.5)
                    Spacer()
                    Button { typing = false; adding = true } label: {
                        HStack(spacing: 7) { Sym("plus", 14); Text("Add songs").font(.q(15)) }.foregroundStyle(Color.pink)
                            .padding(.horizontal, 16).frame(height: 38).background(Color.surfaceHi, in: Capsule())
                    }
                    .buttonStyle(PressStyle())
                }
                .padding(.top, 8)
                if rows.isEmpty { Text("No songs yet. Add some here, or later from any song's menu.").font(.q(14)).foregroundStyle(Color.dimText) }
            }
            .moveDisabled(true)
            .plainRow()
            ForEach(rows) { r in
                HStack(spacing: 12) {
                    Button { withAnimation(.easeOut(duration: 0.2)) { rows.removeAll { $0.id == r.id } } } label: {
                        Sym("minus.circle", 22).foregroundStyle(Color.danger).frame(width: 34, height: 44).contentShape(Rectangle())
                    }
                    .buttonStyle(PressStyle()).accessibilityLabel("Remove \(r.song.title)")
                    SongLine(it: r.song)
                }
                .plainRow(2)
            }
            .onMove { rows.move(fromOffsets: $0, toOffset: $1) }
            Color.clear.frame(height: 40).moveDisabled(true).plainRow()
        }
        .listStyle(.plain).scrollContentBackground(.hidden).environment(\.defaultMinListRowHeight, 1)
        .environment(\.editMode, .constant(.active)) // the handles to drag songs by are always there
        .scrollDismissesKeyboard(.interactively).scrollIndicators(.hidden)
    }

    /// only an administrator can change a picture on the server: anyone else sees the one it has (made of its songs' covers)
    @ViewBuilder private var picture: some View {
        let u = old.flatMap { Pic.poster($0, h: 540) }
        if Session.shared.isAdmin || u != nil {
            VStack(spacing: 12) {
                ZStack {
                    Color(hex: 0x18181c)
                    if let i = newPhoto { Image(uiImage: i).resizable().scaledToFill() }
                    else if let u { Pic_(u, radius: 0) }
                    else { Sym("music.note.list", 40).foregroundStyle(Color.dimText) }
                }
                .frame(width: 150, height: 150).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous)).allowsHitTesting(false)
                if Session.shared.isAdmin {
                    HStack(spacing: 10) {
                        Button { picking = true } label: {
                            Text(old == nil && newPhoto == nil ? "Choose picture" : "Change picture").font(.q(15)).foregroundStyle(Color.pink).padding(.horizontal, 18).frame(height: 38).background(Color.surfaceHi, in: Capsule())
                        }
                        if newPhoto != nil {
                            Button { newPhoto = nil } label: { Sym("xmark", 13).foregroundStyle(Color.midText).frame(width: 38, height: 38).background(Color.surfaceHi, in: Circle()) }.accessibilityLabel("Don't use this picture")
                        }
                    }
                    .buttonStyle(PressStyle())
                }
            }
            .frame(maxWidth: .infinity)
        }
    }

    // MARK: loading and saving

    private func load() async {
        guard !ready else { return }
        error = ""
        guard let p = old else {
            rows = target.songs.map { PlaylistRow(song: $0) }; ready = true
            try? await Task.sleep(for: .seconds(0.5)); typing = true // (once the sheet is up)
            return
        }
        name = p.title
        do {
            async let o = Playlists.isOpen(p.id)
            let s = try await Playlists.now(p.id)
            rows = s.map { PlaylistRow(song: $0, entry: $0.playlistItemId) }; was = rows
            wasOpen = await o; open = wasOpen ?? true
            ready = true
            if target.adding { try? await Task.sleep(for: .seconds(0.5)); adding = true }
        } catch { self.error = Playlists.why(error) }
    }

    private func save() async {
        typing = false
        // (a list with that name is taken for the app's own, which follows the hearts)
        if clean.caseInsensitiveCompare("Favourites") == .orderedSame { withAnimation { error = "Favourites is the app's own playlist. Choose another name." }; return }
        busy = true; error = ""
        defer { busy = false }
        do {
            let pid: String
            if let id = old?.id ?? made {
                pid = id
                var b: [String: Any] = [:]
                if old == nil || clean != old?.title { b["Name"] = clean }
                if old == nil || wasOpen != nil && open != wasOpen { b["IsPublic"] = open }
                if !b.isEmpty { _ = try await Api.request("/Playlists/\(id)", method: "POST", body: b) }
                if old == nil || rows != was { try await Playlists.apply(id, rows, had: Set(was.compactMap(\.entry))) }
            } else {
                struct Made: Decodable { var id: String }
                let d = try await Api.request("/Playlists", method: "POST", body: ["Name": clean, "Ids": rows.map(\.song.id), "UserId": Api.uid, "MediaType": "Audio", "IsPublic": open])
                pid = try jellyDecoder.decode(Made.self, from: d).id
                made = pid
            }
            if let i = newPhoto, let j = i.jpegData(compressionQuality: 0.9) { try await EditApi.upload(pid, jpeg: j) }
            Mem.clear()
            Playlists.changed(pid)
            Toast.shared.say(old == nil ? "Playlist created" : "Playlist saved")
            dismiss()
        } catch {
            if made != nil || old != nil { Playlists.changed(made ?? old!.id) } // part of it may be saved
            withAnimation { self.error = Playlists.why(error) + (made != nil || old != nil ? " Your changes are still here." : "") }
        }
    }
}

private extension View {
    func plainRow(_ v: CGFloat = 8) -> some View {
        listRowBackground(Color.clear).listRowSeparator(.hidden).listRowInsets(EdgeInsets(top: v, leading: 20, bottom: v, trailing: 20))
    }
}

/// a song's cover, title and "artist • length"
private struct SongLine: View {
    let it: Item
    var body: some View {
        let len = mmss(it.runTimeTicks)
        HStack(spacing: 12) {
            Pic_(Pic.thumb(it, 120), radius: 6).frame(width: 44, height: 44)
            VStack(alignment: .leading, spacing: 2) {
                Text(it.title).font(.q(15)).foregroundStyle(Color(hex: 0xd4d4d4)).lineLimit(1)
                Text(it.artistLine + (len.isEmpty ? "" : " \u{2022} \(len)")).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// Choosing songs for the playlist: the library's songs by name, the favourites before anything is typed. A tap puts one in or takes it out.
private struct AddSongs: View {
    @Binding var rows: [PlaylistRow]
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var found: [Item] = []
    @State private var favs: [Item]?
    @State private var searched = ""
    @State private var failed = false
    @FocusState private var typing: Bool

    var body: some View {
        let words = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let shown = words.isEmpty ? favs ?? [] : found
        let have = Set(rows.map(\.song.id))
        VStack(spacing: 0) {
            HStack {
                Text("Add songs").font(.qb(20)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.5)
                Spacer()
                Button("Done") { dismiss() }.font(.qb(16)).foregroundStyle(Color.pink)
            }
            .padding(20)
            HStack(spacing: 10) {
                Sym("magnifyingglass", 16).foregroundStyle(Color.dimText)
                TextField("", text: $text, prompt: Text("Search your library").foregroundStyle(Color(hex: 0x6a6a70))).font(.q(16)).foregroundStyle(Color(hex: 0xececec))
                    .focused($typing).submitLabel(.search).autocorrectionDisabled().accessibilityLabel("Search your library")
                if !text.isEmpty { Button { text = "" } label: { Sym("xmark.circle.fill", 17).foregroundStyle(Color.dimText).frame(width: 34, height: 44) }.accessibilityLabel("Clear") }
            }
            .padding(.leading, 16).padding(.trailing, 8).frame(height: 48).background(Color(hex: 0x1a1a1d), in: Capsule()).padding(.horizontal, 20)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if words.isEmpty && !shown.isEmpty { Text("Your favourites").font(.q(14)).foregroundStyle(Color.dimText).padding(.vertical, 10) }
                    ForEach(shown) { s in
                        let on = have.contains(s.id)
                        Button { if on { rows.removeAll { $0.song.id == s.id } } else { rows.append(PlaylistRow(song: s)) } } label: {
                            HStack(spacing: 12) {
                                SongLine(it: s)
                                Sym(on ? "checkmark.circle.fill" : "plus.circle.fill", 24).foregroundStyle(on ? Color.pink : Color(hex: 0x5a5a60)).frame(width: 40, height: 44)
                            }
                            .padding(.vertical, 6).contentShape(Rectangle())
                        }
                        .buttonStyle(PressStyle()).accessibilityLabel("\(s.title), \(s.artistLine)").accessibilityAddTraits(on ? .isSelected : [])
                    }
                    if !words.isEmpty && shown.isEmpty && (searched == words || failed) {
                        Text(failed ? "The server can’t be reached." : "No songs in your library match that.").font(.q(15)).foregroundStyle(Color.dimText).frame(maxWidth: .infinity).padding(.top, 40)
                    }
                }
                .padding(.horizontal, 20).padding(.top, 10).padding(.bottom, 40)
            }
            .scrollDismissesKeyboard(.immediately).scrollIndicators(.hidden)
        }
        .background(Color.bg.ignoresSafeArea())
        .task { favs = await Api.favouriteSongs(); if favs?.isEmpty != false { typing = true } }
        .task(id: words) {
            guard !words.isEmpty else { found = []; searched = ""; failed = false; return }
            try? await Task.sleep(for: .seconds(0.25))
            if Task.isCancelled { return }
            // the library only: a plain search also goes online, and songs from there aren't on the server to keep in a list
            struct Found: Decodable { var items: [Item]? }
            let r: Found? = try? await Api.get("/JellyUI/Find", ["q": words, "limit": 80])
            if Task.isCancelled { return }
            failed = r == nil; found = (r?.items ?? []).filter { $0.type == "Audio" && !$0.isVirtual }; searched = words
        }
    }
}

// MARK: - Holding something for its menu

/// What is held is lifted on a card of its own: most rows and tiles have no background, and the ones under them showed through.
/// (the view itself is given twice: what a view modifier is handed can't be drawn a second time, and came up empty)
private struct HeldMenu<V: View, M: View>: View {
    let view: V, pad: CGFloat
    @ViewBuilder let menu: () -> M
    @State private var width: CGFloat = 0
    @Environment(Nav.self) private var nav
    @Environment(PlayerModel.self) private var pm
    var body: some View {
        view
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
            .contextMenu { menu() } preview: {
                view.environment(nav).environment(pm).frame(width: width > 0 ? width : nil).padding(pad).background(Color(hex: 0x1c1c20))
            }
    }
}
extension View {
    func heldMenu<M: View>(_ pad: CGFloat = 12, @ViewBuilder _ menu: @escaping () -> M) -> some View { HeldMenu(view: self, pad: pad, menu: menu) }
}
