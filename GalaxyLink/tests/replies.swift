import Foundation
import UserNotifications

// Construct requests in memory. No UNUserNotificationCenter, transport, or actual phone is used.
@main
enum ReplyChecks {
    static func main() throws {
        let replies = NotificationReplies()
        var sent = [[String: Any]](), feedback = [String]()
        replies.transmit = { sent.append($0); return true }
        replies.feedback = { feedback.append($0) }
        let actions = NotificationReplies.category.actions
        precondition(actions.count == 1 && actions[0] is UNTextInputNotificationAction)
        let action = actions[0].identifier
        precondition(actions[0].options.contains(.authenticationRequired))
        let token = UUID().uuidString.lowercased()
        let sample = "Thank you ✓"
        func request(_ capability: String? = token, _ body: String = "Test message") -> UNNotificationRequest {
            let content = UNMutableNotificationContent()
            content.title = "Messages"
            content.body = body
            replies.decorate(content, id: "example", token: capability)
            precondition(!String(describing: content.userInfo).contains(token))
            return UNNotificationRequest(identifier: "example", content: content, trigger: nil)
        }
        func send(_ request: UNNotificationRequest, _ text: String = sample) {
            precondition(replies.submit(action: action, request: request, text: text))
        }
        precondition(request().content.categoryIdentifier.isEmpty)
        replies.enabled = true
        precondition(request(nil).content.categoryIdentifier.isEmpty)
        precondition(request("bad-id").content.categoryIdentifier.isEmpty)
        precondition(request(token, "New notification").content.categoryIdentifier.isEmpty)
        let original = request()
        precondition(original.content.categoryIdentifier == NotificationReplies.category.identifier)
        precondition(!replies.submit(action: "other", request: original, text: sample))
        precondition(sent.isEmpty)
        send(original)
        precondition(sent.count == 1)
        let frame = sent[0]
        precondition(frame.count == 5 && frame["kind"] as? String == "reply")
        precondition(frame["token"] as? String == token && frame["text"] as? String == sample)
        let id = frame["id"] as! String
        precondition(UUID(uuidString: id)?.uuidString.lowercased() == id)
        precondition(abs(Int64(Date().timeIntervalSince1970 * 1000) - (frame["at"] as! Int64)) < 1000)
        send(original)
        precondition(sent.count == 1)
        replies.receive(["kind":"replyResult", "id":id, "ok":1, "reason":"sent"])
        replies.receive(["kind":"replyResult", "id":id, "ok":true, "reason":"unavailable"])
        precondition(replies.status["repliesConfirmed"] as? Int == 0)
        replies.receive(["kind":"replyResult", "id":id, "ok":true, "reason":"sent"])
        precondition(replies.status["repliesConfirmed"] as? Int == 1)
        replies.receive(["kind":"replyResult", "id":id, "ok":true, "reason":"sent"])
        precondition(replies.status["repliesConfirmed"] as? Int == 1)
        print("Mac authenticated text action, explicit submission, duplicate and acknowledgment checks passed")

        let stale = request(), replacement = request()
        send(stale)
        replies.remove("example")
        send(replacement)
        let beforeDisconnect = request()
        replies.clear()
        replies.enabled = true
        send(beforeDisconnect)
        send(request(), "  \n")
        send(request(), String(repeating: "🌐", count: 1025))
        send(request(), "abc\0")
        send(request(), "\u{200b}")
        precondition(sent.count == 1)
        send(request(), String(repeating: "🌐", count: 1024))
        precondition(sent.count == 2)
        let late = sent[1]["id"] as! String
        replies.timeout(late)
        precondition(feedback.last?.contains("unconfirmed") == true)
        replies.receive(["kind":"replyResult", "id":late, "ok":true, "reason":"sent"])
        precondition(replies.status["repliesConfirmed"] as? Int == 1)
        send(request())
        replies.receive(["kind":"replyResult", "id":sent[2]["id"] as! String, "ok":false, "reason":"blocked"])
        precondition(feedback.last?.contains("blocked") == true)
        replies.transmit = { _ in false }
        send(request())
        precondition(feedback.last?.contains("Reconnect") == true)
        let diagnostics = String(decoding: try JSONSerialization.data(withJSONObject: replies.status), as: UTF8.self)
        for privateValue in [token, id, late, sample, "Test message", "example"] {
            precondition(!diagnostics.contains(privateValue))
            precondition(!feedback.joined().contains(privateValue))
        }
        print("Mac reply invalidation, length, timeout, failure feedback and diagnostic privacy checks passed")
        replies.transmit = { sent.append($0); return true }
        let banner = request(), count = sent.count
        replies.suspend()
        replies.enabled = true
        send(banner)
        precondition(sent.count == count)
        let fresh = UUID().uuidString.lowercased()
        replies.receive(["kind":"replyRefresh","id":fresh,"token":token])
        send(banner)
        precondition(sent.count == count)
        replies.receive(["kind":"replyRefresh","id":token,"token":fresh])
        send(banner)
        send(banner)
        precondition(sent.count == count + 1 && sent.last?["token"] as? String == fresh)
        print("Original Mac banner requires a matching refresh after a route change and remains one-shot")
    }
}
