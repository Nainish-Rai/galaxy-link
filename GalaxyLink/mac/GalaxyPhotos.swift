import AppKit
import ImageIO
import UniformTypeIdentifiers

/// The Mac receives opaque, short-lived tokens and small previews. Only the
/// selected original (or a new camera photo) enters Universal Drop.
final class GalaxyPhotos: NSObject {
    typealias Frame = [String: Any]
    var transmit: ((Frame) -> Bool)?
    var changed: (() -> Void)?

    private enum Action: String { case camera, recent, download }
    private struct Request {
        let id: String, action: Action, token: String, until: Date
    }
    private let drop: UniversalDrop
    private var enabled = false
    private var medium = ""
    private var pending: Request?
    private var previews: [PhotoPreview] = []
    private var expires: Date?
    private var feedback = ""
    private var browser: PhotoBrowser?
    private var saved = 0

    init(drop: UniversalDrop) {
        self.drop = drop
        super.init()
    }

    var status: Frame {
        ["photosEnabled": enabled, "photoPending": pending != nil,
         "photoPreviews": expires == nil ? 0 : previews.count, "photosSaved": saved]
    }

    func configure(enabled: Bool, medium: String) {
        if self.medium != medium || !enabled { clear() }
        self.enabled = enabled && drop.available
        self.medium = medium
    }

    func clear() {
        enabled = false
        medium = ""
        let id = pending?.id
        pending = nil
        if let id { drop.cancelPhoto(id, notify: false) }
        previews.removeAll()
        expires = nil
        feedback = ""
        browser?.close()
    }

    private func update(_ message: String) {
        feedback = message
        browser?.render(expires == nil ? [] : previews, busy: pending != nil, message: message)
        changed?()
    }

    func expire(now: Date = Date()) {
        if let expires, expires <= now {
            self.expires = nil
            previews.removeAll()
            if pending == nil { update("Previews expired. Refresh to request more.") }
            else { update(feedback) }
        }
        if let request = pending, request.until <= now, !drop.receivingPhoto(request.id) {
            cancel(request, timedOut: true)
        }
    }

    private func cancel(_ request: Request, timedOut: Bool = false) {
        // Once the original starts, Universal Drop sends its own cancellation.
        let waiting = !drop.receivingPhoto(request.id)
        fail(request, message: timedOut ? "Photo request expired. Try again." : "Photo request canceled.")
        if waiting && enabled {
            _ = transmit?(["kind": "dropCancel", "id": request.id, "reason": timedOut ? "timeout" : "canceled"])
        }
    }

    private func fail(_ request: Request, message: String) {
        pending = nil
        drop.cancelPhoto(request.id)
        if request.action == .recent { previews.removeAll() }
        update(message)
    }

    @discardableResult func takePhoto(in folder: URL? = nil) -> Bool {
        start(.camera, folder: folder)
    }

    @discardableResult func requestRecent() -> Bool { start(.recent) }

    @discardableResult func saveOriginal(_ token: String) -> Bool {
        expire()
        guard expires != nil, previews.contains(where: { $0.token == token }) else { return false }
        return start(.download, token: token)
    }

    private func start(_ action: Action, folder: URL? = nil, token: String = "") -> Bool {
        expire()
        guard enabled, drop.available, pending == nil else { return false }
        let timeout: TimeInterval = action == .download ? 60 : 210
        let id = UUID().uuidString.lowercased()
        let request = Request(id: id, action: action, token: token, until: Date().addingTimeInterval(timeout))
        if action == .recent {
            previews.removeAll()
            expires = nil
        } else {
            guard drop.expectPhoto(id, folder: folder, deadline: request.until, finished: { [weak self] url in
                self?.completed(id, saved: url != nil)
            }) else {
                update("Check the destination folder or finish the current download.")
                return false
            }
        }
        pending = request
        update(action == .download ? "Requesting the original…" : "Review the photo request on your Galaxy.")
        guard transmit?(["kind": "photoRequest", "id": id, "at": Int64(Date().timeIntervalSince1970 * 1000),
                         "action": action.rawValue, "token": token]) == true else {
            fail(request, message: "Couldn’t send the request. Reconnect and try again.")
            return false
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + timeout + 1) { [weak self] in self?.expire() }
        return true
    }

    private func completed(_ id: String, saved: Bool) {
        guard let request = pending, request.id == id else { return }
        pending = nil
        if request.action == .download { previews.removeAll { $0.token == request.token } }
        if saved { self.saved += 1 }
        update(saved ? "Photo saved. Choose Show in Finder to view it." : "Photo transfer stopped. Try again.")
    }

    func receive(_ frame: Frame) {
        expire()
        guard enabled, let request = pending, frame["id"] as? String == request.id else { return }
        if frame["kind"] as? String == "photoThumb" {
            guard request.action == .recent, frame.count == 4, previews.count < 12,
                  let token = frame["token"] as? String, UUID(uuidString: token)?.uuidString.lowercased() == token,
                  !previews.contains(where: { $0.token == token }),
                  let data = frame["data"] as? String, let thumbnail = PhotoPreview(token, data) else { return }
            previews.append(thumbnail)
            return
        }
        guard frame["kind"] as? String == "photoResult", frame.count == 3,
              let reason = frame["reason"] as? String else { return }
        switch reason {
        case "ready":
            guard request.action == .recent else { return }
            pending = nil
            guard !previews.isEmpty else { update("No readable previews. Refresh to try again."); return }
            expires = Date().addingTimeInterval(300)
            DispatchQueue.main.asyncAfter(deadline: .now() + 301) { [weak self] in self?.expire() }
            update("Select a photo to save the original in Downloads/Galaxy Link.")
        case "sending":
            guard request.action != .recent else { return }
            update("Receiving photo from Galaxy…")
        case "expired":
            if request.action == .download { previews.removeAll { $0.token == request.token } }
            fail(request, message: "Photo access expired. Request the photo again.")
        case "busy": fail(request, message: "Your Galaxy is busy. Try again shortly.")
        case "denied": fail(request, message: "Unlock your Galaxy and check photo access.")
        case "unavailable": fail(request, message: "Check the photo settings in Galaxy Link on your phone.")
        case "canceled": fail(request, message: "Photo request canceled on Galaxy.")
        case "empty": fail(request, message: "No photos available. Check photo access on your Galaxy.")
        case "failed": fail(request, message: "Your Galaxy couldn’t send the photo. Try again.")
        default: break
        }
    }

    func appendMenu(to menu: NSMenu) {
        guard enabled else { return }
        let camera = menu.addItem(withTitle: "Take Photo with Galaxy", action: #selector(camera), keyEquivalent: "")
        camera.image = NSImage(systemSymbolName: "camera", accessibilityDescription: nil)
        camera.target = self
        camera.isEnabled = pending == nil
        let recent = menu.addItem(withTitle: "Recent Photos…", action: #selector(browse), keyEquivalent: "")
        recent.image = NSImage(systemSymbolName: "photo.on.rectangle", accessibilityDescription: nil)
        recent.target = self
        recent.isEnabled = pending == nil || browser != nil
        if browser == nil, !feedback.isEmpty {
            menu.addItem(withTitle: feedback, action: nil, keyEquivalent: "").isEnabled = false
        }
        if let request = pending, !drop.receivingPhoto(request.id) {
            let cancel = menu.addItem(withTitle: "Cancel Photo Request", action: #selector(cancelRequest(_:)), keyEquivalent: "")
            cancel.target = self
            cancel.representedObject = request.id
        }
    }

    @objc private func cancelRequest(_ item: NSMenuItem) {
        guard let request = pending, request.id == item.representedObject as? String else { return }
        cancel(request)
    }

    @objc private func camera() { takePhoto() }

    @objc private func browse() {
        guard enabled, pending == nil || browser != nil else { return }
        expire()
        if let browser { browser.show(); return }
        let panel = PhotoBrowser()
        panel.save = { [weak self] in self?.saveOriginal($0) }
        panel.refresh = { [weak self] in self?.requestRecent() }
        panel.dismissed = { [weak self] in
            guard let self else { return }
            self.browser = nil
            self.previews.removeAll()
            self.expires = nil
            if let request = self.pending, request.action == .recent { self.cancel(request) }
            if self.pending == nil { self.update("") }
        }
        browser = panel
        panel.show()
        requestRecent()
    }
}

private struct PhotoPreview {
    let token: String, image: NSImage
    init?(_ token: String, _ encoded: String) {
        guard encoded.utf8.count <= 32768, let bytes = Data(base64Encoded: encoded),
              bytes.base64EncodedString() == encoded, !bytes.isEmpty,
              let src = CGImageSourceCreateWithData(bytes as CFData, nil),
              CGImageSourceGetType(src) as String? == UTType.jpeg.identifier, CGImageSourceGetCount(src) == 1,
              CGImageSourceGetStatus(src) == .statusComplete,
              let meta = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any],
              let w = meta[kCGImagePropertyPixelWidth] as? Int, let h = meta[kCGImagePropertyPixelHeight] as? Int,
              (1...1024).contains(w), (1...1024).contains(h) else { return nil }
        let options = [kCGImageSourceThumbnailMaxPixelSize: 320, kCGImageSourceCreateThumbnailFromImageAlways: true,
                       kCGImageSourceCreateThumbnailWithTransform: true] as CFDictionary
        guard let thumb = CGImageSourceCreateThumbnailAtIndex(src, 0, options) else { return nil }
        self.token = token
        image = NSImage(cgImage: thumb, size: .zero)
    }
}

/// A single short-lived photo picker. No document URLs, recent-items entries,
/// thumbnail cache, or pasteboard copies are created while browsing.
private final class PhotoBrowser: NSObject, NSWindowDelegate {
    var refresh: (() -> Void)?
    var save: ((String) -> Void)?
    var dismissed: (() -> Void)?

    private let panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 604, height: 538),
                                styleMask: [.titled, .closable], backing: .buffered, defer: true)
    private let heading = NSTextField(labelWithString: "From your Galaxy")
    private let detail = NSTextField(wrappingLabelWithString: "")
    private let reload = NSButton()
    private let download = NSButton()
    private let spinner = NSProgressIndicator()
    private let placeholder = NSImageView()
    private var tiles: [NSButton] = []
    private var tokens: [String] = []
    private var selected: String?

    override init() {
        super.init()
        panel.title = "Recent Photos"
        panel.isReleasedWhenClosed = false
        panel.delegate = self
        panel.sharingType = .none
        panel.center()
        let content = panel.contentView!
        heading.font = .systemFont(ofSize: 18, weight: .semibold)
        heading.frame = NSRect(x: 20, y: 491, width: 380, height: 26)
        content.addSubview(heading)
        detail.font = .systemFont(ofSize: 13)
        detail.textColor = .secondaryLabelColor
        content.addSubview(detail)
        reload.title = "Refresh"
        reload.image = NSImage(systemSymbolName: "arrow.clockwise", accessibilityDescription: nil)
        reload.imagePosition = .imageLeading
        reload.action = #selector(refreshPressed)
        reload.target = self
        reload.bezelStyle = .rounded
        reload.frame = NSRect(x: 480, y: 488, width: 104, height: 34)
        content.addSubview(reload)
        download.title = "Save Original"
        download.action = #selector(savePressed)
        download.target = self
        download.bezelStyle = .rounded
        download.frame = NSRect(x: 450, y: 10, width: 134, height: 34)
        panel.defaultButtonCell = download.cell as? NSButtonCell
        content.addSubview(download)
        spinner.style = .spinning
        spinner.isDisplayedWhenStopped = false
        spinner.frame = NSRect(x: 445, y: 495, width: 21, height: 21)
        content.addSubview(spinner)
        placeholder.image = NSImage(systemSymbolName: "photo.stack", accessibilityDescription: nil)
        placeholder.contentTintColor = .tertiaryLabelColor
        placeholder.imageScaling = .scaleProportionallyUpOrDown
        placeholder.frame = NSRect(x: 266, y: 264, width: 72, height: 72)
        content.addSubview(placeholder)
        let center = NSWorkspace.shared.notificationCenter
        for event in [NSWorkspace.screensDidSleepNotification, NSWorkspace.sessionDidResignActiveNotification] {
            center.addObserver(self, selector: #selector(sleep(_:)), name: event, object: nil)
        }
    }

    func show() {
        NSApp.activate(ignoringOtherApps: true)
        panel.makeKeyAndOrderFront(nil)
    }

    func close() { panel.close() }
    @objc private func sleep(_ note: Notification) { close() }
    func windowWillClose(_ notification: Notification) {
        NSWorkspace.shared.notificationCenter.removeObserver(self)
        panel.delegate = nil
        dismissed?()
    }

    func render(_ previews: [PhotoPreview], busy: Bool, message: String) {
        detail.stringValue = message
        detail.alignment = previews.isEmpty ? .center : .left
        detail.frame = previews.isEmpty ? NSRect(x: 52, y: 211, width: 500, height: 40)
                                        : NSRect(x: 20, y: 15, width: 420, height: 22)
        download.isHidden = previews.isEmpty
        reload.isEnabled = !busy
        if busy { spinner.startAnimation(nil) }
        else { spinner.stopAnimation(nil) }
        placeholder.isHidden = !previews.isEmpty
        tiles.forEach { $0.removeFromSuperview() }
        tiles.removeAll()
        tokens = previews.map(\.token)
        if let selected, !tokens.contains(selected) { self.selected = nil }

        for (index, photo) in previews.enumerated() {
            let tile = NSButton(image: photo.image, target: self, action: #selector(selectPhoto(_:)))
            tile.tag = index
            tile.setAccessibilityLabel("Galaxy photo \(index + 1) of \(previews.count)")
            tile.frame = NSRect(x: 20 + 143 * (index % 4), y: 340 - 143 * (index / 4), width: 135, height: 135)
            tile.wantsLayer = true
            tile.isBordered = false
            tile.layer?.masksToBounds = true
            tile.layer?.cornerRadius = 10
            tile.layer?.backgroundColor = NSColor.quaternaryLabelColor.cgColor
            tile.imageScaling = .scaleProportionallyUpOrDown
            tile.isEnabled = !busy
            panel.contentView?.addSubview(tile)
            tiles.append(tile)
        }
        updateSelection()
    }

    private func updateSelection() {
        for tile in tiles {
            let chosen = tokens[tile.tag] == selected
            tile.layer?.borderColor = NSColor.controlAccentColor.cgColor
            tile.layer?.borderWidth = chosen ? 3 : 0
            tile.setAccessibilitySelected(chosen)
        }
        download.isEnabled = selected != nil && reload.isEnabled
    }

    @objc private func selectPhoto(_ tile: NSButton) {
        guard tokens.indices.contains(tile.tag), tiles[tile.tag] === tile else { return }
        selected = tokens[tile.tag]
        updateSelection()
    }
    @objc private func refreshPressed() { refresh?() }
    @objc private func savePressed() {
        if let selected, download.isEnabled { save?(selected) }
    }
}
