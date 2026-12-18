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
        let sync = NotificationSync(), photos = GalaxyPhotos(drop: drop), hotspot = GalaxyHotspot()
        let webcam = GalaxyWebcam()
        var thumbnail: [String:Any]?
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
        sync.transmit = wire
        webcam.transmit = wire
        webcam.configure(enabled: true, medium: medium)
        photos.transmit = wire
        hotspot.transmit = wire
        photos.configure(enabled: true, medium: medium)
        sync.configure(enabled: true, medium: medium)
        hotspot.configure(enabled: true)
        drop.received = { url, handedOff in
            if url.lastPathComponent == "Synthetic.jpg" {
                precondition(!handedOff && photos.status["photosSaved"] as? Int == 1)
                let bytes = try! Data(contentsOf: url)
                precondition(!bytes.isEmpty && bytes.base64EncodedString() == thumbnail?["data"] as? String)
                precondition(webcam.request() == (medium == "wifi"))
                if medium != "wifi" { exit(0) }
                return
            }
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
                        if let token = frame["dismissToken"] as? String {
                            sync.decorate(content, id: id, token: token)
                            let request = UNNotificationRequest(identifier: id, content: content, trigger: nil)
                            precondition(sync.submit(action: NotificationReplies.dismissAction.identifier, request: request))
                            return
                        }
                        replies.decorate(content, id: id, token: frame["replyToken"] as? String)
                        let request = UNNotificationRequest(identifier: id, content: content, trigger: nil)
                        precondition(replies.submit(action: NotificationReplies.category.actions[0].identifier,
                                                    request: request, text: "Acknowledged ✓"))
                    case "replyResult":
                        replies.receive(frame)
                        precondition(replies.status["repliesConfirmed"] as? Int == 1)
                    case "dismissResult":
                        sync.receive(frame)
                        precondition(sync.status["dismissConfirmed"] as? Int == 1)
                        hotspot.request()
                    case "hotspotResult":
                        hotspot.receive(frame)
                        if frame["reason"] as? String == "waiting" {
                            precondition(hotspot.status["hotspotWaiting"] as? Bool == true)
                        } else {
                            precondition(hotspot.status["hotspotWaiting"] as? Bool == false)
                            precondition(photos.requestRecent())
                        }
                    case "webcamState", "webcamFrame":
                        webcam.receive(frame)
                        if frame["state"] as? String == "stopped" {
                            precondition(webcam.status["webcamLive"] as? Bool == false)
                            exit(0)
                        }
                    case "photoThumb":
                        thumbnail = frame
                        photos.receive(frame)
                    case "photoResult":
                        photos.receive(frame)
                        if frame["reason"] as? String == "ready" {
                            precondition(photos.status["photoPreviews"] as? Int == 1)
                            precondition(photos.saveOriginal(thumbnail!["token"] as! String))
                        }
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
