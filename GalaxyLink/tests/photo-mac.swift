import AppKit
import CryptoKit
import ImageIO
import UniformTypeIdentifiers

@main enum PhotoChecks {
    typealias Frame = [String: Any]
    static func id() -> String { UUID().uuidString.lowercased() }
    static func wait(_ condition: () -> Bool) {
        let limit = Date().addingTimeInterval(3)
        while !condition() {
            precondition(Date() < limit, "File transfer stalled")
            _ = RunLoop.current.run(mode: .default, before: Date().addingTimeInterval(0.005))
        }
    }

    static func image(_ type: UTType = .jpeg, width: Int = 72) -> Data {
        let context = CGContext(data: nil, width: width, height: 40, bitsPerComponent: 8, bytesPerRow: 0,
                                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
        context.setFillColor(red: 0, green: 0.6, blue: 1, alpha: 1)
        context.fill(CGRect(x: 0, y: 0, width: width, height: 40))
        let bytes = NSMutableData()
        let output = CGImageDestinationCreateWithData(bytes, type.identifier as CFString, 1, nil)!
        CGImageDestinationAddImage(output, context.makeImage()!, nil)
        precondition(CGImageDestinationFinalize(output))
        return bytes as Data
    }

    static func main() throws {
        let fm = FileManager.default
        let root = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
        let gallery = root.appendingPathComponent("Chosen folder", isDirectory: true)
        try fm.createDirectory(at: gallery, withIntermediateDirectories: false)
        let drop = UniversalDrop(downloads: root), photos = GalaxyPhotos(drop: drop)
        var requests = [Frame](), replies = [Frame](), paths = [URL]()
        photos.transmit = { requests.append($0); return true }
        drop.transmit = { replies.append($0); return true }
        drop.received = { url, document in precondition(!document); paths.append(url) }
        func connect() {
            drop.configure(enabled: true, medium: "wifi")
            photos.configure(enabled: true, medium: "wifi")
        }
        func last(_ action: String) -> String {
            let r = requests.last!
            precondition(r.count == 5 && r["kind"] as? String == "photoRequest" && r["action"] as? String == action)
            precondition(r["at"] is Int64 && (action == "download" || r["token"] as? String == ""))
            let request = r["id"] as! String
            precondition(UUID(uuidString: request)?.uuidString.lowercased() == request)
            return request
        }
        func result(_ request: String, _ reason: String) {
            photos.receive(["kind": "photoResult", "id": request, "reason": reason])
        }
        func pending() -> Bool { photos.status["photoPending"] as! Bool }
        func count() -> Int { photos.status["photoPreviews"] as! Int }
        func start(_ request: String, _ name: String, _ size: Int) {
            drop.receive(["kind": "dropStart", "id": request, "document": false, "size": size, "name": name])
        }
        func transfer(_ request: String, _ name: String, _ bytes: Data, success: Bool) {
            replies.removeAll()
            start(request, name, bytes.count)
            wait { !replies.isEmpty }
            precondition(replies.last?["offset"] as? Int == 0)
            drop.receive(["kind": "dropChunk", "id": request, "offset": 0, "data": bytes.base64EncodedString()])
            wait { replies.count == 2 }
            precondition(replies.last?["offset"] as? Int == bytes.count)
            let hash = SHA256.hash(data: bytes).map { String(format:"%02x", $0) }.joined()
            drop.receive(["kind": "dropEnd", "id": request, "sha256": hash])
            wait { replies.count == 3 }
            if success {
                precondition(replies.last?["done"] as? Bool == true)
                precondition(try! Data(contentsOf: paths.last!) == bytes)
            } else { precondition(replies.last?["kind"] as? String == "dropCancel") }
        }

        let jpeg = image()
        precondition(!photos.takePhoto() && !photos.requestRecent() && requests.isEmpty)
        connect()
        let menu = NSMenu()
        menu.autoenablesItems = false
        photos.appendMenu(to: menu)
        for title in ["Take Photo with Galaxy", "Recent Photos…"] {
            precondition(menu.item(withTitle: title)?.isEnabled == true)
        }
        precondition(photos.takePhoto(in: gallery))
        let camera = last("camera")
        precondition(!photos.requestRecent() && !photos.takePhoto())
        // Another file on the same paired connection never receives the Finder grant.
        transfer(id(), "other.txt", Data("sample".utf8), success: true)
        precondition(paths.last!.deletingLastPathComponent().lastPathComponent == "Galaxy Link")
        let collision = gallery.appendingPathComponent("Camera.jpg")
        try Data([8]).write(to: collision)
        result(camera, "sending")
        transfer(camera, "Camera.jpg", jpeg, success: true)
        precondition(!pending() && paths.last!.path == gallery.appendingPathComponent("Camera (2).jpg").path)
        precondition(try! Data(contentsOf: collision) == Data([8]))
        precondition((try! paths.last!.resourceValues(forKeys: [.quarantinePropertiesKey])).quarantineProperties != nil)
        start(camera, "Camera.jpg", jpeg.count)
        precondition(replies.last?["reason"] as? String == "invalid")
        print("Camera request and menus passed. Only the requested photo used the pinned folder, with quarantine and no overwrite.")

        for (name, data) in [("broken.jpg", Data("not an image".utf8)), ("wrong.png", jpeg)] {
            precondition(photos.takePhoto(in: gallery))
            transfer(last("camera"), name, data, success: false)
            precondition(!pending() && !fm.fileExists(atPath: gallery.appendingPathComponent(name).path))
        }
        for name in ["../bad.jpg", "camera.app", "wrong.txt"] {
            precondition(photos.takePhoto(in: gallery))
            start(last("camera"), name, jpeg.count)
            precondition(!pending() && replies.last?["reason"] as? String == "invalid")
        }
        let alias = root.appendingPathComponent("Alias", isDirectory: true)
        try fm.createSymbolicLink(at: alias, withDestinationURL: gallery)
        precondition(!photos.takePhoto(in: alias))
        let package = root.appendingPathComponent("Example.app", isDirectory: true)
        try fm.createDirectory(at: package, withIntermediateDirectories: false)
        precondition(!photos.takePhoto(in: package))
        precondition(photos.takePhoto(in: gallery))
        try fm.moveItem(at: gallery, to: root.appendingPathComponent("Moved"))
        try fm.createDirectory(at: gallery, withIntermediateDirectories: false)
        replies.removeAll()
        start(last("camera"), "moved.jpg", jpeg.count)
        wait { !replies.isEmpty }
        precondition(!pending() && replies.last?["reason"] as? String == "storage")
        precondition(try! fm.contentsOfDirectory(atPath: gallery.path).isEmpty)
        print("Image type, corrupt image, path traversal, replays, directory substitution and symlink guards passed")

        let token = id()
        func thumb(_ request: String, _ token: String, _ bytes: Data) {
            photos.receive(["kind": "photoThumb", "id": request, "token": token, "data": bytes.base64EncodedString()])
        }
        precondition(photos.requestRecent())
        let recent = last("recent")
        result(id(), "ready")
        precondition(pending())
        thumb(id(), id(), jpeg)
        thumb(recent, id(), Data(repeating: 45, count: 24577))
        thumb(recent, id(), image(.png))
        thumb(recent, id(), image(width: 1500))
        thumb(recent, "malformed", jpeg)
        thumb(recent, token, jpeg)
        thumb(recent, token, jpeg)
        precondition(!photos.saveOriginal(token) && count() == 0)
        result(recent, "ready")
        precondition(!pending() && count() == 1 && !photos.saveOriginal(id()))
        let diagnostics = String(describing: photos.status)
        for secret in [token, recent, gallery.path, jpeg.base64EncodedString()] { precondition(!diagnostics.contains(secret)) }
        precondition(photos.saveOriginal(token))
        let denied = last("download")
        result(denied, "denied")
        precondition(!pending() && photos.saveOriginal(token))
        let download = last("download")
        precondition(requests.last?["token"] as? String == token && download != denied)
        transfer(download, "Photo.png", image(.png), success: true)
        precondition(paths.last!.deletingLastPathComponent().lastPathComponent == "Galaxy Link")
        precondition(!pending() && !photos.saveOriginal(token) && count() == 0)
        print("Recent Photos accepted valid thumbnails only, protected tokens, retried a denied request and downloaded the original")

        precondition(photos.requestRecent())
        for _ in 1...15 { thumb(last("recent"), id(), jpeg) }
        result(last("recent"), "ready")
        precondition(count() == 12)
        photos.expire(now: Date().addingTimeInterval(302))
        precondition(count() == 0)
        precondition(photos.takePhoto())
        let expired = last("camera")
        photos.expire(now: Date().addingTimeInterval(212))
        precondition(!pending() && requests.last?["kind"] as? String == "dropCancel")
        precondition(requests.last?["id"] as? String == expired && requests.last?["reason"] as? String == "timeout")
        start(expired, "stale.jpg", jpeg.count)
        precondition(replies.last?["kind"] as? String == "dropCancel")
        precondition(photos.requestRecent())
        let canceled = last("recent")
        let cancelMenu = NSMenu()
        photos.appendMenu(to: cancelMenu)
        let cancel = cancelMenu.item(withTitle: "Cancel Photo Request")!
        _ = photos.perform(cancel.action!, with: cancel)
        precondition(!pending() && requests.last?["kind"] as? String == "dropCancel")
        precondition(requests.last?["id"] as? String == canceled && requests.last?["reason"] as? String == "canceled")
        thumb(canceled, id(), jpeg)
        result(canceled, "ready")
        precondition(count() == 0)
        precondition(photos.takePhoto())
        let old = last("camera")
        photos.clear()
        drop.clear()
        connect()
        result(old, "sending")
        start(old, "old.jpg", jpeg.count)
        precondition(!pending() && replies.last?["kind"] as? String == "dropCancel")
        precondition(photos.takePhoto(in: gallery))
        replies.removeAll()
        let interrupted = last("camera")
        start(interrupted, "interrupted.jpg", jpeg.count)
        wait { !replies.isEmpty }
        precondition(drop.receivingPhoto(interrupted))
        photos.clear()
        drop.clear()
        precondition(!pending() && replies.count == 1 && replies.first?["kind"] as? String == "dropAck")
        wait { (try? fm.contentsOfDirectory(atPath: gallery.path).isEmpty) == true }
        connect()
        start(interrupted, "stale.jpg", jpeg.count)
        precondition(replies.last?["kind"] as? String == "dropCancel")
        precondition(photos.status["photosSaved"] as? Int == 2)
        print("Preview count, expiry, late transfer, route loss and menu privacy checks passed")
    }
}
