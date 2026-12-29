import AVFoundation
import SwiftUI
import CoreImage.CIFilterBuiltins
import UserNotifications

struct Option<T: Hashable>: Hashable { var value: T; var label: String }

private let BITRATES: [Option<Int>] = [
    .init(value: 120_000_000, label: "Auto (best)"), .init(value: 40_000_000, label: "40 Mbps"), .init(value: 20_000_000, label: "20 Mbps"),
    .init(value: 10_000_000, label: "10 Mbps"), .init(value: 6_000_000, label: "6 Mbps"), .init(value: 4_000_000, label: "4 Mbps"),
    .init(value: 2_000_000, label: "2 Mbps"), .init(value: 1_000_000, label: "1 Mbps"),
]
private let SEG: [Option<String>] = [.init(value: "ask", label: "Ask to skip"), .init(value: "auto", label: "Skip automatically"), .init(value: "none", label: "Do nothing")]
private let LANGS: [Option<String>] = [
    .init(value: "", label: "Any"), .init(value: "eng", label: "English"), .init(value: "spa", label: "Español"), .init(value: "fre", label: "Français"),
    .init(value: "ger", label: "Deutsch"), .init(value: "ita", label: "Italiano"), .init(value: "por", label: "Português"), .init(value: "jpn", label: "日本語"), .init(value: "chi", label: "中文"),
]

// MARK: - Pages

/// The pages of Settings: the first page lists them, each opens on its own.
enum SettingsPage: String, Hashable, CaseIterable {
    case account, home, playback, subtitles, music, downloads, photos, storage, about

    var title: String {
        switch self {
        case .account: "Account"; case .home: "Home"; case .playback: "Playback"; case .subtitles: "Subtitles"; case .music: "Music"
        case .downloads: "Downloads"; case .photos: "Photos"; case .storage: "Storage"; case .about: "About"
        }
    }
    var icon: String {
        switch self {
        case .account: "person.fill"; case .home: "house.fill"; case .playback: "play.fill"; case .subtitles: "captions.bubble.fill"
        case .music: "music.note"; case .downloads: "arrow.down"; case .photos: "photo.fill"; case .storage: "internaldrive.fill"; case .about: "info"
        }
    }
    /// the icon's tile
    var tint: Color {
        switch self {
        case .account: Color(hex: 0xb8606c); case .home: Color(hex: 0xc47a45); case .playback: Color(hex: 0x4f6fc4); case .subtitles: Color(hex: 0x6a58b8)
        case .music: Color(hex: 0xc4475f); case .downloads: Color(hex: 0x3f8f6b); case .photos: Color(hex: 0x3d8aa8); case .storage: Color(hex: 0x77777f)
        case .about: Color(hex: 0x5a5a62)
        }
    }
}

/// Every setting by name, for the search field: a hit opens the page it is on.
private struct SettingHit: Identifiable {
    let label: String
    let page: SettingsPage
    var words = ""
    var id: String { page.rawValue + label }

    static let all: [SettingHit] = [
        .init(label: "Password", page: .account, words: "change security"), .init(label: "Quick Connect", page: .account, words: "code sign in device tv"),
        .init(label: "Server", page: .account, words: "address connection"), .init(label: "Sign out", page: .account, words: "log out logout"),
        .init(label: "Continue Watching", page: .home, words: "row resume"), .init(label: "Libraries", page: .home, words: "row"), .init(label: "Genres", page: .home, words: "row"),
        .init(label: "Quality on Wi-Fi", page: .playback, words: "maximum bitrate mbps streaming"), .init(label: "Quality on mobile data", page: .playback, words: "maximum bitrate mbps cellular streaming"), .init(label: "Play next episode", page: .playback, words: "auto autoplay"),
        .init(label: "Skip back", page: .playback, words: "seconds rewind"), .init(label: "Skip forward", page: .playback, words: "seconds"),
        .init(label: "Intros", page: .playback, words: "skip segments"), .init(label: "Credits", page: .playback, words: "skip outro segments"),
        .init(label: "Recaps", page: .playback, words: "skip segments"), .init(label: "Previews", page: .playback, words: "skip segments"),
        .init(label: "Show subtitles", page: .subtitles, words: "mode captions forced"), .init(label: "Subtitle language", page: .subtitles, words: "captions"),
        .init(label: "Text size", page: .subtitles, words: "subtitles font"), .init(label: "Bold text", page: .subtitles, words: "subtitles font"),
        .init(label: "Dark background", page: .subtitles, words: "subtitles box"), .init(label: "Subtitle timing", page: .subtitles, words: "offset delay sync"),
        .init(label: "Show lyrics", page: .music, words: "hide cover"), .init(label: "Crossfade", page: .music, words: "mix blend beat gapless between songs"), .init(label: "Equaliser", page: .music, words: "equalizer eq bass treble bands sound"), .init(label: "Save played songs", page: .music, words: "offline cache"),
        .init(label: "Songs saved ahead", page: .music, words: "queue offline preload"), .init(label: "Save songs on Wi-Fi only", page: .music, words: "mobile data cellular"),
        .init(label: "Download quality", page: .downloads, words: "films episodes size"), .init(label: "Download on Wi-Fi only", page: .downloads, words: "mobile data cellular"),
        .init(label: "Slideshow", page: .photos, words: "delay seconds pictures"),
        .init(label: "Space for songs", page: .storage, words: "limit gb cache"), .init(label: "Clear saved songs", page: .storage, words: "delete free space"),
        .init(label: "Remove downloads", page: .storage, words: "delete films episodes free space"), .init(label: "Clear pictures and lyrics", page: .storage, words: "delete cache free space"),
        .init(label: "Version", page: .about), .init(label: "Debug log", page: .about, words: "share problem report"),
        .init(label: "iPhone settings", page: .about, words: "permissions mobile data local network"), .init(label: "Reset all settings", page: .about, words: "default restore"),
    ]

    /// every word typed starts a word of the setting's name, its page or its other words
    static func find(_ q: String) -> [SettingHit] {
        func split(_ t: String) -> [Substring] { t.lowercased().split { !$0.isLetter && !$0.isNumber } }
        let want = split(q)
        guard !want.isEmpty else { return [] }
        return all.filter { h in
            let have = split(h.label + " " + h.page.title + " " + h.words)
            return want.allSatisfy { w in have.contains { $0.hasPrefix(w) } }
        }
    }
}

// MARK: - Controls

let CARD = Color(hex: 0x161618)
/// the switches' colour when on: the app's pink is too pale for the system's white knob to show on it
private let SWITCH = Color(hex: 0xe07f8b)

/// The coloured square with a symbol before a page's name.
private struct PageIcon: View {
    let page: SettingsPage
    var body: some View {
        Sym(page.icon, 14).foregroundStyle(.white)
            .frame(width: 30, height: 30).background(page.tint.gradient, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// A group of rows in one card with thin lines between them, a small heading over it and a note under it.
struct SGroup<C: View>: View {
    var title: String?
    var note: String?
    /// where the lines between rows start: past the icons on the first page
    var inset: CGFloat = 16
    @ViewBuilder var content: () -> C
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let title {
                Text(title).font(.q(14)).foregroundStyle(Color.dimText).padding(.leading, 16).accessibilityAddTraits(.isHeader)
            }
            VStack(spacing: 0) {
                Group(subviews: content()) { subs in
                    ForEach(subs.indices, id: \.self) { i in
                        if i > 0 { Rectangle().fill(Color.white.opacity(0.08)).frame(height: 0.5).padding(.leading, inset) }
                        subs[i]
                    }
                }
            }
            .background(CARD).clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            if let note {
                Text(note).font(.q(13)).foregroundStyle(Color.dimText).lineSpacing(2).fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 16)
            }
        }
        .padding(.bottom, 28)
    }
}

struct SRow<C: View>: View {
    let label: String
    @ViewBuilder var control: () -> C
    var body: some View {
        HStack(spacing: 12) {
            Text(label).font(.q(16)).foregroundStyle(Color(hex: 0xececec)).frame(maxWidth: .infinity, alignment: .leading)
            control()
        }
        .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
    }
}

/// A row that is pressed: it lights up under the finger, as in the system's settings.
struct RowPress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.contentShape(Rectangle()).background(Color.white.opacity(configuration.isPressed ? 0.08 : 0))
    }
}

struct Chevron: View {
    var body: some View { Sym("chevron.right", 13).foregroundStyle(Color(hex: 0x5a5a60)).accessibilityHidden(true) }
}

struct ToggleRow: View {
    let label: String
    @Binding var value: Bool
    var body: some View {
        Toggle(isOn: $value) { Text(label).font(.q(16)).foregroundStyle(Color(hex: 0xececec)) }
            .tint(SWITCH).padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 52)
    }
}

/// One choice out of several: the row shows the one picked, the whole row opens the system's menu.
struct SelectRow<T: Hashable>: View {
    let label: String
    let options: [Option<T>]
    @Binding var value: T
    /// what the first choice comes to, where that one means "as set elsewhere": shown in grey
    var follows: String? = nil
    var body: some View {
        let own = follows == nil || value != options[0].value
        let cur = own ? options.first { $0.value == value }?.label ?? options[0].label : follows ?? ""
        Menu {
            Picker(label, selection: $value) { ForEach(options, id: \.self) { Text($0.label).tag($0.value) } }
        } label: {
            SRow(label: label) {
                HStack(spacing: 6) {
                    Text(cur).font(.q(15)).foregroundStyle(own ? Color.pink : Color.dimText).lineLimit(1)
                    Sym("chevron.up.chevron.down", 11).foregroundStyle((own ? Color.pink : Color.dimText).opacity(0.7))
                }
            }
            .contentShape(Rectangle())
        }
        .menuOrder(.fixed).buttonStyle(.plain)
        .accessibilityLabel(label).accessibilityValue(cur)
    }
}

struct StepperRow: View {
    let label: String
    @Binding var value: Double
    let min: Double, max: Double, step: Double
    let text: (Double) -> String

    private func move(_ by: Double) { value = Swift.max(min, Swift.min(max, ((value + by) * 100).rounded() / 100)) }

    var body: some View {
        SRow(label: label) {
            HStack(spacing: 0) {
                btn("minus", -step, off: value <= min)
                Text(text(value)).font(.q(15)).monospacedDigit().foregroundStyle(Color.pink).lineLimit(1).frame(minWidth: 64)
                btn("plus", step, off: value >= max)
            }
            .background(Color.white.opacity(0.07), in: Capsule())
        }
        .accessibilityElement(children: .ignore).accessibilityLabel(label).accessibilityValue(text(value))
        .accessibilityAdjustableAction { d in if d == .increment { move(step) } else if d == .decrement { move(-step) } }
    }
    private func btn(_ icon: String, _ by: Double, off: Bool) -> some View {
        Button { UISelectionFeedbackGenerator().selectionChanged(); move(by) } label: {
            Sym(icon, 14).foregroundStyle(Color(hex: 0xececec).opacity(off ? 0.25 : 1))
                .frame(width: 44, height: 36).contentShape(Rectangle())
        }.buttonStyle(PressStyle()).disabled(off)
    }
}

/// A row that does something: coloured words, no arrow.
struct ActRow: View {
    let label: String
    var danger = false
    var value: String?
    var disabled = false
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Text(label).font(.q(16)).foregroundStyle(danger ? Color.danger : Color.pink).frame(maxWidth: .infinity, alignment: .leading)
                if let value { Text(value).font(.q(15)).foregroundStyle(Color.dimText) }
            }
            .padding(.horizontal, 16).frame(minHeight: 52).opacity(disabled ? 0.4 : 1)
        }
        .buttonStyle(RowPress()).disabled(disabled)
    }
}

struct InfoRow: View {
    let label: String
    let value: String
    var body: some View {
        SRow(label: label) { Text(value).font(.q(15)).foregroundStyle(Color.dimText).multilineTextAlignment(.trailing).textSelection(.enabled) }
            .accessibilityElement(children: .combine)
    }
}

/// A row that opens another page of Settings.
private struct LinkRow: View {
    let page: SettingsPage
    var label: String?
    var value: String?
    var icon = true
    @Environment(Nav.self) private var nav
    var body: some View {
        Button { nav.go(.settingsPage(page)) } label: {
            HStack(spacing: 14) {
                if icon { PageIcon(page: page) }
                Text(label ?? page.title).font(.q(16)).foregroundStyle(Color(hex: 0xececec))
                Spacer(minLength: 8)
                if let value { Text(value).font(.q(15)).foregroundStyle(Color.dimText).lineLimit(1) }
                Chevron()
            }
            .padding(.horizontal, 16).frame(minHeight: 54)
        }
        .buttonStyle(RowPress())
    }
}

private func num(_ get: @escaping () -> Int, _ set: @escaping (Int) -> Void) -> Binding<Double> {
    Binding(get: { Double(get()) }, set: { set(Int($0)) })
}
private func size(_ b: Int64) -> String { b <= 0 ? "None" : ByteCountFormatter.string(fromByteCount: b, countStyle: .file) }

// MARK: - The first page

struct SettingsScreen: View {
    @Environment(Session.self) private var session
    @Environment(Nav.self) private var nav
    @State private var s = Settings.shared
    @State private var q = ""
    @State private var songs: Int64 = 0
    @FocusState private var typing: Bool

    var body: some View {
        Page {
            PageTitle(text: "Settings")
            VStack(alignment: .leading, spacing: 0) {
                search.padding(.bottom, 22)
                if q.trimmingCharacters(in: .whitespaces).isEmpty { pages } else { results }
            }
            .padding(.horizontal, 20).padding(.top, 14)
        }
        .scrollDismissesKeyboard(.immediately)
        .onAppear { songs = Int64(SongCache.shared.stats().bytes) }
    }

    private var search: some View {
        HStack(spacing: 10) {
            Sym("magnifyingglass", 16).foregroundStyle(Color.dimText)
            TextField("", text: $q, prompt: Text("Search settings").foregroundStyle(Color.dimText)).font(.q(16)).foregroundStyle(Color(hex: 0xececec))
                .autocorrectionDisabled().textInputAutocapitalization(.never).submitLabel(.done).focused($typing)
                .accessibilityLabel("Search settings")
            if !q.isEmpty {
                Button { q = "" } label: { Sym("xmark.circle.fill", 16).foregroundStyle(Color.dimText).frame(width: 40, height: 44).contentShape(Rectangle()) }
                    .buttonStyle(.plain).padding(.trailing, -12).accessibilityLabel("Clear")
            }
        }
        .padding(.horizontal, 16).frame(height: 44).background(CARD, in: Capsule())
        .contentShape(Capsule()).onTapGesture { typing = true }
    }

    @ViewBuilder private var results: some View {
        let hits = SettingHit.find(q)
        if hits.isEmpty {
            Text("No setting called “\(q)”").font(.q(16)).foregroundStyle(Color.dimText).frame(maxWidth: .infinity).padding(.top, 30)
        } else {
            SGroup(inset: 60) {
                ForEach(hits) { h in LinkRow(page: h.page, label: h.label, value: h.page.title == h.label ? nil : h.page.title) }
            }
        }
    }

    @ViewBuilder private var pages: some View {
        // who is signed in: opens the account page
        SGroup {
            Button { nav.go(.settingsPage(.account)) } label: {
                HStack(spacing: 14) {
                    Avatar(name: session.userName, side: 56)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(session.userName).font(.qb(20)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.4).lineLimit(1)
                        Text((session.isAdmin ? "Administrator" : "Member") + (Net.shared.online ? "" : " · Offline")).font(.q(14)).foregroundStyle(Color.dimText)
                    }
                    Spacer(minLength: 0)
                    Chevron()
                }
                .padding(16)
            }
            .buttonStyle(RowPress())
        }
        SGroup(inset: 60) {
            LinkRow(page: .home)
            LinkRow(page: .playback, value: s.maxBitrate == BITRATES[0].value ? nil : BITRATES.first { $0.value == s.maxBitrate }?.label)
            LinkRow(page: .subtitles, value: s.subMode == "none" ? "Off" : nil)
            LinkRow(page: .music, value: s.lyricsHidden ? "Lyrics off" : nil)
            LinkRow(page: .photos)
        }
        SGroup(inset: 60) {
            LinkRow(page: .downloads)
            LinkRow(page: .storage, value: size(songs + VideoDownloads.shared.usedBytes))
        }
        if session.isAdmin {
            SGroup(inset: 60) {
                Button { nav.go(.server(.home)) } label: {
                    HStack(spacing: 14) {
                        Sym("server.rack", 14).foregroundStyle(.white)
                            .frame(width: 30, height: 30).background(Color(hex: 0x8a5ab0).gradient, in: RoundedRectangle(cornerRadius: 8, style: .continuous)).accessibilityHidden(true)
                        Text("Server").font(.q(16)).foregroundStyle(Color(hex: 0xececec))
                        Spacer(minLength: 8)
                        Chevron()
                    }
                    .padding(.horizontal, 16).frame(minHeight: 54)
                }
                .buttonStyle(RowPress())
            }
        }
        SGroup(inset: 60) { LinkRow(page: .about) }
    }
}

struct Avatar: View {
    let name: String
    let side: CGFloat
    var body: some View {
        Text(String(name.prefix(1)).uppercased()).font(.qb(side * 0.43)).foregroundStyle(Color.bg)
            .frame(width: side, height: side).background(Color.pink, in: Circle()).accessibilityHidden(true)
    }
}

// MARK: - The other pages

struct SettingsPageScreen: View {
    let page: SettingsPage
    var body: some View {
        ScrollViewReader { reader in page(reader) }
    }
    private func page(_ reader: ScrollViewProxy) -> some View {
        Page {
            PageTitle(text: page.title, plain: true)
            VStack(alignment: .leading, spacing: 0) {
                switch page {
                case .account: AccountPage()
                case .home: HomePage()
                case .playback: PlaybackPage()
                case .subtitles: SubtitlesPage()
                case .music: MusicPage(toSound: { withAnimation(.easeInOut(duration: 0.35)) { reader.scrollTo("sound", anchor: UnitPoint(x: 0.5, y: 0.37)) } })
                case .downloads: DownloadsPage()
                case .photos: PhotosPage()
                case .storage: StoragePage()
                case .about: AboutPage()
                }
            }
            .padding(.horizontal, 20).padding(.top, 18)
        }
    }
}

private struct HomePage: View {
    @State private var s = Settings.shared
    var body: some View {
        SGroup(title: "Show on Home", note: "Rows that are off are only hidden. Nothing is removed.") {
            ToggleRow(label: "Continue Watching", value: $s.homeContinue)
            ToggleRow(label: "Libraries", value: $s.homeLibraries)
            ToggleRow(label: "Genres", value: $s.homeGenres)
        }
    }
}

private struct PlaybackPage: View {
    @State private var s = Settings.shared
    var body: some View {
        SGroup(title: "Films and episodes", note: "A film that starts on Wi-Fi drops to the mobile data quality if the Wi-Fi goes. 4 Mbps is about 1.8 GB an hour.") {
            SelectRow(label: "Quality on Wi-Fi", options: BITRATES, value: $s.maxBitrate)
            SelectRow(label: "Quality on mobile data", options: BITRATES, value: $s.dataBitrate)
            ToggleRow(label: "Play next episode", value: $s.autoNext)
        }
        SGroup(title: "Skip buttons") {
            StepperRow(label: "Skip back", value: num({ s.skipBack }, { s.skipBack = $0 }), min: 5, max: 60, step: 5) { "\(Int($0)) s" }
            StepperRow(label: "Skip forward", value: num({ s.skipFwd }, { s.skipFwd = $0 }), min: 5, max: 120, step: 5) { "\(Int($0)) s" }
        }
        SGroup(title: "When one starts", note: "Works when the server knows where these parts are.") {
            SelectRow(label: "Intros", options: SEG, value: $s.segIntro)
            SelectRow(label: "Credits", options: SEG, value: $s.segOutro)
            SelectRow(label: "Recaps", options: SEG, value: $s.segRecap)
            SelectRow(label: "Previews", options: SEG, value: $s.segPreview)
        }
    }
}

private struct SubtitlesPage: View {
    @State private var s = Settings.shared
    private static let modes: [Option<String>] = [
        .init(value: "default", label: "Default"), .init(value: "smart", label: "Smart"), .init(value: "forced", label: "Only forced"),
        .init(value: "always", label: "Always"), .init(value: "none", label: "Never"),
    ]
    private var modeNote: String {
        switch s.subMode {
        case "smart": "Shown when the audio isn't in the subtitle language. Pick a language for this to work."
        case "forced": "Only the lines the film itself needs, such as a scene in another language."
        case "always": "Shown whenever the file has them."
        case "none": "Not shown unless you turn them on in the player."
        default: "Follows what the file says to show."
        }
    }
    var body: some View {
        // how they will look, as the player draws them
        ZStack(alignment: .bottom) {
            LinearGradient(colors: [Color(hex: 0x4a5a78), Color(hex: 0x7a5a5e), Color(hex: 0x2a2026)], startPoint: .top, endPoint: .bottom)
            Text("This is how subtitles look").font(.system(size: CGFloat(s.subSize), weight: s.subBold ? .heavy : .semibold)).foregroundStyle(.white).multilineTextAlignment(.center)
                .padding(.horizontal, s.subBackground ? 10 : 0).padding(.vertical, s.subBackground ? 3 : 0)
                .background(s.subBackground ? Color.black.opacity(0.7) : .clear, in: RoundedRectangle(cornerRadius: 6))
                .shadow(color: s.subBackground ? .clear : .black.opacity(0.95), radius: 4, y: 1)
                .padding(.horizontal, 12).padding(.bottom, 18)
        }
        .frame(height: 170).clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .accessibilityHidden(true)
        .padding(.bottom, 28)

        SGroup(title: "Look") {
            StepperRow(label: "Text size", value: num({ s.subSize }, { s.subSize = $0 }), min: 12, max: 40, step: 2) { "\(Int($0))" }
            ToggleRow(label: "Bold text", value: $s.subBold)
            ToggleRow(label: "Dark background", value: $s.subBackground)
        }
        SGroup(title: "When to show them", note: modeNote) {
            SelectRow(label: "Show subtitles", options: Self.modes, value: $s.subMode)
            SelectRow(label: "Language", options: LANGS, value: $s.subLang)
        }
        SGroup(title: "Timing", note: "For subtitles that are out of step with the sound.") {
            StepperRow(label: "Subtitle timing", value: $s.subOffset, min: -10, max: 10, step: 0.5) {
                $0 == 0 ? "On time" : String(format: "%.1f s %@", abs($0), $0 > 0 ? "later" : "earlier")
            }
        }
    }
}

private struct MusicPage: View {
    /// scrolls to the equaliser: a song's own leads here
    let toSound: () -> Void
    private var led: Bool { SongEq.shared.global.map { $0.timeIntervalSinceNow > -3 } ?? false }
    @State private var s = Settings.shared
    @State private var kept: Mixes.Keep?
    var body: some View {
        SGroup(title: "Full screen player", note: "Off shows the cover instead, for every song.") {
            ToggleRow(label: "Show lyrics", value: Binding(get: { !s.lyricsHidden }, set: { s.lyricsHidden = !$0 }))
        }
        SGroup(title: "Between songs", note: Mixes.supported ? "Songs run into one another, on the beat where they fit. Albums played in order stay as they are." : "Your server can't join songs yet.") {
            ToggleRow(label: "Crossfade", value: $s.crossfade)
        }
        .task { kept = await Mixes.kept(); if led { try? await Task.sleep(for: .seconds(0.1)); toSound() } } // (on a view that is there: one with nothing in it yet never runs it)
        MixesKept(now: $kept)
        SGroup(title: "Sound", note: "A song can have its own: open it in full screen, then \u{22EE} and Equaliser.") {
            ToggleRow(label: "Equaliser", value: $s.eqOn)
            if s.eqOn { EqRows(bands: $s.eqBands, cover: nil) }
        }
        .id("sound")
        .animation(.easeOut(duration: 0.2), value: s.eqOn)
        .task(id: SongEq.shared.global) { if led { try? await Task.sleep(for: .seconds(0.4)); toSound() } }
        SGroup(title: "Saved songs", note: "Songs you play are kept on this iPhone, so they play offline and use no data the next time.") {
            ToggleRow(label: "Save played songs", value: $s.songCache)
            if s.songCache {
                StepperRow(label: "Save ahead", value: num({ s.songAhead }, { s.songAhead = $0 }), min: 0, max: 6, step: 1) { $0 == 0 ? "Off" : $0 == 1 ? "1 song" : "\(Int($0)) songs" }
                ToggleRow(label: "Wi-Fi only", value: $s.songCacheWifi)
            }
        }
        .animation(.easeOut(duration: 0.2), value: s.songCache)
        SGroup { LinkRow(page: .storage, label: "Space used by songs", icon: false) }
    }
}

/// The equaliser's preset and its curve, as two rows. `cover`: the song whose colours it has (nil: Monarth's).
struct EqRows: View {
    @Binding var bands: [Double]
    let cover: URL?
    /// a song's: whether it has the ones in Settings, and what gives it those (nil: there are none, or these are they)
    var shared = false
    var share: (() -> Void)?
    private var preset: Int { Eq.presets.firstIndex { $0.bands == bands } ?? -1 }
    var body: some View {
        SelectRow(label: "Preset", options: (share == nil ? [] : [.init(value: -2, label: "Same as Global")]) + (preset < 0 && !shared ? [.init(value: -1, label: "Your own")] : []) + Eq.presets.indices.map { .init(value: $0, label: Eq.presets[$0].name) },
                  value: Binding(get: { shared ? -2 : preset }, set: { if $0 >= 0 { bands = Eq.presets[$0].bands } else if $0 == -2 { share?() } }))
        EqGraph(bands: $bands, cover: cover)
    }
}

/// The curve over the six bands. A dot is dragged up for louder and down for quieter, by as far as the finger moves (the one nearest
/// the finger, wherever it is put down). It catches at 0; a double tap puts it there.
private struct EqGraph: View {
    @Binding var bands: [Double]
    let cover: URL?
    @State private var held: (i: Int, from: Double)?
    @State private var ink: [SIMD3<Double>]

    init(bands: Binding<[Double]>, cover: URL?) {
        _bands = bands; self.cover = cover
        _ink = State(initialValue: EqInk.of(cover.flatMap { CoverColours.cached($0) }))
    }

    var body: some View {
        VStack(spacing: 6) {
            GeometryReader { g in
                let n = CGFloat(bands.count), w = g.size.width
                let dot = { (x: CGFloat) -> Int in min(bands.count - 1, max(0, Int(x / w * n))) }
                EqCurve(bands: EqVector(v: bands), held: held?.i, ink: ink)
                    .animation(held == nil ? .easeOut(duration: 0.25) : nil, value: bands)
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 3).onChanged { d in
                        if held == nil { let i = dot(d.startLocation.x); held = (i, bands[i]) }
                        guard let h = held else { return }
                        var v = h.from - Double(d.translation.height / EqCurve.reach(g.size.height)) * Eq.most
                        v = (min(Eq.most, max(-Eq.most, v)) * 2).rounded() / 2
                        if abs(v) < 0.8 { v = 0 }
                        if v != bands[h.i] { if v == 0 || abs(v) == Eq.most { UISelectionFeedbackGenerator().selectionChanged() }; bands[h.i] = v }
                    }.onEnded { _ in held = nil })
                    .simultaneousGesture(SpatialTapGesture(count: 2).onEnded { t in UISelectionFeedbackGenerator().selectionChanged(); bands[dot(t.location.x)] = 0 })
            }
            .frame(height: 210)
            HStack(spacing: 0) { ForEach(Eq.names, id: \.self) { Text($0).font(.q(12)).foregroundStyle(Color.dimText).frame(maxWidth: .infinity) } }
        }
        .padding(.top, 10).padding(.bottom, 14)
        .task(id: cover) {
            guard let cover else { ink = EqInk.of(nil); return }
            if let c = await CoverColours.load(cover), !Task.isCancelled { let i = EqInk.of(c); if i != ink { withAnimation(.easeInOut(duration: 0.4)) { ink = i } } }
        }
        .accessibilityRepresentation {
            HStack { ForEach(Eq.at.indices, id: \.self) { i in
                Slider(value: Binding(get: { bands[i] }, set: { bands[i] = $0 }), in: -Eq.most...Eq.most, step: 1) { Text("\(Eq.names[i].replacingOccurrences(of: "k", with: " thousand")) hertz") }
                    .accessibilityValue("\(EqCurve.text(bands[i])) decibels")
            } }
        }
    }
}

/// A few of a cover's colours, as unlike each other as it has, light enough for the dark page. Without a cover, and in Settings: Monarth's own.
private enum EqInk {
    static func of(_ cells: [Float]?) -> [SIMD3<Double>] {
        let c = stride(from: 0, to: (cells?.count ?? 0) - 2, by: 3).map { SIMD3(Double(cells![$0]), Double(cells![$0 + 1]), Double(cells![$0 + 2])) }
        guard !c.isEmpty else { return [SIMD3(0.80, 0.13, 0.19), SIMD3(0.88, 0.47, 0.54), SIMD3(1, 0.79, 0.80), SIMD3(0.84, 0.24, 0.31)] }
        func sat(_ x: SIMD3<Double>) -> Double { x.max() - x.min() }
        func far(_ a: SIMD3<Double>, _ b: SIMD3<Double>) -> Double { let d = a - b; return (d * d).sum().squareRoot() }
        var out = [c.max { sat($0) * 1.4 + $0.max() * 0.5 < sat($1) * 1.4 + $1.max() * 0.5 }!]
        while out.count < 4 {
            func score(_ x: SIMD3<Double>) -> Double { out.map { far($0, x) }.min()! * (0.4 + 1.5 * sat(x) + 0.4 * x.max()) }
            out.append(c.max { score($0) < score($1) }!)
        }
        return out.map { x in
            let m = x.max()
            guard m > 0.06 else { return SIMD3(repeating: 0.7) } // black: silver
            let y = x * (0.92 / m), l = 0.299 * y.x + 0.587 * y.y + 0.114 * y.z
            return l < 0.42 ? y + (SIMD3(repeating: 1) - y) * ((0.42 - l) / (1 - l)) : y // (a deep blue or red is lifted until it stands out)
        }
    }
}

private struct EqVector: VectorArithmetic {
    var v: [Double]
    static var zero: EqVector { .init(v: []) }
    private static func with(_ a: EqVector, _ b: EqVector, _ f: (Double, Double) -> Double) -> EqVector {
        .init(v: (0..<max(a.v.count, b.v.count)).map { f($0 < a.v.count ? a.v[$0] : 0, $0 < b.v.count ? b.v[$0] : 0) })
    }
    static func + (a: EqVector, b: EqVector) -> EqVector { with(a, b, +) }
    static func - (a: EqVector, b: EqVector) -> EqVector { with(a, b, -) }
    mutating func scale(by k: Double) { v = v.map { $0 * k } }
    var magnitudeSquared: Double { v.reduce(0) { $0 + $1 * $1 } }
}

/// The picture: the line through the dots, and under it the song's colours, strongest at the line and gone at the bottom.
private struct EqCurve: View, Animatable {
    var bands: EqVector
    let held: Int?
    let ink: [SIMD3<Double>]
    nonisolated var animatableData: EqVector { get { bands } set { bands = newValue } }

    /// how far a dot goes from the middle (room above for its number)
    static func reach(_ h: CGFloat) -> CGFloat { h / 2 - 28 }
    static func text(_ v: Double) -> String { v == 0 ? "0" : String(format: v.truncatingRemainder(dividingBy: 1) == 0 ? "%+.0f" : "%+.1f", v) }

    var body: some View {
        Canvas { ctx, size in
            let b = bands.v, n = b.count
            guard n > 1 else { return }
            let mid = size.height / 2 + 8, step = size.width / CGFloat(n), k = Self.reach(size.height) / Eq.most
            func y(_ x: CGFloat) -> CGFloat { mid - CGFloat(Eq.curve(b, Double(x / step) - 0.5)) * k }
            func colour(_ x: CGFloat, white: Double = 0) -> Color {
                let u = min(1, max(0, Double(x / size.width))) * Double(ink.count - 1), i = min(ink.count - 2, Int(u))
                let c = ink[i] + (ink[i + 1] - ink[i]) * (u - Double(i)), l = c + (SIMD3(repeating: 1) - c) * white
                return Color(red: l.x, green: l.y, blue: l.z)
            }
            // under the line, a point at a time: each part fades from the line where it is
            var line = Path()
            for x in stride(from: CGFloat(0), to: size.width, by: 1) {
                let top = y(x + 0.5), c = colour(x)
                if x == 0 { line.move(to: CGPoint(x: 0, y: y(0))) }
                line.addLine(to: CGPoint(x: x + 1, y: y(x + 1)))
                ctx.fill(Path(CGRect(x: x, y: top, width: 1, height: max(0, size.height - top))), with: .linearGradient(
                    Gradient(stops: [.init(color: c.opacity(0.72), location: 0), .init(color: c.opacity(0.30), location: 0.38), .init(color: c.opacity(0.08), location: 0.75), .init(color: c.opacity(0), location: 1)]),
                    startPoint: CGPoint(x: x, y: top), endPoint: CGPoint(x: x, y: size.height)))
            }
            ctx.stroke(Path { p in p.move(to: CGPoint(x: 0, y: mid)); p.addLine(to: CGPoint(x: size.width, y: mid)) }, with: .color(.white.opacity(0.14)), style: StrokeStyle(lineWidth: 1, dash: [3, 5]))
            ctx.stroke(line, with: .linearGradient(Gradient(colors: (0...8).map { colour(size.width * CGFloat($0) / 8, white: 0.35) }), startPoint: .zero, endPoint: CGPoint(x: size.width, y: 0)),
                       style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
            for i in 0..<n {
                let p = CGPoint(x: step * (CGFloat(i) + 0.5), y: mid - CGFloat(b[i]) * k), r: CGFloat = held == i ? 12 : 9
                func circle(_ r: CGFloat) -> Path { Path(ellipseIn: CGRect(x: p.x - r, y: p.y - r, width: 2 * r, height: 2 * r)) }
                if held == i { ctx.fill(circle(20), with: .color(colour(p.x).opacity(0.35))) }
                ctx.fill(circle(r), with: .color(Color(hex: 0xf4f4f6)))
                ctx.fill(circle(r - 4), with: .color(colour(p.x)))
                let v = (b[i] * 2).rounded() / 2
                if v != 0 || held == i { ctx.draw(Text(Self.text(v)).font(.q(12)).monospacedDigit().foregroundStyle(Color.white.opacity(0.85)), at: CGPoint(x: p.x, y: p.y - (held == i ? 30 : 20))) }
            }
        }
    }
}

/// The songs' own equalisers belong to the account: the server keeps them, in the place Jellyfin has for an app's settings, one entry
/// for each song. What is changed here is sent a moment later, or once the server can be reached again.
@MainActor final class EqSync {
    static let shared = EqSync()
    /// changed here and not on the server yet (empty: taken away)
    private var waiting = UserDefaults.standard.dictionary(forKey: "eqWaiting") as? [String: [Double]] ?? [:] { didSet { UserDefaults.standard.set(waiting, forKey: "eqWaiting") } }
    private var busy = false, again = false
    private var soon: Task<Void, Never>?
    private static let path = "/DisplayPreferences/monarth-eq", prefix = "eq."

    private init() {
        NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in Task { @MainActor in EqSync.shared.sync() } }
    }

    func changed(_ id: String, _ b: [Double]?) {
        whose()
        waiting[id] = b ?? []
        later(1)
    }
    private func later(_ s: Double) {
        soon?.cancel()
        soon = Task { try? await Task.sleep(for: .seconds(s)); if !Task.isCancelled { sync() } }
    }

    /// another account's are not this one's. (Those made before they were kept on the server are sent there.)
    private func whose() {
        let d = UserDefaults.standard, me = Session.shared.userId
        guard let me, d.string(forKey: "eqUser") != me else { return }
        if d.string(forKey: "eqUser") == nil { waiting = Settings.shared.eqSongs } else { waiting = [:]; Settings.shared.eqSongs = [:] }
        d.set(me, forKey: "eqUser")
    }

    func sync() {
        guard Session.shared.isSignedIn else { return }
        whose()
        if busy { again = true; return }
        busy = true
        Task {
            do { try await run() } catch { if !waiting.isEmpty { later(30) } }
            busy = false
            if again { again = false; sync() }
        }
    }

    private func run() async throws {
        guard let me = Session.shared.userId else { return }
        let q: [String: Any?] = ["userId": me, "client": "monarth"]
        let d = try await Api.request(Self.path, query: q, quiet: true, live: true, keep: false)
        guard me == Session.shared.userId, var all = try JSONSerialization.jsonObject(with: d) as? [String: Any] else { return }
        var kept = all["CustomPrefs"] as? [String: Any] ?? [:]
        let sent = waiting
        for (id, b) in sent { kept[Self.prefix + id] = b.isEmpty ? nil : b.map { String($0) }.joined(separator: ",") }
        var songs: [String: [Double]] = [:]
        for (k, v) in kept where k.hasPrefix(Self.prefix) {
            if let t = v as? String, let b = Eq.good(t.split(separator: ",").compactMap { Double($0) }) { songs[String(k.dropFirst(Self.prefix.count))] = b }
        }
        if songs != Settings.shared.eqSongs { Settings.shared.eqSongs = songs }
        guard !sent.isEmpty else { return }
        all["CustomPrefs"] = kept
        _ = try await Api.request(Self.path, query: q, method: "POST", body: all, quiet: true)
        guard me == Session.shared.userId else { return }
        for (id, b) in sent where waiting[id] == b { waiting[id] = nil }
        DebugLog.log("eq", "\(sent.count) sent, the account has \(songs.count)")
    }
}

/// The song whose own equaliser is open.
@MainActor @Observable final class SongEq {
    static let shared = SongEq()
    var song: Item?
    /// when it last led to the one in Settings (that page then scrolls to it)
    var global: Date?
    /// (a moment later: a sheet asked for while the menu it was chosen from is still closing is dropped)
    func open(_ it: Item) { DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { self.song = it } }
}

struct SongEqSheet: View {
    let it: Item
    @State private var s = Settings.shared
    @Environment(PlayerModel.self) private var pm
    @Environment(Nav.self) private var nav
    /// only as tall as what is in it
    @State private var tall: CGFloat = 400
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let own = s.eqSongs[it.id] != nil
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 3) {
                    Text("Equaliser").font(.q(22)).foregroundStyle(Color.pink).accessibilityAddTraits(.isHeader)
                    Text(it.title).font(.q(14)).foregroundStyle(Color.dimText).lineLimit(1)
                }
                Spacer()
                Button { dismiss() } label: {
                    Sym("xmark", 15).foregroundStyle(Color.midText).frame(width: 34, height: 34).background(Color.surfaceHi, in: Circle()).contentShape(Rectangle().inset(by: -8))
                }.buttonStyle(PressStyle()).accessibilityLabel("Close")
            }
            .padding(.horizontal, 16).padding(.bottom, 16)
            SGroup {
                // (with no global one, flat is what a song without its own has)
                EqRows(bands: Binding(get: { s.bands(for: it.id) }, set: { s.ownEq(it.id, !s.eqOn && $0 == Eq.flat ? nil : $0) }), cover: Pic.square(it, 160),
                       shared: s.eqOn && !own, share: s.eqOn ? { s.ownEq(it.id, nil) } : nil)
            }
            // the one for every song without its own: in Settings
            Button {
                dismiss(); SongEq.shared.global = Date()
                pm.showFull = false; nav.tab = .settings; nav.paths[.settings] = [.settingsPage(.music)]
            } label: {
                Text("Global Equaliser").font(.q(16)).foregroundStyle(Color.pink)
                    .frame(maxWidth: .infinity, minHeight: 48).background(Color.surfaceHi, in: Capsule())
            }
            .buttonStyle(PressStyle()).padding(.top, -14) // (the group leaves room for one after it)
        }
        .padding(.horizontal, 20).padding(.top, 24).padding(.bottom, 4)
        .fixedSize(horizontal: false, vertical: true)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { tall = $0 }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .presentationDetents([.height(tall)]).presentationDragIndicator(.visible).presentationBackground(Color(hex: 0x121214))
    }
}

/// How many joins between songs are kept in all: the last few on this phone, the rest on the server (for everybody, so only
/// administrators can change it). 0: as many as fit there.
private struct MixesKept: View {
    @Binding var now: Mixes.Keep?
    @State private var asked: Int?
    @State private var failed = false

    private var total: Int { now?.keep.map { $0 + Mixes.here } ?? 0 }
    private var options: [Option<Int>] {
        guard let k = now else { return [] }
        var all = [25, 50, 100, 250, 500, 1000].filter { $0 - Mixes.here >= k.min && $0 - Mixes.here <= k.max }
        if total > 0, !all.contains(total) { all = (all + [total]).sorted() }
        return [.init(value: 0, label: "No limit")] + all.map { .init(value: $0, label: "\($0)") }
    }
    private var note: String {
        if failed { return "That couldn't be changed. Try again." }
        let n = now?.stored ?? 0
        return (total > 0 ? "The last \(Mixes.here) stay on this iPhone and \(total - Mixes.here) on your server." : "The last \(Mixes.here) stay on this iPhone, the rest on your server while there is room.")
            + " The server has \(n) now. This is for everyone who uses it."
    }

    var body: some View {
        Group {
            if let k = now, k.canSet {
                SGroup(note: note) {
                    SelectRow(label: "Mixes kept", options: options, value: Binding(get: { total }, set: { n in
                        if n > 0, k.stored > n - Mixes.here { asked = n } else if n != total { set(n) }
                    }))
                }
                .alert("Keep only \(asked ?? 0) mixes?", isPresented: Binding(get: { asked != nil }, set: { if !$0 { asked = nil } }), presenting: asked) { n in
                    Button("Cancel", role: .cancel) {}
                    Button("Remove", role: .destructive) { set(n) }
                } message: { n in
                    Text("About \(k.stored - (n - Mixes.here)) of the oldest are removed from the server, for everyone. They are made again when they are needed.")
                }
            }
        }
    }
    private func set(_ n: Int) {
        Task { do { now = try await Mixes.keep(n > 0 ? n - Mixes.here : nil); failed = false } catch { failed = true } }
    }
}

private struct DownloadsPage: View {
    @State private var s = Settings.shared
    @Environment(Nav.self) private var nav
    var body: some View {
        SGroup(title: "Films and episodes", note: "A lower quality makes smaller files. It applies to new downloads.") {
            SelectRow(label: "Quality", options: DL_QUALITIES.map { Option(value: $0.value, label: $0.label) }, value: $s.dlBitrate)
            ToggleRow(label: "Wi-Fi only", value: $s.dlWifiOnly)
        }
        SGroup {
            ActRow(label: "Open downloads") { nav.root(.downloads) }
            LinkRow(page: .storage, label: "Space used", value: size(VideoDownloads.shared.usedBytes), icon: false)
        }
    }
}

private struct PhotosPage: View {
    @State private var s = Settings.shared
    var body: some View {
        SGroup(title: "Slideshow") {
            StepperRow(label: "Time per photo", value: num({ s.slideDelay }, { s.slideDelay = $0 }), min: 2, max: 60, step: 1) { "\(Int($0)) s" }
        }
    }
}

private struct StoragePage: View {
    @State private var s = Settings.shared
    @State private var songs = SongCache.shared.stats()
    @State private var pics: Int64 = 0
    @State private var words: Int64 = 0
    @State private var ask: Ask?
    private enum Ask { case songs, films, extras }
    private static let limits: [Option<Int>] = [
        .init(value: 512, label: "500 MB"), .init(value: 1024, label: "1 GB"), .init(value: 2048, label: "2 GB"), .init(value: 5120, label: "5 GB"),
        .init(value: 10240, label: "10 GB"), .init(value: 20480, label: "20 GB"), .init(value: 51200, label: "50 GB"),
    ]

    var body: some View {
        let dl = VideoDownloads.shared
        let films = dl.usedBytes, nFilms = dl.all.filter(\.done).count
        let parts: [(name: String, detail: String?, bytes: Int64, color: Color)] = [
            ("Songs", songs.count == 0 ? nil : "\(songs.count)", Int64(songs.bytes), SettingsPage.music.tint),
            ("Films and episodes", nFilms == 0 ? nil : "\(nFilms)", films, SettingsPage.downloads.tint),
            ("Pictures", nil, pics, SettingsPage.photos.tint),
            ("Lyrics", nil, words, SettingsPage.subtitles.tint),
        ]
        let total = parts.reduce(Int64(0)) { $0 + $1.bytes }

        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .firstTextBaseline) {
                Text(size(total)).font(.qb(26)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.6)
                Spacer()
                Text(size(VideoDownloads.freeBytes) + " free").font(.q(14)).foregroundStyle(Color.dimText)
            }
            GeometryReader { g in
                let shown = parts.filter { $0.bytes > 0 }
                let room = g.size.width - CGFloat(max(0, shown.count - 1)) * 2
                // (every part at least 4 wide, so a small one is still seen)
                let raw = shown.map { max(4, room * CGFloat($0.bytes) / CGFloat(max(1, total))) }
                let k = room / max(room, raw.reduce(0, +))
                HStack(spacing: 2) { ForEach(shown.indices, id: \.self) { i in Rectangle().fill(shown[i].color).frame(width: raw[i] * k) } }
            }
            .frame(height: 14).background(Color.white.opacity(0.07)).clipShape(Capsule()).accessibilityHidden(true)
            VStack(spacing: 10) {
                ForEach(parts, id: \.name) { p in
                    HStack(spacing: 10) {
                        Circle().fill(p.color).frame(width: 10, height: 10)
                        Text(p.name).font(.q(15)).foregroundStyle(Color(hex: 0xececec))
                        if let d = p.detail { Text(d).font(.q(13)).foregroundStyle(Color.dimText) }
                        Spacer()
                        Text(size(p.bytes)).font(.q(15)).foregroundStyle(Color.dimText)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
        }
        .padding(16).background(CARD, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .padding(.bottom, 28)
        .animation(.easeOut(duration: 0.25), value: total)
        .task { await measure() }

        SGroup(title: "Limit", note: "When it is full, the songs you haven't played for the longest go first.") {
            SelectRow(label: "Space for songs", options: Self.limits, value: $s.songCacheMb)
        }
        SGroup(title: "Free up space", note: "This only removes copies on this iPhone. Everything stays on your server.") {
            ActRow(label: "Clear saved songs", danger: true, disabled: songs.count == 0) { ask = .songs }
            ActRow(label: "Remove all downloads", danger: true, disabled: dl.all.isEmpty) { ask = .films }
            ActRow(label: "Clear pictures and lyrics", danger: true, disabled: pics + words == 0) { ask = .extras }
        }
        .alert(ask == .songs ? "Clear the saved songs?" : ask == .films ? "Remove all downloads?" : "Clear pictures and lyrics?",
               isPresented: Binding(get: { ask != nil }, set: { if !$0 { ask = nil } }), presenting: ask) { a in
            Button("Cancel", role: .cancel) {}
            Button(a == .films ? "Remove" : "Clear", role: .destructive) { run(a) }
        } message: { a in
            switch a {
            case .songs: Text("They won't play offline until you play them again.")
            case .films: Text("The films and episodes saved on this iPhone are deleted. They stay on your server.")
            case .extras: Text("They load again as you need them, so they won't show offline until then.")
            }
        }
    }

    private func run(_ a: Ask) {
        switch a {
        case .songs: SongCache.shared.clear()
        case .films: for e in VideoDownloads.shared.all { VideoDownloads.shared.remove(e.id) }
        case .extras: break
        }
        Task {
            if a == .extras { await Task.detached { Disk.empty(Disk.pics); LyricsDisk.clear() }.value }
            await measure()
        }
    }

    /// thousands of small files: counted off the main thread
    private func measure() async {
        songs = SongCache.shared.stats()
        let r = await Task.detached { (Disk.size(Disk.pics), LyricsDisk.size()) }.value
        pics = r.0; words = r.1
    }
}

private struct AccountPage: View {
    @Environment(Session.self) private var session
    @State private var pwOpen = false
    @State private var qcOpen = false
    @State private var code = ""
    @State private var signOutAsk = false
    @State private var message = ""
    @State private var serverName = ""

    var body: some View {
        VStack(spacing: 10) {
            Avatar(name: session.userName, side: 84)
            Text(session.userName).font(.qb(24)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.5)
            Text(session.isAdmin ? "Administrator" : "Member").font(.q(15)).foregroundStyle(Color.dimText)
        }
        .frame(maxWidth: .infinity).padding(.bottom, 28)

        SGroup(title: "Server") {
            if !serverName.isEmpty { InfoRow(label: "Name", value: serverName) }
            InfoRow(label: "Address", value: session.server)
            InfoRow(label: "Status", value: Net.shared.online ? "Connected" : "Offline")
        }
        SGroup(title: "Sign in", note: message.isEmpty ? "Quick Connect signs in another device, such as a TV, with the code it shows." : message) {
            ActRow(label: "Change password", disabled: !Net.shared.online) { pwOpen = true }
            ActRow(label: "Quick Connect", disabled: !Net.shared.online) { qcOpen = true }
        }
        SGroup { ActRow(label: "Sign out", danger: true) { signOutAsk = true } }
        .task { if let n = try? await Api.probe(session.server) { serverName = n } }
        .sheet(isPresented: $pwOpen) { PasswordSheet(done: { pwOpen = false; message = "Password changed." }) }
        .alert("Quick Connect", isPresented: $qcOpen) {
            TextField("Code", text: $code)
            Button("Cancel", role: .cancel) { code = "" }
            Button("Sign it in") { Task { await quickConnect() } }
        } message: { Text("Enter the code shown on the other device.") }
        .alert("Sign out?", isPresented: $signOutAsk) {
            Button("Cancel", role: .cancel) {}
            Button("Sign out", role: .destructive) {
                PlayerModel.shared.stop()
                // what the last account showed must not show for the next one
                Mem.clear(); Favs.shared.map = [:]; PlaylistCache.shared.clear()
                Task { _ = try? await Api.request("/Sessions/Logout", method: "POST", quiet: true); await MainActor.run { session.signOut() } } }
        }
    }

    private func quickConnect() async {
        let c = code.trimmingCharacters(in: .whitespaces)
        code = ""
        guard !c.isEmpty else { return }
        do { _ = try await Api.request("/QuickConnect/Authorize", query: ["code": c, "userId": Api.uid], method: "POST", quiet: true); message = "Device signed in." }
        catch let e as ApiError { message = e.status == 404 ? "That code was not found or has expired." : e.message }
        catch { message = error.localizedDescription }
    }
}

private struct AboutPage: View {
    @State private var resetAsk = false
    @State private var done = ""
    private var version: String {
        let i = Bundle.main.infoDictionary
        return "\(i?["CFBundleShortVersionString"] as? String ?? "1.0.0") (\(i?["CFBundleVersion"] as? String ?? "1"))"
    }
    var body: some View {
        VStack(spacing: 10) {
            MonarthLogo().frame(width: 72, height: 72)
            Text("Monarth").font(.qb(24)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.5)
            Text("Version \(version)").font(.q(15)).foregroundStyle(Color.dimText)
        }
        .frame(maxWidth: .infinity).padding(.bottom, 28)
        .accessibilityElement(children: .combine)

        SGroup(title: "Help", note: "Share the debug log to get a problem looked at.") {
            ActRow(label: "Share debug log") { shareLog() }
            ActRow(label: "Clear debug log") { DebugLog.clear(); done = "Debug log cleared." }
        }
        SGroup(note: done.isEmpty ? "iPhone settings has Monarth's mobile data and local network permissions." : done) {
            ActRow(label: "Open iPhone settings") { if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) } }
            ActRow(label: "Reset all settings", danger: true) { resetAsk = true }
        }
        .alert("Reset all settings?", isPresented: $resetAsk) {
            Button("Cancel", role: .cancel) {}
            Button("Reset", role: .destructive) { Settings.shared.reset(); done = "All settings are back to how they started." }
        } message: { Text("Every setting goes back to how it started. You stay signed in, and saved songs and downloads are kept.") }
    }

    private func shareLog() {
        DebugLog.flush()
        let av = UIActivityViewController(activityItems: [DebugLog.text()], applicationActivities: nil)
        guard let root = Insets.window?.rootViewController else { return }
        // on iPad the sheet needs an anchor, or UIKit raises an exception
        if let pop = av.popoverPresentationController {
            pop.sourceView = root.view
            pop.sourceRect = CGRect(x: root.view.bounds.midX, y: root.view.bounds.maxY - 60, width: 1, height: 1)
        }
        (root.presentedViewController ?? root).present(av, animated: true)
    }
}

private struct PasswordSheet: View {
    var done: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var cur = ""
    @State private var next = ""
    @State private var again = ""
    @State private var err = ""
    @State private var busy = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Change password").font(.q(20)).foregroundStyle(Color.pink).padding(.bottom, 4)
            field("Current password", $cur)
            field("New password", $next)
            field("Repeat new password", $again)
            if !err.isEmpty { Text(err).font(.q(14)).foregroundStyle(Color.danger) }
            HStack(spacing: 10) {
                Button { dismiss() } label: { Text("Cancel").font(.q(16)).foregroundStyle(Color.pink).frame(maxWidth: .infinity).frame(height: 44).background(Color.surfaceHi, in: Capsule()) }.buttonStyle(.plain)
                Button { Task { await save() } } label: { Text(busy ? "Saving…" : "Save").font(.q(16)).foregroundStyle(Color.bg).frame(maxWidth: .infinity).frame(height: 44).background(Color.pink, in: Capsule()) }.buttonStyle(.plain).disabled(busy)
            }.padding(.top, 8)
            Spacer()
        }
        .padding(20).background(Color(hex: 0x121214).ignoresSafeArea()).presentationDetents([.medium])
    }

    private func field(_ p: String, _ t: Binding<String>) -> some View {
        SecureField("", text: t, prompt: Text(p).foregroundStyle(Color(hex: 0x6f6262))).font(.q(18)).foregroundStyle(Color.pink)
            .textInputAutocapitalization(.never).padding(.horizontal, 18).frame(height: 46).background(Color.surfaceHi, in: Capsule())
    }

    private func save() async {
        if next.isEmpty { err = "Enter a new password"; return }
        if next != again { err = "The new passwords do not match"; return }
        busy = true; err = ""
        defer { busy = false }
        do { _ = try await Api.request("/Users/\(Api.uid)/Password", method: "POST", body: ["CurrentPw": cur, "NewPw": next], quiet: true); done() }
        catch let e as ApiError { err = [400, 401, 403].contains(e.status) ? "The current password is wrong" : e.message }
        catch { err = error.localizedDescription }
    }
}

// MARK: - Invite to queue

/// Guests without an account can ask for songs through a page on the server: a link, and a code that changes. This is the host's half.
/// Nothing a guest asks for is played or fetched before the server has answered with an item of its own.
@MainActor @Observable final class Invite {
    static let shared = Invite()
    struct Guest: Decodable, Identifiable, Equatable { var id: String; var name: String; var state: String; var added: Int?; var account: Bool?; var inside: Bool { state == "in" }
        /// this guest's own permissions; nil: what holds for everybody
        var approval: String?; var playback: String?
    }
    struct Ask: Decodable, Identifiable, Equatable {
        var rid: String; var name: String; var title: String; var artist: String?; var cover: String?; var seconds: Double?; var external: Bool?; var state: String?; var itemId: String?
        /// where the guest wants it: "next", "last" or "now"
        var place: String?
        /// it waits for the host (an accepted one waits for this phone to take it)
        var open: Bool { state.map { $0 == "waiting" } ?? (itemId == nil) }
        var id: String { rid }
        /// (only a picture from the person's own server is loaded)
        var picture: URL? { cover.flatMap { $0.hasPrefix("/") && !$0.hasPrefix("//") ? Api.url($0) : nil } }
    }
    struct Live: Decodable, Equatable {
        /// its own name, the same however often the code changes; an older server has none
        var id: String?
        var url: String; var code: String; var codeEnds: String; var ends: String; var rotate: Int; var askGuests: Bool; var askSongs: Bool
        var guests: [Guest]; var requests: [Ask]
        /// new guests are kept out until then: too many wrong codes
        var paused: String?
        /// the link was made on this device: the songs come here, and to no other of the account's
        var here: Bool?
        /// the server's clock
        var now: String?
        /// which songs need the host's OK: "none", "external" or "all". An older server only knows askSongs
        var approval: String?
        /// what guests may do to the player: "none", "vote" or "control"
        var playback: String?
        var commands: [Command]?
        var mode: String { approval ?? (askSongs ? "external" : "none") }
    }
    struct Command: Decodable, Equatable { var cid: String; var `do`: String; var key: String?; var index: Int?
        /// (seek) seconds of the song on the screen
        var position: Double? }
    private struct Answer: Decodable { var live: Live? }

    private(set) var live: Live?
    var hosting: Bool { live?.here == true }
    /// how far the server's clock is ahead of this phone's: the times it gives are counted from its own
    private(set) var ahead = 0.0
    func left(_ s: String?) -> Double? { s.flatMap(Self.date).map { $0.timeIntervalSinceNow - ahead } }
    /// false: this server has no such thing, or its owner doesn't want it. As last heard from it
    private(set) var can = UserDefaults.standard.bool(forKey: "inviteCan") { didSet { UserDefaults.standard.set(can, forKey: "inviteCan") } }
    /// songs the host has to answer: what the server lets wait (an older one holds all or outside ones: only the latter are asked about, if wanted)
    var asks: [Ask] { live.map { l in l.requests.filter { $0.open && (l.approval != nil || l.askSongs && $0.external == true) } } ?? [] }
    var open = false { didSet { seen() } }
    private(set) var failed: String?

    // MARK: the notice at the top

    /// Who and what waits for the host's OK. It stays until it is answered, looked at or put away; what goes in by itself is not mentioned.
    struct Note {
        var guest: Guest?, ask: Ask?
        var id: String { ask?.rid ?? guest?.id ?? "" }
        var title: String { ask?.title ?? guest?.name ?? "" }
        var sub: String { ask.map { [$0.name, $0.artist].compactMap { $0 }.joined(separator: " · ") } ?? "Wants to join" }
        var text: String { ask.map { "\($0.name) asks for \($0.title)" } ?? "\(title) wants to join" }
    }
    private var putAway: Set<String> = []
    private var newest: String?
    private var notes: [Note] { asks.map { Note(ask: $0) } }
    /// the newest of them, and how many more there are
    var note: (Note, more: Int)? {
        let n = notes, new = n.filter { !putAway.contains($0.id) }
        guard !open, let first = new.first(where: { $0.id == newest }) ?? new.last else { return nil }
        return (first, n.count - 1)
    }
    /// looked at, or swiped away: it comes back with the next one
    func seen() { putAway = Set(notes.map(\.id)); newest = nil; outside() }

    @ObservationIgnored private var posted: String?
    /// With the app away: one notification of the phone's, replaced each time with the newest and the count.
    func outside() {
        let c = UNUserNotificationCenter.current()
        guard Front.away, let (n, more) = note else { if posted != nil { posted = nil; c.removeDeliveredNotifications(withIdentifiers: ["invite"]) }; return }
        let body = more > 0 ? "+\(more) more" : "Tap to answer"
        guard posted != n.text + body else { return }
        posted = n.text + body
        let x = UNMutableNotificationContent()
        x.title = n.text; x.body = body
        c.add(UNNotificationRequest(identifier: "invite", content: x, trigger: nil))
    }
    /// guests and songs that wait for the host
    var waiting: Int { asks.count }

    @ObservationIgnored private var polling: Task<Void, Never>?
    @ObservationIgnored private var told: String?
    /// songs that are to be added, by request, until they are: an answer must not be lost with the connection, nor a song added twice
    @ObservationIgnored private var owed: [String: Owed] = UserDefaults.standard.data(forKey: "inviteOwes").flatMap { try? JSONDecoder().decode([String: Owed].self, from: $0) } ?? [:] { didSet { UserDefaults.standard.set(try? JSONEncoder().encode(owed), forKey: "inviteOwes") } }
    private struct Owed: Codable {
        var id: String; var title: String; var artist: String?; var seconds: Double?; var external: Bool
        /// to come next, not last; and when it was asked for
        var next: Bool?; var at: Int?
        /// to play at once
        var now: Bool?
        /// A song that isn't in the library yet can't be looked up there: it is made as an online search result is, whose picture tag says so.
        /// The server fetches it when it is played, and the player takes its details over once it is filed.
        var online: Item { Item(id: id, name: title, type: "Audio", mediaType: "Audio", runTimeTicks: seconds.map { Int64($0 * 10_000_000) }, imageTags: ["Primary": "yt"], artists: artist.map { [$0] }) }
    }
    /// requests whose song is in the queue: from then on the server is only told so again, until it has heard it
    @ObservationIgnored private var added = Set(UserDefaults.standard.stringArray(forKey: "inviteAdded") ?? []) { didSet { UserDefaults.standard.set(Array(added), forKey: "inviteAdded") } }
    /// the invitation those two belong to
    @ObservationIgnored private var link = UserDefaults.standard.string(forKey: "inviteLink") { didSet { UserDefaults.standard.set(link, forKey: "inviteLink") } }
    /// this invitation's own word in its songs' tags: a song left over from another one is nobody's
    @ObservationIgnored private var mark = UserDefaults.standard.string(forKey: "inviteMark") ?? "" { didSet { UserDefaults.standard.set(mark, forKey: "inviteMark") } }
    /// when each request was first seen (ms), always later than the one before it: the order they were asked for in
    @ObservationIgnored private var seenAt: [String: Int] = [:]
    @ObservationIgnored private var lastSeen = 0
    private func order(_ rid: String) -> Int {
        if let n = seenAt[rid] { return n }
        lastSeen = max(lastSeen + 1, Int(Date().timeIntervalSince1970 * 1000)); seenAt[rid] = lastSeen
        return lastSeen
    }
    /// What a guest's song carries in the queue: invitation / request / when, with "next" if it was to come next.
    private func tag(_ rid: String, _ o: Owed) -> String { "\(mark)/\(rid)/\(o.next == true ? "next" : "")\(o.at ?? 0)" }
    /// the request a queued song came from, if it was made with this invitation
    private func rid(_ s: Item) -> String? { s.guest.flatMap { let p = $0.split(separator: "/", omittingEmptySubsequences: false); return p.count == 3 && !mark.isEmpty && p[0] == mark ? String(p[1]) : nil } }
    /// both of the same invitation and to come next, and `a` was asked for first
    static func before(_ a: Item, _ b: Item) -> Bool {
        func parts(_ s: Item) -> (Substring, Int)? { s.guest.flatMap { let p = $0.split(separator: "/", omittingEmptySubsequences: false); return p.count == 3 && p[2].hasPrefix("next") ? Int(p[2].dropFirst(4)).map { (p[0], $0) } : nil } }
        guard let x = parts(a), let y = parts(b) else { return false }
        return x.0 == y.0 && x.1 < y.1
    }
    /// goes up with everything that is changed: a look that began before it tells of the time before it
    @ObservationIgnored private var turn = 0
    /// looks can overlap (guests who act at the same moment), and their answers come in any order: how many were asked, and the newest that was shown
    @ObservationIgnored private var asking = 0
    @ObservationIgnored private var heardOf = 0
    @ObservationIgnored private var adding = false
    @ObservationIgnored private var busy: Set<String> = []
    @ObservationIgnored private var whose: String?

    static func date(_ s: String) -> Date? {
        let f = ISO8601DateFormatter()
        if let d = f.date(from: s) { return d }
        f.formatOptions.insert(.withFractionalSeconds); return f.date(from: s)
    }

    /// (a moment later: a sheet asked for while the menu it was chosen from is still closing is dropped)
    func show() { failed = nil; DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { self.open = true }; nudge() }
    func nudge() { Task { await look() } }

    func look() async {
        if whose != Session.shared.userId { if whose != nil { owed = [:]; added = []; link = nil }; live = nil; whose = Session.shared.userId }
        guard let me = whose else { polling?.cancel(); polling = nil; return }
        let t = turn
        asking += 1; let n = asking
        do {
            let d = try await Api.request("/Monarth/Invite", quiet: true, live: true, keep: false)
            guard me == Session.shared.userId else { return }
            guard n > heardOf else { return } // (asked before the one already shown: older)
            guard t == turn else { nudge(); return }
            heardOf = n
            take(try JSONDecoder().decode(Answer.self, from: d).live); can = true
        } catch let e as ApiError { if e.status == 404 { can = false; take(nil) } } catch {}
    }

    @ObservationIgnored private var letIn: Set<String> = []
    private func take(_ l: Live?) {
        let was = live
        var l = l
        if let n = l?.now.flatMap(Self.date) { let a = n.timeIntervalSinceNow; if abs(a - ahead) > 1.5 { ahead = a }; l?.now = nil }
        l?.requests.removeAll { busy.contains($0.rid) && $0.open } // (answered here, and the answer is on its way)
        // (whoever has the code may come in. An invitation from before, or a server that still holds them back: let in)
        if let old = l {
            if old.askGuests { change(["askGuests": false]) }
            for g in old.guests where !g.inside && letIn.insert(g.id).inserted { guest(g, true) }
            l?.guests.removeAll { !$0.inside }
        }
        if l != live { live = l }
        guard let l else {
            polling?.cancel(); polling = nil; told = nil
            if was != nil { putAway = []; PlayerModel.shared.doneWaiting() }
            pay(); outside(); return
        }
        if link != l.url { // another invitation: its requests may be numbered from the start again. What was accepted before still comes
            link = l.url; added = []; seenAt = [:]; saidTaken = [:]; mark = String(UUID().uuidString.prefix(8))
            owed = Dictionary(uniqueKeysWithValues: owed.map { ($0.key.hasPrefix("old ") ? $0.key : "old \(UUID().uuidString) \($0.key)", $0.value) })
        }
        if was?.here == true, !hosting { PlayerModel.shared.doneWaiting() }
        _ = elsewhere()
        for r in l.requests { _ = order(r.rid) }
        // who or what is new since: said, unless the window shows it
        if let was {
            if let g = l.guests.last(where: { g in !g.inside && !was.guests.contains { $0.id == g.id } }) { newest = g.id }
            if let r = asks.last(where: { r in !was.requests.contains { $0.rid == r.rid } }) { newest = r.rid }
        }
        // songs that need no OK wait in the list until this phone has taken them, also those the server would ask about
        // (so do those accepted on another device, and those whose answer was lost on its way here)
        if hosting { let ask = Set(asks.map(\.rid)); for r in l.requests where !ask.contains(r.rid) && !busy.contains(r.rid) && owed[r.rid] == nil {
            if added.contains(r.rid) { taken(r.rid) } else { answer(r, true, asked: false) }
        } }
        if polling == nil { polling = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(self?.open == true && !LiveSocket.shared.connected ? 5 : 15))
                guard !Task.isCancelled, let self else { return }
                await self.look()
            }
        } }
        for c in l.commands ?? [] where hosting { obey(c) }
        follow(); pay(); outside()
    }

    // MARK: what guests see and do

    @ObservationIgnored private var obeyed: Set<String> = []
    /// A guest pressed a button, or enough of them voted for it: done once, whatever happens to the answer.
    func obey(_ c: Command) {
        guard hosting else { return }
        if obeyed.insert(c.cid).inserted {
            let p = PlayerModel.shared
            DebugLog.log("invite", "a guest: \(c.do)\(p.video == nil ? "" : ", not during a video")")
            if p.video == nil {
                switch c.do {
                case "next": p.nextSong()
                case "previous": p.previous()
                case "play": if !p.isPlaying { p.toggle() }
                case "pause": if p.isPlaying { p.toggle() }
                case "seek": if let s = c.position, s.isFinite, p.current != nil { p.seek(to: min(max(0, s), p.duration > 1 ? p.duration - 0.5 : s)) }
                case "jump":
                    let k = c.key ?? c.index.flatMap { i in sent.flatMap { $0.keys.indices.contains(i) ? $0.keys[i] : nil } }
                    if let s = upcoming().first(where: { $0.key == k }) { p.jump(to: s.at) } else { DebugLog.log("invite", "not in the queue any more") }
                default: break
                }
            }
        }
        Task {
            _ = try? await Api.request("/Monarth/Invite/Commands/\(c.cid)", method: "POST", body: [String: Any](), quiet: true)
            // (until it is confirmed the server doesn't listen to where the song is: it is told once more now)
            if c.do == "seek" { sent?.song = "?" }
        }
    }

    /// What comes next, each with a key of its own: its request, or for the host's songs the item and which of its copies (counted from the end, so
    /// that it stays the same while the queue plays on). A copy the host made of a guest's song is the host's.
    private func upcoming() -> [(song: Item, key: String, rid: String?, at: Int)] {
        let p = PlayerModel.shared
        guard !p.awaiting, p.index + 1 < p.queue.count else { return [] }
        // (looked at several times a second, and an unchanged queue is compared in no time)
        if let c = counted, c.index == p.index, c.mark == mark, c.queue == p.queue { return c.out }
        let rest = Array(p.queue.enumerated().dropFirst(p.index + 1))
        var copies: [String: Int] = [:], said: Set<String> = [], n = [Int: Int]()
        for (i, s) in rest.reversed() { copies[s.id, default: 0] += 1; n[i] = copies[s.id] }
        let out: [(song: Item, key: String, rid: String?, at: Int)] = rest.map { i, s in
            if let r = rid(s), said.insert(r).inserted { return (s, "g " + r, r, i) }
            return (s, "\(s.id) \(n[i] ?? 0)", nil, i)
        }
        counted = (p.queue, p.index, mark, out)
        return out
    }
    @ObservationIgnored private var counted: (queue: [Item], index: Int, mark: String, out: [(song: Item, key: String, rid: String?, at: Int)])?

    /// what the server was last told of the player
    private struct Told { var keys: [String]; var on: Bool; var song: String; var duration: Double; var position: Double; var mix: Double?; var when: Date
        /// where the song would be now if it just went on from there
        var expected: Double { position + (on ? Date().timeIntervalSince(when) : 0) }
        /// the same for when the mix begins
        var expectedMix: Double? { mix.map { $0 - (on ? Date().timeIntervalSince(when) : 0) } }
    }
    @ObservationIgnored private var following: Task<Void, Never>?
    @ObservationIgnored private var sent: Told?
    /// after a failure: not before then
    @ObservationIgnored private var rest = Date.distantPast
    /// Tells the server what plays, how far it is and what comes next: another song, play and pause at once, the rest when it has stayed so for a second.
    private func follow() {
        guard hosting, following == nil else { return }
        sent = nil
        following = Task { [weak self] in
            var last: Told?, steady = Date()
            while !Task.isCancelled {
                guard let self, self.hosting else { break }
                let p = PlayerModel.shared, mix = p.mixComing, next = Array(self.upcoming().prefix(50)), song = p.awaiting ? "" : p.current?.id ?? ""
                let t = Told(keys: next.map(\.key), on: p.isPlaying, song: song, duration: p.duration > 0 ? p.duration : p.current?.seconds ?? 0, position: max(0, p.now), mix: mix?.in, when: Date())
                /// the same as `o`, but for the time that has gone by since
                func same(_ o: Told?) -> Bool { o.map { $0.keys == t.keys && $0.on == t.on && $0.song == t.song && abs($0.duration - t.duration) < 1 && (song.isEmpty || abs($0.expected - t.position) < 1.5) && ($0.mix == nil) == (t.mix == nil) && abs(($0.expectedMix ?? 0) - (t.mix ?? 0)) < 1.5 } ?? false }
                if !same(last) { steady = Date() }
                let quick = self.sent.map { $0.on != t.on || $0.song != t.song } ?? true
                if Date() > self.rest, await self.now(), quick || Date().timeIntervalSince(steady) >= 1, !same(self.sent) {
                    var b: [String: Any] = ["playing": t.on, "jump": true, "seek": true]
                    if !song.isEmpty, t.duration > 0 { b["position"] = min(max(0, p.now), t.duration); b["duration"] = t.duration }
                    // (where the bar shimmers and "Mixing" shows here)
                    if b["position"] != nil, let m = p.mixComing { b["mix"] = ["in": m.in, "length": m.length] }
                    if self.sent?.keys != t.keys {
                        b["next"] = next.map { s in
                            var o = ["title": String(s.song.title.prefix(200)), "artist": String(s.song.artistLine.prefix(200)), "cover": s.song.id, "key": s.key]
                            o["rid"] = s.rid
                            return o
                        }
                    }
                    do { _ = try await Api.request("/Monarth/Invite/Queue", method: "PUT", body: b, quiet: true); self.sent = t }
                    catch { self.rest = Date().addingTimeInterval((error as? ApiError)?.status == 404 ? 300 : 10) }
                }
                last = t
                try? await Task.sleep(for: .milliseconds(250))
            }
            self?.following = nil
        }
    }

    /// What guests see as playing: its name, artist and cover, nothing else. False: the server doesn't know yet.
    private func now() async -> Bool {
        let c = PlayerModel.shared.awaiting ? nil : PlayerModel.shared.current, id = c?.id ?? ""
        guard told != id else { return true }
        var b: [String: Any] = [:]
        if let c { b = ["title": c.title, "artist": c.artistLine, "cover": c.id] }
        // (another song clears how far the last one was: that is to be told again)
        do { _ = try await Api.request("/Monarth/Invite/Now", method: "PUT", body: b, quiet: true); told = id; sent?.song = "?"; return true }
        catch { rest = Date().addingTimeInterval(10); return false }
    }

    private func send(_ path: String, _ method: String, _ body: [String: Any]? = nil) async -> Bool {
        failed = nil; turn += 1
        do {
            let d = try await Api.request("/Monarth/Invite" + path, query: ["id": path.isEmpty && method == "POST" ? nil : live?.id], method: method, body: body, quiet: true)
            turn += 1
            // (a guest let in or removed: more changes than that guest, the code too)
            if path.isEmpty, method != "DELETE" { take(try JSONDecoder().decode(Answer.self, from: d).live) } else { await look() }
            return true
        } catch { turn += 1; failed = Self.why(error); await look(); return false }
    }
    private static func why(_ e: Error) -> String {
        let e = e as? ApiError
        switch e?.message {
        case "no_address": return "Connect with the server's public address first. Guests can't reach the one you use at home."
        case "already_refused", "already_accepted": return "That was already answered on another device."
        case "changed": return "That invitation has ended."
        case "other_device": return "Your other device already has an invitation."
        case "sign_in": return "Sign in again first."
        default: return e?.status == 429 ? "Too many tries. Wait a moment, then try again." : "That didn't work. Check the connection and try again."
        }
    }
    func start(hours: Int, rotate: Int, approval: String, playback: String, empty: Bool = false) async {
        await look()
        guard !elsewhere() else { return } // (one device of an account at a time)
        told = nil; sent = nil; rest = .distantPast
        guard await send("", "POST", ["hours": hours, "rotate": rotate, "askGuests": false, "approval": approval, "askSongs": approval != "none", "playback": playback]) else { return }
        if empty { PlayerModel.shared.emptyForGuests() }
        _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert]) // (for when the phone is in a pocket)
    }
    /// another of the person's devices has the invitation: this one can join it, not make its own
    private func elsewhere() -> Bool {
        guard live?.here == false else { return false }
        if open { open = false; Toast.shared.say("Your other device already has an invitation", "person.2", "Already hosting") }
        return true
    }
    func change(_ what: [String: Any]) { Task { _ = await send("", "PATCH", what) } }
    func stop() async { _ = await send("", "DELETE") }
    func guest(_ g: Guest, _ yes: Bool) { Task { _ = g.inside ? await send("/Guests/\(g.id)", "DELETE") : await send("/Guests/\(g.id)", "POST", ["accept": yes]) } }

    /// this guest's own permissions, or "default" again
    func allow(_ g: Guest, _ what: String, _ v: String) { Task { _ = await send("/Guests/\(g.id)", "PATCH", [what: v]) } }

    /// `asked`: by the host, who is told if it fails; the others are simply tried again with the next look
    func answer(_ r: Ask, _ yes: Bool, asked: Bool = true) {
        guard !busy.contains(r.rid) else { return }
        busy.insert(r.rid); turn += 1
        if asked { failed = nil; live?.requests.removeAll { $0.rid == r.rid } }
        Task {
            do {
                struct Got: Decodable { var itemId: String? }
                let d = try await Api.request("/Monarth/Invite/Requests/\(r.rid)", method: "POST", body: ["accept": yes], quiet: true)
                // (no item: the link was made on another device, which adds it)
                if yes, let id = (try? JSONDecoder().decode(Got.self, from: d))?.itemId, !added.contains(r.rid) { owed[r.rid] = Owed(id: id, title: r.title, artist: r.artist, seconds: r.seconds, external: r.external == true, next: r.place == "next" || r.place == "now", at: order(r.rid), now: r.place == "now") }
            } catch let e as ApiError where e.status == 410 { failed = "\(r.title) can't be found any more." }
            catch { if asked { failed = Self.why(error) } }
            busy.remove(r.rid); turn += 1
            pay()
            if asked { await look() }
        }
    }

    /// Tells the server that a song is in the queue: only then does it leave its list.
    private func taken(_ rid: String) {
        if let t = saidTaken[rid], Date().timeIntervalSince(t) < 5 { return } // (said just now: the list that still has it is older)
        saidTaken[rid] = Date()
        Task { do { _ = try await Api.request("/Monarth/Invite/Requests/\(rid)", method: "POST", body: ["accept": true, "taken": true], quiet: true) } catch { saidTaken[rid] = nil } }
    }
    @ObservationIgnored private var saidTaken: [String: Date] = [:]

    /// Adds what is owed to the queue, next or last, in the order it was asked for (so not while an answer is still on its way).
    private func pay() {
        guard !adding, busy.isEmpty, !owed.isEmpty else { return }
        adding = true
        Task {
            var lost = false
            for (rid, o) in owed.sorted(by: { ($0.value.at ?? 0, $0.key) < ($1.value.at ?? 0, $1.key) }) {
                var it: Item?
                do { it = try await Api.item(o.id, live: true) } catch let e as ApiError where e.status == 404 { if o.external { it = o.online } } catch { lost = true; break } // (tried again with the next look)
                guard owed[rid] != nil else { continue } // (another invitation meanwhile: it comes with the next look)
                let old = rid.hasPrefix("old ")
                if !old { added.insert(rid) }
                owed[rid] = nil
                if var it {
                    if !old { it.guest = tag(rid, o) }
                    if o.now == true, !old, PlayerModel.shared.video == nil { PlayerModel.shared.playNow(it) }
                    else if o.next == true, !old { PlayerModel.shared.guestNext(it) } else { PlayerModel.shared.addToQueue([it]) }
                }
                if !old { taken(rid) }
            }
            adding = false
            if !lost { pay() } // (accepted meanwhile)
        }
    }
}

// MARK: - Listening together

/// One queue and one playback for several devices: guests who joined with a code, or the person's own. The server keeps the queue and says
/// where in the song everybody is (`Line`); each device works out from that what should sound right now, and keeps to it. What is pressed
/// here is asked of the server, and happens on every device at once. Songs join (Crossfade) only if every device has the join ready (`Mixed`).
@MainActor
@Observable
final class Together {
    static let shared = Together()

    struct Line: Decodable, Equatable { var key: String; var playing: Bool; var loading: Bool?; var position: Double; var at: Double; var length: Double; var `repeat`: String?; var mix: Mixed? }
    /// The mix from the song that plays into the next, for everybody. Only once every device has said that it has it is it `on`: then the first
    /// song counts as `out` + `length` long, and the second goes on from `in` (all in ms).
    struct Mixed: Decodable, Equatable { var id: String; var on: Bool; var from: String; var to: String; var clip: String; var out: Double; var length: Double; var `in`: Double; var `switch`: Double }
    struct Song: Decodable, Equatable { var key: String; var itemId: String?; var title: String?; var artist: String?; var external: Bool?; var length: Double?; var by: String?; var rid: String? }
    struct Device: Decodable, Equatable, Identifiable { var id: String; var name: String?; var device: String?; var you: Bool?; var owner: Bool?; var fill: Bool?; var lead: Bool? }
    struct Room: Decodable {
        var id: String; var rev: Int; var queueRev: Int; var owner: Bool; var name: String?; var `in`: Bool; var devices: [Device]?
        var mixing: Bool?; var may: String?; var timeline: Line?; var queue: [Song]?; var song: Playing?
        struct Playing: Decodable { var title: String?; var artist: String? }
    }
    private struct Answer: Decodable { var now: Double?; var room: Room?; var state: String?; var name: String?; var own: Bool?; var secret: String?; var rev: Int?; var queueRev: Int? }

    private(set) var room: Room?
    /// this device listens along
    var on: Bool { room?.in == true }
    /// the queue is shared: others listen along, or have come in to add songs
    var sharing: Bool { on || Invite.shared.hosting && Invite.shared.live?.guests.isEmpty == false }
    /// a guest in somebody else's room
    var guest: Bool { on && room?.owner == false }
    var may: Bool { room?.may == "control" }
    /// the person's other device has a room this one can join
    var other: Room? { room.flatMap { !$0.in && $0.owner ? $0 : nil } }

    // MARK: joining

    enum Stage: Equatable { case typing, looking, found(String, own: Bool), waiting(String), joined }
    private(set) var stage = Stage.typing
    private(set) var failed: String?
    var open = false { didSet { if open { failed = nil; if stage != .joined, !asking { stage = .typing }; Task { await look() } } else if !asking { stage = .typing } } }
    @ObservationIgnored private var code: [String: Any] = [:]
    @ObservationIgnored private var joinTask: Task<Void, Never>?
    private var asking: Bool { if case .waiting = stage { return true }; return false }

    /// Whose invitation it is, before anything here changes.
    func find(_ c: [String: Any]) {
        joinTask?.cancel(); failed = nil; code = c; stage = .looking
        joinTask = Task {
            do {
                let a = try await send("/Join", "POST", c.merging(["look": true]) { a, _ in a })
                guard !Task.isCancelled else { return }
                stage = .found(a.name ?? "your friend", own: a.own == true)
            } catch { if !Task.isCancelled { stage = .typing; failed = Self.why(error) } }
        }
    }
    func typing() { joinTask?.cancel(); if stage != .typing { stage = .typing }; failed = nil }

    /// how many digits a code has; 0: a server from before, with six letters and numbers (kept, for the page to open as it will be)
    private(set) var digits = UserDefaults.standard.integer(forKey: "joinDigits")
    func askDigits() async {
        struct Got: Decodable { var digits: Int? }
        guard let d = try? await Api.request("/Monarth/Together/Active", quiet: true, live: true, keep: false), let g = try? JSONDecoder().decode(Got.self, from: d) else { return }
        if (g.digits ?? 0) != digits { digits = g.digits ?? 0; UserDefaults.standard.set(digits, forKey: "joinDigits") }
    }
    /// The code in a scanned picture of an invitation. Only that: the address in it is never opened, the person's own server is asked.
    static func code(in text: String) -> String? {
        text.firstMatch(of: /[?&#]c=([0-9]{4}|[A-Za-z0-9]{6})(?![A-Za-z0-9])/).map { String($0.1).uppercased() }
    }
    /// What to join with from a scanned picture of an invitation: its secret (that stays the same while the code changes), or else the code.
    static func scanned(_ text: String) -> [String: String]? {
        if let m = text.firstMatch(of: /\/Join#([A-Za-z0-9_\-]{16,128})(?![A-Za-z0-9_\-])/) { return ["secret": String(m.1)] }
        return code(in: text).map { ["code": $0] }
    }
    /// Scanned or typed: straight in.
    func join(code c: String) { join(with: ["code": c]) }
    func join(with c: [String: String]) {
        code = c
        stage = .looking; failed = nil
        enter("")
    }
    /// (a link: whose it is was shown first)
    func join() {
        guard case .found(let name, _) = stage else { return }
        stage = .waiting(name); failed = nil
        enter(name)
    }
    /// At once, or once the host's app has begun.
    private func enter(_ name: String) {
        joinTask?.cancel()
        joinTask = Task {
            var with = code
            while !Task.isCancelled {
                do {
                    let a = try await send("/Join", "POST", with)
                    if let s = a.secret { with = ["secret": s] }
                    guard !Task.isCancelled else { return }
                    if let r = a.room, r.in { enter(r); stage = .typing; open = false; PlayerModel.shared.showFull = true; return }
                    let who = a.name ?? name
                    if stage != .waiting(who) { stage = .waiting(who) }
                } catch {
                    if !Task.isCancelled { stage = .typing; failed = Self.why(error) }
                    return
                }
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }
    func cancel() { joinTask?.cancel(); stage = .typing }
    /// the person's other device plays: this one joins it
    func joinOther() { stage = .found("", own: true); code = [:]; join() }

    private static func why(_ e: Error) -> String {
        let e = e as? ApiError
        switch e?.message {
        case "no_code": return "That code doesn't work. It may have changed."
        case "removed": return "The host didn't let you in."
        case "ended", "no_room": return "That invitation has ended."
        case "host_away": return "The host's app isn't open."
        case "full": return "That invitation is full."
        default: return e?.status == 429 ? "Too many tries. Wait a moment, then try again." : "That didn't work. Check the connection and try again."
        }
    }

    // MARK: the room

    private func send(_ path: String, _ method: String, _ body: [String: Any]? = nil) async throws -> Answer {
        let d = try await Api.request("/Monarth/Together" + path, method: method, body: body, quiet: true)
        return try JSONDecoder().decode(Answer.self, from: d)
    }

    /// As the app opens, or something changed: what the server has.
    func look() async {
        guard Session.shared.isSignedIn, let a = try? await send("", "GET") else { return }
        if let r = a.room, r.in { on ? take(r) : enter(r) } else {
            // (dropped while the phone slept: back in, without asking anybody)
            if on, let a = try? await send("/Join", "POST", [:]), let r = a.room, r.in { take(r); return }
            if on { left() }
            room = a.room
        }
    }

    /// Begins one with what plays here (a guest wants to listen along).
    private func begin() async {
        let p = PlayerModel.shared
        guard !on, !p.queue.isEmpty else { return }
        // (the server's time first: what plays here is what the others come in to, and doesn't move itself)
        ServerClock.shared.start()
        for _ in 0..<60 where ServerClock.shared.offset == nil { try? await Task.sleep(for: .milliseconds(50)) }
        guard !self.on, !p.queue.isEmpty else { return }
        tagAll()
        let line = p.rides == nil ? p.exact ?? p.now : p.now, on = p.isPlaying, at = ServerClock.shared.now
        let from = max(0, p.index - 20), part = Array(p.queue[from..<min(p.queue.count, from + 400)])
        do {
            var b: [String: Any] = ["songs": part.map(Self.told), "index": p.index - from, "position": (line * 10_000).rounded() / 10, "playing": on, "repeat": p.repeatMode == "off" ? "none" : p.repeatMode, "mixing": Settings.shared.crossfade]
            if let at { b["at"] = (at * 10).rounded() / 10 }
            let a = try await send("", "POST", b)
            if let r = a.room { enter(r) }
        } catch { if (error as? ApiError)?.status == 409, let r = (try? await send("/Join", "POST", [:]))?.room, r.in { enter(r) } }
    }

    private func enter(_ r: Room) {
        DebugLog.log("together", "in, \(r.owner ? "as the host" : "as a guest"), \(r.queue?.count ?? 0) songs")
        ServerClock.shared.start()
        SongCache.shared.together = true
        away = false; line = nil; base = []
        let p = PlayerModel.shared
        if !r.owner { p.more = nil }
        room = r
        rode = [:]; refused = []; answered = []; offered = nil; offerAfter = 0; stoppedAll = nil
        p.needPrep() // (no join of its own from here on)
        take(r)
        ticking?.cancel()
        ticking = Task { [weak self] in
            var n = 0
            while !Task.isCancelled {
                // (the first moments: as soon as the server's clock is known)
                try? await Task.sleep(for: .milliseconds(ServerClock.shared.offset == nil ? 50 : 500))
                guard let self, self.on, !Task.isCancelled else { return }
                self.step()
                n += 1
                if n % 60 == 0 { await self.here() }
            }
        }
    }

    /// Over, or left: what is queued stays; a guest's music stops.
    private func left() {
        guard on else { return }
        let was = !leads
        DebugLog.log("together", "out")
        ticking?.cancel(); ticking = nil; editing?.cancel(); editing = nil
        room = nil; line = nil; base = []; plays = nil
        ServerClock.shared.stop()
        SongCache.shared.together = false
        let p = PlayerModel.shared
        p.cancelStart(); p.nudge(1)
        if Front.away, !Invite.shared.hosting { LiveSocket.shared.stop() }
        if was { p.pause() }
        p.needPrep()
    }
    /// this phone is the one the others joined, not only one more with the same account: leaving ends it for everybody
    var leads: Bool { on && room?.owner == true && (Invite.shared.hosting || Invite.shared.live == nil) }
    func leave() {
        let all = leads
        left()
        Task { _ = try? await send(all ? "?all=true" : "", "DELETE") }
    }

    private func here() async {
        do {
            let a = try await send("/Here", "POST", off.map { ["off": ($0 * 10).rounded() / 10] } ?? [:])
            if let q = a.queueRev, let r = room, q != r.queueRev || (a.rev ?? r.rev) > r.rev { await look() }
        } catch { if let s = (error as? ApiError)?.status, s == 404 || s == 410 { await look() } }
    }

    struct Told: Decodable { var room: String?; var rev: Int?; var queueRev: Int?; var timeline: Line?; var want: Bool?; var ended: Bool?; var left: String?; var lead: String?; var mixing: Bool? }
    /// The server's live message.
    func told(_ text: String) {
        guard let m = try? JSONDecoder().decode(Told.self, from: Data(text.utf8)) else { return }
        if m.want == true { if Invite.shared.hosting { Task { await begin() } }; return }
        guard on, m.room == room?.id else { return }
        if m.ended == true || m.left != nil && m.left == room?.devices?.first(where: { $0.you == true })?.id { let g = guest, n = room?.name; left(); if g { m.ended == true ? Toast.shared.say("\(n ?? "The host") stopped listening together", "person.2", "\(n ?? "The host") stopped") : Toast.shared.say("You're out of the invitation", "person.2", "Removed") }; return }
        if let v = m.rev, v < room?.rev ?? 0 { return }
        if let v = m.rev { room?.rev = v }
        if let h = m.lead { led(by: h) }
        if let x = m.mixing, x != room?.mixing { room?.mixing = x; if x { refused = []; offerAfter = 0 }; PlayerModel.shared.needPrep() }
        if let q = m.queueRev, q != room?.queueRev { Task { await look() } } // (its queue first: the song may not be in this one)
        else if m.left == nil { set(m.timeline) }
    }

    /// Who the host is changed: its phone lost its connection, and another stands in until it is back.
    private func led(by id: String) {
        guard var d = room?.devices, d.first(where: { $0.lead == true })?.id != id else { return }
        guard d.contains(where: { $0.id == id }) else { Task { await look() }; return } // (somebody who came in just now)
        for i in d.indices { d[i].lead = d[i].id == id }
        room?.devices = d
        DebugLog.log("together", host ? "this device is the host" : "another device is the host")
        PlayerModel.shared.needPrep()
    }

    // MARK: the queue

    /// the songs by key: as they were put in here, or as fetched
    @ObservationIgnored private var known: [String: Item] = [:]
    /// the server's order, as last heard
    @ObservationIgnored private var base: [String] = []
    @ObservationIgnored private var applying = false
    @ObservationIgnored private var editing: Task<Void, Never>?
    @ObservationIgnored private var editRev = 0
    /// the songs that weren't in the library when last heard of: the server files those that are soon to play
    @ObservationIgnored private var outside: Set<String> = []

    private static func told(_ s: Item) -> [String: Any] {
        var o: [String: Any] = ["key": s.tk ?? "", "itemId": s.id]
        if s.seconds > 0 { o["length"] = Int(s.seconds * 1000) }
        if let g = s.guest?.split(separator: "/"), g.count > 1 { o["rid"] = String(g[1]) }
        return o
    }

    /// Every song in the queue gets a key of its own (a copy of one that has a key: another).
    private func tagAll() {
        let p = PlayerModel.shared
        var seen: Set<String> = [], q = p.queue, new = false
        for i in q.indices where q[i].tk.map({ !seen.insert($0).inserted }) ?? true { q[i].tk = Self.key(); seen.insert(q[i].tk!); new = true }
        for s in q { known[s.tk!] = s }
        if new { applying = true; p.queue = q; applying = false }
    }
    static func key() -> String { String(UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(12)).lowercased() }

    /// Takes the server's room as it is.
    private func take(_ r: Room) {
        if let old = room, on, old.id == r.id, r.rev < old.rev { return }
        room = r
        guard editing == nil else { set(r.timeline); return } // (a change made here is on its way: its answer brings the queue)
        let p = PlayerModel.shared, songs = r.queue ?? []
        base = songs.map(\.key)
        var lost: [String] = []
        let q: [Item] = songs.map { s in
            if let k = known[s.key], k.id == s.itemId || s.itemId == nil { return k }
            var it = Item(id: s.itemId ?? "none")
            it.name = s.title; it.artists = s.artist.map { [$0] }; it.type = "Audio"; it.mediaType = "Audio"; it.runTimeTicks = s.length.map { Int64($0 * 10_000) }; it.tk = s.key
            if let id = s.itemId { lost.append(id); if s.external == true { p.markDiscover([id]) } }
            known[s.key] = it
            return it
        }
        lengths = Dictionary(songs.map { ($0.key, $0.length ?? 0) }, uniquingKeysWith: { a, _ in a })
        let cur = p.current?.tk
        if q.map(\.tk) != p.queue.map(\.tk) {
            applying = true
            p.follow(q, at: q.firstIndex { $0.tk == cur })
            applying = false
        }
        set(r.timeline)
        for s in songs {
            guard let id = s.itemId else { continue }
            if s.external == true { outside.insert(id) }
            else if outside.remove(id) != nil, let it = p.queue.first(where: { $0.id == id }), p.isOnline(it) { DebugLog.log("together", "a song has been filed"); p.serverSaved(id) }
        }
        if !lost.isEmpty { fill(lost) }
    }
    /// The names, pictures and artists of songs that were put in elsewhere.
    private func fill(_ ids: [String]) {
        Task {
            for i in stride(from: 0, to: ids.count, by: 80) {
                guard let got = try? await Api.items(["Ids": ids[i..<min(ids.count, i + 80)].joined(separator: ",")]), on else { continue }
                let by = Dictionary(got.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
                for (k, v) in known { if var n = by[v.id] { n.tk = k; n.guest = v.guest; known[k] = n } }
                applying = true; PlayerModel.shared.applyFresh(got); applying = false
            }
        }
    }

    /// The queue changed on this device: the server gets it, and with it the others.
    func changed() {
        guard on, !applying else { return }
        if editing == nil, PlayerModel.shared.queue.map(\.tk) == base.map(Optional.some) { return } // (the same songs in the same order: only what is known about one is new)
        editRev += 1
        let mine = editRev
        editing?.cancel()
        editing = Task {
            try? await Task.sleep(for: .milliseconds(150))
            guard !Task.isCancelled else { return }
            await push(mine, play: nil)
        }
    }
    private func push(_ mine: Int, play: String?) async {
        tagAll()
        let p = PlayerModel.shared
        var had = Set(base), q = p.queue
        // a guest's new songs go by the host's rules (Add), never in with a change of the order
        if guest { q = q.filter { had.contains($0.tk ?? "") } }
        for n in 0..<3 {
            var b: [String: Any] = ["rev": room?.queueRev ?? 0, "songs": q.map { had.contains($0.tk ?? "") ? ["key": $0.tk ?? ""] : Self.told($0) }]
            if let play { b["play"] = play; b["playing"] = true }
            do {
                let a = try await send("/Queue", "PUT", b)
                guard mine == editRev else { return }
                editing = nil
                if let r = a.room { take(r) }
                return
            } catch {
                guard mine == editRev, on else { return }
                // somebody else changed it first: the same change is made to theirs
                if (error as? ApiError)?.status == 409, n < 2, let r = (try? await send("", "GET"))?.room, r.in, mine == editRev {
                    let theirs = (r.queue ?? []).map(\.key), now = Set(q.compactMap(\.tk)), gone = had.subtracting(now)
                    let fresh = theirs.filter { !had.contains($0) && !now.contains($0) }.map { k -> Item in known[k] ?? { var i = Item(id: r.queue?.first { $0.key == k }?.itemId ?? "none"); i.tk = k; return i }() }
                    let there = Set(theirs)
                    q = q.filter { there.contains($0.tk ?? "") || !had.contains($0.tk ?? "") } + fresh.filter { !gone.contains($0.tk ?? "") }
                    had = there; base = theirs; room?.queueRev = r.queueRev; room?.rev = r.rev
                    continue
                }
                break
            }
        }
        // refused, or no connection: as the server has it
        editing = nil
        if guest, !may { no() }
        room?.rev = -1
        await look()
    }

    /// Other songs are to play instead of this queue.
    func replace(_ songs: [Item], at i: Int, more: QueueMore?) {
        if guest, let s = songs.indices.contains(i) ? songs[i] : nil { add(s, may ? "now" : "last"); return }
        var q = songs
        for j in q.indices { q[j].tk = Self.key(); known[q[j].tk!] = q[j] }
        let p = PlayerModel.shared
        editing?.cancel(); editRev += 1
        let mine = editRev
        applying = true; p.more = more; p.follow(q, at: i); p.go(to: i, at: 0); applying = false
        editing = Task { await push(mine, play: q[i].tk) }
    }

    /// A guest's song: by the host's rules, as from the page.
    func add(_ s: Item, _ place: String) {
        Task {
            do {
                let a = try await send("/Add", "POST", ["itemId": s.id, "place": place, "once": Self.key()])
                a.state == "waiting" ? Toast.shared.say("\(room?.name ?? "The host") has to approve it", "clock", "Waiting for \(room?.name ?? "the host")") : Toast.shared.say("Added to queue", "text.badge.plus")
            } catch { Toast.shared.say("That song couldn't be added", "exclamationmark.triangle", "Couldn’t add") }
        }
    }

    // MARK: what is pressed

    /// (the buttons are dimmed; a song or a line that was tapped is not)
    private func no() { UIImpactFeedbackGenerator(style: .rigid).impactOccurred(intensity: 0.6); Toast.shared.say("Only \(room?.name ?? "the host") can do that", "lock") }
    /// a guest who may not touch the playback
    var locked: Bool { on && room?.may == "none" && !host }
    @ObservationIgnored private var doing: Task<Void, Never>?
    /// a place was chosen here and the server hasn't said when: not put back meanwhile
    @ObservationIgnored private var hold = 0.0
    var holding: Bool { ServerClock.host() < hold }
    /// Play or pause, for everybody; sound stopped only here goes on.
    func toggle() -> Bool {
        guard on, !applying else { return false }
        if away { PlayerModel.shared.play(); return true }
        return press(line.map { place($0).playing } == true ? "pause" : "play")
    }
    /// A place in the song on the screen. (That can be the second one of a mix, while the first is still the one that counts.)
    func seek(_ s: Double) -> Bool {
        guard on, !applying else { return false }
        let at = Int(max(0, s) * 1000)
        if let l = line, let k = PlayerModel.shared.current?.tk, let m = l.mix, m.on, k == m.to, place(l).key == m.from { return press("jump", ["key": k, "position": at]) }
        return press("seek", ["position": at])
    }
    func jump(to i: Int) -> Bool {
        guard on, !applying else { return false }
        tagAll()
        guard let k = PlayerModel.shared.queue[i].tk else { return false }
        return press("jump", ["key": k])
    }
    /// whether this device is the one that adds similar songs as the queue runs out
    var fills: Bool { !on || room?.devices?.first { $0.you == true }?.fill == true }
    /// Asks it of the server, one after the other. False: not listening along, so it is done here as always.
    func press(_ what: String, _ more: [String: Any] = [:]) -> Bool {
        guard on, !applying else { return false }
        if locked { no(); return true }
        if what == "seek" || more["position"] != nil, !locked, room?.may != "vote" || host { hold = ServerClock.host() + 1500 }
        let before = doing
        doing = Task {
            await before?.value
            if let e = editing { await e.value } // (a song just put in: the server has to know it first)
            guard on else { return }
            var b = more
            b["do"] = what
            if let k = line.map({ place($0).key }) ?? PlayerModel.shared.current?.tk { b["from"] = k }
            do {
                let a = try await send("/Do", "POST", b)
                if let r = a.room { take(r) } else if a.state == "voted" { Toast.shared.say("Voted", "checkmark") }
            } catch {
                let e = error as? ApiError
                if e?.status == 403 { no() } else if e?.status != 409 { DebugLog.log("together", "\(what): \(e?.status ?? 0)") }
                await look()
            }
        }
        return true
    }

    // MARK: keeping to it

    @ObservationIgnored private(set) var line: Line?
    @ObservationIgnored private var lengths: [String: Double] = [:]
    @ObservationIgnored private var ticking: Task<Void, Never>?
    @ObservationIgnored private var starting: Task<Void, Never>?
    @ObservationIgnored private var readied: String?
    /// the sound here was stopped by a call, a film or headphones coming out: only here, until it is played again
    @ObservationIgnored private(set) var away = false
    /// how far off this device was when last looked at, in ms
    @ObservationIgnored private(set) var off: Double?
    @ObservationIgnored private var noted = 0.0
    @ObservationIgnored private var slipped = 0.0
    @ObservationIgnored private var slips = 0
    /// what the play button shows: whether it plays for everybody, not what this device's player does while the next song gets ready
    private(set) var plays: Bool? { didSet { if plays != oldValue { DebugLog.log("together", "button: \(plays.map { $0 ? "pause" : "play" } ?? "its own")") } } }
    /// what was last started at its moment here (not come to by itself from the song before)
    @ObservationIgnored private var begun = ""
    /// how much later the sound comes out than the phone knows (a speaker's own delay), in ms
    private var delay: Double { UserDefaults.standard.double(forKey: "togetherDelay") }

    /// the song is to be opened anew (a better copy of it is there): at its place
    func again() {
        guard on, let l = line, let i = PlayerModel.shared.queue.firstIndex(where: { $0.tk == place(l).key }) else { return }
        starting?.cancel(); starting = nil
        applying = true; PlayerModel.shared.go(to: i, at: place(l).pos / 1000); applying = false
        step()
    }

    /// this device is the host by now: the one that made the invitation or, while that one is lost, the one that stands in for it
    var host: Bool {
        guard on, let d = room?.devices else { return leads }
        return d.contains { $0.lead == true } ? d.contains { $0.lead == true && $0.you == true } : leads
    }
    /// the host's sound was stopped by something else, and with it everybody's: when that was
    @ObservationIgnored private var stoppedAll: Double?

    /// The sound here was stopped by a call, another app, a film or headphones coming out. The host's stops it for everybody, anyone else's only here.
    func stopHere() {
        guard on, !applying else { return }
        if host, !away, line.map({ place($0).playing }) == true {
            stoppedAll = ServerClock.host()
            DebugLog.log("together", "stopped here, as the host: for everybody")
            // (the app may be put to sleep as soon as it is silent: not before this is said)
            let app = UIApplication.shared
            var id = UIBackgroundTaskIdentifier.invalid
            id = app.beginBackgroundTask { app.endBackgroundTask(id); id = .invalid }
            if press("pause"), let d = doing { Task { await d.value; app.endBackgroundTask(id); id = .invalid } } else { app.endBackgroundTask(id) }
        }
        away = true; plays = nil; starting?.cancel(); PlayerModel.shared.cancelStart()
    }
    /// True: it goes on along with the others.
    func goOn() -> Bool { guard on, !applying else { return false }; let was = away; away = false
        // (stopped for everybody by this device: on again for everybody, unless somebody has done that already)
        if let t = stoppedAll { stoppedAll = nil; if line?.playing != true || ServerClock.host() - t < 2000 { return press("play") } }
        step()
        return was || line?.playing == true
    }

    private func set(_ l: Line?) {
        guard l != line || l == nil else { return }
        let was = line
        line = l
        if let l, !away { if plays != l.playing { plays = l.playing } } else if plays != nil { plays = nil }
        // everybody is somewhere else now: a mix that went with it, or that nobody had time for, is offered anew from there
        var moved = false
        if var x = was, let l { x.mix = l.mix; moved = x != l }
        if moved { refused = []; offered = nil }
        if was?.mix != l?.mix { mixChanged(was?.mix, l?.mix, moved) } else if moved, l?.mix == nil { PlayerModel.shared.needPrep() }
        // (only the mix is new, not where everybody is: nothing is set anew)
        if was != nil, l != nil, !moved { return }
        hold = 0
        starting?.cancel(); starting = nil
        PlayerModel.shared.cancelStart()
        step()
    }

    /// Which song it is by now, and where in it (ms): songs follow each other without a word from the server.
    private func place(_ l: Line, at t: Double? = nil) -> (key: String, pos: Double, playing: Bool) {
        guard l.playing, let t = t ?? ServerClock.shared.now else { return (l.key, l.position, l.playing) }
        var key = l.key, pos = l.position + max(0, t - l.at), len = l.length, n = 0
        let mix = l.mix.flatMap { $0.on && l.repeat != "one" ? $0 : nil }
        if let m = mix, m.from == key { len = m.out + m.length }
        while len > 0, pos >= len, n < 1000 {
            n += 1; pos -= len
            if let m = mix, m.from == key { pos += m.in }
            if l.repeat == "one" { continue }
            guard let i = base.firstIndex(of: key) else { break }
            if i + 1 < base.count { key = base[i + 1] } else if l.repeat == "all" { key = base[0] } else { return (base[0], 0, false) }
            len = mix.flatMap { $0.from == key ? $0.out + $0.length : nil } ?? lengths[key] ?? 0
        }
        return (key, pos, true)
    }

    // MARK: songs that run into one another, on every device at the same moment

    /// the mixes played here, by their clip: a mix goes on being what plays until the song after it
    @ObservationIgnored private var rode: [String: Mixed] = [:]
    /// not offered again for the same songs and devices: somebody couldn't
    @ObservationIgnored private var refused: Set<String> = []
    @ObservationIgnored private var answered: Set<String> = []
    @ObservationIgnored private var offered: String?
    @ObservationIgnored private var offerAfter = 0.0
    /// songs are mixed here: one switch for everybody, where the server has it, else the host's own
    var mixing: Bool { room?.mixing ?? Settings.shared.crossfade }
    /// this device's DJ button does something
    var mayMix: Bool { on && (host || room?.mixing != nil && (room?.owner == true || room?.may == "control")) }
    /// The DJ button.
    func switchMixing() {
        guard let m = room?.mixing else { Settings.shared.crossfade.toggle(); return }
        room?.mixing = !m
        if !m { refused = []; offerAfter = 0 }
        _ = press("mixing", ["on": !m])
        PlayerModel.shared.needPrep()
    }
    /// this device is the one whose DJ button counts
    var mixes: Bool { host }
    private func pairKey(_ a: String, _ b: String) -> String { ([a, b] + (room?.devices ?? []).map(\.id).sorted()).joined(separator: "|") }
    /// a mix is wanted from `a` to `b`: this device may offer it, or one was offered
    func wantsMix(_ a: Item, _ b: Item) -> Bool {
        guard on, !away, let x = a.tk, let y = b.tk else { return false }
        if let m = line?.mix, m.from == x, m.to == y { return true }
        return mixes && mixing && !refused.contains(pairKey(x, y))
    }
    func agreed(_ clip: String) -> Bool { on && line?.mix.map { $0.on && $0.clip == clip } == true }
    /// The DJ button was switched off: the mix that was offered is taken back.
    func djChanged() { if mixes, !mixing, line?.mix != nil { offered = nil; Task { _ = try? await send("/Mix", "DELETE") } } }

    /// This device has the mix ready to play (or, `clip` nil, can't): said to the server, which waits for all of them.
    func ready(_ a: Item, _ b: Item, _ clip: String?, out: Double = .infinity) {
        // (their keys in the queue as it is now: the mix may have been begun before anybody listened along)
        let q = PlayerModel.shared.queue, i = PlayerModel.shared.index
        guard on, q.indices.contains(i + 1), q[i].id == a.id, q[i + 1].id == b.id, let x = q[i].tk, let y = q[i + 1].tk else { return }
        if let m = line?.mix, m.from == x, m.to == y {
            guard !answered.contains(m.id) else { return }
            answered.insert(m.id)
            let yes = clip == m.clip
            DebugLog.log("together", "mix \(yes ? "ready here" : clip == nil ? "not possible here" : "is another clip here")")
            Task {
                do { let a = try await send("/Mix/Ready", "POST", ["id": m.id, "ready": yes]); if let v = a.rev, v > room?.rev ?? 0 { await look() } }
                catch { if (error as? ApiError)?.status == nil { answered.remove(m.id) } else { await look() } }
            }
            return
        }
        guard let clip, mixes, mixing else { return }
        let pair = pairKey(x, y)
        // (while the mix before is still under way the song before counts: this one is offered once its own first song does, see step)
        guard offered != pair, !refused.contains(pair), ServerClock.host() > offerAfter, let l = line, case let e = place(l), e.key == x, out * 1000 - e.pos > 8000 else { return } // (sooner than that the others can't have it in time)
        offered = pair
        Task {
            do {
                let a = try await send("/Mix", "PUT", ["from": x, "to": y, "clip": clip])
                DebugLog.log("together", "mix offered")
                if let m = a.room?.timeline?.mix { answered.insert(m.id) }
                if let r = a.room { take(r) }
            } catch {
                DebugLog.log("together", "mix not taken: \((error as? ApiError)?.message ?? "no connection")")
                offered = nil; offerAfter = ServerClock.host() + 3000
                // (changed meanwhile, or no answer: tried again, see step)
                let why = (error as? ApiError)?.message, status = (error as? ApiError)?.status ?? 0
                if why == "changed" || why == "late" || why == "off" || status == 0 || status >= 500 { return }
                if why == "other_clip" { PlayerModel.shared.forgetMix(true) }
                refused.insert(pair); PlayerModel.shared.needPrep()
            }
        }
    }
    private func mixChanged(_ was: Mixed?, _ m: Mixed?, _ moved: Bool) {
        if let m, m.on { rode[m.clip] = m }
        if let m, was?.on != m.on || was?.id != m.id { DebugLog.log("together", m.on ? "mix: everybody has it" : "mix: waiting for everybody") }
        if let was, m == nil, let l = line, l.key == was.from { DebugLog.log("together", "mix: dropped\(moved ? ", moved" : "")"); offered = nil; if !moved { refused.insert(pairKey(was.from, was.to)) } }
        PlayerModel.shared.needPrep()
    }

    /// Where that is in what plays here (ms): in a mix that is its own time, not a song's. Nil: something else plays.
    private func spot(_ e: (key: String, pos: Double, playing: Bool)) -> Double? {
        let p = PlayerModel.shared
        if let clip = p.rides {
            if let m = rode[clip] {
                if e.key == m.from, e.pos >= m.out - 60 { return max(0, e.pos - m.out) }
                if e.key == m.to, e.pos >= m.in { return m.length + e.pos - m.in }
            } else if p.current?.tk == e.key { return p.within(e.pos / 1000) * 1000 }
            return nil
        }
        return p.current?.tk == e.key ? e.pos : nil
    }

    #if DEBUG
    var said: String {
        let p = PlayerModel.shared
        guard on, let l = line, let zero = ServerClock.shared.offset else { return on ? "in, no line" : "out" }
        let x = p.exact, e = place(l, at: ServerClock.host() + zero)
        return "\(p.current?.title ?? "-") \(p.current?.tk == e.key ? "same" : "other") \(e.playing ? "playing" : "still") should \(Int(e.pos)) " + (x.map { String(format: "off %.1f\(p.rides != nil ? " in a mix" : "")", $0 * 1000 - (spot(e) ?? e.pos)) } ?? "silent") + "\(starting != nil ? " starting" : "")\(l.loading == true ? " loading" : "") rate \(p.speed) queue \(p.queue.count)"
    }
    #endif

    @ObservationIgnored private var silent: Double?
    @ObservationIgnored private var toldSlow = -1e9
    /// This device can't keep up (its song isn't there yet, or its connection is slow): it is told so itself, now and then, and nobody else is.
    private func watchSlow(_ waits: Bool, _ now: Double) {
        if !waits { silent = nil } else if silent == nil { silent = now }
        let late = silent.map { now - $0 > 3000 } ?? false
        guard late || ServerClock.shared.slow, now - toldSlow > 120_000, !Front.away else { return }
        toldSlow = now
        DebugLog.log("together", late ? "slow: the song isn't in" : "slow: answers take long")
        Toast.shared.say(late ? "Your connection is slow. Still loading the song" : "Your connection is slow. This phone may be a little off", "wifi.exclamationmark", "Slow connection")
    }

    private func step() {
        guard on, !away, let l = line, let zero = ServerClock.shared.offset, editing == nil else { return }
        let p = PlayerModel.shared, now = ServerClock.host()
        guard p.video == nil else { return }
        let e = place(l)
        if plays != e.playing { plays = e.playing }
        watchSlow(e.playing && l.at - zero < now && l.loading != true && p.exact == nil && starting == nil, now)
        p.followRepeat(l.repeat ?? "none")
        // (in the middle of a mix that isn't played here, as for a device that came later: silent until the next song, and in with it)
        if let m = l.mix, m.on, e.key == m.from, e.pos >= m.out, p.rides != m.clip, !p.mixBegins(m.clip) {
            if p.current?.tk == m.from, p.isPlaying, e.playing { return }
            guard let i = p.queue.firstIndex(where: { $0.tk == m.to }) else { return }
            if p.current?.tk != m.to { applying = true; p.go(to: i, at: m.in / 1000); applying = false }
            guard e.playing, starting == nil, p.canStart else { return }
            let begins = now + m.out + m.length - e.pos
            starting = Task {
                let ok = await p.start(from: begins) { h in let x = self.place(l, at: h + zero); return ((x.key == m.to ? x.pos : m.in) + self.delay) / 1000 }
                if !Task.isCancelled { self.starting = nil; if ok { self.begun = m.to; DebugLog.log("together", "in after the mix") } }
            }
            return
        }
        if mixes, l.mix?.from != e.key { p.offerMix() } // (one that has been played stays in the timeline for a while)
        if p.adrift || spot(e) == nil {
            // (the change from one song to the next: the player makes it by itself, a moment before or after)
            if !p.adrift, p.isPlaying, e.playing, let c = p.current?.tk, let i = base.firstIndex(of: c) {
                if e.key != l.key, i + 1 < base.count, base[i + 1] == e.key, e.pos < 1500 { return }
                if i > 0, base[i - 1] == e.key, let was = lengths[e.key], was - e.pos < 1500 { return }
            }
            guard let i = p.queue.firstIndex(where: { $0.tk == e.key }) else { return }
            starting?.cancel(); starting = nil
            applying = true; p.go(to: i, at: e.pos / 1000); applying = false
        }
        guard e.playing else {
            starting?.cancel(); starting = nil
            applying = true; p.rest(at: (spot(e) ?? e.pos) / 1000); applying = false
            return
        }
        if l.loading == true, readied != l.key + "\(l.at)", p.canStart {
            readied = l.key + "\(l.at)"
            Task { _ = try? await send("/Ready", "POST", ["key": l.key]) }
        }
        if starting != nil { return }
        let ahead = l.at - zero - now
        // (it plays already, and is on its way to be there at that moment: only what is counted from is new, and nothing is set anew)
        if ahead > 0, !holding, !p.adrift, let x = p.exact, let s = spot((l.key, l.position, true)), abs(x * 1000 - (s - ahead + delay)) < 20 { return }
        if ahead <= 0, !holding, let x = p.exact {
            // (looked at just now, against where it should be just now)
            let at = place(l, at: ServerClock.host() + zero), d = x * 1000 - ((spot(at) ?? at.pos) + delay)
            off = d
            if now - noted > 5000 || abs(d) >= 25 && now - noted > 900 { noted = now; DebugLog.log("together", String(format: "off %.0f ms, %@", d, p.rides != nil ? "in a mix" : p.fromFile ? "saved" : "stream")); DebugLog.flush() }
            if abs(d) < 20 { slips = 0; return }
            // a little off, as after the change to the next song: moved there at once, with no gap. (Playing faster or slower until it fits
            // did the opposite: each change of the speed is itself a jump of a tenth of a second)
            if now - slipped < 900 || p.arming { return }
            if abs(d) < 1500, slips < 3 {
                slips += 1; slipped = now
                DebugLog.log("together", String(format: "moved by %.0f ms", -d))
                p.slip { h in let x = self.place(l, at: h + zero); return ((self.spot(x) ?? x.pos) + self.delay) / 1000 }
                return
            }
            slips = 0
            DebugLog.log("together", String(format: "off by %.0f ms: set again", d))
        }
        guard p.canStart, !holding else { return } // (still on its way: with the next look)
        let key = e.key
        starting = Task {
            let ok = await p.start(from: max(now, l.at - zero)) { h in
                let x = self.place(l, at: h + zero)
                return ((self.spot(x) ?? (x.key == key ? x.pos : 0)) + self.delay) / 1000
            }
            if !Task.isCancelled { self.starting = nil; if ok { self.begun = key; DebugLog.log("together", "started \(p.fromFile ? "saved" : "stream")") } }
        }
    }
}

/// Who or what waits for the host's OK, at the top over everything, like a notification: answered there, looked at (a tap) or put away (a swipe up).
struct InviteNote: View {
    @State private var inv = Invite.shared
    @State private var pull: CGFloat = 0
    var body: some View {
        VStack {
            if let (n, more) = inv.note {
                HStack(spacing: 12) {
                    HStack(spacing: 12) {
                        if let r = n.ask { Pic_(r.picture, radius: 10).frame(width: 48, height: 48) }
                        else { Sym("person.2.fill", 18).foregroundStyle(Color.pink).frame(width: 48, height: 48).background(Color.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 10, style: .continuous)) }
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 8) {
                                Text(n.title).font(.q(16)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(1)
                                if more > 0 { Text("+\(more)").font(.q(12)).foregroundStyle(Color.bg).padding(.horizontal, 7).frame(height: 19).background(Color.pink, in: Capsule()).fixedSize() }
                            }
                            Text(n.sub).font(.q(13)).foregroundStyle(Color.midText).lineLimit(1)
                        }.frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .contentShape(Rectangle()).onTapGesture { inv.show() }
                    .accessibilityElement(children: .ignore).accessibilityLabel(n.text + (more > 0 ? ", and \(more) more" : "")).accessibilityAddTraits(.isButton)
                    YesNo(what: n.ask.map { "Add \($0.title)" } ?? "Let \(n.title) in") { yes in
                        if let r = n.ask { inv.answer(r, yes) } else if let g = n.guest { inv.guest(g, yes) }
                    }
                }
                .id(n.id).transition(.opacity)
                .padding(.leading, 12).padding(.trailing, 14).frame(minHeight: 72).background(Color(hex: 0x232327), in: RoundedRectangle(cornerRadius: 24, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(Color.white.opacity(0.1), lineWidth: 0.5)).shadow(color: .black.opacity(0.45), radius: 16, y: 6)
                // (measured on the screen: the banner itself moves with the finger, and by its own measure the finger would stand still)
                .highPriorityGesture(DragGesture(minimumDistance: 6, coordinateSpace: .global).onChanged { pull = min(0, $0.translation.height) }.onEnded { d in
                    DebugLog.log("invite", "banner pulled \(Int(d.translation.height))")
                    if d.translation.height < -14 || d.predictedEndTranslation.height < -40 { inv.seen() }
                    withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { pull = 0 }
                })
                .offset(y: pull).padding(.horizontal, 10).frame(maxWidth: 480)
                .transition(.move(edge: .top).combined(with: .opacity))
            }
            Spacer(minLength: 0)
        }
        .padding(.top, 4)
        .animation(.spring(response: 0.4, dampingFraction: 0.8), value: inv.note.map { "\($0.0.id)\($0.more)" })
    }
}

private struct YesNo: View {
    let what: String
    let answer: (Bool) -> Void
    var body: some View {
        HStack(spacing: 6) {
            ForEach([false, true], id: \.self) { yes in
                Button { answer(yes) } label: {
                    Sym(yes ? "checkmark" : "xmark", 15).foregroundStyle(yes ? Color.black : Color.midText).frame(width: 40, height: 36).background(yes ? Color.white : Color.white.opacity(0.09), in: Capsule()).frame(minHeight: 44)
                }.buttonStyle(PressStyle()).accessibilityLabel(yes ? what : "No")
            }
        }
    }
}

/// A picture a phone's camera reads: the link with the code of the moment in it.
private struct QR: View {
    let text: String
    var body: some View {
        let f = CIFilter.qrCodeGenerator()
        let _ = f.message = Data(text.utf8), _ = f.correctionLevel = "M"
        if let o = f.outputImage, let c = CIContext().createCGImage(o, from: o.extent) {
            Image(decorative: c, scale: 1).interpolation(.none).resizable().scaledToFit()
        }
    }
}

struct InviteSheet: View {
    @State private var inv = Invite.shared
    @State private var hours = 4
    @State private var rotate = 20.0
    @State private var approval = "none"
    @State private var playback = "none"
    private static let approvals = [Option(value: "none", label: "None"), .init(value: "external", label: "Not in library"), .init(value: "all", label: "All")]
    private static let playbacks = [Option(value: "none", label: "Off"), .init(value: "vote", label: "By vote"), .init(value: "control", label: "On")]
    private static let asAll = Option(value: "default", label: "Same as everyone")
    /// the guest whose permissions are shown
    @State private var opened: String?
    @State private var settings = false
    @AppStorage("inviteEmpty") private var empty = true
    @State private var busy = false
    @State private var stopping = false
    /// only as tall as what is in it (past the screen's height it scrolls)
    @State private var head: CGFloat = 80
    @State private var tall: CGFloat = 480
    private static var most: CGFloat { (UIApplication.shared.connectedScenes.first { $0 is UIWindowScene } as? UIWindowScene).map { $0.screen.bounds.height * 0.86 } ?? 700 }
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
                HStack(alignment: inv.live == nil ? .center : .top) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(inv.live == nil ? "Create Invitation" : "Invitation").font(.q(22)).foregroundStyle(Color.pink).accessibilityAddTraits(.isHeader)
                        if inv.live != nil { Text(until).font(.q(14)).foregroundStyle(Color.dimText) }
                    }
                    Spacer()
                    Button { dismiss() } label: {
                        Sym("xmark", 15).foregroundStyle(Color.midText).frame(width: 34, height: 34).background(Color.surfaceHi, in: Circle()).contentShape(Rectangle().inset(by: -8))
                    }.buttonStyle(PressStyle()).accessibilityLabel("Close")
                }
                .padding(.horizontal, 36).padding(.top, 24).padding(.bottom, 14)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { head = $0 }
        ScrollViewReader { page in
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if let f = inv.failed { Text(f).font(.q(14)).foregroundStyle(Color.danger).padding(.horizontal, 16).padding(.bottom, 16) }
                if let l = inv.live { going(l) } else { setup }
            }
            .padding(.horizontal, 20).padding(.top, 6).padding(.bottom, 4)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { if opened == nil, !settings { tall = $0 } }
        }
        .scrollIndicators(.hidden).scrollBounceBehavior(.basedOnSize)
        // what opens is brought into view (at the bottom of the screen it opened unseen)
        .onChange(of: [opened, settings ? "settings" : nil]) { was, now in
            guard let id = now[0] != was[0] ? now[0] : now[1] != was[1] ? now[1] : nil else { return }
            Task { try? await Task.sleep(for: .milliseconds(280)); withAnimation(.smooth(duration: 0.3)) { page.scrollTo("end " + id) } }
        }
        }
        }
        // (what opens scrolls inside: the page keeps its size. Close to the screen's height iOS makes a sheet wider, and everything in it bigger)
        .presentationDetents([.height(min(head + tall, Self.most))]).presentationDragIndicator(.visible).presentationBackground(Color(hex: 0x121214))
        .task { await inv.look() }
    }

    private var until: String { inv.left(inv.live?.ends).map { "Ends at \(Date(timeIntervalSinceNow: $0).formatted(date: .omitted, time: .shortened))" } ?? "" }

    @ViewBuilder private var setup: some View {
        SGroup {
            SelectRow(label: "Ends after", options: [1, 2, 4, 8, 12].map { .init(value: $0, label: $0 == 1 ? "1 hour" : "\($0) hours") }, value: $hours)
            StepperRow(label: "New code every", value: $rotate, min: 5, max: 30, step: 5) { "\(Int($0)) min" }
        }
        SGroup {
            SelectRow(label: "Approve songs", options: Self.approvals, value: $approval)
            SelectRow(label: "Skip and pause", options: Self.playbacks, value: $playback)
            ToggleRow(label: "Start with an empty queue", value: $empty)
        }
        big("Start inviting", Color.pink) { busy = true; await inv.start(hours: hours, rotate: Int(rotate), approval: approval, playback: playback, empty: empty); busy = false }.opacity(busy ? 0.5 : 1).disabled(busy)
    }

    @ViewBuilder private func going(_ l: Invite.Live) -> some View {
        VStack(spacing: 14) {
            QR(text: l.url + "&c=" + l.code).padding(14).frame(width: 240, height: 240).background(.white, in: RoundedRectangle(cornerRadius: 24, style: .continuous)).accessibilityLabel("QR code of the invitation")
            HStack(spacing: 7) {
                ForEach(Array(l.code.enumerated()), id: \.offset) { _, c in
                    Text(String(c)).font(.q(28)).foregroundStyle(.white).contentTransition(.opacity).frame(maxWidth: 46, minHeight: 56).background(Color.surfaceHi, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }
            .accessibilityElement(children: .ignore).accessibilityLabel("Code " + l.code.map(String.init).joined(separator: " "))
            TimelineView(.periodic(from: .now, by: 1)) { t in
                let s = max(0, Int((inv.left(l.codeEnds) ?? 0) + Date().timeIntervalSince(t.date)))
                Text(String(format: "New code in %d:%02d", s / 60, s % 60)).font(.q(14)).monospacedDigit().foregroundStyle(Color.dimText)
                    .onChange(of: s) { _, s in if s == 0 { inv.nudge() } }
            }
            if (inv.left(l.paused) ?? 0) > 0 { Text("Too many wrong codes: nobody new can join for a minute").font(.q(14)).foregroundStyle(Color.pink).multilineTextAlignment(.center) }
            if let u = URL(string: l.url) {
                ShareLink(item: u) { Text("Send the link").font(.q(16)).foregroundStyle(.black).frame(maxWidth: .infinity, minHeight: 48).background(Color.white, in: Capsule()) }.buttonStyle(PressStyle())
            }
        }
        .frame(maxWidth: .infinity).padding(.bottom, 28)
        if l.here != true { Text("Made on another device: songs go to the queue there. You can still answer here.").font(.q(14)).foregroundStyle(Color.dimText).padding(.horizontal, 16).padding(.bottom, 20) }
        let asks = inv.asks, inside = l.guests.filter(\.inside)
        if !asks.isEmpty {
            head("Requests")
            SGroup {
                ForEach(asks) { r in
                    HStack(spacing: 12) {
                        Pic_(r.picture, radius: 6).frame(width: 44, height: 44)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(r.title).font(.q(16)).foregroundStyle(Color(hex: 0xececec)).lineLimit(1)
                            Text([r.artist, r.name].compactMap { $0 }.joined(separator: " · ")).font(.q(13)).foregroundStyle(Color.dimText).lineLimit(1)
                            if r.external == true { Text("Not in your library").font(.q(12)).foregroundStyle(Color.pink) }
                        }.frame(maxWidth: .infinity, alignment: .leading)
                        YesNo(what: "Add \(r.title)") { inv.answer(r, $0) }
                    }.padding(.horizontal, 14).padding(.vertical, 8)
                }
            }
        }
        if !inside.isEmpty { head("Guests"); SGroup { ForEach(inside) { g in
            person(g)
            if opened == g.id {
                SelectRow(label: "Approve songs", options: [Self.asAll] + Self.approvals, value: Binding(get: { g.approval ?? "default" }, set: { inv.allow(g, "approval", $0) }), follows: Self.approvals.first { $0.value == l.mode }?.label)
                SelectRow(label: "Skip and pause", options: [Self.asAll] + Self.playbacks, value: Binding(get: { g.playback ?? "default" }, set: { inv.allow(g, "playback", $0) }), follows: Self.playbacks.first { $0.value == l.playback ?? "none" }?.label)
                Button { withAnimation(.smooth(duration: 0.25)) { opened = nil }; inv.guest(g, false) } label: { SRow(label: "") { EmptyView() }.overlay(alignment: .leading) { Text("Remove \(g.name)").font(.q(16)).foregroundStyle(Color.danger).lineLimit(1).padding(.horizontal, 16) }.contentShape(Rectangle()) }.buttonStyle(.plain).accessibilityLabel("Remove \(g.name)")
            }
        } } }
        if let g = inside.last { Color.clear.frame(height: 1).id("end " + g.id) } // (the last guest's rows: only those can open below the screen's edge by much)
        SGroup {
            Button { withAnimation(.smooth(duration: 0.25)) { settings.toggle() } } label: { SRow(label: "Settings for everyone") { arrow(settings) }.contentShape(Rectangle()) }
                .buttonStyle(.plain).accessibilityLabel("Settings for everyone").accessibilityValue(settings ? "Shown" : "Hidden")
            if settings {
            SelectRow(label: "Approve songs", options: Self.approvals.filter { l.approval != nil || $0.value != "all" }, value: Binding(get: { l.mode }, set: { inv.change(l.approval != nil ? ["approval": $0] : ["askSongs": $0 != "none"]) }))
            if let p = l.playback { SelectRow(label: "Skip and pause", options: Self.playbacks, value: Binding(get: { p }, set: { inv.change(["playback": $0]) })) }
            StepperRow(label: "New code every", value: Binding(get: { Double(l.rotate) }, set: { inv.change(["rotate": Int($0)]) }), min: 5, max: 30, step: 5) { "\(Int($0)) min" }
            }
        }
        big("Stop inviting", Color.danger) { stopping = true }
            .confirmationDialog("Stop inviting?", isPresented: $stopping, titleVisibility: .visible) { Button("Stop inviting", role: .destructive) { Task { await inv.stop() } } } message: { Text("The link stops working and every guest is out. Songs already in the queue stay.") }
        Color.clear.frame(height: 1).id("end settings")
    }

    private func arrow(_ open: Bool) -> some View { Sym("chevron.down", 12).foregroundStyle(Color.dimText).rotationEffect(.degrees(open ? 180 : 0)) }

    private func head(_ t: String) -> some View {
        Text(t).font(.q(20)).foregroundStyle(.white).padding(.leading, 16).padding(.bottom, 12).accessibilityAddTraits(.isHeader)
    }

    private func person(_ g: Invite.Guest) -> some View {
        HStack(spacing: 12) {
            let who = HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(g.name).font(.q(16)).foregroundStyle(Color(hex: 0xececec)).lineLimit(1)
                    Text(g.account == true ? "Signed in" : "No account").font(.q(13)).foregroundStyle(g.account == true ? Color.pink : Color.dimText)
                }
                if g.inside {
                    Spacer(minLength: 8)
                    if let n = g.added, n > 0 { Text(n == 1 ? "1 song" : "\(n) songs").font(.q(14)).foregroundStyle(Color.dimText).fixedSize() }
                    arrow(opened == g.id)
                }
            }.frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
            if g.inside {
                Button { withAnimation(.smooth(duration: 0.25)) { opened = opened == g.id ? nil : g.id } } label: { who }.buttonStyle(.plain)
                    .accessibilityLabel("\(g.name)'s permissions").accessibilityValue(opened == g.id ? "Shown" : "Hidden")
            } else { who; YesNo(what: "Let \(g.name) in") { inv.guest(g, $0) } }
        }.padding(.horizontal, 16).padding(.vertical, 4).frame(minHeight: 52)
    }

    private func big(_ t: String, _ c: Color, _ f: @escaping () async -> Void) -> some View {
        Button { Task { await f() } } label: { Text(t).font(.q(16)).foregroundStyle(c).frame(maxWidth: .infinity, minHeight: 48).background(Color.surfaceHi, in: Capsule()) }.buttonStyle(PressStyle())
    }
}

/// Joining somebody's invitation: the camera for its QR code, or the code typed. Either way straight in.
struct JoinSheet: View {
    @State private var tog = Together.shared
    @State private var code = ""
    @FocusState private var typing: Bool
    /// the boxes for the code, in place of the camera
    @State private var manual = false
    @State private var tall: CGFloat = 560
    @State private var camera = AVCaptureDevice.authorizationStatus(for: .video)
    /// the code last read: a picture held before the camera is read many times a second
    @State private var seen: (code: [String: String], at: Date)?
    @Environment(\.dismiss) private var dismiss
    /// the camera is waiting for a code
    private var asks: Bool { if case .typing = tog.stage { return !manual }; return false }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("Join Invitation").font(.q(22)).foregroundStyle(Color.pink).accessibilityAddTraits(.isHeader)
                Spacer()
                Button { dismiss() } label: {
                    Sym("xmark", 15).foregroundStyle(Color.midText).frame(width: 34, height: 34).background(Color.surfaceHi, in: Circle()).contentShape(Rectangle().inset(by: -8))
                }.buttonStyle(PressStyle()).accessibilityLabel("Close")
            }
            .padding(.horizontal, 16).padding(.bottom, 20)
            VStack(spacing: 16) {
                switch tog.stage {
                case .found(let name, let own):
                    who(own ? "Your other device" : name, "Listen together")
                    big("Join", .black, .white) { tog.join() }
                case .waiting(let name):
                    who(name.isEmpty ? "Your other device" : name, "Connecting")
                    big("Cancel", Color.danger, Color.surfaceHi) { tog.cancel(); code = "" }
                default:
                    if manual {
                        tiles.padding(.vertical, 8)
                        big("Scan QR Code", .white, Color.surfaceHi) { typing = false; manual = false; code = ""; tog.typing() }
                    } else {
                        finder
                        big("Manual Code", .white, Color.surfaceHi) { tog.typing(); manual = true; DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) { typing = true } }
                    }
                    if tog.other != nil { big("Join Your Other Device", .black, .white) { tog.joinOther() } }
                }
                if let f = tog.failed { Text(f).font(.q(14)).foregroundStyle(Color.danger).multilineTextAlignment(.center).frame(maxWidth: .infinity) }
            }
        }
        .padding(.horizontal, 20).padding(.top, 24).padding(.bottom, 20)
        .fixedSize(horizontal: false, vertical: true)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { tall = $0 }
        .frame(maxHeight: .infinity, alignment: .top)
        .presentationDetents([.height(tall)]).presentationDragIndicator(.visible).presentationBackground(Color(hex: 0x121214))
        .animation(.easeInOut(duration: 0.2), value: manual)
        // (not while an invitation's link is looked up: it needs no camera)
        .task(id: asks) {
            guard asks, (try? await Task.sleep(for: .milliseconds(200))) != nil else { return }
            if camera == .notDetermined, AVCaptureDevice.default(for: .video) != nil { _ = await AVCaptureDevice.requestAccess(for: .video); camera = AVCaptureDevice.authorizationStatus(for: .video) }
        }
        .task { await tog.askDigits() }
        .onChange(of: tog.failed) { _, f in if f != nil, !code.isEmpty { code = ""; typing = true } }
    }

    /// what the camera sees, with a frame to hold the code in
    @ViewBuilder private var finder: some View {
        if camera == .denied || camera == .restricted {
            Button { if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) } } label: {
                VStack(spacing: 10) { Image(systemName: "camera").font(.system(size: 28)); Text("Allow camera").font(.q(16)) }.foregroundStyle(Color.pink)
                    .frame(maxWidth: .infinity).frame(height: 150).background(Color.surfaceHi, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
            }.buttonStyle(PressStyle())
        } else {
            ZStack {
                Color.surfaceHi
                if camera == .authorized { QRCamera(on: tog.stage == .typing) { read($0) } }
                RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(.white.opacity(0.9), style: StrokeStyle(lineWidth: 3, lineCap: .round)).frame(width: 190, height: 190)
                    .mask { Corners() }
            }
            .frame(height: 290).clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
            .accessibilityElement(children: .ignore).accessibilityLabel("Camera. Point it at the invitation's QR code")
        }
    }
    private func read(_ text: String) {
        guard tog.stage == .typing, let c = Together.scanned(text), seen.map({ $0.code != c || Date().timeIntervalSince($0.at) > 4 }) ?? true else { return }
        seen = (c, Date())
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        tog.join(with: c)
    }

    /// (seen as it is written, not with onChange: that one skips changes that come quickly after each other.
    /// Kept as typed too: a field rewritten under the keyboard loses the letters that follow)
    private func typed(_ c: String) {
        guard c != code else { return }
        let t = clean(c)
        code = c.count > size ? t : c
        if t.count == size { typing = false; tog.join(code: t) } else if !t.isEmpty { tog.typing() }
    }
    /// what of the text typed is a code
    private var letters: String { clean(code) }
    private var size: Int { tog.digits > 0 ? tog.digits : 6 }
    private func clean(_ c: String) -> String { String(c.uppercased().filter { $0.isASCII && ($0.isNumber || tog.digits == 0 && $0.isLetter) }.prefix(size)) }
    private var tiles: some View {
        ZStack {
            TextField("", text: Binding(get: { code }, set: { typed($0) })).focused($typing).textInputAutocapitalization(.characters).autocorrectionDisabled().keyboardType(tog.digits > 0 ? .numberPad : .asciiCapable).textContentType(.oneTimeCode)
                .foregroundStyle(.clear).tint(.clear).frame(height: 56).accessibilityLabel("Manual Code")
            HStack(spacing: 7) {
                ForEach(0..<size, id: \.self) { i in
                    let c = i < letters.count ? String(Array(letters)[i]) : ""
                    Text(c).font(.q(28)).foregroundStyle(.white).frame(maxWidth: 46, minHeight: 56).background(Color.surfaceHi, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .overlay { if typing, i == letters.count { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Color.pink, lineWidth: 1.5) } }
                }
            }
            .opacity(tog.stage == .looking ? 0.5 : 1).allowsHitTesting(false).accessibilityHidden(true)
        }
        .contentShape(Rectangle()).onTapGesture { typing = true }
    }
    private func who(_ name: String, _ sub: String) -> some View {
        VStack(spacing: 4) {
            Sym("person.2.fill", 26).foregroundStyle(Color.pink).frame(width: 64, height: 64).background(Color.surfaceHi, in: Circle()).padding(.bottom, 8)
            Text(name).font(.q(22)).foregroundStyle(.white).lineLimit(1)
            Text(sub).font(.q(15)).foregroundStyle(Color.dimText)
        }.frame(maxWidth: .infinity)
    }
    private func big(_ t: String, _ c: Color, _ back: Color, _ f: @escaping () -> Void) -> some View {
        Button(action: f) { Text(t).font(.q(16)).foregroundStyle(c).lineLimit(1).padding(.horizontal, 16).frame(maxWidth: .infinity, minHeight: 48).background(back, in: Capsule()) }.buttonStyle(PressStyle())
    }
}

/// only the corners of what it covers
private struct Corners: View {
    var body: some View {
        VStack { row; Spacer(minLength: 0); row }.frame(width: 200, height: 200)
    }
    private var row: some View { HStack { Rectangle().frame(width: 52, height: 52); Spacer(minLength: 0); Rectangle().frame(width: 52, height: 52) } }
}

/// The back camera, reading QR codes. Nothing of what it sees is kept. The music plays on.
private struct QRCamera: UIViewRepresentable {
    let on: Bool
    let read: (String) -> Void

    final class Face: UIView, AVCaptureMetadataOutputObjectsDelegate {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        nonisolated(unsafe) let session = AVCaptureSession()
        private let queue = DispatchQueue(label: "qr")
        var read: ((String) -> Void)?
        func begin() {
            let l = layer as? AVCaptureVideoPreviewLayer
            l?.session = session; l?.videoGravity = .resizeAspectFill
            session.automaticallyConfiguresApplicationAudioSession = false
            guard let d = AVCaptureDevice.default(for: .video), let i = try? AVCaptureDeviceInput(device: d), session.canAddInput(i) else { return }
            session.addInput(i)
            let o = AVCaptureMetadataOutput()
            guard session.canAddOutput(o) else { return }
            session.addOutput(o)
            o.setMetadataObjectsDelegate(self, queue: .main)
            if o.availableMetadataObjectTypes.contains(.qr) { o.metadataObjectTypes = [.qr] }
            queue.async { [session] in session.startRunning() }
        }
        func end() { read = nil; queue.async { [session] in session.stopRunning() } }
        nonisolated func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
            let texts = objects.compactMap { ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }
            MainActor.assumeIsolated { for t in texts { read?(t) } }
        }
    }
    func makeUIView(context: Context) -> Face { let f = Face(); f.read = read; f.begin(); return f }
    func updateUIView(_ f: Face, context: Context) { f.read = on ? read : nil }
    static func dismantleUIView(_ f: Face, coordinator: ()) { f.end() }
}
