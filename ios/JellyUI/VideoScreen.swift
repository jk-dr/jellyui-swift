import UserNotifications
import AVFoundation
import AVKit
import MediaPlayer
import SwiftUI

// MARK: - Orientation (video opens sideways)

final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }
    /// the only notification there is: a guest who asks for something
    nonisolated func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse) async { await MainActor.run { Invite.shared.show() } }
    static var mask: UIInterfaceOrientationMask = .portrait
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask { Self.mask }
    /// the system woke the app because a film or episode finished downloading in the background
    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String, completionHandler: @escaping () -> Void) {
        MainActor.assumeIsolated { VideoDownloads.shared.backgroundDone = completionHandler }
    }
}

enum Orient {
    static func set(_ mask: UIInterfaceOrientationMask, rotateTo: UIInterfaceOrientationMask? = nil) {
        AppDelegate.mask = mask
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        scene.windows.first?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: rotateTo ?? mask)) { _ in }
    }
}

// MARK: - The picture

final class PlayerLayerView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

struct PlayerSurface: UIViewRepresentable {
    let player: AVPlayer
    var onReady: (AVPlayerLayer) -> Void = { _ in }
    func makeUIView(context: Context) -> PlayerLayerView {
        let v = PlayerLayerView()
        v.playerLayer.player = player
        v.playerLayer.videoGravity = .resizeAspect
        v.backgroundColor = .black
        let l = v.playerLayer
        DispatchQueue.main.async { onReady(l) }
        return v
    }
    func updateUIView(_ v: PlayerLayerView, context: Context) {}
}

// MARK: - The screen

struct VideoScreen: View {
    let request: PlayRequest
    @Environment(Nav.self) private var nav
    @State private var pb: VideoModel
    @State private var everReady = false

    @State private var prepGone = false
    init(request: PlayRequest) {
        self.request = request
        _pb = State(initialValue: VideoModel(request))
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if everReady { Stage(pb: pb, onExit: leave) }
            else if pb.phase == .error { PlayError(pb: pb, onExit: leave) }
            else { PrepScreen(pb: pb, onLeave: leave) }
            // a stream that waited on the server: its checklist stays over the player until the picture starts, ticks
            // "Begin streaming on client", then fades away (the web's)
            if everReady && pb.hadGate && !prepGone && pb.phase != .error {
                PrepScreen(pb: pb, onLeave: leave).transition(.opacity).zIndex(5)
            }
        }
        .animation(.easeOut(duration: 0.35), value: prepGone)
        .onChange(of: pb.clientStarted) { _, s in
            guard s else { return }
            Task { try? await Task.sleep(nanoseconds: 900_000_000); prepGone = true }
        }
        .preferredColorScheme(.dark)
        .statusBarHidden(true)
        .onAppear { Orient.set(.landscape) } // straight away, while the picture is still black, not once it is ready
        .task { await pb.start() }
        .onChange(of: pb.phase) { _, p in if p == .ready { everReady = true } }
        .onDisappear { pb.dispose() }
    }

    private func leave() {
        // only what watching changes: continue-watching, next-up, episode progress, the item itself
        Mem.clear()
        Orient.set(.portrait)
        nav.play = nil
    }
}

struct PlayError: View {
    let pb: VideoModel
    var onExit: () -> Void
    var body: some View {
        VStack(spacing: 10) {
            Text(pb.title).font(.q(22)).foregroundStyle(.white).multilineTextAlignment(.center)
            Text(pb.error).font(.q(15)).foregroundStyle(Color.dimText).multilineTextAlignment(.center)
            Btn(label: "Back", action: onExit).padding(.top, 16).frame(maxWidth: 200)
        }.padding(24)
    }
}

// MARK: - Preparing the stream (the on-demand gate)

private struct GateSteps {
    var p: Double
    var rows: [(label: String, ok: Bool, extra: String)]
    var pct: Double
}

/// The web's checklist and its share of the ring: found 9, started 3, fast enough 5, start and end 15, first chunk 63, client 5.
private func steps(_ g: GateInfo?, client: Int) -> GateSteps {
    let has = g?.hasGate ?? false
    let found = has || ((g?.status ?? "") != "" && g?.status != "Requested")
    let p = has ? max(0, min(100, (g?.gateProgress ?? 0) * 100)) : 0
    let rows: [(String, Bool, String)] = [
        ("Finding a release", found, ""), ("Starting the download", has, ""), ("Download fast enough to play", g?.speed ?? false, ""),
        ("Start and end of the file", g?.headerTail ?? false, ""), ("First chunk buffered", g?.fraction ?? false, has ? "\(Int(p.rounded()))%" : ""),
        ("Begin streaming on client", client == 2, ""),
    ]
    var pct = 0.0
    if found { pct += 9 }
    if has { pct += 3 }
    if g?.speed == true { pct += 5 }
    if g?.headerTail == true { pct += 15 }
    if has { pct += 63 * ((g?.fraction ?? false) ? 1 : max(0, min(1, g?.gateProgress ?? 0))) }
    if client == 2 { pct += 5 }
    if g?.open == true { pct = max(pct, 95) }
    if client == 2 { pct = 100 }
    return GateSteps(p: p, rows: rows.map { (label: $0.0, ok: $0.1, extra: $0.2) }, pct: pct)
}

private func gateMessage(_ g: GateInfo?, client: Int) -> String {
    if client == 2 { return "Streaming" }
    if client == 1 { return "Starting…" }
    guard let g, g.hasGate else { return STATUS_TEXT[g?.status ?? ""] ?? "Getting things ready…" }
    if g.open { return "Ready" }
    if !g.headerTail { return "Fetching the start and the end of the file…" }
    if !g.fraction { return (STATUS_TEXT[g.status] ?? "Downloading…") + (g.progress.map { String(format: " %.1f%% of the file", $0 * 100) } ?? "") }
    return "Buffered. Waiting for the download speed to be enough to play without pausing…"
}

/// The web's colours for the stream checklist
private enum PrepInk {
    static let blue = Color(hex: 0x2f8cff), lightBlue = Color(hex: 0x6db3ff), head = Color(hex: 0xf8cccc)
    static let track = Color(hex: 0x232327), idle = Color(hex: 0x868686), ok = Color(hex: 0xf2f2f2), cur = Color(hex: 0xd6e6ff), ring = Color(hex: 0x3a3a40)
}

/// The web's ring: a blue fill over a dark track, and while it waits a short white arc going round and the track pulsing.
private struct PrepRing: View {
    let pct: Double
    let waiting: Bool
    var body: some View {
        ZStack {
            TimelineView(.animation(paused: Away.shared.on || !waiting)) { t in
                let s = t.date.timeIntervalSinceReferenceDate
                let pulse = waiting ? 0.75 + 0.25 * (0.5 + 0.5 * sin(s * 2 * .pi / 1.8)) : 1
                ZStack {
                    Circle().stroke(PrepInk.track.opacity(pulse), lineWidth: 7).padding(4)
                    if waiting {
                        Circle().trim(from: 0, to: 0.137).stroke(Color.white, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                            .rotationEffect(.degrees((s.truncatingRemainder(dividingBy: 1.6) / 1.6) * 360))
                    }
                    Text("\(Int(pct.rounded()))%").font(.q(42)).foregroundStyle(PrepInk.ok.opacity(waiting ? pulse : 1)).monospacedDigit()
                }
            }
            Circle().trim(from: 0, to: pct / 100).stroke(PrepInk.blue, style: StrokeStyle(lineWidth: 7, lineCap: .round))
                .rotationEffect(.degrees(-90)).padding(4)
                .animation(.easeOut(duration: 0.6), value: pct)
        }
        .frame(width: 150, height: 150)
    }
}

/// One line of the checklist: a blue tick once done, a spinning ring on the step under way.
private struct PrepRow: View {
    let label: String, ok: Bool, cur: Bool, extra: String
    @State private var spin = false
    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                if ok {
                    Circle().fill(PrepInk.blue)
                    Sym("checkmark", 10).foregroundStyle(.white).transition(.scale.combined(with: .opacity))
                } else {
                    Circle().stroke(PrepInk.ring, lineWidth: 2)
                    if cur {
                        Circle().trim(from: 0, to: 0.25).stroke(PrepInk.blue, lineWidth: 2)
                            .rotationEffect(.degrees(spin ? 360 : 0))
                            .endless(.linear(duration: 0.9).repeatForever(autoreverses: false)) { spin = $0 }
                    }
                }
            }
            .frame(width: 20, height: 20)
            .animation(.spring(response: 0.4, dampingFraction: 0.55), value: ok)
            Text(label).font(.q(15)).foregroundStyle(ok ? PrepInk.ok : (cur ? PrepInk.cur : PrepInk.idle))
            Spacer(minLength: 12)
            if !extra.isEmpty { Text(extra).font(.q(15)).foregroundStyle(PrepInk.lightBlue).monospacedDigit() }
        }
    }
}

func formatTime(_ sec: Double) -> String {
    guard sec.isFinite else { return "0:00" }
    let s = max(0, Int(min(sec, 1e9).rounded()))
    let h = s / 3600, m = (s % 3600) / 60, ss = s % 60
    return (h > 0 ? "\(h):" + String(format: "%02d", m) : String(m)) + ":" + String(format: "%02d", ss)
}

struct PrepScreen: View {
    let pb: VideoModel
    var onLeave: () -> Void
    @State private var pctShown = 0.0
    @State private var forcing = ""
    @State private var discarding = false
    @State private var waitSince: Date?
    @State private var gateStart = Date()

    @State private var eta: [(Date, Double)] = []

    /// 0 waiting on the server, 1 opening the stream here, 2 the picture has started
    private var client: Int { pb.clientStarted ? 2 : (pb.phase == .gate ? 0 : (pb.hadGate ? 1 : 0)) }

    /// the web's estimate: how fast the ring moved over the last 20 s
    private func etaText(_ p: Double, open: Bool) -> String {
        guard !open, p < 100, eta.count >= 3, let a = eta.first, let b = eta.last else { return "" }
        let dt = b.0.timeIntervalSince(a.0), dp = b.1 - a.1
        guard dt >= 4, dp > 0 else { return "" }
        let sec = max(1, Int(((100 - b.1) / (dp / dt)).rounded()))
        if sec > 3600 { return "Estimating…" }
        return "About " + (sec >= 60 ? "\(sec / 60) min" + (sec % 60 > 0 ? " \(sec % 60) s" : "") : "\(sec) s") + " until it can start"
    }

    var body: some View {
        let gate = (pb.phase == .gate || pb.hadGate) ? pb.gate : nil
        let simple = gate == nil
        let st = steps(gate, client: client)
        let pct = max(st.pct, pctShown)
        let low = ["720p", "576p", "480p"].contains(gate?.quality ?? "")
        let canAnyway = (gate?.fraction ?? false) && (gate?.headerTail ?? false) && !(gate?.speed ?? false)
        let showAnyway = client == 0 && canAnyway && (waitSince.map { Date().timeIntervalSince($0) > 15 } ?? false)
        let slow = !simple && client == 0 && !(gate?.open ?? false) && pb.elapsed > 30 && Date().timeIntervalSince(gateStart) > 30

        GeometryReader { geo in
            let wide = geo.size.width > geo.size.height && !simple
            ScrollView {
                Group {
                    if simple {
                        VStack(spacing: 14) {
                            if let p = pb.poster { Pic_(p, radius: 14).frame(width: 120, height: 180) }
                            Text(pb.title.uppercased()).font(.q(13)).tracking(1.8).foregroundStyle(PrepInk.idle).lineLimit(1)
                            ProgressView().tint(.white).padding(.top, 6)
                        }
                        .frame(maxWidth: .infinity)
                    } else if wide {
                        // the web's wide layout: the poster on the left, the checklist beside it
                        HStack(alignment: .center, spacing: 36) {
                            if let p = pb.poster {
                                Pic_(p, radius: 14).aspectRatio(2 / 3, contentMode: .fit).frame(height: min(geo.size.height - 60, 330))
                                    .shadow(color: .black.opacity(0.7), radius: 30, y: 12)
                            }
                            details(st: st, pct: pct, gate: gate, low: low, showAnyway: showAnyway, slow: slow, align: .leading)
                                .frame(maxWidth: 420)
                        }
                        .frame(maxWidth: .infinity)
                    } else {
                        VStack(spacing: 0) {
                            Text(pb.title.uppercased()).font(.q(13)).tracking(1.8).foregroundStyle(PrepInk.idle).lineLimit(1).padding(.bottom, 6)
                            details(st: st, pct: pct, gate: gate, low: low, showAnyway: showAnyway, slow: slow, align: .center)
                        }
                        .frame(maxWidth: 420).frame(maxWidth: .infinity)
                    }
                }
                .padding(.horizontal, 24).padding(.vertical, 28)
                .frame(minHeight: geo.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .background(Color(hex: 0x0c0c0e).ignoresSafeArea())
        .overlay(alignment: .topLeading) {
            Button(action: onLeave) { Icon(name: "back", size: 22).frame(width: 40, height: 40).background(Color.black.opacity(0.45), in: Circle()) }
                .buttonStyle(.plain).padding(.leading, 16).padding(.top, 12)
        }
        .onChange(of: pct) { _, p in
            if p > pctShown { pctShown = p }
            let now = Date()
            eta = (eta + [(now, p)]).filter { now.timeIntervalSince($0.0) < 20 }
        }
        .onChange(of: canAnyway) { _, c in waitSince = c ? (waitSince ?? Date()) : nil }
        .task { while !Task.isCancelled { try? await Task.sleep(nanoseconds: 1_000_000_000); _ = pb.elapsed } }
    }

    @ViewBuilder private func details(st: GateSteps, pct: Double, gate: GateInfo?, low: Bool, showAnyway: Bool, slow: Bool, align: HorizontalAlignment) -> some View {
        let first = st.rows.firstIndex { !$0.ok }
        VStack(alignment: align, spacing: 0) {
            Text("Preparing your stream").font(.q(26)).foregroundStyle(PrepInk.head).padding(.bottom, 20)
            PrepRing(pct: pct, waiting: client < 2).padding(.bottom, 20)
            let e = etaText(pct, open: gate?.open ?? false)
            Text(e.isEmpty ? " " : e).font(.q(15)).foregroundStyle(PrepInk.lightBlue).monospacedDigit().padding(.bottom, 12)
            VStack(alignment: .leading, spacing: 9) {
                ForEach(Array(st.rows.enumerated()), id: \.offset) { i, r in
                    PrepRow(label: r.label, ok: r.ok, cur: !r.ok && first == i, extra: r.extra)
                }
            }
            .frame(maxWidth: 380).padding(.bottom, 16)
            Text(gateMessage(gate, client: client)).font(.q(14)).foregroundStyle(Color(hex: 0xa9a9a9)).multilineTextAlignment(align == .center ? .center : .leading)
            if client < 2 {
                Text("Elapsed \(formatTime(pb.elapsed))").font(.q(13)).foregroundStyle(Color(hex: 0x8a8a90)).monospacedDigit().padding(.top, 4)
                Text(slow ? "This download is taking awhile, you might want to come back later." : (pb.busy ? "Multiple people have requested different movies, it’s recommended that you come back later since stutter may occur" : "This won’t take long, you can either come back or wait for the loading to conclude."))
                    .font(.q(14)).foregroundStyle(slow || pb.busy ? Color(hex: 0xffcf7a) : Color(hex: 0xc9c9c9))
                    .multilineTextAlignment(align == .center ? .center : .leading).frame(maxWidth: 380).padding(.top, 10)
                if low && client == 0 {
                    Button { Task { await force1080() } } label: {
                        Text(forcing.isEmpty ? "Downloading in \(gate?.quality ?? ""). Tap to force 1080p (this will take longer)" : forcing)
                            .font(.q(13)).foregroundStyle(PrepInk.lightBlue).underline().multilineTextAlignment(align == .center ? .center : .leading)
                    }
                    .buttonStyle(.plain).disabled(!forcing.isEmpty).padding(.top, 10).frame(maxWidth: 380)
                }
                VStack(spacing: 8) {
                    if showAnyway { Btn(label: "Play anyway", kind: .primary) { pb.playAnyway() } }
                    Btn(label: "Leave and download", action: onLeave)
                    if !pb.tmdb.isEmpty {
                        Btn(label: discarding ? "Discarding…" : "Leave and discard", kind: .danger, busy: discarding) {
                            discarding = true
                            Task { _ = try? await Api.request("/JellyUI/Discard/\(pb.tmdb)", method: "POST", quiet: true); onLeave() }
                        }
                    }
                }
                .frame(maxWidth: 420).padding(.top, 20)
            }
        }
    }

    private func force1080() async {
        guard forcing.isEmpty, !pb.tmdb.isEmpty else { return }
        forcing = "Looking for a 1080p release…"
        do {
            let d = try await Api.request("/OnDemand/Force1080/\(pb.tmdb)", method: "POST", quiet: true)
            let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any]
            let gb = (o?["sizeGb"] ?? o?["SizeGb"]).map { " (\($0) GB)" } ?? ""
            forcing = "Switching to 1080p\(gb)…"
        } catch let e as ApiError {
            forcing = e.status == 404 ? "No 1080p release was found" : (e.status == 403 ? "You can’t change the quality" : "Couldn’t switch to 1080p")
        } catch { forcing = "Couldn’t switch to 1080p" }
        try? await Task.sleep(nanoseconds: 6_000_000_000)
        forcing = ""
    }
}

// MARK: - The player

/// what the glass bar has opened into
private enum VTray { case episodes, subs, speed, more, quality, cast, similar }
private let SPEEDS: [Float] = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2]
private func speedText(_ s: Float) -> String { String(format: "%g", s) + "x" }

/// a view's player, made once (made with the view, there was a new one at each of its changes)
final class PlayerBox { lazy var player = AVPlayer() }

struct Stage: View {
    let pb: VideoModel
    var onExit: () -> Void
    private let settings = Settings.shared
    @Environment(Nav.self) private var nav

    @State private var box = PlayerBox()
    private var player: AVPlayer { box.player }
    @State private var layer: AVPlayerLayer?
    @State private var pip: AVPictureInPictureController?
    /// popped out with the button (not by leaving the app): it stays out when the app is opened again
    @State private var pipAsked = false
    @State private var playing = false
    @State private var buffering = true
    @State private var swapMsg = ""
    @State private var playErr = ""
    @State private var visible = true
    @State private var flash: (text: String, side: Int)?
    @State private var cues: [Cue] = []
    @State private var textSub = -1
    @State private var segs: [Segment] = []
    @State private var skipSeg: Segment?
    @State private var shown = Set<String>()
    @State private var position: Double = 0
    @State private var buffered: Double = 0
    @State private var scrub: Double?
    @State private var fav = false
    @State private var landscapeLock = true
    @State private var hideTask: Task<Void, Never>?
    @State private var lastKey = -1
    @State private var lastGood: Double = 0
    @State private var errRetries = 0
    @State private var observers = Observers()
    @State private var reported = false
    @State private var stopped = false
    @State private var chosenFor = ""
    @State private var lastTap = (t: Date.distantPast, side: 0)
    @State private var seekPending: Double = 0
    @State private var infoAt: Double = -10
    @State private var progressTask: Task<Void, Never>?
    @State private var cueReq = 0
    @State private var flashN = 0
    @State private var keepPaused = false

    @State private var tray: VTray?
    @AppStorage("videoHint") private var hintSeen = false
    @State private var hint = false
    @State private var wasPaused = true
    /// the chosen speed, and whether a finger resting on the picture has it at double for now
    @State private var speed: Float = 1
    @State private var fast = false
    @State private var fastEnded = Date.distantPast
    @GestureState private var resting = false
    /// touches off, until unlocked from the button a tap brings up
    @State private var locked = false
    @State private var unlockShown = false
    @State private var unlockTask: Task<Void, Never>?
    /// the picture zoomed until it fills the screen; `pinch` is its size while two fingers have it
    @State private var filled = false
    @State private var pinch: CGFloat?
    /// one finger on the picture: sideways moves through the film, up and down on the left is the brightness, down anywhere else pulls the player away
    private enum Slide { case none, bright, pull, scrub, other }
    @State private var slide = Slide.none
    @GestureState private var sliding = false
    @State private var bright: CGFloat?
    @State private var brightFrom: CGFloat = 0
    @State private var brightBefore: CGFloat? // put back on the way out
    @State private var pull: CGFloat = 0
    @State private var scrubFrom: (at: Double, shown: Bool) = (0, true)
    /// only the seek bar came up, for a slide on the picture
    @State private var barOnly = false
    /// skips in a row add up, each from where the last one was going (the player's own clock is still behind)
    @State private var skipRun: (side: Int, sum: Int, to: Double, at: Date) = (0, 0, 0, .distantPast)
    /// the next-episode card: how long it has counted (nil: not up), and whether it was waved away for these credits
    @State private var cardT: Double?
    @State private var cardOff = false

    final class Observers {
        var time: Any?
        var items: [NSKeyValueObservation] = []
        var status: NSKeyValueObservation?
        var end: NSObjectProtocol?
    }

    private var now: Double { let t = player.currentTime().seconds; return t.isFinite ? t : position }

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            ZStack {
                Color.black
                PlayerSurface(player: player) { l in
                    layer = l
                    pip = AVPictureInPictureController(playerLayer: l)
                    pip?.canStartPictureInPictureAutomaticallyFromInline = true
                }
                .scaleEffect(pinch ?? (filled ? fillScale : 1)).ignoresSafeArea()
                picture(w)

                subtitles(bottom: visible ? 124 + Insets.bottom : 36 + Insets.bottom)
                if let f = flash {
                    Text(f.text).font(.qb(20)).heavy(0.5).foregroundStyle(.white).padding(.horizontal, 18).padding(.vertical, 10)
                        .background(Color.black.opacity(0.55), in: Capsule())
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: f.side < 0 ? .leading : (f.side > 0 ? .trailing : .center))
                        .padding(.horizontal, w * 0.14).allowsHitTesting(false)
                }
                if buffering || !swapMsg.isEmpty {
                    VStack(spacing: 8) { ProgressView().tint(.white).scaleEffect(1.3); if !swapMsg.isEmpty { Text(swapMsg).font(.q(14)).foregroundStyle(.white) } }.allowsHitTesting(false)
                }
                if !playErr.isEmpty {
                    VStack(spacing: 16) {
                        Text(playErr).font(.q(15)).foregroundStyle(Color.dimText).multilineTextAlignment(.center)
                        HStack(spacing: 8) {
                            Btn(label: "Try again", kind: .primary) {
                                playErr = ""
                                // a failed episode switch retries the episode the user picked, not the one still on screen
                                Task { if let p = pb.pendingId { await goTo(p) } else { await reopen(label: "Reconnecting…") } }
                            }
                            Btn(label: "Back", action: exit)
                        }.frame(maxWidth: 360)
                    }.frame(maxWidth: .infinity, maxHeight: .infinity).background(Color.black.opacity(0.7))
                }
                controls(w)
                over(w)
            }
            .ignoresSafeArea()
            .clipShape(RoundedRectangle(cornerRadius: min(28, pull / 4), style: .continuous))
            .scaleEffect(1 - min(0.12, pull / 2400)).offset(y: pull)
        }
        .persistentSystemOverlays(.hidden)
        .onAppear { setup() }
        .onDisappear { teardown() }
        .onChange(of: pb.source) { _, s in if let s { Task { await swap(to: s) } } }
        .onChange(of: pb.phase) { _, p in if p == .error { buffering = false; swapMsg = ""; playErr = pb.error } }
        .task(id: pb.ms?.id) { await chooseDefaultSub() }
        .task(id: pb.itemId) { await loadSegments() }
        .task { await segmentLoop() }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { _ in
            // popped out earlier and closed since: leaving the app now is the system's doing, not the button's
            if pip?.isPictureInPictureActive != true { pipAsked = false }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in Task { await pipBack() } }
        .onChange(of: Net.shared.metered) { _, m in if m { Task { await onData() } } }
    }

    // MARK: setup

    /// Back in the app after leaving it with the film playing in its small window: the film returns to the screen by itself.
    private func pipBack() async {
        guard !pipAsked else { return }
        // coming back at once, the window may still be opening
        for _ in 0..<8 {
            if pip?.isPictureInPictureActive == true { pip?.stopPictureInPicture(); return }
            try? await Task.sleep(for: .milliseconds(200))
            if UIApplication.shared.applicationState != .active || pipAsked { return }
        }
    }

    /// The Wi-Fi went and the film is now on mobile data: down to the quality chosen for that (never up mid-film).
    private func onData() async {
        try? await Task.sleep(for: .seconds(3)) // not for a moment's drop
        let most = settings.videoBitrate
        guard Net.shared.metered, pb.local == nil, !pb.isLive, pb.phase == .ready, pb.maxBitrate > most, !stopped else { return }
        await reopen(bitrate: most, label: "On mobile data: lowering the quality…")
    }

    private func setup() {
        fav = pb.favourite
        Orient.set(.landscape)
        PlayerModel.shared.video = player
        UIApplication.shared.isIdleTimerDisabled = true
        player.allowsExternalPlayback = true
        PlayerModel.shared.pause()
        let o = observers
        o.time = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.25, preferredTimescale: 600), queue: .main) { t in
            let s = t.seconds
            if s.isFinite {
                position = s
                if s > 1 { lastGood = s }
                if abs(s - infoAt) >= 2 { infoAt = s; nowPlayingInfo(elapsed: s) }
            }
            if let r = player.currentItem?.loadedTimeRanges.first?.timeRangeValue {
                let b = r.start.seconds + r.duration.seconds
                if b.isFinite { buffered = b }
            }
        }
        o.items.append(player.observe(\.timeControlStatus, options: [.new]) { p, _ in
            DispatchQueue.main.async {
                playing = p.timeControlStatus == .playing
                if playing && !pb.clientStarted { pb.clientStarted = true }
                buffering = p.timeControlStatus == .waitingToPlayAtSpecifiedRate
                // only a real pause or start brings the controls up: a change of speed or a wait for the network reports here too
                let paused = p.timeControlStatus == .paused
                if paused { wake(stay: true) } else if wasPaused { wake() }
                if playing, !hintSeen, !pb.isLive { hintSeen = true; showHint() }
                wasPaused = paused
                if reported && !stopped { pb.report("Progress", position: now, paused: !playing) }
            }
        })
        if let s = pb.source { Task { await swap(to: s) } }
        progressTask?.cancel()
        progressTask = Task { // progress every 10 s
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 10_000_000_000)
                if reported && !stopped { pb.report("Progress", position: now, paused: !playing) }
            }
        }
    }

    private func teardown() {
        reportStop()
        if let b = brightBefore { Insets.window?.windowScene?.screen.brightness = b }
        unlockTask?.cancel()
        if let t = observers.time { player.removeTimeObserver(t) }
        if let e = observers.end { NotificationCenter.default.removeObserver(e) }
        PlayerModel.shared.video = nil
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        PlayerModel.shared.republishNowPlaying()
        observers.status?.invalidate()
        observers.items.forEach { $0.invalidate() }
        observers.items = []
        player.pause()
        player.replaceCurrentItem(with: nil)
        hideTask?.cancel()
        progressTask?.cancel()
        progressTask = nil
        UIApplication.shared.isIdleTimerDisabled = false
        Orient.set(.portrait) // idempotent: any way out of the player leaves the app upright
    }

    private func swap(to src: VSource) async {
        guard src.key != lastKey else { return }
        lastKey = src.key
        buffering = true
        let item = AVPlayerItem(url: src.url)
        item.audioTimePitchAlgorithm = .timeDomain // voices keep their pitch at other speeds
        if let e = observers.end { NotificationCenter.default.removeObserver(e) }
        observers.end = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { _ in ended() }
        observers.status?.invalidate()
        observers.status = item.observe(\.status, options: [.new]) { i, _ in
            DispatchQueue.main.async {
                if i.status == .readyToPlay {
                    buffering = false; playErr = ""; errRetries = 0
                    // a seek made before the stream was ready can be dropped: check the resume point once it is
                    if seekPending > 1 {
                        let want = seekPending
                        seekPending = 0
                        if abs(now - want) > 3 { player.seek(to: CMTime(seconds: want, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) { _ in } }
                    }
                }
                if i.status == .failed {
                    if errRetries < 2 && !pb.isLive {
                        errRetries += 1; swapMsg = "Reconnecting…"
                        Task {
                            do { try await pb.open(pb.itemId, at: max(lastGood - 2, 0)) }
                            catch { swapMsg = ""; buffering = false; playErr = (error as? ApiError)?.message ?? "Playback error" }
                        }
                    } else { buffering = false; playErr = i.error?.localizedDescription ?? "Playback error" }
                }
            }
        }
        player.replaceCurrentItem(with: item)
        let start = pb.startSec
        if !pb.isLive && start > 1 { await player.seek(to: CMTime(seconds: start, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) }
        position = start
        seekPending = (!pb.isLive && start > 1) ? start : 0
        if seekPending > 0 { showFlash("Resumed at \(formatTime(start))") }
        nowPlayingInfo(elapsed: start)
        PlayerModel.shared.pause() // a film must not play over a song
        if keepPaused { keepPaused = false } else { player.play() }
        swapMsg = ""
        // a new film or episode opens a play session; a quality, audio, subtitle change or reconnect (reopen) continues it
        let fresh = !reported
        reported = true; stopped = false
        pb.report(fresh ? "Playing" : "Progress", position: start, paused: false)
    }

    private func nowPlayingInfo(elapsed: Double) {
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: pb.epLabel.isEmpty ? pb.title : pb.title + " · " + pb.epLabel,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: elapsed,
            MPNowPlayingInfoPropertyPlaybackRate: player.timeControlStatus == .paused ? 0.0 : Double(player.rate > 0 ? player.rate : speed),
            MPNowPlayingInfoPropertyMediaType: MPNowPlayingInfoMediaType.video.rawValue,
        ]
        if pb.duration > 0 { info[MPMediaItemPropertyPlaybackDuration] = pb.duration }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func reportStop(finished: Bool = false) {
        guard reported, !stopped else { return }
        stopped = true
        pb.report("Stopped", position: finished && pb.duration > 0 ? pb.duration : (now > 0 ? now : lastGood), paused: true)
    }

    private func exit() {
        reportStop()
        player.pause()
        onExit()
    }

    private func ended() {
        if pb.isLive { return }
        // the stream stopped early (still downloading), not the end of the film
        if pb.duration > 0, now < pb.duration - 15, pb.downloaded > 0, pb.downloaded < 99 {
            Task {
                do { try await pb.open(pb.itemId, at: max(0, now - 2)) }
                catch { buffering = false; playErr = (error as? ApiError)?.message ?? "Playback error" }
            }
            return
        }
        reportStop()
        if settings.autoNext, let n = pb.nextId {
            Task { await goTo(n) }
        } else { exit() }
    }

    /// `finished`: left at the credits for the next one, so this one counts as watched to its end
    private func goTo(_ id: String, finished: Bool = false) async {
        reportStop(finished: finished)
        tray = nil; cardT = nil; cardOff = false; skipRun.at = .distantPast
        player.pause()
        swapMsg = "Opening…"; buffering = true; playErr = ""
        cueReq += 1; cues = []; segs = []; skipSeg = nil; shown = []; chosenFor = ""; textSub = -1
        reported = false; stopped = false; errRetries = 0; position = 0; scrub = nil
        await pb.switchTo(id)
        fav = pb.favourite
    }

    // MARK: controls

    private func wake(stay: Bool = false) {
        withAnimation(.easeOut(duration: 0.16)) { visible = true }
        hideTask?.cancel()
        if slide != .scrub { barOnly = false }
        if stay { return }
        hideTask = Task {
            try? await Task.sleep(nanoseconds: 3_500_000_000)
            if Task.isCancelled || tray != nil || player.timeControlStatus == .paused { return } // paused: they stay (a tap puts them away)
            withAnimation(.easeOut(duration: 0.26)) { visible = false }
        }
    }

    private func tap(_ x: CGFloat, _ w: CGFloat) {
        let side = x < w * 0.35 ? -1 : (x > w * 0.65 ? 1 : 0)
        let t = Date()
        if hint { withAnimation(.easeOut(duration: 0.25)) { hint = false }; return }
        if tray != nil { closeTray(); return }
        if fast || t.timeIntervalSince(fastEnded) < 0.3 { return } // the finger that held it at double speed coming off
        // while a double tap's skip is still showing, each further tap there skips again
        if side != 0, skipRun.side == side, t.timeIntervalSince(skipRun.at) < 0.8 {
            lastTap = (t, side)
            skip(side < 0 ? -settings.skipBack : settings.skipFwd)
            return
        }
        if side != 0, t.timeIntervalSince(lastTap.t) < 0.32, lastTap.side == side {
            lastTap = (t, side)
            skip(side < 0 ? -settings.skipBack : settings.skipFwd)
            return
        }
        lastTap = (t, side)
        // the middle has no double tap to wait for
        if side == 0 { if visible { withAnimation(.easeOut(duration: 0.22)) { visible = false } } else { wake() }; return }
        Task {
            try? await Task.sleep(nanoseconds: 320_000_000)
            if lastTap.t != t || tray != nil { return }
            if visible { withAnimation(.easeOut(duration: 0.22)) { visible = false } } else { wake() }
        }
    }

    private func run(_ f: @escaping () async -> Void) { Task { await f() } }

    private func togglePlay() { if player.timeControlStatus == .paused { player.play() } else { player.pause() }; wake() }

    /// An on-demand file only exists up to the downloaded point: seeking past it would just stall, so stop just short of it.
    private func limit(_ sec: Double) -> Double {
        guard pb.downloaded > 0, pb.downloaded < 99.95, pb.duration > 0 else { return sec }
        let mx = max(0, pb.duration * pb.downloaded / 100 - 20)
        return sec > mx && sec > now ? max(now, mx) : sec
    }

    private func seekTo(_ sec: Double, show: Bool = true) {
        if pb.isLive { return }
        let t = max(0, min(limit(sec), pb.duration > 0 ? pb.duration : sec))
        player.seek(to: CMTime(seconds: t, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
        position = t
        if show { wake() }
    }

    private func skip(_ d: Int) {
        if pb.isLive { return }
        let side = d > 0 ? 1 : -1, run = skipRun.side == side && Date().timeIntervalSince(skipRun.at) < 0.8
        let to = max(0, min(limit((run ? skipRun.to : now) + Double(d)), pb.duration > 0 ? pb.duration : .infinity))
        skipRun = (side, (run ? skipRun.sum : 0) + d, to, Date())
        // skipping from the picture leaves the controls as they are
        seekTo(to, show: visible)
        showFlash((d > 0 ? "+" : "−") + "\(abs(skipRun.sum))s", side: side)
        UISelectionFeedbackGenerator().selectionChanged()
    }

    private func showFlash(_ t: String, side: Int = 0) {
        flashN += 1
        let n = flashN
        flash = (t, side)
        // an older flash's timer must not clear a newer flash early
        Task { try? await Task.sleep(nanoseconds: 700_000_000); if flashN == n { flash = nil } }
    }

    private func reopen(sub: Int? = nil, audio: Int? = nil, bitrate: Int? = nil, label: String = "Changing…") async {
        let at = now
        // the new stream keeps this one's paused state; swap() reads and clears this
        keepPaused = player.timeControlStatus == .paused
        swapMsg = label
        do { try await pb.open(pb.itemId, at: at, sub: sub, audio: audio, bitrate: bitrate) }
        catch { keepPaused = false; swapMsg = "Could not change that"; try? await Task.sleep(nanoseconds: 2_500_000_000); swapMsg = "" }
    }

    // MARK: subtitles and segments

    private func loadCues(_ s: MStream?) async {
        cueReq += 1
        let mine = cueReq
        guard let s, let ms = pb.ms else { cues = []; return }
        let path = s.deliveryUrl ?? "/Videos/\(pb.itemId)/\(ms.id)/Subtitles/\(s.index)/0/Stream.vtt"
        // a download's subtitles are files on the phone
        let url = path.hasPrefix("file://") ? URL(string: path) : Api.keyed(path)
        guard let u = url, let (d, _) = try? await URLSession.shared.data(from: u), let t = String(data: d, encoding: .utf8) else {
            if mine == cueReq { cues = [] }
            return
        }
        // a later subtitle choice (or another episode) made while this one downloaded wins
        guard mine == cueReq else { return }
        cues = VTT.parse(t)
    }

    private func chooseDefaultSub() async {
        guard let ms = pb.ms, chosenFor != pb.itemId else { return }
        chosenFor = pb.itemId
        let idx = pickDefaultSub(ms.subs, ms.audio, defAudio: ms.defaultAudio, defSub: ms.defaultSub)
        guard let st = ms.subs.first(where: { $0.index == idx }) else { return }
        if st.isText == false { if pb.subIndex != idx { await reopen(sub: idx) } }
        else { textSub = idx; await loadCues(st) }
    }

    private func chooseSub(_ idx: Int) async {
        closeTray()
        let st = pb.ms?.subs.first { $0.index == idx }
        let burning = pb.subIndex > -1
        cueReq += 1
        if idx == -1 { textSub = -1; cues = []; if burning { await reopen(sub: -1) }; return }
        if st?.isText == false { textSub = -1; cues = []; await reopen(sub: idx) }
        else { textSub = idx; await loadCues(st); if burning { await reopen(sub: -1) } }
    }

    private func loadSegments() async {
        segs = []
        guard !pb.isLive, !pb.itemId.isEmpty else { return }
        let found = await Api.segments(pb.itemId)
        // the task is cancelled when the episode changes: an old answer must not land on the new one
        guard !Task.isCancelled else { return }
        segs = found
    }

    private func segLabel(_ t: String) -> String { t == "Outro" ? "Credits" : (["Intro", "Recap", "Preview"].contains(t) ? t : "Segment") }
    private func action(for t: String) -> String {
        t == "Intro" ? settings.segIntro : t == "Outro" ? settings.segOutro : t == "Recap" ? settings.segRecap : t == "Preview" ? settings.segPreview : "none"
    }

    /// How long the card counts, or nil when the credits' length decides (no credits marked: the last 15 seconds play out)
    private var credits: Segment? { segs.last { $0.type == "Outro" } }
    private var cardTotal: Double { credits == nil ? 15 : 10 }
    private var cardLeft: Double? {
        guard settings.autoNext, let c = cardT else { return nil }
        return credits == nil ? max(0, pb.duration - position) : max(0, cardTotal - c)
    }

    /// Puts the next-episode card up as the credits start, counts it down while the picture plays, and moves on. True while these
    /// are credits the card covers. Not when a scene follows them (the skip button takes you there instead).
    private func nextUp(_ t: Double) -> Bool {
        guard let n = pb.nextId, !pb.isLive, pb.duration > 60, playErr.isEmpty, settings.segOutro != "none", !stopped else { cardT = nil; return false }
        let zone: Bool
        if let o = credits { zone = settings.segOutro == "ask" && t >= o.start && t < pb.duration && pb.duration - o.end < 20 }
        else { zone = t >= pb.duration - 15 && t < pb.duration }
        guard zone else { if cardT != nil { withAnimation(.easeOut(duration: 0.25)) { cardT = nil } }; cardOff = false; return false }
        if cardOff { return true }
        guard let c = cardT else { withAnimation(.spring(response: 0.42, dampingFraction: 0.82)) { cardT = 0 }; return true }
        if playing && !buffering && tray == nil && scrub == nil && slide == .none { cardT = c + 0.5 }
        if settings.autoNext, credits != nil, c + 0.5 >= cardTotal { Task { await goTo(n, finished: true) } }
        return true
    }

    private func segmentLoop() async {
        while !Task.isCancelled {
            try? await Task.sleep(nanoseconds: 500_000_000)
            let t = now
            let credits = nextUp(t)
            guard !segs.isEmpty else { continue }
            guard let seg = segs.first(where: { t >= $0.start && t < $0.end - 1 }) else { skipSeg = nil; continue }
            let act = action(for: seg.type)
            let key = seg.type + String(seg.start)
            if act == "auto" && !shown.contains(key) {
                shown.insert(key)
                player.seek(to: CMTime(seconds: seg.end, preferredTimescale: 600)) { _ in }
                showFlash("Skipped \(segLabel(seg.type))")
            } else if credits && seg.type == "Outro" {
                skipSeg = nil // the next-episode card stands in for the button
            } else if act == "ask" && !shown.contains(key) {
                shown.insert(key)
                skipSeg = seg
                Task { try? await Task.sleep(nanoseconds: 7_000_000_000); if skipSeg == seg { skipSeg = nil } }
            }
        }
    }

    // MARK: layout

    @ViewBuilder private func subtitles(bottom: CGFloat) -> some View {
        if !cues.isEmpty {
            TimelineView(.animation(minimumInterval: 0.15, paused: Away.shared.on)) { _ in
                let text = VTT.at(cues, now - settings.subOffset).map { $0.text }.joined(separator: "\n")
                if !text.isEmpty {
                    Text(text).font(.system(size: CGFloat(settings.subSize), weight: settings.subBold ? .heavy : .semibold)).foregroundStyle(.white).multilineTextAlignment(.center)
                        .padding(.horizontal, settings.subBackground ? 10 : 0).padding(.vertical, settings.subBackground ? 3 : 0)
                        .background(settings.subBackground ? Color.black.opacity(0.7) : .clear, in: RoundedRectangle(cornerRadius: 6))
                        .shadow(color: settings.subBackground ? .clear : .black.opacity(0.95), radius: 4, y: 1)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom).padding(.horizontal, 32).padding(.bottom, bottom)
                }
            }.allowsHitTesting(false)
        }
    }

    private func controls(_ w: CGFloat) -> some View {
        let padL = max(Insets.window?.safeAreaInsets.left ?? 0, 16), padR = max(Insets.window?.safeAreaInsets.right ?? 0, 16), wide = w > 500
        let fallback = player.currentItem?.duration.seconds ?? 0
        let total = pb.duration > 0 ? pb.duration : (fallback.isFinite ? fallback : 0)
        let calm = scrub == nil && !hint && !barOnly // a scrub, or the hint, has the screen to itself
        return ZStack {
            // dark only behind the writing: the picture between stays as it is
            VStack(spacing: 0) {
                LinearGradient(colors: [.black.opacity(0.7), .clear], startPoint: .top, endPoint: .bottom).frame(height: wide ? 110 : 170)
                Spacer(minLength: 0)
                LinearGradient(colors: [.clear, .black.opacity(0.8)], startPoint: .top, endPoint: .bottom).frame(height: wide ? 200 : 320)
            }
            .allowsHitTesting(false)
            VStack(spacing: 0) {
                HStack(spacing: 10) {
                    round("chevron.down", "Close") { exit() }
                    VStack(spacing: 1) {
                        Text(pb.title).font(.q(17)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(1)
                        if !pb.epLabel.isEmpty { Text(pb.epLabel).font(.q(13)).foregroundStyle(Color(hex: 0xc4c4c4)).lineLimit(1) }
                    }
                    .frame(maxWidth: .infinity)
                    round("ellipsis", "More", on: tray == .more) { tray == .more ? closeTray() : open(.more) }
                }
                .padding(.leading, padL).padding(.trailing, padR).padding(.top, wide ? 16 : Insets.top + 4)
                .opacity(calm ? 1 : 0)
                if wide, !playing, !buffering, calm, tray == nil, pb.clientStarted, !pb.cast.isEmpty { castStrip.padding(.leading, padL + 2).padding(.top, 12) }
                Spacer(minLength: 0)
                // the times sit either side of the bar where there is room
                VStack(spacing: tray != nil ? 10 : wide ? -18 : 12) {
                    if pb.isLive {
                        Text("LIVE").font(.system(size: 11, weight: .heavy)).tracking(1).foregroundStyle(.white).padding(.horizontal, 8).padding(.vertical, 2)
                            .background(Color.danger, in: RoundedRectangle(cornerRadius: 4)).frame(maxWidth: .infinity, alignment: .leading).frame(height: 32)
                    } else {
                        VideoSeek(pos: { now }, duration: total, buffered: { buffered }, downloaded: pb.downloaded, active: visible, held: slide == .scrub ? scrub : nil, speed: speed, chapters: pb.chapters, trick: pb.stills, limit: limit,
                                  onScrub: { s in scrub = s; wake(stay: true) }, onSeek: { s in scrub = nil; seekTo(s) })
                    }
                    bar(w - padL - padR, wide: wide).opacity(calm ? 1 : 0)
                }
                .padding(.leading, padL).padding(.trailing, padR).padding(.bottom, wide ? 12 : Insets.bottom + 12)
            }
            HStack(spacing: wide ? 30 : 6) {
                if pb.isEpisode { step("backward.end.fill", "Previous episode", pb.prevId) }
                if !pb.isLive { jump(-settings.skipBack) }
                Button { togglePlay() } label: {
                    Sym(playing ? "pause.fill" : "play.fill", 46).frame(width: 84, height: 84).contentShape(Rectangle())
                        .contentTransition(.opacity)
                }.buttonStyle(PressStyle()).accessibilityLabel(playing ? "Pause" : "Play")
                if !pb.isLive { jump(settings.skipFwd) }
                if pb.isEpisode { step("forward.end.fill", "Next episode", pb.nextId) }
            }
            // no discs behind them: a soft shadow keeps them readable over a bright picture
            .foregroundStyle(.white).shadow(color: .black.opacity(0.55), radius: 7, y: 1)
            // out of the way of the scrubbing picture and of whatever the bar has opened
            .opacity(calm && !buffering && (tray == nil || !wide) ? 1 : 0).allowsHitTesting(calm && (tray == nil || !wide))
        }
        .animation(.easeOut(duration: 0.16), value: calm)
        .opacity(visible && !locked ? 1 : 0).allowsHitTesting(visible && !locked)
    }

    // MARK: the glass bar

    /// The player's one bar. A button on it opens what it is for in the same piece of glass, with the film still in view above.
    private func bar(_ room: CGFloat, wide: Bool) -> some View {
        let small = tray == .speed || tray == .quality || tray == .subs
        return Group {
            if tray == .more {
                more.frame(maxWidth: 470).transition(.opacity)
            } else if let t = tray {
                trayView(t).frame(width: small ? min(room, 560) : room).transition(.opacity)
            } else {
                HStack(spacing: 0) {
                    barBtn("lock.open", "Lock") { lock() }
                    if !pb.isLive { barBtn("gauge.with.needle", speed == 1 ? "Speed" : speedText(speed), on: speed != 1) { open(.speed) } }
                    if pb.eps.count > 1 { barBtn("rectangle.stack", "Episodes") { open(.episodes) } }
                    if !(pb.ms?.subs.isEmpty ?? true) || (pb.ms?.audio.count ?? 0) > 1 {
                        barBtn("captions.bubble", "Subtitles", on: pb.subIndex > -1 || textSub > -1) { open(.subs) }
                    }
                }
                .padding(.horizontal, 8).fixedSize().transition(.opacity)
            }
        }
        // the glass is behind, not on, the buttons: on them it takes their taps
        .background { Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.45)), in: RoundedRectangle(cornerRadius: 26, style: .continuous)).allowsHitTesting(false) }
        .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 26, style: .continuous)).onTapGesture {} // between its buttons it is still the bar, not the picture
        .frame(maxWidth: .infinity)
    }

    private func barBtn(_ sf: String, _ label: String, on: Bool = false, wide: CGFloat? = 70, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Sym((on ? sf + ".fill" : sf), 18).frame(height: 22)
                Text(label).font(.q(12)).lineLimit(1).minimumScaleFactor(0.85)
            }
            .foregroundStyle(on ? Color.pink : Color(hex: 0xf2f2f2)).frame(width: wide, height: 54).frame(maxWidth: wide == nil ? .infinity : nil).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
    }

    @ViewBuilder private func trayView(_ t: VTray) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if t == .episodes {
                VEpisodeRow(eps: pb.eps, current: pb.itemId, close: closeTray) { id in Task { await goTo(id) } }
            } else {
                HStack {
                    Text(t == .speed ? "Speed" : t == .quality ? "Quality" : t == .cast ? "Cast" : t == .similar ? "Similar" : "Subtitles and audio").font(.qb(17)).foregroundStyle(Color.pink)
                    Spacer()
                    TrayClose(action: closeTray)
                }
                .padding(.leading, 18).padding(.trailing, 10)
                switch t {
                case .speed: HStack(spacing: 6) { ForEach(SPEEDS, id: \.self) { s in pick(speedText(s), on: s == speed) { setSpeed(s) } } }.padding(.horizontal, 14)
                case .quality:
                    let now = pb.maxBitrate >= 120_000_000 ? 120_000_000 : pb.maxBitrate
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) { ForEach(BITRATES_VIDEO, id: \.value) { q in
                            pick(q.label, on: q.value == now, pad: 16) { closeTray(); settings.videoBitrate = q.value; run { await reopen(bitrate: q.value, label: "Changing quality…") } }
                        } }.padding(.horizontal, 14)
                    }
                case .cast: VCastRow(cast: pb.cast)
                case .similar: VSimilarRow(items: pb.similar) { it in exit(); nav.go(it.route) }
                default: tracks
                }
            }
        }
        .padding(.top, 8).padding(.bottom, 14)
    }

    private func pick(_ text: String, on: Bool, pad: CGFloat = 0, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(text).font(.q(15)).foregroundStyle(on ? Color.bg : Color(hex: 0xf2f2f2)).lineLimit(1).padding(.horizontal, pad).frame(maxWidth: pad == 0 ? .infinity : nil).frame(height: 44)
                .background(on ? Color.pink : Color.white.opacity(0.12), in: Capsule())
        }
        .buttonStyle(PressStyle())
    }

    private var more: some View {
        HStack(spacing: 0) {
            if pb.local == nil { moreBtn("dial.medium", "Quality", on: pb.maxBitrate < 120_000_000) { open(.quality) } }
            if !pb.cast.isEmpty { moreBtn("person.2", "Cast") { open(.cast) } }
            if !pb.isLive, pb.local == nil { moreBtn("square.stack", "Similar") { open(.similar); Task { await pb.loadSimilar() } } }
            moreBtn("heart", "Favourite", on: fav) { fav.toggle(); let on = fav; Task { if await !Api.setFavourite(pb.itemId, on), fav == on { fav = !on } } }
            moreBtn("pip.enter", "Pop out") { closeTray(); pipAsked = true; pip?.startPictureInPicture() }
            moreBtn("rectangle.landscape.rotate", "Rotate", on: !landscapeLock) { landscapeLock.toggle(); Orient.set(landscapeLock ? .landscape : .allButUpsideDown) }
            Button(action: closeTray) { Sym("chevron.down", 13).foregroundStyle(Color(hex: 0xc4c4c4)).frame(width: 34, height: 54).contentShape(Rectangle()) }
                .buttonStyle(PressStyle()).accessibilityLabel("Close")
        }
        .padding(.horizontal, 6)
    }
    private func moreBtn(_ sf: String, _ label: String, on: Bool = false, _ action: @escaping () -> Void) -> some View {
        barBtn(sf, label, on: on, wide: nil, action)
    }

    /// subtitles on the left, and the sound beside them when there is a choice of it
    private var tracks: some View {
        let subs = pb.ms?.subs ?? [], audio = pb.ms?.audio ?? []
        let subSel = pb.subIndex > -1 ? pb.subIndex : textSub
        let audioSel = pb.audioIndex > -1 ? pb.audioIndex : (pb.ms?.defaultAudio ?? audio.first?.index ?? -1)
        return HStack(alignment: .top, spacing: 8) {
            if !subs.isEmpty {
                column(audio.count > 1 ? "Subtitles" : nil, [("Off", nil, subSel == -1, { run { await chooseSub(-1) } })] + subs.map { x in
                    (x.displayTitle ?? "\(x.language ?? "Subtitles")\(x.isForced ? " (forced)" : "")", x.isText == false ? "Picture subtitles: converted by the server" : nil, subSel == x.index, { run { await chooseSub(x.index) } })
                })
            }
            if audio.count > 1 {
                column(subs.isEmpty ? nil : "Audio", audio.map { x in (x.displayTitle ?? x.language ?? "Track \(x.index)", nil, audioSel == x.index, { closeTray(); run { await reopen(audio: x.index, label: "Changing audio…") } }) })
            }
        }
        .padding(.horizontal, 10)
    }
    private func column(_ name: String?, _ rows: [(label: String, sub: String?, on: Bool, press: () -> Void)]) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if let name { Text(name).font(.q(12)).foregroundStyle(Color.midText).padding(.leading, 12) }
            ScrollView {
                VStack(spacing: 2) {
                    ForEach(Array(rows.enumerated()), id: \.offset) { _, r in
                        Button(action: r.press) {
                            HStack(spacing: 8) {
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(r.label).font(.q(15)).foregroundStyle(r.on ? Color.pink : Color(hex: 0xf2f2f2)).lineLimit(1)
                                    if let s = r.sub { Text(s).font(.q(11)).foregroundStyle(Color.midText).lineLimit(1) }
                                }
                                Spacer(minLength: 0)
                                if r.on { Icon(name: "check", size: 18, color: .pink) }
                            }
                            .padding(.horizontal, 12).frame(minHeight: 40).background(r.on ? Color.white.opacity(0.1) : .clear, in: RoundedRectangle(cornerRadius: 12, style: .continuous)).contentShape(Rectangle())
                        }
                        .buttonStyle(PressStyle())
                    }
                }
            }
            .frame(height: min(150, CGFloat(rows.count) * 44))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func round(_ sf: String, _ label: String, on: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Sym(sf, 17).foregroundStyle(on ? Color.pink : .white).frame(width: 44, height: 44)
                .background { Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.35)), in: Circle()).allowsHitTesting(false) }.contentShape(Circle())
        }
        .buttonStyle(PressStyle()).accessibilityLabel(label)
    }

    /// skip back or on, with the number of seconds in it
    private func jump(_ d: Int) -> some View {
        Button { skip(d) } label: {
            Image(decorative: "ic.replay").resizable().scaledToFit().scaleEffect(x: d > 0 ? -1 : 1).frame(width: 42, height: 42)
                .overlay { Text("\(abs(d))").font(.system(size: 11, weight: .bold, design: .rounded)) }
                .frame(width: 64, height: 72).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle()).accessibilityLabel(d < 0 ? "Back \(-d) seconds" : "Forward \(d) seconds")
    }

    /// the episode before or after (grey at the ends of the show)
    private func step(_ sf: String, _ label: String, _ id: String?) -> some View {
        Button { if let id { Task { await goTo(id) } } } label: { Sym(sf, 22).frame(width: 56, height: 72).contentShape(Rectangle()) }
            .buttonStyle(PressStyle()).disabled(id == nil).opacity(id == nil ? 0.35 : 1).accessibilityLabel(label)
    }

    private func showHint() {
        withAnimation(.easeOut(duration: 0.3)) { hint = true }
        Task { try? await Task.sleep(for: .seconds(9)); withAnimation(.easeOut(duration: 0.3)) { hint = false } }
    }
    /// the first film only: what a finger on the picture does
    private var hintCard: some View {
        HStack(alignment: .top, spacing: 0) {
            ForEach([("arrow.left.and.right", "Slide sideways", "Move through it"), ("sun.max", "Slide the left side", "Brightness"), ("hand.tap", "Hold", "Double speed"),
                     ("arrow.up.left.and.arrow.down.right", "Pinch out", "Fill the screen"), ("arrow.down", "Pull down", "Close")], id: \.1) { g in
                VStack(spacing: 6) {
                    Sym(g.0, 20).foregroundStyle(Color.pink).frame(height: 26)
                    Text(g.1).font(.q(13)).foregroundStyle(Color(hex: 0xf2f2f2))
                    Text(g.2).font(.q(12)).foregroundStyle(Color(hex: 0xc4c4c4))
                }
                .multilineTextAlignment(.center).frame(maxWidth: .infinity)
            }
        }
        .padding(.vertical, 18).padding(.horizontal, 10).frame(maxWidth: 640)
        .background { Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.55)), in: RoundedRectangle(cornerRadius: 26, style: .continuous)).allowsHitTesting(false) }
        .padding(.horizontal, 16).allowsHitTesting(false).transition(.opacity)
    }

    /// who is in it, while it is paused: the first few faces, and the whole cast on a tap
    private var castStrip: some View {
        Button { open(.cast) } label: {
            HStack(alignment: .top, spacing: 14) {
                ForEach(Array(pb.cast.prefix(5).enumerated()), id: \.offset) { _, p in
                    VStack(spacing: 4) {
                        VFace(url: p.img, size: 44)
                        Text(p.name).font(.q(11)).foregroundStyle(Color(hex: 0xd4d4d4)).lineLimit(1)
                    }
                    .frame(width: 70)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(PressStyle()).accessibilityLabel("Cast").frame(maxWidth: .infinity, alignment: .leading)
        .transition(.asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.3).delay(0.5)), removal: .opacity.animation(.easeOut(duration: 0.12))))
    }

    private func open(_ t: VTray) {
        wake(stay: true)
        withAnimation(.spring(response: 0.38, dampingFraction: 0.86)) { tray = t }
    }
    private func closeTray() { withAnimation(.spring(response: 0.34, dampingFraction: 0.9)) { tray = nil }; wake(stay: !playing) }

    // MARK: touches on the picture

    /// how much larger the picture is once it covers the whole screen (1 when its shape is the screen's own)
    private var fillScale: CGFloat {
        guard let v = player.currentItem?.presentationSize, v.width > 0, v.height > 0, let s = Insets.window?.bounds.size, s.height > 0 else { return 1 }
        let a = (v.width / v.height) / (s.width / s.height)
        return max(a, 1 / a)
    }

    private func picture(_ w: CGFloat) -> some View {
        Color.clear.contentShape(Rectangle())
            .onTapGesture(count: 1) { loc in tap(loc.x, w) }
            .gesture(slideGesture)
            .simultaneousGesture(LongPressGesture(minimumDuration: 0.4, maximumDistance: 12).sequenced(before: DragGesture(minimumDistance: 0))
                .updating($resting) { s, on, _ in if case .second = s { on = true } })
            .simultaneousGesture(MagnifyGesture(minimumScaleDelta: 0.03).onChanged { v in
                let most = fillScale, raw = (filled ? most : 1) * v.magnification
                // past either end it gives a little, and comes back
                pinch = raw > most ? most + (raw - most) * 0.15 : raw < 1 ? 1 - (1 - raw) * 0.15 : raw
            }.onEnded { v in
                let most = fillScale, to = filled ? v.magnification > 0.94 : v.magnification > 1.06
                if most > 1.02, to != filled { showFlash(to ? "Fill screen" : "Whole picture"); UISelectionFeedbackGenerator().selectionChanged() }
                withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) { filled = to; pinch = nil }
            })
            .onChange(of: resting) { _, on in
                if on {
                    guard playing, !pb.isLive, pinch == nil, slide == .none else { return }
                    fast = true
                    player.rate = speed >= 2 ? 3 : 2
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                } else if fast {
                    fast = false; fastEnded = Date()
                    if player.timeControlStatus != .paused { player.rate = speed }
                }
            }
            // a slide the system cut short never says it ended
            .onChange(of: sliding) { _, on in if !on { DispatchQueue.main.async { if !sliding, slide != .none { endSlide(close: false) } } } }
    }

    private var slideGesture: some Gesture {
        DragGesture(minimumDistance: 16, coordinateSpace: .global)
            .updating($sliding) { _, on, _ in on = true }
            .onChanged { v in
                guard let s = Insets.window?.bounds.size, !fast else { return }
                if pinch != nil { if slide != .none && slide != .other { endSlide(close: false) }; slide = .other; return }
                let dx = v.translation.width, dy = v.translation.height
                if slide == .none {
                    if v.startLocation.y < 28 || v.startLocation.y > s.height - 28 || tray != nil || hint { slide = .other }
                    else if abs(dx) > abs(dy) {
                        guard !pb.isLive, pb.duration > 0 else { slide = .other; return }
                        slide = .scrub; scrubFrom = (now, visible); barOnly = !visible
                        UISelectionFeedbackGenerator().selectionChanged()
                        wake(stay: true)
                    }
                    else if v.startLocation.x < s.width * 0.35 {
                        slide = .bright
                        brightFrom = Insets.window?.windowScene?.screen.brightness ?? 0.5
                        if brightBefore == nil { brightBefore = brightFrom }
                    } else { slide = dy > 0 ? .pull : .other }
                }
                if slide == .bright {
                    let b = max(0, min(1, brightFrom - dy / (s.height * 0.7)))
                    Insets.window?.windowScene?.screen.brightness = b
                    bright = b
                } else if slide == .pull { pull = max(0, dy)
                } else if slide == .scrub {
                    // the whole width is a quarter of the film, between a minute and a half and ten minutes: finer than the bar
                    let span = min(pb.duration, max(90, min(600, pb.duration / 4)))
                    scrub = limit(max(0, min(pb.duration, scrubFrom.at + dx / s.width * span)))
                }
            }
            .onEnded { v in
                let h = Insets.window?.bounds.height ?? 400
                if slide == .scrub, let to = scrub { seekTo(to, show: false) }
                endSlide(close: slide == .pull && (v.translation.height > h * 0.3 || v.predictedEndTranslation.height > h * 0.8))
            }
    }

    private func endSlide(close: Bool) {
        if slide == .scrub {
            scrub = nil
            // back to how it was: only the bar came up for this
            if scrubFrom.shown { wake(stay: !playing) } else {
                hideTask?.cancel()
                hideTask = Task {
                    try? await Task.sleep(for: .seconds(0.7))
                    if Task.isCancelled { return }
                    withAnimation(.easeOut(duration: 0.3)) { visible = false }
                    try? await Task.sleep(for: .seconds(0.3))
                    if !Task.isCancelled { barOnly = false }
                }
            }
        }
        slide = .none
        if close { exit(); return }
        withAnimation(.spring(response: 0.36, dampingFraction: 0.85)) { pull = 0 }
        if bright != nil { withAnimation(.easeOut(duration: 0.3).delay(0.5)) { bright = nil } }
    }

    // MARK: lock

    private func lock() {
        withAnimation(.easeOut(duration: 0.2)) { locked = true }
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        showUnlock()
    }
    private func showUnlock() {
        withAnimation(.easeOut(duration: 0.16)) { unlockShown = true }
        unlockTask?.cancel()
        unlockTask = Task {
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            if !Task.isCancelled { withAnimation(.easeOut(duration: 0.26)) { unlockShown = false } }
        }
    }

    private var lockCover: some View {
        ZStack(alignment: .bottom) {
            Color.clear.contentShape(Rectangle()).onTapGesture { showUnlock() }
            Button {
                withAnimation(.easeOut(duration: 0.2)) { locked = false; unlockShown = false }
                wake(stay: !playing)
            } label: {
                HStack(spacing: 8) { Sym("lock.fill", 15); Text("Unlock").font(.q(16)) }
                    .foregroundStyle(Color.bg).padding(.horizontal, 22).frame(height: 46).background(Color.pink, in: Capsule())
            }
            .buttonStyle(PressStyle()).opacity(unlockShown ? 1 : 0).allowsHitTesting(unlockShown).padding(.bottom, 34)
        }
    }

    // MARK: what lies over the controls

    @ViewBuilder private func over(_ w: CGFloat) -> some View {
        if fast {
            HStack(spacing: 6) { Text(speedText(speed >= 2 ? 3 : 2)).font(.q(15)); Sym("forward.fill", 12) }
                .foregroundStyle(.white).padding(.horizontal, 16).frame(height: 34).background(Color.black.opacity(0.55), in: Capsule())
                .frame(maxHeight: .infinity, alignment: .top).padding(.top, 22).allowsHitTesting(false)
        }
        if let b = bright {
            VStack(spacing: 10) {
                Sym(b > 0.5 ? "sun.max.fill" : "sun.min.fill", 18).foregroundStyle(.white)
                ZStack(alignment: .bottom) { Capsule().fill(Color.white.opacity(0.28)); Capsule().fill(Color.pink).frame(height: max(5, 120 * b)) }.frame(width: 5, height: 120)
            }
            .padding(.vertical, 14).frame(width: 44).background(Color.black.opacity(0.55), in: Capsule())
            .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, max(Insets.window?.safeAreaInsets.left ?? 0, 16) + 8).allowsHitTesting(false).transition(.opacity)
        }
        let lift: CGFloat = visible && !locked ? (w > 500 ? 126 : 176 + Insets.bottom) : 26
        let right = max(Insets.window?.safeAreaInsets.right ?? 0, 16)
        if let s = skipSeg, scrub == nil, tray == nil, !hint, !locked {
            Button { player.seek(to: CMTime(seconds: s.end, preferredTimescale: 600)); skipSeg = nil; showFlash("Skipped \(segLabel(s.type))") } label: {
                HStack(spacing: 7) { Text("Skip \(segLabel(s.type))").font(.q(15)); Sym("forward.fill", 12) }
                    .foregroundStyle(Color.bg).padding(.horizontal, 18).frame(height: 42).background(Color.pink, in: Capsule())
            }
            .buttonStyle(PressStyle())
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing).padding(.trailing, right).padding(.bottom, lift).transition(.opacity)
        }
        if cardT != nil, let n = pb.next, scrub == nil, tray == nil {
            VNextCard(ep: n, left: cardLeft, total: cardTotal, play: { Task { await goTo(n.id, finished: true) } },
                      stay: { withAnimation(.easeOut(duration: 0.25)) { cardOff = true; cardT = nil } })
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing).padding(.trailing, right).padding(.bottom, lift)
                .transition(.move(edge: .trailing).combined(with: .opacity))
        }
        if hint { hintCard }
        if locked && playErr.isEmpty { lockCover }
    }

    private func setSpeed(_ s: Float) {
        speed = s
        player.defaultRate = s // what play() goes back to
        if player.timeControlStatus != .paused { player.rate = s }
        UISelectionFeedbackGenerator().selectionChanged()
    }
}

private let BITRATES_VIDEO: [(value: Int, label: String)] = [
    (120_000_000, "Auto (best)"), (40_000_000, "40 Mbps"), (20_000_000, "20 Mbps"), (10_000_000, "10 Mbps"),
    (6_000_000, "6 Mbps"), (4_000_000, "4 Mbps"), (2_000_000, "2 Mbps"), (1_000_000, "1 Mbps"),
]

// MARK: - The seek bar

struct VideoSeek: View {
    /// the playback position right now (read every frame while the controls are up)
    let pos: () -> Double
    let duration: Double
    /// read where it is drawn, so the parent screen does not re-render with every buffer update
    let buffered: () -> Double
    let downloaded: Double
    let active: Bool
    /// where a finger sliding on the picture has it
    var held: Double?
    var speed: Float = 1
    var chapters: [VChapter] = []
    var trick: (any StillSource)?
    var limit: (Double) -> Double
    var onScrub: (Double) -> Void
    var onSeek: (Double) -> Void
    @State private var drag: Double?

    @AppStorage("videoEndsAt") private var endsAt = false
    private var live: Double? { drag ?? (duration > 0 ? held.map { $0 / duration } : nil) }

    var body: some View {
        VStack(spacing: 0) {
            GeometryReader { g in
                let w = g.size.width
                TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: Away.shared.on || !active && live == nil)) { _ in
                    let cur = live.map { $0 * duration } ?? pos()
                    let thick: CGFloat = live == nil ? 5 : 9 // fattens under a finger
                    let f = duration > 0 ? max(0, min(1, cur / duration)) : 0
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color.white.opacity(0.28)).frame(height: thick)
                        if downloaded > 0 && downloaded < 99.95 { Capsule().fill(Color(hex: 0x2f8cff)).frame(width: w * downloaded / 100, height: thick) }
                        Capsule().fill(Color.white.opacity(0.3)).frame(width: duration > 0 ? w * min(1, buffered() / duration) : 0, height: thick)
                        Capsule().fill(Color.pink).frame(width: w * f, height: thick)
                        // a gap where each chapter starts
                        if duration > 0 { ForEach(chapters.filter { $0.start > 1 && $0.start < duration }, id: \.start) { c in Color.black.opacity(0.75).frame(width: 2, height: thick).offset(x: w * c.start / duration - 1) } }
                        Circle().fill(.white).frame(width: 13.2, height: 13.2).scaleEffect(live != nil ? 1.4 : 1)
                            .shadow(color: .black.opacity(0.6), radius: 3, y: 1).offset(x: w * f - 6.6)
                            .animation(.easeOut(duration: 0.12), value: live != nil)
                    }
                    .frame(height: 32)
                    .overlay(alignment: .bottomLeading) { if let d = live {
                        let half: CGFloat = trick?.tile(d * duration) == nil && chapters.isEmpty ? 45 : 100 // the time alone goes right to the ends
                        preview(d * duration).offset(x: max(half, min(w - half, w * d)) - 100, y: -36)
                    } }
                }
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0).onChanged { v in
                    // no known length, nothing to scrub to
                    guard duration > 0 else { return }
                    let f = max(0, min(1, v.location.x / max(1, w)))
                    let s = limit(f * duration)
                    if drag == nil { UISelectionFeedbackGenerator().selectionChanged() }
                    drag = s / duration
                    trick?.want(s)
                    onScrub(s)
                }.onEnded { v in
                    drag = nil
                    guard duration > 0 else { return }
                    let s = limit(max(0, min(1, v.location.x / max(1, w))) * duration)
                    onSeek(s)
                })
            }.frame(height: 32)
            // the stills around here are ready before a finger lands
            .onChange(of: held) { _, h in if let h { trick?.want(h) } }
            .onChange(of: active) { _, on in if on { trick?.want(pos()) } }
            TimelineView(.animation(minimumInterval: 0.5, paused: Away.shared.on || !active && live == nil)) { _ in
                let cur = live.map { $0 * duration } ?? pos()
                HStack {
                    Text(formatTime(min(cur, duration > 0 ? duration : cur))).font(.q(13)).foregroundStyle(Color(hex: 0xd4d4d4)).monospacedDigit()
                    Spacer()
                    // what is left, or, tapped, when it will be over
                    Button { endsAt.toggle() } label: {
                        Text(endsAt ? "Ends " + Date().addingTimeInterval(max(0, duration - cur) / Double(speed)).formatted(date: .omitted, time: .shortened) : "-" + formatTime(max(0, duration - cur)))
                            .font(.q(13)).foregroundStyle(Color(hex: 0xd4d4d4)).monospacedDigit().padding(.leading, 20).padding(.bottom, 16).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain).padding(.bottom, -16).opacity(live == nil && duration > 0 ? 1 : 0)
                }
            }
        }
    }

    /// over the finger: the picture there (when the server has made them), the time, and the chapter
    private func preview(_ t: Double) -> some View {
        VStack(spacing: 5) {
            if let trick, let i = trick.tile(t) {
                let iw = min(190, 110 * trick.aspect)
                Image(uiImage: i).resizable().frame(width: iw, height: iw / trick.aspect)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Color.white.opacity(0.3), lineWidth: 1))
            }
            Text(formatTime(t)).font(.q(trick?.tile(t) == nil ? 26 : 19)).foregroundStyle(.white).monospacedDigit()
            if let c = chapters.last(where: { $0.start <= t + 0.5 }) { Text(c.name).font(.q(13)).foregroundStyle(Color.pink).lineLimit(1) }
        }
        .shadow(color: .black.opacity(0.7), radius: 4, y: 1).fixedSize(horizontal: false, vertical: true).frame(width: 200).allowsHitTesting(false)
    }
}
