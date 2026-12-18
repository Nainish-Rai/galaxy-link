import AppKit
import AVFoundation
import CryptoKit
import IOBluetooth

/// Only HFP indicators, never the call list, phone number, or caller ID.
struct HandsFreeCall {
    struct Indicators: Equatable {
        var active: Int32 = 0
        var setup: Int32 = 0
        var held: Int32 = 0
        var sco = false

        var state: String {
            guard held == 0 else { return "unknown" }
            switch (active, setup) {
            case (0, 0): return "idle"
            case (0, 1): return "ringing"
            case (1, 0): return "active"
            default: return "unknown" // dialing, call waiting, or conflicting indicators
            }
        }
    }

    enum Action: String {
        case answerMac = "Answer on Mac"
        case answer = "Answer on Phone"
        case decline = "Decline Call…"
        case end = "End Call…"
        case mac = "Use Mac Microphone and Speakers"
        case phone = "Return Audio to Phone"
    }

    private(set) var indicators = Indicators()
    private(set) var revision = UUID()
    private(set) var pending: Action?
    private(set) var macRequested = false

    var actions: [Action] {
        guard pending == nil else { return [] }
        switch indicators.state {
        case "ringing": return [.answerMac, .answer, .decline]
        case "active": return [indicators.sco || macRequested ? .phone : .mac, .end]
        default: return []
        }
    }

    mutating func begin(_ action: Action, at version: UUID) -> Bool {
        guard version == revision, actions.contains(action) else { return false }
        pending = action
        if action == .mac || action == .answerMac { macRequested = true }
        if action == .phone { macRequested = false }
        revision = UUID()
        return true
    }

    /// Apple's transfer applies to future calls too. Reset it when the call ends,
    /// the audio link is lost, or an unsolicited link opens.
    mutating func observe(_ next: Indicators) -> Bool {
        guard next != indicators else { return false }
        let old = indicators
        indicators = next
        revision = UUID()
        // Some gateways signal call=1 before clearing the incoming setup flag.
        // Only carry the user's audio choice through this particular answer.
        if pending == .answerMac {
            if next.held == 0 && next.setup == 1 && (0...1).contains(next.active) { return false }
            if next.state == "active" && !next.sco { return false }
            pending = nil
        }
        if old.state != next.state || (pending == .mac && next.sco) || (pending == .phone && !next.sco) {
            pending = nil
        }
        let reset = macRequested && (next.state != "active" || (old.sco && !next.sco))
        if reset { macRequested = false }
        return reset || (!macRequested && next.sco && !old.sco)
    }

    mutating func expire(_ action: Action) -> Bool {
        guard action == pending else { return false }
        pending = nil
        revision = UUID()
        if action == .mac || action == .answerMac { macRequested = false }
        return true
    }
}

final class HandsFree: NSObject, IOBluetoothHandsFreeDeviceDelegate, NSMenuDelegate {
    // Sent only over the authenticated data connection to the paired phone.
    // Never write the adapter address to the status file or the APK.
    static var pairingAddress: String {
        IOBluetoothHostController.default()?.addressAsString()?.uppercased()
            .replacingOccurrences(of: "-", with: ":") ?? ""
    }
    private static let selection = "handsFreePhoneHash"
    private static let autoConnect = "handsFreeReconnect"
    private var device: IOBluetoothHandsFreeDevice?
    private var call = HandsFreeCall()
    private var timeout: DispatchWorkItem?
    private var message = ""
    private(set) var connected = false
    var changed: (() -> Void)?
    var callState: String { connected ? call.indicators.state : "idle" }
    var status: [String: Any] {
        ["handsFreeConnected": connected, "handsFreeConnecting": device != nil && !connected,
         "handsFreeCall": callState, "handsFreeAudioLink": call.indicators.sco]
    }

    override init() {
        super.init()
        if UserDefaults.standard.bool(forKey: Self.autoConnect) {
            DispatchQueue.main.async { [weak self] in self?.reconnect() }
        }
    }

    private var selected: String? { UserDefaults.standard.string(forKey: Self.selection) }

    private static func key(_ phone: IOBluetoothDevice) -> String? {
        guard let address = phone.addressString, !address.isEmpty else { return nil }
        return Data(SHA256.hash(data: Data(address.utf8))).base64EncodedString()
    }

    private static func pairedPhones() -> [IOBluetoothDevice] {
        var seen = Set<String>()
        return (IOBluetoothDevice.pairedDevices() as? [IOBluetoothDevice] ?? []).filter {
            guard let key = key($0), $0.isPaired(),
                  $0.deviceClassMajor == kBluetoothDeviceClassMajorPhone || $0.isHandsFreeAudioGateway else { return false }
            return seen.insert(key).inserted
        }
    }

    func nearbyAgain() {
        if UserDefaults.standard.bool(forKey: Self.autoConnect) && device == nil { reconnect() }
    }

    @objc private func reconnect() {
        guard let selected, device == nil else { return }
        guard let phone = Self.pairedPhones().first(where: { Self.key($0) == selected }) else {
            message = "Saved phone unavailable. Check Bluetooth."
            changed?()
            return
        }
        connect(phone)
    }

    @objc private func selectPhone(_ item: NSMenuItem) {
        guard let phone = item.representedObject as? IOBluetoothDevice else { return }
        connect(phone)
    }

    private func connect(_ phone: IOBluetoothDevice) {
        guard device == nil, phone.isPaired(), let key = Self.key(phone),
              IOBluetoothHandsFreeDevice.instancesRespond(to: #selector(IOBluetoothHandsFreeDevice.transferAudioToComputer)),
              IOBluetoothHandsFreeDevice.instancesRespond(to: #selector(IOBluetoothHandsFreeDevice.transferAudioToPhone)),
              let hf = IOBluetoothHandsFreeDevice(device: phone, delegate: self) else {
            message = "Hands-Free unavailable. Check Bluetooth pairing."
            changed?()
            return
        }
        UserDefaults.standard.set(key, forKey: Self.selection)
        UserDefaults.standard.set(true, forKey: Self.autoConnect)
        hf.supportedFeatures &= ~IOBluetoothHandsFreeDeviceFeatures.cliPresentation.rawValue
        device = hf
        message = ""
        hf.connect()
        DispatchQueue.main.asyncAfter(deadline: .now() + 15) { [weak self, weak hf] in
            guard let self, let hf, hf === self.device, !self.connected else { return }
            self.reset("Hands-Free timed out. Check call access on the phone.")
        }
        changed?()
    }

    func stop() {
        timeout?.cancel()
        timeout = nil
        if let hf = device {
            hf.delegate = nil
            if hf.isConnected && (call.macRequested || hf.isSCOConnected()) { hf.transferAudioToPhone() }
            hf.disconnect()
        }
        device = nil
        connected = false
        call = HandsFreeCall()
    }

    private func reset(_ reason: String) {
        stop()
        message = reason
        changed?()
    }

    @objc private func disconnect() {
        UserDefaults.standard.set(false, forKey: Self.autoConnect)
        reset("")
    }

    @objc private func forget() {
        UserDefaults.standard.removeObject(forKey: Self.selection)
        disconnect()
    }

    // IOBluetooth callbacks can arrive after a timeout or a different selection.
    private func receive(_ hf: IOBluetoothHandsFree?, _ body: @escaping (HandsFree, IOBluetoothHandsFreeDevice) -> Void) {
        DispatchQueue.main.async { [weak self, weak hf] in
            guard let self, let device = self.device, hf === device else { return }
            body(self, device)
        }
    }

    func handsFree(_ hf: IOBluetoothHandsFree!, connected status: NSNumber!) {
        receive(hf) { agent, device in
            guard status?.intValue == 0, device.isConnected else {
                agent.reset("Couldn’t connect. Allow calls in Bluetooth settings.")
                return
            }
            agent.connected = true
            device.transferAudioToPhone()
            agent.refresh()
            agent.changed?()
        }
    }

    func handsFree(_ hf: IOBluetoothHandsFree!, disconnected status: NSNumber!) {
        receive(hf) { agent, _ in agent.reset("Hands-Free disconnected") }
    }

    // Process each indicator change in order. Reading only the latest cached
    // values could collapse two consecutive calls into a single active call.
    private func update(_ hf: IOBluetoothHandsFree?, _ key: WritableKeyPath<HandsFreeCall.Indicators, Int32>, _ value: NSNumber?) {
        receive(hf) { agent, device in
            guard agent.connected, device.isConnected else { return }
            var next = agent.call.indicators
            next[keyPath: key] = value?.int32Value ?? -1
            agent.observe(next, on: device)
        }
    }

    func handsFree(_ hf: IOBluetoothHandsFreeDevice!, isCallActive value: NSNumber!) { update(hf, \.active, value) }
    func handsFree(_ hf: IOBluetoothHandsFreeDevice!, callSetupMode value: NSNumber!) { update(hf, \.setup, value) }
    func handsFree(_ hf: IOBluetoothHandsFreeDevice!, callHoldState value: NSNumber!) { update(hf, \.held, value) }
    func handsFree(_ hf: IOBluetoothHandsFree!, scoConnectionOpened status: NSNumber!) {
        receive(hf) { agent, _ in agent.refresh() }
    }
    func handsFree(_ hf: IOBluetoothHandsFree!, scoConnectionClosed status: NSNumber!) {
        receive(hf) { agent, _ in agent.refresh() }
    }

    private func refresh() {
        guard connected, let hf = device else { return }
        guard hf.isConnected else { reset("Hands-Free disconnected"); return }
        let next = HandsFreeCall.Indicators(active: hf.indicator(IOBluetoothHandsFreeIndicatorCall),
                                           setup: hf.indicator(IOBluetoothHandsFreeIndicatorCallSetup),
                                           held: hf.indicator(IOBluetoothHandsFreeIndicatorCallHeld),
                                           sco: hf.isSCOConnected())
        observe(next, on: hf)
    }

    private func observe(_ next: HandsFreeCall.Indicators, on hf: IOBluetoothHandsFreeDevice) {
        guard next != call.indicators else { return }
        if call.observe(next) { hf.transferAudioToPhone() }
        if call.pending == nil {
            timeout?.cancel()
            timeout = nil
        }
        message = ""
        changed?()
    }

    private struct Choice {
        let action: HandsFreeCall.Action
        let revision: UUID
    }

    @objc private func performChoice(_ item: NSMenuItem) {
        guard let choice = item.representedObject as? Choice, choice.revision == call.revision else { return }
        if choice.action == .decline || choice.action == .end {
            let alert = NSAlert()
            alert.messageText = choice.action == .end ? "End this call?" : "Decline this call?"
            alert.addButton(withTitle: "Cancel")
            alert.addButton(withTitle: choice.action == .end ? "End Call" : "Decline").hasDestructiveAction = true
            guard alert.runModal() == .alertSecondButtonReturn else { return }
        }
        if choice.action == .mac || choice.action == .answerMac {
            AVCaptureDevice.requestAccess(for: .audio) { [weak self] granted in
                DispatchQueue.main.async {
                    guard let self, choice.revision == self.call.revision else { return }
                    guard granted else {
                        self.message = "Allow microphone access in Privacy & Security."
                        self.changed?()
                        return
                    }
                    self.send(choice)
                }
            }
        } else {
            send(choice)
        }
    }

    private func send(_ choice: Choice) {
        // Revalidate after a confirmation or a microphone prompt.
        refresh()
        guard connected, let hf = device, call.begin(choice.action, at: choice.revision) else { return }
        message = ""
        let work = DispatchWorkItem { [weak self, weak hf] in
            guard let self, let hf, hf === self.device else { return }
            self.refresh()
            guard self.call.expire(choice.action) else { return }
            if choice.action == .mac || choice.action == .answerMac { hf.transferAudioToPhone() }
            self.message = "No confirmation. Check the phone."
            self.changed?()
        }
        timeout = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 8, execute: work)
        switch choice.action {
        case .answerMac:
            hf.acceptCall()
            hf.transferAudioToComputer()
        case .answer: hf.acceptCallOnPhone()
        case .end, .decline: hf.endCall()
        case .mac: hf.transferAudioToComputer()
        case .phone: hf.transferAudioToPhone()
        }
        changed?()
    }

    private func row(_ menu: NSMenu, _ title: String, _ action: Selector? = nil, _ value: Any? = nil) {
        let item = menu.addItem(withTitle: title, action: action, keyEquivalent: "")
        item.target = self
        item.representedObject = value
        item.isEnabled = action != nil
    }

    func appendMenu(to menu: NSMenu) {
        let title: String
        switch callState {
        case "ringing": title = "Incoming Call"
        case "active": title = "Call in Progress"
        default: title = "Bluetooth Calls"
        }
        let item = menu.addItem(withTitle: title, action: nil, keyEquivalent: "")
        item.image = NSImage(systemSymbolName: "phone", accessibilityDescription: title)
        let sub = NSMenu(title: title)
        sub.autoenablesItems = false
        item.submenu = sub
        if let device {
            let name = device.device?.name ?? "phone"
            row(sub, connected ? "Connected to \(name)" : "Connecting to \(name)…")
            if callState == "unknown" { row(sub, "Manage this call on your phone") }
            if call.pending != nil {
                row(sub, "Waiting for phone…")
            } else if call.indicators.sco {
                row(sub, "Bluetooth audio linked · Check sound on both ends")
            }
            for action in call.actions {
                row(sub, action.rawValue, #selector(performChoice(_:)), Choice(action: action, revision: call.revision))
            }
            row(sub, connected ? "Disconnect" : "Cancel Connection", #selector(disconnect))
        } else {
            if selected != nil { row(sub, "Reconnect to Saved Phone", #selector(reconnect)) }
            let picker = NSMenu(title: "Choose Paired Phone")
            picker.autoenablesItems = false
            picker.delegate = self
            sub.addItem(withTitle: picker.title, action: nil, keyEquivalent: "").submenu = picker
        }
        if !message.isEmpty { row(sub, message) }
        sub.addItem(.separator())
        if selected != nil { row(sub, "Forget Phone for Calls", #selector(forget)) }
        row(sub, "Bluetooth Settings…", #selector(openSettings))
    }

    // Only enumerate devices when the user opens the picker or reconnects.
    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        for phone in Self.pairedPhones() {
            guard let address = phone.addressString else { continue }
            row(menu, "\(phone.name ?? "Phone") · \(address.suffix(5))", #selector(selectPhone(_:)), phone)
        }
        if menu.numberOfItems == 0 { row(menu, "Pair your Galaxy in Bluetooth Settings") }
        else { row(menu, "Reconnects at launch and when nearby") }
    }

    @objc private func openSettings() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.BluetoothSettings") {
            NSWorkspace.shared.open(url)
        }
    }
}
