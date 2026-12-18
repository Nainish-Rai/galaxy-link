import AppKit

@main
struct ControlsTests {
    static func main() throws {
        _ = NSApplication.shared
        let controls = PhoneControls()
        var frames: [[String: Any]] = []
        var banners: [Bool] = []
        var ids: Set<String> = []
        controls.transmit = { frame in frames.append(frame); return true }
        controls.banner = { show in banners.append(show) }
        controls.preferences(alerts: true, previews: true)
        func menu() -> NSMenu {
            let menu = NSMenu()
            menu.autoenablesItems = false
            controls.appendMenu(to: menu)
            return menu
        }
        func verify(_ action: PhoneControls.Action, _ target: String? = nil) -> String {
            let frame = frames.last!
            let id = frame["id"] as! String
            precondition(UUID(uuidString: id) != nil && ids.insert(id).inserted)
            precondition(frame["kind"] as? String == "control")
            precondition(frame["action"] as? String == action.rawValue)
            let token = frame["target"] as! String
            precondition(target == nil ? UUID(uuidString: token) != nil && token != id : target == token)
            let at = frame["at"] as! Int64
            precondition(abs(at - Int64(Date().timeIntervalSince1970 * 1000)) < 2000)
            return id
        }
        func ack(_ id: String, _ ok: Bool = true) {
            controls.receive(["kind": "controlResult", "id": id, "ok": ok, "message": "Rejected by phone"])
        }
        func call(_ state: String, _ target: String) {
            controls.receive(["kind": "call", "enabled": true, "target": target,
                              "state": state, "canAnswer": true, "canDecline": true, "canHangup": true])
        }
        let player = UUID().uuidString.lowercased()
        var media: [String: Any] = [
            "kind": "media", "enabled": true, "target": player, "active": true, "playing": true,
            "canPause": true, "canPrevious": false, "canPlay": true, "canNext": true,
            "title": "Private song", "artist": "Private artist"
        ]
        let json = try JSONSerialization.data(withJSONObject: media)
        controls.receive(try JSONSerialization.jsonObject(with: json) as! [String: Any])
        controls.receive(["kind": "control", "action": "ring"])
        precondition(frames.isEmpty)
        precondition(controls.choice(.mediaPlay) == nil && controls.choice(.mediaPrevious) == nil)
        let playingMenu = menu()
        precondition(playingMenu.item(withTitle: "Private song")?.subtitle == "Private artist")
        let buttons = playingMenu.item(withTitle: "Media controls")!.view!.subviews.first as! NSSegmentedControl
        precondition(buttons.segmentCount == 2 && buttons.toolTip(forSegment: 0) == "Pause")
        // Momentary segments only carry a selection during an actual mouse event.
        buttons.trackingMode = .selectOne
        buttons.selectedSegment = 0
        precondition(buttons.sendAction(buttons.action!, to: buttons.target))
        let pause = verify(.mediaPause, player)
        precondition(controls.choice(.mediaNext) == nil)
        ack(UUID().uuidString)
        precondition(controls.choice(.mediaNext) == nil)
        ack(pause)
        ack(pause)
        precondition(controls.status["controlsConfirmed"] as? Int == 1)
        let oldChoice = controls.choice(.mediaNext)!
        let otherPlayer = UUID().uuidString
        media["target"] = otherPlayer
        media["playing"] = false
        media["canPrevious"] = true
        controls.receive(media)
        controls.perform(oldChoice)
        precondition(frames.count == 1)
        controls.perform(controls.choice(.mediaPlay)!)
        let play = verify(.mediaPlay, otherPlayer)
        controls.timeout(play)
        precondition(menu().item(withTitle: "No confirmation from your phone") != nil)
        ack(play)
        precondition(frames.count == 2 && controls.status["controlsConfirmed"] as? Int == 1)
        controls.perform(controls.choice(.mediaPrevious)!)
        ack(verify(.mediaPrevious, otherPlayer), false)
        precondition(menu().item(withTitle: "Rejected by phone") != nil)
        let diagnostic = String(decoding: try JSONSerialization.data(withJSONObject: controls.status), as: UTF8.self)
        for value in ["Rejected", "Private", player, otherPlayer, pause, play] {
            precondition(!diagnostic.contains(value))
        }
        controls.preferences(alerts: true, previews: false)
        controls.receive(media)
        precondition(menu().item(withTitle: "Paused on Galaxy")?.subtitle == nil)
        controls.perform(controls.choice(.mediaNext)!)
        let next = verify(.mediaNext, otherPlayer)
        controls.receive(["kind": "media", "enabled": false])
        ack(next)
        precondition(controls.status["controlsConfirmed"] as? Int == 1)
        precondition(controls.choice(.mediaNext) == nil)
        media["target"] = "invalid"
        controls.receive(media)
        precondition(controls.choice(.mediaPlay) == nil)
        controls.receive(["kind": "finder", "enabled": 1, "ringing": false])
        precondition(controls.choice(.ring) == nil)
        controls.receive(["kind": "finder", "enabled": true, "ringing": false])
        let find = menu().item(withTitle: "Find My Phone")!
        precondition(NSApp.sendAction(find.action!, to: find.target, from: find))
        let ring = verify(.ring)
        let siren = frames.last!["target"] as! String
        let ringing: [String: Any] = ["kind": "finder", "enabled": true, "ringing": true, "target": siren]
        precondition(controls.choice(.ring) == nil)
        controls.receive(ringing)
        controls.expireRing(target: UUID().uuidString, generation: 0)
        controls.perform(controls.choice(.stopRing)!)
        let stop = verify(.stopRing, siren)
        ack(stop)
        ack(ring)
        controls.expireRing(target: siren, generation: 0)
        precondition(controls.choice(.stopRing) == nil && controls.choice(.ring) != nil)
        let incoming = UUID().uuidString
        call("ringing", incoming)
        let oldCall = controls.choice(.answer)!
        precondition(controls.choice(.hangup) == nil && controls.choice(.ring) == nil)
        let updated = UUID().uuidString
        call("ringing", updated)
        controls.perform(oldCall)
        precondition(banners == [true] && frames.count == 6)
        controls.handsFreeCall = true
        precondition(controls.choice(.answer) == nil && controls.choice(.decline) == nil)
        controls.handsFreeCall = false
        controls.perform(controls.choice(.answer)!)
        ack(verify(.answer, updated))
        let active = UUID().uuidString
        call("active", active)
        precondition(banners == [true, false] && controls.choice(.decline) == nil)
        controls.perform(controls.choice(.hangup)!)
        ack(verify(.hangup, active))
        call("idle", "")
        controls.preferences(alerts: false, previews: false)
        call("ringing", incoming)
        precondition(banners == [true, false])
        controls.perform(controls.choice(.decline)!)
        ack(verify(.decline, incoming))
        controls.receive(["kind": "call", "enabled": false])
        precondition(controls.choice(.answer) == nil)
        controls.receive(ringing)
        let oldStop = controls.choice(.stopRing)!
        controls.clear()
        precondition(menu().items.isEmpty)
        controls.receive(ringing)
        controls.perform(oldStop)
        precondition(frames.count == 9)
        controls.transmit = { _ in false }
        controls.perform(controls.choice(.stopRing)!)
        precondition(menu().item(withTitle: "Phone unavailable") != nil)
        precondition(controls.status["controlsSent"] as? Int == 9)
        print("Mac controls passed all nine simulated actions, capability guards, menu dispatch, privacy and handoff")
    }
}
