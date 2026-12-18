import AppKit

// Exercise the real panel without bringing a window to the foreground.
private extension GalaxyWebcam {
    func preparePreviewCheck() {
        window = makePreview()
        window!.setContentSize(window!.contentMinSize)
        precondition(stopButton?.title == "Cancel request" && instructionTitle?.isHidden == false)
    }

    func checkLivePreview() {
        let panel = window!
        panel.contentView!.layoutSubtreeIfNeeded()
        precondition(!panel.isVisible && panel.contentView!.bounds.size == panel.contentMinSize)
        precondition(stopButton?.title == "Stop webcam" && instructionTitle?.isHidden == true)
        precondition(image?.image != nil)
    }
}

// The physical camera, app permissions, extension and user session are untouched.
final class CameraBridge {
    static let shared = CameraBridge()
    let statusText = "Fixture only"
    var published = [Data]()
    var stops = 0
    func publish(_ jpeg: Data) { published.append(jpeg) }
    func stop() { stops += 1 }
}

@main enum WebcamTests {
    static func image(_ w: Int = 96, _ h: Int = 64) -> Data {
        let surface = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w*4,
                                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        surface.setFillColor(red: 0.15, green: 0.6, blue: 0.8, alpha: 1)
        surface.fill(CGRect(x: 0, y: 0, width: w, height: h))
        return NSBitmapImageRep(cgImage: surface.makeImage()!).representation(using: .jpeg, properties: [:])!
    }
    static func wait(_ check: () -> Bool) {
        let deadline = Date(timeIntervalSinceNow: 3)
        while !check() {
            precondition(Date() < deadline)
            _ = RunLoop.main.run(mode: .default, before: Date(timeIntervalSinceNow: 0.01))
        }
    }
    static func main() throws {
        _ = NSApplication.shared
        NSApp.setActivationPolicy(.prohibited)
        let camera = GalaxyWebcam(), sink = CameraBridge.shared
        var sent = [[String:Any]]()
        camera.transmit = { sent.append($0); return true }
        let jpeg = image()
        let menu = NSMenu()
        menu.autoenablesItems = false
        precondition(!camera.request())
        for route in ["mobile","bluetooth",""] {
            camera.configure(enabled: true,medium: route)
            precondition(!camera.request())
            menu.removeAllItems()
            camera.appendMenu(to: menu)
            precondition(menu.items.first?.isEnabled == false)
        }
        precondition(sent.isEmpty)
        camera.configure(enabled: true,medium: "wifi")
        precondition(camera.request() && !camera.request())
        camera.preparePreviewCheck()
        let id = sent[0]["id"] as! String
        precondition(sent[0]["seq"] as? Int == 0 && sent[0]["action"] as? String == "start")
        func live(_ id: String) {
            camera.receive(["kind":"webcamState","id":id,"state":"live"])
        }
        func frame(_ id: String, _ data: Data, _ n: Any) {
            let packet: [String:Any] = ["kind":"webcamFrame","id":id,"seq":n,"data":data.base64EncodedString()]
            let wire = try! JSONSerialization.data(withJSONObject: packet)
            camera.receive(try! JSONSerialization.jsonObject(with: wire) as! [String:Any])
        }
        live(UUID().uuidString.lowercased())
        precondition(camera.status["webcamLive"] as? Bool == false)
        frame(id,jpeg,1)
        precondition(sent.count == 1 && sink.published.isEmpty)
        live(id)
        frame(id,jpeg,true)
        frame(id,jpeg,2)
        frame(id,jpeg,1)
        frame(id,jpeg,1)
        wait { sink.published.count == 1 }
        precondition(sink.published == [jpeg] && sent.count == 2)
        precondition(sent[1]["seq"] as? Int == 1 && sent[1]["action"] as? String == "ack")
        precondition(sent[1]["id"] as? String == id)
        precondition(!String(describing: camera.status).contains(id))
        frame(id,jpeg,1)
        let portrait = image(480,640)
        frame(id,portrait,2)
        wait { sink.published.count == 2 }
        precondition(sink.published.last == portrait)
        camera.checkLivePreview()
        frame(id,jpeg,3)
        camera.stop()
        precondition(sent.last?["action"] as? String == "stop" && sent.last?["seq"] as? Int == 0)
        RunLoop.current.run(until: Date(timeIntervalSinceNow: 0.08))
        precondition(sink.published.count == 2 && sink.stops == 1)
        print("Mac Wi-Fi gating, request binding, acknowledgments, portrait JPEG and pending decode cancellation passed")

        for invalid in [Data([1,2,3]), Data(jpeg.dropLast()), image(641,480)] {
            precondition(camera.request())
            let next = sent.last!["id"] as! String
            let stopped = sink.stops
            live(next)
            frame(next,invalid,1)
            wait { sink.stops > stopped }
            precondition(sink.published.count == 2 && sent.last?["action"] as? String == "stop")
        }
        precondition(camera.request())
        camera.expire(now: ProcessInfo.processInfo.systemUptime + 90)
        precondition(camera.status["webcamRequested"] as? Bool == false && sent.last?["action"] as? String == "stop")
        precondition(camera.request())
        let last = sent.last!["id"] as! String
        live(last)
        camera.configure(enabled: true, medium: "mobile")
        frame(last,jpeg,1)
        precondition(!camera.request() && camera.status["webcamLive"] as? Bool == false)
        camera.clear()
        precondition(sink.published.count == 2)
        print("Mac malformed, truncated, oversized and stale frame rejection, timeout and route loss passed")
    }
}
