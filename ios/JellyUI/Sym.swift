import SwiftUI

// Monarth's own icons (design/icons/icons.py writes them into Assets.xcassets/Icons): one line, 2 of 24 wide, with round ends and soft
// corners, the same on Android and the web. The app asks for them by the names of Apple's symbols; one with no drawing of ours stays Apple's.

private let ours: [String: String] = [
    "xmark": "close", "checkmark": "check", "plus": "plus", "minus": "minus", "chevron.down": "chevronDown", "chevron.compact.down": "chevronDown",
    "chevron.up": "chevronUp", "chevron.right": "chevronRight", "chevron.up.chevron.down": "unfold", "arrow.down": "arrowDown",
    "arrow.up.arrow.down": "sort", "arrow.left.and.right": "slide", "arrow.uturn.backward": "undo", "arrow.clockwise": "refresh",
    "arrow.up.left.and.arrow.down.right": "expand", "rectangle.landscape.rotate": "rotate",
    "magnifyingglass": "search", "ellipsis": "more", "slider.horizontal.3": "sliders", "list.bullet": "list", "square.and.arrow.up": "share",
    "house": "homeLine", "house.fill": "home", "books.vertical.fill": "libraries", "gearshape.fill": "settings",
    "checkmark.circle": "checkCircle", "checkmark.circle.fill": "checkCircleFill", "xmark.circle": "xCircle", "xmark.circle.fill": "xCircleFill",
    "plus.circle.fill": "plusCircleFill", "minus.circle": "minusCircle", "stop.circle": "stopCircle", "info.circle": "info", "info": "info",
    "play.circle": "playCircle", "nosign": "block", "clock": "clock", "clock.fill": "clock", "exclamationmark.triangle": "warning", "hourglass": "hourglass",
    "wifi.slash": "wifiOff", "heart": "heartLine", "heart.fill": "heart", "heart.slash": "heartOff", "hand.thumbsdown": "thumbDown",
    "bell": "bellLine", "bell.fill": "bell", "bell.slash": "bellOff", "bookmark": "bookmarkLine", "bookmark.fill": "bookmark", "sparkles": "sparkles",
    "arrow.down.to.line": "download", "arrow.down.circle": "downloadCircle", "arrow.down.circle.fill": "downloadCircleFill",
    "server.rack": "server", "internaldrive.fill": "storage", "person": "person", "person.fill": "person", "person.2": "people", "person.2.fill": "people",
    "music.mic": "person", "lock": "lock", "lock.fill": "lock", "lock.open": "unlock", "eye": "eye", "eye.slash": "eyeOff", "pencil": "edit", "highlighter": "edit",
    "trash": "trash", "trash.fill": "trash", "hand.tap": "touch", "calendar": "calendar", "doc.text.fill": "doc", "gauge.with.needle": "speed",
    "sun.max": "sun", "sun.max.fill": "sun", "sun.min": "sunLow", "sun.min.fill": "sunLow",
    "textformat.size": "textSize", "textformat.size.larger": "textUp", "textformat.size.smaller": "textDown",
    "film": "film", "tv": "tv", "4k.tv": "quality", "antenna.radiowaves.left.and.right": "liveTv", "video": "video", "play.rectangle": "shows",
    "play.rectangle.on.rectangle": "episodes", "rectangle.stack": "episodes", "square.stack": "album", "square.stack.fill": "similar",
    "captions.bubble": "subtitles", "captions.bubble.fill": "subtitlesFill", "pip.enter": "pip", "photo": "photo", "photo.fill": "photo",
    "photo.on.rectangle": "photos", "folder": "folder", "folder.fill": "folder", "book": "book", "book.fill": "book", "book.closed": "book",
    "play": "play", "play.fill": "play", "pause": "pause", "pause.fill": "pause", "stop.fill": "stop", "forward.fill": "forward",
    "backward.end.fill": "skipPrev", "forward.end.fill": "skipNext", "shuffle": "shuffle", "music.note": "music", "music.note.tv": "musicVideo",
    "music.note.list": "playlist", "music.quarternote.3": "lyrics", "mix": "mix", "wave": "wave", "wave.low": "waveLow", "text.badge.plus": "queueAdd", "text.insert": "playNext",
    "dot.radiowaves.left.and.right": "radio", "speaker.wave.2.fill": "volume",
]

extension Image {
    /// our drawing for one of Apple's symbol names (tinted like a symbol); a screen reader hears it in plain words
    init(sym: String) {
        if let n = ours[sym] { self.init("ic." + n, label: Text(n.replacing(/[A-Z]/) { " " + $0.output.lowercased() })) } else { self.init(systemName: sym) }
    }
}
extension UIImage {
    static func sym(_ name: String, _ size: CGFloat = 24) -> UIImage? {
        guard let n = ours[name], let i = UIImage(named: "ic." + n) else { return UIImage(systemName: name) }
        return UIGraphicsImageRenderer(size: CGSize(width: size, height: size)).image { _ in i.withTintColor(.black).draw(in: CGRect(x: 0, y: 0, width: size, height: size)) }.withRenderingMode(.alwaysTemplate)
    }
}

/// An icon as large as Apple's symbol of that name is at this font size.
struct Sym: View {
    let name: String
    let size: CGFloat
    init(_ name: String, _ size: CGFloat = 17) { self.name = name; self.size = size }
    var body: some View {
        if ours[name] != nil { Image(sym: name).resizable().scaledToFit().frame(width: size * 1.35, height: size * 1.35) }
        else { Image(systemName: name).font(.system(size: size, weight: .semibold)) }
    }
}

extension Label where Title == Text, Icon == Image {
    init(_ title: String, sym: String) { self.init { Text(title) } icon: { Image(sym: sym) } }
}
extension Button where Label == SwiftUI.Label<Text, Image> {
    init(_ title: String, sym: String, role: ButtonRole? = nil, action: @escaping () -> Void) { self.init(role: role, action: action) { SwiftUI.Label(title, sym: sym) } }
}
