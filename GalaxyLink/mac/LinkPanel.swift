import AppKit

/// The menu bar panel only displays capabilities. Commands and confirmation
/// stay with the modules that own the currently authenticated session.
struct PanelState: Equatable {
    var connected = false, nearby = false, canSend = false, canBrowse = false
    var handoff = false, incomingPage = false, photoPending = false
    var webcam = false, preview = false, canRing = false, ringing = false
    var media = false, call = false, transfer = false, clipboard = false
    var syncText = false, syncAlerts = false, bluetooth = false, mobile = false
    var hotspot = false, testing = false
    var route = "", issue = ""
    var battery = -1
    var testResult = "", notice = ""
}

enum PanelAction: Equatable {
    case photoRequest, all, send, transfer, call, media, camera, photos, viewCamera
    case history, enableHistory, handoff, find, silence, connection, hotspot
    case syncText, syncAlerts, bluetooth, mobile, test, automations, calls
}

private func label(_ value: String, _ size: CGFloat, _ weight: NSFont.Weight = .regular,
                   _ color: NSColor = Lime.fg) -> NSTextField {
    let field = NSTextField(labelWithString: value)
    field.font = Lime.font(size, weight)
    field.textColor = color
    field.lineBreakMode = .byTruncatingTail
    field.maximumNumberOfLines = 1
    return field
}

private func symbol(_ name: String, _ size: CGFloat = 16) -> NSImage? {
    NSImage(systemSymbolName: name, accessibilityDescription: nil)?
        .withSymbolConfiguration(.init(pointSize: size, weight: .regular))
}

private final class ActionRow: LimeButton {
    var command: PanelAction = .all
    private let glyph = NSImageView(), accessory = NSImageView()
    private let name = label("", 14, .medium), note = label("", 12, .regular, Lime.fg3)
    private let track = LimeSurface(.clear, radius: 11), dot = LimeSurface(.clear, radius: 8)
    private var checked: Bool?

    init(target: AnyObject, action: Selector) {
        super.init("", style: .ghost, target: target, action: action)
        for view in [glyph, name, note, accessory, track, dot] {
            view.setAccessibilityElement(false)
            addSubview(view)
        }
        glyph.imageScaling = .scaleProportionallyDown
        accessory.imageScaling = .scaleProportionallyDown
        note.alignment = .right
    }
    required init?(coder: NSCoder) { nil }
    override func hitTest(_ point: NSPoint) -> NSView? { super.hitTest(point) == nil ? nil : self }

    func show(_ cmd: PanelAction, _ title: String, _ icon: String, enabled: Bool = true,
              hint: String = "", toggle: Bool? = nil, arrow: Bool = true) {
        command = cmd
        checked = toggle
        isEnabled = enabled
        glyph.image = symbol(icon)
        glyph.contentTintColor = enabled ? Lime.fg2 : Lime.disabled
        name.textColor = enabled ? Lime.fg : Lime.disabled
        name.stringValue = title
        note.stringValue = hint
        setAccessibilityLabel(title)
        setAccessibilityHelp(hint.isEmpty ? nil : hint)
        setAccessibilityRole(toggle == nil ? .button : .checkBox)
        setAccessibilityValue(toggle.map { NSNumber(value: $0) })
        toolTip = hint.isEmpty ? nil : hint
        track.isHidden = toggle == nil
        dot.isHidden = toggle == nil
        if let toggle {
            track.fill = toggle ? Lime.accent : Lime.surface3
            dot.fill = toggle ? Lime.onAccent : Lime.fg3
        }
        accessory.image = symbol("chevron.right", 11)
        accessory.contentTintColor = Lime.fg3
        accessory.isHidden = !arrow || toggle != nil || !enabled
        needsLayout = true
        needsDisplay = true
    }

    override func layout() {
        super.layout()
        let y = bounds.midY, right = bounds.maxX - 12
        glyph.frame = NSRect(x: 12, y: y - 10, width: 20, height: 20)
        accessory.frame = NSRect(x: right - 10, y: y - 8, width: 10, height: 16)
        track.frame = NSRect(x: right - 38, y: y - 11, width: 38, height: 22)
        dot.frame = NSRect(x: right - (checked == true ? 19 : 35), y: y - 8, width: 16, height: 16)
        let end = right - (checked != nil ? 46 : accessory.isHidden ? 0 : 18)
        let hintWidth = min(118, ceil(note.intrinsicContentSize.width) + 10)
        note.frame = NSRect(x: end - hintWidth, y: y - 10, width: hintWidth, height: 20)
        name.frame = NSRect(x: 44, y: y - 10, width: max(0, end - hintWidth - 48), height: 20)
    }
    override func draw(_ dirtyRect: NSRect) {
        let path = NSBezierPath(roundedRect: bounds.insetBy(dx: 1, dy: 1), xRadius: 10, yRadius: 10)
        if isEnabled && (isHighlighted || hovered) {
            (isHighlighted ? Lime.surface2 : Lime.surface).setFill()
            path.fill()
        }
        if window?.firstResponder === self && window?.isKeyWindow == true {
            Lime.accentLine.setStroke()
            path.lineWidth = 2
            path.stroke()
        }
    }
}

/// The Galaxy's display carries the same interlocking mark as the Mac shown on the phone.
private final class PhoneOutline: NSView {
    var connected = false { didSet { needsDisplay = true } }
    override func draw(_ dirtyRect: NSRect) {
        let frame = NSRect(x: 3, y: 2, width: 42, height: 72)
        let outline = NSBezierPath(roundedRect: frame, xRadius: 9, yRadius: 9)
        (connected ? Lime.fg : Lime.fg3).setStroke()
        outline.lineWidth = 2
        outline.stroke()
        Lime.fg.setFill()
        NSBezierPath(ovalIn: NSRect(x: 22.5, y: 66.5, width: 3, height: 3)).fill()
        let bottom = NSBezierPath(roundedRect: NSRect(x: 17, y: 7, width: 14, height: 1.5), xRadius: 1, yRadius: 1)
        bottom.fill()
    }
}

private final class PanelCanvas: LimeSurface {
    override var isFlipped: Bool { true }
}

final class LinkPanel: NSViewController {
    var resized: ((NSSize) -> Void)?
    var performAction: ((PanelAction) -> Void)?
    private let canvas = PanelCanvas(Lime.page)
    private let heading = label("Galaxy Link", 22, .semibold)
    private let logo = NSImageView(), phone = PhoneOutline(), screen = NSImageView()
    private let hero = LimeSurface(Lime.surface, radius: 16), light = LimeSurface(.clear, radius: 4)
    private let device = label("Galaxy", 28, .semibold), detail = label("", 14, .regular, Lime.fg2)
    private let status = label("", 14, .medium)
    private let section = label("Quick actions", 18, .semibold)
    private let line = LimeSurface(Lime.line)
    private let notice = label("", 13, .medium, Lime.fg2)
    private lazy var settings = LimeButton("", style: .secondary, target: self, action: #selector(changePage))
    private lazy var primary = LimeButton("", target: self, action: #selector(pressPrimary))
    private lazy var footer = LimeButton("All controls", style: .ghost, target: self, action: #selector(pressAll))
    private var rows = [ActionRow]()
    private var primaryAction: PanelAction = .send
    private var state: PanelState?
    private var inSettings = false
    private let width: CGFloat = 352

    init() { super.init(nibName: nil, bundle: nil) }
    required init?(coder: NSCoder) { nil }
    override func loadView() {
        view = canvas
        for v in [logo, heading, settings, hero, device, detail, status, light, phone, screen, primary, section, line, notice, footer] {
            canvas.addSubview(v)
        }
        logo.image = NSImage(named: "GalaxyLinkTemplate") ?? symbol("link")
        logo.contentTintColor = Lime.fg
        screen.contentTintColor = Lime.fg
        for icon in [screen, logo] {
            icon.imageScaling = .scaleProportionallyUpOrDown
            icon.setAccessibilityElement(false)
        }
        heading.setAccessibilityRole(NSAccessibility.Role(rawValue: "AXHeading"))
        section.setAccessibilityRole(NSAccessibility.Role(rawValue: "AXHeading"))
        footer.image = symbol("ellipsis.circle")
        for _ in 0..<9 {
            let row = ActionRow(target: self, action: #selector(choose(_:)))
            rows.append(row)
            canvas.addSubview(row)
        }
    }

    func start(with state: PanelState) {
        loadViewIfNeeded()
        inSettings = false
        self.state = nil
        refresh(state)
    }
    func refresh(_ next: PanelState) {
        guard state != next else { return }
        state = next
        render(next)
    }
    @objc private func changePage() {
        guard let state else { return }
        inSettings.toggle()
        render(state)
        view.window?.makeFirstResponder(settings)
    }
    @objc private func choose(_ sender: ActionRow) {
        guard !sender.isHidden, sender.isEnabled else { return }
        performAction?(sender.command)
    }
    @objc private func pressPrimary() {
        if primary.isEnabled && !primary.isHidden { performAction?(primaryAction) }
    }
    @objc private func pressAll() { performAction?(.all) }

    private func render(_ s: PanelState) {
        heading.stringValue = inSettings ? "Settings" : "Galaxy Link"
        settings.image = symbol(inSettings ? "xmark" : "gearshape")
        settings.setAccessibilityLabel(inSettings ? "Close settings" : "Settings")
        settings.toolTip = inSettings ? "Close settings" : "Settings"
        let show = !inSettings
        for v in [hero, device, status, detail, light, phone, screen, primary] { v.isHidden = !show }
        let w = width
        logo.frame = NSRect(x: 20, y: 24, width: 24, height: 24)
        heading.frame = NSRect(x: 54, y: 21, width: 208, height: 30)
        settings.frame = NSRect(x: w - 56, y: 18, width: 36, height: 36)
        hero.frame = NSRect(x: 20, y: 72, width: w - 40, height: 172)
        status.stringValue = s.connected ? "Connected" : "Disconnected"
        status.textColor = Lime.fg2
        light.fill = s.connected ? Lime.success : Lime.fg3
        light.frame = NSRect(x: 40, y: 98, width: 8, height: 8)
        status.frame = NSRect(x: 54, y: 92, width: 192, height: 22)
        device.frame = NSRect(x: 39, y: 115, width: 210, height: 36)
        phone.connected = s.connected
        phone.frame = NSRect(x: w - 90, y: 91, width: 48, height: 76)
        screen.image = s.connected ? logo.image : symbol("link.badge.plus") ?? symbol("link")
        screen.frame = NSRect(x: w - 76, y: 118, width: 20, height: 20)
        let charge = (0...100).contains(s.battery) ? "\(s.battery)% battery" : nil
        let connection = [s.route, s.nearby ? "Nearby" : nil, charge].compactMap { $0 }.joined(separator: "  ·  ")
        let summary = s.connected ? connection : s.issue.isEmpty ? "Waiting for your phone" : s.issue
        detail.stringValue = summary
        detail.toolTip = summary
        detail.frame = NSRect(x: 40, y: 152, width: w - 136, height: 22)
        if detail.intrinsicContentSize.width > detail.frame.width && s.connected {
            detail.stringValue = [s.route, charge].compactMap { $0 }.joined(separator: "  ·  ")
        }

        let main: (PanelAction,String,String)
        if s.ringing { main = (.silence,"Stop ringing","bell.slash") }
        else if s.call { main = (.call,"Call controls","phone") }
        else if s.transfer { main = (.transfer,"View transfer","arrow.up.arrow.down") }
        else if s.photoPending { main = (.photoRequest,"View photo request","camera") }
        else if s.incomingPage { main = (.handoff,"Continue from Galaxy","safari") }
        else if !s.connected { main = (.connection,"Connection options","antenna.radiowaves.left.and.right") }
        else if !s.canSend { main = (.connection,"Check sharing settings","gearshape") }
        else { main = (.send,"Send files","arrow.up.right") }
        primaryAction = main.0
        primary.title = main.1
        primary.image = symbol(main.2)
        primary.frame = NSRect(x: 40, y: 184, width: w - 80, height: 40)
        var index = 0
        func row(_ action: PanelAction, _ text: String, _ icon: String, enabled: Bool = true,
                 hint: String = "", toggle: Bool? = nil, arrow: Bool = true) {
            rows[index].show(action, text, icon, enabled: enabled, hint: hint, toggle: toggle, arrow: arrow)
            index += 1
        }
        section.stringValue = show ? "Quick actions" : "Sync and connection"
        section.frame = NSRect(x: 20, y: show ? 268 : 76, width: w - 40, height: 24)
        if show {
            row(.photos, "Recent photos", "photo.on.rectangle", enabled: s.canBrowse)
            row(.camera, "Take a photo", "camera", enabled: s.canBrowse && !s.photoPending)
            row(s.clipboard ? .history : .enableHistory, "Clipboard history", "clipboard",
                hint: s.clipboard ? "⌥V" : "Set up")
            row(.handoff, "Handoff", "arrow.right.square", enabled: s.handoff || s.incomingPage)
            row(.viewCamera, "Galaxy webcam", "video", enabled: s.webcam || s.preview,
                hint: s.preview ? "View" : s.connected && !s.webcam ? "Wi-Fi required" : "")
            if s.media { row(.media, "Media controls", "playpause") }
            row(s.ringing ? .silence : .find, s.ringing ? "Stop ringing" : "Find my phone",
                s.ringing ? "bell.slash" : "bell", enabled: s.canRing, hint: s.canRing && !s.ringing ? "Ring" : "", arrow: false)
        } else {
            row(.syncText, "Clipboard sync", "clipboard", toggle: s.syncText)
            row(.syncAlerts, "Phone notifications", "bell", toggle: s.syncAlerts)
            row(.bluetooth, "Bluetooth fallback", "antenna.radiowaves.left.and.right", toggle: s.bluetooth)
            row(.mobile, "Mobile data fallback", "cellularbars", toggle: s.mobile)
            row(.automations, "Automations", "switch.2")
            row(.calls, "Bluetooth calls", "phone")
            row(.hotspot, "Request hotspot", "personalhotspot", enabled: s.hotspot)
            row(.test, "Test connection", "waveform.path.ecg", enabled: s.connected && !s.testing, hint: s.testResult, arrow: false)
        }
        let top: CGFloat = show ? 300 : 110
        for (position, item) in rows.enumerated() {
            item.isHidden = position >= index
            item.frame = NSRect(x: 12, y: top + CGFloat(position)*40, width: w - 24, height: 40)
        }
        var bottom = top + CGFloat(index)*40 + 8
        notice.stringValue = s.notice
        notice.isHidden = s.notice.isEmpty
        if !notice.isHidden {
            notice.maximumNumberOfLines = 2
            notice.lineBreakMode = .byWordWrapping
            notice.toolTip = s.notice
            notice.frame = NSRect(x: 24, y: bottom, width: w - 48, height: 38)
            bottom += 44
        }
        line.frame = NSRect(x: 20, y: bottom, width: w - 40, height: 1)
        footer.frame = NSRect(x: 12, y: bottom + 7, width: w - 24, height: 40)
        let size = NSSize(width: w, height: bottom + 54)
        if preferredContentSize != size { preferredContentSize = size; canvas.setFrameSize(size); resized?(size) }
    }
}
