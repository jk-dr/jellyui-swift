# Porting Monarth from iPhone to Android

The iPhone app is in `ios/JellyUI` (SwiftUI). This is the same app in Kotlin and Compose: same pages, layout, sizes, colours, fonts,
words, animations and behaviour, taken from the Swift source itself (its comments say why things are as they are: keep those
decisions). Where something is Apple's own, use what Android has for it.

## The base (read these first)
| File | What it holds |
|---|---|
| `Core.kt` | `Session`, `Item` and the other models, `Api` (`get`, `request`, `saved`, `items`…), `attempt {}` (Swift's `try?`), loose JSON (`parseJson(b)["key"].str`), `Pic` (picture addresses) |
| `Plugin.kt` | the server plugin's calls and models |
| `Disk.kt`, `Prefs.kt`, `Settings.kt` | saved answers and pictures, `Mem`, `Prefs` (UserDefaults, same keys), `Pref` (a followed setting) |
| `Net.kt` | `Net.online`, `Net.metered`, `Net.onBack`, `Front` (app on screen or not) |
| `Kit.kt` | colours (`Pink`, `Bg`, `hex(0x...)`), fonts (`q(15, color)`, `lato(24)`), `Txt`, `Icon` (the app's glyphs), `Sym` (Material rounded icons for SF Symbols), `Modifier.tap`, `Btn`, `ActionRow`, `Menu`, `H2`, `HRow`, cards, `LoadGate`, `Skeleton`, `Confirm.ask`, `MarqueeText`, `savedEdge`, `offline` |
| `Pictures.kt` | `Pic_` and `ImageStore` |
| `Glass.kt` | `Modifier.glass(shape, tint)`: Liquid Glass. Something that has to be blurred has `Modifier.hazeSource(state)` |
| `Nav.kt`, `Shell.kt` | routes, `Nav`, tabs, header, `Page { item {} }` (a lazy scrolling page), pages that grow out of a tile (`ZoomBox`) |
| `Wide.kt` | tablets, unfolded phones, split screens: `LocalWide` (compact, medium, expanded), `LocalFold`, `pageWidth()`, `Modifier.limited`, `Panes`, `KeepPlace`. A phone (compact) must look the same with or without it |
| `Offline.kt` | `Local`, `KeptPlaylists`, `ReportOutbox` |

Swift singletons (`X.shared`) are Kotlin `object`s; `@Observable` values are Compose snapshot state. `App.main {}` / `App.io {}` run work that outlives a page.

## Rules
- Keep names and signatures of what other files use (each placeholder file lists them). Adding is fine; tell the lead about a change.
- Change only your own files. If a shared file (`Core`, `Kit`, `Shell`…) needs a fix, make it small and say so in your report.
- New libraries, permissions, services: add them yourself (`libs.versions.toml`, `app/build.gradle.kts`, `AndroidManifest.xml`), one line each, only what is needed.
- Smooth on a mid-range phone: read fast-changing values (position, scroll, drags) in draw or `graphicsLayer` lambdas, not in composition; give lazy rows keys and content types; no work on the main thread; endless animations stop when `LocalStill.current`.
- Android 12 (API 31) is the oldest version: check newer calls, with something that works on 12.
- Every tappable thing has a label for screen readers and is at least about 40 dp.
- Wording is the iPhone app's, except where it names Apple things.
- Comments are short and plain, saying why, in the style of the Swift files.
- This repository is public: no server addresses, names, tokens or private details, in code, comments or tests.

## Testing
There is no Android emulator on the development Mac. Compile there; run on GitHub (`ci/README.md`): write tests in `ci/tests/*.sh`
against the pretend server (`mock/server.py`, which has its accounts, ids and switches at the top). Plain logic can be checked on
the Mac with JVM unit tests in `app/src/test`.
