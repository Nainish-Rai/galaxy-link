// swiftc -warnings-as-errors mac/ClipboardImage.swift tests/ClipboardImageTests.swift -o /tmp/clipboard-tests
import AppKit

@main
struct ClipboardImageTests {
    static func sample(_ type: NSBitmapImageRep.FileType, width: Int = 384, height: Int = 256) -> Data {
        let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: width, pixelsHigh: height,
                                   bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
                                   colorSpaceName: .deviceRGB, bitmapFormat: .alphaNonpremultiplied,
                                   bytesPerRow: width * 4, bitsPerPixel: 32)!
        var seed: UInt32 = 42
        for i in 0..<(width * height * 4) {
            seed = seed &* 1664525 &+ 1013904223
            rep.bitmapData![i] = UInt8(seed >> 24)
        }
        return rep.representation(using: type, properties: [:])!
    }

    static func wait(_ seconds: Double = 3, until condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.01))
        }
    }

    static func main() {
        let board = NSPasteboard.withUniqueName()
        defer { board.releaseGlobally() }
        var destinationReads = 0
        let images = ClipboardImage { destinationReads += 1; return board }
        var received = [(String, Int?)]()
        var offsets = [Int]()
        let png = sample(.png)
        precondition(png.count > 32768)

        func frames(_ data: Data, _ kind: String = "image", chunk: Int = 32768) -> [[String: Any]] {
            let id = UUID().uuidString
            return stride(from: 0, to: data.count, by: chunk).map { offset in
                ["id": id, "kind": kind, "size": data.count, "offset": offset,
                 "data": data[offset..<min(offset + chunk, data.count)].base64EncodedString()]
            }
        }
        func feed(_ frame: [String: Any]) {
            let bytes = try! JSONSerialization.data(withJSONObject: frame)
            let packet = try! JSONSerialization.jsonObject(with: bytes) as! [String: Any]
            images.receive(packet, progress: { id, count in
                precondition(id == frame["id"] as? String)
                offsets.append(count)
            }, applied: { id, version in received.append((id, version)) })
        }
        func start(_ chunks: [[String: Any]]) {
            feed(["kind":chunks[0]["kind"]!, "id":chunks[0]["id"]!, "start":true])
        }
        func reject(_ reason: String) {
            wait(0.08) { !received.isEmpty }
            precondition(received.isEmpty, reason)
        }

        var chunks = frames(png)
        for bad in [["offset": -1], ["offset": true], ["offset": 0.5], ["size": 8388609],
                    ["size": 1], ["id": "bad"], ["data": "not base64"], ["data": ""]] as [[String: Any]] {
            start(chunks)
            feed(chunks[0].merging(bad) { _, value in value })
        }
        let tooWide = frames(png, chunk: 32769)
        start(tooWide)
        feed(tooWide[0])
        precondition(offsets.isEmpty)
        chunks.dropFirst().forEach(feed)
        reject("Invalid starting frame")
        chunks.forEach(feed)
        reject("Unannounced image")
        start(chunks)
        [chunks[0], chunks[2]].forEach(feed)
        chunks.dropFirst().forEach(feed)
        reject("An out-of-order sequence must be discarded")
        start(chunks)
        feed(chunks[0])
        images.expire(now: ProcessInfo.processInfo.systemUptime + 31)
        chunks.dropFirst().forEach(feed)
        reject("Stalled transfer")
        start(chunks)
        board.clearContents()
        chunks.forEach(feed)
        reject("Mac copy while the phone was preparing pixels")
        start(chunks)
        feed(chunks[0])
        board.clearContents()
        board.setString("More recent local copy", forType: .string)
        chunks.dropFirst().forEach(feed)
        reject("Local copy must win")
        start(chunks)
        chunks.forEach(feed)
        images.cancel()
        reject("Cancellation during decoding")
        let invalid = frames(Data("Not an image".utf8))
        start(invalid)
        invalid.forEach(feed)
        reject("Invalid image bytes")
        let oversized = frames(sample(.png, width: 4097, height: 4))
        start(oversized)
        oversized.forEach(feed)
        reject("Oversized width")
        precondition(board.string(forType: .string) == "More recent local copy")

        let originalReads = destinationReads
        let wrongDimensions = frames(sample(.png, width: 100), "imageTest")
        start(wrongDimensions)
        wrongDimensions.forEach(feed)
        reject("Diagnostic must match the test dimensions")
        chunks = frames(png, "imageTest")
        start(chunks)
        chunks.forEach(feed)
        wait { !received.isEmpty }
        precondition(received.count == 1 && received[0].1 == nil && received[0].0 == chunks[0]["id"] as? String)
        precondition(destinationReads == originalReads && board.string(forType: .string) == "More recent local copy")
        print("Malformed, stale, superseded, corrupt and diagnostic isolation checks passed")

        for (image, chunk) in [(png, 32768), (sample(.jpeg), 4096)] {
            received.removeAll()
            offsets.removeAll()
            chunks = frames(image, chunk: chunk)
            start(chunks)
            chunks.dropLast().forEach(feed)
            precondition(offsets == Array(stride(from: chunk, to: image.count, by: chunk)))
            precondition(received.isEmpty)
            feed(chunks.last!)
            wait { !received.isEmpty }
            precondition(received.count == 1 && received[0].1 == board.changeCount)
            precondition(received[0].0 == chunks[0]["id"] as? String)
            for type in [NSPasteboard.PasteboardType.png, .tiff] {
                let rep = NSBitmapImageRep(data: board.data(forType: type)!)!
                precondition(rep.pixelsWide == 384 && rep.pixelsHigh == 256)
                if chunk == 32768 { precondition(rep.hasAlpha) }
            }
            print("Passed \(chunks.count) chunks with \(chunk)-byte frames and PNG/TIFF readback")
        }
    }
}
