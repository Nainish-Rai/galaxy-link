import CoreMediaIO
import CoreVideo
import Foundation
import Security

// Shared wire format for the native Core Media I/O output and input streams.
// This file also compiles into the extension, which never sees compressed data.
enum GalaxyCamera {
    static let hostID = "local.galaxylink.mac"
    static let extensionID = hostID + ".camera"
    static let deviceID = UUID(uuidString: "EA15E457-B65C-4DC2-A027-FBA2BE14D782")!
    static let name = "Galaxy Camera"
    static let sinkName = "Galaxy Link Input"
    static let width = 640, height = 480
    static let duration = CMTime(value: 1, timescale: 15)
    static let pixelFormat = kCVPixelFormatType_32BGRA

    static func newBuffer() -> CVPixelBuffer? {
        var buffer: CVPixelBuffer?
        let properties: [String: Any] = [kCVPixelBufferIOSurfacePropertiesKey as String: [:]]
        guard CVPixelBufferCreate(nil, width, height, pixelFormat, properties as CFDictionary, &buffer) == 0 else { return nil }
        return buffer
    }

    static func valid(_ buffer: CVPixelBuffer) -> Bool {
        CVPixelBufferGetPixelFormatType(buffer) == pixelFormat &&
        CVPixelBufferGetWidth(buffer) == width && CVPixelBufferGetHeight(buffer) == height &&
        CVPixelBufferGetBytesPerRow(buffer) >= width * 4 && !CVPixelBufferIsPlanar(buffer)
    }

    static func sample(_ buffer: CVPixelBuffer, at now: CMTime) -> CMSampleBuffer? {
        var format: CMVideoFormatDescription?, result: CMSampleBuffer?
        guard valid(buffer), CMVideoFormatDescriptionCreateForImageBuffer(allocator: nil,
            imageBuffer: buffer, formatDescriptionOut: &format) == 0, let format else { return nil }
        var timing = CMSampleTimingInfo(duration: duration, presentationTimeStamp: now, decodeTimeStamp: .invalid)
        guard CMSampleBufferCreateReadyWithImageBuffer(allocator: nil, imageBuffer: buffer,
            formatDescription: format, sampleTiming: &timing, sampleBufferOut: &result) == 0 else { return nil }
        return result
    }

    static func entitlement(_ name: String) -> Any? {
        guard let task = SecTaskCreateFromSelf(nil) else { return nil }
        return SecTaskCopyValueForEntitlement(task, name as CFString, nil)
    }

    static var team: String? {
        guard let team = entitlement("com.apple.developer.team-identifier") as? String,
              team.range(of: "^[A-Z0-9]{10}$", options: .regularExpression) != nil else { return nil }
        return team
    }

    static func signingRule(for id: String, team: String) -> SecRequirement? {
        guard id == hostID || id == extensionID, team.utf8.count == 10,
              team.range(of: "^[A-Z0-9]{10}$", options: .regularExpression) != nil else { return nil }
        var rule: SecRequirement?
        let requirement = "anchor apple generic and identifier \"\(id)\" " +
                          "and certificate leaf[subject.OU] = \"\(team)\""
        guard SecRequirementCreateWithString(requirement as CFString, [], &rule) == errSecSuccess else { return nil }
        return rule
    }
}

#if !CAMERA_EXTENSION
import AppKit
import ImageIO
import SystemExtensions
import UniformTypeIdentifiers

extension GalaxyCamera {
    // Hardware stream directions are relative to the client, while the
    // extension's .sink/.source refer to the provider. Never infer the sink
    // from the enumeration order or either API's numeric direction values.
    static func sinkStream(in streams: [CMIOStreamID], name: (CMIOStreamID) -> String?) -> CMIOStreamID? {
        let matches = streams.filter { name($0) == sinkName }
        return matches.count == 1 ? matches[0] : nil
    }

    static func verifiesExtension(at url: URL, team: String) -> Bool {
        var code: SecStaticCode?
        guard let rule = signingRule(for: extensionID, team: team),
              SecStaticCodeCreateWithPath(url as CFURL, [], &code) == errSecSuccess, let code else { return false }
        return SecStaticCodeCheckValidity(code, [], rule) == errSecSuccess
    }

    // The phone sends already rotated JPEGs. Keep portrait frames upright and
    // letterbox instead of stretching faces to fill the advertised 4:3 frame.
    static func decode(_ bytes: Data) -> CVPixelBuffer? {
        guard (4...65536).contains(bytes.count), bytes.starts(with: [0xff, 0xd8]),
              bytes.suffix(2).elementsEqual([0xff, 0xd9]),
              let image = CGImageSourceCreateWithData(bytes as CFData, nil),
              CGImageSourceGetType(image) as String? == UTType.jpeg.identifier,
              CGImageSourceGetCount(image) == 1,
              let metadata = CGImageSourceCopyPropertiesAtIndex(image, 0, nil) as? [CFString: Any],
              let w = metadata[kCGImagePropertyPixelWidth] as? Int, let h = metadata[kCGImagePropertyPixelHeight] as? Int,
              (1...1280).contains(w), (1...1280).contains(h), w * h <= 1280 * 720,
              let decoded = CGImageSourceCreateImageAtIndex(image, 0, nil),
              CGImageSourceGetStatusAtIndex(image, 0) == .statusComplete,
              let buffer = newBuffer(), CVPixelBufferLockBaseAddress(buffer, []) == 0 else { return nil }
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let data = CVPixelBufferGetBaseAddress(buffer),
              let context = CGContext(data: data, width: width, height: height, bitsPerComponent: 8,
                bytesPerRow: CVPixelBufferGetBytesPerRow(buffer), space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue) else {
            return nil
        }
        context.setFillColor(gray: 0, alpha: 1)
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        let factor = min(CGFloat(width) / CGFloat(w), CGFloat(height) / CGFloat(h))
        let box = CGSize(width: CGFloat(w) * factor, height: CGFloat(h) * factor)
        context.draw(decoded, in: CGRect(x: (CGFloat(width) - box.width) / 2, y: (CGFloat(height) - box.height) / 2,
                                         width: box.width, height: box.height))
        return buffer
    }
}

private final class CameraSink {
    private let device: CMIODeviceID
    private let stream: CMIOStreamID
    private let buffers: CMSimpleQueue
    private var lastWrite = ProcessInfo.processInfo.systemUptime

    private static func ids(_ object: CMIOObjectID, _ selector: UInt32) -> [UInt32] {
        var address = CMIOObjectPropertyAddress(mSelector: selector,
            mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal), mElement: 0)
        var size: UInt32 = 0
        guard CMIOObjectGetPropertyDataSize(object, &address, 0, nil, &size) == 0,
              size > 0, size <= 4096, size % 4 == 0 else { return [] }
        var values = [UInt32](repeating: 0, count: Int(size) / 4)
        var actual: UInt32 = 0
        let result = values.withUnsafeMutableBytes {
            CMIOObjectGetPropertyData(object, &address, 0, nil, size, &actual, $0.baseAddress!)
        }
        return result == 0 && actual == size ? values : []
    }

    private static func string(_ object: CMIOObjectID, _ selector: UInt32) -> String? {
        var address = CMIOObjectPropertyAddress(mSelector: selector,
            mScope: CMIOObjectPropertyScope(kCMIOObjectPropertyScopeGlobal), mElement: 0)
        var value: Unmanaged<CFString>?, actual: UInt32 = 0
        guard CMIOObjectGetPropertyData(object, &address, 0, nil, UInt32(MemoryLayout.size(ofValue: value)),
                                       &actual, &value) == 0, let value else { return nil }
        return value.takeRetainedValue() as String
    }

    init?() {
        let matches = Self.ids(CMIOObjectID(kCMIOObjectSystemObject), UInt32(kCMIOHardwarePropertyDevices))
            .filter {
                guard let uid = Self.string($0, UInt32(kCMIODevicePropertyDeviceUID)) else { return false }
                return UUID(uuidString: uid) == GalaxyCamera.deviceID
            }
        guard matches.count == 1 else { return nil }
        let streams = Self.ids(matches[0], UInt32(kCMIODevicePropertyStreams))
        guard let sink = GalaxyCamera.sinkStream(in: streams, name: {
            Self.string($0, UInt32(kCMIOObjectPropertyName))
        }) else { return nil }
        var queue: Unmanaged<CMSimpleQueue>?
        guard CMIOStreamCopyBufferQueue(sink, { _, _, _ in }, nil, &queue) == 0, let queue else { return nil }
        let bufferQueue = queue.takeRetainedValue()
        guard CMIODeviceStartStream(matches[0], sink) == 0 else { return nil }
        buffers = bufferQueue
        device = matches[0]
        stream = sink
    }

    deinit { CMIODeviceStopStream(device, stream) }

    func offer(_ bytes: Data) -> Bool {
        let now = ProcessInfo.processInfo.systemUptime
        // A short full queue drops frames. A stalled queue is reopened.
        if CMSimpleQueueGetCount(buffers) >= CMSimpleQueueGetCapacity(buffers) { return now - lastWrite < 1 }
        guard let pixel = GalaxyCamera.decode(bytes),
              let frame = GalaxyCamera.sample(pixel, at: CMClockGetTime(CMClockGetHostTimeClock())) else { return true }
        let ref = Unmanaged.passRetained(frame)
        guard CMSimpleQueueEnqueue(buffers, element: ref.toOpaque()) == noErr else {
            ref.release()
            return false
        }
        lastWrite = now
        return true
    }
}

final class CameraBridge: NSObject, OSSystemExtensionRequestDelegate {
    static let shared = CameraBridge()
    private let work = DispatchQueue(label: "local.galaxylink.camera.sink", qos: .userInitiated)
    private let slot = DispatchSemaphore(value: 1)
    private var sink: CameraSink?
    private var retry = Date.distantPast
    private var request: OSSystemExtensionRequest?
    private var activating = false
    private var enabled = false
    private var streaming = false
    private var generation = 0
    private var message = "Preview only · Signed camera extension required"
    private var provisioned = false
    var statusText: String { streaming ? "Galaxy Camera connected" : message }

    private override init() {
        super.init()
        let bundle = Bundle.main.bundleURL
        let path = "Contents/Library/SystemExtensions/" + GalaxyCamera.extensionID + ".systemextension"
        guard bundle.deletingLastPathComponent().path == "/Applications",
              Bundle.main.bundleIdentifier == GalaxyCamera.hostID,
              Bundle(url: bundle.appendingPathComponent(path))?.bundleIdentifier == GalaxyCamera.extensionID,
              GalaxyCamera.entitlement("com.apple.developer.system-extension.install") as? Bool == true,
              let team = GalaxyCamera.team,
              let groups = GalaxyCamera.entitlement("com.apple.security.application-groups") as? [String],
              groups.contains(team + "." + GalaxyCamera.hostID),
              GalaxyCamera.verifiesExtension(at: bundle.appendingPathComponent(path), team: team) else { return }
        provisioned = true
        message = "Checking Galaxy Camera…"
        submit(.propertiesRequest(forExtensionWithIdentifier: GalaxyCamera.extensionID, queue: .main))
    }

    func appendMenu(to menu: NSMenu) {
        let status = menu.addItem(withTitle: statusText, action: nil, keyEquivalent: "")
        status.isEnabled = false
        guard provisioned, request == nil else { return }
        let item = menu.addItem(withTitle: enabled ? "Deactivate Galaxy Camera…" : "Activate Galaxy Camera…",
                                action: #selector(toggle), keyEquivalent: "")
        item.target = self
        item.isEnabled = true
    }

    @objc private func toggle() {
        guard provisioned, request == nil else { return }
        let alert = NSAlert()
        alert.messageText = enabled ? "Deactivate Galaxy Camera?" : "Activate Galaxy Camera?"
        alert.informativeText = enabled ? "Meeting apps will lose access to Galaxy Camera." :
            "Allow macOS to install the Galaxy Link camera extension. Apps with camera access can use your active phone stream."
        alert.addButton(withTitle: enabled ? "Deactivate" : "Activate")
        alert.addButton(withTitle: "Cancel")
        NSApp.activate(ignoringOtherApps: true)
        guard alert.runModal() == .alertFirstButtonReturn else { return }
        stop()
        activating = !enabled
        message = "Waiting for macOS…"
        submit(activating ? .activationRequest(forExtensionWithIdentifier: GalaxyCamera.extensionID, queue: .main)
                          : .deactivationRequest(forExtensionWithIdentifier: GalaxyCamera.extensionID, queue: .main))
    }

    private func submit(_ action: OSSystemExtensionRequest) {
        request = action
        action.delegate = self
        OSSystemExtensionManager.shared.submitRequest(action)
    }

    func request(_ request: OSSystemExtensionRequest, actionForReplacingExtension existing: OSSystemExtensionProperties,
                 withExtension replacement: OSSystemExtensionProperties) -> OSSystemExtensionRequest.ReplacementAction {
        existing.bundleVersion.compare(replacement.bundleVersion, options: .numeric) == .orderedAscending ? .replace : .cancel
    }

    func requestNeedsUserApproval(_ request: OSSystemExtensionRequest) {
        message = "Allow Galaxy Camera in System Settings"
    }

    func request(_ request: OSSystemExtensionRequest, foundProperties properties: [OSSystemExtensionProperties]) {
        guard request === self.request else { return }
        enabled = properties.contains {
            guard $0.isEnabled, !$0.isUninstalling, $0.bundleIdentifier == GalaxyCamera.extensionID,
                  let team = GalaxyCamera.team else { return false }
            return GalaxyCamera.verifiesExtension(at: $0.url, team: team)
        }
        self.request = nil
        message = enabled ? "Galaxy Camera ready" : "Galaxy Camera inactive"
    }

    func request(_ request: OSSystemExtensionRequest, didFinishWithResult result: OSSystemExtensionRequest.Result) {
        guard request === self.request else { return }
        self.request = nil
        enabled = result == .completed && activating
        message = result == .completed ? (enabled ? "Galaxy Camera ready" : "Galaxy Camera inactive")
                                      : "Restart Mac to finish camera setup"
    }

    func request(_ request: OSSystemExtensionRequest, didFailWithError error: Error) {
        guard request === self.request else { return }
        self.request = nil
        message = "Camera extension unavailable · Check System Settings"
    }

    // The app calls both methods on the main thread. Keep conversion and
    // sink I/O off the main queue, permitting only one frame in flight.
    func publish(_ jpeg: Data) {
        guard enabled, request == nil, jpeg.count <= 65536, slot.wait(timeout: .now()) == .success else { return }
        let expected = generation
        work.async { [self] in
            defer { slot.signal() }
            if sink == nil {
                guard Date() >= retry else { return }
                retry = Date().addingTimeInterval(1)
                sink = CameraSink()
            }
            if sink?.offer(jpeg) != true { sink = nil }
            let running = sink != nil
            DispatchQueue.main.async {
                guard self.generation == expected else { return }
                self.streaming = running
                self.message = running ? "Galaxy Camera ready" : "Preview only · Camera sink unavailable"
            }
        }
    }

    func stop() {
        generation &+= 1
        streaming = false
        work.async { self.sink = nil; self.retry = .distantPast }
    }
}
#endif
