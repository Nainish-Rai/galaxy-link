import Foundation
import UserNotifications

@main enum Fixture {
    static func main() throws {
        let args = CommandLine.arguments
        let root = URL(fileURLWithPath: args[1], isDirectory: true)
        let medium = args[2]
        let document = medium == "mobile"
        let plain = Data("Continuation \u{2192} Galaxy\n".utf8)
        let original = document ? plain : Data(repeating: 255, count: medium == "wifi" ? 0 : 172099)
        let name = document ? "café.txt" : "Sample.bin"
        let source = root.appendingPathComponent(name)
        try original.write(to: source)
        let drop = UniversalDrop(downloads: root)
        let web = WebHandoff(), replies = NotificationReplies()
        web.configure(enabled: true)
        replies.enabled = true
        drop.configure(enabled: true, medium: medium)
        drop.documentsEnabled = true
        let wire: ([String: Any]) -> Bool = { frame in
            var data = try! JSONSerialization.data(withJSONObject: frame)
            data.append(10)
            FileHandle.standardOutput.write(data)
            return true
        }
        drop.transmit = wire
        web.transmit = wire
        replies.transmit = wire
        drop.received = { url, handedOff in
            precondition(handedOff == document && url.lastPathComponent == name)
            let returned = try! Data(contentsOf: url)
            precondition(returned == original)
            precondition(drop.status["dropSent"] as? Int == 1 && drop.status["dropReceived"] as? Int == 1)
            precondition(web.submit(HandoffAddress("https://example.invalid/page?q=one%20two&x=3#section")!))
        }
        DispatchQueue.global().async {
            while let line = readLine() {
                let frame = try! JSONSerialization.jsonObject(with: Data(line.utf8)) as! [String:Any]
                DispatchQueue.main.async {
                    switch frame["kind"] as! String {
                    case "handoff", "handoffResult":
                        web.receive(frame)
                    case "notice":
                        precondition(web.status["webpagesSent"] as? Int == 1 && web.status["webpagePending"] as? Bool == true)
                        let content = UNMutableNotificationContent()
                        content.body = frame["body"] as! String
                        let id = frame["id"] as! String
                        replies.decorate(content, id: id, token: frame["replyToken"] as? String)
                        let request = UNNotificationRequest(identifier: id, content: content, trigger: nil)
                        precondition(replies.submit(action: NotificationReplies.category.actions[0].identifier,
                                                    request: request, text: "Acknowledged ✓"))
                    case "replyResult":
                        replies.receive(frame)
                        precondition(replies.status["repliesConfirmed"] as? Int == 1)
                        exit(0)
                    default: drop.receive(frame)
                    }
                }
            }
        }
        precondition(document ? drop.sendDocument(source) : drop.sendFiles([source]))
        DispatchQueue.main.asyncAfter(deadline: .now() + 15) { fatalError("Sharing stalled") }
        RunLoop.main.run()
    }
}
