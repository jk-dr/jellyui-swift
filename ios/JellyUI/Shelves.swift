import SwiftUI

/// One category of a library ("Comedy", "Top Rated"): a row on the library's page and, opened, a page of its own.
struct Shelf: Identifiable {
    let id: String
    let title: String
    let items: [Item]

    /// the whole library, by name: the page behind "Everything A to Z"
    static let all = "all"
    /// how many of a category its row shows (all of them are on its page)
    static let row = 20
    /// a category with fewer than this is not worth a row
    private static let least = 4

    static var today: Int { Int(Date().timeIntervalSince1970 / 86400) }

    private static func mix(_ s: String) -> UInt64 {
        var h: UInt64 = 0xcbf29ce484222325
        for c in s.utf8 { h = (h ^ UInt64(c)) &* 0x100000001b3 }
        h ^= h >> 32
        return h &* 0x9e3779b97f4a7c15
    }

    /// The library sorted into categories, made on the phone from each title's genres, score, year and length. A category's titles
    /// come in a different order each `day`, so the same few are not always in front; within a day the order stays.
    static func sort(_ lib: [Item], movies: Bool, day: Int) -> [Shelf] {
        func daily(_ l: [Item]) -> [Item] { l.map { (mix("\(day)\($0.id)"), $0) }.sorted { $0.0 < $1.0 }.map { $0.1 } }
        var out: [Shelf] = []
        func add(_ id: String, _ title: String, _ l: [Item]) { if l.count >= least && l.count < lib.count { out.append(Shelf(id: id, title: title, items: l)) } }
        add("new", movies ? "Not Watched Yet" : "Not Started Yet", daily(lib.filter {
            $0.userData?.played != true && ($0.userData?.playbackPositionTicks ?? 0) == 0 && ($0.userData?.playedPercentage ?? 0) == 0
        }))
        add("top", "Top Rated", lib.filter { ($0.communityRating ?? 0) >= 7.5 }.sorted { ($0.communityRating ?? 0) > ($1.communityRating ?? 0) })
        var by: [String: [Item]] = [:]
        for it in lib { for g in Set(it.genres ?? []) where !g.trimmingCharacters(in: .whitespaces).isEmpty && g != "TV Movie" { by[g, default: []].append(it) } }
        // (a genre every title has is still a category)
        for (g, l) in by.filter({ $0.value.count >= least }).sorted(by: { $0.value.count != $1.value.count ? $0.value.count > $1.value.count : $0.key < $1.key }) {
            out.append(Shelf(id: "g:" + g, title: g, items: daily(l)))
        }
        if movies { add("short", "Under 90 Minutes", daily(lib.filter { $0.seconds > 0 && $0.seconds < 90 * 60 })) }
        add("old", "Classics", daily(lib.filter { ($0.productionYear ?? 9999) < 2000 }))
        return out
    }
}

/// A category's name over its row: opens all of it.
struct ShelfHead: View {
    let text: String
    let tap: () -> Void
    var body: some View {
        Button(action: tap) {
            HStack(spacing: 4) {
                Text(text).font(.q(20)).lineLimit(1).shadow(color: .black, radius: 4, y: 1)
                Sym("chevron.right", 14).opacity(0.7)
            }
            .foregroundStyle(Color.pink).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
        .accessibilityLabel("All of \(text)")
        .padding(.horizontal, 28).padding(.top, 34)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Under the categories: the way to every title.
struct EverythingButton: View {
    let count: Int
    let tap: () -> Void
    var body: some View {
        Button(action: tap) {
            HStack(spacing: 12) {
                Text("Everything A to Z").font(.q(17)).foregroundStyle(Color.pink)
                Spacer(minLength: 0)
                Text("\(count)").font(.q(15)).foregroundStyle(Color.dimText)
                Sym("chevron.right", 13).foregroundStyle(Color.pink.opacity(0.7))
            }
            .padding(.horizontal, 18).frame(height: 56)
            .background(Color.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(PressStyle())
        .padding(.horizontal, 28).padding(.top, 34)
    }
}
