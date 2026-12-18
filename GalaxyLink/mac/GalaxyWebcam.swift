import AppKit
import ImageIO
import UniformTypeIdentifiers

/// A local Wi-Fi preview. The user's Mac request and a fresh, on-phone
/// approval both precede the first frame. No resumable sessions or recording.
final class GalaxyWebcam: NSObject, NSWindowDelegate {
    typealias Frame = [String: Any]
    var transmit: ((Frame) -> Bool)?
    var changed: (() -> Void)?
    private let decodeQueue = DispatchQueue(label: "local.galaxylink.webcam", qos: .userInitiated)
    private var enabled = false
    private var wifi = false
    private var pending: String?
    private var live = false
    private var decoding = false
    private var sequence = 0
    private var deadline: TimeInterval = 0
    private var timer: Timer?
    private var feedback = ""
    private var window: NSWindow?
    private weak var image: NSImageView?
    private weak var detail: NSTextField?
    private weak var instructions: NSTextField?

    private var available: Bool { enabled && wifi }
    var status: Frame {
        ["webcamEnabled": enabled, "webcamReady": available,
         "webcamRequested": pending != nil && !live, "webcamLive": live]
    }

    override init() {
        super.init()
        let center = NSWorkspace.shared.notificationCenter
        for name in [NSWorkspace.willSleepNotification, NSWorkspace.sessionDidResignActiveNotification] {
            center.addObserver(self, selector: #selector(inactive(_:)), name: name, object: nil)
        }
    }

    deinit { NSWorkspace.shared.notificationCenter.removeObserver(self) }

    @objc private func inactive(_ notification: Notification) { stop() }

    func configure(enabled: Bool, medium: String) {
        self.enabled = enabled
        wifi = medium == "wifi"
        if !available && pending != nil { finish("Webcam disconnected", tellPhone: false) }
    }

    func clear() {
        enabled = false
        wifi = false
        if pending != nil { finish("", tellPhone: false) }
        feedback = ""
    }

    private func send(_ action: String, id: String, seq: Int = 0) -> Bool {
        transmit?(["kind": "webcam", "id": id, "action": action, "seq": seq,
                   "at": Int64(Date().timeIntervalSince1970 * 1000)]) == true
    }

    @discardableResult
    func request() -> Bool {
        guard available, pending == nil else { return false }
        let id = UUID().uuidString.lowercased()
        guard send("start", id: id) else {
            feedback = "Couldn’t reach your Galaxy"
            changed?()
            return false
        }
        pending = id
        feedback = ""
        deadline = ProcessInfo.processInfo.systemUptime + 65
        let watch = Timer(timeInterval: 1, repeats: true) { [weak self] _ in self?.expire() }
        timer = watch
        RunLoop.main.add(watch, forMode: .common)
        changed?()
        return true
    }

    func expire(now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        if pending != nil && now >= deadline { finish("Webcam timed out", tellPhone: true) }
    }

    @objc func stop() {
        if pending != nil { finish("", tellPhone: true) }
    }

    private func finish(_ reason: String, tellPhone: Bool) {
        guard let id = pending else { return }
        pending = nil
        live = false
        decoding = false
        sequence = 0
        timer?.invalidate()
        timer = nil
        image?.image = nil
        CameraBridge.shared.stop()
        if tellPhone && available { _ = send("stop", id: id) }
        window?.delegate = nil
        window?.close()
        window = nil
        feedback = reason
        changed?()
    }

    func receive(_ frame: Frame) {
        expire()
        guard available, let id = pending, id == frame["id"] as? String else { return }
        switch frame["kind"] as? String {
        case "webcamState":
            guard frame.count == 3, let state = frame["state"] as? String else { return }
            switch state {
            case "waiting": break
            case "live":
                guard !live else { return }
                live = true
                deadline = ProcessInfo.processInfo.systemUptime + 12
                instructions?.stringValue = "Starting the camera…"
                changed?()
            case "expired": finish("Webcam request expired", tellPhone: false)
            case "denied": finish("Webcam request declined", tellPhone: false)
            case "busy": finish("Galaxy camera is busy", tellPhone: false)
            case "stopped": finish("", tellPhone: false)
            case "failed": finish("Galaxy camera unavailable", tellPhone: false)
            default: break
            }
        case "webcamFrame":
            guard live, !decoding, frame.count == 4, let number = frame["seq"] as? NSNumber,
                  CFGetTypeID(number) != CFBooleanGetTypeID(),
                  !["d", "f"].contains(String(cString: number.objCType)),
                  number as? Int == sequence + 1, let data = frame["data"] as? String,
                  data.utf8.count <= 87_384 else { return }
            decoding = true
            decodeQueue.async { [weak self] in
                let decoded = autoreleasepool { Self.decode(data) }
                DispatchQueue.main.async {
                    self?.expire()
                    guard let self, self.pending == id, self.live, self.decoding else { return }
                    guard let (jpeg, pixels) = decoded else {
                        self.finish("Invalid webcam frame", tellPhone: true)
                        return
                    }
                    self.decoding = false
                    self.sequence += 1
                    guard self.send("ack", id: id, seq: self.sequence) else {
                        self.finish("Webcam disconnected", tellPhone: true)
                        return
                    }
                    self.deadline = ProcessInfo.processInfo.systemUptime + 12
                    self.image?.image = NSImage(cgImage: pixels, size: .zero)
                    self.instructions?.isHidden = true
                    CameraBridge.shared.publish(jpeg)
                    self.updateDetail()
                }
            }
        default: break
        }
    }

    private static func decode(_ encoded: String) -> (Data, CGImage)? {
        guard let bytes = Data(base64Encoded: encoded), bytes.count <= 65_536,
              bytes.starts(with: [0xff,0xd8,0xff]), bytes.suffix(2).elementsEqual([0xff,0xd9]),
              let src = CGImageSourceCreateWithData(bytes as CFData,nil),
              CGImageSourceGetType(src) as String? == UTType.jpeg.identifier,
              CGImageSourceGetCount(src) == 1, CGImageSourceGetStatus(src) == .statusComplete,
              let props = CGImageSourceCopyPropertiesAtIndex(src,0,nil) as? [CFString:Any],
              let w = props[kCGImagePropertyPixelWidth] as? Int, let h = props[kCGImagePropertyPixelHeight] as? Int,
              (1...640).contains(w), (1...640).contains(h), w*h <= 640*480,
              let pixels = CGImageSourceCreateImageAtIndex(src,0,[kCGImageSourceShouldCacheImmediately:true] as CFDictionary),
              pixels.width == w, pixels.height == h, CGImageSourceGetStatusAtIndex(src,0) == .statusComplete else { return nil }
        return (bytes,pixels)
    }

    func appendMenu(to menu: NSMenu) {
        guard enabled else { return }
        let title = pending == nil ? "Start Galaxy Webcam…" : "Show Galaxy Webcam"
        let item = menu.addItem(withTitle: title, action: #selector(showPreview), keyEquivalent: "")
        item.target = self
        item.image = NSImage(systemSymbolName: "video", accessibilityDescription: nil)
        item.isEnabled = available
        if !wifi { item.subtitle = "Connect both devices to the same Wi-Fi" }
        else if !feedback.isEmpty { item.subtitle = feedback }
        if pending != nil {
            item.subtitle = live ? "Live over Wi-Fi" : "Waiting for permission on your Galaxy"
            let cancel = menu.addItem(withTitle: live ? "Stop Galaxy Webcam" : "Cancel Webcam Request",
                                      action: #selector(stop), keyEquivalent: "")
            cancel.target = self
        }
    }

    private func updateDetail() {
        let status = live && sequence > 0 ? "Live  ·  " + CameraBridge.shared.statusText : "Wi-Fi  ·  Video only"
        if detail?.stringValue != status { detail?.stringValue = status }
    }

    @objc private func showPreview() {
        guard pending != nil || request() else { return }
        if window == nil {
            let panel = NSWindow(contentRect: NSRect(x: 0,y: 0,width: 584,height: 446),
                                 styleMask: [.titled,.closable,.miniaturizable,.resizable], backing: .buffered, defer: false)
            panel.title = "Galaxy Webcam"
            panel.isReleasedWhenClosed = false
            panel.contentMinSize = NSSize(width: 440,height: 285)
            panel.delegate = self
            let root = panel.contentView!
            let view = NSImageView()
            view.wantsLayer = true
            view.layer?.backgroundColor = NSColor.black.cgColor
            view.imageScaling = .scaleProportionallyUpOrDown
            let label = NSTextField(wrappingLabelWithString:
                "Open the webcam request in Galaxy Link on your phone. Choose the front or rear camera to begin.")
            label.textColor = .white
            label.alignment = .center
            label.font = .systemFont(ofSize: 16, weight: .medium)
            let status = NSTextField(wrappingLabelWithString: "")
            status.textColor = .secondaryLabelColor
            let button = NSButton(title: "Stop", target: self, action: #selector(stop))
            button.bezelStyle = .rounded
            button.keyEquivalent = "\u{1b}"
            for control in [view,label,status,button] as [NSView] {
                control.translatesAutoresizingMaskIntoConstraints = false
                root.addSubview(control)
            }
            NSLayoutConstraint.activate([
                view.topAnchor.constraint(equalTo:root.topAnchor),
                view.leadingAnchor.constraint(equalTo:root.leadingAnchor),
                view.trailingAnchor.constraint(equalTo:root.trailingAnchor),
                view.bottomAnchor.constraint(equalTo:root.bottomAnchor,constant:-62),
                label.centerXAnchor.constraint(equalTo:view.centerXAnchor),
                label.centerYAnchor.constraint(equalTo:view.centerYAnchor),
                label.widthAnchor.constraint(equalToConstant:340),
                status.leadingAnchor.constraint(equalTo:root.leadingAnchor,constant:16),
                status.trailingAnchor.constraint(equalTo:button.leadingAnchor,constant:-12),
                status.centerYAnchor.constraint(equalTo:button.centerYAnchor),
                button.centerYAnchor.constraint(equalTo:root.bottomAnchor,constant:-31),
                button.trailingAnchor.constraint(equalTo:root.trailingAnchor,constant:-16),
                button.widthAnchor.constraint(equalToConstant:80)
            ])
            image = view
            instructions = label
            detail = status
            updateDetail()
            panel.center()
            window = panel
        }
        NSApp.activate(ignoringOtherApps: true)
        window?.makeKeyAndOrderFront(nil)
    }

    func windowWillClose(_ notification: Notification) {
        // Avoid recursively closing the window that initiated the stop.
        window = nil
        stop()
    }
}
