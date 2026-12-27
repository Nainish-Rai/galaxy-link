import AppKit
import UserNotifications

// No Notification Center delivery or observation of running apps, and no
// real preferences or Android notification keys.
private final class MemoryPreferences: UserDefaults {
    var values = [String: Any]()
    override func object(forKey key: String) -> Any? { values[key] }
    override func string(forKey key: String) -> String? { values[key] as? String }
    override func set(_ value: Bool, forKey key: String) { values[key] = value }
    override func removeObject(forKey key: String) { values[key] = nil }
}

@main enum NotificationChecks {
    static func adaptive() {
        var reads = 0, frontmost: String?
        let prefs = MemoryPreferences()
        let sync = NotificationSync(preferences: prefs) { reads += 1; return frontmost }
        func hidden(_ family: String) -> Bool {
            sync.suppress(["kind":"notice", "family":family])
        }
        precondition(!hidden("other") && !sync.suppress(["kind":"notice", "title":"Slack"]))
        precondition(!sync.suppress(["kind":"remove", "family":"slack"]) && reads == 0)
        for (family,id) in [("slack","com.tinyspeck.slackmacgap"),
                            ("gmail","com.google.Gmail"), ("whatsapp","net.whatsapp.WhatsApp")] {
            frontmost = id + ".other"
            precondition(!hidden(family))
            frontmost = id
            precondition(hidden(family))
            frontmost = nil
            precondition(!hidden(family))
        }
        frontmost = "com.google.Chrome"
        precondition(!hidden("gmail"))
        frontmost = "com.apple.mail"
        precondition(!hidden("gmail"))
        prefs.values["Adaptive.MailApp"] = "local.testing.gmail"
        frontmost = "local.testing.gmail"
        precondition(hidden("gmail") && !hidden("slack") && !hidden("whatsapp"))
        precondition(sync.status["adaptiveSuppressed"] as? Int == 4)
        precondition(NotificationSync.handlesWebLinks(["CFBundleURLTypes":[["CFBundleURLSchemes":["HTTP","https"]]]]))
        precondition(!NotificationSync.handlesWebLinks(["CFBundleURLTypes":[["CFBundleURLSchemes":["mailto"]]]]))
        let menu = NSMenu()
        sync.appendMenu(to: menu)
        let sub = menu.item(withTitle: "Adaptive Notifications")!.submenu!
        let mail = sub.item(withTitle: "Gmail")!
        precondition(mail.state == .on && sub.item(withTitle: "Choose Gmail App…") != nil)
        _ = sync.perform(mail.action!, with: mail)
        let previous = reads
        precondition(!hidden("gmail") && reads == previous)
        _ = sync.perform(mail.action!, with: mail)
        precondition(hidden("gmail"))
        let reset = sub.item(withTitle: "Reset Gmail App")!
        _ = sync.perform(reset.action!, with: reset)
        precondition(!hidden("gmail"))
        print("Adaptive foreground matching, exact app IDs, Gmail selection, privacy and menu switches passed")
    }

    static func main() throws {
        adaptive()
        let sync = NotificationSync(preferences: MemoryPreferences()) { fatalError("Unexpected app lookup") }
        let replies = NotificationReplies()
        let categories = NotificationSync.categories
        precondition(categories.count == 3 && categories.allSatisfy { $0.options.contains(.customDismissAction) })
        let dismiss = NotificationReplies.dismissAction.identifier
        let close = UNNotificationDismissActionIdentifier
        let reply = NotificationReplies.category.actions[0].identifier
        precondition(NotificationReplies.dismissAction.options.contains(.authenticationRequired))
        let token = UUID().uuidString.lowercased(), replyToken = UUID().uuidString.lowercased()
        var frames = [[String: Any]]()
        sync.transmit = { frames.append($0); return true }
        replies.transmit = sync.transmit
        replies.enabled = true
        func request(_ capability: String? = token, canReply: Bool = false) -> UNNotificationRequest {
            let content = UNMutableNotificationContent()
            content.title = "Demo"
            content.body = "Generated message"
            replies.decorate(content, id: "sample", token: canReply ? replyToken : nil)
            sync.decorate(content, id: "sample", token: capability)
            let metadata = String(describing: content.userInfo)
            precondition(!metadata.contains(token) && !metadata.contains(replyToken))
            return UNNotificationRequest(identifier: "sample", content: content, trigger: nil)
        }
        precondition(request().content.categoryIdentifier.isEmpty)
        sync.configure(enabled: true, medium: "wifi")
        precondition(request(nil).content.categoryIdentifier.isEmpty)
        precondition(request("invalid").content.categoryIdentifier.isEmpty)
        let plain = request()
        let category = categories.first { $0.identifier == plain.content.categoryIdentifier }!
        precondition(category.actions.map(\.identifier) == [dismiss])
        precondition(!sync.submit(action: UNNotificationDefaultActionIdentifier, request: plain))
        precondition(!sync.submit(action: reply, request: plain) && frames.isEmpty)
        sync.submit(action: close, request: plain)
        sync.submit(action: dismiss, request: plain)
        precondition(frames.count == 1)
        let frame = frames[0], id = frame["id"] as! String
        precondition(frame.count == 4 && frame["kind"] as? String == "dismiss")
        precondition(frame["token"] as? String == token && UUID(uuidString: id)?.uuidString.lowercased() == id)
        precondition(abs(Int64(Date().timeIntervalSince1970 * 1000) - (frame["at"] as! Int64)) < 2000)
        sync.receive(["kind":"dismissResult","id":id,"ok":1])
        precondition(sync.status["dismissConfirmed"] as? Int == 0)
        sync.receive(["kind":"dismissResult","id":id,"ok":true])
        sync.receive(["kind":"dismissResult","id":id,"ok":true])
        precondition(sync.status["dismissConfirmed"] as? Int == 1)
        let both = request(canReply: true)
        precondition(both.content.categoryIdentifier == NotificationReplies.syncCategory.identifier)
        precondition(!sync.submit(action: reply, request: both))
        precondition(replies.submit(action: reply, request: both, text: "Generated reply"))
        precondition(frames.count == 2 && frames.last?["token"] as? String == replyToken)
        let again = request(canReply: true)
        precondition(sync.submit(action: dismiss, request: again))
        precondition(frames.count == 3 && frames.last?["token"] as? String == token)
        print("Mac custom dismiss and explicit actions, reply coexistence and one-shot acknowledgments passed")
        let old = request(), fresh = request()
        sync.submit(action: close, request: old)
        sync.remove("sample")
        sync.submit(action: close, request: fresh)
        let previous = request()
        sync.clear()
        sync.configure(enabled: true, medium: "wifi")
        sync.submit(action: close, request: previous)
        let banner = request()
        sync.suspend()
        sync.configure(enabled: true, medium: "bluetooth")
        sync.submit(action: close, request: banner)
        let rotated = UUID().uuidString.lowercased()
        sync.receive(["kind":"dismissRefresh","id":rotated,"token":token])
        sync.submit(action: close, request: banner)
        precondition(frames.count == 3)
        sync.receive(["kind":"dismissRefresh","id":token,"token":rotated])
        sync.submit(action: close, request: banner)
        precondition(frames.count == 4 && frames.last?["token"] as? String == rotated)
        sync.configure(enabled: false, medium: "bluetooth")
        sync.receive(["kind":"dismissResult","id":frames.last!["id"] as! String,"ok":true])
        precondition(sync.status["dismissConfirmed"] as? Int == 1)
        let diagnostics = String(decoding: try JSONSerialization.data(withJSONObject: sync.status), as: UTF8.self)
        for value in [id, rotated, replyToken, token, "Generated", "sample"] { precondition(!diagnostics.contains(value)) }
        print("Replacement, retraction, disabled state, reconnect, stale receipt and diagnostic privacy passed")
    }
}
