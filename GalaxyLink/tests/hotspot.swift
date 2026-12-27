import AppKit

@main enum Checks {
    static func main() {
        var policy = HotspotOffer()
        policy.observe(wifi: false, now: 0)
        precondition(!policy.take(connected: true, now: 9))
        policy.observe(wifi: true, now: 10)
        policy.observe(wifi: false, now: 18)
        precondition(!policy.take(connected: true, now: 25))
        policy.observe(wifi: true, now: 25)
        precondition(!policy.take(connected: true, now: 30))
        policy.observe(wifi: false, now: 40)
        precondition(!policy.take(connected: false, now: 50))
        precondition(policy.take(connected: true, now: 65))
        precondition(!policy.take(connected: true, now: 66))
        policy.observe(wifi: true, now: 67)
        policy.observe(wifi: false, now: 68)
        precondition(!policy.take(connected: true, now: 205))
        print("Hotspot offers wait for a sustained Wi-Fi loss and an authenticated fallback")
        let app = GalaxyHotspot()
        var frames = [[String:Any]]()
        app.transmit = { frames.append($0); return true }
        app.request()
        precondition(frames.isEmpty)
        app.configure(enabled:true)
        app.request()
        app.request()
        precondition(frames.count == 1 && frames[0].count == 3 && frames[0]["kind"] as? String == "hotspot")
        let id = frames[0]["id"] as! String
        func result(_ value: String, _ key: String) {
            app.receive(["kind":"hotspotResult", "id":key, "reason":value])
        }
        result("opened","wrong")
        result("waiting",id)
        result("unrecognized",id)
        precondition(app.status["hotspotWaiting"] as? Bool == true)
        result("opened",id)
        precondition(app.status["hotspotWaiting"] as? Bool == false)
        let menu = NSMenu()
        app.appendMenu(to:menu)
        precondition(menu.item(at:0)?.subtitle?.contains("Turn on Mobile Hotspot") == true)
        app.request()
        result("opened",id)
        precondition(app.status["hotspotWaiting"] as? Bool == true)
        app.clear()
        app.request()
        precondition(frames.count == 2 && app.status["hotspotWaiting"] as? Bool == false)
        print("Explicit requests, duplicate suppression, settings-open feedback and late messages passed")
    }
}
