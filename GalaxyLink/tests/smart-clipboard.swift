
// This file is compiled in the same source unit as SmartClipboard only for tests.
private extension ClipboardBrowser {
    func checkPicker(_ folder: URL) throws {
        panel.contentView!.layoutSubtreeIfNeeded()
        reload()
        table.sizeLastColumnToFit()
        table.layoutSubtreeIfNeeded()
        precondition(table.numberOfRows == 3 && table.selectedRow == 0)
        precondition(panel.isRestorable == false && !panel.isVisible)
        let view = panel.contentView!
        for row in results.indices {
            precondition(table.view(atColumn: 0, row: row, makeIfNecessary: true) != nil)
        }
        view.wantsLayer = true
        for dark in [false, true] {
            panel.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
            view.layoutSubtreeIfNeeded()
            let bitmap = view.bitmapImageRepForCachingDisplay(in: view.bounds)!
            view.cacheDisplay(in: view.bounds, to: bitmap)
            let name = dark ? "picker-dark.png" : "picker.png"
            try bitmap.representation(using: .png, properties: [:])!.write(to: folder.appendingPathComponent(name))
        }
        precondition(control(search, textView: NSTextView(), doCommandBy: #selector(NSResponder.moveDown(_:))))
        precondition(table.selectedRow == 1)
        search.stringValue = "Meeting"
        reload()
        precondition(results.count == 1 && results[0].title == "Meeting notes for Wednesday")
        search.stringValue = "Galaxy"
        reload()
        precondition(results.count == 1 && results[0].origin == .galaxy)
        search.stringValue = "missing"
        reload()
        precondition(!empty.isHidden && !copy.isEnabled && table.numberOfRows == 0)
        precondition(!reset.isHidden && copy.isHidden)
        clearSearch()
        precondition(table.numberOfRows == 3 && table.selectedRow == 0)
        precondition(reset.isHidden && copy.isEnabled && !copy.isHidden)
        close()
    }
}

@main enum ClipboardChecks {
    static func main() throws {
        let root = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
        _ = NSApplication.shared
        NSApp.setActivationPolicy(.prohibited)
        let board = NSPasteboard.withUniqueName()
        defer { board.releaseGlobally() }
        var accesses = 0, restored = 0
        var date = Date(timeIntervalSince1970: 100)
        let history = SmartClipboard(allowed: ClipboardFilter.allowed, privateMarkers: ClipboardFilter.privateMarkers,
                                     board: { accesses += 1; return board }, now: { date })
        history.restored = { restored = $0 }
        func write(_ value: String) {
            date.addTimeInterval(1)
            board.clearContents()
            precondition(board.setString(value, forType: .string))
        }
        func snapshot() -> [UUID] { history.clips.map(\.id) }
        func awaitImage() {
            let deadline = Date().addingTimeInterval(5)
            while history.decoding {
                precondition(Date() < deadline)
                RunLoop.main.run(until: Date().addingTimeInterval(0.01))
            }
        }
        write("Existing, skip me")
        history.poll()
        history.received(version: board.changeCount)
        precondition(accesses == 0 && !history.status.values.contains { $0 as? Bool == true })
        history.configure(enabled: true)
        history.poll()
        precondition(history.clips.isEmpty)
        write("Meeting notes for Wednesday")
        history.poll()
        let first = history.clips[0].id
        precondition(history.clips[0].origin == .mac)
        write("Bring a charging cable")
        history.received(version: board.changeCount)
        history.poll()
        let two = snapshot()
        precondition(two.count == 2 && history.clips[0].origin == .galaxy)
        for value in ["", "   ","verification code 123456","password: sample", String(repeating: "a", count: 18_000)] {
            write(value)
            history.poll()
        }
        for marker in ClipboardFilter.privateMarkers.union(["org.nspasteboard.ConcealedType","public.file-url"]) {
            let item = NSPasteboardItem()
            item.setString("Never capture", forType: .string)
            item.setString("file:///tmp/example.txt", forType: .init(marker))
            board.clearContents()
            precondition(board.writeObjects([item]))
            history.poll()
        }
        precondition(snapshot() == two)
        print("Opt-in, existing content, change suppression, text, file and private marker checks passed")

        let img = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: 64, pixelsHigh: 48, bitsPerSample: 8,
                                   samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB,
                                   bytesPerRow: 256, bitsPerPixel: 32)!
        for x in 0..<64 { for y in 0..<48 {
            let rgba = img.bitmapData!.advanced(by: y * img.bytesPerRow + x * 4)
            rgba[0] = UInt8(x * 4)
            rgba[1] = UInt8(y * 5)
            rgba[2] = 228
            rgba[3] = 255
        } }
        let sample = img.representation(using: .png, properties: [:])!
        func picture(_ data: Data, type: NSPasteboard.PasteboardType = .png, hidden: Bool = false) {
            date.addTimeInterval(1)
            let item = NSPasteboardItem()
            item.setData(data, forType: type)
            if hidden { item.setString("1", forType: .init("org.nspasteboard.TransientType")) }
            board.clearContents(); precondition(board.writeObjects([item]))
        }
        picture(sample, hidden: true)
        history.poll()
        precondition(!history.decoding)
        picture(Data("malformed".utf8))
        history.poll()
        awaitImage()
        precondition(snapshot() == two)
        picture(img.tiffRepresentation!, type: .tiff)
        history.poll()
        awaitImage()
        precondition(history.clips.count == 3 && history.clips[0].title.contains("64 × 48"))
        try ClipboardBrowser(history: history).checkPicker(root)
        let image = history.clips[0].id
        let order = snapshot()
        precondition(restored == 0 && history.restore(first))
        precondition(restored == board.changeCount && board.string(forType: .string) == "Meeting notes for Wednesday")
        history.poll()
        precondition(history.restore(image) && !history.decoding)
        precondition(restored == board.changeCount && NSImage(pasteboard: board) != nil)
        history.poll()
        precondition(snapshot() == order)
        print("Offscreen picker search, keyboard selection and explicit text and image restore without feedback passed")

        picture(sample)
        history.received(version: board.changeCount)
        history.poll()
        awaitImage()
        precondition(history.clips[0].origin == .galaxy && history.clips[0].title.contains("64 × 48"))
        let stale = board.changeCount
        write("Local changes win")
        history.received(version: stale)
        history.poll()
        precondition(history.clips[0].origin == .mac)
        let latest = history.clips[0].id
        write("Local changes win")
        history.poll()
        precondition(!history.restore(latest) && history.clips.filter { $0.title == "Local changes win" }.count == 1)
        for n in 0..<35 { write("Sample number \(n)"); history.poll() }
        precondition(history.clips.count == 30 && history.clips[0].title == "Sample number 34")
        let diagnostic = try JSONSerialization.data(withJSONObject: history.status)
        precondition(!String(decoding: diagnostic, as: UTF8.self).contains("Sample"))
        date.addTimeInterval(3600)
        precondition(!history.restore(history.clips[0].id) && history.clips.isEmpty)
        picture(sample)
        history.poll()
        precondition(history.decoding)
        history.clear()
        awaitImage()
        history.poll()
        precondition(history.clips.isEmpty)
        write("Before screen sleep")
        history.poll()
        history.sessionChanged(Notification(name: NSWorkspace.screensDidSleepNotification))
        write("While sleeping")
        history.poll()
        history.sessionChanged(Notification(name: NSWorkspace.screensDidWakeNotification))
        history.poll()
        precondition(history.clips.isEmpty)
        write("After wake")
        history.poll()
        precondition(history.clips.count == 1)
        history.configure(enabled: false)
        precondition(history.clips.isEmpty && board.string(forType: .string) == "After wake")
        print("Remote attribution, stale copies, deduplication, count and age limits, sleep and clear during decode passed")
    }
}
