import AppKit
import CoreText

/// Lime sizing and type with Apple system colors. Resolve at draw time so
/// an open panel follows system appearance without recreating its controls.
enum Lime {
    private static func role(_ light: Int, _ dark: Int) -> NSColor {
        NSColor(name: nil) { appearance in
            let rgb = appearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? dark : light
            return NSColor(srgbRed: CGFloat(rgb >> 16) / 255, green: CGFloat(rgb >> 8 & 255) / 255,
                           blue: CGFloat(rgb & 255) / 255, alpha: 1)
        }
    }
    // Apple HIG unified grays, increased-contrast blue for small button labels.
    // Keep action colors independent of the user's custom Mac accent color.
    static let page = role(0xffffff, 0x000000)
    static let surface = role(0xf2f2f7, 0x1c1c1e)
    static let surface2 = role(0xe5e5ea, 0x2c2c2e)
    static let surface3 = role(0xd1d1d6, 0x3a3a3c)
    static let raised = role(0xffffff, 0x242426)
    static let fg = NSColor.labelColor
    static let fg2 = role(0x48484a, 0xd1d1d6)
    static let fg3 = role(0x636366, 0xaeaeb2)
    static let disabled = NSColor.disabledControlTextColor
    static let accent = role(0x1e6ef4, 0x5cb8ff)
    static let accentHover = role(0x0072de, 0x6dd9ff) // One UI primary dark / Apple cyan
    static let accentActive = role(0x564ade, 0x0091ff)
    static let accentLine = accent
    static let wash = NSColor.unemphasizedSelectedContentBackgroundColor
    static let line = NSColor.separatorColor
    static let ink = fg
    static let onAccent = page
    static let success = role(0x008932, 0x4ad968)
    static let danger = NSColor.systemRed

    private static let family: NSFontDescriptor? = {
        let bundled = Bundle.main.url(forResource: "HankenGrotesk", withExtension: "ttf")
        // The isolated command-line view tests run from the project directory.
        let url = bundled ?? URL(fileURLWithPath: "brand/HankenGrotesk.ttf")
        guard bundled != nil || Bundle.main.bundleIdentifier == nil else { return nil }
        CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
        return NSFont(name: "HankenGrotesk-Regular", size: 14)?.fontDescriptor
    }()
    static func font(_ size: CGFloat, _ weight: NSFont.Weight = .regular) -> NSFont {
        let value = weight >= .semibold ? 600 : weight >= .medium ? 500 : 400
        let axis = NSFontDescriptor.AttributeName(kCTFontVariationAttribute as String)
        if let descriptor = family?.addingAttributes([axis: [NSNumber(value: 0x77676874): value]]),
           let font = NSFont(descriptor: descriptor, size: size) { return font }
        return .systemFont(ofSize: size, weight: weight)
    }
}

class LimeSurface: NSView {
    var fill: NSColor { didSet { needsDisplay = true } }
    let radius: CGFloat
    init(_ fill: NSColor, radius: CGFloat = 0) {
        self.fill = fill
        self.radius = radius
        super.init(frame: .zero)
    }
    required init?(coder: NSCoder) { nil }
    override func draw(_ dirtyRect: NSRect) {
        fill.setFill()
        NSBezierPath(roundedRect: bounds, xRadius: radius, yRadius: radius).fill()
    }
    override func viewDidChangeEffectiveAppearance() {
        super.viewDidChangeEffectiveAppearance()
        needsDisplay = true
    }
}

class LimeButton: NSButton {
    enum Style { case primary, secondary, ghost, ink }
    var style: Style { didSet { needsDisplay = true } }
    private(set) var hovered = false
    private var tracking: NSTrackingArea?
    init(_ title: String, style: Style = .primary, target: AnyObject?, action: Selector?) {
        self.style = style
        super.init(frame: .zero)
        self.title = title
        self.target = target
        self.action = action
        font = Lime.font(14, .medium)
        isBordered = false
        setButtonType(.momentaryChange)
        focusRingType = .none
    }
    required init?(coder: NSCoder) { nil }
    override var intrinsicContentSize: NSSize {
        NSSize(width: ceil((title as NSString).size(withAttributes: [.font: font ?? Lime.font(14)]).width) + 32,
               height: 40)
    }
    override func updateTrackingAreas() {
        super.updateTrackingAreas()
        if let tracking { removeTrackingArea(tracking) }
        let area = NSTrackingArea(rect: .zero, options: [.inVisibleRect, .mouseEnteredAndExited, .activeAlways],
                                  owner: self, userInfo: nil)
        addTrackingArea(area)
        tracking = area
    }
    override func mouseEntered(with event: NSEvent) { hovered = true; needsDisplay = true }
    override func mouseExited(with event: NSEvent) { hovered = false; needsDisplay = true }
    override func viewDidChangeEffectiveAppearance() {
        super.viewDidChangeEffectiveAppearance()
        needsDisplay = true
    }
    override func draw(_ dirtyRect: NSRect) {
        let normal: NSColor
        let text: NSColor
        switch style {
        case .primary:
            normal = isHighlighted ? Lime.accentActive : hovered ? Lime.accentHover : Lime.accent
            text = Lime.onAccent
        case .ink:
            normal = isHighlighted ? Lime.fg3 : hovered ? Lime.fg2 : Lime.ink
            text = Lime.page
        case .secondary, .ghost:
            normal = isHighlighted ? Lime.surface3 : hovered ? Lime.surface2 : style == .ghost ? .clear : Lime.surface
            text = Lime.fg
        }
        let radius = bounds.height / 2
        let shape = NSBezierPath(roundedRect: bounds, xRadius: radius, yRadius: radius)
        (isEnabled ? normal : style == .ghost ? .clear : Lime.surface2).setFill()
        shape.fill()
        if window?.firstResponder === self, window?.isKeyWindow == true {
            Lime.accentLine.setStroke()
            let focus = NSBezierPath(roundedRect: bounds.insetBy(dx: 1, dy: 1), xRadius: radius, yRadius: radius)
            focus.lineWidth = 2
            focus.stroke()
        }
        let color = isEnabled ? text : Lime.disabled
        let attrs: [NSAttributedString.Key:Any] = [.font: font ?? Lime.font(14), .foregroundColor: color]
        let title = self.title as NSString
        let size = title.size(withAttributes: attrs)
        let extra: CGFloat = image == nil ? 0 : title.length == 0 ? 16 : 24
        let x = (bounds.width - size.width - extra) / 2
        if let image {
            let icon = image.copy() as! NSImage
            icon.isTemplate = false
            let aspect = icon.size.width / max(1,icon.size.height)
            let w = 16 * min(1,aspect), h = 16 / max(1,aspect)
            let rect = NSRect(x: x + (16 - w)/2, y: (bounds.height-h)/2, width: w, height: h)
            NSGraphicsContext.current?.cgContext.beginTransparencyLayer(auxiliaryInfo: nil)
            icon.draw(in: rect, from: .zero, operation: .sourceOver, fraction: 1, respectFlipped: true, hints: nil)
            color.setFill()
            rect.fill(using: .sourceIn)
            NSGraphicsContext.current?.cgContext.endTransparencyLayer()
        }
        title.draw(at: NSPoint(x: x + extra, y: (bounds.height - size.height)/2), withAttributes: attrs)
    }
}
