import AppKit
import ImageIO
import UniformTypeIdentifiers

/// One in-flight copy at a time. The main queue owns assembly and the
/// pasteboard. The decoder sees an immutable, completed transfer only.
final class ClipboardImage {
    private final class Transfer {
        let id: String
        let kind: String
        var size: Int
        let version: Int?
        var bytes = Data()
        var lastChunk = ProcessInfo.processInfo.systemUptime

        init(_ id: String, _ kind: String, _ size: Int, _ version: Int?) {
            self.id = id
            self.kind = kind
            self.size = size
            self.version = version
        }
    }

    private let destination: () -> NSPasteboard
    private let decoder = DispatchQueue(label: "local.galaxylink.images", qos: .userInitiated)
    private var current: Transfer?

    init(destination: @escaping () -> NSPasteboard) {
        self.destination = destination
    }

    func cancel() { current = nil }

    func expire(now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        guard let transfer = current else { return }
        if now - transfer.lastChunk >= 30 ||
            (transfer.version.map { destination().changeCount != $0 } ?? false) {
            cancel()
        }
    }

    private static func integer(_ value: Any?) -> Int? {
        guard let n = value as? NSNumber, CFGetTypeID(n) != CFBooleanGetTypeID(),
              !["d", "f"].contains(String(cString: n.objCType)) else { return nil }
        return n as? Int
    }

    /// A nil version in the completion means a diagnostic, never a general copy.
    func receive(_ message: [String: Any], progress: (String, Int) -> Void,
                 applied: @escaping (String, Int?) -> Void) {
        expire()
        guard let kind = message["kind"] as? String, kind == "image" || kind == "imageTest",
              let id = message["id"] as? String, UUID(uuidString: id) != nil else { return }
        // Record the board version before Android opens and encodes a large photo.
        // Once canceled, subsequent chunks must never re-arm a real copy.
        if message["start"] as? Bool == true {
            current = Transfer(id, kind, 0, kind == "image" ? destination().changeCount : nil)
            return
        }
        guard let offset = Self.integer(message["offset"]), offset >= 0,
              let size = Self.integer(message["size"]), (1...8 * 1024 * 1024).contains(size),
              let encoded = message["data"] as? String, encoded.utf8.count <= 43692,
              let chunk = Data(base64Encoded: encoded), (1...32768).contains(chunk.count),
              offset <= size - chunk.count else {
            cancel()
            return
        }
        guard let transfer = current, transfer.id == id else { return }
        if transfer.size == 0 && offset == 0 { transfer.size = size }
        guard transfer.kind == kind, transfer.size == size, offset == transfer.bytes.count else {
            cancel()
            return
        }
        transfer.bytes.append(chunk)
        transfer.lastChunk = ProcessInfo.processInfo.systemUptime
        guard transfer.bytes.count == size else {
            progress(id, transfer.bytes.count)
            return
        }

        // A newer copy can cancel this one during decoding. Weak capture also
        // avoids retaining a queue of superseded images during rapid copies.
        decoder.async { [weak self, weak transfer] in
            guard let transfer else { return }
            let formats = autoreleasepool { Self.decode(transfer.bytes) }
            DispatchQueue.main.async { [weak self] in
                guard let self, self.current === transfer else { return }
                self.cancel()
                guard let formats else { return }
                let item = NSPasteboardItem()
                guard item.setData(formats.png, forType: .png),
                      item.setData(formats.tiff, forType: .tiff) else { return }
                if let version = transfer.version {
                    let board = self.destination()
                    guard board.changeCount == version else { return }
                    board.clearContents()
                    guard board.writeObjects([item]) else { return }
                    applied(id, board.changeCount)
                } else {
                    let board = NSPasteboard.withUniqueName()
                    defer { board.releaseGlobally() }
                    guard board.writeObjects([item]), let image = NSImage(pasteboard: board),
                          let pixels = image.cgImage(forProposedRect: nil, context: nil, hints: nil),
                          pixels.width == 384, pixels.height == 256 else { return }
                    applied(id, nil)
                }
            }
        }
    }

    private static func decode(_ bytes: Data) -> (png: Data, tiff: Data)? {
        guard bytes.starts(with: [0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10]) ||
                bytes.starts(with: [0xff, 0xd8, 0xff]),
              let source = CGImageSourceCreateWithData(bytes as CFData, nil),
              let type = CGImageSourceGetType(source) as String?,
              [UTType.png.identifier, UTType.jpeg.identifier].contains(type),
              CGImageSourceGetCount(source) == 1, CGImageSourceGetStatus(source) == .statusComplete,
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = props[kCGImagePropertyPixelWidth] as? Int,
              let height = props[kCGImagePropertyPixelHeight] as? Int,
              (1...4096).contains(width), (1...4096).contains(height), width * height <= 12_582_912,
              let image = CGImageSourceCreateImageAtIndex(source, 0,
                  [kCGImageSourceShouldCacheImmediately: true] as CFDictionary),
              image.width == width, image.height == height,
              CGImageSourceGetStatusAtIndex(source, 0) == .statusComplete else { return nil }
        let bitmap = NSBitmapImageRep(cgImage: image)
        guard let png = bitmap.representation(using: .png, properties: [:]),
              let tiff = bitmap.tiffRepresentation else { return nil }
        return (png, tiff)
    }
}
