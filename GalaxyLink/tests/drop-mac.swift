import AppKit
import CryptoKit

private final class Drag: NSObject, NSDraggingInfo {
    let draggingPasteboard = NSPasteboard.withUniqueName()
    var draggingSourceOperationMask: NSDragOperation = .copy
    var draggingDestinationWindow: NSWindow? { nil }
    var draggingLocation: NSPoint { .zero }
    var draggedImageLocation: NSPoint { .zero }
    var draggedImage: NSImage? { nil }
    var draggingSource: Any? { nil }
    var draggingSequenceNumber: Int { 1 }
    var draggingFormation: NSDraggingFormation = .default
    var animatesToDestination = false
    var numberOfValidItemsForDrop = 1
    var springLoadingHighlight: NSSpringLoadingHighlight { .none }
    func resetSpringLoading() {}
    func slideDraggedImage(to screenPoint: NSPoint) {}
    func enumerateDraggingItems(options: NSDraggingItemEnumerationOptions, for view: NSView?, classes: [AnyClass],
                                searchOptions: [NSPasteboard.ReadingOptionKey: Any],
                                using block: (NSDraggingItem, Int, UnsafeMutablePointer<ObjCBool>) -> Void) {}
}

private final class TestButton: NSStatusBarButton {
    var clicked = false
    override func mouseDown(with event: NSEvent) { clicked = true }
}

@main
enum DropMacTests {
    typealias Frame = [String: Any]

    static func wait(_ name: String, until condition: () -> Bool) {
        let deadline = Date(timeIntervalSinceNow: 5)
        repeat {
            if condition() { return }
            _ = RunLoop.main.run(mode: .default, before: Date(timeIntervalSinceNow: 0.01))
        } while Date() < deadline
        fatalError("No confirmation for \(name)")
    }

    static func serialized(_ frame: Frame) -> Frame {
        let encoded = try! JSONSerialization.data(withJSONObject: frame)
        return try! JSONSerialization.jsonObject(with: encoded) as! Frame
    }

    static func pair(_ folder: URL, medium: String) throws {
        let fm = FileManager.default
        let a = folder.appendingPathComponent("\(medium) A")
        let b = folder.appendingPathComponent("\(medium) B")
        try fm.createDirectory(at: a, withIntermediateDirectories: false)
        try fm.createDirectory(at: b, withIntermediateDirectories: false)
        let first = UniversalDrop(downloads: a), second = UniversalDrop(downloads: b)
        let file = a.appendingPathComponent("A sample – ◇.txt")
        let empty = a.appendingPathComponent("Empty.txt")
        let other = b.appendingPathComponent("Reverse.bin")
        let data = Data(String(repeating: "Hello, world!\n", count: 14200).utf8)
        try data.write(to: file)
        try Data().write(to: empty)
        try Data([0, 255, 32]).write(to: other)
        precondition(!first.sendFiles([file]))
        first.configure(enabled: true, medium: medium)
        second.configure(enabled: true, medium: medium)
        precondition(!first.sendDocument(file))
        first.documentsEnabled = true
        second.documentsEnabled = true
        var receivedA: [URL] = [], receivedB: [URL] = [], docs: [Bool] = []
        first.received = { url, doc in
            precondition(!doc && Thread.isMainThread)
            receivedA.append(url)
        }
        second.received = { url, doc in
            precondition(Thread.isMainThread)
            receivedB.append(url)
            docs.append(doc)
        }
        var biggest = 0, chunks = 0
        first.transmit = { [weak second] f in
            precondition(Thread.isMainThread)
            if f["kind"] as? String == "dropChunk" {
                let data = Data(base64Encoded: f["data"] as! String)!
                biggest = max(biggest, data.count)
                chunks += 1
            }
            second?.receive(serialized(f))
            return true
        }
        second.transmit = { [weak first] f in
            precondition(Thread.isMainThread)
            first?.receive(serialized(f))
            return true
        }
        precondition(first.sendFiles([file, empty]))
        precondition(first.sendDocument(file))
        precondition(second.sendFiles([other]))
        wait("two-way copies on \(medium)") { receivedA.count == 1 && receivedB.count == 3 }
        precondition(first.status["dropSent"] as? Int == 3 && second.status["dropSent"] as? Int == 1)
        precondition(first.status["dropReceived"] as? Int == 1 && second.status["dropReceived"] as? Int == 3)
        precondition(docs == [false, false, true])
        precondition(biggest == (medium == "bluetooth" ? 4096 : 32768) && chunks > 10)
        precondition(receivedB[0].lastPathComponent == file.lastPathComponent)
        precondition(receivedB[2].lastPathComponent == "A sample – ◇ (2).txt")
        precondition(try! Data(contentsOf: receivedA[0]) == Data([0, 255, 32]))
        precondition(try! Data(contentsOf: receivedB[0]) == data)
        precondition(try! Data(contentsOf: receivedB[1]).isEmpty)
        precondition(try! Data(contentsOf: receivedB[2]) == data)
        precondition(DropDocument.viewer(for: receivedB[2]) == "com.apple.TextEdit")
        precondition(DropDocument.viewer(for: receivedA[0]) == nil)
        let resources = try receivedB[0].resourceValues(forKeys: [.quarantinePropertiesKey])
        precondition(resources.quarantineProperties != nil)
        let diagnostics = String(decoding: try JSONSerialization.data(withJSONObject: second.status), as: UTF8.self)
        precondition(!diagnostics.contains("sample") && !diagnostics.contains("Reverse") && !diagnostics.contains("Hello"))
        let menu = NSMenu()
        menu.autoenablesItems = false
        second.appendMenu(to: menu)
        for title in ["Send Files to Galaxy…", "Handoff Document…", "Show in Finder", "Open Document"] {
            precondition(menu.item(withTitle: title)?.isEnabled == true)
        }
        print("Mac \(medium) round trip passed, \(chunks) chunks, bounded data, empty file, document, reverse, duplicate and quarantine checks")
    }

    static func badInputs(_ root: URL) throws {
        let receiver = UniversalDrop(downloads: root)
        receiver.configure(enabled: true, medium: "bluetooth")
        var replies: [Frame] = []
        receiver.transmit = { replies.append($0); return true }
        let folder = root.appendingPathComponent("Galaxy Link")
        let fm = FileManager.default
        @discardableResult func start(_ name: String, size: Any = 1, doc: Any = false, why: String? = nil) -> String {
            let id = UUID().uuidString.lowercased()
            replies.removeAll()
            receiver.receive(serialized(["kind": "dropStart", "id": id, "size": size, "name": name, "document": doc]))
            wait("start") { !replies.isEmpty }
            precondition(replies.last?["reason"] as? String == why)
            return id
        }
        for name in ["", ".", "..", "/root", "a/b", "a:b", "a\\b", ".hidden", "bad\u{202e}exe", "nul\0byte", " trailing ", String(repeating: "é", count: 101)] {
            start(name, why: "invalid")
        }
        for size in [true as Any, -1, 1.5, "3"] { start("test", size: size, why: "invalid") }
        start("test", size: 268435457, why: "tooLarge")
        start("test", doc: 1, why: "invalid")
        start("test", doc: true, why: "unavailable")
        let first = start("one")
        start("busy", why: "busy")
        receiver.receive(["kind": "dropChunk", "id": first, "offset": 1, "data": "eA=="])
        precondition(replies.last?["reason"] as? String == "invalid")
        receiver.receive(["kind": "dropStart", "id": first, "name": "one", "size": 1, "document": false])
        precondition(replies.last?["reason"] as? String == "invalid")
        for bad in ["", "^^^^", "AB==", Data(repeating: 1, count: 4097).base64EncodedString()] {
            let id = start("bad", size: 4097)
            receiver.receive(["kind": "dropChunk", "id": id, "offset": 0, "data": bad])
            precondition(replies.last?["reason"] as? String == "invalid")
        }
        let early = start("early")
        receiver.receive(["kind": "dropEnd", "id": early, "sha256": String(repeating: "0", count: 64)])
        precondition(replies.last?["reason"] as? String == "invalid")
        let corrupt = start("corrupt")
        receiver.receive(["kind": "dropChunk", "id": corrupt, "offset": 0, "data": "eA=="])
        wait("write") { replies.count == 2 }
        receiver.receive(["kind": "dropEnd", "id": corrupt, "sha256": String(repeating: "0", count: 64)])
        wait("checksum") { replies.count == 3 }
        precondition(replies.last?["reason"] as? String == "invalid")
        start("canceled")
        receiver.cancelReceiving()
        precondition(replies.last?["reason"] as? String == "canceled")
        start("expired")
        receiver.expire(now: ProcessInfo.processInfo.systemUptime + 36)
        precondition(replies.last?["reason"] as? String == "timeout")
        start("rerouted")
        receiver.configure(enabled: true, medium: "wifi")
        wait("clean temporary files") { (try? fm.contentsOfDirectory(atPath: folder.path).isEmpty) == true }
        precondition(receiver.status["dropReceived"] as? Int == 0)

        let outside = root.appendingPathComponent("escape")
        let base = root.appendingPathComponent("testDownloads")
        try fm.createDirectory(at: base, withIntermediateDirectories: false)
        try fm.createDirectory(at: outside, withIntermediateDirectories: false)
        try fm.createSymbolicLink(at: base.appendingPathComponent("Galaxy Link"), withDestinationURL: outside)
        let isolated = UniversalDrop(downloads: base)
        isolated.configure(enabled: true, medium: "wifi")
        replies.removeAll()
        isolated.transmit = { replies.append($0); return true }
        isolated.receive(["kind": "dropStart", "id": UUID().uuidString.lowercased(), "size": 1, "name": "test", "document": false])
        wait("symlink") { !replies.isEmpty }
        precondition(replies.last?["reason"] as? String == "storage")
        precondition(try! fm.contentsOfDirectory(atPath: outside.path).isEmpty)
        print("Mac rejected malformed and replayed starts, invalid chunks, wrong hashes, partial commits and symlink destinations")
    }

    static func sender(_ root: URL) throws {
        let source = UniversalDrop(downloads: root)
        let path = root.appendingPathComponent("file.txt")
        let alias = root.appendingPathComponent("alias.txt")
        let bad = root.appendingPathComponent("masquerade.jpg")
        try Data(repeating: 52, count: 200000).write(to: path)
        try FileManager.default.createSymbolicLink(at: alias, withDestinationURL: path)
        try Data("not an image".utf8).write(to: bad)
        precondition(DropDocument.viewer(for: alias) == nil && DropDocument.viewer(for: bad) == nil)
        source.configure(enabled: true, medium: "mobile")
        var sent: [Frame] = []
        source.transmit = { sent.append($0); return true }
        for invalid in [root, alias] {
            precondition(source.sendFiles([invalid]))
            wait("invalid source") { source.status["dropSending"] as? Bool == false }
            precondition(sent.isEmpty)
        }
        precondition(source.sendFiles([path]))
        wait("start") { sent.count == 1 }
        let id = sent[0]["id"] as! String
        source.receive(["kind": "dropAck", "id": id, "offset": 0, "done": false])
        wait("window") { sent.count == 5 }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.06))
        precondition(sent.count == 5)
        source.receive(["kind": "dropAck", "id": id, "offset": 200000, "done": true])
        precondition(sent.last?["reason"] as? String == "invalid")
        precondition(source.status["dropSent"] as? Int == 0)
        sent.removeAll()
        precondition(source.sendFiles([path, path]))
        wait("start") { sent.count == 1 }
        let old = sent[0]["id"] as! String
        source.cancelSending()
        source.receive(["kind": "dropAck", "id": old, "offset": 0, "done": false])
        precondition(sent.last?["reason"] as? String == "canceled")
        precondition(source.status["dropSending"] as? Bool == false)
        print("Mac refused directory, symlink, masquerading image, forged ACK and stale requests. Four-chunk window enforced")
    }

    static func drag(_ root: URL) throws {
        let drop = UniversalDrop(downloads: root)
        let button = TestButton(frame: NSRect(x: 0, y: 0, width: 30, height: 22))
        drop.attach(to: button)
        drop.attach(to: button)
        let targets = button.subviews.filter { $0.registeredDraggedTypes.contains(.fileURL) }
        precondition(targets.count == 1)
        let target = targets[0]
        target.mouseDown(with: NSEvent.mouseEvent(with: .leftMouseDown, location: .zero, modifierFlags: [],
                                                timestamp: 0, windowNumber: 0, context: nil, eventNumber: 1,
                                                clickCount: 1, pressure: 1)!)
        precondition(button.clicked)
        let gesture = Drag()
        let board = gesture.draggingPasteboard
        defer { board.releaseGlobally() }
        let url = root.appendingPathComponent("drag-test.txt")
        try Data([1]).write(to: url)
        precondition(board.writeObjects([url as NSURL]))
        precondition(target.draggingEntered(gesture).isEmpty)
        drop.configure(enabled: true, medium: "wifi")
        gesture.draggingSourceOperationMask = .move
        precondition(target.draggingEntered(gesture).isEmpty)
        gesture.draggingSourceOperationMask = .copy
        precondition(target.draggingEntered(gesture) == .copy)
        precondition(target.prepareForDragOperation(gesture))
        var sent = false
        drop.transmit = { sent = $0["kind"] as? String == "dropStart"; return true }
        precondition(target.performDragOperation(gesture))
        wait("file drag") { sent }
        drop.cancelSending()
        var offered: URL?
        drop.handoffURL = { offered = $0 }
        drop.documentsEnabled = true
        drop.configure(enabled: false, medium: "wifi")
        precondition(target.draggingEntered(gesture).isEmpty)
        board.clearContents()
        let web = URL(string: "https://example.org/document")!
        precondition(board.writeObjects([web as NSURL]))
        precondition(target.draggingEntered(gesture) == .copy)
        precondition(target.performDragOperation(gesture) && offered == web)
        drop.documentsEnabled = false
        precondition(target.draggingEntered(gesture).isEmpty)
        print("Isolated AppKit drag target accepted files and webpage links, rejected move-only and disconnected drags, and preserved button clicks")
    }

    static func main() throws {
        let root = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
        for medium in ["bluetooth", "wifi", "mobile"] { try pair(root, medium: medium) }
        try badInputs(root)
        try sender(root)
        try drag(root)
    }
}
