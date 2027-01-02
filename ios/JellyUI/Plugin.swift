import Foundation
import SwiftUI

// MARK: - A value the server may send as a number or as text

struct Flex: Codable, Hashable {
    var s: String
    init(_ s: String) { self.s = s }
    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if let v = try? c.decode(String.self) { s = v }
        else if let v = try? c.decode(Int.self) { s = String(v) }
        else if let v = try? c.decode(Double.self), v.isFinite, abs(v) < 9.0e15 { s = String(Int(v)) } // Int(v) traps on huge values
        else { s = "" }
    }
    func encode(to encoder: Encoder) throws { var c = encoder.singleValueContainer(); try c.encode(s) }
}

// MARK: - Settings (the app's Settings store, on this device)

@Observable
final class Settings {
    static let shared = Settings()
    private let d = UserDefaults.standard

    var homeContinue: Bool { didSet { d.set(homeContinue, forKey: "s.homeContinue") } }
    var homeLibraries: Bool { didSet { d.set(homeLibraries, forKey: "s.homeLibraries") } }
    var homeGenres: Bool { didSet { d.set(homeGenres, forKey: "s.homeGenres") } }
    var homeTrending: Bool { didSet { d.set(homeTrending, forKey: "s.homeTrending") } }
    var backdrops: Bool { didSet { d.set(backdrops, forKey: "s.backdrops") } }
    var autoNext: Bool { didSet { d.set(autoNext, forKey: "s.autoNext") } }
    var maxBitrate: Int { didSet { d.set(maxBitrate, forKey: "s.maxBitrate") } }
    /// the same on mobile data
    var dataBitrate: Int { didSet { d.set(dataBitrate, forKey: "s.dataBitrate") } }
    /// the most a film may use on the network the phone is on now
    var videoBitrate: Int {
        get { Net.shared.metered ? min(dataBitrate, maxBitrate) : maxBitrate }
        set { if Net.shared.metered { dataBitrate = newValue; if newValue > maxBitrate { maxBitrate = newValue } } else { maxBitrate = newValue } }
    }
    var skipBack: Int { didSet { d.set(skipBack, forKey: "s.skipBack") } }
    var skipFwd: Int { didSet { d.set(skipFwd, forKey: "s.skipFwd") } }
    var segIntro: String { didSet { d.set(segIntro, forKey: "s.segIntro") } }
    var segOutro: String { didSet { d.set(segOutro, forKey: "s.segOutro") } }
    var segRecap: String { didSet { d.set(segRecap, forKey: "s.segRecap") } }
    var segPreview: String { didSet { d.set(segPreview, forKey: "s.segPreview") } }
    var subMode: String { didSet { d.set(subMode, forKey: "s.subMode") } }
    var subLang: String { didSet { d.set(subLang, forKey: "s.subLang") } }
    var subSize: Int { didSet { d.set(subSize, forKey: "s.subSize") } }
    var subBold: Bool { didSet { d.set(subBold, forKey: "s.subBold") } }
    var subBackground: Bool { didSet { d.set(subBackground, forKey: "s.subBackground") } }
    var subOffset: Double { didSet { d.set(subOffset, forKey: "s.subOffset") } }
    var lyricsHidden: Bool { didSet { d.set(lyricsHidden, forKey: "s.lyricsHidden") } }
    var crossfade: Bool { didSet { d.set(crossfade, forKey: "s.crossfade"); if crossfade != oldValue { Task { @MainActor in Together.shared.djChanged(); PlayerModel.shared.needPrep() } } } }
    /// the equaliser for every song that has none of its own
    var eqOn: Bool { didSet { d.set(eqOn, forKey: "s.eqOn"); if eqOn != oldValue { equalise() } } }
    var eqBands: [Double] { didSet { d.set(eqBands, forKey: "s.eqBands"); if eqBands != oldValue { equalise() } } }
    /// and the songs' own, by id: the account's, kept on the server (EqSync). Kept when the settings are reset: they belong to the songs
    var eqSongs: [String: [Double]] { didSet { d.set(eqSongs, forKey: "eqSongs"); if eqSongs != oldValue { equalise() } } }
    func bands(for id: String?) -> [Double] { id.flatMap { eqSongs[$0] } ?? (eqOn ? eqBands : Eq.flat) }
    /// a song's own from now on, or (nil) the one above again
    func ownEq(_ id: String, _ b: [Double]?) { eqSongs[id] = b; Task { @MainActor in EqSync.shared.changed(id, b) } }
    private func equalise() { Task { @MainActor in PlayerModel.shared.equalise() } }
    var songCache: Bool { didSet { d.set(songCache, forKey: "s.songCache") } }
    var songCacheMb: Int { didSet { d.set(songCacheMb, forKey: "s.songCacheMb") } }
    var songCacheWifi: Bool { didSet { d.set(songCacheWifi, forKey: "s.songCacheWifi") } }
    var songAhead: Int { didSet { d.set(songAhead, forKey: "s.songAhead") } }
    var slideDelay: Int { didSet { d.set(slideDelay, forKey: "s.slideDelay") } }
    var dlBitrate: Int { didSet { d.set(dlBitrate, forKey: "s.dlBitrate") } }
    var dlWifiOnly: Bool { didSet { d.set(dlWifiOnly, forKey: "s.dlWifiOnly") } }

    private static func b(_ k: String, _ v: Bool) -> Bool { UserDefaults.standard.object(forKey: "s." + k) as? Bool ?? v }
    private static func i(_ k: String, _ v: Int) -> Int { UserDefaults.standard.object(forKey: "s." + k) as? Int ?? v }
    private static func t(_ k: String, _ v: String) -> String { UserDefaults.standard.string(forKey: "s." + k) ?? v }

    init() {
        homeContinue = Self.b("homeContinue", true)
        homeLibraries = Self.b("homeLibraries", true)
        homeGenres = Self.b("homeGenres", true)
        homeTrending = Self.b("homeTrending", true)
        backdrops = Self.b("backdrops", true)
        autoNext = Self.b("autoNext", true)
        maxBitrate = Self.i("maxBitrate", 120_000_000)
        dataBitrate = Self.i("dataBitrate", 4_000_000)
        skipBack = Self.i("skipBack", 10)
        skipFwd = Self.i("skipFwd", 30)
        segIntro = Self.t("segIntro", "ask")
        segOutro = Self.t("segOutro", "ask")
        segRecap = Self.t("segRecap", "none")
        segPreview = Self.t("segPreview", "none")
        subMode = Self.t("subMode", "default")
        subLang = Self.t("subLang", "")
        subSize = Self.i("subSize", 20)
        subBold = Self.b("subBold", false)
        subBackground = Self.b("subBackground", false)
        subOffset = UserDefaults.standard.object(forKey: "s.subOffset") as? Double ?? 0
        lyricsHidden = Self.b("lyricsHidden", false)
        crossfade = Self.b("crossfade", true)
        eqOn = Self.b("eqOn", false)
        eqBands = Eq.good(UserDefaults.standard.array(forKey: "s.eqBands") as? [Double]) ?? Eq.flat
        eqSongs = (UserDefaults.standard.dictionary(forKey: "eqSongs") as? [String: [Double]] ?? [:]).compactMapValues(Eq.good)
        songCache = Self.b("songCache", true)
        songCacheMb = Self.i("songCacheMb", 5120) // 5 GB unless changed
        songCacheWifi = Self.b("songCacheWifi", true)
        songAhead = Self.i("songAhead", 2)
        dlBitrate = Self.i("dlBitrate", 0)
        dlWifiOnly = Self.b("dlWifiOnly", true)
        slideDelay = Self.i("slideDelay", 5)
    }

    /// Every setting back to its default. What is saved on the phone, and the sign-in, are left alone.
    func reset() {
        for k in d.dictionaryRepresentation().keys where k.hasPrefix("s.") { d.removeObject(forKey: k) }
        let f = Settings() // the defaults, now that nothing is stored
        homeContinue = f.homeContinue
        homeLibraries = f.homeLibraries
        homeGenres = f.homeGenres
        homeTrending = f.homeTrending
        backdrops = f.backdrops
        autoNext = f.autoNext
        maxBitrate = f.maxBitrate
        dataBitrate = f.dataBitrate
        skipBack = f.skipBack
        skipFwd = f.skipFwd
        segIntro = f.segIntro
        segOutro = f.segOutro
        segRecap = f.segRecap
        segPreview = f.segPreview
        subMode = f.subMode
        subLang = f.subLang
        subSize = f.subSize
        subBold = f.subBold
        subBackground = f.subBackground
        subOffset = f.subOffset
        lyricsHidden = f.lyricsHidden
        crossfade = f.crossfade
        eqOn = f.eqOn
        eqBands = f.eqBands
        songCache = f.songCache
        songCacheMb = f.songCacheMb
        songCacheWifi = f.songCacheWifi
        songAhead = f.songAhead
        slideDelay = f.slideDelay
        dlBitrate = f.dlBitrate
        dlWifiOnly = f.dlWifiOnly
    }
}

// MARK: - Plugin data

struct SeerrTile: Decodable, Hashable, Identifiable {
    var t: String
    var rawId: String
    var id: String { t + rawId }
    var title: String
    var year: String?
    var poster: String?
    var backdrop: String?

    enum K: String, CodingKey { case t, id, title, year, poster, backdrop }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: K.self)
        t = (try? c.decode(String.self, forKey: .t)) ?? "m"
        rawId = (try? c.decode(Flex.self, forKey: .id).s) ?? ""
        title = (try? c.decode(String.self, forKey: .title)) ?? ""
        year = try? c.decode(Flex.self, forKey: .year).s
        poster = try? c.decode(String.self, forKey: .poster)
        backdrop = try? c.decode(String.self, forKey: .backdrop)
    }

    var card: Card {
        let movie = t == "m"
        return Card(id: id, title: title, sub: (movie ? "Movie" : "Show") + ((year ?? "").isEmpty ? "" : " · \(year!)"),
                    img: Pic.tmdb(poster, "w342"), t: movie ? "m" : "s", route: movie ? .movie("tmdb-" + rawId) : .show("tmdb-" + rawId))
    }
}

struct HomeService: Decodable, Hashable, Identifiable {
    var id: String
    var name: String
    var logo: String?
    var kind: String
    enum K: String, CodingKey { case id, name, logo, kind }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: K.self)
        id = (try? c.decode(Flex.self, forKey: .id).s) ?? ""
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        logo = try? c.decode(String.self, forKey: .logo)
        kind = (try? c.decode(String.self, forKey: .kind)) ?? "network"
    }
}

struct HomeGenre: Decodable, Hashable, Identifiable {
    var id: String
    var name: String
    var count: Int
    /// a TMDB backdrop for the tile (Seerr's genre slider has one per genre), once the plugin sends it
    var backdrop: String?
    /// the server's colour for the genre ("#82171A"), taken from its picture
    var tint: String?
    enum K: String, CodingKey { case id, name, count, backdrop, backdrops, tint }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: K.self)
        id = (try? c.decode(Flex.self, forKey: .id).s) ?? ""
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        count = (try? c.decode(Int.self, forKey: .count)) ?? 0
        backdrop = (try? c.decode(String.self, forKey: .backdrop)) ?? (try? c.decode([String].self, forKey: .backdrops))?.first
        tint = try? c.decode(String.self, forKey: .tint)
    }
}

struct HomeSection: Decodable, Hashable {
    /// Discover's rows have one ("trending", "genre-28"); Home's don't
    var id: String?
    var title: String
    var items: [SeerrTile]
}

/// GET /JellyUI/Discover/{movie|tv}: rows of one kind only; page N holds the next 20 of every row (a finished row is left out)
struct DiscoverData: Decodable {
    var ready: Bool?
    var seerr: Bool?
    var sections: [HomeSection]?
}

struct HomeData: Decodable {
    var ready: Bool?
    var seerr: Bool?
    var services: [HomeService]?
    var genres: [HomeGenre]?
    var sections: [HomeSection]?
}

struct PendingRequest: Decodable, Hashable, Identifiable {
    var id: Int
    var type: String
    var title: String
    var year: String?
    var poster: String?
    var seasons: [Int]?
    var is4k: Bool?
    var requestedBy: String?
    var tmdbId: String?
    var created: String?
    enum K: String, CodingKey { case id, type, title, year, poster, seasons, is4k, requestedBy, tmdbId, created }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: K.self)
        id = (try? c.decode(Int.self, forKey: .id)) ?? 0
        type = (try? c.decode(String.self, forKey: .type)) ?? "movie"
        title = (try? c.decode(String.self, forKey: .title)) ?? ""
        year = try? c.decode(Flex.self, forKey: .year).s
        poster = try? c.decode(String.self, forKey: .poster)
        seasons = try? c.decode([Int].self, forKey: .seasons)
        is4k = try? c.decode(Bool.self, forKey: .is4k)
        requestedBy = try? c.decode(String.self, forKey: .requestedBy)
        tmdbId = try? c.decode(Flex.self, forKey: .tmdbId).s
        created = try? c.decode(String.self, forKey: .created)
    }

    /// the pending requests last shown on Home, by TMDB id, so a title's page can say who asked for it
    @MainActor static var byTmdb: [String: PendingRequest] = [:]
}

struct RequestsData: Decodable {
    var can: Bool?
    var items: [PendingRequest]?
}

struct Collection: Decodable {
    var name: String?
    var logo: String?
    /// a genre's picture (TMDB backdrop path) and colour, the same as its Home tile's
    var backdrop: String?
    var tint: String?
    var kind: String?
    var items: [SeerrTile]?
    var pages: Int?
}

struct MoreData: Decodable {
    var items: [SeerrTile]?
    var done: Bool?
}

struct TitleData: Decodable {
    var jellyfinId: String?
    var tmdb: String?
    var title: String?
    var year: String?
    var runtime: String?
    var age: String?
    var score: Double?
    var genres: [String]?
    var overview: String?
    var tagline: String?
    var director: String?
    var cast: [Cast]?
    var poster: String?
    var backdrop: String?
    var trailer: String?
    var canPlayNow: Bool?
    var seerrStatus: Int?
    var hasSeerrUser: Bool?
    var virtualId: String?
    var seasons: [TSeason]?

    struct Cast: Decodable, Hashable { var name: String?; var role: String?; var photo: String? }
    struct TSeason: Decodable, Hashable {
        var n: Int
        var name: String?
    }

    enum K: String, CodingKey { case jellyfinId, tmdb, title, year, runtime, age, score, genres, overview, tagline, director, cast, poster, backdrop, trailer, canPlayNow, seerrStatus, hasSeerrUser, virtualId, seasons }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: K.self)
        jellyfinId = try? c.decode(String.self, forKey: .jellyfinId)
        tmdb = try? c.decode(Flex.self, forKey: .tmdb).s
        title = try? c.decode(String.self, forKey: .title)
        year = try? c.decode(Flex.self, forKey: .year).s
        runtime = try? c.decode(Flex.self, forKey: .runtime).s
        age = try? c.decode(String.self, forKey: .age)
        score = try? c.decode(Double.self, forKey: .score)
        genres = try? c.decode([String].self, forKey: .genres)
        overview = try? c.decode(String.self, forKey: .overview)
        tagline = try? c.decode(String.self, forKey: .tagline)
        director = try? c.decode(String.self, forKey: .director)
        cast = try? c.decode([Cast].self, forKey: .cast)
        poster = try? c.decode(String.self, forKey: .poster)
        backdrop = try? c.decode(String.self, forKey: .backdrop)
        trailer = try? c.decode(String.self, forKey: .trailer)
        canPlayNow = try? c.decode(Bool.self, forKey: .canPlayNow)
        seerrStatus = try? c.decode(Int.self, forKey: .seerrStatus)
        hasSeerrUser = try? c.decode(Bool.self, forKey: .hasSeerrUser)
        virtualId = try? c.decode(String.self, forKey: .virtualId)
        seasons = try? c.decode([TSeason].self, forKey: .seasons)
    }
}

// MARK: - Plugin calls

enum Plugin {
    static func home() async -> HomeData? { try? await Api.get("/JellyUI/Home", quiet: true) }
    static func discover(_ kind: String, page: Int = 1) async throws -> DiscoverData {
        try await Api.get("/JellyUI/Discover/\(kind)", ["page": page], quiet: true)
    }
    static func requests() async -> RequestsData? { try? await Api.get("/JellyUI/Requests", quiet: true) }
    static func decide(_ id: Int, _ verb: String) async throws { _ = try await Api.request("/JellyUI/Requests/\(id)/\(verb)", method: "POST") }
    static func title(_ kind: String, _ tmdb: String) async throws -> TitleData {
        try await Api.get("/JellyUI/Title/\(kind)/\(tmdb.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? tmdb)")
    }
    static func genre(_ id: String) async throws -> Collection {
        try await Api.get("/JellyUI/Genre/\(id.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? id)")
    }
    static func service(_ id: String) async throws -> Collection {
        try await Api.get("/JellyUI/Service/\(id.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? id)")
    }
    static func more(_ kind: String, _ id: String, page: Int) async -> MoreData? {
        try? await Api.get("/JellyUI/More/\(kind)/\(id.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? id)", ["page": page])
    }
    /// asks for a title; true when the request went straight through (approved on its own), from the server's answer:
    /// `approved: true`, or Seerr's request status 2 (approved)
    static func request(_ type: String, _ tmdb: Int) async throws -> Bool {
        let d = try await Api.request("/JellyUI/Request", method: "POST", body: ["type": type, "tmdb": tmdb])
        guard let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { return false }
        if let a = o["approved"] as? Bool ?? o["autoApproved"] as? Bool { return a }
        if let st = o["status"] as? Int { return st == 2 }
        if let r = o["request"] as? [String: Any], let st = r["status"] as? Int { return st == 2 }
        return false
    }
    static func deleteItem(_ id: String) async throws { _ = try await Api.request("/JellyUI/Item/\(id)", method: "DELETE") }
    static func onDemandPlay(_ tmdb: String) async throws { _ = try await Api.request("/OnDemand/Play/\(tmdb)", method: "POST") }
    static func onDemandStatus(_ tmdb: String) async -> [String: Any]? {
        guard let d = try? await Api.request("/OnDemand/Status/\(tmdb)", quiet: true) else { return nil }
        return (try? JSONSerialization.jsonObject(with: d)) as? [String: Any]
    }
    static func season(_ tmdb: String, _ n: Int) async -> [[String: Any]] {
        guard let d = try? await Api.request("/JellyUI/Season/\(tmdb)/\(n)"),
              let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { return [] }
        return o["episodes"] as? [[String: Any]] ?? []
    }
    struct MixesData: Decodable {
        struct Mix: Decodable, Hashable { var name: String; var count: Int?; var covers: [String]? }
        var mixes: [Mix]?
        var items: [Item]?
    }
    /// A radio from a song or an artist (the server's RadioController): a batch of songs like it; asked again as the queue runs low.
    static func radio(_ seed: String, served: Int = 0, exclude: [String] = []) async -> [Item] {
        struct R: Decodable { var items: [Item]? }
        let body: [String: Any] = ["n": 25, "served": served, "exclude": Array(exclude.suffix(1500)), "likes": [String](), "skips": [String](), "seed": seed]
        guard let data = try? await Api.request("/JellyUI/Radio", method: "POST", body: body, quiet: true),
              let r = try? jellyDecoder.decode(R.self, from: data) else { return [] }
        return r.items ?? []
    }

    /// Plays a radio: the first batch now, the next ones as the queue runs low (songs already queued are left out).
    @MainActor
    static func startRadio(_ seed: String) async {
        let first = await radio(seed)
        guard !first.isEmpty else { return }
        PlayerModel.shared.play(first, at: 0, more: QueueMore(.radio(seed, first.count)))
    }
    /// From a song: that song first (the server sends only what follows it). When it is playing already it plays on, and the radio
    /// takes the place of what was queued after it.
    @MainActor
    static func startRadio(_ song: Item) async {
        let rest = await radio(song.id).filter { $0.id != song.id }
        PlayerModel.shared.radio(song, rest, more: rest.isEmpty ? nil : QueueMore(.radio(song.id, rest.count)))
    }

    /// Songs the server lacks, picked from the person's listening (GET /Monarth/Discover/Music). A playable one
    /// is an ordinary Jellyfin id: the first play has the server fetch it from YouTube or SoundCloud (10–60 s).
    struct DiscoverMusic: Decodable {
        struct Because: Decodable, Hashable { var artist: String?; var songId: String?; var songTitle: String? }
        struct Song: Decodable, Hashable {
            var key: String
            var id: String?
            var albumId: String?
            var status: String?
            var matched: Bool?
            var title: String?
            var artist: String?
            var artists: [String]?
            var album: String?
            var year: Int?
            var seconds: Int?
            var artwork: String?
            var catalogArtwork: String?
            var preview: String?
            var explicit: Bool?
            var kind: String?
            var reason: String?
            var because: Because?
            var sound: Double?
            var released: String?
            var genres: [String]?
            var inLibrary: Bool?
            /// "instant" (the server has it ready, or it's in the library), "fetching" (being downloaded ahead), "online" (first play waits)
            var ready: String?
            /// "259M plays"; not there until the server knows it
            var playsText: String?
            var playable: Bool { status == "ok" && id != nil }
            var instant: Bool { ready == "instant" || inLibrary == true }
            var fetching: Bool { ready == "fetching" && playable && inLibrary != true }
            var art: URL? { (artwork ?? catalogArtwork).flatMap { URL(string: $0) } }
            /// the song as the player knows it (its art comes from the server once it has an id)
            var item: Item? {
                guard playable, let id else { return nil }
                var it = Item(id: id, name: title, type: "Audio")
                it.artists = artists ?? artist.map { [$0] }
                it.album = album
                it.albumId = albumId ?? id
                it.productionYear = year
                it.runTimeTicks = seconds.map { Int64($0) * 10_000_000 }
                it.cover = art?.absoluteString // the cover shown on the Discover tile, kept once it plays
                return it
            }
        }
        struct Seed: Decodable, Hashable { var artist: String?; var weight: Double? }
        var building: Bool?
        var seeds: [Seed]?
        var total: Int?
        var pending: Int?
        var retryAfter: Double?
        var items: [Song]?
        /// the rows to show: a song the server couldn't find is left out
        var shown: [Song] { (items ?? []).filter { $0.status != "notfound" } }
    }
    static let discoverQ: [String: Any?] = ["limit": 100, "offset": 0]
    static func discoverMusic(offset: Int = 0, refresh: Bool = false) async -> DiscoverMusic? {
        var q = discoverQ
        q["offset"] = offset
        if refresh { q["refresh"] = "true" }
        return try? await Api.get("/Monarth/Discover/Music", q, quiet: true)
    }
    static func savedDiscoverMusic() -> DiscoverMusic? { Api.saved("/Monarth/Discover/Music", discoverQ) }
    /// An artist the person doesn't play yet (Artists to Try): their picture, why, and a few songs.
    struct DiscoverArtist: Decodable, Hashable {
        var key: String
        var deezerId: Int
        var artist: String?
        var picture: String?
        var reason: String?
        var topSongs: [DiscoverMusic.Song]?
    }
    /// An album or EP the server lacks (Full Albums).
    struct DiscoverAlbum: Decodable, Hashable {
        var key: String
        var deezerId: Int
        var title: String?
        var artist: String?
        var artwork: String?
        var year: Int?
        var recordType: String?
        var explicit: Bool?
        var reason: String?
        var trackCount: Int?
        var tracks: [DiscoverMusic.Song]?
        var pending: Int?
        var retryAfter: Double?
    }
    /// One row of the page, as the server picked it: songs, artists or albums.
    struct DiscoverSection: Decodable {
        enum Items { case songs([DiscoverMusic.Song]), artists([DiscoverArtist]), albums([DiscoverAlbum]) }
        var id: String
        var title: String
        var kind: String
        var total: Int
        var items: Items
        var building: Bool?
        var pending: Int?
        var retryAfter: Double?
        var count: Int {
            switch items { case .songs(let x): x.count; case .artists(let x): x.count; case .albums(let x): x.count }
        }
        private enum K: String, CodingKey { case id, title, kind, total, items, building, pending, retryAfter }
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: K.self)
            id = try c.decode(String.self, forKey: .id)
            title = (try? c.decode(String.self, forKey: .title)) ?? ""
            kind = (try? c.decode(String.self, forKey: .kind)) ?? "songs"
            building = try? c.decode(Bool.self, forKey: .building)
            pending = try? c.decode(Int.self, forKey: .pending)
            retryAfter = try? c.decode(Double.self, forKey: .retryAfter)
            switch kind {
            case "artists": items = .artists((try? c.decode([DiscoverArtist].self, forKey: .items)) ?? [])
            case "albums": items = .albums((try? c.decode([DiscoverAlbum].self, forKey: .items)) ?? [])
            default: items = .songs(((try? c.decode([DiscoverMusic.Song].self, forKey: .items)) ?? []).filter { $0.status != "notfound" })
            }
            let n: Int = switch items { case .songs(let x): x.count; case .artists(let x): x.count; case .albums(let x): x.count }
            total = (try? c.decode(Int.self, forKey: .total)) ?? n
        }
        /// this row with the next page's items added at the end
        func adding(_ more: DiscoverSection) -> DiscoverSection {
            var out = self
            switch (items, more.items) {
            case (.songs(let a), .songs(let b)): let k = Set(a.map(\.key)); out.items = .songs(a + b.filter { !k.contains($0.key) })
            case (.artists(let a), .artists(let b)): let k = Set(a.map(\.key)); out.items = .artists(a + b.filter { !k.contains($0.key) })
            case (.albums(let a), .albums(let b)): let k = Set(a.map(\.key)); out.items = .albums(a + b.filter { !k.contains($0.key) })
            default: break
            }
            return out
        }
        /// this row as asked again (songs looked up since), keeping the pages fetched past the first
        func refreshed(_ fresh: DiscoverSection) -> DiscoverSection {
            guard fresh.count < count else { return fresh }
            var out = self
            switch (items, fresh.items) {
            case (.songs(let a), .songs(let b)): out.items = .songs(b + a.dropFirst(b.count))
            case (.artists(let a), .artists(let b)): out.items = .artists(b + a.dropFirst(b.count))
            case (.albums(let a), .albums(let b)): out.items = .albums(b + a.dropFirst(b.count))
            default: return fresh
            }
            out.total = fresh.total
            return out
        }
        func removing(_ key: String) -> DiscoverSection {
            var out = self
            switch items {
            case .songs(let a): out.items = .songs(a.filter { $0.key != key })
            case .artists(let a): out.items = .artists(a.filter { $0.key != key })
            case .albums(let a): out.items = .albums(a.filter { $0.key != key })
            }
            out.total = max(0, total - (count - out.count))
            return out
        }
    }
    struct DiscoverSections: Decodable {
        var building: Bool?
        var pending: Int?
        var retryAfter: Double?
        var sections: [DiscoverSection]?
    }
    struct DiscoverArtistSongs: Decodable {
        var artist: String?
        var pending: Int?
        var retryAfter: Double?
        var items: [DiscoverMusic.Song]?
    }
    static func discoverSections(refresh: Bool = false) async -> DiscoverSections? {
        try? await Api.get("/Monarth/Discover/Music/Sections", ["limit": 12, "refresh": refresh ? "true" : nil], quiet: true)
    }
    static func savedSections() -> DiscoverSections? { Api.saved("/Monarth/Discover/Music/Sections", ["limit": 12]) }
    static func discoverSection(_ id: String, offset: Int) async -> DiscoverSection? {
        try? await Api.get("/Monarth/Discover/Music/Sections/\(id)", ["offset": offset, "limit": 12], quiet: true)
    }
    static func discoverArtist(_ deezerId: Int) async -> DiscoverArtistSongs? {
        try? await Api.get("/Monarth/Discover/Music/Artist/\(deezerId)", quiet: true)
    }
    static func discoverAlbum(_ deezerId: Int) async -> DiscoverAlbum? {
        try? await Api.get("/Monarth/Discover/Music/Album/\(deezerId)", quiet: true)
    }

    /// Moves songs on screen to the front of the server's download queue (at most 60 keys; failures don't matter).
    static func warmDiscover(_ keys: [String]) async {
        _ = try? await Api.request("/Monarth/Discover/Music/Warm", method: "POST", body: ["keys": Array(keys.prefix(60))], quiet: true)
    }

    static func dismissDiscover(_ key: String) async {
        _ = try? await Api.request("/Monarth/Discover/Music/Dismiss", method: "POST", body: ["key": key], quiet: true)
    }

    static func mixes() async -> MixesData? { try? await Api.get("/JellyUI/Mixes", quiet: true) }
    static func savedMixes() -> MixesData? { Api.saved("/JellyUI/Mixes") }
    static func genreMix(_ genre: String, n: Int = 100) async -> [Item] {
        guard let d = try? await Api.request("/JellyUI/GenreMix", method: "POST", body: ["genre": genre, "n": n, "served": 0, "exclude": []], quiet: true),
              let r = try? jellyDecoder.decode(Api.ItemList.self, from: d) else { return [] }
        return r.items ?? []
    }
}

extension Pic {
    /// A plain TMDB file name only, nothing that could change the request path.
    private static func tmdbFile(_ p: String?) -> String? {
        guard var p, !p.isEmpty else { return nil }
        if p.lowercased().hasPrefix("http") { p = "/" + (p.split(separator: "/").last.map(String.init) ?? "") }
        let ok = p.range(of: "^/[A-Za-z0-9_-]{1,80}\\.[a-z]{3,4}$", options: [.regularExpression, .caseInsensitive]) != nil
        return ok ? p : nil
    }
    static func tmdb(_ p: String?, _ w: String = "w342") -> URL? {
        guard let f = tmdbFile(p) else { return nil }
        return Api.keyed("/JellyUI/Img/\(w)\(f)")
    }
}

/// The deterministic hue the web UI gave each genre tile.
func genreHue(_ s: String) -> Double {
    var h = 0
    for u in s.utf16 { h = (h &* 31 &+ Int(u)) % 360 }
    return Double(h)
}

extension Color {
    /// "#82171A" (or "82171A") from the server; nil for anything else
    init?(hexString: String?) {
        guard var h = hexString?.trimmingCharacters(in: .whitespaces) else { return nil }
        if h.hasPrefix("#") { h.removeFirst() }
        guard h.count == 6, let v = UInt32(h, radix: 16) else { return nil }
        self.init(hex: v)
    }
}
