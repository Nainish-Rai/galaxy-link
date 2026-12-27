import AppKit

/// Main-thread state for the current paired transport. Phone messages describe
/// capabilities. Only a user-selected choice can generate a control request.
final class PhoneControls: NSObject {
    enum Action: String, Hashable {
        case mediaPrevious, mediaPlay, mediaPause, mediaNext
        case ring, stopRing, answer, decline, hangup

        var group: String {
            switch self {
            case .mediaPrevious, .mediaPlay, .mediaPause, .mediaNext: return "media"
            case .ring, .stopRing: return "finder"
            case .answer, .decline, .hangup: return "call"
            }
        }

        var label: String {
            switch self {
            case .mediaPrevious: return "Previous track"
            case .mediaPlay: return "Play"
            case .mediaPause: return "Pause"
            case .mediaNext: return "Next track"
            case .ring: return "Find My Phone"
            case .stopRing: return "Stop Ringing"
            case .answer: return "Answer on Phone"
            case .decline: return "Decline Call…"
            case .hangup: return "End Call…"
            }
        }

        var symbol: String {
            switch self {
            case .mediaPrevious: return "backward.end.fill"
            case .mediaPlay: return "play.fill"
            case .mediaPause: return "pause.fill"
            case .mediaNext: return "forward.end.fill"
            case .ring: return "bell.badge.waveform"
            case .stopRing: return "bell.slash.fill"
            case .answer: return "phone.fill"
            case .decline, .hangup: return "phone.down.fill"
            }
        }
    }

    struct Choice: Equatable {
        let action: Action
        fileprivate let target: String
        fileprivate let generation: Int
    }

    private enum CallState: String { case idle, ringing, active, unknown }
    private struct Media: Equatable {
        var enabled = false
        var target = ""
        var playing = false
        var title = "", artist = ""
        var actions: [Action] = []
    }
    private struct Call: Equatable {
        var enabled = false
        var target = ""
        var state = CallState.idle
        var actions: [Action] = []
    }
    private struct Finder: Equatable {
        var enabled = false
        var target = ""
        var ringing: Bool { !target.isEmpty }
    }

    private var media = Media()
    private var call = Call()
    private var finder = Finder()
    private var generation = 0
    private var pending: [String: Choice] = [:]
    private var sent = 0, confirmed = 0
    private(set) var feedback = ""
    private var feedbackVersion = 0
    private var lastCall = ""
    private var bannerVisible = false
    private var previews = false
    private var alerts = false
    var handsFreeCall = false
    var transmit: (([String: Any]) -> Bool)?
    var changed: (() -> Void)?
    var banner: ((Bool) -> Void)?

    // Never persist target IDs, request IDs, titles, artists or remote error text.
    var status: [String: Any] {
        ["mediaEnabled": media.enabled, "mediaActive": !media.target.isEmpty,
         "finderEnabled": finder.enabled, "ringing": finder.ringing,
         "callsEnabled": call.enabled, "callState": call.state.rawValue,
         "controlsSent": sent, "controlsConfirmed": confirmed]
    }

    func preferences(alerts: Bool, previews: Bool) {
        self.alerts = alerts
        self.previews = previews
        if !previews { media.title = ""; media.artist = "" }
        reconcileBanner()
    }

    func clear() {
        generation += 1
        pending.removeAll()
        feedback = ""
        media = Media()
        finder = Finder()
        call = Call()
        preferences(alerts: false, previews: false)
    }

    private func reconcileBanner() {
        if alerts && call.state == .ringing {
            // Some phone apps update the action token for the same incoming call.
            let show = !bannerVisible && lastCall != call.target
            lastCall = call.target
            if show { bannerVisible = true; banner?(true) }
        } else if bannerVisible {
            bannerVisible = false
            banner?(false)
        }
    }

    private static func text(_ value: Any?, limit: Int) -> String {
        guard let string = value as? String else { return "" }
        let clean = string.components(separatedBy: .controlCharacters).joined(separator: " ")
                          .trimmingCharacters(in: .whitespacesAndNewlines)
        return clean.count > limit ? String(clean.prefix(limit - 1)) + "…" : clean
    }

    func receive(_ message: [String: Any]) {
        func flag(_ key: String) -> Bool {
            guard let num = message[key] as? NSNumber, CFGetTypeID(num) == CFBooleanGetTypeID() else { return false }
            return num.boolValue
        }
        let enabled = flag("enabled")
        let raw = message["target"] as? String ?? ""
        let target = enabled && UUID(uuidString: raw) != nil ? raw : ""
        guard let kind = message["kind"] as? String else { return }
        if !enabled && (kind == "media" || kind == "finder" || kind == "call") {
            pending = pending.filter { $0.value.action.group != kind }
        }
        switch kind {
        case "media":
            var next = Media(enabled: enabled)
            if flag("active"), !target.isEmpty {
                next.target = target
                next.playing = flag("playing")
                if previews {
                    next.title = Self.text(message["title"], limit: 36)
                    next.artist = Self.text(message["artist"], limit: 40)
                }
                if flag("canPrevious") { next.actions.append(.mediaPrevious) }
                if next.playing && flag("canPause") { next.actions.append(.mediaPause) }
                if !next.playing && flag("canPlay") { next.actions.append(.mediaPlay) }
                if flag("canNext") { next.actions.append(.mediaNext) }
            }
            guard next != media else { return }
            media = next
        case "finder":
            var next = Finder(enabled: enabled)
            if flag("ringing") {
                next.target = target
                if target.isEmpty { next.enabled = false }
            }
            guard next != finder else { return }
            finder = next
            if finder.ringing {
                let token = generation
                DispatchQueue.main.asyncAfter(deadline: .now() + 31) { [weak self] in
                    self?.expireRing(target: target, generation: token)
                }
            }
        case "call":
            var next = Call(enabled: enabled)
            if let state = CallState(rawValue: message["state"] as? String ?? ""),
               state != .idle, !target.isEmpty {
                next.target = target
                next.state = state
                if state == .ringing {
                    if flag("canAnswer") { next.actions.append(.answer) }
                    if flag("canDecline") { next.actions.append(.decline) }
                } else if state == .active && flag("canHangup") {
                    next.actions.append(.hangup)
                }
            }
            guard call != next else { return }
            call = next
            reconcileBanner()
        case "controlResult":
            guard let id = message["id"] as? String, pending.removeValue(forKey: id) != nil else { return }
            if flag("ok") { confirmed += 1 }
            else {
                let reason = Self.text(message["message"], limit: 55)
                showFailure(reason.isEmpty ? "Phone could not complete this action" : reason)
            }
        default: return
        }
        changed?()
    }

    func expireRing(target: String, generation: Int) {
        // The phone owns the 30-second stop. Never issue a delayed command.
        guard self.generation == generation, finder.ringing, finder.target == target else { return }
        finder.target = ""
        changed?()
    }

    func choice(_ action: Action) -> Choice? {
        let target: String
        switch action {
        case .ring:
            guard finder.enabled, !finder.ringing, choiceAvailableForRing else { return nil }
            target = ""
        case .stopRing:
            guard finder.ringing else { return nil }
            target = finder.target
        case .answer, .decline, .hangup:
            guard !handsFreeCall, call.actions.contains(action) else { return nil }
            target = call.target
        default:
            guard media.actions.contains(action) else { return nil }
            target = media.target
        }
        // A user can stop a confirmed siren even if its start ACK is still in flight.
        guard !pending.values.contains(where: {
            $0.action.group == action.group && !(action == .stopRing && $0.action == .ring)
        }) else { return nil }
        return Choice(action: action, target: target, generation: generation)
    }

    func perform(_ selection: Choice) {
        // Recheck a captured menu item after tracking, handoff or a confirmation dialog.
        guard selection == choice(selection.action) else { return }
        let id = UUID().uuidString.lowercased()
        let target = selection.action == .ring ? UUID().uuidString.lowercased() : selection.target
        let message: [String: Any] = [
            "kind": "control", "id": id, "action": selection.action.rawValue, "target": target,
            "at": Int64(Date().timeIntervalSince1970 * 1000)
        ]
        guard transmit?(message) == true else {
            showFailure("Phone unavailable")
            changed?()
            return
        }
        feedback = ""
        pending[id] = selection
        sent += 1
        DispatchQueue.main.asyncAfter(deadline: .now() + 6) { [weak self] in self?.timeout(id) }
        changed?()
    }

    func timeout(_ id: String) {
        guard pending.removeValue(forKey: id) != nil else { return }
        showFailure("No confirmation from your phone")
        changed?()
    }

    private func showFailure(_ message: String) {
        feedback = message
        feedbackVersion += 1
        let version = feedbackVersion
        DispatchQueue.main.asyncAfter(deadline: .now() + 15) { [weak self] in
            guard let self, version == self.feedbackVersion, !self.feedback.isEmpty else { return }
            self.feedback = ""
            self.changed?()
        }
    }
}

// The menu binds each click to the exact session and capability shown to the user.
extension PhoneControls {
    private final class MediaButtons: NSSegmentedControl {
        var choices: [Choice?] = []
    }

    func appendMenu(to menu: NSMenu) {
        func info(_ title: String, subtitle: String? = nil, symbol: String? = nil) {
            let item = NSMenuItem(title: title, action: nil, keyEquivalent: "")
            item.isEnabled = false
            item.subtitle = subtitle
            if let symbol { item.image = NSImage(systemSymbolName: symbol, accessibilityDescription: nil) }
            menu.addItem(item)
        }
        func button(_ action: Action, subtitle: String? = nil) {
            let item = NSMenuItem(title: action.label, action: #selector(selected(_:)), keyEquivalent: "")
            item.image = NSImage(systemSymbolName: action.symbol, accessibilityDescription: action.label)
            item.subtitle = subtitle
            item.target = self
            let command = choice(action)
            item.isEnabled = command != nil
            item.representedObject = command
            menu.addItem(item)
        }

        let showCall = call.enabled && !handsFreeCall && call.state != .idle
        guard media.enabled || finder.enabled || showCall || !feedback.isEmpty else { return }
        menu.addItem(.separator())
        if showCall {
            let title: String
            switch call.state {
            case .ringing: title = "Incoming call on Galaxy"
            case .active: title = "Call in progress"
            default: title = "Check call on phone"
            }
            info(title, subtitle: "Call audio stays on the phone", symbol: "phone.fill")
            for action in call.actions { button(action) }
        }
        if finder.enabled {
            if finder.ringing { button(.stopRing) }
            else {
                let busy = !choiceAvailableForRing
                button(.ring, subtitle: busy ? "Unavailable during calls" : "Ring your Galaxy for 30 seconds")
            }
        }
        if media.enabled {
            if media.target.isEmpty { info("No active player on phone", symbol: "music.note") }
            else {
                let fallback = media.playing ? "Playing on Galaxy" : "Paused on Galaxy"
                info(media.title.isEmpty ? fallback : media.title,
                     subtitle: media.artist.isEmpty ? nil : media.artist, symbol: "music.note")
                if !media.actions.isEmpty { appendMediaButtons(to: menu) }
            }
        }
        if !feedback.isEmpty { info(feedback, symbol: "exclamationmark.circle") }
    }

    private var choiceAvailableForRing: Bool { !handsFreeCall && call.state == .idle }

    private func appendMediaButtons(to menu: NSMenu) {
        let item = NSMenuItem(title: "Media controls", action: nil, keyEquivalent: "")
        let container = NSView(frame: NSRect(x: 0, y: 0, width: 225, height: 36))
        container.autoresizingMask = .width
        let buttons = MediaButtons(frame: container.bounds.insetBy(dx: 15, dy: 4))
        buttons.autoresizingMask = .width
        buttons.trackingMode = .momentary
        buttons.segmentStyle = .separated
        buttons.segmentDistribution = .fillEqually
        buttons.segmentCount = media.actions.count
        buttons.choices = media.actions.map { choice($0) }
        for (index, action) in media.actions.enumerated() {
            if let icon = NSImage(systemSymbolName: action.symbol, accessibilityDescription: action.label) {
                buttons.setImage(icon, forSegment: index)
            } else { buttons.setLabel(action.label, forSegment: index) }
            buttons.setToolTip(action.label, forSegment: index)
            buttons.setEnabled(buttons.choices[index] != nil, forSegment: index)
        }
        buttons.target = self
        buttons.action = #selector(mediaSelected(_:))
        container.addSubview(buttons)
        item.view = container
        menu.addItem(item)
    }

    @objc private func mediaSelected(_ sender: MediaButtons) {
        let index = sender.selectedSegment
        guard sender.choices.indices.contains(index), let selection = sender.choices[index] else { return }
        perform(selection)
    }

    @objc private func selected(_ item: NSMenuItem) {
        guard let selection = item.representedObject as? Choice else { return }
        if selection.action == .decline || selection.action == .hangup {
            let alert = NSAlert()
            let decline = selection.action == .decline
            alert.messageText = decline ? "Decline the incoming call?" : "End the call on your Galaxy?"
            alert.addButton(withTitle: "Cancel")
            alert.addButton(withTitle: decline ? "Decline" : "End Call").hasDestructiveAction = true
            guard alert.runModal() == .alertSecondButtonReturn else { return }
        }
        perform(selection)
    }
}
