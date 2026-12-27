import AppKit
import UserNotifications

/// The address checked here is the address shown to the user, sent or opened.
/// Keep the authority unambiguous across Foundation, Android and web browsers.
struct HandoffAddress {
    let url: URL
    let origin: String

    init?(_ raw: String) {
        guard raw.utf8.count <= 4096,
              raw.range(of: #"(?i)[\p{Cc}\p{Cf}\p{Z}\\]|%(?![a-f0-9]{2})|%(00|0a|0d|09)"#, options: .regularExpression) == nil,
              let separator = raw.range(of: "://"),
              ["https", "http"].contains(raw[..<separator.lowerBound].lowercased()) else { return nil }
        let scheme = raw[..<separator.lowerBound].lowercased()
        let authority = raw[separator.upperBound...].prefix { !"/?#".contains($0) }
        guard !authority.isEmpty, !authority.hasSuffix(":"), !authority.contains("%"), !authority.contains("@"),
              authority.utf8.allSatisfy({ $0 < 128 }),
              let parsed = URL(string: scheme + raw[separator.lowerBound...]), let host = parsed.host, !host.isEmpty,
              parsed.user == nil, parsed.password == nil, parsed.absoluteString.utf8.count <= 4096,
              (1...65535).contains(parsed.port ?? 443) else { return nil }
        if !host.contains(":") {
            let labels = host.dropLast(host.hasSuffix(".") ? 1 : 0).split(separator: ".", omittingEmptySubsequences: false)
            guard !labels.isEmpty, labels.allSatisfy({ part in
                !part.isEmpty && part.count <= 63 && part.first != "-" && part.last != "-" &&
                    part.allSatisfy { $0.isLetter || $0.isNumber || $0 == "-" }
            }) else { return nil }
            if let first = labels.last?.first, first.isNumber, labels.count > 1 {
                guard labels.count == 4, labels.allSatisfy({ UInt8($0) != nil }) else { return nil }
            }
        }
        origin = scheme + "://" + authority
        url = parsed
    }
}

/// Accessed only on the main thread. The latest accepted webpage stays in memory
/// for five minutes. The peer receives a presentation acknowledgment, never an open.
final class WebHandoff: NSObject, NSMenuDelegate {
    private static let notice = "local.galaxylink.web."
    private static let lifetime: TimeInterval = 300
    private struct Page {
        let id: String
        let address: HandoffAddress
        let until: Date
    }
    private var enabled = false
    private var incoming: Page?
    private var outgoing: String?
    private var recent: [String: Date] = [:]
    private var feedback = ""
    private var feedbackID = UUID()
    private var sent = 0, received = 0
    private var notified: String?
    var showNotifications = false {
        didSet { if !showNotifications { removeNotice() } }
    }
    var transmit: (([String: Any]) -> Bool)?
    var changed: (() -> Void)?
    var status: [String: Any] {
        ["handoffEnabled": enabled, "webpagesSent": sent, "webpagesReceived": received,
         "webpagePending": incoming.map { $0.until > Date() } ?? false]
    }

    // Already acknowledged pages are local. A radio transition must not
    // discard the user's review opportunity or replay an outgoing request.
    func suspend() {
        enabled = false
        outgoing = nil
        feedback = ""
    }

    func configure(enabled: Bool) {
        guard self.enabled != enabled || (!enabled && incoming != nil) else { return }
        self.enabled = enabled
        if !enabled {
            incoming = nil
            outgoing = nil
            feedback = ""
            removeNotice()
        }
        changed?()
    }

    private func removeNotice() {
        guard let id = notified else { return }
        notified = nil
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [id])
        center.removeDeliveredNotifications(withIdentifiers: [id])
    }

    private func notify(_ id: String) {
        guard showNotifications else { return }
        let content = UNMutableNotificationContent()
        content.title = "Continue from your Galaxy"
        content.body = "Click to review the webpage before opening it."
        let identifier = Self.notice + id
        notified = identifier
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: identifier, content: content, trigger: nil))
    }

    func handleNotification(_ identifier: String) -> Bool {
        guard identifier.hasPrefix(Self.notice) else { return false }
        let id = String(identifier.dropFirst(Self.notice.count))
        DispatchQueue.main.async { [weak self] in self?.review(id) }
        return true
    }

    private func report(_ text: String) {
        feedback = text
        feedbackID = UUID()
        let version = feedbackID
        changed?()
        DispatchQueue.main.asyncAfter(deadline: .now() + 15) { [weak self] in
            guard let self, self.feedbackID == version else { return }
            self.feedback = ""
            self.changed?()
        }
    }

    private func clearIncoming(_ id: String) {
        guard incoming?.id == id else { return }
        incoming = nil
        removeNotice()
        changed?()
    }

    private func expire() {
        if let page = incoming, page.until <= Date() { clearIncoming(page.id) }
    }

    func receive(_ message: [String: Any]) {
        guard let id = message["id"] as? String, UUID(uuidString: id)?.uuidString.lowercased() == id else { return }
        switch message["kind"] as? String {
        case "handoffResult":
            guard id == outgoing, message.count == 3, let ok = message["ok"] as? NSNumber,
                  CFGetTypeID(ok) == CFBooleanGetTypeID() else { return }
            outgoing = nil
            if ok.boolValue { sent += 1 }
            report(ok.boolValue ? "Webpage ready on Galaxy" : "Check Handoff or dismiss the previous page on your Galaxy")
        case "handoff":
            let accepted = accept(message, id: id)
            _ = transmit?(["kind": "handoffResult", "id": id, "ok": accepted])
        default: break
        }
    }

    private func accept(_ message: [String: Any], id: String) -> Bool {
        let now = Date()
        let ms = Int64(now.timeIntervalSince1970 * 1000)
        expire()
        recent = recent.filter { $0.value > now }
        guard enabled, message.count == 4, let raw = message["url"] as? String,
              let at = message["at"] as? Int64, at >= ms - 30000, at <= ms + 5000,
              let link = HandoffAddress(raw), recent[id] == nil, recent.count < 128 else { return false }
        recent[id] = now.addingTimeInterval(36)
        guard incoming == nil else { return false }
        incoming = Page(id: id, address: link, until: now.addingTimeInterval(Self.lifetime))
        received += 1
        notify(id)
        changed?()
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.lifetime) { [weak self] in self?.clearIncoming(id) }
        return true
    }

    /// Called only after the user approves the exact address.
    @discardableResult
    func submit(_ address: HandoffAddress) -> Bool {
        guard enabled, outgoing == nil else { return false }
        let id = UUID().uuidString.lowercased()
        let frame: [String: Any] = ["kind":"handoff", "id":id, "url":address.url.absoluteString,
                                    "at":Int64(Date().timeIntervalSince1970 * 1000)]
        guard transmit?(frame) == true else { return false }
        outgoing = id
        feedback = ""
        changed?()
        DispatchQueue.main.asyncAfter(deadline: .now() + 15) { [weak self] in
            guard let self, self.outgoing == id else { return }
            self.outgoing = nil
            self.report("No confirmation. Check your Galaxy.")
        }
        return true
    }

    private func row(_ menu: NSMenu, _ title: String, _ action: Selector? = nil, value: String? = nil) {
        let item = menu.addItem(withTitle: title, action: action, keyEquivalent: "")
        item.isEnabled = action != nil
        item.target = self
        item.representedObject = value
    }

    func appendMenu(to menu: NSMenu) {
        if let page = incoming, page.until > Date() {
            row(menu, "Continue from Galaxy…", #selector(reviewItem(_:)), value: page.id)
        }
        guard enabled else { return }
        let item = menu.addItem(withTitle: "Web Handoff", action: nil, keyEquivalent: "")
        item.image = NSImage(systemSymbolName: "safari", accessibilityDescription: "Web Handoff")
        let sub = NSMenu(title: item.title)
        sub.autoenablesItems = false
        sub.delegate = self
        item.submenu = sub
        if outgoing != nil { row(menu, "Sending webpage…") }
        else if !feedback.isEmpty { row(menu, feedback) }
    }

    // These are fixed AppleScript targets. Never interpolate user input or page data.
    private static let browsers = [
        ("com.apple.Safari", "Safari"), ("com.google.Chrome", "Chrome"),
        ("com.brave.Browser", "Brave"), ("com.microsoft.edgemac", "Microsoft Edge")
    ]

    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        guard enabled else { row(menu, "Handoff unavailable"); return }
        if outgoing == nil {
            for (bundle, name) in Self.browsers where !NSRunningApplication.runningApplications(withBundleIdentifier: bundle).isEmpty {
                row(menu, "Send Current \(name) Tab…", #selector(browser(_:)), value: bundle)
            }
            row(menu, "Enter Web Address…", #selector(enterAddress))
        } else { row(menu, "Waiting for Galaxy…") }
        if let page = incoming, page.until > Date() {
            menu.addItem(.separator())
            row(menu, "Review Webpage…", #selector(reviewItem(_:)), value: page.id)
            row(menu, "Dismiss Webpage", #selector(dismissItem(_:)), value: page.id)
        }
    }

    @objc private func browser(_ item: NSMenuItem) {
        guard enabled, outgoing == nil, let bundle = item.representedObject as? String,
              Self.browsers.contains(where: { $0.0 == bundle }),
              !NSRunningApplication.runningApplications(withBundleIdentifier: bundle).isEmpty else { return }
        let tab = bundle == "com.apple.Safari" ? "current tab of front window" : "active tab of front window"
        let script = "with timeout of 8 seconds\ntell application id \"\(bundle)\" to get URL of \(tab)\nend timeout"
        var failure: NSDictionary?
        guard let result = NSAppleScript(source: script)?.executeAndReturnError(&failure).stringValue else {
            problem("Open a browser tab and allow Automation in Privacy & Security, or enter the web address manually.")
            return
        }
        preview(result)
    }

    @objc private func enterAddress() {
        guard enabled, outgoing == nil else { return }
        let prompt = NSAlert()
        prompt.messageText = "Continue on Galaxy"
        prompt.informativeText = "Enter the webpage you want to send."
        let entry = NSTextField(frame: NSRect(x: 0, y: 0, width: 340, height: 26))
        entry.placeholderString = "https://example.com"
        prompt.accessoryView = entry
        prompt.window.initialFirstResponder = entry
        prompt.addButton(withTitle: "Review")
        prompt.addButton(withTitle: "Cancel")
        NSApp.activate(ignoringOtherApps: true)
        guard prompt.runModal() == .alertFirstButtonReturn else { return }
        preview(entry.stringValue.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    func offer(_ url: URL) {
        DispatchQueue.main.async { [weak self] in self?.preview(url.absoluteString) }
    }

    private func preview(_ raw: String) {
        guard let link = HandoffAddress(raw) else {
            problem("Choose a valid HTTP or HTTPS webpage without embedded credentials.")
            return
        }
        guard enabled, outgoing == nil else { problem("Handoff is unavailable."); return }
        guard confirm(link, title: "Continue on Galaxy?", action: "Send") else { return }
        if !submit(link) { problem("Couldn’t send the page. Check your Galaxy Link connection.") }
    }

    @objc private func reviewItem(_ item: NSMenuItem) {
        if let id = item.representedObject as? String { review(id) }
    }
    @objc private func dismissItem(_ item: NSMenuItem) {
        if let id = item.representedObject as? String { clearIncoming(id) }
    }
    private func review(_ id: String) {
        expire()
        guard let page = incoming, page.id == id else { problem("This webpage expired. Share it again from your Galaxy."); return }
        guard confirm(page.address, title: "Open the webpage from your Galaxy?", action: "Open") else { return }
        expire()
        guard incoming?.id == id else { problem("This webpage is no longer available."); return }
        if NSWorkspace.shared.open(page.address.url) { clearIncoming(id) }
        else { problem("Couldn’t open this webpage.") }
    }

    private func confirm(_ address: HandoffAddress, title: String, action: String) -> Bool {
        let alert = NSAlert()
        alert.messageText = title
        alert.informativeText = address.origin
        let box = NSScrollView(frame: NSRect(x: 0, y: 0, width: 340, height: 84))
        box.hasVerticalScroller = true
        box.borderType = .bezelBorder
        let text = NSTextView(frame: NSRect(origin: .zero, size: box.contentSize))
        text.isEditable = false
        text.isRichText = false
        text.font = .monospacedSystemFont(ofSize: 12, weight: .regular)
        text.isVerticallyResizable = true
        text.autoresizingMask = .width
        text.textContainer?.widthTracksTextView = true
        text.string = address.url.absoluteString
        box.documentView = text
        alert.accessoryView = box
        alert.addButton(withTitle: action)
        alert.addButton(withTitle: "Cancel")
        NSApp.activate(ignoringOtherApps: true)
        return alert.runModal() == .alertFirstButtonReturn
    }

    private func problem(_ body: String) {
        let alert = NSAlert()
        alert.messageText = "Web Handoff"
        alert.informativeText = body
        alert.addButton(withTitle: "OK")
        NSApp.activate(ignoringOtherApps: true)
        alert.runModal()
    }
}
