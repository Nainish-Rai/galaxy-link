import CoreAudio
import CoreMediaIO
import CoreVideo
import Foundation
import Security

// CMIO exposes a public source for authorized camera consumers and a private
// sink for our signed host. Refuse every other writer, including ad hoc builds
// that copied the identifier. The system is responsible for camera TCC.
enum CameraTrust {
    static func accepts(_ id: String?, pid: pid_t, team: String?,
                        validate: (pid_t, String) -> Bool = checkSignature) -> Bool {
        guard id == GalaxyCamera.hostID, pid > 0, let team,
              team.range(of: "^[A-Z0-9]{10}$", options: .regularExpression) != nil else { return false }
        return validate(pid, team)
    }

    private static func checkSignature(_ pid: pid_t, team: String) -> Bool {
        var guest: SecCode?
        let attributes = [kSecGuestAttributePid: NSNumber(value: pid)] as CFDictionary
        guard SecCodeCopyGuestWithAttributes(nil, attributes, [], &guest) == errSecSuccess, let guest,
              let rule = GalaxyCamera.signingRule(for: GalaxyCamera.hostID, team: team) else {
            return false
        }
        return SecCodeCheckValidity(guest, [], rule) == errSecSuccess
    }
}

// A single retained pixel buffer, no frame history. Blank out after a stalled
// sender, even if the host process is still connected.
struct CameraSlot {
    private var latest: CVPixelBuffer?
    private var timestamp: UInt64 = 0

    mutating func put(_ frame: CVPixelBuffer, at now: UInt64) {
        guard GalaxyCamera.valid(frame) else { return }
        latest = frame
        timestamp = now
    }

    mutating func get(at now: UInt64) -> CVPixelBuffer? {
        if now < timestamp || now - timestamp > 800_000_000 { clear() }
        return latest
    }

    mutating func clear() { latest = nil }
}

private func hostNanoseconds(_ time: CMTime) -> UInt64 {
    UInt64(max(0, CMTimeConvertScale(time, timescale: 1_000_000_000, method: .default).value))
}

private final class Stream: NSObject, CMIOExtensionStreamSource {
    let formats: [CMIOExtensionStreamFormat]
    let sink: Bool
    unowned let camera: CameraDevice
    private(set) var stream: CMIOExtensionStream!

    init(camera: CameraDevice, sink: Bool, format: CMIOExtensionStreamFormat) {
        self.camera = camera
        self.sink = sink
        formats = [format]
        super.init()
        let id = sink ? "C508A04A-C91C-4487-952D-81074624077C" : "56D013DB-3795-4BA6-AD4C-D9CE0AFD8B10"
        stream = CMIOExtensionStream(localizedName: sink ? GalaxyCamera.sinkName : GalaxyCamera.name,
                    streamID: UUID(uuidString: id)!, direction: sink ? .sink : .source, clockType: .hostTime, source: self)
    }

    var availableProperties: Set<CMIOExtensionProperty> {
        var keys: Set<CMIOExtensionProperty> = [.streamActiveFormatIndex, .streamFrameDuration]
        if sink { keys.formUnion([.streamSinkBufferQueueSize, .streamSinkBuffersRequiredForStartup]) }
        return keys
    }

    func streamProperties(forProperties keys: Set<CMIOExtensionProperty>) throws -> CMIOExtensionStreamProperties {
        let values = CMIOExtensionStreamProperties(dictionary: [:])
        if keys.contains(.streamActiveFormatIndex) { values.activeFormatIndex = 0 }
        if keys.contains(.streamFrameDuration) { values.frameDuration = GalaxyCamera.duration }
        if sink && keys.contains(.streamSinkBufferQueueSize) { values.sinkBufferQueueSize = 2 }
        if sink && keys.contains(.streamSinkBuffersRequiredForStartup) { values.sinkBuffersRequiredForStartup = 1 }
        return values
    }

    func setStreamProperties(_ properties: CMIOExtensionStreamProperties) throws {
        if let index = properties.activeFormatIndex, index != 0 { throw CocoaError(.featureUnsupported) }
        if let duration = properties.frameDuration, duration != GalaxyCamera.duration { throw CocoaError(.featureUnsupported) }
    }

    func authorizedToStartStream(for client: CMIOExtensionClient) -> Bool {
        !sink || camera.authorize(client)
    }

    func startStream() throws { try camera.start(sink: sink) }
    func stopStream() throws { camera.stop(sink: sink) }
}

final class CameraDevice: NSObject, CMIOExtensionDeviceSource {
    private let queue: DispatchQueue
    private(set) var device: CMIOExtensionDevice!
    private var output: Stream!
    private var input: Stream!
    private let black: CVPixelBuffer
    private var sourceUsers = 0
    private var writer: CMIOExtensionClient?
    private var receiving = false
    private var reading = false
    private var session = 0
    private var timer: DispatchSourceTimer?
    private var slot = CameraSlot()

    init(queue: DispatchQueue) throws {
        self.queue = queue
        guard let blank = GalaxyCamera.newBuffer(), CVPixelBufferLockBaseAddress(blank, []) == 0 else {
            throw CocoaError(.featureUnsupported)
        }
        guard let data = CVPixelBufferGetBaseAddress(blank) else {
            CVPixelBufferUnlockBaseAddress(blank, [])
            throw CocoaError(.featureUnsupported)
        }
        var opaqueBlack: UInt32 = 0xff000000
        memset_pattern4(data, &opaqueBlack, CVPixelBufferGetBytesPerRow(blank) * GalaxyCamera.height)
        CVPixelBufferUnlockBaseAddress(blank, [])
        black = blank
        super.init()
        device = CMIOExtensionDevice(localizedName: GalaxyCamera.name, deviceID: GalaxyCamera.deviceID,
                                     legacyDeviceID: nil, source: self)
        var description: CMVideoFormatDescription?
        guard CMVideoFormatDescriptionCreateForImageBuffer(allocator: nil, imageBuffer: blank,
                                                           formatDescriptionOut: &description) == 0,
              let description else { throw CocoaError(.featureUnsupported) }
        let format = CMIOExtensionStreamFormat(formatDescription: description, maxFrameDuration: GalaxyCamera.duration,
                        minFrameDuration: GalaxyCamera.duration, validFrameDurations: nil)
        output = Stream(camera: self, sink: false, format: format)
        input = Stream(camera: self, sink: true, format: format)
        try device.addStream(output.stream)
        try device.addStream(input.stream)
    }

    var availableProperties: Set<CMIOExtensionProperty> { [.deviceTransportType, .deviceModel] }
    func deviceProperties(forProperties keys: Set<CMIOExtensionProperty>) throws -> CMIOExtensionDeviceProperties {
        let values = CMIOExtensionDeviceProperties(dictionary: [:])
        if keys.contains(.deviceTransportType) { values.transportType = Int(kAudioDeviceTransportTypeVirtual) }
        if keys.contains(.deviceModel) { values.model = GalaxyCamera.name }
        return values
    }
    func setDeviceProperties(_ properties: CMIOExtensionDeviceProperties) throws {}

    func authorize(_ client: CMIOExtensionClient) -> Bool {
        guard !receiving, CameraTrust.accepts(client.signingID, pid: client.pid, team: GalaxyCamera.team) else { return false }
        writer = client
        return true
    }

    func disconnect(_ client: CMIOExtensionClient) {
        if writer?.clientID == client.clientID { stop(sink: true) }
    }

    func start(sink: Bool) throws {
        if sink {
            guard writer != nil, !receiving else { throw CocoaError(.fileReadNoPermission) }
            receiving = true
        } else {
            sourceUsers += 1
        }
        guard timer == nil else { return }
        let clock = DispatchSource.makeTimerSource(queue: queue)
        clock.schedule(deadline: .now(), repeating: .nanoseconds(1_000_000_000 / 15), leeway: .milliseconds(2))
        clock.setEventHandler { [weak self] in self?.tick() }
        timer = clock
        clock.resume()
    }

    func stop(sink: Bool) {
        if sink {
            writer = nil
            receiving = false
            reading = false
            session &+= 1
            slot.clear()
        } else {
            sourceUsers = max(sourceUsers - 1, 0)
        }
        if !receiving && sourceUsers == 0 {
            timer?.cancel()
            timer = nil
        }
    }

    private func tick() {
        // Always drain input to avoid a backlog when no meeting app is open.
        if receiving, let writer, !reading {
            reading = true
            let generation = session
            input.stream.consumeSampleBuffer(from: writer) { [weak self] frame, sequence, _, _, error in
                self?.queue.async { [weak self] in
                    guard let self, self.session == generation else { return }
                    self.reading = false
                    guard error == nil, let frame, let image = CMSampleBufferGetImageBuffer(frame) else { return }
                    let time = CMClockGetTime(CMClockGetHostTimeClock())
                    let now = hostNanoseconds(time)
                    let stamp = hostNanoseconds(CMSampleBufferGetPresentationTimeStamp(frame))
                    if stamp <= now && now - stamp <= 800_000_000 { self.slot.put(image, at: stamp) }
                    let event = CMIOExtensionScheduledOutput(sequenceNumber: sequence, hostTimeInNanoseconds: now)
                    self.input.stream.notifyScheduledOutputChanged(event)
                }
            }
        }
        let time = CMClockGetTime(CMClockGetHostTimeClock())
        let now = hostNanoseconds(time)
        let pixels = slot.get(at: now) ?? black
        if sourceUsers > 0, let sample = GalaxyCamera.sample(pixels, at: time) {
            output.stream.send(sample, discontinuity: [], hostTimeInNanoseconds: now)
        }
    }
}

final class CameraProvider: NSObject, CMIOExtensionProviderSource {
    private let camera: CameraDevice
    private(set) var provider: CMIOExtensionProvider!

    override init() {
        let queue = DispatchQueue(label: "local.galaxylink.camera.provider", qos: .userInitiated)
        do {
            camera = try CameraDevice(queue: queue)
            super.init()
            provider = CMIOExtensionProvider(source: self, clientQueue: queue)
            try provider.addDevice(camera.device)
        } catch { fatalError("Could not initialize Galaxy Camera") }
    }

    var availableProperties: Set<CMIOExtensionProperty> { [.providerManufacturer] }
    func providerProperties(forProperties keys: Set<CMIOExtensionProperty>) throws -> CMIOExtensionProviderProperties {
        let values = CMIOExtensionProviderProperties(dictionary: [:])
        if keys.contains(.providerManufacturer) { values.manufacturer = "Galaxy Link" }
        return values
    }
    func setProviderProperties(_ properties: CMIOExtensionProviderProperties) throws {}
    func connect(to client: CMIOExtensionClient) throws {}
    func disconnect(from client: CMIOExtensionClient) { camera.disconnect(client) }
}
