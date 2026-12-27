import AppKit

@main
enum WebHandoffTests {
    static func main() throws {
        _ = NSApplication.shared
        let url = "https://example.org:8443/read?q=a%20b&c=two#part"
        let address = HandoffAddress(url)!
        precondition(address.origin == "https://example.org:8443" && address.url.absoluteString == url)
        precondition(HandoffAddress("http://[::1]/") != nil)
        precondition(HandoffAddress("HTTPS://example.org/ABC")?.url.absoluteString == "https://example.org/ABC")
        precondition(HandoffAddress("https://example.org/🍋")?.url.absoluteString.hasSuffix("%F0%9F%8D%8B") == true)
        for invalid in ["","file:///tmp/a","javascript:alert(1)","intent://a","content://a",
                        "https:foo","https://","https://user@example.org/","https://user:pass@example.org",
                        "http://a:65536","https://a:","https://a:0","https://a%2fb/","https://a\\@b/",
                        "https://a/\u{202e}hidden","https://a/\nfoo","https://a/%0D","https://a/%00","https://a/%xx",
                        "https://a/path x","https://a/"+String(repeating: "z",count: 4096)] {
            precondition(HandoffAddress(invalid) == nil, invalid)
        }
        let agent = WebHandoff()
        var frames: [[String: Any]] = []
        agent.transmit = { frames.append($0); return true }
        func menu() -> NSMenu {
            let menu = NSMenu()
            menu.autoenablesItems = false
            agent.appendMenu(to: menu)
            return menu
        }
        precondition(!agent.submit(address) && frames.isEmpty)
        agent.configure(enabled: true)
        precondition(agent.submit(address) && !agent.submit(address) && frames.count == 1)
        let id = frames[0]["id"] as! String
        precondition(UUID(uuidString:id)?.uuidString.lowercased() == id)
        precondition(frames[0].count == 4 && frames[0]["url"] as? String == url)
        func respond(_ id: String, _ ok: Any) {
            agent.receive(["kind":"handoffResult", "id":id, "ok":ok])
        }
        respond(UUID().uuidString.lowercased(),true)
        respond(id,1)
        precondition(agent.status["webpagesSent"] as? Int == 0)
        respond(id,true)
        precondition(agent.status["webpagesSent"] as? Int == 1)
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        func incoming(_ id: String, _ raw: String, _ at: Int64) throws -> Bool {
            let frame: [String:Any] = ["kind":"handoff","id":id,"at":at,"url":raw]
            let count = frames.count
            let bytes = try JSONSerialization.data(withJSONObject:frame)
            agent.receive(try JSONSerialization.jsonObject(with:bytes) as! [String:Any])
            precondition(frames.count == count + 1)
            let result = frames.last!
            precondition(result["kind"] as? String == "handoffResult" && result["id"] as? String == id && result.count == 3)
            return result["ok"] as! Bool
        }
        let other = UUID().uuidString.lowercased()
        var accepted = try incoming(other,url,now-31000)
        precondition(!accepted)
        accepted = try incoming(other,url,now+10000)
        precondition(!accepted)
        accepted = try incoming(other,"file:///tmp/a",now)
        precondition(!accepted)
        accepted = try incoming(other,url,now)
        precondition(accepted && menu().item(withTitle:"Continue from Galaxy…") != nil)
        accepted = try incoming(UUID().uuidString.lowercased(),url,now)
        precondition(!accepted)
        let record = String(decoding:try JSONSerialization.data(withJSONObject:agent.status),as:UTF8.self)
        precondition(!record.contains("example.") && !record.contains(id) && !record.contains(other))
        precondition(!agent.handleNotification("unrelated"))
        agent.suspend()
        precondition(!agent.submit(address) && menu().item(withTitle:"Continue from Galaxy…") != nil)
        agent.configure(enabled:true)
        precondition(agent.status["webpagePending"] as? Bool == true)
        agent.configure(enabled:false)
        precondition(menu().numberOfItems == 0 && agent.status["webpagePending"] as? Bool == false)
        agent.configure(enabled:true)
        accepted = try incoming(other,url,now)
        precondition(!accepted)
        precondition(agent.status["webpagesReceived"] as? Int == 1)
        print("Mac Handoff URL safety, acknowledgment, menu, privacy, replay and disconnect guards passed")
    }
}
