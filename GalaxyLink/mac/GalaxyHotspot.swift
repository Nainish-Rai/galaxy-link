import AppKit
import Network
import UserNotifications

/// A brief Wi-Fi outage should not start a request. Wait for an alternate
/// authenticated connection and offer the action once, after a grace period.
struct HotspotOffer {
    private var wifi: Bool?
    private var lost: TimeInterval?
    mutating func observe(wifi next: Bool, now: TimeInterval) {
        if next { lost = nil }
        else if wifi == true { lost = now }
        wifi = next
    }
    mutating func take(connected: Bool, now: TimeInterval) -> Bool {
        guard let lost, now - lost >= 8 else { return false }
        if now - lost > 120 { self.lost = nil; return false }
        guard connected else { return false }
        self.lost = nil
        return true
    }
}

final class GalaxyHotspot: NSObject {
    static let category = UNNotificationCategory(identifier: "local.galaxylink.hotspot",
        actions: [UNNotificationAction(identifier: "requestHotspot", title: "Request Hotspot",
            options: [.authenticationRequired])], intentIdentifiers: [], options: [])
    private let monitor = NWPathMonitor(requiredInterfaceType: .wifi)
    private var offer = HotspotOffer()
    private var notice: String?
    private var enabled = false
    private var requestID: String?
    private var acknowledged = false
    private(set) var feedback = ""
    private var timer: DispatchWorkItem?
    private let key = "OfferHotspotWhenOffline"
    private var offersEnabled: Bool {
        UserDefaults.standard.object(forKey: key) as? Bool ?? true
    }
    var transmit: (([String: Any]) -> Bool)?
    var changed: (() -> Void)?
    var allowAlerts = false { didSet { if !allowAlerts { removeOffer() } } }
    var status: [String:Any] {
        ["hotspotEnabled":enabled, "hotspotWaiting":requestID != nil, "hotspotOffers":offersEnabled]
    }

    func start() {
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            let wifi = path.status == .satisfied
            self.offer.observe(wifi: wifi, now: ProcessInfo.processInfo.systemUptime)
            if wifi { self.removeOffer() }
            else { DispatchQueue.main.asyncAfter(deadline:.now()+8.1) { [weak self] in self?.considerOffer() } }
        }
        monitor.start(queue: .main)
    }
    func stop() { monitor.cancel(); clear() }

    func configure(enabled: Bool) {
        guard enabled else { clear(); return }
        self.enabled = true
        considerOffer()
    }
    func clear() {
        enabled = false
        timer?.cancel()
        requestID = nil
        feedback = ""
        removeOffer()
    }
    private func considerOffer() {
        guard offersEnabled, allowAlerts, requestID == nil,
              offer.take(connected: enabled, now: ProcessInfo.processInfo.systemUptime) else { return }
        let id = "local.galaxylink.hotspot." + UUID().uuidString
        let content = UNMutableNotificationContent()
        content.title = "Wi-Fi disconnected"
        content.body = "Request a hotspot from your Galaxy. You turn it on from your phone."
        content.categoryIdentifier = Self.category.identifier
        notice = id
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
        DispatchQueue.main.asyncAfter(deadline:.now()+90) { [weak self] in
            if self?.notice == id { self?.removeOffer() }
        }
    }
    private func removeOffer() {
        guard let id = notice else { return }
        notice = nil
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [id])
        center.removeDeliveredNotifications(withIdentifiers: [id])
    }
    func respond(_ response: UNNotificationResponse) -> Bool {
        guard response.notification.request.identifier == notice else { return false }
        if response.actionIdentifier == "requestHotspot" ||
            response.actionIdentifier == UNNotificationDefaultActionIdentifier { request() }
        return true
    }

    @objc func request() {
        guard enabled, requestID == nil else { return }
        removeOffer()
        let id = UUID().uuidString.lowercased()
        guard transmit?(["kind":"hotspot","id":id,"at":Int64(Date().timeIntervalSince1970*1000)]) == true
        else { show("Request failed. Check the connection."); return }
        requestID = id
        acknowledged = false
        show("Requesting hotspot…", seconds: 22)
    }
    func receive(_ message: [String:Any]) {
        guard enabled, let id = message["id"] as? String, requestID == id, message.count == 3,
              message["kind"] as? String == "hotspotResult", let reason = message["reason"] as? String else { return }
        switch reason {
        case "waiting":
            guard !acknowledged else { return }
            acknowledged = true
            show("Open the request on your Galaxy", seconds: 90)
        case "opened":
            requestID = nil
            show("Turn on Mobile Hotspot, then join it in Wi-Fi", seconds: 35)
        case "busy", "denied", "expired", "failed", "unavailable":
            requestID = nil
            show(reason == "busy" ? "Check the existing request on your Galaxy" : "Check Mobile Hotspot on your Galaxy")
        default: break
        }
    }
    private func show(_ value: String, seconds: Double = 12) {
        timer?.cancel()
        feedback = value
        changed?()
        let expiry = DispatchWorkItem { [weak self] in
            guard let self else { return }
            if self.requestID != nil && !self.acknowledged {
                self.requestID = nil
                self.show("No confirmation. Check your Galaxy.")
            } else {
                self.feedback = ""
                self.requestID = nil
                self.changed?()
            }
        }
        timer = expiry
        DispatchQueue.main.asyncAfter(deadline:.now()+seconds,execute:expiry)
    }
    @objc private func toggle() {
        UserDefaults.standard.set(!offersEnabled,forKey:key)
        if !offersEnabled { removeOffer() }
        changed?()
    }
    func appendMenu(to menu: NSMenu) {
        let row = menu.addItem(withTitle:"Request Galaxy Hotspot", action:#selector(request),keyEquivalent:"")
        row.target = self
        row.image = NSImage(systemSymbolName:"personalhotspot",accessibilityDescription:nil)
        row.isEnabled = enabled && requestID == nil
        if !feedback.isEmpty { row.subtitle = feedback }
        else if !enabled { row.subtitle = "Connect and enable hotspot requests on Galaxy" }
        let toggle = menu.addItem(withTitle:"Offer Hotspot When Wi-Fi Drops",action:#selector(toggle),keyEquivalent:"")
        toggle.target = self
        toggle.state = offersEnabled ? .on : .off
    }
}
