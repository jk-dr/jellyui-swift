import AVFoundation
import Foundation
import MediaPlayer
import QuartzCore
import SwiftUI

/// The music player: a queue played by AVPlayer, with lock-screen controls.
/// Everything here runs on the main thread (the compiler checks it): a queue change from a background task used to crash the app.
@MainActor
@Observable
final class PlayerModel {
    static let shared = PlayerModel()

    var queue: [Item] = [] { didSet { needPrep(); queueRev &+= 1; saveSoon(); Together.shared.changed() } }
    var index = 0
    var isPlaying = false {
        didSet {
            if isPlaying != oldValue { tellPlace() }
            litTask?.cancel()
            if isPlaying || !wantsPlay { if lit != isPlaying { lit = isPlaying }; return }
            // not paused by the person: a skip within the song stops the sound for a moment, and the screen went dark for it
            litTask = Task { [weak self] in
                try? await Task.sleep(for: .milliseconds(900))
                if !Task.isCancelled, let self, !self.isPlaying { self.lit = false }
            }
        }
    }
    /// the full screen is bright (playing, or about to go on) or dimmed (paused)
    private(set) var lit = false
    @ObservationIgnored private var litTask: Task<Void, Never>?
    var position: Double = 0 // updated about twice a second, for bars and labels
    var duration: Double = 0
    var showFull = false {
        // a field being typed in on the page behind lets go, or its keyboard would stay up over the full screen
        didSet { if showFull, !oldValue { UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil) } }
    }
    /// the full screen is up and still: nothing behind it can be seen, so the pages under it stop moving
    var covered = false
    var loading = false
    /// meant to be playing but waiting on the network (a dropped connection): the time has stopped, so the lyrics and the
    /// backdrop stop with it, while the buttons still show Pause (it carries on by itself once the sound comes back)
    var stalled = false
    var repeatMode = "off" { didSet { needPrep() } } // off, all, one
    var shuffleOn = false
    /// bumped by every seek: the lyrics re-sync to it at once
    var seeks = 0 { didSet { tellPlace() } }
    /// counts seeks as they BEGIN (seeks counts them as they land): the lyrics move to the new place at once
    var seekStarts = 0
    /// the last song change was the song ending (the backdrop and colours cross-fade); a skip, a jump or a tap changes at once
    var smoothChange = true
    /// where a seek is going: shown (by `now`) until the player is really there, so the bar and the lyrics do not flick back first
    @ObservationIgnored private var seekTarget: Double?
    @ObservationIgnored private var seekToken = 0
    @ObservationIgnored private var savePending = false
    @ObservationIgnored private var pendingStart: Double?
    @ObservationIgnored var more: QueueMore?
    @ObservationIgnored private var fetchingMore = false
    /// set while a film is playing: the lock screen's play, pause and seek then go to it
    @ObservationIgnored var video: AVPlayer?

    /// a queue player: the next song waits behind the playing one and starts the moment it ends (gapless)
    @ObservationIgnored private var player = AVQueuePlayer()
    /// two songs joined into one another (Crossfade.swift): waiting for its moment, and the one playing
    @ObservationIgnored private var mix: Mix?
    @ObservationIgnored private var riding: Mix?
    @ObservationIgnored private var mixTask: Task<Void, Never>?
    @ObservationIgnored private var aheadTask: Task<Void, Never>?
    @ObservationIgnored private var mixPair: String?
    /// joins already worked out, the last few: going back in a song, or to the one before, has its join again at once
    private struct FoundMix { let pair: String, join: MixJoin, clip: URL, a: Int64, b: Int64 }
    @ObservationIgnored private var found: [FoundMix] = []
    private static func savedSize(_ id: String) -> Int64 { SongCache.shared.cached(id).map(Mixes.size) ?? -1 }
    /// the first song's item fades out at the join once this is set: what to give it, made when the join is
    /// how the plain songs' items sound, by item
    @ObservationIgnored private var sounds: [ObjectIdentifier: ItemSound] = [:]
    /// the end of a song left through a join: counts as heard once the next is shown
    @ObservationIgnored private var restHeard = 0.0
    /// a song whose saved copy isn't the server's file: fetched again once it isn't the one playing
    @ObservationIgnored private var staleSong: String?
    /// two songs are running into one another right now (the full screen says so)
    /// (the screen can begin to go over a little before anything is heard)
    var joining: Bool { mixing || blend != nil }
    /// a mix is under way, or still heard
    var inMix: Bool { mixing || riding.map { !$0.shown } ?? false }
    private(set) var mixing = false { didSet { if !mixing, blend != nil { blend = nil } } }
    /// the two songs of the join under way, for the screen: both songs' lyrics and colours are shown, by how much is heard of each
    struct Blend: Equatable {
        let key: String, a: Item, b: Item, join: MixJoin
        static func == (x: Blend, y: Blend) -> Bool { x.key == y.key && x.a.id == y.a.id }
    }
    private(set) var blend: Blend?
    /// a bar of this song goes round in the join: its words fade away meanwhile, over this long, and the next song's come up on their own
    struct LoopFade: Equatable { let song: String, over: Double }
    private(set) var loopFade: LoopFade?
    @ObservationIgnored private var blends: Blend?
    /// how the screen goes over in the join under way (nil: when its songs are sung isn't known)
    @ObservationIgnored private(set) var course: (key: String, way: MixCourse)? { didSet { tone = course.flatMap { c in blend.flatMap { $0.key == c.key ? $0.join.tone(c.way, after: blendFrom) : nil } } } }
    /// the same for the background's colours
    @ObservationIgnored private var tone: MixCourse?
    /// the second of the clip at which both songs came on the screen
    @ObservationIgnored private var blendFrom = 0.0
    /// The full screen says how it goes over. The second song becomes the current one half way: the bar, the times and the lock screen
    /// change with the cover, the name and the lyrics.
    func goOver(_ x: Blend, _ way: MixCourse) {
        guard let r = riding, r.join.key == x.key else { course = (x.key, way); return }
        let t = r.item.currentTime().seconds
        // (it is the current one already: the rest goes over now)
        if r.shown { course = (x.key, t.isFinite && way.middle > t ? way.moved(to: t) : way); return }
        course = (x.key, way); r.turn = way.middle
        if t.isFinite, way.middle > t + 0.02 {
            r.marks.append(r.player.addBoundaryTimeObserver(forTimes: [NSValue(time: Mix.t(way.middle))], queue: .main) { [weak self] in MainActor.assumeIsolated { self?.showDue() } })
        } else { DispatchQueue.main.async { [weak self] in self?.showDue() } }
    }
    private func showDue() { if let r = riding, !r.shown, r.item.currentTime().seconds >= r.turnAt - 0.03 { showSecond(r) } }
    /// how much of the screen (`d` seconds from now) is the second song's, 0 to 1
    func blendShare(_ d: Double = 0) -> Double {
        guard let x = blend, let r = riding else { return 1 }
        let t = r.item.currentTime().seconds
        guard t.isFinite else { return 0 }
        if let c = course, c.key == x.key { return c.way.at(t + d) }
        return MixJoin.eased(r.join.slowShare(t + d))
    }
    /// the same for the background's colours
    func blendTone(_ d: Double = 0) -> Double {
        guard let x = blend, let r = riding, let c = course, c.key == x.key, let tone else { return blendShare(d) }
        let t = r.item.currentTime().seconds
        return t.isFinite ? tone.at(t + d) : 0
    }
    /// the same for the cover and the name
    func blendTurn(_ d: Double = 0) -> Double {
        guard let x = blend, let r = riding, let c = course, c.key == x.key else { return blendShare(d) }
        let t = r.item.currentTime().seconds
        return t.isFinite ? c.way.turn(t + d) : 0
    }
    /// the place in either song of the join under way, `d` seconds from now
    func blendPlace(_ song: String?, _ d: Double) -> Double? {
        guard let x = blend, let r = riding, let song, seekTarget == nil, pendingStart == nil else { return nil }
        let t = r.item.currentTime().seconds
        guard t.isFinite, x.a.id != x.b.id else { return nil }
        return song == x.b.id ? r.join.words(second: t + d) : (song == x.a.id ? r.join.words(first: t + d) : nil)
    }
    /// where the song on the screen runs into the next one
    private(set) var mixMark: MixMark?
    /// and, while it still comes out of the one before, up to where
    private(set) var mixTail: MixMark?
    /// the AVPlayerItem of the song playing now, and the next song's, already queued behind it
    @ObservationIgnored private var currentAV: AVPlayerItem?
    @ObservationIgnored private var prepared: (id: String, item: AVPlayerItem)?
    @ObservationIgnored private var prepPending = false
    @ObservationIgnored private var timeObserver: Any?
    @ObservationIgnored private var endObserver: NSObjectProtocol?
    @ObservationIgnored private var statusObserver: NSKeyValueObservation?
    @ObservationIgnored private var rateObserver: NSKeyValueObservation?
    @ObservationIgnored private var triedUniversal = false
    @ObservationIgnored private var lastReport = Date.distantPast
    @ObservationIgnored private var artworkTask: Task<Void, Never>?
    // Monarth score: seconds of the current song actually heard (forward progress of its own track's clock)
    @ObservationIgnored private var heardId = ""
    @ObservationIgnored private weak var heardItem: AVPlayerItem?
    @ObservationIgnored private var heard: Double = 0
    @ObservationIgnored private var heardDur: Double = 0
    @ObservationIgnored private var heardT: Double = -1
    @ObservationIgnored private var heardSaved = Date.distantPast
    @ObservationIgnored private var resumeAfterInterruption = false
    /// the person wants sound (set by play / toggle on, cleared by pause / stop): read when a call ends, as the player itself is already paused by then
    @ObservationIgnored private var wantsPlay = false
    /// songs in a row that would not play: after a few the queue stops skipping (no signal would otherwise drain the whole queue)
    @ObservationIgnored private var failedInARow = 0
    /// how often (twice a second) this song was seen really moving; and the song last opened again because it ended far too early
    @ObservationIgnored private var movedOn = 0
    @ObservationIgnored private var movedAt = -1.0
    @ObservationIgnored private var cutShort: String?
    /// bumped when the queue is replaced: a fetch started for the old queue then adds nothing to the new one
    @ObservationIgnored private var queueGeneration = 0
    /// the song ended at the end of the queue while more songs were on their way (the value is `auto`)
    @ObservationIgnored private var pendingEnd: Bool?

    var current: Item? { queue.indices.contains(index) ? queue[index] : nil }
    var next: Item? { queue.indices.contains(index + 1) ? queue[index + 1] : nil }

    /// the exact playback time right now (read by the lyrics every frame; it is not observable on purpose)
    /// the queue has played to its end: the bar stays there (the song itself waits at its start for the next press of play)
    private(set) var atEnd = false
    /// at the end, and guests are invited: the screen says so, and the first song that is added plays at once
    var awaiting: Bool { atEnd && waits }
    private var waits = false
    @ObservationIgnored private var hush: AVAudioPlayer?

    /// The queue ran out while guests are invited. Silence is played meanwhile: with no sound at all iOS would put the app to sleep in a
    /// pocket, and the next guest's song would wait there until somebody opened it.
    private func waitForSongs() {
        report("Stopped"); load(autoplay: false); atEnd = true; waits = true; seeks += 1; smoothChange = true
        artworkTask?.cancel()
        MPNowPlayingInfoCenter.default().nowPlayingInfo = [MPMediaItemPropertyTitle: "Waiting For Songs", MPMediaItemPropertyArtist: "Guests can add them", MPNowPlayingInfoPropertyPlaybackRate: 0.0]
        activate()
        func le(_ n: Int, _ k: Int) -> Data { Data((0..<k).map { UInt8(n >> (8 * $0) & 255) }) }
        let n = 16000
        var wav = Data("RIFF".utf8)
        wav.append(le(36 + n, 4)); wav.append(Data("WAVEfmt ".utf8))
        for (v, k) in [(16, 4), (1, 2), (1, 2), (8000, 4), (16000, 4), (2, 2), (16, 2)] { wav.append(le(v, k)) }
        wav.append(Data("data".utf8)); wav.append(le(n, 4)); wav.append(Data(count: n))
        hush = try? AVAudioPlayer(data: wav); hush?.numberOfLoops = -1; hush?.play()
        DebugLog.log("player", "waiting for songs")
    }
    /// (another song, or nobody is invited any more)
    func doneWaiting() { hush?.stop(); hush = nil; if waits { waits = false; if let it = current { setNowPlaying(it); updateNowPlayingPosition() } } }

    /// Only the playing song stays (in a join the one coming in too), and nothing is added by itself: the rest is the guests'.
    func emptyForGuests() {
        guard queue.indices.contains(index) else { return }
        resetQueueState(); more = nil; repeatMode = "off"
        let last = min(queue.count - 1, index + (riding.map { !$0.shown } ?? false ? 1 : 0))
        queue = Array(queue[index...last]); index = 0
    }
    var now: Double {
        if atEnd { return duration > 0 ? duration : current?.seconds ?? 0 }
        if let s = seekTarget { return s }
        let t = player.currentTime().seconds
        return t.isFinite ? place(t) : position
    }

    init() {
        // the audio is taken only when something plays (activate): taking it here stopped another app's music at launch
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
        hook()
        setupRemote()
        // a play cut short last time (the app was closed mid-song) is reported now
        if let d = UserDefaults.standard.dictionary(forKey: "scorePending"),
           let id = d["id"] as? String, let h = d["heard"] as? Double, let dur = d["dur"] as? Double {
            UserDefaults.standard.removeObject(forKey: "scorePending")
            Scores.shared.reportPlay(id: id, heard: h, duration: dur)
        }
        Scores.shared.refresh(force: true)
        NotificationCenter.default.addObserver(forName: .songSaved, object: nil, queue: .main) { [weak self] n in
            let id = n.object as? String
            MainActor.assumeIsolated { if let id { self?.songSaved(id) } }
        }
        NotificationCenter.default.addObserver(forName: AVAudioSession.mediaServicesWereResetNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.soundLost() }
        }
        // a phone call, Siri or another app taking the audio, and headphones coming out
        NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] n in
            MainActor.assumeIsolated { self?.handleInterruption(n) }
        }
        NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] n in
            MainActor.assumeIsolated { self?.handleRouteChange(n) }
        }
    }

    /// Listens to the player: at the start, and when a join's own player takes over.
    private func hook() {
        player.automaticallyWaitsToMinimizeStalling = false // start as soon as the first piece of the song is in
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.5, preferredTimescale: 600), queue: .main) { [weak self] t in
            MainActor.assumeIsolated {
                guard let self else { return }
                let s = self.place(t.seconds)
                self.mixTick()
                if self.player.timeControlStatus == .playing, !self.isPlaying { self.checkSoon() }
                // (a song that failed reads 0: the place it stopped at is kept for the retry)
                if s.isFinite && self.seekTarget == nil && !self.holding && self.currentAV?.status != .failed { self.position = s }
                self.sampleHeard()
                // (only a song that has been heard for some seconds shows that songs play again)
                if s.isFinite, s > self.movedAt, self.player.rate > 0 { self.movedOn += 1; if self.movedOn == 8 { self.failedInARow = 0 } }
                self.movedAt = s
                if s.isFinite && s >= 0 && s < 1e7 && Int(s) % 5 == 0 { self.saveSoon() } // the place in the song, kept every 5 s
                self.updateNowPlayingPosition(ifMoved: true)
                if Date().timeIntervalSince(self.lastReport) > 10 { self.report("Progress"); self.lastReport = Date() }
            }
        }
        rateObserver = player.observe(\.timeControlStatus, options: [.new]) { [weak self] p, _ in
            DispatchQueue.main.async {
                guard let self else { return }
                // only really playing counts: a stalled stream used to count as playing, so the lyrics carried on
                // as if the song moved while it had stopped (a half-lit line frozen in place)
                // A wait under a second (a song starting, a seek) changes nothing on screen.
                switch p.timeControlStatus {
                case .playing: self.isPlaying = true; self.stalled = false; self.stallTask?.cancel(); self.recoverTask?.cancel()
                case .paused: self.isPlaying = false; self.stalled = self.holding || (self.wantsPlay && self.seekWhenSaved != nil); self.recoverTask?.cancel(); self.maybeStalled()
                default: self.recoverSoon()
                }
                self.updateNowPlayingPosition()
            }
        }
    }

    // MARK: queue

    /// the queue is being replaced: a fetch still running for the old one must not add to the new one
    private func resetQueueState() {
        queueGeneration += 1
        fetchingMore = false
        pendingEnd = nil
    }

    /// (Plugin.startRadio)
    func radio(_ song: Item, _ rest: [Item], more: QueueMore?) {
        guard current?.id == song.id else { play([song] + rest, more: more); return }
        guard !rest.isEmpty else { return }
        resetQueueState()
        self.more = more
        queue = Array(queue[...index]) + rest
    }

    func play(_ songs: [Item], at start: Int = 0, more: QueueMore? = nil, shuffle: Bool = false) {
        guard !songs.isEmpty else { return }
        if Together.shared.on { Together.shared.replace(songs, at: max(0, min(start, songs.count - 1)), more: more); return }
        report("Stopped")
        resetQueueState()
        smoothChange = false
        self.more = more
        let want = max(0, min(start, songs.count - 1))
        // shuffle stays on from one album or playlist to the next: the songs after the chosen one come in a random order
        var songs = songs
        if shuffle { flashShuffle() }
        queue = songs
        // offline, a song not saved on the phone is passed over for the next one that is
        guard let first = playableIndex(from: want, step: 1) else { index = want; stop(); Confirm.shared.ask(Notice(title: "You're offline", message: "None of these songs are saved on this iPhone.")); return }
        index = first
        load()
    }

    /// The first song from `i` (going by `step`) that can play now: offline, only songs saved on the phone.
    func playableIndex(from i: Int, step: Int) -> Int? {
        var j = i
        while queue.indices.contains(j) {
            if Net.playable(queue[j]) { return j }
            j += step
        }
        return nil
    }

    /// A shuffled queue that keeps topping itself up with fresh songs as it runs low.
    func shuffle(_ songs: [Item], more: QueueMore? = nil) {
        play(songs.shuffled(), at: 0, more: more, shuffle: true)
    }

    /// Starts playing a handful of songs at once, then fetches the rest in the background and adds them, mixed, behind
    /// them (the shuffle buttons used to wait for every song before the first one played)
    func shuffleQuick(first: [Item], rest: @escaping () async -> [Item], more: QueueMore? = nil) {
        shuffle(first, more: more)
        let gen = queueGeneration
        Task {
            let got = await rest()
            await MainActor.run {
                // a new queue was started meanwhile: these songs belong to the old one
                guard gen == self.queueGeneration else { return }
                let have = Set(self.queue.map { $0.id })
                let fresh = got.filter { !have.contains($0.id) }.shuffled()
                if !fresh.isEmpty { self.queue.append(contentsOf: fresh) }
                if let auto = self.pendingEnd {
                    self.pendingEnd = nil
                    self.nextSong(auto: auto)
                }
            }
        }
    }

    /// Shuffle is an action, not a mode: it mixes the songs still to come once, and its button lights for a moment
    func toggleShuffle() {
        shuffleUpcoming()
        flashShuffle()
    }

    private var flashTask: Task<Void, Never>?
    /// `shuffleOn` only drives the button's pulse: it lights and grows a little, then settles back (about 0.45 s in all)
    private func flashShuffle() {
        flashTask?.cancel()
        withAnimation(.spring(response: 0.18, dampingFraction: 0.6)) { shuffleOn = true }
        flashTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: 220_000_000)
            if Task.isCancelled { return }
            withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { shuffleOn = false }
        }
    }

    /// Shuffle the songs still to come (the one playing and those already played stay where they are).
    func shuffleUpcoming() {
        guard index + 1 < queue.count else { return }
        let head = Array(queue[0...index])
        queue = head + Array(queue[(index + 1)...]).shuffled()
    }

    func cycleRepeat() {
        if Together.shared.press("repeat", ["repeat": repeatMode == "off" ? "all" : repeatMode == "all" ? "one" : "none"]) { return }
        repeatMode = repeatMode == "off" ? "all" : (repeatMode == "all" ? "one" : "off")
    }

    private func topUp() {
        guard let more = self.more, !fetchingMore, Together.shared.fills else { return }
        fetchingMore = true
        let gen = queueGeneration
        Task {
            let got = await more.next()
            await MainActor.run {
                // the queue was replaced while this fetch ran: its songs belong to the old queue
                guard gen == self.queueGeneration else { return }
                let have = Set(self.queue.map { $0.id })
                let fresh = got.filter { !have.contains($0.id) }
                if !fresh.isEmpty { self.queue.append(contentsOf: fresh) }
                self.fetchingMore = false
                if let auto = self.pendingEnd {
                    self.pendingEnd = nil
                    self.nextSong(auto: auto)
                }
            }
        }
    }

    func moreQueue() { topUp() }

    func jump(to i: Int, auto: Bool = false) {
        guard queue.indices.contains(i), Net.playable(queue[i]) else { return }
        if !auto, Together.shared.jump(to: i) { return }
        smoothChange = auto
        report("Stopped")
        index = i
        load()
    }

    /// Plays a song now, put in right after the playing one; the songs queued behind it stay (the web's playNow: a song from search).
    func playNow(_ it: Item) {
        if Together.shared.guest { Together.shared.add(it, Together.shared.may ? "now" : "last"); return }
        if queue.isEmpty || current == nil { play([it]); return }
        queue.insert(it, at: index + 1)
        jump(to: index + 1)
    }

    func enqueueNext(_ s: Item) { playNext(s) }
    func enqueueLast(_ s: Item) { addToQueue([s]) }

    func addToQueue(_ songs: [Item]) {
        if Together.shared.guest { for s in songs { Together.shared.add(s, "last") }; return }
        if queue.isEmpty { play(songs) } else { queue.append(contentsOf: songs); if awaiting { nextSong() } }
    }

    func playNext(_ song: Item) {
        if Together.shared.guest { Together.shared.add(song, "next"); return }
        if queue.isEmpty { play([song]); return }
        queue.insert(song, at: nextSpot)
        if awaiting { nextSong() }
    }
    /// right after the playing song; in a join after the one coming in, which plays on in any case
    private var nextSpot: Int { min(queue.count, index + (riding.map { !$0.shown && next?.id == $0.b.id } ?? false ? 2 : 1)) }

    /// A guest's song that is to come next: after those asked for earlier that still wait there.
    func guestNext(_ song: Item) {
        if queue.isEmpty { play([song]); return }
        var i = nextSpot
        while i < queue.count, Invite.before(queue[i], song) { i += 1 }
        queue.insert(song, at: i)
        if awaiting { nextSong() }
    }

    func remove(at i: Int) {
        guard queue.indices.contains(i) else { return }
        if i == index {
            // the playing song: the next one takes its place (the end of the queue stops playback)
            report("Stopped")
            smoothChange = false
            queue.remove(at: i)
            // (offline, songs not saved on the phone are skipped, as at the end of a song)
            guard let j = playableIndex(from: index, step: 1) else { queue = []; stop(); return }
            index = j
            load()
            return
        }
        queue.remove(at: i)
        if i < index { index -= 1 }
    }

    /// A song deleted from the server leaves the queue wherever it is. If it is the one playing, the next song plays; when
    /// nothing comes after it (it was the only song, or the last), playback stops and the queue is cleared.
    func removeEverywhere(_ id: String) {
        guard queue.contains(where: { $0.id == id }) else { return }
        let before = queue[..<min(index, queue.count)].filter { $0.id == id }.count
        let rest = queue.filter { $0.id != id }
        guard current?.id == id else {
            queue = rest
            index = max(0, index - before)
            return
        }
        let from = index - before // the song that came after the deleted one (offline, the next that is saved)
        guard let at = rest.indices.first(where: { $0 >= from && Net.playable(rest[$0]) }) else { stop(); return }
        report("Stopped")
        smoothChange = false
        player.pause()
        player.removeAllItems()
        currentAV = nil
        prepared = nil
        queue = rest
        index = at
        load()
    }

    func clearUpcoming() {
        guard queue.indices.contains(index) else { return }
        queue = [queue[index]]
        index = 0
    }

    func nextSong(auto: Bool = false) {
        if !auto, Together.shared.press("next") { return }
        // (the finished item has left the queue player: the song is loaded again)
        if auto && repeatMode == "one" { load(); return }
        // the next song that can play (offline, songs not saved on the phone are skipped)
        if let j = playableIndex(from: index + 1, step: 1) { jump(to: j, auto: auto); return }
        // at the end of an endless queue: wait for the songs on their way (topUp carries on from here)
        if fetchingMore { pendingEnd = auto; return }
        if repeatMode == "all", let j = playableIndex(from: 0, step: 1) { jump(to: j, auto: auto) }
        else if Together.shared.on { seeks += 1 } // (the server says what comes after the last song)
        else if Invite.shared.hosting { waitForSongs() }
        else if auto { report("Stopped"); load(autoplay: false); atEnd = true; seeks += 1 } // back at its start, stopped, though the bar stays at the end (not started and paused: that was heard, and told the server it was playing)
        else { stop() }
    }

    func previous() {
        if Together.shared.press("previous") { return }
        if !atEnd, now <= 3, index > 0, let j = playableIndex(from: index - 1, step: -1) { jump(to: j); return }
        // back to the start of this song, playing (also from a pause)
        seek(to: 0)
        play()
    }

    func toggle() {
        if Together.shared.toggle() { return }
        // a song still being fetched, or waiting out a dropped connection, shows Pause though the player itself is stopped:
        // the tap pauses it (it used to do nothing)
        let on = warming || holding || stalled || pendingStart != nil ? wantsPlay : player.timeControlStatus != .paused
        DebugLog.log("player", "\(on ? "pause" : "play") pressed at \(Int(now)) s, shown as \(isPlaying ? "playing" : "still")")
        if on { pause() } else { play() }
    }
    @ObservationIgnored private var checkTask: Task<Void, Never>?
    /// The button always shows what the player really does: looked at once more a moment after play or pause, and as the song moves.
    private func checkShown() {
        let real = player.timeControlStatus
        guard real != .waitingToPlayAtSpecifiedRate, !warming, !holding, pendingStart == nil, (real == .playing) != isPlaying else { return }
        DebugLog.log("player", "shown as \(isPlaying ? "playing" : "still") but wasn't: put right")
        isPlaying = real == .playing
        if isPlaying { stalled = false }
        updateNowPlayingPosition()
    }
    private func checkSoon() {
        checkTask?.cancel()
        checkTask = Task { @MainActor [weak self] in
            for _ in 0..<3 { try? await Task.sleep(for: .milliseconds(300)); guard !Task.isCancelled, let self else { return }; self.checkShown() }
        }
    }

    func play() {
        if Together.shared.goOn() { return }
        checkSoon()
        if waits { doneWaiting() }
        if atEnd { atEnd = false; seeks += 1 }
        wantsPlay = true
        interrupted = false
        if warming { loading = true; return } // it starts by itself once its first bytes are in
        // the song failed (no connection) while it was paused: asked for again, from the same place
        if current != nil, currentAV == nil || currentAV?.status == .failed { load(at: max(0, seekTarget ?? position)); return }
        activate()
        if seekWhenSaved != nil { stalled = true; return } // waiting for the place it was sent to: it starts there
        if pendingStart != nil { return } // still opening part way in: it starts once it is there
        player.play()
    }

    func pause() {
        Together.shared.stopHere() // (a film, headphones coming out: the others play on)
        checkSoon()
        wantsPlay = false
        if warming { loading = false }
        endHold()
        stallTask?.cancel()
        stalled = false
        mixPause()
        player.pause()
    }

    @ObservationIgnored private var audioOn = false
    /// Takes the phone's audio, the moment something is about to play.
    private func activate() {
        guard !audioOn else { return }
        audioOn = (try? AVAudioSession.sharedInstance().setActive(true)) != nil
    }

    func seek(to s: Double) {
        if Together.shared.seek(s) {
            if Together.shared.holding { seekToken += 1; seekTarget = max(0, s); position = max(0, s); seekStarts += 1; seeks += 1 }
            return
        }
        atEnd = false
        sampleHeard()
        heardT = -1 // the next sample starts counting again from wherever the seek lands
        // The song isn't there yet: still being fetched (warming), waiting to be tried again (holding), stopped by an error, or still
        // opening. The place is kept and shown, and the song opens at it. (It used to be lost: the song started from its beginning.)
        let opening = pendingStart != nil || currentAV?.status == .unknown
        if warming || holding || opening || currentAV == nil || currentAV?.status == .failed {
            if warming { warmStart = max(0, s) } else if opening { pendingStart = max(0, s); player.pause(); loading = wantsPlay }
            seekToken += 1
            seekTarget = max(0, s); position = max(0, s)
            seekStarts += 1; seeks += 1
            return
        }
        seekWhenSaved = nil
        let mark = mixMark
        dropMix(); needPrep() // (made ready again from the new place)
        // it is still coming: its place on the bar stays (it went for as long as the join took to be ready again)
        defer { if let mark, mark.id == current?.id, s < mark.from - 2 { mixMark = mark } }
        if riding != nil {
            // out of the join: the song on the screen goes on from its own file
            seekStarts += 1; seeks += 1
            if let it = current, let f = SongCache.shared.cached(it.id) { reopen(at: max(0, s), file: f) } else { load(autoplay: wantsPlay, at: max(0, s)) }
            return
        }
        // a song that is streaming can't skip to an exact place (an MP3 lands up to a second off, and the lyrics then run early
        // or late): it carries on from its saved copy, which can. Not saved yet: it moves over as soon as it is.
        if let it = current, onlineNow != it.id, !onFile {
            if let f = SongCache.shared.cached(it.id) {
                seekStarts += 1; seeks += 1
                reopen(at: max(0, s), file: f)
                return
            }
            realign = it.id
        }
        seekStarts += 1
        position = max(0, s)
        if let it = current, onlineNow == it.id, savedOnline.contains(it.id) { reopen(at: max(0, s)) } else { land(at: max(0, s)) }
        seeks += 1
    }

    /// Moves the player to a place. Until it is really there, `now` says the place, so the bar and the lyrics stay on it: a part of
    /// the song that isn't loaded yet used to send them back to the old place, or on from it.
    private func land(at s: Double) {
        seekToken += 1
        let tok = seekToken
        seekTarget = s
        let id = current?.id
        player.seek(to: CMTime(seconds: s, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            DispatchQueue.main.async {
                guard let self, tok == self.seekToken, self.current?.id == id else { return }
                if self.landed(s) { self.arrived() } else { self.waitForPlace(s, tok) }
            }
        }
        // an online song's file is still coming in on the server: the player can sit on such a seek without ever answering
        if let id, onlineNow == id {
            DispatchQueue.main.asyncAfter(deadline: .now() + 2) { [weak self] in
                guard let self, tok == self.seekToken, self.current?.id == id, self.seekTarget != nil else { return }
                if self.landed(s) { self.arrived() } else { self.waitForPlace(s, tok) }
            }
        }
    }

    @ObservationIgnored private var askedAgain = -9
    private func landed(_ s: Double) -> Bool {
        let t = player.currentTime().seconds
        return t.isFinite && abs(t - s) < 1.5
    }

    private func arrived() {
        seekTarget = nil
        seeks += 1
        if wantsPlay, !interrupted, player.timeControlStatus == .paused { activate(); player.play() }
    }

    /// The place can't be reached in what is loaded: the song stops there and waits, instead of playing on from the old place. An
    /// online song goes on from its library copy the moment it is saved (onSaved); any other is asked for again at that place.
    private func waitForPlace(_ s: Double, _ tok: Int) {
        guard let it = current else { return }
        guard onlineNow == it.id else {
            if askedAgain == tok - 1 { arrived() } else { load(autoplay: wantsPlay, at: s); askedAgain = seekToken } // (once: then it plays from where it could get to)
            return
        }
        if savedOnline.contains(it.id) { reopen(at: s); return }
        guard seekWhenSaved == nil else { return }
        DebugLog.log("player", "waiting to be saved, to go to \(Int(s)) s")
        seekWhenSaved = s
        player.pause()
        isPlaying = false; stalled = wantsPlay
        // never saved: on from where it was, rather than silence
        DispatchQueue.main.asyncAfter(deadline: .now() + 60) { [weak self] in
            guard let self, tok == self.seekToken, self.seekWhenSaved != nil else { return }
            self.seekWhenSaved = nil; self.stalled = false
            self.arrived()
        }
    }

    /// the playing song's own file on the phone is what plays (not a stream)
    private var onFile: Bool { (currentAV?.asset as? AVURLAsset)?.url.isFileURL ?? false }
    /// the streaming song was skipped in: its saved copy takes over once it is in, so the lyrics line up
    @ObservationIgnored private var realign: String?
    private func songSaved(_ id: String) {
        if Together.shared.on {
            guard loose == id else { return }
            loose = nil
            if current?.id == id, !onFile { DebugLog.log("together", "on from its saved copy"); Together.shared.again() }
            return
        }
        if next?.id == id, prepared?.id != id { needPrep() } // (an outside song that couldn't be loaded ahead until now)
        guard realign == id else { return }
        realign = nil
        guard current?.id == id, !onFile, pendingStart == nil, let f = SongCache.shared.cached(id) else { return }
        reopen(at: now, file: f)
    }

    func stop() {
        if Together.shared.on { Together.shared.leave() }
        report("Stopped")
        hush?.stop(); hush = nil; waits = false; atEnd = false
        resetQueueState()
        warmTask?.cancel(); warming = false
        endHold()
        stallTask?.cancel()
        stalled = false
        more = nil
        wantsPlay = false
        loading = false
        artworkTask?.cancel(); artworkTask = nil
        endRide()
        player.pause()
        player.removeAllItems()
        currentAV = nil
        prepared = nil
        pruneTees()
        queue = []
        index = 0
        position = 0
        duration = 0
        showFull = false
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    func toggleFavourite() {
        guard let it = current else { return }
        Favs.toggle(it)
    }

    // MARK: loading

    /// Where a song is played from: its saved copy, else a stream (`original`: the file as it is; otherwise mp3 / aac as they are
    /// and anything the phone can't play as an mp3)
    /// `ahead`: the next song, loaded before it plays; the request says so (`prefetch=1`) so the server doesn't take it as a play
    /// (it files a Discover song only when POST /Sessions/Playing says it started).
    private func source(_ it: Item, original: Bool, ahead: Bool = false) -> URL? {
        if !original, let c = SongCache.shared.cached(it.id) { return c }
        let flag: Any? = ahead ? 1 : nil
        // an online-only song: the plugin serves it on the plain stream
        // Discover songs not filed yet too: the server starts sending while it downloads (docs: stream start, 2026-12-19)
        if original || isOnline(it) { return Api.keyed("/Audio/\(it.id)/stream", ["static": true, "deviceId": Session.shared.deviceId, "prefetch": flag]) }
        return Api.keyed("/Audio/\(it.id)/universal", [
            // FLAC, ALAC and WAV as they are too: a song the server converts comes with no length, which failed here first
            // and then played the original anyway, late and with a gap before it
            "userId": Api.uid, "deviceId": Session.shared.deviceId, "container": "mp3,aac,m4a|aac,m4b|aac,mp4|aac,flac,wav,m4a|alac",
            "transcodingContainer": "mp3", "transcodingProtocol": "http", "audioCodec": "mp3", "maxStreamingBitrate": 10_000_000,
            "prefetch": flag,
        ])
    }

    /// Watches an item that is (or is about to be) the playing one: its end, and whether it plays.
    private func attach(_ avItem: AVPlayerItem, _ it: Item) {
        if riding?.item !== avItem { equalise(avItem, it.id) }
        // a song sent with no length never starts unless the player may buffer first; every other one starts at once
        player.automaticallyWaitsToMinimizeStalling = chunked.contains(it.id)
        if let o = endObserver { NotificationCenter.default.removeObserver(o) }
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: avItem, queue: .main) { [weak self] _ in
            // an item that was already replaced (the person jumped to another song) says nothing more
            MainActor.assumeIsolated {
                guard let self, self.currentAV === avItem else { return }
                self.ended()
            }
        }
        // an online song's download cut partway: the player stops with an error, not a short file
        if let o = cutObserver { NotificationCenter.default.removeObserver(o) }
        cutObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemFailedToPlayToEndTime, object: avItem, queue: .main) { [weak self] n in
            let e = n.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? Error
            MainActor.assumeIsolated {
                guard let self, self.currentAV === avItem else { return }
                self.failed(it, avItem, e)
            }
        }
        statusObserver = avItem.observe(\.status, options: [.initial, .new]) { [weak self] i, _ in
            DispatchQueue.main.async {
                guard let self, self.currentAV === i else { return }
                if i.status == .failed { self.failed(it, i, i.error); return }
                if i.status != .unknown { self.loading = false }
                if i.status == .readyToPlay {
                    if let s = self.pendingStart {
                        self.pendingStart = nil
                        self.land(at: s) // it starts once it is at its place (not a moment of the song's beginning first)
                    }
                    let d = i.duration.seconds, r = Self.length(d, it)
                    if d.isFinite && d > 0, self.riding?.item !== i {
                        self.duration = r
                        // (it ended there, and then played minutes of nothing)
                        if d > r { i.forwardPlaybackEndTime = CMTime(seconds: r, preferredTimescale: 48000) }
                    }
                }
            }
        }
    }

    /// How long a song really is. An MP4 made in pieces is read as twice its length by the player: the server's is taken then.
    static func length(_ d: Double, _ it: Item) -> Double { it.seconds > 5 && d > it.seconds * 1.05 + 2 ? it.seconds : d }

    // MARK: a song that stops with an error

    /// waiting to try the song again after its connection dropped (the buttons show Pause, as while it loads)
    @ObservationIgnored private var holding = false
    @ObservationIgnored private var holdTask: Task<Void, Never>?
    /// how often this song was tried again at this place: a new song, or getting further into it, starts the count again
    @ObservationIgnored private var held: (id: String, at: Double, n: Int) = ("", 0, 0)
    /// songs the server converts as it sends them (no length known): played straight from it, not through StreamTee
    @ObservationIgnored private var chunked: Set<String> = []

    private func endHold() { holding = false; holdTask?.cancel(); holdTask = nil }

    /// The connection was the problem, not the song.
    private static func isNetwork(_ e: Error?) -> Bool {
        let codes: Set<Int> = [NSURLErrorNotConnectedToInternet, NSURLErrorNetworkConnectionLost, NSURLErrorTimedOut, NSURLErrorCannotConnectToHost,
                               NSURLErrorCannotFindHost, NSURLErrorDNSLookupFailed, NSURLErrorDataNotAllowed, NSURLErrorInternationalRoamingOff,
                               NSURLErrorSecureConnectionFailed]
        var n = e.map { $0 as NSError }
        while let x = n {
            if x.domain == NSURLErrorDomain && codes.contains(x.code) { return true }
            n = x.userInfo[NSUnderlyingErrorKey] as? NSError
        }
        return false
    }

    /// The playing song stopped with an error. A dropped connection waits and carries on from the same place (it used to start
    /// again from the beginning, or skip); a song that really won't play is tried another way, then passed over.
    private func failed(_ it: Item, _ item: AVPlayerItem, _ error: Error?) {
        guard !holding, current?.id == it.id else { return }
        // (iOS started its sound service again: nothing is wrong with the song, see soundLost)
        if (error as? AVError)?.code == .mediaServicesWereReset { DebugLog.log("player", "failed: the sound service"); return }
        if reopenAfterCut(it) { return }
        let at = max(0, seekTarget ?? position)
        DebugLog.log("player", "failed at \(Int(at)) s: \((error as NSError?).map { "\($0.domain) \($0.code)" } ?? "?")")
        if (item.asset as? AVURLAsset)?.url.isFileURL == true {
            // a saved copy that will not play is forgotten, and not saved again
            SongCache.shared.drop(it.id, unplayable: true)
            load(autoplay: wantsPlay, at: at)
            return
        }
        // StreamTee found the server is converting this one: played straight from it
        if let t = tees[ObjectIdentifier(item)], t.noLength, chunked.insert(it.id).inserted { load(autoplay: wantsPlay, at: at); return }
        if Self.isNetwork(error) || !Net.shared.online {
            guard wantsPlay else { loading = false; return } // paused: asked for again when play is pressed
            hold(it, at: at)
            return
        }
        if !triedUniversal { load(universal: true, autoplay: wantsPlay, at: at); return }
        failedInARow += 1
        // a few songs in a row that will not play: stop here, paused, instead of skipping through the whole queue
        if failedInARow >= 3 || !wantsPlay { loading = false; wantsPlay = false; player.pause(); return }
        nextSong()
    }

    @ObservationIgnored private var stallTask: Task<Void, Never>?
    /// a call or another app has the audio
    @ObservationIgnored private var interrupted = false

    /// The player stopped by itself. When the sound runs out before more has come in, iOS just pauses, with no error and no
    /// restart: the song used to stay stopped. It carries on as soon as there is more (or from the saved copy); if the
    /// download has died, or nothing comes for 12 s, the song is asked for again from here.
    private func maybeStalled() {
        guard wantsPlay, !holding, !warming, pendingStart == nil, seekWhenSaved == nil, !interrupted, let it = current, let item = currentAV else { return }
        stallTask?.cancel()
        stallTask = Task { @MainActor [weak self] in
            // (12 s with nothing new: a slow download that is still coming in is waited for, asking again would start it over)
            var n = 0, quiet = 0, had = -1.0
            while quiet < 25 {
                try? await Task.sleep(nanoseconds: n == 0 ? 250_000_000 : 500_000_000)
                guard !Task.isCancelled, let self, self.wantsPlay, !self.holding, !self.warming, self.pendingStart == nil, self.seekWhenSaved == nil, !self.interrupted,
                      self.currentAV === item, self.current?.id == it.id, self.player.timeControlStatus == .paused,
                      item.status == .readyToPlay, self.duration - self.now > 1.5 else { return }
                if n == 0 { self.stalled = true; self.isPlaying = false; DebugLog.log("player", "ran dry at \(Int(self.now)) s") }
                if !self.onFile, let f = SongCache.shared.cached(it.id) { self.reopen(at: self.now, file: f); return }
                if self.tees[ObjectIdentifier(item)]?.isBroken == true { break }
                let ready = item.loadedTimeRanges.contains { let r = $0.timeRangeValue; return r.start.seconds <= self.now + 0.1 && r.end.seconds > self.now + 1 }
                if ready, item.isPlaybackLikelyToKeepUp || item.isPlaybackBufferFull { self.activate(); self.player.play(); return }
                let have = self.tees[ObjectIdentifier(item)].map { Double($0.received) } ?? item.loadedTimeRanges.reduce(0) { $0 + $1.timeRangeValue.duration.seconds }
                quiet = have > had ? 0 : quiet + 1
                had = have; n += 1
            }
            self?.failed(it, item, URLError(.networkConnectionLost))
        }
    }

    /// Tries the song again from where it stopped, after 2, 4, 6... seconds. After six tries it waits for the connection to
    /// come back (Net calls recover) or for play to be pressed.
    private func hold(_ it: Item, at: Double) {
        held = held.id == it.id && abs(at - held.at) < 5 ? (it.id, at, held.n + 1) : (it.id, at, 1)
        position = at
        loading = false
        guard held.n <= 6 else { stalled = false; isPlaying = false; return }
        holding = true; stalled = true; isPlaying = false
        Net.shared.verify()
        let wait = Double(held.n) * 2
        holdTask?.cancel()
        holdTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(wait * 1e9))
            guard !Task.isCancelled, let self, self.holding, self.wantsPlay, self.current?.id == it.id else { return }
            self.load(at: max(0, self.position)) // (moved by a seek meanwhile)
        }
    }

    /// StreamTee: the song waiting behind the playing one is converted by the server, so it is queued again without it (no gap).
    private func teeHasNoLength(_ id: String) {
        guard let p = prepared, p.id == id else { return }
        chunked.insert(id)
        player.remove(p.item); prepared = nil; pruneTees()
        prepareNext()
    }

    /// the current song is an online one whose first bytes are being waited for: nothing is in the player yet
    @ObservationIgnored private var warming = false
    /// where it will start: moved by a seek (a lyric tapped) while it is being fetched
    @ObservationIgnored private var warmStart = 0.0

    private func load(universal: Bool = false, autoplay: Bool = true, at start: Double = 0) {
        adrift = false
        if atEnd { atEnd = false }
        hush?.stop(); hush = nil; waits = false
        guard let it = current else { return }
        endHold()
        stallTask?.cancel()
        stalled = false
        warming = false
        // an online song not downloaded yet: the server says 503 "retry" until its first bytes are in, which AVPlayer takes as a
        // failure. Its first bytes are waited for here (about 2-3 s), then it loads as usual and starts at once.
        if !universal, needsWarm(it), let url = source(it, original: false) {
            warmTask?.cancel()
            endRide()
            player.pause(); player.removeAllItems(); currentAV = nil; prepared = nil; pruneTees()
            duration = it.seconds; position = start; loading = autoplay; wantsPlay = autoplay
            warming = true; warmStart = start; pendingStart = nil
            seekToken += 1; seekTarget = start; seekWhenSaved = nil
            setNowPlaying(it)
            let id = it.id, at = index
            warmTask = Task { @MainActor [weak self] in
                let ok = await Self.waitForStream(url)
                guard !Task.isCancelled, let self, self.index == at, self.current?.id == id else { return }
                self.warming = false
                self.warmed.insert(id)
                if ok { self.load(autoplay: self.wantsPlay, at: self.warmStart) } else { self.load(universal: true, autoplay: self.wantsPlay, at: self.warmStart) }
            }
            return
        }
        warmTask?.cancel()
        seekTarget = nil
        seekToken += 1 // a move still under way in the item before says nothing about this one (repeat one, moved to its very end)
        endRide()
        // `universal` here means the second try: the original file as it is
        triedUniversal = universal
        guard let url = source(it, original: universal) else { return }
        SongCache.shared.precache(queue, from: index, notOnServer: discoverIds.subtracting(savedOnline))
        let avItem = universal ? AVPlayerItem(url: url) : makeItem(it, url: url)
        movedOn = 0; movedAt = -1
        currentAV = avItem
        attach(avItem, it)
        startHeard(it, avItem)
        duration = it.seconds
        position = 0
        loading = true
        if more != nil && queue.count - index <= 5 { topUp() }
        prepared = nil
        player.removeAllItems()
        player.insert(avItem, after: nil)
        prepareNext()
        pruneTees()
        pendingStart = start > 0 ? start : nil
        realign = nil
        if start > 0 { position = start; seekTarget = start; seekToken += 1 }
        wantsPlay = autoplay
        // (opened part way in: it plays once it has moved to its place, see attach)
        if autoplay { activate(); if start > 0 { player.pause() } else { player.play() }; report("Playing") } else { player.pause(); isPlaying = false }
        lastReport = Date()
        saveSoon()
        setNowPlaying(it)
        refreshIfDiscover(it)
        watchOnline(it)
        Task { _ = await LyricsStore.shared.load(it) } // lyrics ready before the screen opens
        // the next song's too, but only of a song the server has: asking for an online one's lyrics makes the server
        // download and file it, so it showed in Recently downloaded without ever being played
        if let n = next, !isOnline(n) { Task { _ = await LyricsStore.shared.load(n) } }
    }

    /// The song ended. If the next one was waiting behind it, the queue player is already playing it with no gap: it is taken
    /// on as the current song. Otherwise (repeat one, the end of the queue, a next song that changed) it goes the usual way.
    private func ended() {
        if endedEarly() { return }
        if repeatMode != "one", let p = prepared, let n = next, p.id == n.id, player.currentItem === p.item {
            endRide()
            takeOn(n, p.item)
            return
        }
        nextSong(auto: true)
    }

    /// A song that says it ended though much of it is left was cut short: it is opened again from there, once. Songs that end as soon as
    /// they start stop the queue after a few (it ran through to its last song, one after the other).
    private func endedEarly() -> Bool {
        guard let it = current, let item = currentAV, it.seconds > 20 else { return false }
        let at = place(item.currentTime().seconds)
        guard at.isFinite, at < it.seconds - max(10, it.seconds * 0.1) else { cutShort = nil; return false }
        // (played to the end of what there is: the song is only shorter than the server says)
        if movedOn >= 6, item.duration.seconds.isFinite, item.duration.seconds - item.currentTime().seconds < 1 { return false }
        DebugLog.log("player", "ended at \(Int(at)) of \(Int(it.seconds)) s\(riding != nil ? ", in a mix" : ""), heard \(movedOn / 2) s\(cutShort == it.id ? ", again" : "")")
        if cutShort != it.id { cutShort = it.id; load(autoplay: wantsPlay, at: max(0, at)); return true }
        guard movedOn < 6 else { return false }
        failedInARow += 1
        guard failedInARow >= 3 else { return false }
        loading = false; wantsPlay = false; load(autoplay: false)
        return true
    }

    /// iOS started its sound service again: every player from before is dead, and every song opened in one fails at once.
    private func soundLost() {
        DebugLog.log("player", "the sound service was started again")
        let play = wantsPlay, at = max(0, seekTarget ?? position)
        endRide()
        if let o = timeObserver { player.removeTimeObserver(o) }
        rateObserver = nil
        player.removeAllItems()
        player = AVQueuePlayer(); prepared = nil; currentAV = nil
        hook()
        audioOn = false
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
        if current != nil { load(autoplay: play, at: at) }
    }

    /// The next song is the one playing now, with no gap: it becomes the current one. `mixed`: the song before was left through a join.
    private func takeOn(_ n: Item, _ item: AVPlayerItem, mixed: Bool = false) {
        report("Stopped", ended: mixed)
        smoothChange = true
        if mixed { riding?.shown = true; if mixMark != nil { mixMark = nil } } // (the same song may come twice: its mark is not the second one's)
        index += 1
        prepared = nil
        movedOn = 0; movedAt = -1
        currentAV = item
        item.preferredForwardBufferDuration = 0 // playing now: buffer as much as the player likes
        triedUniversal = false
        pruneTees()
        attach(item, n)
        startHeard(n, item)
        duration = n.seconds
        position = 0
        SongCache.shared.precache(queue, from: index, notOnServer: discoverIds.subtracting(savedOnline))
        if more != nil && queue.count - index <= 5 { topUp() }
        report("Playing")
        lastReport = Date()
        setNowPlaying(n)
        refreshIfDiscover(n)
        watchOnline(n)
        if let nn = next, !isOnline(nn) { Task { _ = await LyricsStore.shared.load(nn) } }
        prepareNext()
    }

    // MARK: at the same moment as other devices (Together)

    /// Where the song that sounds really is, read off its own clock; nil: it doesn't play, or is on its way to another place.
    var exact: Double? {
        guard let av = currentAV, player.currentItem === av, player.timeControlStatus == .playing, seekTarget == nil, pendingStart == nil, let c = av.timebase else { return nil }
        let host = CMClockGetHostTimeClock(), t = CMSyncConvertTime(CMClockGetTime(host), from: host, to: c).seconds
        return t.isFinite ? t : nil
    }
    @ObservationIgnored private var startToken = 0
    var fromFile: Bool { onFile }
    /// the mix that plays, by its clip (also through the rest of the second song); nil: a song by itself
    var rides: String? { riding?.join.key }
    /// the mix is set to begin, or has silently
    func mixBegins(_ clip: String) -> Bool { mix.map { $0.armed && $0.join.key == clip } ?? false }
    func within(_ s: Double) -> Double { spot(s) }
    /// the mix that waits here is offered to the others, as soon as it can be
    func offerMix() { if let m = mix, let a = current, a.id == m.a, next?.id == m.b.id { Together.shared.ready(a, m.b, m.join.key, out: m.join.outA) } }
    /// (the server has another clip for these songs by now)
    func forgetMix(_ all: Bool) { if all { found = [] } }
    /// a stream was sent to a place: where it lands is up to a second off what it says, so its saved copy takes over as soon as it is in
    @ObservationIgnored private var loose: String?
    /// since when its place can't be reached in what has come in
    @ObservationIgnored private var unreached: (id: String, since: Double)?
    /// Starts the song so that it is where `place` says at every moment (`place`: a moment of this phone's clock in ms to a place in s),
    /// at `from` at the earliest. False: it couldn't, or something else was asked of it meanwhile.
    func start(from: Double, _ place: @escaping (Double) -> Double) async -> Bool {
        startToken += 1
        let tok = startToken
        guard let av = currentAV, player.currentItem === av, let song = current else { return false }
        if !onFile, riding == nil, SongCache.shared.cached(song.id) != nil { go(to: index, at: max(0, place(max(from, ServerClock.host())))); return false }
        func same() -> Bool { startToken == tok && currentAV === av && !Task.isCancelled }
        for _ in 0..<400 where av.status == .unknown { try? await Task.sleep(for: .milliseconds(20)); if !same() { return false } }
        guard av.status == .readyToPlay else { return false }
        if player.rate != 0 { player.pause() }
        activate(); wantsPlay = true
        player.automaticallyWaitsToMinimizeStalling = false
        var t = max(from, ServerClock.host() + 350)
        let s = max(0, place(t))
        let shown = self.place(s) // (in a mix: the place in the song on the screen)
        pendingStart = nil; seekToken += 1; seekTarget = shown; position = shown; seeks += 1
        _ = await player.seek(to: Mix.t(s), toleranceBefore: .zero, toleranceAfter: .zero)
        guard same() else { return false }
        let there = player.currentTime().seconds
        if s > 0.02, !onFile, riding == nil { if loose != song.id { DebugLog.log("together", "streams: fetched whole") }; loose = song.id; if !isOnline(song) { SongCache.shared.fetch(song) } }
        if abs(there - s) > 0.05 || !there.isFinite {
            // what has come in doesn't reach that far: silent until it does or the song is saved, but not for long
            if unreached?.id != song.id { unreached = (song.id, ServerClock.host()); DebugLog.log("together", String(format: "asked for %.1f s, got %.1f", s, there)) }
            if ServerClock.host() - (unreached?.since ?? 0) < 8000 { seekTarget = nil; return false }
        } else { unreached = nil }
        _ = await player.preroll(atRate: 1)
        guard same() else { return false }
        t = max(t, ServerClock.host() + 40) // (the preparing took longer than thought: it comes in a little later, further on)
        player.setRate(1, time: Mix.t(max(0, place(t))), atHostTime: CMTime(seconds: t / 1000, preferredTimescale: 1_000_000))
        try? await Task.sleep(for: .milliseconds(max(0, t - ServerClock.host()) + 20))
        guard same() else { return false }
        seekTarget = nil; loading = false; seeks += 1
        return true
    }
    #if DEBUG
    var speed: Float { player.rate }
    #endif
    func cancelStart() { startToken += 1 }
    var canStart: Bool { !warming && currentAV?.status == .readyToPlay && player.currentItem === currentAV }
    /// what sounds isn't the song the queue says: the one before belongs to a queue that has been replaced (the shared song has to be opened)
    @ObservationIgnored private(set) var adrift = false
    /// The queue as the server has it. `i`: where the song that plays is in it now.
    func follow(_ q: [Item], at i: Int?) {
        if q.isEmpty { queueGeneration += 1; report("Stopped"); player.pause(); player.removeAllItems(); currentAV = nil; prepared = nil }
        fetchingMore = false; pendingEnd = nil; atEnd = false
        queue = q
        index = i ?? min(index, max(0, q.count - 1))
        if i == nil { adrift = !q.isEmpty }
        if more != nil, q.count - index <= 5 { topUp() }
    }
    /// Another song, made ready at a place but not started.
    func go(to i: Int, at s: Double) {
        guard queue.indices.contains(i) else { return }
        smoothChange = false
        if !adrift { report("Stopped") }
        adrift = false
        index = i
        if queue[i].id != "none", Net.playable(queue[i]) { load(autoplay: false, at: max(0, s)); return }
        // (a song this account may not hear, or offline: silent until the next one)
        endRide(); player.pause(); player.removeAllItems(); currentAV = nil; prepared = nil; pruneTees()
        duration = queue[i].seconds; position = s; isPlaying = false; loading = false
        setNowPlaying(queue[i])
    }
    /// Still, at a place.
    func rest(at s: Double) {
        if player.rate != 0 || wantsPlay { startToken += 1; pause() }
        if riding != nil {
            if canStart, let t = currentAV?.currentTime().seconds, abs(t - s) > 0.05 { player.seek(to: Mix.t(s), toleranceBefore: .zero, toleranceAfter: .zero); position = place(s); seeks += 1 }
            return
        }
        if canStart, seekTarget == nil, abs(now - s) > 0.05 { position = s; land(at: s); seeks += 1 }
    }
    func followRepeat(_ r: String) { let m = r == "none" ? "off" : r; if repeatMode != m { repeatMode = m } }
    /// On from another place, with no gap: `place` says where it should be at a time of the phone's clock.
    func slip(_ place: (Double) -> Double) {
        let t = ServerClock.host() + 60
        player.automaticallyWaitsToMinimizeStalling = false
        player.setRate(1, time: Mix.t(max(0, place(t))), atHostTime: CMTime(seconds: t / 1000, preferredTimescale: 1_000_000))
    }
    /// the next mix is set to begin by where this song is now: not moved any more
    var arming: Bool { mix?.armed == true }
    /// what the play button shows
    var showsPause: Bool { Together.shared.plays ?? (isPlaying || loading || stalled) }
    /// a little faster or slower for a moment, too little to be heard
    func nudge(_ rate: Float) { if player.timeControlStatus == .playing, player.rate != rate { player.rate = rate } }

    // MARK: songs that run into one another (Crossfade.swift)

    /// the place in the song on the screen when the player is at `t`
    private func place(_ t: Double) -> Double {
        guard let r = riding else { return t }
        return r.shown ? r.join.words(second: t) : r.join.steady(first: t)
    }
    /// the place in the song `d` seconds from now. In a join that isn't `now` + d: the first song may repeat its last bar
    func ahead(_ d: Double) -> Double {
        guard let r = riding, seekTarget == nil, pendingStart == nil else { return now + d }
        let t = player.currentTime().seconds
        guard t.isFinite else { return now + d }
        return r.shown ? r.join.words(second: t + d) : r.join.first(min(t + d, r.turnAt - 0.001))
    }
    /// a song that comes in cut up, or not at all yet: the place it will play on from (nil: it plays)
    func lead(_ song: String?) -> Double? {
        guard let x = blend, let r = riding, let song, song == x.b.id, x.a.id != song else { return nil }
        let t = r.item.currentTime().seconds
        return t.isFinite && t + Lyr.ahead < r.join.starts ? r.join.second(r.join.starts) : nil
    }
    /// the place in this song from which its singer is silent in the join under way (nil: sung on)
    func hush(_ song: String?) -> Double? {
        guard let r = riding, let song, r.a == song, r.b.id != song else { return nil }
        return r.join.hush
    }
    /// the bar of this song that repeats in the join under way, and whether it is going round (`d` seconds from now)
    func loop(_ d: Double) -> (from: Double, to: Double, on: Bool)? {
        guard let r = riding, !r.shown, let l = r.join.loop, seekTarget == nil else { return nil }
        return (l.from, l.to, player.currentTime().seconds + d >= l.clip)
    }
    /// where a place in the current song is in what plays
    private func spot(_ s: Double) -> Double { riding.map { $0.join.item(s) } ?? s }

    /// The join between this song and the next is asked for, or one asked for before is dropped, whenever either changes.
    private func mixSoon() {
        fileNext(); tellMixes()
        if let r = riding, !r.shown { return } // one is under way: it plays on
        var pair: String?
        if let x = current, let y = next, Together.shared.on ? Together.shared.wantsMix(x, y) : Settings.shared.crossfade, Mixes.supported, repeatMode != "one", let a = current, let b = next, !isOnline(a), !isOnline(b) || holds, currentAV != nil, !Self.albumOrder(a, b) { pair = a.id + "|" + b.id }
        if pair == nil, mixMark != nil { mixMark = nil }
        if pair == mixPair { if let m = mix, let a = current { Together.shared.ready(a, m.b, m.join.key, out: m.join.outA) }; return }
        let mark = mixMark
        dropMix()
        mixPair = pair
        if let pair, let mark, mark.id == current?.id, found.contains(where: { $0.pair == pair }) { mixMark = mark }
        guard let pair, let a = current, let b = next else { return }
        mixTask = Task { @MainActor [weak self] in
            await self?.findMix(a, b, pair)
            guard let self, !Task.isCancelled, self.mixPair == pair, self.mix == nil else { return }
            if self.mixMark != nil { self.mixMark = nil } // none after all
            Together.shared.ready(a, b, nil)
        }
        aheadTask = Task { @MainActor [weak self] in await self?.mixAhead(a, b, pair) }
    }

    /// The songs whose joins are wanted, the playing one first: up to five, as far as the server has them. Empty: none are.
    private func mixIds() -> [String] {
        guard Mixes.supported, repeatMode != "one", currentAV != nil, !atEnd, queue.indices.contains(index),
              Together.shared.on ? Together.shared.host && Together.shared.mixing : Settings.shared.crossfade else { return [] }
        var l = Array(queue[index...].prefix(5).prefix { holds || !isOnline($0) })
        while l.count > 1, Self.albumOrder(l[l.count - 2], l[l.count - 1]) { l.removeLast() } // (never joined)
        return l.count > 1 ? l.map(\.id) : []
    }
    @ObservationIgnored private var tellTask: Task<Void, Never>?
    @ObservationIgnored private var toldMixes: (ids: [String], paused: Bool, place: Double, when: Date)?
    /// what the server last said about the songs to come
    @ObservationIgnored private var aheadPlans: Mixes.Ahead?
    /// Tells the server which songs come next, so their joins are made in time: once the person has stayed on a song for a moment,
    /// and again when the queue, the place or pause changes.
    private func tellMixes() {
        guard Mixes.queues else { return }
        tellTask?.cancel()
        tellTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(2))
            guard let self, !Task.isCancelled else { return }
            let ids = self.mixIds(), paused = !self.isPlaying && !self.wantsPlay
            if let t = self.toldMixes {
                let there = t.place + (t.paused ? 0 : Date().timeIntervalSince(t.when))
                if t.ids == ids, ids.isEmpty || t.paused == paused && abs(there - self.now) < 3 { return }
            } else if ids.isEmpty || paused { return } // (nothing has played yet)
            await self.sendMixes(ids, paused)
        }
    }
    @discardableResult private func sendMixes(_ ids: [String], _ paused: Bool) async -> Mixes.Ahead? {
        let at = now, before = toldMixes, had = holds
        toldMixes = (ids, paused, at, Date())
        let a = await Mixes.queue(ids, at: at, paused: paused)
        if had, !holds { DebugLog.log("mix", "this server doesn't fetch outside songs ahead"); mixSoon() }
        if let a { aheadPlans = a; take(a) } else if Mixes.queues, toldMixes?.ids == ids { toldMixes = before } // (no answer: said again at the next change)
        return a
    }
    /// The server fetches the next songs the library lacks to mix them, without filing them (a room's are filed: every phone needs them)
    private var holds: Bool { Mixes.holds && !Together.shared.on }
    /// Those it has are saved on the phone, too.
    private func take(_ a: Mixes.Ahead) {
        guard holds else { return }
        for (x, y) in zip(queue[index...], queue[index...].dropFirst()).prefix(2) where isOnline(y) {
            guard let p = a.plan(x.id, y.id) else { continue }
            if let path = p.heldB { SongCache.shared.hold(y, path, size: p.sizeB) }
            else if p.status == "ready" { onSaved(y.id) } // (somebody has had it filed since)
        }
    }
    /// The join of the playing song and the next, from the answer about the whole queue, or asked for by itself: an older server, or
    /// somebody listening along (only the host says what comes next).
    private func plan(_ a: Item, _ b: Item) async -> MixPlan? {
        let ids = mixIds()
        if Mixes.queues, ids.count > 1, ids[0] == a.id, ids[1] == b.id, let p = await sendMixes(ids, !isPlaying && !wantsPlay)?.plan(a.id, b.id) { return p }
        return Task.isCancelled ? nil : await Mixes.ask(a.id, b.id)
    }

    @ObservationIgnored private var placeTask: Task<Void, Never>?
    /// the song the server was last told is playing; nil once told it stopped
    @ObservationIgnored private var reported: String?
    /// A skip within the song, pause and play are reported at once, not with the next regular report: the server works out from it
    /// how soon a join is needed.
    private func tellPlace() {
        tellMixes()
        placeTask?.cancel()
        placeTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .milliseconds(600))
            guard let self, !Task.isCancelled, let r = self.reported, r == self.current?.id, Date().timeIntervalSince(self.lastReport) > 1 else { return }
            self.report("Progress"); self.lastReport = Date()
        }
    }

    /// neighbouring tracks of an album, in its order: they stay as they were made
    private static func albumOrder(_ a: Item, _ b: Item) -> Bool {
        guard let x = a.albumId, x == b.albumId, let i = a.indexNumber, let j = b.indexNumber else { return false }
        let d = a.parentIndexNumber ?? 1, e = b.parentIndexNumber ?? 1
        return d == e ? j == i + 1 : e == d + 1 && j == 1
    }

    private func findMix(_ a: Item, _ b: Item, _ pair: String) async {
        func alive() -> Bool { !Task.isCancelled && mixPair == pair && current?.id == a.id }
        if let s = staleSong, s != a.id { staleSong = nil; _ = SongCache.shared.renew(s) }
        func wait(_ s: Double) async -> Bool { try? await Task.sleep(nanoseconds: UInt64(s * 1e9)); return alive() }
        let j: MixJoin, clip: URL
        if let k = found.last(where: { $0.pair == pair }), k.b >= 0, k.a == Self.savedSize(a.id), k.b == Self.savedSize(b.id), FileManager.default.fileExists(atPath: k.clip.path) {
            j = k.join; clip = k.clip
        } else {
            guard let k = await askMix(a, b, pair, alive, wait) else { return }
            (j, clip) = k
            found.removeAll { $0.pair == pair }
            found = found.suffix(7) + [FoundMix(pair: pair, join: j, clip: clip, a: Self.savedSize(a.id), b: Self.savedSize(b.id))]
        }
        guard let fb = SongCache.shared.cached(b.id), alive() else { return }
        while seekTarget != nil || pendingStart != nil { guard await wait(0.1) else { return } }
        guard alive() else { return }
        if let r = riding, j.outA < r.join.inB + 1 { return }
        // a stream that was skipped in no longer knows its place exactly
        guard realign == nil, let av = currentAV, let m = await Mix(a: a.id, b: b, join: j, clip: clip, file: fb, eqA: eq(a.id), eqB: eq(b.id)), alive(), currentAV === av else { return }
        if riding == nil {
            guard await sound(of: av) != nil, alive(), currentAV === av else { return }
            learn(b.id, file: fb)
        }
        while m.item.status == .unknown { guard await wait(0.1) else { return } }
        guard m.item.status == .readyToPlay, realign == nil, j.outA - now > 1 else { m.close(); return }
        mix = m
        // told now, not just before the join: the phone prepares sound ahead (further while it is locked), and a fade set too late
        // left both players sounding at once
        if !Together.shared.on { m.faded = true; fadeOut(av, at: j.outA) }
        m.readying = true; m.prerolled = await m.player.preroll(atRate: 1); m.readying = false
        DebugLog.log("mix", "ready: joins at \(Int(j.outA)) s\(clip.pathExtension == "flac" ? "" : clip.lastPathComponent.hasSuffix("-high.m4a") ? ", high clip" : ", small clip")")
        // (listening together: only once every device has it, see mixTick)
        if Together.shared.on { Together.shared.ready(a, b, j.key, out: j.outA) } else { mixMark = Self.mark(a, j) }
    }
    private static func mark(_ a: Item, _ j: MixJoin) -> MixMark { MixMark(id: a.id, from: min(j.first(j.span.from), j.lastA), to: .infinity, tail: false) } // (to the end of the bar)

    /// The server takes a while over a pair it hasn't joined before: the pair after this one is asked for from the start, not once this
    /// one is ready (a pair that took the whole song then made the next one late too, and so on for good).
    private func mixAhead(_ a: Item, _ b: Item, _ pair: String) async {
        func wait(_ s: Double) async -> Bool { try? await Task.sleep(nanoseconds: UInt64(s * 1e9)); return !Task.isCancelled && mixPair == pair }
        // (just before this pair is: the server takes the newest question first)
        while now < 3.5 || !isPlaying { guard await wait(1) else { return } }
        guard queue.indices.contains(index + 2) else { return }
        let c = queue[index + 2]
        let outside = isOnline(c)
        guard !outside || holds, !Self.albumOrder(b, c) else { return }
        // (the server makes it from the queue it was told; asked about once more when this pair is settled)
        if Mixes.queues, mixIds().starts(with: [a.id, b.id, c.id]) {
            func here() async -> Bool {
                guard let p = aheadPlans?.plan(b.id, c.id), p.status != "pending" else { return false }
                if let k = MixJoin(p) { _ = await Mixes.file(k, wifiOnly: Settings.shared.songCacheWifi && !Together.shared.on) }
                return true
            }
            while Mixes.queues, aheadPlans?.plan(a.id, b.id).map({ $0.status == "pending" }) ?? true { guard await wait(2) else { return } }
            if Mixes.queues {
                if await here() { return }
                // (one the server fetches first takes longer)
                for _ in 0..<(outside ? 6 : 1) {
                    guard await wait(20) else { return }
                    await sendMixes(mixIds(), !isPlaying && !wantsPlay)
                    guard !Task.isCancelled, mixPair == pair else { return }
                    if Mixes.queues, await here() { return }
                }
                if Mixes.queues { return }
            }
        }
        for _ in 0..<60 {
            let p = await Mixes.ask(b.id, c.id)
            guard !Task.isCancelled, mixPair == pair, Mixes.supported else { return }
            if let p, p.status != "pending" { if let k = MixJoin(p) { _ = await Mixes.file(k, wifiOnly: Settings.shared.songCacheWifi && !Together.shared.on) }; return }
            guard await wait(min(60, max(9, p?.retryIn ?? 15))) else { return }
        }
    }

    /// The join of a pair from the server, moved to where its sound lies in the two saved songs, and its clip.
    private func askMix(_ a: Item, _ b: Item, _ pair: String, _ alive: () -> Bool, _ wait: (Double) async -> Bool) async -> (MixJoin, URL)? {
        while now < 5 || !isPlaying { guard await wait(1) else { return nil } }
        var join: MixJoin?
        while join == nil {
            let p = await plan(a, b)
            guard alive(), Mixes.supported else { return nil }
            DebugLog.log("mix", "server: \(p?.status ?? "no answer")")
            guard let p, p.status != "pending" else { // (no answer: asked again too, it used to be given up for this song)
                guard duration - now > 30, await wait(min(20, max(2, p?.retryIn ?? 10))) else { return nil }
                continue
            }
            guard let j = MixJoin(p) else { if p.status == "ready" { DebugLog.log("mix", "a plan that can't be played: length \(p.clipLen ?? -1), out \(p.outA ?? -1), join \(p.joinB ?? -1), in \(p.inB ?? -1), switch \(p.switchAt ?? -1)") }; return nil }
            join = j
        }
        guard var j = join, j.outA - now > 6, let clip = await Mixes.file(j, wifiOnly: Settings.shared.songCacheWifi && !Together.shared.on), alive() else { return nil }
        while SongCache.shared.cached(b.id) == nil { guard j.outA - now > 6, await wait(2) else { return nil } }
        // the join was made from these very files
        // (or from the same sound in another file)
        // The sound is always looked for. In the server's own file it lies where the server says, whatever is found (what was found there
        // was wrong each time it differed, by up to 49 ms), unless this phone heard otherwise in an earlier join
        var laterA = 0.0, laterB = 0.0
        func place(_ side: String, _ id: String, _ f: URL, _ size: Int64, _ found: Double) -> Double {
            let own = Mixes.size(f), k = Lined.known(side, id, own), v = k ?? (own == size ? 0 : found)
            if abs(found - v) > 0.001 { DebugLog.log("mix", String(format: "\(side == "a" ? "old" : "new") song found %.1f ms later, taken as %.1f\(k != nil ? " (heard)" : "")", found * 1000, v * 1000)) }
            return v
        }
        if let f = SongCache.shared.cached(b.id) {
            if let s = await Mixes.shift(clip, at: [0.2, 0.5].map { j.joinB + $0 }, in: f, place: j.inB - j.joinB, log: "end \(pair)") { laterB = place("b", b.id, f, j.sizeB, s) }
            else if Mixes.size(f) == j.sizeB { DebugLog.log("mix", "the clip's end isn't in the next song"); return nil }
            else {
            DebugLog.log("mix", "the next song's saved copy is another file \(b.id)")
            guard alive(), SongCache.shared.renew(b.id) else { return nil }
            while SongCache.shared.cached(b.id).map(Mixes.size) != j.sizeB { guard j.outA - now > 6, await wait(1) else { return nil } }
            }
        }
        if let fa = SongCache.shared.cached(a.id) {
            guard let s = await Mixes.shift(clip, at: [0.4, 0.2], in: fa, place: j.outA, log: "start \(pair)") else {
                if Mixes.size(fa) == j.sizeA { DebugLog.log("mix", "the clip's start isn't in this song") }
                else { DebugLog.log("mix", "this song's saved copy is another file \(a.id)"); staleSong = a.id }
                return nil
            }
            laterA = place("a", a.id, fa, j.sizeA, s)
        }
        if laterA != 0 || laterB != 0 { DebugLog.log("mix", String(format: "the copies run %.1f and %.1f ms later", laterA * 1000, laterB * 1000)); j = MixJoin(j, a: laterA, b: laterB) }
        // when "Mixing" shows, and the light on the bar: as heard, not as planned
        let real = await Mixes.changes(clip, j, a: SongCache.shared.cached(a.id), b: SongCache.shared.cached(b.id)), plan = j.span
        let from = real.from ?? plan.from
        j.span = (from, min(j.joinB, max(from + 0.3, real.to ?? plan.to)))
        DebugLog.log("mix", String(format: "heard from %.1f to %.1f s of the clip (planned %.1f to %.1f)", j.span.from, j.span.to, plan.from, plan.to))
        return alive() ? (j, clip) : nil
    }

    /// Looked at twice a second: the join's player is set to start at its moment, and the screen moves to the second song at its.
    private func mixTick() {
        showDue()
        mixSpan()
        guard let m = mix, let av = currentAV else { return }
        guard current?.id == m.a, next?.id == m.b.id else { dropMix(); return }
        if Together.shared.on, !m.armed {
            let all = Together.shared.agreed(m.join.key)
            if all != m.faded { m.faded = all; fadeOut(av, at: all ? m.join.outA : nil); mixMark = all ? current.map { Self.mark($0, m.join) } : nil }
            guard all else { return }
        }
        let out = spot(m.join.outA), left = out - av.currentTime().seconds
        if m.armed {
            // (one odd reading isn't enough: the clock can jump for a moment as the app goes out of sight)
            if left < 0, left > -Mix.swap, let d = m.off(av, out), abs(d) > 0.004 {
                DebugLog.log("mix", String(format: "%.1f ms off, looked at again", d * 1000))
                Task { [weak self, weak m] in
                    try? await Task.sleep(for: .milliseconds(40))
                    guard let self, let m, self.mix === m, m.armed, m.item.currentTime().seconds < Mix.swap - 0.03, let d = m.off(av, out), abs(d) > 0.004 else { return }
                    self.putRight(m, d)
                }
            }
            return
        }
        guard seekTarget == nil, pendingStart == nil else { return }
        if left < 0.3 { DebugLog.log("mix", "too late"); dropMix(); return }
        guard player.timeControlStatus == .playing, player.rate == 1, realign == nil else { return }
        if !m.prerolled { ready(m) }
        guard left < 3, m.prerolled, let clock = av.timebase else { return }
        m.armed = true
        let s = AVAudioSession.sharedInstance()
        DebugLog.log("mix", "sound goes to \(s.currentRoute.outputs.first?.portType.rawValue ?? "?") at \(Int(s.sampleRate)), \(Int(s.outputLatency * 1000)) ms\(UIApplication.shared.applicationState == .background ? ", in the background" : "")")
        m.marks.append(m.player.addBoundaryTimeObserver(forTimes: [NSValue(time: Mix.t(0.2)), NSValue(time: Mix.t(Mix.swap + Mix.blend + 0.05))], queue: .main) { [weak self, weak m] in
            MainActor.assumeIsolated {
                guard let self, let m, self.mix === m, m.armed else { return }
                if m.item.currentTime().seconds < Mix.swap {
                    guard let av = self.currentAV, let d = m.off(av, self.spot(m.join.outA)) else { return }
                    DebugLog.log("mix", String(format: "off by %.2f ms", d * 1000))
                    if abs(d) > 0.004 { self.putRight(m, d) }
                } else { self.ride(m) }
            }
        })
        m.marks.append(m.player.addBoundaryTimeObserver(forTimes: [NSValue(time: Mix.t(m.join.switchAt))], queue: .main) { [weak self] in
            MainActor.assumeIsolated { self?.showDue() }
        })
        if let e = riding?.sound ?? sounds[ObjectIdentifier(av)]?.eq, let f = SongCache.shared.cached(m.a) { m.compare(e, out, size: Mixes.size(f)) }
        let host = CMClockGetHostTimeClock()
        var when = CMSyncConvertTime(Mix.t(out), from: clock, to: host)
        #if DEBUG
        when = CMTimeAdd(when, Mix.t(Mix.skew))
        #endif
        m.player.setRate(1, time: .zero, atHostTime: when)
    }

    /// The join started a little beside its moment. It is still silent (up to Mix.swap): it is set again, and only one that is still
    /// far off then is given up. (Every one more than 4 ms off was: the song then just played on.)
    private func putRight(_ m: Mix, _ d: Double) {
        guard let av = currentAV, let clock = av.timebase, abs(d) < 5 else { miss(m); return }
        let at = m.item.currentTime().seconds, host = CMClockGetHostTimeClock()
        if m.tries < 2, at < Mix.swap - 0.16 {
            m.tries += 1
            let when = CMTimeAdd(CMClockGetTime(host), Mix.t(0.05)), to = CMSyncConvertTime(when, from: host, to: clock).seconds - spot(m.join.outA)
            guard to > 0 else { miss(m); return }
            m.player.setRate(1, time: Mix.t(to), atHostTime: when)
            Task { [weak self, weak m] in
                try? await Task.sleep(for: .milliseconds(110))
                guard let self, let m, self.mix === m, m.armed, let d = m.off(av, self.spot(m.join.outA)) else { return }
                DebugLog.log("mix", String(format: "set again, now off by %.2f ms", d * 1000))
                if abs(d) > 0.004 { self.putRight(m, d) }
            }
        } else if abs(d) > 0.03 { miss(m) }
    }

    /// The join didn't start where it should: the song plays on to its end, as without one.
    private func miss(_ m: Mix) { DebugLog.log("mix", "not in time: the song plays on"); let p = mixPair; dropMix(); mixPair = p }

    private func dropMix() {
        mixTask?.cancel(); mixTask = nil; aheadTask?.cancel(); aheadTask = nil
        mixPair = nil
        if mixMark != nil { mixMark = nil }
        if let m = mix { if m.faded, let av = currentAV { fadeOut(av, at: nil) }; m.close() }
        mix = nil
    }
    /// what plays is an ordinary song again (or nothing)
    private func endRide() {
        dropMix()
        if let r = riding { for x in r.marks { r.player.removeTimeObserver(x) }; r.marks = [] }
        riding = nil
        if loopFade != nil { loopFade = nil }
        if mixing { mixing = false; mixTail = nil }
    }

    /// The join's player is the one heard: it is the player from here on. The first song has been left, and counts as heard to its end.
    private func ride(_ m: Mix) {
        guard let a = current else { return }
        sampleHeard()
        restHeard = max(0, heardDur - now)
        if let r = riding { for x in r.marks { r.player.removeTimeObserver(x) }; r.marks = [] }
        mixTask?.cancel(); mixTask = nil; aheadTask?.cancel(); aheadTask = nil; mix = nil; mixPair = nil
        if let o = timeObserver { player.removeTimeObserver(o) }
        rateObserver = nil
        player.pause(); player.removeAllItems()
        player = m.player
        riding = m
        blends = Blend(key: m.join.key, a: a, b: m.b, join: m.join)
        if let e = m.join.effect { DebugLog.log("mix", "effect: \(e)") }
        for t in [m.join.heard.from, m.join.heard.to, m.join.span.from, m.join.span.to, m.join.shownTo] + (m.join.chop.map { [$0] } ?? []) where t > m.item.currentTime().seconds {
            m.marks.append(m.player.addBoundaryTimeObserver(forTimes: [NSValue(time: Mix.t(t + 0.01))], queue: .main) { [weak self] in MainActor.assumeIsolated { self?.mixSpan() } })
        }
        mixSpan()
        prepared = nil
        currentAV = m.item
        hook()
        attach(m.item, a)
        pruneTees()
        updateNowPlayingPosition()
    }

    /// In how many seconds something begins to be done to the songs (below 0: it is), and for how long. Nil: no mix is ready.
    var mixComing: (in: Double, length: Double)? {
        if let r = riding {
            let t = r.item.currentTime().seconds, end = max(r.join.span.to, r.join.shownTo)
            if t.isFinite, t < end { return (r.join.span.from - t, min(180, end - r.join.span.from)) }
        }
        guard let j = mix?.join, mixMark != nil else { return nil }
        return (j.outA - now + j.span.from, min(180, max(j.span.to, j.shownTo) - j.span.from))
    }

    /// Two songs are heard at once from here on, or no longer.
    private func mixSpan() {
        let t = riding?.item.currentTime().seconds ?? -1
        if let r = riding, !r.shown, t >= r.join.shownTo { showSecond(r) } // (never back to the first song once it has gone)
        // (not over before the screen has gone over: it began again, from the first song's cover)
        let on = riding.map { t >= $0.join.span.from && t < max($0.join.span.to, $0.join.shownTo) } ?? false
        // (from where a bar goes round, too: the next song's words come up then)
        let both = riding.map { t >= min($0.join.heard.from, $0.join.chop ?? .infinity) && t < $0.join.shownTo } ?? false
        if let r = riding, let c = r.join.chop, !r.join.caught, t >= c {
            if loopFade == nil, !r.shown, let a = current { loopFade = LoopFade(song: a.id, over: min(1.5, max(0.4, r.turnAt - t - 0.2))) }
        } else if loopFade != nil { loopFade = nil }
        if on, !mixing { mixing = true } else if !on, mixing { mixing = false }
        if both, blend == nil { MixSweep.shared.turn = 0; MixSweep.shared.k = MixJoin.eased(blends == nil ? 0 : riding?.join.slowShare(t) ?? 0); MixSweep.shared.tone = 0; blendFrom = t; blend = blends } else if !both, blend != nil { blend = nil }
        if !on, mixTail != nil { mixTail = nil }
    }

    /// The screen, the lock screen and the lyrics move to the second song.
    private func showSecond(_ m: Mix) {
        guard riding === m, !m.shown else { return }
        if next?.id != m.b.id { queue.insert(m.b, at: min(index + 1, queue.count)) } // (the queue was changed during the join: it plays on)
        sampleHeard()
        heard = min(heardDur, heard + restHeard); restHeard = 0
        takeOn(m.b, m.item, mixed: true)
        if m.item.currentTime().seconds < m.join.span.to { mixTail = MixMark(id: m.b.id, from: m.join.second(m.join.span.from), to: m.join.second(m.join.span.to), tail: true) }
        position = now
        heard = max(0, now) // what sounded before it was shown isn't a part skipped
        updateNowPlayingPosition()
    }

    /// Paused around the join: both players stop. Once the clip is running it is what goes on from here.
    private func mixPause() {
        guard let m = mix, m.armed else { return }
        if m.item.currentTime().seconds > 0.02, let av = currentAV, abs(m.off(av, spot(m.join.outA)) ?? 1) < 0.004 { m.loud(); ride(m); return }
        // it hadn't begun: it waits, and is set again once the song plays on
        m.unset()
        ready(m)
    }
    /// The join's player gets its first sound in. (Paused and played on quickly, that could fail, and the join was left out.)
    private func ready(_ m: Mix) {
        guard !m.readying, !m.armed, m.item.status == .readyToPlay else { return }
        m.readying = true
        Task { @MainActor in
            if m.item.currentTime().seconds > 0 { _ = await m.player.seek(to: .zero, toleranceBefore: .zero, toleranceAfter: .zero) }
            let ok = await m.player.preroll(atRate: 1)
            m.readying = false
            if self.mix === m, !m.armed { m.prerolled = ok }
        }
    }

    #if DEBUG
    func saysEnded() { if let i = currentAV { NotificationCenter.default.post(name: .AVPlayerItemDidPlayToEndTime, object: i) } }
    /// what each player does, for the tests: the one that counts, and a join's that waits
    var sounding: String {
        String(format: "| %.0f %d", player.rate, player.timeControlStatus.rawValue) + (mix.map { String(format: " | mix %.0f %d at %.2f%@", $0.player.rate, $0.player.timeControlStatus.rawValue, $0.item.currentTime().seconds, $0.armed ? " armed" : "") } ?? "") + (riding == nil ? "" : " | riding")
    }
    #endif

    // MARK: kept across launches

    /// `more`: where the queue gets its next songs (without it a queue that grew by itself stopped growing once the app was reopened)
    private struct Saved: Codable { var queue: [Item]; var from: Int; var more: QueueSource? }
    private static var saveURL: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("player-queue.json")
    }
    @ObservationIgnored private var queueRev = 0
    @ObservationIgnored private var savedRev = -1
    @ObservationIgnored private var savedFrom = -1

    /// The queue, the song and the place in it are kept (once a second at most) so the player bar is back after the app restarts.
    func saveSoon() {
        if savePending { return }
        savePending = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in self?.savePending = false; self?.save() }
    }

    /// The song and the place in it go to the settings (cheap, every few seconds); the queue's file is written only when the queue
    /// or the stretch of it that is kept changed (it was the whole queue every 5 s).
    func save() {
        let url = Self.saveURL
        let ud = UserDefaults.standard
        guard !queue.isEmpty, queue.indices.contains(index) else {
            if savedRev != -2 { savedRev = -2; savedFrom = -1; DispatchQueue.global(qos: .utility).async { try? FileManager.default.removeItem(at: url) } }
            return
        }
        let from = max(0, index - 100)
        ud.set(index - from, forKey: "pq.index")
        ud.set(now.isFinite && !atEnd ? max(0, now) : 0, forKey: "pq.pos")
        guard queueRev != savedRev || from != savedFrom else { return }
        savedRev = queueRev; savedFrom = from
        let s = Saved(queue: Array(queue[from..<min(queue.count, from + 500)]), from: from, more: more?.source)
        DispatchQueue.global(qos: .utility).async {
            try? FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            if let d = try? JSONEncoder().encode(s) { try? d.write(to: url, options: .atomic) }
        }
    }

    /// At launch: the last queue comes back, paused at the place it was left (nothing plays until the person presses play).
    // MARK: keeping streamed songs (StreamTee)

    /// the player items streaming through the app, by item: kept alive while the player can still read them
    @ObservationIgnored private var tees: [ObjectIdentifier: StreamTee] = [:]

    /// A song's player item. A server stream of a song that is a file on the server goes through the app, so its bytes become
    /// the saved copy once all are in; a saved copy, an online song not saved yet, or saving turned off plays as it is.
    private func makeItem(_ it: Item, url: URL) -> AVPlayerItem {
        if url.isFileURL { return Self.fileItem(url) }
        guard SongCache.shared.enabled, !isOnline(it), !chunked.contains(it.id),
              let t = StreamTee(it, url: url) else { return AVPlayerItem(url: url) }
        let id = it.id
        t.onNoLength = { [weak self] in Task { @MainActor in self?.teeHasNoLength(id) } }
        let i = AVPlayerItem(asset: t.asset)
        tees[ObjectIdentifier(i)] = t
        return i
    }

    /// A saved song, opened with exact timing: without it a skip in an MP3 lands up to a second from the time shown, and the
    /// lyrics (which follow that time) are out for the rest of the song.
    private static func fileItem(_ url: URL) -> AVPlayerItem {
        AVPlayerItem(asset: AVURLAsset(url: url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true]))
    }

    /// Items the player no longer has (skipped, replaced, stopped): their downloads stop, partial files go.
    private func pruneTees() {
        let keep = Set([currentAV, prepared?.item].compactMap { $0 }.map(ObjectIdentifier.init))
        for (k, t) in tees where !keep.contains(k) { t.cancel(); tees[k] = nil }
        sounds = sounds.filter { keep.contains($0.key) }
    }

    // MARK: the equaliser

    /// a song's own bands, or those of Settings
    private func eq(_ id: String?) -> [Double] { Settings.shared.bands(for: id) }
    private func sound(of av: AVPlayerItem) async -> ItemSound? {
        let k = ObjectIdentifier(av)
        if let s = sounds[k] { return s }
        guard let t = try? await av.asset.loadTracks(withMediaType: .audio).first else { return nil }
        if av === currentAV, riding?.item !== av, let c = current { learn(c.id, t) } else if av === prepared?.item, let p = prepared { learn(p.id, t) }
        if let s = sounds[k] { return s }
        guard av === currentAV || av === prepared?.item else { return nil }
        let s = ItemSound(t, eq(av === currentAV ? current?.id : prepared?.id)); sounds[k] = s
        if av === currentAV, av.status == .readyToPlay, player.rate > 0 { DebugLog.log("eq", "late: the song was already playing") }
        av.audioMix = s.mix
        return s
    }
    /// what each song's sound is, as it is played here (read from the sound itself, so a song the server converts says what is heard)
    private(set) var tones: [String: SoundTone] = [:]
    private func learn(_ id: String, _ t: AVAssetTrack) {
        Task { @MainActor in
            guard let (f, said) = try? await t.load(.formatDescriptions, .estimatedDataRate), let d = f.first else { return }
            var rate = Double(said)
            // (an MP3 doesn't always say its rate, and a stream only once it has been read: the saved file's size says it)
            for wait in [0.0, 3, 8, 20] where rate < 8000 {
                if wait > 0 { if SoundTone(d, rate: 0) != nil { break }; try? await Task.sleep(for: .seconds(wait)) }
                if let u = SongCache.shared.cached(id), let n = (try? u.resourceValues(forKeys: [.fileSizeKey]))?.fileSize, let s = try? await AVURLAsset(url: u).load(.duration).seconds, s > 1 { rate = Double(n) * 8 / s }
            }
            DebugLog.log("tone", "said \(Int(said)), taken as \(Int(rate))")
            if let x = SoundTone(d, rate: rate), tones[id] != x { tones[id] = x }
        }
    }
    /// a song that comes in by a mix is never opened by itself: read from its file
    private func learn(_ id: String, file: URL) {
        if tones[id] == nil { Task { @MainActor in if let t = try? await AVURLAsset(url: file).loadTracks(withMediaType: .audio).first { learn(id, t) } } }
    }
    private func fadeOut(_ av: AVPlayerItem, at t: Double?) {
        if let r = riding { r.fade(at: t) } else if let s = sounds[ObjectIdentifier(av)] { s.eq.fade(at: t.map { $0 + Mix.swap }) }
    }
    /// A plain song's item goes through the equaliser, from its start on. (While its bands are flat every sample passes as it is.)
    private func equalise(_ av: AVPlayerItem, _ id: String) {
        if let s = sounds[ObjectIdentifier(av)] { s.eq.set(eq(id)); return }
        Task { @MainActor in await sound(of: av)?.eq.set(eq(id)) }
    }
    /// The bands were changed: what plays, and what waits behind it, goes over to them.
    func equalise() {
        if let r = riding { r.equalise(eq(r.a), eq(r.b.id)) } else if let av = currentAV, let c = current { equalise(av, c.id) }
        if let m = mix, m !== riding { m.equalise(eq(m.a), eq(m.b.id)) }
        if let p = prepared { equalise(p.item, p.id) }
    }

    // MARK: online songs (stream start, docs 2026-12-19)

    @ObservationIgnored private var cutObserver: NSObjectProtocol?
    /// online songs the server has said are saved in the library (`/YtSearch/Ensure`)
    @ObservationIgnored private var savedOnline: Set<String> = []
    /// a seek in an online song that the downloading file could not reach: done on the library copy once it is saved
    @ObservationIgnored private var seekWhenSaved: Double?
    @ObservationIgnored private var cutRetries = 0
    @ObservationIgnored private var watchTask: Task<Void, Never>?

    /// not a file on the server yet: a YouTube / SoundCloud / catalogue result, or a Discover song not filed yet
    func isOnline(_ it: Item) -> Bool { !savedOnline.contains(it.id) && (it.isVirtual || discoverIds.contains(it.id)) }
    /// the playing song, when it started as the downloading stream (it keeps that item to the end, even once saved)
    @ObservationIgnored private var onlineNow: String?
    /// the same, when it plays from the copy that was fetched ahead
    @ObservationIgnored private var heardNow: String?
    /// the playing song, while the server downloads it into the library: said over the bar
    private(set) var taking: String?

    /// While an online song plays: asks every 2 s whether it is saved (4 min at most). Once it is, its details are fetched again
    /// and a seek the downloading file could not reach is done on the library copy.
    private func watchOnline(_ it: Item) {
        watchTask?.cancel()
        seekWhenSaved = nil
        cutRetries = 0
        // a saved copy on the phone, or a song already in the library, is not the downloading stream
        onlineNow = isOnline(it) && SongCache.shared.cached(it.id) == nil ? it.id : nil
        let id = it.id
        heardNow = nil
        taking = isOnline(it) ? id : nil
        guard onlineNow != nil else {
            // it plays from the copy the server fetched ahead: filed now that it is heard, not before
            guard isOnline(it) else { return }
            heardNow = id
            LyricsKnown.filing(id)
            watchTask = Task { @MainActor [weak self] in
                while let self, !self.isPlaying { try? await Task.sleep(for: .seconds(1)); if Task.isCancelled { return } }
                DebugLog.log("player", "an outside song is heard: filed now")
                let ok = await Self.untilSaved(id); if Task.isCancelled { return }
                if ok { self?.onSaved(id) } else if self?.taking == id { self?.taking = nil }
            }
            return
        }
        LyricsKnown.filing(id)
        watchTask = Task { @MainActor [weak self] in
            let ok = await Self.untilSaved(id); if Task.isCancelled { return }
            if ok { self?.onSaved(id) } else if self?.taking == id { self?.taking = nil }
        }
    }

    /// Asks the server for the song until it is filed. False: it isn't an online song, or it can't be had.
    nonisolated private static func untilSaved(_ id: String) async -> Bool {
        struct Ensure: Decodable { var saved: Bool?; var error: String? }
        let until = Date().addingTimeInterval(240)
        while Date() < until, !Task.isCancelled {
            guard let data = try? await Api.request("/YtSearch/Ensure/\(id)", method: "POST", quiet: true) else { return false } // 404: not an online song
            let r = try? JSONDecoder().decode(Ensure.self, from: data)
            if r?.saved == true { return true }
            if r?.error != nil { return false }
            try? await Task.sleep(nanoseconds: 2_000_000_000)
        }
        return false
    }

    @ObservationIgnored private var filing: (id: String, task: Task<Void, Never>)?
    /// The next song isn't in the library yet: filed while this one plays, as only a file can be mixed, or be at an exact place on
    /// several phones. Only that one song, and only where it matters: nothing is filed that isn't about to be heard.
    private func fileNext() {
        let n = next.flatMap { isOnline($0) && Net.playable($0) && (Together.shared.on || Settings.shared.crossfade && Mixes.supported && !holds) && repeatMode != "one" ? $0.id : nil }
        if filing?.id == n { return }
        filing?.task.cancel(); filing = nil
        guard let n else { return }
        filing = (n, Task { @MainActor [weak self] in
            while let self, !self.isPlaying { try? await Task.sleep(for: .seconds(2)); if Task.isCancelled { return } }
            DebugLog.log("player", "the next song isn't in the library: filed now")
            let ok = await Self.untilSaved(n)
            guard !Task.isCancelled, let self else { return }
            DebugLog.log("player", ok ? "the next song is filed" : "the next song could not be filed")
            if ok { self.onSaved(n) }
        })
    }

    /// a song the server is still taking in (online, just saved, or a Discover song): its lyrics may not be there yet
    func isNewToServer(_ id: String) -> Bool { onlineNow == id || heardNow == id || savedOnline.contains(id) || discoverIds.contains(id) }

    /// The live connection says an online song was filed: as if Ensure had said so (its polling stops).
    func serverSaved(_ raw: String) {
        let id = ([current?.id, onlineNow].compactMap { $0 } + queue.map(\.id)).first { Scores.norm($0) == Scores.norm(raw) } ?? raw
        guard !savedOnline.contains(id) else {
            // said again: the server has changed it since (a better cover)
            Task { [weak self] in if let fresh = await Api.freshSong(id) { await MainActor.run { self?.applyFresh([fresh]) } } }
            return
        }
        if onlineNow == id || heardNow == id { watchTask?.cancel() }
        onSaved(id)
    }

    /// The server says a song has lyrics now, or has none: kept with the song, and the lyrics screen looks again.
    @ObservationIgnored private var lyricsAsked: [String: Date] = [:]
    func lyricsTold(_ raw: String, _ has: Bool) {
        let id = queue.first { Scores.norm($0.id) == Scores.norm(raw) }?.id ?? raw
        LyricsKnown.tell(id, has)
        var q = queue
        for i in q.indices where q[i].id == id { q[i].hasLyrics = has }
        if q != queue { queue = q; if let it = q.first(where: { $0.id == id }) { SongCache.shared.update([it]) } }
        Task {
            await LyricsStore.shared.told(id, has)
            NotificationCenter.default.post(name: .lyricsChanged, object: id)
        }
    }

    /// Songs in the queue said to have no lyrics may have got them while nothing was listening (the app was closed or away):
    /// asked in one go, for those coming up.
    func recheckNoLyrics() {
        askLyrics(Array(Set(queue.dropFirst(index).prefix(100).filter { LyricsKnown.none($0) }.map(\.id))))
    }
    /// The same for one song as it starts, or its screen is opened: lyrics are also added to songs long in the library, and the message
    /// that says so reaches only an app that is open.
    func recheckNoLyrics(_ it: Item) {
        guard Net.shared.online, !isNewToServer(it.id), Date().timeIntervalSince(lyricsAsked[it.id] ?? .distantPast) > 60 else { return }
        lyricsAsked[it.id] = Date()
        askLyrics([it.id])
    }
    private func askLyrics(_ ids: [String]) {
        guard !ids.isEmpty else { return }
        Task { [weak self] in
            let r: ItemsResult? = try? await Api.get("/Items", ["userId": Api.uid, "Ids": ids.joined(separator: ","), "EnableUserData": false], quiet: true)
            for it in r?.items ?? [] where it.hasLyrics == true { self?.lyricsTold(it.id, true) }
        }
    }

    private func onSaved(_ id: String) {
        savedOnline.insert(id)
        if taking == id { taking = nil }
        SongCache.shared.nowFiled(id)
        LyricsKnown.filing(id)
        NotificationCenter.default.post(name: .lyricsChanged, object: id) // the lyrics screen asks again at once
        if current?.id == id, let t = seekWhenSaved { seekWhenSaved = nil; reopen(at: t) }
        else if current?.id == id, onlineNow == id, stalled, pendingStart == nil, !holding { reopen(at: now) } // it had run dry waiting for more
        // what streams doesn't know its exact place: on from the file, once it is on the phone (songSaved)
        if Together.shared.on, let it = current, it.id == id, !onFile, riding == nil { loose = id; SongCache.shared.fetch(it) }
        if current?.id == id || next?.id == id {
            SongCache.shared.precache(queue, from: index, notOnServer: discoverIds.subtracting(savedOnline))
            prepareNext() // (and its mix)
        }
        Task { [weak self] in
            if let fresh = await Api.freshSong(id) { await MainActor.run { self?.applyFresh([fresh]) } }
        }
    }

    /// An online song's download was cut: the stream is asked for again (the library copy if saved) and played on from here.
    /// A stalled or failed stream, picked up again from where it stopped: at once from the saved copy if the song is on the
    /// phone, otherwise when the connection comes back (Net calls this).
    func recover(always: Bool = false) {
        guard wantsPlay, let it = current else { return }
        guard !onFile else { return }
        let saved = SongCache.shared.isSaved(it.id)
        guard saved || always else { return }
        guard stalled || holding || failedInARow > 0 || currentAV?.status == .failed || player.currentItem == nil else { return }
        failedInARow = 0
        cutRetries = 0
        load(autoplay: true, at: max(0, position))
    }

    @ObservationIgnored private var recoverTask: Task<Void, Never>?
    /// still waiting after 1 s: stalled (the lyrics stop); after 2.5 s, a song saved on the phone carries on from its copy
    private func recoverSoon() {
        recoverTask?.cancel()
        recoverTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            guard !Task.isCancelled, let self, self.player.timeControlStatus == .waitingToPlayAtSpecifiedRate else { return }
            self.isPlaying = false; self.stalled = true
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            guard !Task.isCancelled, self.stalled else { return }
            self.recover()
        }
    }

    private func reopenAfterCut(_ it: Item) -> Bool {
        guard onlineNow == it.id, current?.id == it.id, cutRetries < 3 else { return false }
        cutRetries += 1
        let at = max(0, currentAV?.currentTime().seconds.isFinite == true ? currentAV!.currentTime().seconds : position)
        reopen(at: at)
        return true
    }

    /// The current song's item replaced by a fresh stream at `t` (the library copy once saved); the next song stays queued behind it.
    /// `file`: its saved copy, instead of a stream.
    private func reopen(at t: Double, file: URL? = nil) {
        guard let it = current else { return }
        realign = nil
        let lib: Any? = savedOnline.contains(it.id) ? 1 : nil
        guard let url = file ?? Api.keyed("/Audio/\(it.id)/stream", ["static": true, "lib": lib, "deviceId": Session.shared.deviceId]) else { return }
        let avItem = file.map(Self.fileItem) ?? AVPlayerItem(url: url)
        let old = player.currentItem
        endRide()
        currentAV = avItem
        triedUniversal = true // already the plain file: a failure goes on to the next song
        attach(avItem, it)
        heardItem = avItem; heardT = -1 // the time heard so far is kept
        player.insert(avItem, after: old)
        if old != nil { player.advanceToNextItem() }
        pruneTees()
        // it plays once it has moved to its place (attach); a second seek before then only changes the place
        pendingStart = t
        seekToken += 1
        seekTarget = t; position = t
        loading = wantsPlay
        player.pause()
    }

    @ObservationIgnored private var warmTask: Task<Void, Never>?
    /// online songs whose first bytes the server has (their stream answers at once)
    @ObservationIgnored private var warmed: Set<String> = []

    private func needsWarm(_ it: Item) -> Bool { isOnline(it) && !warmed.contains(it.id) && SongCache.shared.cached(it.id) == nil }

    /// Asks for the first 2 bytes until the server has them: 503 means "downloading, retry" (every 0.5 s, about 30 s at most).
    /// False on any other answer or no connection: the song then goes the usual way (and fails over as usual).
    nonisolated static func waitForStream(_ url: URL) async -> Bool {
        let until = Date().addingTimeInterval(30)
        while Date() < until, !Task.isCancelled {
            var r = URLRequest(url: url)
            r.setValue("bytes=0-1", forHTTPHeaderField: "Range")
            r.timeoutInterval = 60
            guard let (_, resp) = try? await URLSession.shared.data(for: r), let h = resp as? HTTPURLResponse else { return false }
            if h.statusCode == 200 || h.statusCode == 206 { return true }
            if h.statusCode != 503 { return false }
            try? await Task.sleep(nanoseconds: 500_000_000)
        }
        return false
    }

    // MARK: songs from Discover

    /// Songs started from Discover › Music. The server files each into the library during its first seconds of play (same id);
    /// its album and picture arrive a little later, so its details are fetched again after it starts.
    @ObservationIgnored private var discoverIds: Set<String> = []

    func markDiscover(_ ids: [String]) { discoverIds.formUnion(ids) }

    private func refreshIfDiscover(_ it: Item) {
        guard discoverIds.contains(it.id) || Self.fileNamed(it) else { return }
        let id = it.id
        Task { [weak self] in
            for wait in [15.0, 40.0] { // once it has settled; again in case the picture was still coming
                try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
                guard let fresh = await Api.freshSong(id) else { continue }
                await MainActor.run { self?.applyFresh([fresh]) }
                if fresh.imageTags?["Primary"] != nil || fresh.albumPrimaryImageTag != nil { break }
            }
            await MainActor.run { _ = self?.discoverIds.remove(id) }
        }
    }

    /// Newer details of songs (after the server filed them) replace the kept ones: the queue, the lock screen, the saved songs.
    /// `newPicture`: its picture was changed on purpose, so the kept cover goes
    func applyFresh(_ fresh: [Item], newPicture: Bool = false) {
        let by = Dictionary(fresh.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        var q = queue, changed = false
        // a Discover song keeps the cover it was chosen by (the filed copy's picture can be the video's still)
        func keep(_ f: Item, _ old: Item) -> Item { var f = f; if f.cover == nil, !newPicture { f.cover = old.cover }; f.guest = old.guest; f.tk = old.tk; return f }
        for i in q.indices { if let f = by[q[i].id].map({ keep($0, q[i]) }), f != q[i] { q[i] = f; changed = true } }
        if changed { queue = q }
        if let c = current, let f = by[c.id] { setNowPlaying(keep(f, c)) }
        SongCache.shared.update(fresh.map { f in queue.first { $0.id == f.id }.map { keep(f, $0) } ?? f }, newPicture: newPicture)
    }

    /// a song kept with its file's name instead of its title (saved before 2026-12-19, while the server was still filing it)
    static func fileNamed(_ it: Item) -> Bool {
        let n = it.name ?? ""
        return n.hasPrefix("ct-") || n.hasPrefix("yt-") || n.hasPrefix("sc-")
    }

    /// Once a launch: every kept song named like a file (in the queue or saved on the phone) is fetched again and replaced.
    @ObservationIgnored private var fixedNames = false
    func fixFileNames() {
        if fixedNames { return }
        fixedNames = true
        let ids = Array(Set((queue + SongCache.shared.savedItems()).filter(Self.fileNamed).map(\.id)))
        guard !ids.isEmpty else { return }
        Task { [weak self] in
            var got: [Item] = []
            for start in stride(from: 0, to: ids.count, by: 100) {
                let part = ids[start..<min(start + 100, ids.count)]
                if let r = try? await Api.items(["Ids": part.joined(separator: ","), "Fields": "AlbumArtist,RunTimeTicks,PrimaryImageAspectRatio", "EnableUserData": true]) { got += r }
            }
            let good = got.filter { !Self.fileNamed($0) }
            if !good.isEmpty { await MainActor.run { self?.applyFresh(good) } }
        }
    }

    func restore() {
        let ud = UserDefaults.standard
        let i = ud.integer(forKey: "pq.index"), pos = ud.double(forKey: "pq.pos")
        guard queue.isEmpty, let d = try? Data(contentsOf: Self.saveURL),
              let s = try? JSONDecoder().decode(Saved.self, from: d), s.queue.indices.contains(i) else { return }
        smoothChange = false
        more = s.more.map { QueueMore($0) }
        queue = s.queue
        index = i
        load(autoplay: false, at: pos)
        recheckNoLyrics()
    }

    func needPrep() {
        if prepPending { return }
        prepPending = true
        DispatchQueue.main.async { [weak self] in self?.prepPending = false; self?.prepareNext() }
    }

    /// Queues the next song behind the playing one (from its saved copy when there is one), so it starts the moment this one ends.
    private func prepareNext() {
        defer { mixSoon() }
        if let r = riding, !r.shown { return } // (the second song is already in what plays)
        // an unplayable next song (offline, not saved) is not queued: the end of this one then skips ahead to one that is
        // nor an online song not downloaded yet: the server answers its early load with 503, and the player would give up on it;
        // it is loaded when it becomes the current song (load waits for its first bytes)
        let want = repeatMode == "one" ? nil : next.flatMap { Net.playable($0) && !needsWarm($0) ? $0 : nil }
        if let p = prepared, p.id == want?.id, player.items().contains(p.item) { return }
        if let p = prepared { player.remove(p.item); prepared = nil; pruneTees() }
        guard let n = want, let cur = currentAV, player.items().contains(cur), let url = source(n, original: false, ahead: true) else { return }
        // kept as it streams, unless the cache is already downloading it (on Wi-Fi): never fetched twice
        let item = SongCache.shared.isBusy(n.id) && !url.isFileURL ? AVPlayerItem(url: url) : makeItem(n, url: url)
        // a next song the server doesn't have yet: only its first seconds are fetched ahead (enough for no gap), never the
        // whole file, and the request says prefetch=1 so the server doesn't file it into the library until it is really played
        if isOnline(n) { item.preferredForwardBufferDuration = 10 }
        guard player.canInsert(item, after: cur) else { tees[ObjectIdentifier(item)]?.cancel(); tees[ObjectIdentifier(item)] = nil; return }
        player.insert(item, after: cur)
        prepared = (n.id, item)
        pruneTees()
        equalise(item, n.id)
    }

    // MARK: heard time (Monarth score)

    /// seconds the given song has been heard so far, if it is the one playing
    func heardSoFar(_ id: String) -> Double? {
        guard !heardId.isEmpty, Scores.norm(heardId) == Scores.norm(id) else { return nil }
        sampleHeard()
        return heard
    }

    private func startHeard(_ it: Item, _ item: AVPlayerItem) {
        if !heardId.isEmpty { finishHeard() } // e.g. repeat one starting the song again
        heardId = it.id; heardItem = item; heard = 0; heardDur = it.seconds; heardT = -1
    }

    /// Adds the playback progress since the last look. It reads the measured track's own clock, so it keeps counting locked
    /// and in the background, and pauses (clock still), seeks and stalls (jumps) never count. Once the queue player has
    /// moved on to the next track, this one's clock is no longer read.
    private func sampleHeard() {
        guard !heardId.isEmpty, let item = heardItem, player.currentItem === item else { return }
        let t = item.currentTime().seconds
        guard t.isFinite else { return }
        if heardT >= 0, player.rate > 0 {
            let d = t - heardT
            if d > 0 && d <= 1.5 { heard += d }
        }
        heardT = t
        let d = item.duration.seconds
        if d.isFinite && d > 0, riding?.item !== item { heardDur = current.map { $0.id == heardId ? Self.length(d, $0) : d } ?? d }
        // kept every 5 s, so a play cut short by the app being closed is still reported at the next launch
        if Date().timeIntervalSince(heardSaved) > 5 {
            heardSaved = Date()
            UserDefaults.standard.set(["id": heardId, "heard": heard, "dur": heardDur], forKey: "scorePending")
        }
    }

    /// The song stopped or another is taking over: report what was heard (once), then forget it.
    private func finishHeard() {
        guard !heardId.isEmpty else { return }
        sampleHeard()
        if heardDur - heard < 0.6, heard > 0, player.currentItem !== heardItem { heard = heardDur } // ended: the last half second was heard too
        let (id, h, d) = (heardId, heard, heardDur)
        heardId = ""; heardItem = nil; heard = 0; heardT = -1
        UserDefaults.standard.removeObject(forKey: "scorePending")
        Scores.shared.reportPlay(id: id, heard: h, duration: d)
    }

    // MARK: server reports

    @ObservationIgnored private var sent = 0
    @ObservationIgnored private var answeredTo = 0
    private func report(_ kind: String, ended: Bool = false) {
        if kind == "Stopped" { finishHeard() }
        guard let it = current, Session.shared.isSignedIn else { return }
        reported = kind == "Stopped" ? nil : it.id
        let path = kind == "Playing" ? "/Sessions/Playing" : kind == "Stopped" ? "/Sessions/Playing/Stopped" : "/Sessions/Playing/Progress"
        // a song that has just started is playing, whatever isPlaying still says from the song before
        let body: [String: Any] = ["ItemId": it.id, "PositionTicks": Int64(max(0, ended ? duration : now) * 10_000_000), "IsPaused": kind == "Playing" ? false : !isPlaying, "CanSeek": true]
        if kind == "Playing" { Local.countPlay(it.id) }
        // no connection: a finished song is kept and reported when the server answers again (its play count, last played)
        if !Net.shared.online {
            // with the time it was played, so the server counts it on the right day (it reads PlayedAt; Jellyfin ignores it)
            if kind == "Stopped" {
                var b = body
                b["PlayedAt"] = ISO8601DateFormatter().string(from: Date())
                ReportOutbox.shared.add(path, b)
            }
            return
        }
        sent += 1
        let n = sent
        Task { @MainActor in
            // in the order they happened (one that gets no answer holds the next up for 5 s at most)
            for _ in 0..<100 where answeredTo < n - 1 { try? await Task.sleep(for: .milliseconds(50)) }
            _ = try? await Api.request(path, method: "POST", body: body, quiet: true)
            answeredTo = max(answeredTo, n)
        }
    }

    // MARK: lock screen

    /// Puts the song back on the lock screen (a film that closed cleared it).
    func republishNowPlaying() {
        if let it = current { setNowPlaying(it); updateNowPlayingPosition() }
    }

    /// what the lock screen was last told: the place, when, and the speed
    @ObservationIgnored private var clockGiven: (at: Double, when: Double, rate: Double)?
    private func setNowPlaying(_ it: Item) {
        clockGiven = nil
        let info: [String: Any] = [
            MPMediaItemPropertyTitle: it.title,
            MPMediaItemPropertyArtist: it.artistLine,
            MPMediaItemPropertyAlbumTitle: it.album ?? "",
            MPMediaItemPropertyPlaybackDuration: it.seconds,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: 0,
            MPNowPlayingInfoPropertyPlaybackRate: 1.0,
        ]
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        refreshLike(it)
        artworkTask?.cancel()
        artworkTask = Task {
            guard let u = Pic.square(it, 600), let img = await ImageStore.shared.load(u), !Task.isCancelled else { return }
            await MainActor.run {
                // only the artwork is added to what the lock screen shows now, and only for the song still playing
                guard self.current?.id == it.id, var cur = MPNowPlayingInfoCenter.default().nowPlayingInfo else { return }
                cur[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: img.size) { _ in img }
                MPNowPlayingInfoCenter.default().nowPlayingInfo = cur
            }
        }
    }

    /// The lock screen counts on by itself from the last place and speed it was given. `ifMoved`: it is only told again when it
    /// would be wrong (a seek, a pause, a stall). It was handed everything, the cover included, twice a second.
    private func updateNowPlayingPosition(ifMoved: Bool = false) {
        let rate = player.timeControlStatus == .paused ? 0.0 : 1.0
        if ifMoved, let c = clockGiven, c.rate == rate, abs(c.at + (CACurrentMediaTime() - c.when) * rate - now) < 0.7 { return }
        guard var info = MPNowPlayingInfoCenter.default().nowPlayingInfo else { return }
        clockGiven = (now, CACurrentMediaTime(), rate)
        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = now
        info[MPNowPlayingInfoPropertyPlaybackRate] = rate
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    /// A lock-screen handler: the model is changed on the main thread (the handler itself may run elsewhere).
    private func remote(_ action: @escaping (PlayerModel, MPRemoteCommandEvent) -> Void) -> (MPRemoteCommandEvent) -> MPRemoteCommandHandlerStatus {
        return { [weak self] e in
            DispatchQueue.main.async {
                if let self { action(self, e) }
            }
            return .success
        }
    }

    private func setupRemote() {
        let c = MPRemoteCommandCenter.shared()
        c.nextTrackCommand.isEnabled = true
        c.previousTrackCommand.isEnabled = true
        c.changePlaybackPositionCommand.isEnabled = true
        c.playCommand.addTarget(handler: remote { m, _ in
            if let v = m.video { v.play() } else if !Together.shared.on || !m.isPlaying && !Together.shared.toggle() { m.play() }
        })
        c.pauseCommand.addTarget(handler: remote { m, _ in
            if let v = m.video { v.pause() } else if !Together.shared.on || m.isPlaying && !Together.shared.toggle() { m.pause() }
        })
        c.togglePlayPauseCommand.addTarget(handler: remote { m, _ in
            if let v = m.video {
                if v.timeControlStatus == .paused { v.play() } else { v.pause() }
            } else {
                m.toggle()
            }
        })
        // while a film plays these do nothing: they must not start a song over it
        c.nextTrackCommand.addTarget(handler: remote { m, _ in if m.video == nil { m.nextSong() } })
        c.previousTrackCommand.addTarget(handler: remote { m, _ in if m.video == nil { m.previous() } })
        // the favourite (heart) among the lock screen's controls
        c.likeCommand.isEnabled = true
        c.likeCommand.localizedTitle = "Add to favourites"
        c.likeCommand.localizedShortTitle = "Favourite"
        c.likeCommand.addTarget(handler: remote { m, _ in
            guard let it = m.current else { return }
            Favs.toggle(it)
            m.refreshLike(it)
        })
        c.changePlaybackPositionCommand.addTarget(handler: remote { m, e in
            guard let e = e as? MPChangePlaybackPositionCommandEvent else { return }
            if let v = m.video { v.seek(to: CMTime(seconds: e.positionTime, preferredTimescale: 600)) } else { m.seek(to: e.positionTime) }
        })
    }

    /// The lock screen's heart shows whether the playing song is a favourite.
    func refreshLike(_ it: Item) {
        let on = Favs.isFav(it)
        let c = MPRemoteCommandCenter.shared().likeCommand
        c.isActive = on
        c.localizedTitle = on ? "Remove from favourites" : "Add to favourites"
    }

    /// A call or another app takes the audio: pause, and resume only if the system says the audio may come back.
    private func handleInterruption(_ n: Notification) {
        let raw = n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt ?? 0
        guard let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
        switch type {
        case .began:
            resumeAfterInterruption = wantsPlay
            audioOn = false // the system took it
            interrupted = true
            Together.shared.stopHere()
            mixPause()
            player.pause()
        case .ended:
            interrupted = false
            let options = AVAudioSession.InterruptionOptions(rawValue: n.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0)
            if resumeAfterInterruption && options.contains(.shouldResume) { play() }
            resumeAfterInterruption = false
        default:
            break
        }
    }

    /// Headphones or a speaker unplugged: the sound must not carry on out of the phone's speaker.
    private func handleRouteChange(_ n: Notification) {
        let raw = n.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt ?? 0
        guard AVAudioSession.RouteChangeReason(rawValue: raw) == .oldDeviceUnavailable else { return }
        resumeAfterInterruption = false
        pause()
        video?.pause()
    }
}

/// What the person has just (un)favourited, by item id (lists show items fetched earlier, so their own flag goes stale).
@MainActor
@Observable
final class Favs {
    static let shared = Favs()
    var map: [String: Bool] = [:]

    static func isFav(_ it: Item) -> Bool { shared.map[it.id] ?? it.isFavourite }
    static func set(_ id: String, _ on: Bool) { shared.map[id] = on }
    static func toggle(_ it: Item) {
        let was = isFav(it)
        set(it.id, !was)
        Scores.shared.like(it.id, !was, sec: PlayerModel.shared.heardSoFar(it.id))
        let pm = PlayerModel.shared
        if pm.current?.id == it.id { pm.refreshLike(it) }
        Task { @MainActor in
            guard await Api.setFavourite(it.id, !was) == false else { return }
            // it didn't reach the server: the heart goes back to what the server has
            guard isFav(it) == !was else { return } // pressed again meanwhile
            set(it.id, was)
            Scores.shared.like(it.id, was)
            if pm.current?.id == it.id { pm.refreshLike(it) }
        }
    }
}

/// How good a song sounds, in a word or two: "Hi-Res Lossless" and "Lossless" where nothing was thrown away, "320 kbps" where something was.
struct SoundTone: Equatable {
    let text: String
    let lossless: Bool

    /// nil where it can't be said (a compressed song whose rate isn't known yet)
    init?(_ f: CMFormatDescription, rate: Double) {
        guard let d = CMAudioFormatDescriptionGetStreamBasicDescription(f)?.pointee else { return nil }
        lossless = [kAudioFormatFLAC, kAudioFormatAppleLossless, kAudioFormatLinearPCM].contains(d.mFormatID)
        // (more than a CD or a studio's 48 kHz, as Apple Music has it)
        if lossless { text = d.mSampleRate > 48_000 ? "Hi-Res Lossless" : "Lossless"; return }
        guard rate >= 8000 else { return nil }
        // (a rate next to one of the usual ones is that one: what is measured is a little off)
        let k = rate / 1000
        text = "\([64, 96, 128, 160, 192, 224, 256, 320].first { abs($0 - k) <= $0 * 0.03 }.map { Int($0) } ?? Int(k.rounded())) kbps"
    }
}
