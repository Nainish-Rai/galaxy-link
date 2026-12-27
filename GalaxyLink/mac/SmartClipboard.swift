import AppKit
import Carbon.HIToolbox
import ImageIO
import UniformTypeIdentifiers

/// The Mac owns history. Only the opt-in setting survives a process restart.
/// Polling uses a separate cursor from sync so reconnects never import an old copy.
final class SmartClipboard: NSObject {
    enum Origin: String { case mac = "Mac", galaxy = "Galaxy" }
    struct Clip {
        enum Content {
            case text(String)
            case image(png: Data, thumbnail: CGImage, width: Int, height: Int)
        }
        let id = UUID()
        let content: Content
        let origin: Origin
        let date: Date
        var cost: Int {
            switch content {
            case .text(let value): return value.utf8.count
            case .image(let png, let thumbnail, _, _): return png.count + thumbnail.bytesPerRow * thumbnail.height
            }
        }
        var title: String {
            switch content {
            case .text(let value): return value.trimmingCharacters(in: .whitespacesAndNewlines)
            case .image(_, _, let w, let h): return "Image · \(w) × \(h)"
            }
        }
        func matches(_ query: String) -> Bool {
            query.isEmpty || title.localizedCaseInsensitiveContains(query) || origin.rawValue.localizedCaseInsensitiveContains(query)
        }
        func sameContent(as other: Clip) -> Bool {
            switch (content, other.content) {
            case (.text(let a), .text(let b)): return a == b
            case (.image(let a, _, _, _), .image(let b, _, _, _)): return a == b
            default: return false
            }
        }
    }

    private static let preference = "SmartClipboard"
    private static let byteLimit = 64 * 1024 * 1024
    private static let pictureTypes: [NSPasteboard.PasteboardType] = [
        .png, .init(UTType.jpeg.identifier), .init(UTType.heic.identifier), .init(UTType.webP.identifier), .tiff
    ]
    private let allowed: (String) -> Bool
    private let blocked: Set<String>
    private let board: () -> NSPasteboard
    private let now: () -> Date
    private let decoder = DispatchQueue(label: "local.galaxylink.history", qos: .userInitiated)
    private var seen = 0
    private var session = UUID()
    private var started = false
    private var enabled = false
    private var sleeping = false
    private var asleep = false
    private var inactive = false
    private var browser: ClipboardBrowser?
    private var shortcut: EventHotKeyRef?
    private var handler: EventHandlerRef?
    private(set) var clips: [Clip] = []
    var restored: ((Int) -> Void)?
    var changed: (() -> Void)?

    init(allowed: @escaping (String) -> Bool, privateMarkers: Set<String>,
         board: @escaping () -> NSPasteboard = { .general }, now: @escaping () -> Date = Date.init) {
        self.allowed = allowed
        blocked = privateMarkers.union(["public.file-url", "nsfilenamespboardtype",
                                         "com.apple.pasteboard.promised-file-url", "com.apple.pasteboard.promised-file-content-type"])
        self.board = board
        self.now = now
    }

    var status: [String: Any] {
        ["smartClipboard": enabled, "clipboardShortcut": shortcut != nil]
    }

    func start() {
        guard !started else { return }
        started = true
        let center = NSWorkspace.shared.notificationCenter
        for event in [NSWorkspace.willSleepNotification, NSWorkspace.didWakeNotification,
                      NSWorkspace.screensDidSleepNotification, NSWorkspace.screensDidWakeNotification,
                      NSWorkspace.sessionDidResignActiveNotification, NSWorkspace.sessionDidBecomeActiveNotification] {
            center.addObserver(self, selector: #selector(sessionChanged(_:)), name: event, object: nil)
        }
        configure(enabled: UserDefaults.standard.bool(forKey: Self.preference))
    }

    func stop() {
        started = false
        NSWorkspace.shared.notificationCenter.removeObserver(self)
        configure(enabled: false)
    }

    @objc func sessionChanged(_ notification: Notification) {
        switch notification.name {
        case NSWorkspace.willSleepNotification: asleep = true
        case NSWorkspace.didWakeNotification: asleep = false
        case NSWorkspace.screensDidSleepNotification: sleeping = true
        case NSWorkspace.screensDidWakeNotification: sleeping = false
        case NSWorkspace.sessionDidResignActiveNotification: inactive = true
        case NSWorkspace.sessionDidBecomeActiveNotification: inactive = false
        default: return
        }
        if enabled { clear() }
    }

    func configure(enabled: Bool) {
        self.enabled = enabled
        clear()
        unregister()
        if started && enabled { register() }
    }

    @objc func clear() {
        session = UUID()
        pending = nil
        clips.removeAll()
        browser?.close()
        if enabled { seen = board().changeCount }
    }

    private var active: Bool { enabled && !asleep && !sleeping && !inactive }

    private func expire() {
        let previous = clips.count
        let date = now()
        clips.removeAll { !(0..<3600).contains(date.timeIntervalSince($0.date)) }
        if previous != clips.count { browser?.reload() }
    }

    func poll() {
        guard active else { return }
        expire()
        let source = board()
        capture(source, version: source.changeCount, origin: .mac)
    }

    /// Only call for a successful phone write. Diagnostic images have no version.
    func received(version: Int) {
        guard active else { return }
        capture(board(), version: version, origin: .galaxy)
    }

    private func capture(_ source: NSPasteboard, version: Int, origin: Origin) {
        guard version != seen, source.changeCount == version else { return }
        seen = version
        guard let types = source.types, !types.contains(where: { blocked.contains($0.rawValue.lowercased()) }),
              source.pasteboardItems?.count == 1 else { return }
        let text = types.contains(.string) ? source.string(forType: .string) : nil
        if types.contains(.string) && !(text.map(allowed) ?? false) { return }
        let date = now()
        if let format = Self.pictureTypes.first(where: types.contains) {
            guard let data = source.data(forType: format), data.count <= Self.byteLimit,
                  source.changeCount == version else { return }
            pending = Picture(data: data, origin: origin, date: date, session: session)
            decodeNext()
        } else if let text, source.changeCount == version {
            insert(Clip(content: .text(text), origin: origin, date: date))
        }
    }

    private struct Picture {
        let data: Data
        let origin: Origin
        let date: Date
        let session: UUID
    }
    private var pending: Picture?
    private(set) var decoding = false

    // Allow at most one active decode plus the newest waiting image. Retain
    // only re-encoded pixels, without source filenames or image metadata.
    private func decodeNext() {
        guard !decoding, let picture = pending else { return }
        pending = nil
        decoding = true
        decoder.async { [weak self] in
            let image = autoreleasepool { Self.decode(picture.data) }
            DispatchQueue.main.async { [weak self] in
                guard let self else { return }
                self.decoding = false
                if let image, self.active, picture.session == self.session {
                    self.insert(Clip(content: image, origin: picture.origin, date: picture.date))
                }
                self.decodeNext()
            }
        }
    }

    private static func decode(_ data: Data) -> Clip.Content? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let type = CGImageSourceGetType(source) as String?,
              pictureTypes.contains(where: { $0.rawValue == type }),
              CGImageSourceGetCount(source) == 1, CGImageSourceGetStatus(source) == .statusComplete,
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let w = props[kCGImagePropertyPixelWidth] as? Int, let h = props[kCGImagePropertyPixelHeight] as? Int,
              (1...8192).contains(w), (1...8192).contains(h), w * h <= 16_777_216 else { return nil }
        func render(_ size: Int) -> CGImage? {
            CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: size,
                kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceShouldCacheImmediately: true
            ] as CFDictionary)
        }
        let png = NSMutableData()
        guard let pixels = render(max(w, h)), let thumb = render(88),
              let writer = CGImageDestinationCreateWithData(png, UTType.png.identifier as CFString, 1, nil)
        else { return nil }
        CGImageDestinationAddImage(writer, pixels, nil)
        guard CGImageDestinationFinalize(writer), png.length <= byteLimit else { return nil }
        return .image(png: png as Data, thumbnail: thumb, width: pixels.width, height: pixels.height)
    }

    private func insert(_ clip: Clip) {
        expire()
        guard clip.cost <= Self.byteLimit, (0..<3600).contains(now().timeIntervalSince(clip.date)),
              !clips.contains(where: { $0.date > clip.date && $0.sameContent(as: clip) }) else { return }
        clips.removeAll { $0.sameContent(as: clip) }
        clips.insert(clip, at: clips.firstIndex { $0.date <= clip.date } ?? clips.count)
        var used = clips.reduce(0) { $0 + $1.cost }
        while used > Self.byteLimit || clips.count > 30 { used -= clips.removeLast().cost }
        browser?.reload()
    }

    /// Return a selected item to the Mac. Move both change cursors past this
    /// write so history won't re-record it and sync won't echo it to the phone.
    @discardableResult func restore(_ id: UUID) -> Bool {
        guard active else { return false }
        expire()
        guard let clip = clips.first(where: { $0.id == id }) else { return false }
        let item = NSPasteboardItem()
        switch clip.content {
        case .text(let text):
            guard allowed(text), item.setString(text, forType: .string) else { return false }
        case .image(let png, _, _, _):
            guard item.setData(png, forType: .png) else { return false }
        }
        let destination = board()
        destination.clearContents()
        guard destination.writeObjects([item]) else { return false }
        seen = destination.changeCount
        restored?(seen)
        return true
    }

    func appendMenu(to menu: NSMenu) {
        let top = menu.addItem(withTitle: "Smart Clipboard", action: nil, keyEquivalent: "")
        top.image = NSImage(systemSymbolName: "clipboard", accessibilityDescription: nil)
        let sub = NSMenu(title: top.title)
        sub.autoenablesItems = false
        top.submenu = sub
        func row(_ title: String, action: Selector? = nil) -> NSMenuItem {
            let item = sub.addItem(withTitle: title, action: action, keyEquivalent: "")
            item.target = self
            item.isEnabled = action != nil
            return item
        }
        let toggle = row("Keep Clipboard History", action: #selector(toggleHistory))
        toggle.state = enabled ? .on : .off
        toggle.subtitle = "Up to 30 items in memory for one hour"
        if enabled {
            let open = row("Browse Clipboard…", action: #selector(openBrowser))
            if shortcut != nil { open.keyEquivalent = "v"; open.keyEquivalentModifierMask = [.option] }
            else { open.subtitle = "⌥V unavailable. Open from this menu." }
            _ = row("Clear History", action: #selector(clear))
        }
    }

    @objc func toggleHistory() {
        if !enabled {
            let alert = NSAlert()
            alert.messageText = "Keep recent copies on this Mac?"
            alert.informativeText = "Save new text and images copied here or received from your Galaxy for up to one hour, even when offline. Images can contain private information. Turning history off clears all entries."
            alert.addButton(withTitle: "Enable History")
            alert.addButton(withTitle: "Cancel")
            NSApp.activate(ignoringOtherApps: true)
            guard alert.runModal() == .alertFirstButtonReturn else { return }
        }
        configure(enabled: !enabled)
        UserDefaults.standard.set(enabled, forKey: Self.preference)
        changed?()
    }

    @objc func openBrowser() {
        guard active else { return }
        poll()
        if let browser { browser.close(); return }
        let panel = ClipboardBrowser(history: self)
        browser = panel
        panel.dismissed = { [weak self] in self?.browser = nil }
        panel.show()
    }

    // Register one system shortcut, without event taps or keyboard monitoring.
    private static let key = EventHotKeyID(signature: 0x474C4348, id: 1)
    private func register() {
        var type = EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed))
        let result = InstallEventHandler(GetApplicationEventTarget(), { _, event, context in
            guard let context, let event else { return OSStatus(eventNotHandledErr) }
            var key = EventHotKeyID()
            let code = GetEventParameter(event, EventParamName(kEventParamDirectObject), EventParamType(typeEventHotKeyID),
                                         nil, MemoryLayout<EventHotKeyID>.size, nil, &key)
            guard code == noErr, key.signature == SmartClipboard.key.signature,
                  key.id == SmartClipboard.key.id else { return OSStatus(eventNotHandledErr) }
            Unmanaged<SmartClipboard>.fromOpaque(context).takeUnretainedValue().openBrowser()
            return noErr
        }, 1, &type, Unmanaged.passUnretained(self).toOpaque(), &handler)
        guard result == noErr else { return }
        if RegisterEventHotKey(UInt32(kVK_ANSI_V), UInt32(optionKey), Self.key,
                               GetApplicationEventTarget(), 0, &shortcut) != noErr { unregister() }
    }

    private func unregister() {
        if let shortcut { UnregisterEventHotKey(shortcut); self.shortcut = nil }
        if let handler { RemoveEventHandler(handler); self.handler = nil }
    }
    deinit { unregister() }
}

/// Draw selection even while the field editor owns keyboard focus.
private final class ClipboardRow: NSTableRowView {
    override var interiorBackgroundStyle: NSView.BackgroundStyle { .normal }
    override func drawSelection(in dirtyRect: NSRect) {
        let shape = NSBezierPath(roundedRect: bounds.insetBy(dx: 1, dy: 1), xRadius: 10, yRadius: 10)
        Lime.wash.setFill()
        shape.fill()
        Lime.accentLine.setStroke()
        shape.stroke()
    }
}

/// A short-lived native picker. Search runs entirely against the in-memory list.
private final class ClipboardBrowser: NSObject, NSWindowDelegate, NSTableViewDataSource, NSTableViewDelegate, NSSearchFieldDelegate {
    let history: SmartClipboard
    var dismissed: (() -> Void)?
    private let panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 480, height: 448),
                                styleMask: [.titled, .closable], backing: .buffered, defer: false)
    private let search = NSSearchField()
    private let table = NSTableView()
    private let empty = NSTextField(labelWithString: "")
    private let help = NSTextField(wrappingLabelWithString: "")
    private let copy = LimeButton("Copy", target: nil, action: nil)
    private let reset = LimeButton("Clear search", target: nil, action: nil)
    private var previous: NSRunningApplication?
    private var results = [SmartClipboard.Clip]()

    init(history: SmartClipboard) {
        self.history = history
        super.init()
        panel.title = "Smart Clipboard"
        panel.titleVisibility = .hidden
        panel.titlebarAppearsTransparent = true
        panel.backgroundColor = Lime.raised
        panel.sharingType = .none
        panel.isRestorable = false
        panel.isReleasedWhenClosed = false
        panel.level = .floating
        panel.collectionBehavior = [.moveToActiveSpace, .transient]
        panel.delegate = self

        let content = LimeSurface(Lime.raised)
        panel.contentView = content
        let heading = NSTextField(labelWithString: "Smart Clipboard")
        heading.font = Lime.font(22, .semibold)
        heading.textColor = Lime.fg
        let lifetime = NSTextField(labelWithString: "Last hour")
        lifetime.font = Lime.font(14)
        lifetime.textColor = Lime.fg3

        let well = LimeSurface(Lime.surface, radius: 12)
        search.placeholderString = "Search text, images or devices"
        search.setAccessibilityLabel("Search clipboard history")
        search.maximumRecents = 0
        search.recentsAutosaveName = nil
        search.delegate = self
        search.controlSize = .large
        search.isBezeled = false
        search.drawsBackground = false
        search.font = Lime.font(14)
        search.textColor = Lime.fg
        search.translatesAutoresizingMaskIntoConstraints = false
        well.addSubview(search)

        let scroll = NSScrollView()
        scroll.hasVerticalScroller = true
        scroll.autohidesScrollers = true
        scroll.drawsBackground = false
        table.headerView = nil
        table.backgroundColor = .clear
        table.style = .plain
        table.rowHeight = 60
        table.intercellSpacing = .zero
        table.selectionHighlightStyle = .regular
        table.addTableColumn(NSTableColumn(identifier: .init("copy")))
        table.columnAutoresizingStyle = .lastColumnOnlyAutoresizingStyle
        table.dataSource = self
        table.delegate = self
        table.target = self
        table.doubleAction = #selector(choose)
        table.setAccessibilityLabel("Recent copies")
        scroll.documentView = table

        empty.alignment = .center
        empty.textColor = Lime.fg
        empty.font = Lime.font(18, .semibold)
        help.alignment = .center
        help.textColor = Lime.fg2
        help.font = Lime.font(14)
        let hint = NSTextField(labelWithString: "↑↓ Choose     ↩ Copy     ⌘V Paste in your app")
        hint.font = Lime.font(12)
        hint.textColor = Lime.fg2
        copy.target = self
        copy.action = #selector(choose)
        copy.keyEquivalent = "\r"
        reset.target = self
        reset.action = #selector(clearSearch)
        for view in [heading, lifetime, well, scroll, empty, help, hint, copy, reset] as [NSView] {
            view.translatesAutoresizingMaskIntoConstraints = false
            content.addSubview(view)
        }
        NSLayoutConstraint.activate([
            heading.leadingAnchor.constraint(equalTo: content.leadingAnchor, constant: 24),
            heading.topAnchor.constraint(equalTo: content.topAnchor, constant: 8),
            lifetime.centerYAnchor.constraint(equalTo: heading.centerYAnchor),
            lifetime.trailingAnchor.constraint(equalTo: well.trailingAnchor),
            well.leadingAnchor.constraint(equalTo: heading.leadingAnchor),
            well.trailingAnchor.constraint(equalTo: content.trailingAnchor, constant: -24),
            well.topAnchor.constraint(equalTo: content.topAnchor, constant: 52),
            well.heightAnchor.constraint(equalToConstant: 40),
            search.leadingAnchor.constraint(equalTo: well.leadingAnchor, constant: 8),
            search.trailingAnchor.constraint(equalTo: well.trailingAnchor, constant: -8),
            search.centerYAnchor.constraint(equalTo: well.centerYAnchor),
            scroll.topAnchor.constraint(equalTo: well.bottomAnchor, constant: 16),
            scroll.leadingAnchor.constraint(equalTo: well.leadingAnchor),
            scroll.trailingAnchor.constraint(equalTo: well.trailingAnchor),
            scroll.bottomAnchor.constraint(equalTo: copy.topAnchor, constant: -16),
            empty.centerXAnchor.constraint(equalTo: scroll.centerXAnchor),
            empty.centerYAnchor.constraint(equalTo: scroll.centerYAnchor, constant: -24),
            help.centerXAnchor.constraint(equalTo: empty.centerXAnchor),
            help.topAnchor.constraint(equalTo: empty.bottomAnchor, constant: 8),
            help.widthAnchor.constraint(equalToConstant: 320),
            hint.leadingAnchor.constraint(equalTo: well.leadingAnchor),
            hint.centerYAnchor.constraint(equalTo: copy.centerYAnchor),
            copy.trailingAnchor.constraint(equalTo: well.trailingAnchor),
            copy.widthAnchor.constraint(equalToConstant: 96),
            copy.bottomAnchor.constraint(equalTo: content.bottomAnchor, constant: -24),
            reset.trailingAnchor.constraint(equalTo: copy.trailingAnchor),
            reset.centerYAnchor.constraint(equalTo: copy.centerYAnchor),
            reset.widthAnchor.constraint(equalToConstant: 120)
        ])
    }

    @objc private func clearSearch() {
        search.stringValue = ""
        reload()
        panel.makeFirstResponder(search)
    }

    func show() {
        previous = NSWorkspace.shared.frontmostApplication
        reload()
        panel.center()
        NSApp.activate(ignoringOtherApps: true)
        panel.makeKeyAndOrderFront(nil)
        panel.makeFirstResponder(search)
    }

    func close() { panel.close() }
    func windowDidResignKey(_ notification: Notification) { if panel.isVisible { close() } }
    func windowWillClose(_ notification: Notification) {
        panel.delegate = nil
        results.removeAll()
        search.stringValue = ""
        table.reloadData()
        dismissed?()
    }

    func reload() {
        let selected = results.indices.contains(table.selectedRow) ? results[table.selectedRow].id : nil
        let query = search.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
        results = history.clips.filter { $0.matches(query) }
        table.reloadData()
        copy.isEnabled = !results.isEmpty
        empty.isHidden = !results.isEmpty
        help.isHidden = empty.isHidden
        let noMatch = results.isEmpty && !query.isEmpty
        empty.stringValue = noMatch ? "No matching copies" : "No copies yet"
        help.stringValue = noMatch ? "Try a different word or device name." :
            "Copy text or an image on this Mac or send one from your Galaxy."
        reset.isHidden = !noMatch
        copy.isHidden = noMatch
        if !results.isEmpty { select(results.firstIndex { $0.id == selected } ?? 0) }
    }

    private func select(_ row: Int) {
        guard results.indices.contains(row) else { return }
        table.selectRowIndexes(IndexSet(integer: row), byExtendingSelection: false)
        table.scrollRowToVisible(row)
    }

    @objc private func choose() {
        guard results.indices.contains(table.selectedRow), history.restore(results[table.selectedRow].id) else {
            NSSound.beep()
            return
        }
        close()
        if previous?.processIdentifier != ProcessInfo.processInfo.processIdentifier { previous?.activate() }
    }

    func controlTextDidChange(_ obj: Notification) { reload() }
    func control(_ control: NSControl, textView: NSTextView, doCommandBy command: Selector) -> Bool {
        switch command {
        case #selector(NSResponder.moveUp(_:)): select(table.selectedRow - 1)
        case #selector(NSResponder.moveDown(_:)): select(table.selectedRow + 1)
        case #selector(NSResponder.insertNewline(_:)): choose()
        case #selector(NSResponder.cancelOperation(_:)): close()
        default: return false
        }
        return true
    }

    func numberOfRows(in tableView: NSTableView) -> Int { results.count }
    func tableView(_ tableView: NSTableView, rowViewForRow row: Int) -> NSTableRowView? { ClipboardRow() }
    func tableView(_ tableView: NSTableView, viewFor tableColumn: NSTableColumn?, row: Int) -> NSView? {
        let clip = results[row]
        let icon = NSImageView()
        icon.imageScaling = .scaleProportionallyUpOrDown
        switch clip.content {
        case .text:
            icon.image = NSImage(systemSymbolName: "text.alignleft", accessibilityDescription: "Text")
            icon.contentTintColor = Lime.fg3
            icon.imageScaling = .scaleProportionallyDown
            icon.symbolConfiguration = .init(pointSize: 18, weight: .regular)
        case .image(_, let image, _, _):
            icon.image = NSImage(cgImage: image, size: .zero)
            icon.wantsLayer = true
            icon.layer?.masksToBounds = true
            icon.layer?.cornerRadius = 6
        }
        let title = NSTextField(labelWithString: clip.title.replacingOccurrences(of: "\n", with: " "))
        title.font = Lime.font(16, .medium)
        title.textColor = Lime.fg
        title.lineBreakMode = .byTruncatingTail
        title.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        let time = DateFormatter.localizedString(from: clip.date, dateStyle: .none, timeStyle: .short)
        let detail = NSTextField(labelWithString: "\(clip.origin.rawValue) · \(time)")
        detail.font = Lime.font(12)
        detail.textColor = Lime.fg2
        let cell = NSTableCellView()
        for view in [icon, title, detail] {
            view.translatesAutoresizingMaskIntoConstraints = false
            cell.addSubview(view)
        }
        NSLayoutConstraint.activate([
            icon.centerYAnchor.constraint(equalTo: cell.centerYAnchor),
            icon.leadingAnchor.constraint(equalTo: cell.leadingAnchor, constant: 12),
            icon.widthAnchor.constraint(equalToConstant: 32), icon.heightAnchor.constraint(equalToConstant: 32),
            title.leadingAnchor.constraint(equalTo: icon.trailingAnchor, constant: 12),
            title.trailingAnchor.constraint(equalTo: cell.trailingAnchor, constant: -12),
            title.bottomAnchor.constraint(equalTo: cell.centerYAnchor, constant: 1),
            detail.leadingAnchor.constraint(equalTo: title.leadingAnchor),
            detail.topAnchor.constraint(equalTo: cell.centerYAnchor, constant: 4)
        ])
        return cell
    }
}
