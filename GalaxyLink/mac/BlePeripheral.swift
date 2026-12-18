import CoreBluetooth
import Foundation
import Network

/// Routes opaque TLS bytes between each subscribed central and its own
/// loopback socket. Only the transport server authenticates a phone.
final class BlePeripheral: NSObject, CBPeripheralManagerDelegate {
    private static let rxID = CBUUID(string: "11C62FD2-4135-4A9C-8C9F-A60BD7424D01")
    private static let txID = CBUUID(string: "11C62FD2-4135-4A9C-8C9F-A60BD7424D02")
    private let serviceID: CBUUID
    private let report: (String) -> Void
    private var manager: CBPeripheralManager?
    private var published: CBMutableService?
    private var tx: CBMutableCharacteristic?
    private var retry: DispatchWorkItem?
    private var peers: [UUID: Peer] = [:]
    private var failed = Set<UUID>()

    private final class Peer {
        let central: CBCentral
        let socket: NWConnection
        var request: CBATTRequest?
        var outbound = Data()
        var stalled: DispatchWorkItem?
        var id: UUID { central.identifier }

        init(_ central: CBCentral) {
            self.central = central
            let tcp = NWProtocolTCP.Options()
            tcp.noDelay = true
            tcp.connectionTimeout = 5
            socket = NWConnection(host: "127.0.0.1", port: 49388, using: NWParameters(tls: nil, tcp: tcp))
        }
    }

    init(service: UUID, state: @escaping (String) -> Void) {
        serviceID = CBUUID(nsuuid: service)
        report = state
        super.init()
    }

    func start() {
        guard manager == nil else { return }
        manager = CBPeripheralManager(delegate: self, queue: .main)
    }

    func stop() {
        guard let manager else { return }
        reset(manager)
        manager.delegate = nil
        self.manager = nil
        report("Bluetooth stopped")
    }

    private func reset(_ peripheral: CBPeripheralManager) {
        retry?.cancel()
        retry = nil
        for peer in Array(peers.values) { close(peer) }
        failed.removeAll()
        if peripheral.state == .poweredOn {
            peripheral.stopAdvertising()
            peripheral.removeAllServices()
        }
        published = nil
        tx = nil
    }

    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        guard peripheral === manager else { return }
        reset(peripheral)
        switch peripheral.state {
        case .poweredOn:
            let service = CBMutableService(type: serviceID, primary: true)
            let rx = CBMutableCharacteristic(type: Self.rxID, properties: .write,
                                             value: nil, permissions: .writeable)
            let notify = CBMutableCharacteristic(type: Self.txID, properties: .notify,
                                                 value: nil, permissions: [])
            service.characteristics = [rx, notify]
            tx = notify
            published = service
            peripheral.add(service)
        case .unauthorized: report("Allow Bluetooth in System Settings")
        case .poweredOff: report("Bluetooth is off")
        case .unsupported: report("Bluetooth unavailable")
        default: report("Starting Bluetooth")
        }
    }

    private func retryLater(_ peripheral: CBPeripheralManager) {
        retry?.cancel()
        report("Retrying Bluetooth")
        let job = DispatchWorkItem { [weak self, weak peripheral] in
            guard let self, let peripheral, peripheral === self.manager,
                  peripheral.state == .poweredOn else { return }
            self.peripheralManagerDidUpdateState(peripheral)
        }
        retry = job
        DispatchQueue.main.asyncAfter(deadline: .now() + 5, execute: job)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        guard peripheral === manager, service.uuid == published?.uuid, peripheral.state == .poweredOn else { return }
        guard error == nil else { retryLater(peripheral); return }
        peripheral.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [serviceID]])
    }

    func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
        guard peripheral === manager, peripheral.state == .poweredOn else { return }
        if error != nil { retryLater(peripheral) }
        else { report("Bluetooth ready") }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral,
                           didSubscribeTo characteristic: CBCharacteristic) {
        guard peripheral === manager, characteristic.uuid == Self.txID else { return }
        if let old = peers[central.identifier] { close(old) }
        failed.remove(central.identifier)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral,
                           didUnsubscribeFrom characteristic: CBCharacteristic) {
        guard peripheral === manager, characteristic.uuid == Self.txID else { return }
        if let peer = peers[central.identifier] { close(peer) }
        failed.remove(central.identifier)
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        peripheral.respond(to: request, withResult: .readNotPermitted)
    }

    // Open a socket only on the first write, never on subscription alone.
    private func open(_ central: CBCentral) -> Peer {
        let peer = Peer(central)
        peers[peer.id] = peer
        peer.socket.stateUpdateHandler = { [weak self, weak peer] state in
            guard let self, let peer, self.peers[peer.id] === peer else { return }
            switch state {
            case .ready: self.receive(peer)
            case .failed, .waiting, .cancelled: self.close(peer)
            default: break
            }
        }
        peer.socket.start(queue: .main)
        return peer
    }

    private func close(_ peer: Peer) {
        guard peers[peer.id] === peer else { return }
        peers.removeValue(forKey: peer.id)
        failed.insert(peer.id)
        peer.stalled?.cancel()
        peer.socket.cancel()
        if let request = peer.request, let manager, manager.state == .poweredOn {
            manager.respond(to: request, withResult: .unlikelyError)
        }
        peer.request = nil
    }

    // Validate the entire ATT transaction before writing any of it. Delaying
    // the response until TCP accepts the data also throttles a fast sender.
    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        guard let first = requests.first else { return }
        let id = first.central.identifier
        guard peripheral === manager, peripheral.state == .poweredOn,
              tx?.subscribedCentrals?.contains(where: { $0.identifier == id }) == true,
              !failed.contains(id) else {
            peripheral.respond(to: first, withResult: .writeNotPermitted)
            return
        }
        var bytes = Data()
        for request in requests {
            guard request.central.identifier == id, request.characteristic.uuid == Self.rxID,
                  request.offset == 0, let data = request.value, !data.isEmpty,
                  data.count <= 512, data.count + bytes.count <= 4096 else {
                peripheral.respond(to: request, withResult: .invalidAttributeValueLength)
                return
            }
            bytes.append(data)
        }
        guard peers[id] != nil || peers.count < 6, peers[id]?.request == nil else {
            peripheral.respond(to: first, withResult: .insufficientResources)
            return
        }
        let peer = peers[id] ?? open(first.central)
        peer.request = first
        peer.socket.send(content: bytes, completion: .contentProcessed { [weak self, weak peer] error in
            guard let self, let peer, self.peers[id] === peer, let manager = self.manager else { return }
            guard error == nil, manager.state == .poweredOn else { self.close(peer); return }
            peer.request = nil
            manager.respond(to: first, withResult: .success)
        })
    }

    // At most one 8 KiB socket read per central. Pause reads when the BLE
    // transmit queue fills and retry the exact same chunk once it drains.
    private func receive(_ peer: Peer) {
        peer.socket.receive(minimumIncompleteLength: 1, maximumLength: 8192) {
            [weak self, weak peer] data, _, complete, error in
            guard let self, let peer, self.peers[peer.id] === peer else { return }
            guard error == nil, !complete, let data, !data.isEmpty else { self.close(peer); return }
            peer.outbound = data
            self.flush(peer)
        }
    }

    private func flush(_ peer: Peer) {
        guard let manager, manager.state == .poweredOn, let tx,
              peers[peer.id] === peer, !peer.outbound.isEmpty else { return }
        let mtu = min(512, peer.central.maximumUpdateValueLength)
        guard mtu > 0 else { close(peer); return }
        while !peer.outbound.isEmpty {
            let chunk = peer.outbound.prefix(mtu)
            guard manager.updateValue(chunk, for: tx, onSubscribedCentrals: [peer.central]) else {
                if peer.stalled == nil {
                    let timeout = DispatchWorkItem { [weak self, weak peer] in
                        if let peer { self?.close(peer) }
                    }
                    peer.stalled = timeout
                    DispatchQueue.main.asyncAfter(deadline: .now() + 20, execute: timeout)
                }
                return
            }
            peer.stalled?.cancel()
            peer.stalled = nil
            peer.outbound.removeFirst(chunk.count)
        }
        receive(peer)
    }

    func peripheralManagerIsReady(toUpdateSubscribers peripheral: CBPeripheralManager) {
        guard peripheral === manager else { return }
        for peer in Array(peers.values) where !peer.outbound.isEmpty { flush(peer) }
    }
}
