import AppKit
import ImageIO
import UniformTypeIdentifiers

/// Keep the window at the user's chosen size when the phone changes orientation.
private final class WebcamImageView: NSImageView {
    override var intrinsicContentSize: NSSize {
        NSSize(width: NSView.noIntrinsicMetric, height: NSView.noIntrinsicMetric)
    }
}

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
    private weak var instructionTitle: NSTextField?
    private weak var stopButton: NSButton?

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
                instructionTitle?.stringValue = "Starting camera…"
                instructions?.stringValue = "Keep the webcam screen open on your Galaxy."
                stopButton?.title = "Stop webcam"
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
                    if self.sequence == 1 {
                        self.instructions?.isHidden = true
                        self.instructionTitle?.isHidden = true
                    }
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
        let status = live && sequence > 0 ? "Live · " + CameraBridge.shared.statusText : "Wi-Fi · Video only"
        if detail?.stringValue != status { detail?.stringValue = status }
    }

    private func makePreview() -> NSWindow {
        let panel = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 640, height: 588),
                             styleMask: [.titled, .closable, .miniaturizable, .resizable],
                             backing: .buffered, defer: false)
        panel.title = "Galaxy Webcam"
        panel.titleVisibility = .hidden
        panel.titlebarAppearsTransparent = true
        panel.backgroundColor = Lime.raised
        panel.isRestorable = false
        panel.isReleasedWhenClosed = false
        panel.contentMinSize = NSSize(width: 440, height: 300)
        panel.delegate = self

        let root = LimeSurface(Lime.raised)
        panel.contentView = root
        let title = NSTextField(labelWithString: "Galaxy Webcam")
        title.font = Lime.font(22, .semibold)
        title.textColor = Lime.fg

        let stage = LimeSurface(Lime.surface, radius: 24)
        let view = WebcamImageView()
        view.wantsLayer = true
        view.layer?.cornerRadius = 24
        view.layer?.masksToBounds = true
        view.imageScaling = .scaleProportionallyUpOrDown
        view.setAccessibilityLabel("Galaxy camera preview")
        let prompt = NSTextField(labelWithString: "Choose a camera on your Galaxy")
        prompt.font = Lime.font(18, .semibold)
        prompt.textColor = Lime.fg
        let label = NSTextField(wrappingLabelWithString:
            "Open the webcam request in Galaxy Link on your phone and select the front or rear camera.")
        label.textColor = Lime.fg2
        label.alignment = .center
        label.font = Lime.font(14)
        let status = NSTextField(wrappingLabelWithString: "")
        status.font = Lime.font(14)
        status.textColor = Lime.fg2
        let button = LimeButton("Cancel request", target: self, action: #selector(stop))
        button.keyEquivalent = "\u{1b}"
        for control in [title, stage, view, prompt, label, status, button] as [NSView] {
            control.translatesAutoresizingMaskIntoConstraints = false
            root.addSubview(control)
        }
        NSLayoutConstraint.activate([
            title.leadingAnchor.constraint(equalTo: stage.leadingAnchor),
            title.topAnchor.constraint(equalTo: root.topAnchor, constant: 8),
            stage.topAnchor.constraint(equalTo: root.topAnchor, constant: 56),
            stage.leadingAnchor.constraint(equalTo: root.leadingAnchor, constant: 24),
            stage.trailingAnchor.constraint(equalTo: root.trailingAnchor, constant: -24),
            stage.bottomAnchor.constraint(equalTo: button.topAnchor, constant: -24),
            view.topAnchor.constraint(equalTo: stage.topAnchor),
            view.bottomAnchor.constraint(equalTo: stage.bottomAnchor),
            view.leadingAnchor.constraint(equalTo: stage.leadingAnchor),
            view.trailingAnchor.constraint(equalTo: stage.trailingAnchor),
            prompt.centerXAnchor.constraint(equalTo: stage.centerXAnchor),
            prompt.centerYAnchor.constraint(equalTo: stage.centerYAnchor, constant: -24),
            label.centerXAnchor.constraint(equalTo: stage.centerXAnchor),
            label.topAnchor.constraint(equalTo: prompt.bottomAnchor, constant: 8),
            label.widthAnchor.constraint(equalToConstant: 320),
            status.leadingAnchor.constraint(equalTo: stage.leadingAnchor),
            status.trailingAnchor.constraint(equalTo: button.leadingAnchor, constant: -16),
            status.centerYAnchor.constraint(equalTo: button.centerYAnchor),
            button.bottomAnchor.constraint(equalTo: root.bottomAnchor, constant: -24),
            button.trailingAnchor.constraint(equalTo: stage.trailingAnchor),
            button.widthAnchor.constraint(equalToConstant: 144)
        ])
        image = view
        instructions = label
        instructionTitle = prompt
        stopButton = button
        detail = status
        updateDetail()
        return panel
    }

    @objc func showPreview() {
        guard pending != nil || request() else { return }
        if window == nil {
            window = makePreview()
            window?.center()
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
