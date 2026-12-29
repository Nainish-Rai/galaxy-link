import AppKit

@main enum PanelChecks {
    static func main() throws {
        _ = NSApplication.shared
        let out = URL(fileURLWithPath: CommandLine.arguments[1])
        let panel = LinkPanel()
        let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 352, height: 600),
                              styleMask: .borderless, backing: .buffered, defer: false)
        window.isReleasedWhenClosed = false
        var chosen = [PanelAction]()
        panel.performAction = { chosen.append($0) }
        var state = PanelState()
        panel.start(with: state)
        window.contentView = panel.view
        panel.resized = { window.setContentSize($0) }
        precondition(Lime.font(14).familyName == "Hanken Grotesk")
        func snapshot(_ name: String, _ dark: Bool = false) throws {
            window.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
            let view = panel.view
            window.setContentSize(panel.preferredContentSize)
            view.layoutSubtreeIfNeeded()
            window.displayIfNeeded()
            for control in view.subviews where !control.isHidden {
                precondition(view.bounds.contains(control.frame))
            }
            let image = view.bitmapImageRepForCachingDisplay(in: view.bounds)!
            view.cacheDisplay(in: view.bounds, to: image)
            try image.representation(using: .png, properties: [:])!.write(to: out.appendingPathComponent(name + ".png"))
        }
        func button(_ name: String) -> NSButton {
            let result = panel.view.subviews.compactMap { $0 as? NSButton }.first {
                !$0.isHidden && ($0.title == name || $0.accessibilityLabel() == name)
            }
            precondition(result != nil, name)
            return result!
        }
        try snapshot("disconnected")
        precondition(!button("Find my phone").isEnabled)
        button("Connection options").performClick(nil)
        precondition(chosen == [.connection])
        state.connected = true
        state.route = "Wi-Fi"
        state.battery = 82
        state.nearby = true
        state.syncText = true
        state.syncAlerts = true
        state.bluetooth = true
        state.mobile = true
        state.hotspot = true
        state.canSend = true
        state.canBrowse = true
        state.webcam = true
        state.canRing = true
        state.handoff = true
        panel.refresh(state)
        try snapshot("home")
        try snapshot("home-dark",true)
        button("Send files").performClick(nil)
        button("Clipboard history").performClick(nil)
        button("Recent photos").performClick(nil)
        precondition(chosen.suffix(3) == [.send, .enableHistory, .photos])
        state.notice = "Review the photo request on your Galaxy."
        state.photoPending = true
        panel.refresh(state)
        try snapshot("request")
        button("View photo request").performClick(nil)
        precondition(chosen.last == .photoRequest)
        state.photoPending = false
        state.notice = ""
        state.ringing = true
        panel.refresh(state)
        button("Stop ringing").performClick(nil)
        precondition(chosen.last == .silence)
        state.ringing = false
        state.clipboard = true
        state.transfer = true
        panel.refresh(state)
        button("View transfer").performClick(nil)
        button("Clipboard history").performClick(nil)
        precondition(chosen.suffix(2) == [.transfer,.history])
        button("Settings").performClick(nil)
        try snapshot("settings")
        button("Clipboard sync").performClick(nil)
        button("Phone notifications").performClick(nil)
        precondition(chosen.suffix(2) == [.syncText,.syncAlerts])
        button("Close settings").performClick(nil)
        button("All controls").performClick(nil)
        precondition(chosen.last == .all)
        print("Offline, connected, history, transfer, ringing, settings and full controls passed using synthetic data.")
    }
}
