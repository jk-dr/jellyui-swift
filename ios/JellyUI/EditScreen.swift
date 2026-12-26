import PhotosUI
import SwiftUI

// MARK: - Editing a film, show, episode, album or song (administrators only)

/// What the edit sheet is open on.
struct EditTarget: Identifiable, Hashable { let id: String }

@Observable
final class Editor {
    static let shared = Editor()
    var target: EditTarget?
    /// (a moment later: a sheet asked for while the menu it was chosen from is still closing is dropped)
    func open(_ id: String) { DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { self.target = EditTarget(id: id) } }
}

extension Notification.Name {
    /// details were changed on the server: `object` is the item's id, `userInfo["item"]` its new details (songs and albums)
    static let itemEdited = Notification.Name("itemEdited")
}

extension View {
    /// The songs or albums of a list on screen, replaced in place when one is edited.
    func onEdited(_ change: @escaping (Item) -> Void) -> some View {
        onReceive(NotificationCenter.default.publisher(for: .itemEdited)) { n in if let it = n.userInfo?["item"] as? Item { change(it) } }
    }
}

extension Array where Element == Item {
    mutating func replaceEdited(_ it: Item) { for i in indices where self[i].id == it.id { self[i] = it } }
}

/// One thing that can be changed, and how it sits in the server's own details.
private enum EditField: String, CaseIterable, Identifiable {
    case name, artists, album, albumArtists, number, parent, overview, tagline, year, date, rating, score, status, genres, studios, original, sort
    var id: String { rawValue }

    static func of(_ type: String) -> [[EditField]] {
        switch type {
        case "Movie": [[.name, .overview, .tagline], [.year, .date, .rating, .score], [.genres, .studios], [.original, .sort]]
        case "Series": [[.name, .overview, .tagline], [.year, .date, .rating, .score, .status], [.genres, .studios], [.original, .sort]]
        case "Episode": [[.name, .overview], [.parent, .number], [.date, .rating, .score]]
        case "Audio": [[.name, .artists], [.album, .albumArtists], [.number, .parent, .year], [.genres]]
        case "MusicAlbum": [[.name, .albumArtists], [.year], [.genres], [.sort]]
        default: [[.name, .overview]]
        }
    }

    func label(_ type: String) -> String {
        switch self {
        case .name: "Title"
        case .artists: "Artists"
        case .album: "Album"
        case .albumArtists: "Album artists"
        case .number: type == "Audio" ? "Track" : "Episode"
        case .parent: type == "Audio" ? "Disc" : "Season"
        case .overview: "Description"
        case .tagline: "Tagline"
        case .year: "Year"
        case .date: type == "Episode" ? "Air date" : "Release date"
        case .rating: "Age rating"
        case .score: "Score"
        case .status: "Status"
        case .genres: "Genres"
        case .studios: "Studios"
        case .original: "Original title"
        case .sort: "Sort title"
        }
    }

    var key: String {
        switch self {
        case .name: "Name"; case .artists: "ArtistItems"; case .album: "Album"; case .albumArtists: "AlbumArtists"
        case .number: "IndexNumber"; case .parent: "ParentIndexNumber"; case .overview: "Overview"; case .tagline: "Taglines"
        case .year: "ProductionYear"; case .date: "PremiereDate"; case .rating: "OfficialRating"; case .score: "CommunityRating"
        case .status: "Status"; case .genres: "Genres"; case .studios: "Studios"; case .original: "OriginalTitle"; case .sort: "ForcedSortName"
        }
    }

    var isList: Bool { [.artists, .albumArtists, .genres, .studios].contains(self) }
    var isLong: Bool { self == .overview }
    /// the server's own name for a detail it can be told to leave alone when it looks titles up again
    var lock: String? {
        switch self { case .name: "Name"; case .overview: "Overview"; case .genres: "Genres"; case .studios: "Studios"; case .rating: "OfficialRating"; default: nil }
    }

    func read(_ d: [String: Any]) -> String {
        switch self {
        case .number, .parent, .year: (d[key] as? NSNumber).map { String($0.intValue) } ?? ""
        case .score: (d[key] as? NSNumber).map { String(format: "%.1f", $0.doubleValue) } ?? ""
        case .date: (d[key] as? String).map { String($0.prefix(10)) } ?? ""
        case .tagline: (d[key] as? [String])?.first ?? ""
        default: d[key] as? String ?? ""
        }
    }
    func readList(_ d: [String: Any]) -> [String] {
        self == .genres ? d[key] as? [String] ?? [] : (d[key] as? [[String: Any]] ?? []).compactMap { $0["Name"] as? String }
    }

    /// what is wrong with a typed value, if anything
    func problem(_ s: String, _ type: String) -> String? {
        if self == .name { return s.isEmpty ? "The title can't be empty." : nil }
        if s.isEmpty { return nil }
        switch self {
        case .number, .parent: return Int(s).map { (0...100_000).contains($0) } == true ? nil : "\(label(type)) must be a number."
        case .year: return Int(s).map { (1000...9999).contains($0) } == true ? nil : "The year needs four digits."
        case .score: return Self.score(s).map { (0...10).contains($0) } == true ? nil : "The score goes from 0 to 10."
        default: return nil
        }
    }
    private static func score(_ s: String) -> Double? { Double(s.replacingOccurrences(of: ",", with: ".")) }

    func write(_ s: String, to d: inout [String: Any]) {
        if s.isEmpty { d[key] = self == .tagline ? [String]() as Any : NSNull(); return }
        switch self {
        case .number, .parent, .year: d[key] = Int(s)
        case .score: d[key] = Self.score(s)
        case .date: d[key] = s + "T00:00:00.0000000Z"
        case .tagline: d[key] = [s] + ((d[key] as? [String])?.dropFirst() ?? [])
        default: d[key] = s
        }
    }
    func write(_ l: [String], to d: inout [String: Any]) {
        if self == .genres { d[key] = l; return }
        // the ones already there keep their own ids
        let old = d[key] as? [[String: Any]] ?? []
        d[key] = l.map { n in old.first { $0["Name"] as? String == n } ?? ["Name": n] }
        // (the same names are also sent as plain text)
        if self == .artists { d["Artists"] = l }
        if self == .albumArtists { d["AlbumArtist"] = l.first.map { $0 as Any } ?? NSNull() }
    }
}

private struct FoundPicture: Identifiable, Hashable {
    var url: String, thumb: String, by: String
    var id: String { url }
}

enum EditApi {
    /// The item's full details as the server has them now: never a copy kept on the phone, which would put old details back.
    static func full(_ id: String) async throws -> [String: Any] {
        let d = try await send("/Items/\(id)", query: ["userId": Api.uid], method: "GET")
        guard let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any], o["Id"] != nil else { throw ApiError(status: 0, message: "The server gave an unexpected answer") }
        return o
    }
    static func save(_ id: String, _ o: [String: Any]) async throws {
        _ = try await send("/Items/\(id)", method: "POST", body: JSONSerialization.data(withJSONObject: o), type: "application/json")
    }
    static func upload(_ id: String, jpeg: Data) async throws {
        _ = try await send("/Items/\(id)/Images/Primary", method: "POST", body: jpeg.base64EncodedData(), type: "image/jpeg")
    }
    /// A playlist's picture, by whoever may edit the playlist. (Jellyfin itself takes pictures from administrators only: Monarth's own
    /// way first, Jellyfin's where the server doesn't have it)
    static func uploadPlaylist(_ id: String, jpeg: Data) async throws {
        do { _ = try await send("/Monarth/PlaylistCover/\(id)/Image", method: "POST", body: jpeg, type: "image/jpeg") }
        catch let e as ApiError where e.status == 404 || e.status == 405 { try await upload(id, jpeg: jpeg) }
    }
    static func use(_ id: String, picture: String) async throws {
        _ = try await send("/Items/\(id)/RemoteImages/Download", query: ["type": "Primary", "imageUrl": picture], method: "POST")
    }
    fileprivate static func pictures(_ id: String) async throws -> [FoundPicture] {
        let d = try await send("/Items/\(id)/RemoteImages", query: ["type": "Primary", "limit": 40], method: "GET")
        let l = ((try? JSONSerialization.jsonObject(with: d)) as? [String: Any])?["Images"] as? [[String: Any]] ?? []
        var seen = Set<String>()
        return l.compactMap { i in
            guard let u = i["Url"] as? String, u.hasPrefix("http"), seen.insert(u).inserted else { return nil }
            return FoundPicture(url: u, thumb: i["ThumbnailUrl"] as? String ?? u, by: i["ProviderName"] as? String ?? "")
        }
    }

    private static func send(_ path: String, query: [String: Any?] = [:], method: String, body: Data? = nil, type: String? = nil) async throws -> Data {
        guard let u = Api.url(path, query) else { throw ApiError(status: 0, message: "Bad address") }
        var r = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 60)
        r.httpMethod = method
        r.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        if let type { r.setValue(type, forHTTPHeaderField: "Content-Type") }
        r.httpBody = body
        let d: Data, resp: URLResponse
        do { (d, resp) = try await Api.session.data(for: r) } catch is CancellationError { throw CancellationError() } catch {
            throw ApiError(status: 0, message: "Can't reach the server. Nothing was changed by this step.")
        }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if code == 401 || code == 403 { throw ApiError(status: code, message: "This account isn't allowed to edit the library.") }
        if code == 404 { throw ApiError(status: code, message: "This isn't in the library any more.") }
        guard (200..<300).contains(code) else { throw ApiError(status: code, message: "The server couldn't do that (error \(code)). What you typed is still here.") }
        return d
    }
}

struct EditScreen: View {
    let id: String
    @Environment(\.dismiss) private var dismiss
    @State private var orig: [String: Any]?
    @State private var text: [EditField: String] = [:]
    @State private var lists: [EditField: [String]] = [:]
    @State private var typed: [EditField: String] = [:] // a name typed in a list's box but not added yet: Save adds it
    @State private var locked = false
    @State private var error = ""
    @State private var busy = false
    @State private var discard = false
    // the picture: chosen here, sent with Save
    @State private var photo: PhotosPickerItem?
    @State private var newPhoto: UIImage?
    @State private var newRemote: FoundPicture?
    @State private var picking = false
    @State private var finding = false

    private var type: String { orig?["Type"] as? String ?? "" }
    private var kind: String {
        switch type { case "Movie": "film"; case "Series": "show"; case "Episode": "episode"; case "Audio": "song"; case "MusicAlbum": "album"; default: "details" }
    }
    private func names(_ f: EditField) -> [String] { Self.adding(typed[f] ?? "", to: lists[f] ?? []) }
    static func adding(_ s: String, to l: [String]) -> [String] {
        let n = s.trimmingCharacters(in: .whitespacesAndNewlines)
        return n.isEmpty || l.contains { $0.caseInsensitiveCompare(n) == .orderedSame } ? l : l + [n]
    }
    private var fields: [EditField] { EditField.of(type).flatMap { $0 } }
    private func clean(_ f: EditField) -> String { (text[f] ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
    private var changed: [EditField] {
        guard let o = orig else { return [] }
        return fields.filter { $0.isList ? names($0) != $0.readList(o) : clean($0) != $0.read(o).trimmingCharacters(in: .whitespacesAndNewlines) }
    }
    private var lockChanged: Bool { orig.map { ($0["LockData"] as? Bool ?? false) != locked } ?? false }
    private var pictureChanged: Bool { newPhoto != nil || newRemote != nil }
    private var dirty: Bool { !changed.isEmpty || lockChanged || pictureChanged }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Button("Cancel") { if dirty { discard = true } else { dismiss() } }.font(.q(16)).foregroundStyle(Color.midText).disabled(busy)
                Spacer()
                Button { Task { await save() } } label: {
                    ZStack {
                        Text("Save").font(.qb(16)).foregroundStyle(Color.bg).opacity(busy ? 0 : 1)
                        if busy { ProgressView().tint(Color.bg) }
                    }
                    .padding(.horizontal, 20).frame(height: 38).background(Color.pink, in: Capsule())
                }
                .buttonStyle(PressStyle()).disabled(!dirty || busy).opacity(dirty ? 1 : 0.4)
            }
            .overlay { Text(orig == nil ? "Edit" : "Edit \(kind)").font(.qb(18)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.5) }
            .padding(.horizontal, 20).padding(.top, 18).padding(.bottom, 12).zIndex(1)

            if !error.isEmpty {
                Text(error).font(.q(14)).foregroundStyle(Color.danger).frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 24).padding(.bottom, 10).transition(.opacity)
            }
            if orig != nil {
                ScrollView(showsIndicators: false) {
                    VStack(spacing: 22) {
                        picture
                        ForEach(Array(EditField.of(type).enumerated()), id: \.offset) { _, g in group(g) }
                        VStack(alignment: .leading, spacing: 8) {
                            Toggle(isOn: $locked) { Text("Lock this \(kind)").font(.q(16)).foregroundStyle(Color(hex: 0xececec)) }
                                .tint(Color(hex: 0xE07F8B)).padding(.horizontal, 16).frame(height: 54).modifier(EditCard())
                            Text("Your changes to the title, description, genres, studios and age rating are kept when the server looks things up again. Lock it to keep everything else too.")
                                .font(.q(13)).foregroundStyle(Color.dimText).padding(.horizontal, 16)
                        }
                    }
                    .padding(.horizontal, 20).padding(.top, 6).padding(.bottom, 60)
                }
                .scrollDismissesKeyboard(.interactively)
                .disabled(busy)
            } else if error.isEmpty {
                VStack(spacing: 16) { Skeleton(width: 120, height: 160, radius: 12); ForEach(0..<4, id: \.self) { _ in Skeleton(height: 54, radius: 16) } }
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
                if let d = try? await p.loadTransferable(type: Data.self), let i = await Self.shrink(d) { newPhoto = i; newRemote = nil }
                else { error = "That photo couldn't be opened." }
                photo = nil
            }
        }
        .sheet(isPresented: $finding) { FindPicture(id: id, shape: square ? 1 : type == "Episode" ? 16 / 9 : 2 / 3) { newRemote = $0; newPhoto = nil; finding = false } }
        .alert("Discard your changes?", isPresented: $discard) {
            Button("Keep editing", role: .cancel) {}
            Button("Discard", role: .destructive) { dismiss() }
        }
    }

    // MARK: the picture

    private var square: Bool { type == "Audio" || type == "MusicAlbum" }

    private var picture: some View {
        let w: CGFloat = square ? 150 : type == "Episode" ? 220 : 120, h: CGFloat = square ? 150 : type == "Episode" ? 124 : 180
        return VStack(spacing: 12) {
            ZStack {
                Color(hex: 0x18181c)
                if let i = newPhoto { Image(uiImage: i).resizable().scaledToFill() }
                else if let r = newRemote { Pic_(URL(string: r.thumb), radius: 0) }
                else if let u = current { Pic_(u, radius: 0) }
                else { Sym("photo", 30).foregroundStyle(Color.dimText) }
            }
            .frame(width: w, height: h).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous)).allowsHitTesting(false)
            Menu {
                Button { picking = true } label: { Label("Choose from Photos", sym: "photo.on.rectangle") }
                Button { finding = true } label: { Label("Find one online", sym: "magnifyingglass") }
                if pictureChanged { Button { newPhoto = nil; newRemote = nil } label: { Label("Keep the old one", sym: "arrow.uturn.backward") } }
            } label: {
                Text("Change picture").font(.q(15)).foregroundStyle(Color.pink).padding(.horizontal, 18).frame(height: 38).background(Color.surfaceHi, in: Capsule())
            }
        }
        .frame(maxWidth: .infinity)
    }

    private var current: URL? {
        guard let t = (orig?["ImageTags"] as? [String: Any])?["Primary"] as? String else {
            // a song with no picture of its own shows its album's
            guard type == "Audio", let a = orig?["AlbumId"] as? String, let t = orig?["AlbumPrimaryImageTag"] as? String else { return nil }
            return Api.url("/Items/\(a)/Images/Primary", ["maxHeight": 540, "quality": 85, "tag": t])
        }
        return Api.url("/Items/\(id)/Images/Primary", ["maxHeight": 540, "quality": 85, "tag": t])
    }

    /// at most 2000 points on its longer side: a photo straight from the camera is far larger than any screen shows
    nonisolated static func shrink(_ d: Data) async -> UIImage? {
        guard let i = UIImage(data: d) else { return nil }
        let k = min(1, 2000 / max(i.size.width, i.size.height, 1))
        let s = CGSize(width: max(1, i.size.width * k), height: max(1, i.size.height * k))
        let f = UIGraphicsImageRendererFormat(); f.scale = 1; f.opaque = true
        return UIGraphicsImageRenderer(size: s, format: f).image { _ in i.draw(in: CGRect(origin: .zero, size: s)) }
    }

    // MARK: the fields

    private func group(_ g: [EditField]) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(g.enumerated()), id: \.element) { i, f in
                if i > 0 { Rectangle().fill(Color.white.opacity(0.08)).frame(height: 0.5).padding(.leading, 16) }
                field(f)
            }
        }
        .modifier(EditCard())
    }

    @ViewBuilder private func field(_ f: EditField) -> some View {
        let t = Binding(get: { text[f] ?? "" }, set: { text[f] = $0 })
        if f.isList {
            NameList(label: f.label(type), names: Binding(get: { lists[f] ?? [] }, set: { lists[f] = $0 }), new: Binding(get: { typed[f] ?? "" }, set: { typed[f] = $0 }))
        } else if f == .status {
            HStack {
                label(f)
                Spacer()
                Menu {
                    Picker("Status", selection: t) { Text("Not set").tag(""); Text("Continuing").tag("Continuing"); Text("Ended").tag("Ended"); Text("Unreleased").tag("Unreleased") }
                } label: { value(clean(f).isEmpty ? "Not set" : clean(f)) }
            }
            .padding(.horizontal, 16).frame(height: 54)
        } else if f == .date {
            HStack {
                label(f)
                Spacer()
                if let d = Self.day.date(from: clean(f)) {
                    DatePicker("", selection: Binding(get: { d }, set: { text[f] = Self.day.string(from: $0) }), displayedComponents: .date)
                        .labelsHidden().tint(Color.pink).environment(\.timeZone, TimeZone(identifier: "UTC")!)
                    Button { text[f] = "" } label: { Sym("xmark.circle.fill", 17).foregroundStyle(Color.dimText).frame(width: 34, height: 44) }.accessibilityLabel("Clear the date")
                } else {
                    Button { text[f] = Self.day.string(from: Date()) } label: { value("Add") }
                }
            }
            .padding(.horizontal, 16).frame(height: 54)
        } else if f.isLong || f == .tagline || f == .name || f == .original || f == .sort || f == .album {
            // words: the label over the text, which grows as it needs to
            VStack(alignment: .leading, spacing: 5) {
                Text(f.label(type)).font(.q(13)).foregroundStyle(Color.dimText)
                TextField("", text: t, prompt: Text("None").foregroundStyle(Color(hex: 0x5a5a60)), axis: .vertical)
                    .font(.q(16)).foregroundStyle(Color(hex: 0xececec)).lineLimit(f.isLong ? 3...14 : 1...4).accessibilityLabel(f.label(type))
            }
            .padding(.horizontal, 16).padding(.vertical, 11).frame(maxWidth: .infinity, alignment: .leading)
        } else {
            HStack {
                label(f)
                TextField("", text: t, prompt: Text("None").foregroundStyle(Color(hex: 0x5a5a60)))
                    .font(.q(16)).foregroundStyle(Color.pink).multilineTextAlignment(.trailing).accessibilityLabel(f.label(type))
                    .keyboardType(f == .score ? .decimalPad : f == .rating ? .default : .numberPad)
                    .textInputAutocapitalization(f == .rating ? .characters : .never).autocorrectionDisabled()
            }
            .padding(.horizontal, 16).frame(height: 54)
        }
    }

    private func label(_ f: EditField) -> some View { Text(f.label(type)).font(.q(16)).foregroundStyle(Color(hex: 0xececec)).fixedSize() }
    private func value(_ s: String) -> some View { Text(s).font(.q(16)).foregroundStyle(Color.pink).frame(height: 44).contentShape(Rectangle()) }

    /// the server's dates are days in UTC
    private static let day: DateFormatter = {
        let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd"; f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC"); return f
    }()

    // MARK: loading and saving

    private func load() async {
        error = ""
        do {
            let o = try await EditApi.full(id)
            fill(o)
        } catch { self.error = error.localizedDescription }
    }

    private func fill(_ o: [String: Any]) {
        orig = o
        text = [:]; lists = [:]; typed = [:]
        for f in EditField.of(o["Type"] as? String ?? "").flatMap({ $0 }) { if f.isList { lists[f] = f.readList(o) } else { text[f] = f.read(o) } }
        locked = o["LockData"] as? Bool ?? false
    }

    private func save() async {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        for f in changed where !f.isList { if let p = f.problem(clean(f), type) { withAnimation { error = p }; return } }
        busy = true; error = ""
        defer { busy = false }
        do {
            if !changed.isEmpty || lockChanged {
                // onto the details as they are this moment, and only what was changed here
                var o = try await EditApi.full(id)
                var keep = o["LockedFields"] as? [String] ?? []
                for f in changed {
                    if f.isList { f.write(names(f), to: &o) } else { f.write(clean(f), to: &o) }
                    if let l = f.lock, !keep.contains(l) { keep.append(l) }
                }
                o["LockedFields"] = keep
                o["LockData"] = locked
                try await EditApi.save(id, o)
                for f in fields where f.isList { lists[f] = names(f); typed[f] = nil }
                orig = o // saved: if the picture fails now, trying again only sends the picture
            }
            let pictured = pictureChanged
            if let i = newPhoto {
                guard let j = i.jpegData(compressionQuality: 0.9) else { throw ApiError(status: 0, message: "That photo couldn't be read.") }
                try await EditApi.upload(id, jpeg: j)
            } else if let r = newRemote { try await EditApi.use(id, picture: r.url) }
            newPhoto = nil; newRemote = nil
            await Self.spread(id, type, pictured: pictured)
            dismiss()
        } catch { withAnimation { self.error = error.localizedDescription } }
    }

    /// Everything on screen that shows the item takes on its new details.
    private static func spread(_ id: String, _ type: String, pictured: Bool) async {
        Mem.clear() // pages kept in memory would show the old ones
        var info: [String: Any] = [:]
        if type == "Audio" || type == "MusicAlbum", let it = await Api.freshSong(id) {
            info["item"] = it
            if type == "Audio" { PlayerModel.shared.applyFresh([it], newPicture: pictured) }
        }
        NotificationCenter.default.post(name: .itemEdited, object: id, userInfo: info)
    }
}

struct EditCard: ViewModifier {
    func body(content: Content) -> some View {
        content.background(Color(hex: 0x161618), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(Color.white.opacity(0.08), lineWidth: 0.5))
    }
}

/// A list of names (genres, artists, studios): each with a cross to take it off, and a box to add one.
private struct NameList: View {
    let label: String
    @Binding var names: [String]
    @Binding var new: String
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(label).font(.q(13)).foregroundStyle(Color.dimText)
            if !names.isEmpty {
                WrapLeading(spacing: 8, line: 8) {
                    ForEach(names, id: \.self) { n in
                        Button { withAnimation(.easeOut(duration: 0.2)) { names.removeAll { $0 == n } } } label: {
                            HStack(spacing: 7) {
                                Text(n).font(.q(14)).foregroundStyle(Color(hex: 0xececec)).lineLimit(1)
                                Sym("xmark", 10).foregroundStyle(Color.dimText)
                            }
                            .padding(.horizontal, 13).frame(height: 34).background(Color.surfaceHi, in: Capsule())
                        }
                        .buttonStyle(PressStyle()).accessibilityLabel("Remove \(n)")
                    }
                }
            }
            HStack {
                TextField("", text: $new, prompt: Text("Add…").foregroundStyle(Color(hex: 0x5a5a60))).font(.q(16)).foregroundStyle(Color.pink)
                    .submitLabel(.done).onSubmit(add).accessibilityLabel("Add to \(label.lowercased())")
                if !new.trimmingCharacters(in: .whitespaces).isEmpty {
                    Button(action: add) { Sym("plus.circle.fill", 22).foregroundStyle(Color.pink).frame(width: 40, height: 34) }.accessibilityLabel("Add")
                }
            }
            .frame(height: 34)
        }
        .padding(.horizontal, 16).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading)
    }
    private func add() {
        let l = EditScreen.adding(new, to: names)
        new = ""
        withAnimation(.easeOut(duration: 0.2)) { names = l }
    }
}

/// The pictures the server can find for this title.
private struct FindPicture: View {
    let id: String
    let shape: CGFloat
    var pick: (FoundPicture) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var found: [FoundPicture]?
    @State private var error = ""
    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("Choose a picture").font(.qb(20)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.5)
                Spacer()
                Button("Cancel") { dismiss() }.font(.q(16)).foregroundStyle(Color.midText)
            }
            .padding(20)
            ScrollView {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: shape > 1 ? 2 : 3), spacing: 10) {
                    if let f = found {
                        ForEach(f) { p in
                            Button { pick(p) } label: { Color(hex: 0x18181c).aspectRatio(shape, contentMode: .fit).overlay { Pic_(URL(string: p.thumb), radius: 0) }
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous)) }
                                .buttonStyle(PressStyle()).accessibilityLabel("Picture from \(p.by)")
                        }
                    } else if error.isEmpty { ForEach(0..<9, id: \.self) { _ in Color(hex: 0x18181c).aspectRatio(shape, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: 10)) } }
                }
                .padding(.horizontal, 20)
                if !error.isEmpty { Text(error).font(.q(15)).foregroundStyle(Color.dimText).padding(.top, 40) }
                else if found?.isEmpty == true { Text("The server found no pictures for this.").font(.q(15)).foregroundStyle(Color.dimText).padding(.top, 40) }
            }
        }
        .background(Color.bg.ignoresSafeArea())
        .task { do { found = try await EditApi.pictures(id) } catch { self.error = error.localizedDescription } }
    }
}
