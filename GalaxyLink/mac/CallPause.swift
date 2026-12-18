import AppKit
import CryptoKit

/// Each source that reported a call must confirm idle. Losing a route or the
/// hands-free connection is not evidence that the call ended.
struct CallWindow {
    enum Transition { case none, pause, resume, abandon }
    private var blockers = Set<Int>()
    private var started: TimeInterval?
    private var quiet: TimeInterval?
    private var missing: TimeInterval?
    var inCall: Bool { started != nil }
    // Apple-event replies can arrive after an idle or disconnected update.
    var canPause: Bool { inCall && !blockers.isEmpty && missing == nil }
    func canResume(phone: String?, handsFree: String?) -> Bool {
        let signals = [phone, handsFree].compactMap { $0 }
        return !inCall && !signals.isEmpty && signals.allSatisfy { $0 == "idle" }
    }
    mutating func sample(phone: String?, handsFree: String?, now: TimeInterval) -> Transition {
        let feeds = [phone, handsFree]
        let beginning = started == nil
        if beginning {
            guard feeds.contains("ringing") else { return .none }
            started = now
        }
        for (source, value) in feeds.enumerated() {
            guard let value else { continue }
            if value == "idle" { blockers.remove(source) }
            else { blockers.insert(source) }
        }
        let lost = blockers.contains { feeds[$0] == nil }
        missing = lost ? (missing ?? now) : nil
        if now - (started ?? now) > 14_400 || now - (missing ?? now) >= 60 {
            self = CallWindow()
            return .abandon
        }
        if !blockers.isEmpty || !feeds.contains("idle") {
            quiet = nil
            return beginning ? .pause : .none
        }
        // Bridge the gap between an incoming alert and the active-call state.
        if quiet == nil { quiet = now }
        guard now - (quiet ?? now) >= 2 else { return .none }
        self = CallWindow()
        return .resume
    }
}

/// A receipt is local to one running process and one call. No blind toggles.
struct PlaybackReceipt: Equatable {
    let fingerprint: Data
    let position: Double

    static func pause(playing: () -> Bool, snapshot: () -> PlaybackReceipt?,
                      pause: () -> Bool, paused: () -> Bool) -> PlaybackReceipt? {
        guard playing(), let before = snapshot(), playing(), pause(), paused(),
              let after = snapshot(), after.fingerprint == before.fingerprint,
              abs(after.position - before.position) <= 2 else { return nil }
        return after
    }

    func mayResume(paused: () -> Bool, snapshot: () -> PlaybackReceipt?) -> Bool {
        guard paused(), let current = snapshot(), current.fingerprint == fingerprint,
              abs(current.position - position) < 0.15 else { return false }
        return paused()
    }
}

/// Browser playback ownership lives in the specific page. Navigation, changing
/// the source, seeking or playing manually invalidates it. No page data returns.
enum BrowserPlayback {
    static func pause(_ nonce: UUID) -> String {
        """
        (() => {
          const tag = 'galaxy-link-\(nonce.uuidString)';
          let held = false;
          for (const media of document.querySelectorAll('audio,video')) {
            if (media.srcObject || media.paused || media.ended || media.muted ||
                media.volume === 0 || media.readyState < 2) continue;
            media.pause();
            if (!media.paused) continue;
            const at = media.currentTime;
            const abort = new AbortController();
            const timer = setTimeout(cancel, 14400000);
            function cancel() { clearTimeout(timer); abort.abort(); }
            for (const name of ['play','ended','emptied','loadstart','seeking','error','abort']) {
              media.addEventListener(name, cancel, {signal:abort.signal});
            }
            document.addEventListener(tag, () => {
              cancel();
              if (media.isConnected && media.paused && !media.ended && !media.srcObject &&
                  Math.abs(media.currentTime - at) < 0.15) media.play().catch(() => {});
            }, {signal:abort.signal});
            held = true;
          }
          return held ? 'paused' : 'idle';
        })()
        """
    }

    static func resume(_ nonce: UUID) -> String {
        "document.dispatchEvent(new Event('galaxy-link-\(nonce.uuidString)'))"
    }
}

/// Target running processes by PID, using the players' scripting dictionaries.
/// Never launch a player or ask for Automation permission during an incoming call.
private struct MacPlayer {
    typealias AE = NSAppleEventDescriptor
    enum Hold { case native(PlaybackReceipt), browser(UUID) }
    private let app: NSRunningApplication
    private let bundle: String
    private let browser: Bool

    static func open(includeBrowsers: Bool) -> [Self] {
        let native = ["com.apple.Music", "com.apple.TV", "com.spotify.client"]
        let web = ["com.apple.Safari", "com.google.Chrome", "com.brave.Browser", "com.microsoft.edgemac"]
        return (native + (includeBrowsers ? web : [])).compactMap { id in
            guard let app = NSRunningApplication.runningApplications(withBundleIdentifier: id)
                .first(where: { $0.isFinishedLaunching && !$0.isTerminated }) else { return nil }
            return Self(app: app, bundle: id, browser: web.contains(id))
        }
    }

    private var target: AE { AE(processIdentifier: app.processIdentifier) }

    func permitted(ask: Bool) -> Bool {
        guard !app.isTerminated else { return false }
        let address = target
        return AEDeterminePermissionToAutomateTarget(address.aeDesc, typeWildCard, typeWildCard, ask) == noErr
    }

    private func code(_ value: String) -> UInt32 {
        value.utf8.reduce(0) { ($0 << 8) | UInt32($1) }
    }

    private func specifier(_ kind: String, form: String, value: AE, within container: AE) -> AE? {
        let spec = AE.record()
        spec.setDescriptor(AE(typeCode: code(kind)), forKeyword: code("want"))
        spec.setDescriptor(AE(enumCode: code(form)), forKeyword: code("form"))
        spec.setDescriptor(value, forKeyword: code("seld"))
        spec.setDescriptor(container, forKeyword: code("from"))
        return spec.coerce(toDescriptorType: typeObjectSpecifier)
    }

    private func property(_ key: String, within container: AE = .null()) -> AE? {
        specifier("prop", form: "prop", value: AE(typeCode: code(key)), within: container)
    }

    private func send(_ suite: String, _ command: String, _ fields: [String: AE] = [:]) -> AE? {
        guard !app.isTerminated else { return nil }
        let event = AE(eventClass: code(suite), eventID: code(command), targetDescriptor: target,
                       returnID: AEReturnID(kAutoGenerateReturnID), transactionID: AETransactionID(kAnyTransactionID))
        for (key, field) in fields { event.setParam(field, forKeyword: code(key)) }
        let silent = NSAppleEventDescriptor.SendOptions(rawValue: UInt(kAEDoNotPromptForUserConsent))
        guard let reply = try? event.sendEvent(options: [.waitForReply, .neverInteract, .dontRecord, silent], timeout: 1),
              (reply.paramDescriptor(forKeyword: code("errn"))?.int32Value ?? 0) == 0 else { return nil }
        return reply
    }

    private func get(_ object: AE?) -> AE? {
        guard let object else { return nil }
        return send("core", "getd", ["----":object])?.paramDescriptor(forKeyword: code("----"))
    }

    private func snapshot() -> PlaybackReceipt? {
        let id = bundle == "com.spotify.client" ? "ID  " : "pPIS"
        guard let track = property("pTrk"), let key = get(property(id, within: track))?.stringValue,
              !key.isEmpty, key != "0000000000000000",
              let position = get(property("pPos"))?.coerce(toDescriptorType: typeIEEE64BitFloatingPoint)?.doubleValue,
              position.isFinite, position >= 0 else { return nil }
        return PlaybackReceipt(fingerprint: Data(SHA256.hash(data: Data(key.utf8))), position: position)
    }

    private func playing() -> Bool { get(property("pPlS"))?.enumCodeValue == code("kPSP") }
    private func paused() -> Bool { get(property("pPlS"))?.enumCodeValue == code("kPSp") }

    private func web(_ javascript: String) -> Bool {
        let safari = bundle == "com.apple.Safari"
        guard let front = specifier("cwin", form: "indx", value: AE(int32: 1), within: .null()),
              let tab = property(safari ? "cTab" : "acTa", within: front) else { return false }
        let script = AE(string: javascript)
        let reply = safari ? send("sfri", "dojs", ["----":script, "dcnm":tab])
                           : send("CrSu", "ExJa", ["----":tab, "JvSc":script])
        return reply?.paramDescriptor(forKeyword: code("----"))?.stringValue == "paused"
    }

    func pause(ifCurrent valid: () -> Bool) -> Hold? {
        if browser {
            let nonce = UUID()
            return valid() && web(BrowserPlayback.pause(nonce)) ? .browser(nonce) : nil
        }
        let receipt = PlaybackReceipt.pause(playing: playing, snapshot: snapshot,
                                            pause: { valid() && send("hook","Paus") != nil }, paused: paused)
        return receipt.map(Hold.native)
    }

    func resume(_ owned: Hold, ifCurrent valid: () -> Bool) {
        guard !app.isTerminated, permitted(ask: false) else { return }
        switch owned {
        case .browser(let id):
            if valid() { _ = web(BrowserPlayback.resume(id)) }
        case .native(let receipt):
            if receipt.mayResume(paused: paused, snapshot: snapshot), valid() {
                _ = send("hook","Play")
            }
        }
    }
}

final class CallPause: NSObject {
    private let prefs = UserDefaults.standard
    private let enabledKey = "PauseMacMediaOnCalls", webKey = "PauseBrowserMediaOnCalls"
    private var enabled: Bool { prefs.bool(forKey: enabledKey) }
    private var browsers: Bool { prefs.bool(forKey: webKey) }
    private let worker = DispatchQueue(label: "local.galaxylink.call-pause", qos: .userInitiated)
    private var window = CallWindow()
    private var phone: String?, handsFree: String?
    private var timer: Timer?
    private var generation = UUID()
    private var feedback = ""
    private var stopped = false
    private var sleeping = false, inactive = false
    // Only the serial Apple-events worker reads and writes receipts.
    private var held: [(MacPlayer, MacPlayer.Hold)] = []
    var changed: (() -> Void)?
    var status: [String: Any] { ["callPauseEnabled":enabled, "callPauseWatching":window.inCall] }

    override init() {
        super.init()
        for name in [NSWorkspace.willSleepNotification, NSWorkspace.didWakeNotification,
                     NSWorkspace.sessionDidResignActiveNotification, NSWorkspace.sessionDidBecomeActiveNotification] {
            NSWorkspace.shared.notificationCenter.addObserver(self, selector: #selector(workspace(_:)),
                                                              name: name, object: nil)
        }
    }

    @objc private func workspace(_ notification: Notification) {
        switch notification.name {
        case NSWorkspace.willSleepNotification: sleeping = true
        case NSWorkspace.didWakeNotification: sleeping = false
        case NSWorkspace.sessionDidResignActiveNotification: inactive = true
        case NSWorkspace.sessionDidBecomeActiveNotification: inactive = false
        default: return
        }
        abandon()
    }

    func observe(phone: String?, handsFree: String?) {
        guard !stopped, !sleeping, !inactive, enabled else { return }
        self.phone = phone
        self.handsFree = handsFree
        let now = ProcessInfo.processInfo.systemUptime
        switch window.sample(phone: phone, handsFree: handsFree, now: now) {
        case .none: return
        case .abandon: abandon()
        case .pause:
            generation = UUID()
            feedback = ""
            let id = generation
            let players = MacPlayer.open(includeBrowsers: browsers)
            let tick = Timer(timeInterval: 0.5, repeats: true) { [weak self] _ in
                guard let self else { return }
                self.observe(phone: self.phone, handsFree: self.handsFree)
            }
            timer = tick
            RunLoop.main.add(tick, forMode: .common)
            worker.async {
                self.held.removeAll()
                var denied = false
                let active = { DispatchQueue.main.sync {
                    self.generation == id && self.window.canPause && ProcessInfo.processInfo.systemUptime - now < 5
                } }
                for player in players where active() {
                    guard player.permitted(ask: false) else { denied = true; continue }
                    if let pause = player.pause(ifCurrent: active) { self.held.append((player, pause)) }
                }
                if denied { self.report("Allow Automation for open players", id: id) }
            }
        case .resume:
            let id = generation
            timer?.invalidate()
            timer = nil
            worker.async {
                defer { self.held.removeAll() }
                let valid = { DispatchQueue.main.sync {
                    self.generation == id && self.window.canResume(phone: self.phone, handsFree: self.handsFree)
                        && ProcessInfo.processInfo.systemUptime - now < 6
                } }
                for (player, receipt) in self.held where valid() {
                    player.resume(receipt, ifCurrent: valid)
                }
            }
        }
    }

    private func abandon() {
        timer?.invalidate()
        timer = nil
        generation = UUID()
        window = CallWindow()
        worker.async { self.held.removeAll() }
    }

    func stop() {
        stopped = true
        NSWorkspace.shared.notificationCenter.removeObserver(self)
        abandon()
    }

    private func report(_ text: String, id: UUID) {
        DispatchQueue.main.async {
            guard self.generation == id else { return }
            self.feedback = text
            self.changed?()
        }
    }

    @objc private func toggle() {
        if enabled { abandon(); prefs.set(false, forKey: enabledKey) }
        else { prefs.set(true, forKey: enabledKey); authorize() }
        changed?()
    }

    @objc private func toggleWeb() {
        abandon()
        prefs.set(!browsers, forKey: webKey)
        if browsers { authorize() }
        changed?()
    }

    @objc private func authorize() {
        let players = MacPlayer.open(includeBrowsers: browsers)
        let id = generation
        feedback = players.isEmpty ? "Open a supported player to allow access" : "Checking Automation permissions…"
        changed?()
        worker.async {
            var allowed = 0
            for player in players {
                guard DispatchQueue.main.sync(execute: { self.enabled && self.generation == id }) else { return }
                if player.permitted(ask: true) { allowed += 1 }
            }
            if !players.isEmpty {
                self.report(allowed == players.count ? "Automation allowed for open players" :
                            "Check Privacy & Security → Automation", id: id)
            }
        }
    }

    func appendMenu(to menu: NSMenu) {
        let parent = menu.addItem(withTitle: "Automatic Audio Pause", action: nil, keyEquivalent: "")
        parent.subtitle = enabled ? "On" : "Off"
        parent.isEnabled = true
        let options = NSMenu(title: parent.title)
        options.autoenablesItems = false
        parent.submenu = options
        func row(_ title: String, _ action: Selector, _ checked: Bool, _ hint: String) {
            let item = options.addItem(withTitle: title, action: action, keyEquivalent: "")
            item.target = self
            item.state = checked ? .on : .off
            item.subtitle = hint
        }
        row("Pause During Incoming Calls", #selector(toggle), enabled, "Music, TV and Spotify")
        guard enabled else { return }
        row("Include Browser Media", #selector(toggleWeb), browsers, "Active tabs with JavaScript automation permission")
        row("Allow Open Players…", #selector(authorize), false, feedback)
    }
}
