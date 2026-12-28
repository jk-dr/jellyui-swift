import SwiftUI

// MARK: - App

@main
struct JellyUIApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @State private var session = Session.shared
    @State private var player = PlayerModel.shared
    @Environment(\.scenePhase) private var scenePhase

    init() {
        DebugLog.start()
        Front.start()
        StreamTee.sweep()
        Disk.trim() // keep the saved answers and pictures within their limits
    }

    var body: some Scene {
        WindowGroup {
            Group {
                if session.isSignedIn { RootView() } else { LoginView() }
            }
            .environment(session)
            .environment(player)
            .onChange(of: session.isSignedIn) { _, on in if on { LiveSocket.shared.start() } else { PlayerModel.shared.stop(); LiveSocket.shared.stop() } }
            // places watched in downloads with no connection go to the server when the app comes back
            .onChange(of: scenePhase) { _, p in
                if p == .active && session.isSignedIn { Invite.shared.nudge(); Task { await VideoDownloads.shared.sync() }; Task { await LyricsStore.shared.syncSaved() }; PlayerModel.shared.fixFileNames(); LiveSocket.shared.start() }
                if p == .background, !Together.shared.on, !Invite.shared.hosting { LiveSocket.shared.stop() } // (listening together goes on in a pocket: what the others press is heard there too)
            }
            .task { if session.isSignedIn { LiveSocket.shared.start() } }
            .transaction { if Front.away { $0.animation = nil; $0.disablesAnimations = true } } // (out of sight nothing moves to its place)
            .preferredColorScheme(.dark)
            .tint(Color.pink)
            .background(Color.bg.ignoresSafeArea())
            #if DEBUG
            .task { await Tour.signIn() }
            #endif
        }
    }
}

// MARK: - Login

struct LoginView: View {
    @Environment(Session.self) private var session
    @State private var step = Session.shared.server.isEmpty ? 0 : 1
    @State private var address = Session.shared.server
    @State private var serverName = ""
    @State private var user = ""
    @State private var pw = ""
    @State private var error = ""
    @State private var busy = false
    @State private var fails = 0
    @FocusState private var focus: Field?
    enum Field { case address, user, pw }

    @State private var showPw = false
    /// shown on the sign-in button itself after a wrong password, then fades back to "Sign in"
    @State private var btnMsg: String?
    @State private var shakes: CGFloat = 0
    @State private var cooling = false

    var body: some View {
        ZStack {
            Color.bg.ignoresSafeArea()
            // a soft pink glow behind the card, like the web's backdrop
            RadialGradient(colors: [Color.pink.opacity(0.10), .clear], center: .top, startRadius: 0, endRadius: 520)
                .ignoresSafeArea()
            GeometryReader { geo in
            ScrollViewReader { sv in
            ScrollView {
                VStack(spacing: 0) {
                    HStack(alignment: .center, spacing: 10) {
                        logo
                        Text("Monarth").font(.lato(24)).foregroundStyle(Color.pink)
                        Spacer()
                    }
                    .padding(.leading, 10).padding(.top, 10).padding(.bottom, 22)
                    if step == 0 {
                        Text("Enter the address of your server").font(.q(15)).foregroundStyle(Color.dimText)
                            .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 4).padding(.bottom, 12)
                        field("192.168.1.10:8096 or media.example.com", $address, icon: "server.rack", f: .address)
                            .keyboardType(.URL).textContentType(.URL).submitLabel(.go).onSubmit { Task { await connect() } }
                        errorText
                        Btn(label: busy ? "Connecting…" : "Continue", kind: .primary, busy: busy) { Task { await connect() } }
                            .frame(maxWidth: .infinity)
                    } else {
                        HStack(spacing: 8) {
                            Sym("server.rack", 12).foregroundStyle(Color.dimText)
                            Text(serverName.isEmpty ? Session.shared.server : serverName).font(.q(14)).foregroundStyle(Color.pink)
                                .lineLimit(1)
                            Rectangle().fill(Color.white.opacity(0.12)).frame(width: 1, height: 14)
                            Button { step = 0; error = ""; showPw = false } label: {
                                Sym("xmark", 11).foregroundStyle(Color.dimText)
                                    .frame(width: 22, height: 22).contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Change server")
                        }
                        .padding(.leading, 12).padding(.trailing, 6).padding(.vertical, 4)
                        .background(Color.surfaceHi, in: Capsule())
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.bottom, 16)
                        VStack(spacing: 12) {
                            field("Username", $user, icon: "person", f: .user)
                                .textContentType(.username).submitLabel(.next).onSubmit { focus = .pw }
                            field("Password", $pw, icon: "lock", secure: !showPw, f: .pw, trailing: AnyView(eye))
                                .textContentType(.password).submitLabel(.go).onSubmit { Task { await signIn() } }
                        }
                        errorText
                        Btn(label: btnMsg ?? (busy ? "Signing in…" : "Sign in"), kind: btnMsg == nil ? .primary : .danger, busy: busy) {
                            Task { await signIn() }
                        }
                        .frame(maxWidth: .infinity)
                        .modifier(Shake(amount: shakes))
                        .allowsHitTesting(!cooling)
                    }
                }
                // concentric corners: card radius = field radius (25, a 50pt capsule) + padding (16),
                // and the 14pt gap to the screen edge keeps it inside the phone's ~55pt corner
                .padding(16)
                .background(Color(hex: 0x121214), in: RoundedRectangle(cornerRadius: 41, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 41, style: .continuous).stroke(Color.white.opacity(0.05)))
                .padding(.horizontal, 14).frame(maxWidth: 460)
                .id("card")
                // the visible height (it shrinks while the keyboard is up), so the card sits centred above the keyboard
                .frame(maxWidth: .infinity, minHeight: geo.size.height, alignment: .center)
                .animation(.easeOut(duration: 0.2), value: step)
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: focus) { _, f in
                guard f != nil else { return }
                withAnimation(.easeOut(duration: 0.25)) { sv.scrollTo("card", anchor: .bottom) }
            }
            }
            }
        }
        .task { if step == 1, let n = try? await Api.probe(Session.shared.server) { serverName = n } }
    }

    @ViewBuilder private var logo: some View {
        if let img = UIImage(contentsOfFile: Bundle.main.path(forResource: "logo", ofType: "png") ?? "") {
            Image(uiImage: img).resizable().scaledToFit().frame(width: 30, height: 30)
                .shadow(color: Color.pink.opacity(0.25), radius: 10)
        }
    }

    /// show / hide the password; focus stays in the field
    private var eye: some View {
        Button {
            showPw.toggle()
            DispatchQueue.main.async { focus = .pw }
        } label: {
            Sym(showPw ? "eye.slash" : "eye", 16)
                .foregroundStyle(Color.dimText).frame(width: 40, height: 40).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(showPw ? "Hide password" : "Show password")
    }

    private var errorText: some View {
        Text(error).font(.q(14)).foregroundStyle(Color.danger).multilineTextAlignment(.center)
            .frame(minHeight: 20).padding(.vertical, 10)
    }

    private func field(_ placeholder: String, _ text: Binding<String>, icon: String, secure: Bool = false, f: Field, trailing: AnyView? = nil) -> some View {
        HStack(spacing: 10) {
            Sym(icon, 15)
                .foregroundStyle(focus == f ? Color.pink : Color.dimText).frame(width: 20)
            Group {
                if secure { SecureField("", text: text, prompt: Text(placeholder).foregroundStyle(Color(hex: 0x6f6262))) }
                else { TextField("", text: text, prompt: Text(placeholder).foregroundStyle(Color(hex: 0x6f6262))) }
            }
            .focused($focus, equals: f)
            // typed names and passwords use the system font: Questrial's j looks like an i
            .font(.system(size: 17)).foregroundStyle(Color.pink)
            .textInputAutocapitalization(.never).autocorrectionDisabled()
            .accessibilityLabel(placeholder)
            if let trailing { trailing }
        }
        .padding(.leading, 16).padding(.trailing, trailing == nil ? 16 : 4).frame(height: 50)
        .background(Color.surfaceHi, in: Capsule())
        .overlay(Capsule().stroke(focus == f ? Color.pink.opacity(0.45) : .clear, lineWidth: 1))
        .animation(.easeOut(duration: 0.15), value: focus)
    }

    private func connect() async {
        if busy { return }
        let tries = Session.candidates(address)
        guard !tries.isEmpty else { error = "Enter your server address"; return }
        busy = true; error = ""
        defer { busy = false }
        var first: Error?
        for (n, base) in tries.enumerated() {
            do {
                // https is tried briefly when http is still to come, so a server with no https is not a long wait
                let got = try await Api.locate(base, timeout: n + 1 < tries.count ? 6 : 15)
                serverName = got.name
                session.server = got.base
                address = got.base
                step = 1
                return
            } catch { if first == nil { first = error } }
        }
        self.error = first?.localizedDescription ?? "Can't reach that address."
    }

    private func signIn() async {
        if busy || cooling { return }
        let u = user.trimmingCharacters(in: .whitespaces)
        guard !u.isEmpty else { error = "Enter your username"; return }
        guard !pw.isEmpty else { error = "Enter your password"; return }
        busy = true; error = ""
        do {
            try await Api.login(base: session.server, name: u, pw: pw)
            busy = false
            Mem.clear()
            pw = ""
        } catch {
            busy = false
            pw = ""
            showPw = false
            fails += 1
            cooling = true
            let wrong = [400, 401, 403].contains((error as? ApiError)?.status ?? 0)
            if wrong {
                UINotificationFeedbackGenerator().notificationOccurred(.error)
                withAnimation(.easeOut(duration: 0.2)) { btnMsg = "Wrong credentials" }
                withAnimation(.linear(duration: 0.45)) { shakes += 1 }
            } else {
                self.error = error.localizedDescription
            }
            focus = .pw
            // each wrong try makes the next one wait a little longer, so guessing is slow
            try? await Task.sleep(nanoseconds: UInt64(max(1600, min(4000, 700 * fails))) * 1_000_000)
            withAnimation(.easeInOut(duration: 0.4)) { btnMsg = nil }
            cooling = false
        }
    }
}

/// a quick side-to-side shake (three wiggles each time `amount` goes up by one)
struct Shake: GeometryEffect {
    var amount: CGFloat
    var animatableData: CGFloat {
        get { amount }
        set { amount = newValue }
    }
    func effectValue(size: CGSize) -> ProjectionTransform {
        ProjectionTransform(CGAffineTransform(translationX: 8 * sin(amount * .pi * 6), y: 0))
    }
}
