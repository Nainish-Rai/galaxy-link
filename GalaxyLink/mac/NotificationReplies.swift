import Foundation
import UserNotifications

/// All access is on the main thread. Notification Center receives an opaque local
/// nonce. The phone capability and Android notification text are never persisted here.
final class NotificationReplies {
    private static let actionID = "local.galaxylink.reply"
    private static let nonceKey = "replyNonce"
    static let category = UNNotificationCategory(
        identifier: "local.galaxylink.message",
        actions: [UNTextInputNotificationAction(identifier: actionID, title: "Reply",
                    options: [.authenticationRequired], textInputButtonTitle: "Send",
                    textInputPlaceholder: "Reply via Galaxy")],
        intentIdentifiers: [], options: [.customDismissAction])
    static let dismissAction = UNNotificationAction(identifier: "local.galaxylink.dismiss",
        title: "Dismiss on Galaxy", options: [.authenticationRequired])
    static let syncCategory = UNNotificationCategory(
        identifier: "local.galaxylink.synced-message",
        actions: category.actions + [dismissAction],
        intentIdentifiers: [], options: [.customDismissAction])

    private struct Offer {
        let nonce = UUID().uuidString
        var token: String
        var live = true
        let expires = Date().addingTimeInterval(600)
    }
    private var offers: [String: Offer] = [:]
    private var pending = Set<String>()
    private var sent = 0, confirmed = 0
    var enabled = false { didSet { if !enabled { invalidate() } } }
    var transmit: (([String: Any]) -> Bool)?
    var feedback: ((String) -> Void)?
    var status: [String: Any] {
        ["repliesEnabled": enabled, "repliesSent": sent, "repliesConfirmed": confirmed]
    }

    func clear() { enabled = false }

    // The original notification nonce remains in Notification Center.
    // The old token cannot be submitted again. Only a matching refresh
    // from the paired phone can enable it, without extending its lifetime.
    func suspend() {
        var waiting = offers.filter { $0.value.expires > Date() }
        for id in waiting.keys { waiting[id]?.live = false }
        clear()
        offers = waiting
    }

    private func invalidate() {
        offers.removeAll()
        if !pending.isEmpty {
            pending.removeAll()
            feedback?("Reply unconfirmed. Check your phone before trying again.")
        }
    }

    func remove(_ id: String) { offers[id] = nil }

    func decorate(_ content: UNMutableNotificationContent, id: String, token: String?) {
        remove(id)
        guard enabled, !id.isEmpty, !content.body.isEmpty, content.body != "New notification",
              let token, UUID(uuidString: token)?.uuidString.lowercased() == token else { return }
        offers = offers.filter { $0.value.expires > Date() }
        if offers.count >= 256, let oldest = offers.min(by: { $0.value.expires < $1.value.expires })?.key {
            remove(oldest)
        }
        let offer = Offer(token: token)
        offers[id] = offer
        content.categoryIdentifier = Self.category.identifier
        content.userInfo[Self.nonceKey] = offer.nonce
    }

    @discardableResult
    func respond(_ response: UNNotificationResponse) -> Bool {
        guard let reply = response as? UNTextInputNotificationResponse else { return false }
        return submit(action: reply.actionIdentifier, request: reply.notification.request, text: reply.userText)
    }

    // Validate the exact notice that the user saw. A replacement with the same
    // Android notification key must never inherit a draft from its predecessor.
    func submit(action: String, request: UNNotificationRequest, text: String) -> Bool {
        guard request.content.categoryIdentifier == Self.category.identifier ||
                request.content.categoryIdentifier == Self.syncCategory.identifier,
              action == Self.actionID else { return false }
        guard enabled, let offer = offers[request.identifier], offer.live, offer.expires > Date(),
              request.content.userInfo[Self.nonceKey] as? String == offer.nonce else {
            feedback?("Reply expired. Open the latest message on your phone.")
            return true
        }
        remove(request.identifier)
        guard Self.validText(text) else {
            feedback?("Reply not sent. Enter a shorter, nonempty message.")
            return true
        }
        let id = UUID().uuidString.lowercased()
        guard transmit?(["kind": "reply", "id": id, "token": offer.token, "text": text,
                        "at": Int64(Date().timeIntervalSince1970 * 1000)]) == true else {
            feedback?("Reply not sent. Reconnect to your phone.")
            return true
        }
        sent += 1
        pending.insert(id)
        DispatchQueue.main.asyncAfter(deadline: .now() + 12) { [weak self] in self?.timeout(id) }
        return true
    }

    private static func validText(_ text: String) -> Bool {
        guard text.utf8.count <= 4096 else { return false }
        var visible = false
        for scalar in text.unicodeScalars {
            if scalar.properties.generalCategory == .control && scalar != "\t" && scalar != "\r" && scalar != "\n" {
                return false
            }
            if !scalar.properties.isWhitespace && scalar.properties.generalCategory != .format { visible = true }
        }
        return visible
    }

    func timeout(_ id: String) {
        if pending.remove(id) != nil {
            feedback?("Reply unconfirmed. Check your phone before trying again.")
        }
    }

    func receive(_ frame: [String: Any]) {
        if frame["kind"] as? String == "replyRefresh" {
            guard enabled, frame.count == 3, let previous = frame["id"] as? String,
                  let token = frame["token"] as? String, token != previous,
                  UUID(uuidString: token)?.uuidString.lowercased() == token,
                  let id = offers.first(where: { $0.value.token == previous && !$0.value.live &&
                      $0.value.expires > Date() })?.key else { return }
            offers[id]?.token = token
            offers[id]?.live = true
            return
        }
        guard frame["kind"] as? String == "replyResult",
              let id = frame["id"] as? String, pending.contains(id),
              let value = frame["ok"] as? NSNumber, CFGetTypeID(value) == CFBooleanGetTypeID(),
              let reason = frame["reason"] as? String else { return }
        let message: String
        switch (value.boolValue, reason) {
        case (true, "sent"):
            confirmed += 1
            message = "Reply handed to the phone app."
        case (false, "expired"): message = "Message changed or expired. Reply on your phone."
        case (false, "blocked"): message = "Reply blocked. Check the message on your phone."
        case (false, "invalid"): message = "Reply not sent. Check the message on your phone."
        case (false, "unavailable"): message = "Reply unavailable. Open the app on your phone."
        default: return
        }
        pending.remove(id)
        feedback?(message)
    }
}
