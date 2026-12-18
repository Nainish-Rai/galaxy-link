import AppKit

/// Only authenticated BLE can arm. Hands-free is an additional reason to wait.
/// A canceled, failed or completed attempt requires a new period of proximity.
struct ProximityState {
    enum Phase: Equatable {
        case waiting, present(TimeInterval), armed, absent(TimeInterval), warning(TimeInterval)
    }
    static let warningSeconds = 20.0
    private(set) var phase: Phase = .waiting
    private var last: TimeInterval?
    var counting: Bool {
        switch phase { case .absent, .warning: return true; default: return false }
    }
    mutating func sample(at now: TimeInterval, eligible: Bool, nearby: Bool, handsFree: Bool,
                         active: Bool, warningVisible: Bool) -> Bool {
        defer { last = now }
        // A stalled run loop must never skip a warning or fire an overdue lock.
        if !eligible || (last.map { now - $0 > 5 || now < $0 } ?? false) { phase = .waiting }
        guard eligible else { return false }
        switch phase {
        case .waiting:
            if nearby { phase = .present(now) }
        case .present(let since):
            if !nearby { phase = .waiting }
            else if now - since >= 30 { phase = .armed }
        case .armed:
            if !nearby && !handsFree { phase = .absent(now) }
        case .absent(let since):
            if nearby || handsFree { phase = .armed }
            else if active { phase = .waiting }
            else if now - since >= 30 { phase = .warning(now + Self.warningSeconds) }
        case .warning(let deadline):
            if nearby || handsFree { phase = .armed }
            else if active || !warningVisible { phase = .waiting }
            else if now >= deadline {
                phase = .waiting
                return true
            }
        }
        return false
    }
}

/// Main thread only. Turning this on is a local choice, never a remote command.
final class ProximityLock: NSObject {
    private let key = "GalaxyProximityLock"
    private let prefs = UserDefaults.standard
    private var enabled: Bool { prefs.bool(forKey: key) }
    private var state = ProximityState()
    private var nearby = false, radioReady = false, handsFree = false
    private var sleeping = false, screensAsleep = false, inactive = false
    private var timer: Timer?
    private var panel: NSPanel?
    private var counter: NSTextField?
    private var stopped = false
    private var feedback = ""
    var changed: (() -> Void)?
    var status: [String: Any] {
        ["proximityLockEnabled": enabled, "proximityLockArmed": state.phase == .armed,
         "proximityLockPending": state.counting]
    }

    override init() {
        super.init()
        let center = NSWorkspace.shared.notificationCenter
        for name in [NSWorkspace.willSleepNotification, NSWorkspace.didWakeNotification,
                     NSWorkspace.screensDidSleepNotification, NSWorkspace.screensDidWakeNotification,
                     NSWorkspace.sessionDidResignActiveNotification, NSWorkspace.sessionDidBecomeActiveNotification] {
            center.addObserver(self, selector: #selector(workspace(_:)), name: name, object: nil)
        }
    }

    @objc private func workspace(_ notification: Notification) {
        switch notification.name {
        case NSWorkspace.willSleepNotification: sleeping = true
        case NSWorkspace.didWakeNotification: sleeping = false
        case NSWorkspace.screensDidSleepNotification: screensAsleep = true
        case NSWorkspace.screensDidWakeNotification: screensAsleep = false
        case NSWorkspace.sessionDidResignActiveNotification: inactive = true
        case NSWorkspace.sessionDidBecomeActiveNotification: inactive = false
        default: return
        }
        reset()
        changed?()
    }

    func stop() {
        stopped = true
        NSWorkspace.shared.notificationCenter.removeObserver(self)
        reset()
    }

    func reset() {
        timer?.invalidate()
        timer = nil
        state = ProximityState()
        hideWarning()
    }

    func observe(nearby: Bool, radioReady: Bool, handsFreeConnected: Bool) {
        self.nearby = nearby
        self.radioReady = radioReady
        handsFree = handsFreeConnected
        guard !stopped, enabled, radioReady, !inactive, !sleeping, !screensAsleep else {
            if timer != nil { reset() }
            return
        }
        if timer == nil {
            let tick = Timer(timeInterval: 1, repeats: true) { [weak self] _ in self?.tick() }
            timer = tick
            RunLoop.main.add(tick, forMode: .common)
        }
        tick()
    }

    private static func recentActivity() -> Bool {
        let input: [CGEventType] = [.keyDown, .flagsChanged, .leftMouseDown, .rightMouseDown, .mouseMoved,
                                    .leftMouseDragged, .rightMouseDragged, .otherMouseDown, .scrollWheel]
        return input.contains {
            CGEventSource.secondsSinceLastEventType(.combinedSessionState, eventType: $0) < 2.5
        }
    }

    private func tick() {
        let old = state.phase
        let allowed = CGPreflightPostEventAccess()
        let now = ProcessInfo.processInfo.systemUptime
        let fire = state.sample(at: now, eligible: allowed && radioReady && enabled && !stopped &&
                                !inactive && !sleeping && !screensAsleep, nearby: nearby, handsFree: handsFree,
                                active: state.counting && Self.recentActivity(), warningVisible: panel?.isVisible == true)
        if case .warning(let deadline) = state.phase {
            showWarning(seconds: max(1, Int(ceil(deadline - now))))
        } else { hideWarning() }
        if fire {
            feedback = lockScreen() ? "Lock shortcut sent" : "Couldn’t request a screen lock"
        } else if state.phase == .armed { feedback = "" }
        if old != state.phase { changed?() }
    }

    private func lockScreen() -> Bool {
        let modifiers: CGEventFlags = [.maskShift, .maskControl, .maskAlternate, .maskCommand, .maskSecondaryFn]
        guard enabled, !stopped, radioReady, !nearby, !handsFree, CGPreflightPostEventAccess(),
              !Self.recentActivity(), CGEventSource.flagsState(.combinedSessionState).intersection(modifiers).isEmpty,
              let session = CGSessionCopyCurrentDictionary() as? [String: Any],
              session[kCGSessionOnConsoleKey] as? Bool == true,
              session[kCGSessionLoginDoneKey] as? Bool == true,
              let source = CGEventSource(stateID: .privateState),
              let down = CGEvent(keyboardEventSource: source, virtualKey: 0x0C, keyDown: true),
              let up = CGEvent(keyboardEventSource: source, virtualKey: 0x0C, keyDown: false) else { return false }
        // macOS Lock Screen (Control-Command-Q). Never send an unlock action.
        for event in [down, up] {
            event.flags = [.maskControl, .maskCommand]
            event.post(tap: .cghidEventTap)
        }
        return true
    }

    private func hideWarning() {
        panel?.orderOut(nil)
        panel = nil
        counter = nil
    }

    private func showWarning(seconds: Int) {
        if panel == nil, let screen = NSScreen.main {
            let area = screen.visibleFrame
            let frame = NSRect(x: area.maxX - 366, y: area.maxY - 144, width: 350, height: 128)
            let box = NSPanel(contentRect: frame, styleMask: [.borderless, .nonactivatingPanel],
                              backing: .buffered, defer: false)
            box.level = .floating
            box.hasShadow = true
            box.hidesOnDeactivate = false
            box.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .transient]
            box.isOpaque = false
            box.backgroundColor = .clear
            let view = NSVisualEffectView(frame: NSRect(origin: .zero, size: frame.size))
            view.material = .popover
            view.state = .active
            view.wantsLayer = true
            view.layer?.cornerRadius = 16
            view.layer?.masksToBounds = true
            let title = NSTextField(labelWithString: "")
            title.font = .boldSystemFont(ofSize: 15)
            title.frame = NSRect(x: 18, y: 88, width: 314, height: 22)
            view.addSubview(title)
            let hint = NSTextField(labelWithString: "Galaxy Link lost your phone’s Bluetooth signal.")
            hint.textColor = .secondaryLabelColor
            hint.frame = NSRect(x: 18, y: 62, width: 316, height: 22)
            view.addSubview(hint)
            let button = NSButton(title: "Keep Mac Unlocked", target: self, action: #selector(cancel))
            button.frame = NSRect(x: 12, y: 14, width: 326, height: 32)
            view.addSubview(button)
            box.contentView = view
            counter = title
            panel = box
            box.orderFrontRegardless()
        }
        counter?.stringValue = "Locking Mac in \(seconds) second\(seconds == 1 ? "" : "s")"
    }

    @objc private func cancel() {
        reset()
        feedback = "Canceled until your Galaxy returns"
        changed?()
    }

    @objc private func toggle() {
        if enabled { prefs.set(false, forKey: key) }
        else {
            let alert = NSAlert()
            alert.messageText = "Enable Proximity Lock?"
            alert.informativeText = "After 30 seconds nearby, losing your Galaxy’s Bluetooth signal for 30 seconds starts a 20-second warning. Move the pointer to cancel. A signal drop or switching off Bluetooth on your phone can also trigger a lock.\n\nGalaxy Link needs Accessibility access to send Control-Command-Q. It never unlocks your Mac."
            alert.addButton(withTitle: "Enable")
            alert.addButton(withTitle: "Cancel")
            NSApp.activate(ignoringOtherApps: true)
            guard alert.runModal() == .alertFirstButtonReturn else { return }
            prefs.set(true, forKey: key)
            if !CGPreflightPostEventAccess() { _ = CGRequestPostEventAccess() }
        }
        feedback = ""
        reset()
        changed?()
    }

    @objc private func permissions() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility") {
            NSWorkspace.shared.open(url)
        }
    }

    func appendMenu(to menu: NSMenu) {
        let toggle = NSMenuItem(title: "Proximity Lock", action: #selector(self.toggle), keyEquivalent: "")
        toggle.target = self
        toggle.state = enabled ? .on : .off
        menu.addItem(toggle)
        guard enabled else { return }
        if !CGPreflightPostEventAccess() {
            toggle.subtitle = "Paused · Accessibility permission required"
            let item = menu.addItem(withTitle: "Open Accessibility Settings…", action: #selector(permissions), keyEquivalent: "")
            item.target = self
        } else if !radioReady { toggle.subtitle = "Paused · Bluetooth fallback is unavailable" }
        else if state.counting {
            toggle.subtitle = "Galaxy out of range"
            let item = menu.addItem(withTitle: "Cancel Pending Lock", action: #selector(cancel), keyEquivalent: "")
            item.target = self
        } else if state.phase == .armed { toggle.subtitle = "Monitoring your nearby Galaxy" }
        else { toggle.subtitle = feedback.isEmpty ? "Waiting for 30 seconds nearby" : feedback }
    }
}
