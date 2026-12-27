import AppKit
import CoreMediaIO
import CoreVideo
import ImageIO
import UniformTypeIdentifiers

@main
enum Checks {
    // Generated frames only. Never enumerate physical cameras or call
    // CMIOExtensionProvider.startService during a test.
    static func image(_ width: Int, _ height: Int, type: UTType = .jpeg) -> Data {
        let output = NSMutableData()
        let writer = CGImageDestinationCreateWithData(output, type.identifier as CFString, 1, nil)!
        let canvas = CGContext(data: nil, width: width, height: height,
            bitsPerComponent: 8, bytesPerRow: width * 4, space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        canvas.setFillColor(red: 1, green: 0, blue: 0, alpha: 1)
        canvas.fill(CGRect(x: 0, y: 0, width: width, height: height))
        CGImageDestinationAddImage(writer, canvas.makeImage()!, nil)
        precondition(CGImageDestinationFinalize(writer))
        return output as Data
    }

    static func red(_ frame: CVPixelBuffer, _ x: Int) -> UInt8 {
        precondition(CVPixelBufferLockBaseAddress(frame, .readOnly) == 0)
        defer { CVPixelBufferUnlockBaseAddress(frame, .readOnly) }
        let offset = CVPixelBufferGetBytesPerRow(frame) * 240 + 4 * x + 2
        return CVPixelBufferGetBaseAddress(frame)!.load(fromByteOffset: offset, as: UInt8.self)
    }

    static func main() throws {
        let jpeg = image(240, 320)
        let portrait = GalaxyCamera.decode(jpeg)!
        precondition(GalaxyCamera.valid(portrait))
        precondition(red(portrait, 0) == 0 && red(portrait, 320) > 230 && red(portrait, 639) == 0)
        let landscape = GalaxyCamera.decode(image(640, 480))!
        precondition(red(landscape, 0) > 230 && red(landscape, 639) > 230)
        precondition(GalaxyCamera.decode(image(1281, 40)) == nil)
        precondition(GalaxyCamera.decode(image(1000, 1000)) == nil)
        precondition(GalaxyCamera.decode(image(32, 32, type: .png)) == nil)
        precondition(GalaxyCamera.decode(jpeg.dropLast()) == nil)
        precondition(GalaxyCamera.decode(Data(repeating: 0, count: 65537)) == nil)
        var invalid: CVPixelBuffer?
        precondition(CVPixelBufferCreate(nil, 2, 2, GalaxyCamera.pixelFormat, nil, &invalid) == 0)
        precondition(GalaxyCamera.sample(invalid!, at: .zero) == nil)
        let sample = GalaxyCamera.sample(portrait, at: .zero)!
        precondition(CMSampleBufferGetPresentationTimeStamp(sample) == .zero)
        precondition(CMSampleBufferGetDuration(sample) == GalaxyCamera.duration)
        var slot = CameraSlot()
        slot.put(invalid!, at: 50)
        precondition(slot.get(at: 50) == nil)
        slot.put(portrait, at: 100)
        precondition(slot.get(at: 800_000_100) === portrait)
        precondition(slot.get(at: 800_000_101) == nil)
        slot.put(landscape, at: 200)
        precondition(slot.get(at: 199) == nil)
        slot.put(portrait, at: 300)
        slot.clear()
        precondition(slot.get(at: 301) == nil)
        print("Camera frames, format, letterboxing, rejection, expiry and stop passed")

        let host = GalaxyCamera.hostID
        let team = "TESTONLY00"
        precondition(GalaxyCamera.signingRule(for: host, team: team) != nil)
        precondition(GalaxyCamera.signingRule(for: "unrelated", team: team) == nil)
        let unsigned = URL(fileURLWithPath: CommandLine.arguments[1])
        precondition(!GalaxyCamera.verifiesExtension(at: unsigned, team: team))
        precondition(!CameraTrust.accepts(host, pid: getpid(), team: team))
        let validate: (pid_t, String) -> Bool = { $0 == 42 && $1 == team }
        precondition(CameraTrust.accepts(host, pid: 42, team: team, validate: validate))
        precondition(!CameraTrust.accepts(host, pid: 42, team: team, validate: { _, _ in false }))
        precondition(!CameraTrust.accepts("other", pid: 42, team: team, validate: validate))
        precondition(!CameraTrust.accepts(nil, pid: 42, team: team, validate: validate))
        precondition(!CameraTrust.accepts(host, pid: 42, team: nil, validate: validate))
        precondition(!CameraTrust.accepts(host, pid: 42, team: "TESTONLY01", validate: validate))
        precondition(!CameraTrust.accepts(host, pid: 0, team: team, validate: { _, _ in true }))
        precondition(!CameraTrust.accepts(host, pid: 42, team: "unsafe id", validate: { _, _ in true }))
        let bridge = CameraBridge.shared
        let menu = NSMenu()
        bridge.appendMenu(to: menu)
        precondition(menu.items.count == 1 && menu.items[0].action == nil)
        bridge.publish(jpeg)
        bridge.stop()
        precondition(bridge.statusText.hasPrefix("Preview only"))
        print("Writer policy and unprovisioned preview-only behavior passed")

        let graph = CameraProvider()
        let devices = graph.provider.devices
        precondition(devices.count == 1 && devices[0].deviceID == GalaxyCamera.deviceID)
        let streams = devices[0].streams
        precondition(streams.count == 2)
        precondition(streams.filter { $0.direction == .source }.count == 1)
        let sourceStream = streams.first { $0.direction == .source }!
        let sinkStream = streams.first { $0.direction == .sink }!
        let names: [CMIOStreamID: String] = [9: sourceStream.localizedName, 23: sinkStream.localizedName]
        precondition(GalaxyCamera.sinkStream(in: [9, 23]) { names[$0] } == 23)
        precondition(GalaxyCamera.sinkStream(in: [23, 9]) { names[$0] } == 23)
        precondition(GalaxyCamera.sinkStream(in: [9]) { names[$0] } == nil)
        precondition(GalaxyCamera.sinkStream(in: [9, 23]) { _ in nil } == nil)
        precondition(GalaxyCamera.sinkStream(in: [9, 23]) { _ in sinkStream.localizedName } == nil)
        let sink = sinkStream.source!
        let values = try sink.streamProperties(forProperties: sink.availableProperties)
        precondition(values.sinkBufferQueueSize == 2 && values.sinkBuffersRequiredForStartup == 1)
        precondition(values.frameDuration == GalaxyCamera.duration)
        do {
            try sink.startStream()
            fatalError("Sink started without authorization")
        } catch CocoaError.fileReadNoPermission {}
        print("In-memory camera graph, named sink selection and unauthorized input rejection passed")
    }
}
