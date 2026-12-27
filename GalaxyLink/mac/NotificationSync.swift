import AppKit
import UniformTypeIdentifiers
import UserNotifications

/// Only an explicit dismissal of the original, still-current notification
/// authorizes the paired Galaxy to cancel it. No history polling or heuristics.
final class NotificationSync: NSObject {
    private static let plainCategory = UNNotificationCategory(
        identifier: "local.galaxylink.synced-notice",
        actions: [NotificationReplies.dismissAction],
        intentIdentifiers: [], options: [.customDismissAction])
    static let categories: Set<UNNotificationCategory> = [
        plainCategory, NotificationReplies.category, NotificationReplies.syncCategory
    ]
    private static let nonceKey = "dismissNonce"
    private struct Offer {
        let nonce = UUID().uuidString
        let expires = Date().addingTimeInterval(24 * 60 * 60)
        var token: String
        var live = true
    }
    private var offers = [String: Offer]()
    private var pending = Set<String>()
    private var enabled = false
    private var submitted = 0, confirmed = 0, hidden = 0
    private var feedback = ""
    private let preferences: UserDefaults
    private let activeBundle: () -> String?
    var transmit: (([String: Any]) -> Bool)?
    var changed: (() -> Void)?

    init(preferences: UserDefaults = .standard,
         activeBundle: @escaping () -> String? = { NSWorkspace.shared.frontmostApplication?.bundleIdentifier }) {
        self.preferences = preferences
        self.activeBundle = activeBundle
    }

    var status: [String: Any] {
        ["dismissEnabled": enabled, "dismissSent": submitted, "dismissConfirmed": confirmed,
         "adaptiveSuppressed": hidden]
    }

    func configure(enabled: Bool, medium: String) {
        if !enabled { clear() }
        self.enabled = enabled
    }

    func clear() {
        enabled = false
        offers.removeAll()
        pending.removeAll()
        feedback = ""
    }

    // Preserve only the local nonce during transport changes. Existing banners
    // remain inert until the Galaxy revalidates the corresponding posting.
    func suspend() {
        enabled = false
        pending.removeAll()
        offers = offers.filter { $0.value.expires > Date() }
        for id in offers.keys { offers[id]?.live = false }
    }

    func remove(_ id: String) { offers[id] = nil }

    func decorate(_ content: UNMutableNotificationContent, id: String, token: String?) {
        remove(id)
        guard enabled, !id.isEmpty, let token, UUID(uuidString: token)?.uuidString.lowercased() == token else { return }
        offers = offers.filter { $0.value.expires > Date() }
        if offers.count >= 256, let oldest = offers.min(by: { $0.value.expires < $1.value.expires })?.key {
            remove(oldest)
        }
        let offer = Offer(token: token)
        offers[id] = offer
        content.categoryIdentifier = content.categoryIdentifier == NotificationReplies.category.identifier
            ? NotificationReplies.syncCategory.identifier : Self.plainCategory.identifier
        content.userInfo[Self.nonceKey] = offer.nonce
    }

    func respond(_ response: UNNotificationResponse) -> Bool {
        submit(action: response.actionIdentifier, request: response.notification.request)
    }

    @discardableResult
    func submit(action: String, request: UNNotificationRequest) -> Bool {
        let category = request.content.categoryIdentifier
        guard category == Self.plainCategory.identifier || category == NotificationReplies.syncCategory.identifier,
              action == UNNotificationDismissActionIdentifier || action == NotificationReplies.dismissAction.identifier else {
            return false
        }
        guard enabled, let offer = offers[request.identifier], offer.live, offer.expires > Date(),
              request.content.userInfo[Self.nonceKey] as? String == offer.nonce else { return true }
        remove(request.identifier)
        let id = UUID().uuidString.lowercased()
        guard transmit?(["kind": "dismiss", "id": id, "token": offer.token,
                         "at": Int64(Date().timeIntervalSince1970 * 1000)]) == true else {
            report("Dismissal unavailable. Check your Galaxy.")
            return true
        }
        submitted += 1
        pending.insert(id)
        feedback = ""
        changed?()
        DispatchQueue.main.asyncAfter(deadline: .now() + 12) { [weak self] in
            guard let self, self.pending.remove(id) != nil else { return }
            self.report("Dismissal unconfirmed. Check your Galaxy.")
        }
        return true
    }

    private func report(_ message: String) {
        feedback = message
        changed?()
    }

    func receive(_ frame: [String: Any]) {
        guard enabled, frame.count == 3, let id = frame["id"] as? String else { return }
        switch frame["kind"] as? String {
        case "dismissRefresh":
            guard let token = frame["token"] as? String, token != id,
                  UUID(uuidString: token)?.uuidString.lowercased() == token,
                  let notice = offers.first(where: { !$0.value.live && $0.value.token == id &&
                      $0.value.expires > Date() })?.key else { return }
            offers[notice]?.token = token
            offers[notice]?.live = true
        case "dismissResult":
            guard let ok = frame["ok"] as? NSNumber, CFGetTypeID(ok) == CFBooleanGetTypeID(),
                  pending.remove(id) != nil else { return }
            if ok.boolValue { confirmed += 1 }
            report(ok.boolValue ? "" : "Notification changed or expired on Galaxy.")
        default: return
        }
    }

    // Query only the frontmost bundle identifier when a known phone app posts.
    // A browser tab or mailbox is never inspected. A dedicated Gmail web app
    // can be selected explicitly because its bundle identifier varies by Mac.
    private enum Family: String, CaseIterable {
        case whatsapp, slack, gmail
        var label: String {
            switch self {
            case .whatsapp: return "WhatsApp"
            case .slack: return "Slack"
            case .gmail: return "Gmail"
            }
        }
        var key: String { "Adaptive." + rawValue }
        var bundle: String {
            switch self {
            case .whatsapp: return "net.whatsapp.WhatsApp"
            case .slack: return "com.tinyspeck.slackmacgap"
            case .gmail: return "com.google.Gmail"
            }
        }
    }
    private static let gmailKey = "Adaptive.MailApp"

    private func adaptive(_ family: Family) -> Bool {
        preferences.object(forKey: family.key) as? Bool ?? true
    }

    func suppress(_ message: [String: Any]) -> Bool {
        guard message["kind"] as? String == "notice", let name = message["family"] as? String,
              let family = Family(rawValue: name), adaptive(family), let active = activeBundle() else { return false }
        let id = family == .gmail ? preferences.string(forKey: Self.gmailKey) ?? family.bundle : family.bundle
        guard active == id else { return false }
        hidden += 1
        changed?()
        return true
    }

    func appendMenu(to menu: NSMenu) {
        let item = menu.addItem(withTitle: "Adaptive Notifications", action: nil, keyEquivalent: "")
        let panel = NSMenu(title: item.title)
        panel.autoenablesItems = false
        item.submenu = panel
        panel.addItem(.sectionHeader(title: "Hide when the Mac app is active"))
        for family in Family.allCases {
            let entry = panel.addItem(withTitle: family.label, action: #selector(toggle(_:)), keyEquivalent: "")
            entry.target = self
            entry.state = adaptive(family) ? .on : .off
            entry.representedObject = family.rawValue
        }
        panel.addItem(.separator())
        let select = panel.addItem(withTitle: "Choose Gmail App…", action: #selector(chooseMailApp), keyEquivalent: "")
        select.target = self
        if let current = preferences.string(forKey: Self.gmailKey) {
            select.subtitle = current
            panel.addItem(withTitle: "Reset Gmail App", action: #selector(resetMailApp), keyEquivalent: "").target = self
        }
        if !feedback.isEmpty {
            panel.addItem(.separator())
            panel.addItem(withTitle: feedback, action: nil, keyEquivalent: "").isEnabled = false
        }
    }

    @objc private func toggle(_ sender: NSMenuItem) {
        guard let name = sender.representedObject as? String, let family = Family(rawValue: name) else { return }
        preferences.set(!adaptive(family), forKey: family.key)
        changed?()
    }

    @objc private func resetMailApp() {
        preferences.removeObject(forKey: Self.gmailKey)
        changed?()
    }

    @objc private func chooseMailApp() {
        let panel = NSOpenPanel()
        panel.title = "Choose Gmail App"
        panel.message = "Choose a dedicated Gmail app or installed web app. Galaxy Link hides Galaxy Gmail alerts while that entire app is active, across all accounts."
        panel.prompt = "Choose"
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        panel.allowedContentTypes = [.applicationBundle]
        NSApp.activate(ignoringOtherApps: true)
        panel.begin { [weak self] response in
            guard let self, response == .OK, let url = panel.url else { return }
            guard let app = Bundle(url: url), let id = app.bundleIdentifier, !id.isEmpty,
                  !Self.handlesWebLinks(app.infoDictionary) else {
                let alert = NSAlert()
                alert.messageText = "Choose a dedicated Gmail app."
                alert.informativeText = "Galaxy Link can’t distinguish Gmail from other tabs in a general browser."
                alert.runModal()
                return
            }
            self.preferences.set(id, forKey: Self.gmailKey)
            self.preferences.set(true, forKey: Family.gmail.key)
            self.changed?()
        }
    }

    static func handlesWebLinks(_ info: [String: Any]?) -> Bool {
        let handlers = info?["CFBundleURLTypes"] as? [[String: Any]] ?? []
        return handlers.contains { handler in
            let schemes = handler["CFBundleURLSchemes"] as? [String] ?? []
            return schemes.contains { ["https", "http"].contains($0.lowercased()) }
        }
    }
}
