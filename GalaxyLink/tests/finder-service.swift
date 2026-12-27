import AppKit

@main enum FinderChecks {
    static func wait(_ label: String, until ready: () -> Bool) {
        let end = Date(timeIntervalSinceNow: 4)
        while !ready() {
            precondition(Date() < end, "Timed out waiting for \(label)")
            _ = RunLoop.current.run(mode: .default, before: Date(timeIntervalSinceNow: 0.01))
        }
    }

    static func main() throws {
        let root = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
        let source = UniversalDrop(downloads: root), peer = UniversalDrop(downloads: root)
        var medium = "Wi-Fi"
        let service = FinderService(drop: source) { medium }
        let plist = try Data(contentsOf: URL(fileURLWithPath: "mac/Info.plist"))
        let info = try PropertyListSerialization.propertyList(from: plist, format: nil) as! [String:Any]
        let entries = info["NSServices"] as! [[String:Any]]
        let expected = [("sendToGalaxy", "Send to Galaxy", "public.data"),
                        ("takePhotoWithGalaxy", "Take Photo with Galaxy", "public.directory")]
        precondition(entries.count == expected.count)
        for (selector, label, type) in expected {
            let entry = entries.first { $0["NSMessage"] as? String == selector }!
            precondition((entry["NSMenuItem"] as? [String:String])?["default"] == label)
            precondition((entry["NSRequiredContext"] as? [String:String])?["NSApplicationIdentifier"] == "com.apple.finder")
            precondition(entry["NSRestricted"] as? Bool == true && entry["NSSendFileTypes"] as? [String] == [type])
            precondition(service.responds(to: NSSelectorFromString(selector + ":userData:error:")))
        }
        let board = NSPasteboard.withUniqueName()
        defer { board.releaseGlobally() }
        func submit() -> NSString? {
            var error: NSString?
            service.sendToGalaxy(board, userData: nil, error: &error)
            return error
        }
        func write(_ files: [URL]) {
            board.clearContents()
            precondition(board.writeObjects(files.map { $0 as NSURL }))
        }
        let one = root.appendingPathComponent("one \u{2013} sample #1.txt")
        let two = root.appendingPathComponent("two's %.bin")
        let files = [one, two]
        try Data("Test\n".utf8).write(to: one)
        try Data(repeating: 217, count: 66001).write(to: two)
        var received: [URL] = [], errors = [String](), approvals = 0, starts = 0
        service.problem = { errors.append($0) }
        service.confirm = { _,_ in fatalError("Unexpected approval request") }
        source.transmit = { [weak peer] message in
            if message["kind"] as? String == "dropStart" { starts += 1 }
            peer?.receive(message)
            return true
        }
        peer.transmit = { [weak source] message in source?.receive(message); return true }
        peer.received = { file, document in precondition(!document); received.append(file) }
        precondition(submit() != nil)
        board.setString(one.path, forType: .string)
        precondition(submit() != nil)
        for value in ["https://example.invalid/abc", "file://remote.invalid/a", "file:///tmp/end/",
                      "file:///tmp/a%00b", "file:///tmp/a%2Fb", "file:///tmp/hidden%0Aname", "file:///tmp/.hidden"] {
            board.clearContents()
            board.setString(value, forType: .fileURL)
            precondition(submit() != nil, "Unexpected file accepted: \(value)")
        }
        write([one, URL(string:"https://example.invalid")!])
        precondition(submit() != nil)
        write(Array(repeating: one, count: 33))
        precondition(submit() != nil)
        board.clearContents()
        board.setPropertyList(files.map(\.path), forType: .init("NSFilenamesPboardType"))
        precondition(FinderService.selection(board)?.map(\.path) == files.map(\.path))
        print("Finder selector, native and legacy file lists, mixed types, unsafe paths and 32-file limit passed")
        write([one])
        precondition(submit() == nil)
        wait("offline") { errors.count == 1 }
        source.configure(enabled: true, medium: "wifi")
        peer.configure(enabled: true, medium: "wifi")
        service.confirm = { urls, route in
            precondition(urls == [one] && route == "Wi-Fi")
            approvals += 1
            return false
        }
        precondition(submit() == nil && submit() != nil)
        wait("cancellation") { approvals == 1 }
        service.confirm = { _, _ in medium = "Mobile data"; return true }
        precondition(submit() == nil)
        wait("route change") { errors.count == 2 }
        precondition(starts == 0 && source.status["dropSending"] as? Bool == false)
        print("Offline, repeated invocation, cancellation and route change sent no files")
        medium = "Wi-Fi"
        service.confirm = { urls, _ in precondition(urls == files); approvals += 1; return true }
        write(files)
        precondition(submit() == nil)
        board.clearContents() // The service must already have captured the exact selection.
        wait("both downloads") { received.count == 2 }
        precondition(approvals == 2 && starts == 2 && errors.count == 2)
        precondition(received.map(\.lastPathComponent) == files.map(\.lastPathComponent))
        for (a, b) in zip(files, received) {
            let sent = try Data(contentsOf: a), saved = try Data(contentsOf: b)
            precondition(sent == saved)
        }
        print("Two confirmed Finder files transferred in order and matched byte for byte")

        func camera() -> NSString? {
            var error: NSString?
            service.takePhotoWithGalaxy(board, userData: nil, error: &error)
            return error
        }
        var reviewed = 0, cameras = 0
        service.takePhoto = { selected in
            precondition(selected.path == root.path)
            cameras += 1
            return true
        }
        service.confirmPhoto = { selected, medium in
            precondition(selected.path == root.path && medium == "Wi-Fi")
            reviewed += 1
            return reviewed == 2
        }
        board.setString(root.path, forType: .string)
        precondition(camera() != nil)
        write([root, root])
        precondition(camera() != nil)
        write([root])
        precondition(submit() != nil && camera() == nil)
        wait("camera cancellation") { reviewed == 1 }
        precondition(cameras == 0 && camera() == nil)
        board.clearContents()
        wait("camera selection") { cameras == 1 }
        precondition(errors.count == 2 && starts == 2)
        print("Finder camera service required a single folder and a confirmed request")
    }
}
