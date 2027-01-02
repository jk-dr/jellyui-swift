import Foundation
import SwiftUI
import UIKit

// MARK: - Theme (the web's colours)

enum Theme {
    static let bg = Color(red: 12 / 255, green: 12 / 255, blue: 14 / 255)
    static let surface = Color(red: 24 / 255, green: 24 / 255, blue: 24 / 255)
    static let surfaceHi = Color(red: 29 / 255, green: 29 / 255, blue: 32 / 255)
    static let text = Color(red: 248 / 255, green: 204 / 255, blue: 204 / 255) // the web's pink
    static let mid = Color(red: 186 / 255, green: 186 / 255, blue: 186 / 255)
    static let dim = Color(red: 134 / 255, green: 134 / 255, blue: 134 / 255)
    static let accent = Color(red: 248 / 255, green: 204 / 255, blue: 204 / 255)
    static let onAccent = Color(red: 12 / 255, green: 12 / 255, blue: 14 / 255)
}

// MARK: - Session

@Observable
final class Session {
    static let shared = Session()

    var server: String = UserDefaults.standard.string(forKey: "server") ?? "" {
        didSet { UserDefaults.standard.set(server, forKey: "server") }
    }
    var token: String? = UserDefaults.standard.string(forKey: "token") {
        didSet { UserDefaults.standard.set(token, forKey: "token") }
    }
    var userId: String? = UserDefaults.standard.string(forKey: "userId") {
        didSet { UserDefaults.standard.set(userId, forKey: "userId") }
    }
    var userName: String = UserDefaults.standard.string(forKey: "userName") ?? "" {
        didSet { UserDefaults.standard.set(userName, forKey: "userName") }
    }

    @ObservationIgnored let deviceId: String

    var isSignedIn: Bool { token != nil && userId != nil && !server.isEmpty }

    init() {
        if let d = UserDefaults.standard.string(forKey: "deviceId") {
            deviceId = d
        } else {
            let d = "jellyui-swift-" + UUID().uuidString.lowercased()
            UserDefaults.standard.set(d, forKey: "deviceId")
            deviceId = d
        }
    }

    func authHeader(withToken: Bool = true) -> String {
        var h = "MediaBrowser Client=\"Monarth\", Device=\"iPhone\", DeviceId=\"\(deviceId)\", Version=\"1.0.0\""
        if withToken, let t = token { h += ", Token=\"\(t)\"" }
        return h
    }

    func signOut() {
        UserDefaults.standard.removeObject(forKey: "nav.other") // (the next account has libraries of its own)
        token = nil
        userId = nil
    }

    /// "192.168.1.5:8096" -> "https://192.168.1.5:8096" (an address typed without http:// or https:// is tried as https first;
    /// see `candidates`)
    static func normalise(_ input: String) -> String { candidates(input).first ?? "" }

    /// The addresses to try, in order: the one typed when it names http or https, else https and then http.
    static func candidates(_ input: String) -> [String] {
        var s = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.isEmpty { return [] }
        while s.hasSuffix("/") { s.removeLast() }
        let l = s.lowercased()
        if l.hasPrefix("http://") || l.hasPrefix("https://") { return [s] }
        return ["https://" + s, "http://" + s]
    }
}

// MARK: - Models

struct UserData: Codable, Hashable {
    var isFavorite: Bool?
    var played: Bool?
    var playbackPositionTicks: Int64?
    var playedPercentage: Double?
    var lastPlayedDate: String?
}

struct Person: Codable, Hashable {
    var id: String
    var name: String?
    var role: String?
    var type: String?
    var primaryImageTag: String?
}

struct Trailer: Codable, Hashable { var url: String? }
struct ChapterInfo: Codable, Hashable { var name: String?; var startPositionTicks: Int64? }
/// one size of an item's scrubbing pictures: sheets of tileWidth x tileHeight stills, one still every `interval` ms
struct TrickInfo: Codable, Hashable { var width: Int?; var height: Int?; var tileWidth: Int?; var tileHeight: Int?; var thumbnailCount: Int?; var interval: Int? }
/// an artist of a song, with the id of their page
struct ArtistRef: Codable, Hashable { var name: String?; var id: String? }
struct SourceStub: Codable, Hashable { var id: String? }

struct Item: Codable, Identifiable, Hashable {
    var id: String
    /// the app's own: a picture to show instead of the server's (a Discover song's catalogue cover; the server's is a video still
    /// until it files the song). Kept in the saved queue; never sent by the server.
    var cover: String?
    /// the app's own, in the queue only: which guest's request it came from (see Invite.tag)
    var guest: String?
    /// the app's own, in the queue only: its key while listening together (see Together)
    var tk: String?
    var name: String?
    var type: String?
    var mediaType: String?
    var collectionType: String?
    var productionYear: Int?
    var runTimeTicks: Int64?
    var overview: String?
    var genres: [String]?
    var communityRating: Double?
    var officialRating: String?
    var imageTags: [String: String]?
    var backdropImageTags: [String]?
    var albumId: String?
    var album: String?
    var albumArtist: String?
    var albumPrimaryImageTag: String?
    var artists: [String]?
    var artistItems: [ArtistRef]?
    var seriesId: String?
    var seriesName: String?
    var seriesPrimaryImageTag: String?
    var seasonId: String?
    var parentIndexNumber: Int?
    var indexNumber: Int?
    var childCount: Int?
    var userData: UserData?
    var parentBackdropItemId: String?
    var parentBackdropImageTags: [String]?
    var primaryImageTag: String?
    var itemId: String?
    var playlistItemId: String? // its place in the playlist it was read from
    var people: [Person]?
    var chapters: [ChapterInfo]?
    var trickplay: [String: [String: TrickInfo]]? // by file, then by width
    var providerIds: [String: String]?
    var canDelete: Bool?
    var remoteTrailers: [Trailer]?
    var mediaSources: [SourceStub]?
    var number: String?
    var primaryImageAspectRatio: Double?
    var currentProgram: Program?
    var premiereDate: String?
    var dateCreated: String?
    var path: String?
    /// a library song: whether there are lyrics to show now (see LyricsKnown). Not there on online songs.
    var hasLyrics: Bool?
    /// how often the world has played a song, ready to show ("259M plays"); only on an artist's top songs
    var playsText: String?

    var seconds: Double { Double(runTimeTicks ?? 0) / 10_000_000 }
    var title: String { name ?? "" }
    var isFavourite: Bool { userData?.isFavorite ?? false }
    var artistLine: String {
        if let a = artists, !a.isEmpty { return a.joined(separator: ", ") }
        return albumArtist ?? ""
    }
}

struct Program: Codable, Hashable {
    var name: String?
    var startDate: String?
    var endDate: String?
}

struct ItemsResult: Codable {
    var items: [Item]
    var totalRecordCount: Int?
}

/// Key decoding: the server's "RunTimeTicks" becomes "runTimeTicks".
private struct AnyKey: CodingKey {
    var stringValue: String
    var intValue: Int? { nil }
    init?(stringValue: String) { self.stringValue = stringValue }
    init?(intValue: Int) { return nil }
}

let jellyDecoder: JSONDecoder = {
    let d = JSONDecoder()
    d.keyDecodingStrategy = .custom { keys in
        let k = keys.last!.stringValue
        // only server keys start with a capital; the plugin's lyric keys (t, e, w, text) are already lower case
        guard let first = k.first, first.isUppercase else { return AnyKey(stringValue: k)! }
        return AnyKey(stringValue: first.lowercased() + k.dropFirst())!
    }
    return d
}()

// MARK: - API

struct ApiError: LocalizedError {
    var status: Int
    var message: String
    var errorDescription: String? { message }
}

enum Api {
    static let session: URLSession = {
        let c = URLSessionConfiguration.default
        // small: the answers and pictures are kept by the app itself (Disk), so a big cache here held everything twice
        c.urlCache = URLCache(memoryCapacity: 8_000_000, diskCapacity: 40_000_000)
        c.requestCachePolicy = .useProtocolCachePolicy
        c.timeoutIntervalForRequest = 30
        return URLSession(configuration: c)
    }()

    /// for pictures: nothing kept by the system, they are saved in Disk.pics
    static let pictures: URLSession = {
        let c = URLSessionConfiguration.default
        c.urlCache = nil
        c.timeoutIntervalForRequest = 30
        return URLSession(configuration: c)
    }()

    static func url(_ path: String, _ query: [String: Any?] = [:]) -> URL? {
        guard var c = URLComponents(string: Session.shared.server + path) else { return nil }
        var list = c.queryItems ?? []
        for k in query.keys.sorted() {
            guard let v = query[k] ?? nil else { continue }
            let text = "\(v)"
            if text.isEmpty { continue }
            list.append(URLQueryItem(name: k, value: text))
        }
        if !list.isEmpty { c.queryItems = list }
        // URLComponents leaves "+" alone in values: encode it so a title or a list is read back correctly
        if let q = c.percentEncodedQuery { c.percentEncodedQuery = q.replacingOccurrences(of: "+", with: "%2B") }
        return c.url
    }

    /// A URL that carries the token, for pictures and streams (they cannot send headers).
    static func keyed(_ path: String, _ query: [String: Any?] = [:]) -> URL? {
        var q = query
        if let t = Session.shared.token { q["api_key"] = t }
        return url(path, q)
    }

    static func request(_ path: String, query: [String: Any?] = [:], method: String = "GET", body: Any? = nil, quiet: Bool = false, live: Bool = false, keep: Bool = true) async throws -> Data {
        guard let u = url(path, query) else { throw ApiError(status: 0, message: "Bad address") }
        var r = URLRequest(url: u)
        r.httpMethod = method
        r.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            r.httpBody = try JSONSerialization.data(withJSONObject: body)
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let data: Data, resp: URLResponse
        do { (data, resp) = try await session.data(for: r) } catch {
            Net.requestFailed(error)
            // no connection: what the server said last time (saved below), if there is one ("live": only an answer from now will do)
            if method == "GET", !live, let saved = Disk.read(Disk.answers, u) { return saved }
            throw error
        }
        Net.requestWorked()
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if method == "GET", keep, (200..<300).contains(code), data.count < 4_000_000 { Disk.write(Disk.answers, u, data) }
        if code == 401 && !quiet {
            await MainActor.run { Session.shared.signOut() }
        }
        guard (200..<300).contains(code) else {
            // Monarth's own admin endpoints say what was wrong
            let why = path.hasPrefix("/JellyUI/Admin/") || path.hasPrefix("/Monarth/Invite") || path.hasPrefix("/Monarth/Together") ? ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["error"] as? String : nil
            throw ApiError(status: code, message: why ?? "Server error (\(code))")
        }
        return data
    }

    static func get<T: Decodable>(_ path: String, _ query: [String: Any?] = [:], quiet: Bool = false, live: Bool = false) async throws -> T {
        let d = try await request(path, query: fields(path, query), quiet: quiet, live: live)
        return try jellyDecoder.decode(T.self, from: d)
    }

    /// item lists also say whether this account may delete each item (the song menu's "Delete from storage" needs it)
    private static func fields(_ path: String, _ query: [String: Any?]) -> [String: Any?] {
        var query = query
        if path.hasSuffix("/Items") {
            let f = (query["Fields"] ?? nil) as? String ?? ""
            if !f.contains("CanDelete") { query["Fields"] = f.isEmpty ? "CanDelete" : f + ",CanDelete" }
        }
        return query
    }

    /// What the server answered last time to the same GET, read from the phone at once (nil if never asked): a page shows this
    /// while it asks again, so it opens filled in.
    static func saved<T: Decodable>(_ path: String, _ query: [String: Any?] = [:]) -> T? {
        guard let u = url(path, fields(path, query)), let d = Disk.read(Disk.answers, u) else { return nil }
        return try? jellyDecoder.decode(T.self, from: d)
    }

    // sign in

    struct Public: Decodable { var serverName: String }

    static func probe(_ base: String) async throws -> String { try await locate(base).name }

    /// Checks a server address and gives its name and the address it really answers on: a server that redirects (http to
    /// https, or to another path) is signed in to at the address it ends up on, because a sign-in sent to the old one is
    /// redirected as a GET and fails.
    static func locate(_ base: String, timeout: TimeInterval = 15) async throws -> (name: String, base: String) {
        guard let u = URL(string: base + "/System/Info/Public"), u.host != nil else { throw ApiError(status: 0, message: "That address isn't valid.") }
        do {
            let (d, r) = try await URLSession.shared.data(for: URLRequest(url: u, timeoutInterval: timeout))
            if let c = (r as? HTTPURLResponse)?.statusCode, c != 200 { throw ApiError(status: c, message: "That address answered with an error (\(c)).") }
            let p = try jellyDecoder.decode(Public.self, from: d)
            var final = base
            if let f = r.url?.absoluteString, f.lowercased().hasSuffix("/system/info/public") {
                final = String(f.dropLast("/System/Info/Public".count))
                while final.hasSuffix("/") { final.removeLast() }
            }
            return (p.serverName, final)
        } catch let e as ApiError {
            throw e
        } catch is DecodingError {
            throw ApiError(status: 0, message: "That doesn't look like a compatible server.")
        } catch {
            throw ApiError(status: 0, message: "Can't reach that address. Check it and that you're on the right network.")
        }
    }

    static func login(base: String, name: String, pw: String) async throws {
        guard let u = URL(string: base + "/Users/AuthenticateByName") else { throw ApiError(status: 0, message: "Bad address") }
        var r = URLRequest(url: u)
        r.httpMethod = "POST"
        r.timeoutInterval = 15
        r.setValue(Session.shared.authHeader(withToken: false), forHTTPHeaderField: "Authorization")
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = try JSONSerialization.data(withJSONObject: ["Username": name, "Pw": pw])
        let d: Data, resp: URLResponse
        do { (d, resp) = try await URLSession.shared.data(for: r) } catch { throw ApiError(status: 0, message: "Can't reach the server: check your connection") }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if [400, 401, 403].contains(code) { throw ApiError(status: code, message: "Wrong name or password") }
        // the sign-in was redirected (as a GET): the server wants another address, usually https
        if code == 405 || (300..<400).contains(code) || (resp.url.map { $0 != u } ?? false) {
            throw ApiError(status: code, message: "The server moved this sign-in to another address. Change the server and type it with https://")
        }
        if code == 429 { throw ApiError(status: code, message: "Too many attempts: wait a moment and try again") }
        guard code == 200 else { throw ApiError(status: code, message: "Server error (\(code))") }
        guard let o = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              let tok = o["AccessToken"] as? String,
              let user = o["User"] as? [String: Any], let uid = user["Id"] as? String
        else { throw ApiError(status: 0, message: "The server gave an unexpected answer") }
        await MainActor.run {
            let s = Session.shared
            s.server = base
            s.userId = uid
            s.userName = user["Name"] as? String ?? name
            UserDefaults.standard.set(((user["Policy"] as? [String: Any])?["IsAdministrator"] as? Bool) ?? false, forKey: "admin")
            s.token = tok
        }
    }

    // items

    static var uid: String { Session.shared.userId ?? "" }

    static func items(_ q: [String: Any?], live: Bool = false) async throws -> [Item] {
        var q = q
        q["userId"] = uid
        let r: ItemsResult = try await get("/Items", q, live: live)
        return r.items
    }
    static func views() async throws -> [Item] {
        let r: ItemsResult = try await get("/UserViews", ["userId": uid])
        return r.items
    }
    static func resume() async throws -> [Item] {
        let r: ItemsResult = try await get("/UserItems/Resume", ["userId": uid, "Limit": 12, "MediaTypes": "Video", "EnableImageTypes": "Backdrop,Thumb,Primary"])
        return r.items
    }
    static func recent(_ kind: String, limit: Int = 24) async throws -> [Item] {
        try await items(["IncludeItemTypes": kind, "Recursive": true, "SortBy": "DateCreated", "SortOrder": "Descending", "Limit": limit, "EnableImageTypes": "Primary,Backdrop", "ImageTypeLimit": 1])
    }
    static func library(_ kind: String) async throws -> [Item] {
        try await items(["IncludeItemTypes": kind, "Recursive": true, "Fields": "Genres", "SortBy": "SortName", "SortOrder": "Ascending", "Limit": 5000, "EnableImageTypes": "Primary", "ImageTypeLimit": 1])
    }
    /// One item's full details. Not /Users/{id}/Items/{id}: that one always counts every song under an album or artist
    /// (RecursiveItemCount, nothing here reads it), which takes this server 3 to 7 seconds. The list address with the fields
    /// named answers the same in a tenth of a second.
    static let itemFields = "Overview,Genres,People,MediaSources,MediaStreams,Studios,Taglines,ProviderIds,RemoteTrailers,ChildCount,DateCreated,PremiereDate,Chapters,Trickplay,ExternalUrls,CanDelete,AlbumArtist,Path,PrimaryImageAspectRatio"
    static func item(_ id: String, live: Bool = false) async throws -> Item {
        let r: ItemsResult = try await get("/Items", itemQuery(id), live: live)
        guard let it = r.items.first else { throw ApiError(status: 404, message: "Removed from the library") }
        return it
    }
    static func itemQuery(_ id: String) -> [String: Any?] { ["userId": uid, "Ids": id, "Fields": itemFields] }
    /// the details saved from the last time this item was opened (nil if never)
    /// A song's details as the server has them now (asked fresh, for a Discover song the server just filed).
    static func freshSong(_ id: String) async -> Item? {
        let r: ItemsResult? = try? await get("/Items", ["userId": uid, "Ids": id, "Fields": "AlbumArtist,RunTimeTicks,PrimaryImageAspectRatio,Genres", "EnableUserData": true], quiet: true)
        guard let it = r?.items.first, !it.title.isEmpty else { return nil }
        return it
    }

    static func savedItem(_ id: String) -> Item? { (saved("/Items", itemQuery(id)) as ItemsResult?)?.items.first }
    static func children(_ id: String) async throws -> [Item] {
        try await items(["ParentId": id, "SortBy": "ParentIndexNumber,IndexNumber,SortName", "Fields": "RunTimeTicks,AlbumArtist"])
    }
    static func albumSongs(_ albumId: String) async throws -> [Item] {
        try await items(["ParentId": albumId, "IncludeItemTypes": "Audio", "Recursive": true, "SortBy": "ParentIndexNumber,IndexNumber,SortName", "Fields": "RunTimeTicks,AlbumArtist"])
    }
    static func playlistSongs(_ id: String) async throws -> [Item] {
        let r: ItemsResult = try await get("/Playlists/\(id)/Items", ["userId": uid, "Fields": "RunTimeTicks,AlbumArtist"])
        return r.items
    }
    static func seasons(_ showId: String) async throws -> [Item] {
        let r: ItemsResult = try await get("/Shows/\(showId)/Seasons", ["userId": uid])
        return r.items
    }
    static func episodes(_ showId: String, season: String) async throws -> [Item] {
        let r: ItemsResult = try await get("/Shows/\(showId)/Episodes", ["userId": uid, "seasonId": season, "Fields": "Overview,RunTimeTicks"])
        return r.items
    }
    static func search(_ text: String) async throws -> [Item] {
        try await items(["searchTerm": text, "Recursive": true, "Limit": 40, "IncludeItemTypes": "Movie,Series,MusicAlbum,Audio,Playlist,MusicArtist", "EnableImageTypes": "Primary"])
    }
    /// False when it didn't reach the server (the person is told; the caller puts the heart back).
    @discardableResult
    static func setFavourite(_ id: String, _ on: Bool) async -> Bool {
        await saved(on ? "Couldn’t add the favourite" : "Couldn’t remove the favourite") {
            _ = try await request("/Users/\(uid)/FavoriteItems/\(id)", method: on ? "POST" : "DELETE")
        }
    }

    @discardableResult
    static func addToPlaylist(_ pid: String, _ ids: [String]) async -> Bool {
        let ok = await saved("Couldn’t add to the playlist") { try await Playlists.add(pid, ids) }
        if ok { await MainActor.run { Playlists.changed(pid); let to = PlaylistCache.shared.list.first { $0.id == pid }?.title; Toast.shared.say("Added to \(to ?? "the playlist")", "music.note.list", to) } }
        return ok
    }

    /// Runs a change the person made; if it fails they are told, instead of it looking saved.
    private static func saved(_ title: String, _ f: () async throws -> Void) async -> Bool {
        do { try await f(); return true } catch {
            let msg = !Net.shared.online || error is URLError ? "The server can’t be reached. Try again when you’re back online." : ((error as? ApiError)?.message ?? error.localizedDescription)
            await MainActor.run { Confirm.shared.ask(Notice(title: title, message: msg)) }
            return false
        }
    }

    // JellyUI plugin (every call optional)

    struct ItemList: Decodable { var items: [Item]? }
    static func recentAlbums() async -> [Item] {
        if let r = (try? await get("/JellyUI/RecentAlbums", ["limit": 40], quiet: true) as ItemList)?.items, !r.isEmpty { return r }
        return (try? await items(["IncludeItemTypes": "MusicAlbum", "Recursive": true, "SortBy": "DateCreated", "SortOrder": "Descending", "Limit": 40])) ?? []
    }
    static func favouriteSongs() async -> [Item] {
        ((try? await get("/JellyUI/Favourites", quiet: true) as ItemList)?.items) ?? []
    }
    static func forYou() async -> [Item] {
        ((try? await get("/JellyUI/ForYou", quiet: true) as ItemList)?.items) ?? []
    }
    static func playlists() async -> [Item] {
        (try? await items(["IncludeItemTypes": "Playlist", "Recursive": true, "SortBy": "SortName", "Limit": 50, "Fields": "ChildCount"])) ?? []
    }
    static func albums() async -> [Item] {
        (try? await library("MusicAlbum")) ?? []
    }
}

// MARK: - Pictures

extension Item {
    /// The server's ImageTags keys are "Primary", "Thumb"…; look them up whatever case the decoder left them in.
    func imageTag(_ kind: String) -> String? {
        guard let tags = imageTags else { return nil }
        if let t = tags[kind] { return t }
        let low = kind.prefix(1).lowercased() + kind.dropFirst()
        return tags[low] ?? tags.first { $0.key.caseInsensitiveCompare(kind) == .orderedSame }?.value
    }
}

enum Pic {
    private static func img(_ id: String, _ kind: String, h: Int, tag: String?) -> URL? {
        // a small picture (a row's thumbnail) is asked for at a lower quality: a much smaller file, quicker to load
        Api.url("/Items/\(id)/Images/\(kind)", ["maxHeight": h, "quality": h <= 200 ? 70 : 85, "tag": tag])
    }

    static func poster(_ it: Item, h: Int = 450) -> URL? {
        if let c = it.cover, let u = URL(string: c) { return u }
        // a song's own picture first (many singles in an album have their own); the album's when it has none
        if let t = it.imageTag("Primary") { return img(it.id, "Primary", h: h, tag: t) }
        if let t = it.primaryImageTag { return img(it.itemId ?? it.id, "Primary", h: h, tag: t) }
        if let s = it.seriesId, let t = it.seriesPrimaryImageTag { return img(s, "Primary", h: h, tag: t) }
        if let a = it.albumId, let t = it.albumPrimaryImageTag { return img(a, "Primary", h: h, tag: t) }
        if it.type == "Audio" { return img(it.albumId ?? it.id, "Primary", h: h, tag: nil) }
        return nil
    }

    static func backdrop(_ it: Item, h: Int = 720) -> URL? {
        if let t = it.backdropImageTags?.first { return img(it.id, "Backdrop", h: h, tag: t) }
        if let p = it.parentBackdropItemId, let t = it.parentBackdropImageTags?.first { return img(p, "Backdrop", h: h, tag: t) }
        if let t = it.imageTag("Thumb") { return img(it.id, "Thumb", h: h, tag: t) }
        return poster(it, h: h)
    }

    /// a small square thumbnail for rows and lists (the size it is drawn at, at 3x)
    static func thumb(_ it: Item, _ px: Int = 132) -> URL? { square(it, px) }

    static func square(_ it: Item, _ px: Int) -> URL? {
        if let c = it.cover, let u = URL(string: c) { return u } // already square, at one size
        guard let u = poster(it, h: px) else { return nil }
        return URL(string: u.absoluteString + "&fillWidth=\(px)&fillHeight=\(px)")
    }
}

// MARK: - Image cache (memory + the URL cache's disk)

final class ImageStore {
    static let shared = ImageStore()
    private let mem = NSCache<NSURL, UIImage>()
    private var loading: [URL: Task<UIImage?, Never>] = [:]
    private let lock = NSLock()
    private var absent: Set<URL> = []

    /// the server answered, but has no picture there (as opposed to not being reached)
    func isAbsent(_ url: URL) -> Bool { lock.lock(); defer { lock.unlock() }; return absent.contains(url) }
    private func setAbsent(_ url: URL, _ on: Bool) { lock.lock(); if on { absent.insert(url) } else { absent.remove(url) }; lock.unlock() }

    private static let limit = 120 * 1_048_576

    init() {
        mem.totalCostLimit = Self.limit
        let nc = NotificationCenter.default
        // decoded pictures are let go when the phone runs short, and mostly when the app is put away: they come back from Disk
        nc.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: .main) { [mem] _ in
            mem.removeAllObjects()
            DebugLog.log("app", "memory warning")
        }
        nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [mem] _ in mem.totalCostLimit = 30 * 1_048_576 }
        nc.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [mem] _ in mem.totalCostLimit = Self.limit }
    }

    func cached(_ url: URL) -> UIImage? { mem.object(forKey: url as NSURL) }

    func load(_ url: URL) async -> UIImage? {
        if let i = cached(url) { return i }
        return await task(for: url).value
    }

    private func task(for url: URL) -> Task<UIImage?, Never> {
        lock.lock()
        defer { lock.unlock() }
        if let t = loading[url] { return t }
        let t = Task<UIImage?, Never> {
            // the in-flight entry is removed when the load ends, whatever the outcome (the lock is held until it is stored)
            defer { self.finish(url) }
            let raw: UIImage
            if let d = Disk.read(Disk.pics, url), let i = UIImage(data: d) {
                // saved on the phone before: no network needed (and it works offline)
                raw = i
                Disk.touch(Disk.pics, url)
            } else {
                var r = URLRequest(url: url)
                // the sign-in token goes only to the person's own server, never to a picture host elsewhere (Deezer, Apple, TMDB)
                if url.host == URLComponents(string: Session.shared.server)?.host {
                    r.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
                }
                guard let (d, resp) = try? await Api.pictures.data(for: r) else { self.setAbsent(url, false); return nil }
                guard let i = UIImage(data: d) else { self.setAbsent(url, true); return nil }
                self.setAbsent(url, false)
                if ((resp as? HTTPURLResponse)?.statusCode ?? 200) < 300 { Disk.write(Disk.pics, url, d) }
                raw = i
            }
            // decoded here, in the background, so the first draw on screen does not have to
            let i = await raw.byPreparingForDisplay() ?? raw
            self.mem.setObject(i, forKey: url as NSURL, cost: Int(i.size.width * i.size.height * i.scale * i.scale * 4))
            return i
        }
        loading[url] = t
        return t
    }

    private func finish(_ url: URL) {
        lock.lock()
        loading[url] = nil
        lock.unlock()
    }
}

/// A picture that has not loaded yet: the no-network mark with a light sweeping across it.
struct PicRetryMark: View {
    @State private var phase: CGFloat = 0
    var body: some View {
        Image(sym: "wifi.slash").resizable().scaledToFit().foregroundStyle(Color.white.opacity(0.18))
            .overlay {
                GeometryReader { g in
                    LinearGradient(colors: [.white.opacity(0), .white.opacity(0.6), .white.opacity(0)], startPoint: .leading, endPoint: .trailing)
                        .frame(width: g.size.width * 0.6).offset(x: -g.size.width * 0.6 + phase * g.size.width * 1.6)
                }
                .mask(Image(sym: "wifi.slash").resizable().scaledToFit())
            }
            .endless(.linear(duration: 1.4).repeatForever(autoreverses: false)) { phase = $0 ? 1 : 0 }
            .accessibilityLabel("Picture not loaded")
    }
}

struct Pic_: View {
    let url: URL?
    var radius: CGFloat = 8
    var fit: ContentMode = .fill
    /// a smaller copy of the same picture, shown (when it is in memory) until this one is in
    var low: URL?
    /// for a picture that moves about while it may still be loading (the player's cover): the picture is always in the layout, a
    /// clear square until it is in. Put in only once loaded, one that came in mid-move took its end place and size at once and was
    /// cut by the moving frame.
    var steady = false
    /// laid over another picture: nothing at all until its own is in (its grey backing hid the one under it for an instant)
    var bare = false
    private static let blank = UIGraphicsImageRenderer(size: CGSize(width: 2, height: 2)).image { _ in }
    /// cut to a square, so the shape in the layout never changes as pictures come and go
    private static func square(_ i: UIImage) -> UIImage {
        guard let c = i.cgImage, abs(c.width - c.height) > 2 else { return i }
        let n = min(c.width, c.height)
        return c.cropping(to: CGRect(x: (c.width - n) / 2, y: (c.height - n) / 2, width: n, height: n)).map { UIImage(cgImage: $0) } ?? i
    }
    @State private var image: UIImage?
    @State private var lastPath: String?
    @State private var failed = false
    @State private var retryNow = 0

    init(_ url: URL?, radius: CGFloat = 8, fit: ContentMode = .fill, low: URL? = nil, steady: Bool = false, bare: Bool = false) {
        self.url = url
        self.steady = steady
        self.bare = bare
        self.low = low
        self.radius = radius
        self.fit = fit
        let c = url.flatMap { ImageStore.shared.cached($0) }
        _image = State(initialValue: c)
        _lastPath = State(initialValue: c == nil ? nil : url?.path)
    }

    var body: some View {
        // a fitted picture (a logo) shows the tile under it; a filled one keeps the dark backing while it loads
        (fit == .fit || bare ? Color.clear : Theme.surface)
            .overlay {
                if steady {
                    let i = image ?? low.flatMap { ImageStore.shared.cached($0) }
                    Image(uiImage: i.map(Self.square) ?? Self.blank).resizable().aspectRatio(contentMode: .fill).opacity(i == nil ? 0 : 1)
                }
            }
            .overlay {
                if let image = image ?? low.flatMap({ ImageStore.shared.cached($0) }) {
                    if !steady {
                    Image(uiImage: image).resizable().aspectRatio(contentMode: fit).transition(.opacity)
                    }
                } else if bare {
                    EmptyView()
                } else if failed, let url, ImageStore.shared.isAbsent(url) {
                    // there is no picture (a song without art): a plain note, not the no-network mark
                    GeometryReader { g in
                        Image(sym: url.query?.contains("fillWidth") == true ? "music.note" : "photo").resizable().scaledToFit()
                            .foregroundStyle(Color.white.opacity(0.22)).frame(width: min(90, g.size.width * 0.36), height: min(90, g.size.width * 0.36))
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    .transition(.opacity).accessibilityHidden(true)
                } else if failed {
                    // it didn't come: a no-network mark, shimmering while it is tried again
                    GeometryReader { g in
                        PicRetryMark().frame(width: min(40, g.size.width * 0.3), height: min(40, g.size.width * 0.3))
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    .transition(.opacity)
                }
            }
        .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
        // back online: try a missing picture again at once
        .onChange(of: Net.shared.online) { _, on in if on && image == nil && failed { retryNow += 1 } }
        .task(id: "\(url?.absoluteString ?? "")#\(retryNow)") {
            guard let url else { image = nil; return }
            if let c = ImageStore.shared.cached(url) { image = c; lastPath = url.path; return }
            // another item's picture must not stay up while this one loads; the same item's (its address only gained a
            // new version tag, as when saved data is replaced by fresh) stays until the new one is in
            if url.path != lastPath { image = nil; failed = false }
            // a picture that fails (the server makes mix and playlist covers on request, and can miss one) is asked
            // for again, a few times, instead of leaving the tile blank until the page is refreshed
            // after the quick tries it keeps going, every 30 s, for as long as the tile is on screen
            var n = 0
            while !Task.isCancelled {
                let wait: Double = [0, 1, 3, 8, 20][min(n, 4)] + (n > 4 ? 10 : 0)
                if wait > 0 { try? await Task.sleep(nanoseconds: UInt64(wait * 1e9)); await Front.wait() }
                // a load overtaken by a newer url (the task was cancelled) must not overwrite it
                guard !Task.isCancelled else { return }
                if let i = await ImageStore.shared.load(url) {
                    guard !Task.isCancelled else { return }
                    withAnimation(.easeOut(duration: 0.2)) { image = i; failed = false }
                    lastPath = url.path
                    return
                }
                if n == 0 { withAnimation(.easeOut(duration: 0.2)) { failed = true } }
                n += 1
            }
        }
    }
}
