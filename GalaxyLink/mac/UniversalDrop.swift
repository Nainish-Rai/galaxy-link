import AppKit
import CryptoKit
import ImageIO
import UniformTypeIdentifiers

private enum DropError: String, Error {
    case canceled, busy, unavailable, invalid, tooLarge, storage, timeout, changed

    var explanation: String {
        switch self {
        case .canceled: return "Transfer canceled"
        case .busy: return "Another transfer is in progress"
        case .unavailable: return "Connect to Galaxy Link and try again"
        case .invalid: return "File or transfer could not be verified"
        case .tooLarge: return "Choose a file up to 256 MiB"
        case .storage: return "Check storage and Downloads access"
        case .timeout: return "Transfer timed out"
        case .changed: return "The file or connection changed"
        }
    }
}

private let dropLimit = 256 * 1024 * 1024

private func safeDropName(_ name: String) -> Bool {
    guard (1...200).contains(name.utf8.count), name.unicodeScalars.first != ".", name.unicodeScalars.last != ".",
          name == name.trimmingCharacters(in: .whitespacesAndNewlines),
          name.rangeOfCharacter(from: CharacterSet(charactersIn: "/\\:")) == nil else { return false }
    return !name.unicodeScalars.contains {
        switch $0.properties.generalCategory {
        case .control, .format, .lineSeparator, .paragraphSeparator: return true
        default: return false
        }
    }
}

private func dropDigest(_ hash: SHA256) -> String {
    hash.finalize().map { String(format: "%02x", $0) }.joined()
}

// Disk and hashing operations run on the serial file queue. Never load the
// entire transfer into memory or follow a symlink dropped in place of a file.
private final class DropSource {
    let size: Int
    private let handle: FileHandle
    private let modified: timespec
    private var hash = SHA256()

    init(_ url: URL) throws {
        guard url.isFileURL, url.host == nil || url.host == "" || url.host == "localhost" else { throw DropError.invalid }
        let fd = Darwin.open(url.path, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC)
        guard fd >= 0 else { throw DropError.invalid }
        let file = FileHandle(fileDescriptor: fd, closeOnDealloc: true)
        var info = stat()
        guard fstat(fd, &info) == 0, info.st_mode & S_IFMT == S_IFREG,
              try url.resourceValues(forKeys: [.isAliasFileKey]).isAliasFile != true else { throw DropError.invalid }
        guard (0...Int64(dropLimit)).contains(info.st_size) else { throw DropError.tooLarge }
        handle = file
        modified = info.st_mtimespec
        size = Int(info.st_size)
    }

    func read(_ count: Int) throws -> String {
        guard let data = try handle.read(upToCount: count), data.count == count else { throw DropError.changed }
        hash.update(data: data)
        return data.base64EncodedString()
    }

    func finish() throws -> String {
        var info = stat()
        guard fstat(handle.fileDescriptor, &info) == 0, info.st_size == Int64(size),
              info.st_mtimespec.tv_sec == modified.tv_sec, info.st_mtimespec.tv_nsec == modified.tv_nsec else {
            throw DropError.changed
        }
        try handle.close()
        return dropDigest(hash)
    }
}

// Pin the directory approved in Finder before contacting the phone. If the
// user moves it while the camera is open, don't follow a replacement path.
private struct PhotoFolder {
    let url: URL
    let handle: FileHandle

    init?(_ url: URL) {
        guard url.isFileURL, url.host == nil || url.host == "" || url.host == "localhost",
              let info = try? url.resourceValues(forKeys: [.isPackageKey, .isAliasFileKey]),
              info.isPackage != true, info.isAliasFile != true else { return nil }
        let fd = Darwin.open(url.path, O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW)
        guard fd >= 0 else { return nil }
        self.url = url
        handle = FileHandle(fileDescriptor: fd, closeOnDealloc: true)
    }

    func matches() -> Bool {
        var current = stat(), pinned = stat()
        return lstat(url.path, &current) == 0 && fstat(handle.fileDescriptor, &pinned) == 0 &&
            current.st_dev == pinned.st_dev && current.st_ino == pinned.st_ino
    }
}

private struct PhotoGrant {
    let id: String
    let folder: PhotoFolder?
    let deadline: Date
    let finished: (URL?) -> Void

    // An arbitrary file can be saved in Downloads by regular Universal Drop,
    // but a camera destination may only receive verified raster images.
    static func type(for name: String) -> UTType? {
        let ext = (name as NSString).pathExtension.lowercased()
        switch ext {
        case "jpg", "jpeg": return .jpeg
        case "png": return .png
        case "gif": return .gif
        case "webp": return .webP
        case "heic", "heif", "avif": return UTType(filenameExtension: ext)
        default: return nil
        }
    }

    static func verified(_ url: URL, name: String) -> Bool {
        guard let type = type(for: name),
              let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let actual = CGImageSourceGetType(source) as String?,
              actual == type.identifier || (["public.heic", "public.heif"].contains(actual) &&
                                          ["public.heic", "public.heif"].contains(type.identifier)),
              CGImageSourceGetStatus(source) == .statusComplete, CGImageSourceGetCount(source) > 0,
              let meta = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let w = meta[kCGImagePropertyPixelWidth] as? Int, let h = meta[kCGImagePropertyPixelHeight] as? Int,
              (1...32768).contains(w), (1...32768).contains(h), w * h <= 220_000_000 else { return false }
        let options = [kCGImageSourceThumbnailMaxPixelSize: 128,
                       kCGImageSourceCreateThumbnailFromImageAlways: true] as CFDictionary
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options) != nil
    }
}

private final class DropDestination {
    private let directory: URL
    private let folder: FileHandle
    private let file: FileHandle
    private let partial = ".galaxylink-\(UUID().uuidString).part"
    private var published = false
    private var hash = SHA256()
    private let isPhoto: Bool
    private let target: PhotoFolder?

    init(downloads: URL, photo: PhotoGrant?) throws {
        isPhoto = photo != nil
        target = photo?.folder
        if let target {
            guard target.matches() else { throw DropError.changed }
            directory = target.url
            folder = target.handle
        } else {
            directory = downloads.appendingPathComponent("Galaxy Link", isDirectory: true)
            let parent = Darwin.open(downloads.path, O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW)
            guard parent >= 0 else { throw DropError.storage }
            defer { Darwin.close(parent) }
            guard mkdirat(parent, "Galaxy Link", 0o700) == 0 || errno == EEXIST else { throw DropError.storage }
            let dir = openat(parent, "Galaxy Link", O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW)
            guard dir >= 0 else { throw DropError.storage }
            folder = FileHandle(fileDescriptor: dir, closeOnDealloc: true)
        }
        let fd = openat(folder.fileDescriptor, partial, O_CREAT | O_EXCL | O_WRONLY | O_CLOEXEC | O_NOFOLLOW, 0o600)
        guard fd >= 0 else { throw DropError.storage }
        file = FileHandle(fileDescriptor: fd, closeOnDealloc: true)
    }

    deinit {
        if !published { unlinkat(folder.fileDescriptor, partial, 0) }
    }

    func write(_ bytes: Data) throws {
        try file.write(contentsOf: bytes)
        hash.update(data: bytes)
    }

    func finish(name: String, digest: String, canceled: () -> Bool) throws -> URL {
        guard dropDigest(hash) == digest else { throw DropError.invalid }
        try file.synchronize()
        var staging = directory.appendingPathComponent(partial)
        guard target?.matches() != false else { throw DropError.changed }
        if isPhoto && !PhotoGrant.verified(staging, name: name) { throw DropError.invalid }
        var properties = URLResourceValues()
        properties.quarantineProperties = [kLSQuarantineTypeKey as String: kLSQuarantineTypeOtherDownload as String]
        try staging.setResourceValues(properties)

        // Exclusive atomic rename avoids replacing an existing file, even
        // when Finder or another app creates a collision during the transfer.
        let ext = (name as NSString).pathExtension
        let base = (name as NSString).deletingPathExtension
        let dir = folder.fileDescriptor
        for index in 1...1000 {
            if canceled() { throw DropError.canceled }
            var opened = stat(), path = stat()
            guard target?.matches() != false,
                  fstat(file.fileDescriptor, &opened) == 0, lstat(staging.path, &path) == 0,
                  opened.st_dev == path.st_dev, opened.st_ino == path.st_ino else { throw DropError.changed }
            let candidate = index == 1 ? name : "\(base) (\(index))" + (ext.isEmpty ? "" : ".\(ext)")
            if renameatx_np(dir, partial, dir, candidate, UInt32(RENAME_EXCL)) == 0 {
                published = true
                return directory.appendingPathComponent(candidate)
            }
            guard errno == EEXIST else { break }
        }
        throw DropError.storage
    }
}

/// A received file is inert until the user explicitly opens it. Only a narrow
/// set of verified document formats can open directly in a system viewer.
enum DropDocument {
    static func viewer(for url: URL) -> String? {
        guard let info = try? url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey]),
              info.isRegularFile == true, info.isSymbolicLink != true,
              let size = info.fileSize, (1...dropLimit).contains(size) else { return nil }
        let preview = "com.apple.Preview"
        let ext = url.pathExtension.lowercased()
        switch ext {
        case "txt":
            guard size <= 8 * 1024 * 1024, let data = try? Data(contentsOf: url), !data.contains(0),
                  String(data: data, encoding: .utf8) != nil else { return nil }
            return "com.apple.TextEdit"
        case "pdf":
            guard let pdf = CGPDFDocument(url as CFURL), pdf.numberOfPages > 0 else { return nil }
            return preview
        case "jpg", "jpeg", "png", "webp":
            let type: UTType = ext == "png" ? .png : ext == "webp" ? .webP : .jpeg
            guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
                  CGImageSourceGetType(source) as String? == type.identifier,
                  CGImageSourceGetStatus(source) == .statusComplete, CGImageSourceGetCount(source) > 0 else { return nil }
            return preview
        default: return nil
        }
    }
}

final class UniversalDrop: NSObject {
    typealias Frame = [String: Any]
    var transmit: ((Frame) -> Bool)?
    var changed: (() -> Void)?
    var handoffURL: ((URL) -> Void)?
    var received: ((URL, Bool) -> Void)?
    var documentsEnabled = false {
        didSet {
            if !documentsEnabled && oldValue {
                if sending?.document == true || queue.contains(where: { $0.document }) { cancelSending() }
                if receiving?.document == true { cancelReceiving() }
            }
        }
    }

    private struct Request {
        let url: URL
        let document: Bool
    }

    private class Transfer {
        let id: String, name: String, document: Bool
        var size: Int
        var offset = 0
        var activity = ProcessInfo.processInfo.systemUptime
        var progress: Int { size == 0 ? 0 : offset * 100 / size }

        init(id: String, name: String, size: Int, document: Bool) {
            self.id = id
            self.name = name
            self.size = size
            self.document = document
        }
    }

    private final class Upload: Transfer {
        var source: DropSource?
        var ready = false, reading = false, ended = false
        var written = 0
        var boundaries: [Int] = []
    }

    private final class Download: Transfer {
        var destination: DropDestination?
        var scheduled = 0, pending = 0
        var finishing = false
        // Safe to query from the worker before publishing a file.
        let cancellation = Progress(totalUnitCount: 1)
    }

    private let downloads: URL
    private let io = DispatchQueue(label: "local.galaxylink.drop", qos: .userInitiated)
    private var queue: [Request] = []
    private var photo: PhotoGrant?
    private var sending: Upload?
    private var receiving: Download?
    private var seen: [String] = []
    private var medium = ""
    private var sent = 0, receivedCount = 0
    private var feedback = ""
    private var lastFile: URL?
    private var lastDocument = false
    private var watchdog: Timer?
    private var lastUpdate: TimeInterval = 0
    private(set) var available = false
    private var bluetooth: Bool { medium == "bluetooth" }
    private var chunkSize: Int { bluetooth ? 4096 : 32768 }
    private var window: Int { bluetooth ? 1 : 4 }

    init(downloads: URL = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask)[0]) {
        self.downloads = downloads
    }

    var status: Frame {
        ["dropEnabled": available, "dropSending": sending != nil, "dropReceiving": receiving != nil,
         "dropSent": sent, "dropReceived": receivedCount]
    }

    func configure(enabled: Bool, medium: String) {
        if !enabled || self.medium != medium { clear() }
        self.medium = medium
        available = enabled && ["wifi", "bluetooth", "mobile"].contains(medium)
    }

    func expectPhoto(_ id: String, folder: URL?, deadline: Date, finished: @escaping (URL?) -> Void) -> Bool {
        guard available, photo == nil, receiving == nil, !seen.contains(id),
              UUID(uuidString: id)?.uuidString.lowercased() == id, deadline > Date() else { return false }
        let pinned = folder.flatMap(PhotoFolder.init)
        guard folder == nil || pinned != nil else { return false }
        photo = PhotoGrant(id: id, folder: pinned, deadline: deadline, finished: finished)
        return true
    }

    func receivingPhoto(_ id: String) -> Bool { photo?.id == id && receiving?.id == id }

    func cancelPhoto(_ id: String, notify: Bool = true) {
        guard photo?.id == id else { return }
        if let file = receiving, file.id == id { fail(file, .canceled, notify: notify) }
        else { endPhoto(id) }
    }

    private func endPhoto(_ id: String, url: URL? = nil) {
        guard let grant = photo, grant.id == id else { return }
        photo = nil
        // A late transfer after cancellation must not fall back to Downloads.
        if !seen.contains(id) { remember(id) }
        grant.finished(url)
    }

    private func remember(_ id: String) {
        seen.append(id)
        if seen.count > 256 { seen.removeFirst() }
    }

    private func discardIncoming() {
        guard let file = receiving else { return }
        receiving = nil
        file.cancellation.cancel()
        // Release the staged file on the disk queue, after any queued writes.
        if let destination = file.destination {
            file.destination = nil
            io.async { withExtendedLifetime(destination) {} }
        }
    }

    func clear() {
        available = false
        medium = ""
        if sending != nil || receiving != nil { feedback = DropError.changed.explanation }
        queue.removeAll()
        sending = nil
        discardIncoming()
        if let grant = photo { endPhoto(grant.id) }
        watchdog?.invalidate()
        watchdog = nil
    }

    // Limit menu rebuilds and content-free status file writes during a large transfer.
    private func refresh(progress: Bool = false) {
        let now = ProcessInfo.processInfo.systemUptime
        if sending != nil || receiving != nil {
            if watchdog == nil {
                watchdog = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in self?.expire() }
            }
        } else {
            watchdog?.invalidate()
            watchdog = nil
        }
        guard !progress || now - lastUpdate >= 0.25 else { return }
        lastUpdate = now
        changed?()
    }

    func expire(now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        if let file = sending, now - file.activity >= 35 { fail(file, .timeout) }
        if let file = receiving, now - file.activity >= 35 { fail(file, .timeout) }
    }

    private func reject(_ id: String, _ reason: DropError) {
        _ = transmit?(["kind": "dropCancel", "id": id, "reason": reason.rawValue])
        endPhoto(id)
    }

    private func fail(_ file: Transfer, _ reason: DropError, notify: Bool = true) {
        if file === sending {
            sending = nil
            queue.removeAll()
        } else if file === receiving {
            discardIncoming()
        } else { return }
        if notify { reject(file.id, reason) }
        else { endPhoto(file.id) }
        feedback = reason.explanation
        refresh()
    }

    @objc func cancelSending() {
        if let file = sending { fail(file, .canceled) }
    }

    @objc func cancelReceiving() {
        if let file = receiving { fail(file, .canceled) }
    }

    private func send(_ frame: Frame, for file: Transfer) {
        if transmit?(frame) != true { fail(file, .unavailable, notify: false) }
    }

    @discardableResult func sendFiles(_ urls: [URL]) -> Bool {
        enqueue(urls, document: false)
    }

    @discardableResult func sendDocument(_ url: URL) -> Bool {
        enqueue([url], document: true)
    }

    func canEnqueue(_ urls: [URL]) -> Bool {
        !urls.isEmpty && urls.count + queue.count + (sending == nil ? 0 : 1) <= 32 &&
            urls.allSatisfy { $0.isFileURL && safeDropName($0.lastPathComponent.precomposedStringWithCanonicalMapping) }
    }

    private func enqueue(_ urls: [URL], document: Bool) -> Bool {
        guard available, !document || documentsEnabled else { return false }
        guard canEnqueue(urls) else {
            feedback = "Choose up to 32 regular files with simple names"
            refresh()
            return false
        }
        queue += urls.map { Request(url: $0, document: document) }
        feedback = ""
        if sending == nil { startNext() } else { refresh() }
        return true
    }

    private func startNext() {
        guard available, !queue.isEmpty else { refresh(); return }
        let item = queue.removeFirst()
        let file = Upload(id: UUID().uuidString.lowercased(), name: item.url.lastPathComponent.precomposedStringWithCanonicalMapping,
                          size: 0, document: item.document)
        sending = file
        refresh()
        io.async { [weak self] in
            let result = Result { try DropSource(item.url) }
            DispatchQueue.main.async {
                guard let self, self.sending === file else { return }
                switch result {
                case .failure(let error):
                    self.fail(file, error as? DropError ?? .invalid, notify: false)
                case .success(let source):
                    file.source = source
                    file.size = source.size
                    self.send(["kind": "dropStart", "id": file.id, "name": file.name, "size": file.size,
                               "document": file.document], for: file)
                }
            }
        }
    }

    private func acknowledge(_ frame: Frame, _ file: Upload) {
        guard let offset = Self.number(frame["offset"]), let done = Self.flag(frame["done"]),
              file.source != nil else { fail(file, .invalid); return }
        if done {
            guard file.ended, offset == file.size else { fail(file, .invalid); return }
            sending = nil
            sent += 1
            feedback = queue.isEmpty ? "Sent to Galaxy" : ""
            startNext()
            return
        }
        if !file.ready && offset == 0 {
            file.ready = true
        } else if file.boundaries.first == offset {
            file.boundaries.removeFirst()
            file.offset = offset
        } else { fail(file, .invalid); return }
        file.activity = ProcessInfo.processInfo.systemUptime
        refresh(progress: true)
        pump(file)
    }

    private func pump(_ file: Upload) {
        guard sending === file, !file.reading, !file.ended, file.ready, let source = file.source,
              file.boundaries.count < window else { return }
        let count = min(chunkSize, file.size - file.written)
        guard count > 0 || file.boundaries.isEmpty else { return }
        file.reading = true
        io.async { [weak self] in
            let result = Result { try count == 0 ? source.finish() : source.read(count) }
            DispatchQueue.main.async {
                guard let self, self.sending === file else { return }
                file.reading = false
                switch result {
                case .failure: self.fail(file, .changed)
                case .success(let data):
                    if count == 0 {
                        file.ended = true
                        self.send(["kind": "dropEnd", "id": file.id, "sha256": data], for: file)
                    } else {
                        let offset = file.written
                        file.written += count
                        file.boundaries.append(file.written)
                        self.send(["kind": "dropChunk", "id": file.id, "offset": offset, "data": data], for: file)
                        self.pump(file)
                    }
                }
            }
        }
    }

    private static func number(_ value: Any?) -> Int? {
        guard let n = value as? NSNumber, CFGetTypeID(n) != CFBooleanGetTypeID(),
              !["d", "f"].contains(String(cString: n.objCType)) else { return nil }
        return n as? Int
    }

    private static func flag(_ value: Any?) -> Bool? {
        guard let n = value as? NSNumber, CFGetTypeID(n) == CFBooleanGetTypeID() else { return nil }
        return n.boolValue
    }

    func receive(_ frame: Frame) {
        guard let kind = frame["kind"] as? String, let id = frame["id"] as? String,
              UUID(uuidString: id)?.uuidString.lowercased() == id else { return }
        expire()
        guard available else {
            if kind == "dropStart" { reject(id, .unavailable) }
            return
        }
        switch kind {
        case "dropStart": begin(frame, id)
        case "dropAck":
            if let file = sending, file.id == id { acknowledge(frame, file) }
        case "dropChunk":
            if let file = receiving, file.id == id { append(frame, file) }
        case "dropEnd":
            if let file = receiving, file.id == id { complete(frame, file) }
        case "dropCancel":
            let reason = DropError(rawValue: frame["reason"] as? String ?? "") ?? .invalid
            if let file = sending, file.id == id { fail(file, reason, notify: false) }
            if let file = receiving, file.id == id { fail(file, reason, notify: false) }
            endPhoto(id)
        default: break
        }
    }

    private func begin(_ frame: Frame, _ id: String) {
        if let file = receiving, file.id == id { fail(file, .invalid); return }
        guard receiving == nil, sending?.id != id else { reject(id, .busy); return }
        guard !seen.contains(id), let raw = frame["name"] as? String,
              let size = Self.number(frame["size"]), size >= 0, let document = Self.flag(frame["document"]) else {
            reject(id, .invalid)
            return
        }
        let name = raw.precomposedStringWithCanonicalMapping
        guard safeDropName(name) else { reject(id, .invalid); return }
        guard size <= dropLimit else { reject(id, .tooLarge); return }
        guard !document || documentsEnabled else { reject(id, .unavailable); return }
        let grant = photo?.id == id ? photo : nil
        if let grant {
            guard grant.deadline > Date(), !document, size > 0, PhotoGrant.type(for: name) != nil else {
                reject(id, .invalid)
                return
            }
        }
        remember(id)
        let file = Download(id: id, name: name, size: size, document: document)
        receiving = file
        feedback = ""
        refresh()
        io.async { [weak self, downloads] in
            let destination = try? DropDestination(downloads: downloads, photo: grant)
            DispatchQueue.main.async {
                guard let self, self.receiving === file else { return }
                guard let destination else { self.fail(file, .storage); return }
                file.destination = destination
                self.ack(file)
            }
        }
    }

    private func ack(_ file: Download) {
        send(["kind": "dropAck", "id": file.id, "offset": file.offset, "done": false], for: file)
    }

    private func append(_ frame: Frame, _ file: Download) {
        guard let dest = file.destination, !file.finishing, file.pending < window,
              Self.number(frame["offset"]) == file.scheduled, let encoded = frame["data"] as? String,
              encoded.utf8.count <= 4 * ((chunkSize + 2) / 3), let bytes = Data(base64Encoded: encoded),
              (1...chunkSize).contains(bytes.count), bytes.base64EncodedString() == encoded,
              file.scheduled <= file.size - bytes.count else {
            fail(file, .invalid)
            return
        }
        file.scheduled += bytes.count
        file.pending += 1
        file.activity = ProcessInfo.processInfo.systemUptime
        io.async { [weak self] in
            let result = Result { try dest.write(bytes) }
            DispatchQueue.main.async {
                guard let self, self.receiving === file else { return }
                if case .failure = result { self.fail(file, .storage); return }
                file.pending -= 1
                file.offset += bytes.count
                self.ack(file)
                self.refresh(progress: true)
            }
        }
    }

    private func complete(_ frame: Frame, _ file: Download) {
        guard let dest = file.destination, !file.finishing, file.pending == 0, file.offset == file.size,
              let hash = frame["sha256"] as? String, hash.utf8.count == 64 else {
            fail(file, .invalid)
            return
        }
        file.finishing = true
        file.activity = ProcessInfo.processInfo.systemUptime
        io.async { [weak self] in
            let result = Result {
                try dest.finish(name: file.name, digest: hash) { file.cancellation.isCancelled }
            }
            DispatchQueue.main.async {
                guard let self, self.receiving === file else { return }
                switch result {
                case .failure(let error): self.fail(file, error as? DropError ?? .storage)
                case .success(let url):
                    self.receiving = nil
                    self.lastFile = url
                    self.lastDocument = file.document
                    self.receivedCount += 1
                    let sent = self.transmit?(["kind": "dropAck", "id": file.id, "offset": file.size, "done": true])
                    self.feedback = sent == true ? "" : "Saved locally. Phone confirmation failed."
                    self.endPhoto(file.id, url: url)
                    self.refresh()
                    self.received?(url, file.document)
                }
            }
        }
    }
}

extension UniversalDrop {
    /// Overlay handles only drops. Forward ordinary clicks to keep the status
    /// item's native click tracking and keyboard menu intact.
    private final class DropTarget: NSView {
        weak var owner: UniversalDrop?
        private var button: NSStatusBarButton? { superview as? NSStatusBarButton }
        override func mouseDown(with event: NSEvent) { button?.mouseDown(with: event) }
        override func rightMouseDown(with event: NSEvent) { button?.rightMouseDown(with: event) }
        override func otherMouseDown(with event: NSEvent) { button?.otherMouseDown(with: event) }

        private func accept(_ sender: NSDraggingInfo) -> NSDragOperation {
            guard let owner else { return [] }
            let board = sender.draggingPasteboard
            let file = board.types?.contains(.fileURL) == true
            if file && owner.available && sender.draggingSourceOperationMask.contains(.copy) { return .copy }
            if !file && owner.documentsEnabled && owner.handoffURL != nil && board.types?.contains(.URL) == true {
                let operations = sender.draggingSourceOperationMask
                return operations.contains(.link) ? .link : operations.intersection(.copy)
            }
            return []
        }

        override func draggingEntered(_ sender: NSDraggingInfo) -> NSDragOperation {
            let result = accept(sender)
            button?.highlight(!result.isEmpty)
            return result
        }

        override func draggingUpdated(_ sender: NSDraggingInfo) -> NSDragOperation { accept(sender) }
        override func draggingExited(_ sender: NSDraggingInfo?) { button?.highlight(false) }
        override func draggingEnded(_ sender: NSDraggingInfo) { button?.highlight(false) }

        override func performDragOperation(_ sender: NSDraggingInfo) -> Bool {
            defer { button?.highlight(false) }
            guard let owner, !accept(sender).isEmpty,
                  let urls = sender.draggingPasteboard.readObjects(forClasses: [NSURL.self]) as? [URL],
                  !urls.isEmpty else { return false }
            if sender.draggingPasteboard.types?.contains(.fileURL) == true { return owner.sendFiles(urls) }
            guard urls.count == 1, let url = urls.first, let callback = owner.handoffURL,
                  ["https", "http"].contains(url.scheme?.lowercased() ?? "") else { return false }
            callback(url)
            return true
        }
    }

    func attach(to button: NSStatusBarButton) {
        guard !button.subviews.contains(where: { $0 is DropTarget }) else { return }
        let target = DropTarget(frame: button.bounds)
        target.owner = self
        target.autoresizingMask = [.width, .height]
        target.registerForDraggedTypes([.fileURL, .URL])
        button.addSubview(target)
    }

    @objc private func pick(_ item: NSMenuItem) { chooseFiles(document: item.tag == 1) }

    func chooseFiles(document: Bool = false) {
        guard available, !document || documentsEnabled else { return }
        let picker = NSOpenPanel()
        picker.canChooseDirectories = false
        picker.canChooseFiles = true
        picker.resolvesAliases = false
        picker.allowsMultipleSelection = !document
        picker.title = document ? "Continue on Galaxy" : "Send to Galaxy"
        picker.prompt = "Send"
        picker.message = "Up to 256 MiB per file. Files are saved in Downloads/Galaxy Link on your Galaxy."
        NSApp.activate(ignoringOtherApps: true)
        picker.begin { [weak self] response in
            guard let self, response == .OK else { return }
            if !self.enqueue(picker.urls, document: document) && !self.available {
                self.feedback = DropError.unavailable.explanation
                self.refresh()
            }
        }
    }

    @objc private func reveal(_ item: NSMenuItem) {
        if let url = item.representedObject as? URL { NSWorkspace.shared.activateFileViewerSelecting([url]) }
    }

    @objc private func openDocument(_ item: NSMenuItem) {
        guard let url = item.representedObject as? URL, lastFile == url, lastDocument else { return }
        io.async { [weak self] in
            let viewer = DropDocument.viewer(for: url)
            DispatchQueue.main.async {
                guard let self, self.lastFile == url else { return }
                guard let viewer, let app = NSWorkspace.shared.urlForApplication(withBundleIdentifier: viewer) else {
                    self.feedback = "Use Show in Finder for this document"
                    self.refresh()
                    return
                }
                NSWorkspace.shared.open([url], withApplicationAt: app, configuration: .init()) { _, error in
                    if error != nil {
                        DispatchQueue.main.async {
                            self.feedback = "Couldn’t open the document"
                            self.refresh()
                        }
                    }
                }
            }
        }
    }

    func appendMenu(to menu: NSMenu) {
        func row(_ title: String, symbol: String? = nil, action: Selector? = nil, url: URL? = nil) -> NSMenuItem {
            let item = menu.addItem(withTitle: title, action: action, keyEquivalent: "")
            item.isEnabled = action != nil
            item.target = self
            item.representedObject = url
            if let symbol { item.image = NSImage(systemSymbolName: symbol, accessibilityDescription: nil) }
            return item
        }
        if available {
            _ = row("Send Files to Galaxy…", symbol: "square.and.arrow.up", action: #selector(pick(_:)))
            if documentsEnabled {
                row("Handoff Document…", symbol: "doc.badge.arrow.up", action: #selector(pick(_:))).tag = 1
            }
        }
        if let file = sending {
            let action = queue.isEmpty ? "Cancel Send" : "Cancel Send and Queue"
            let label = queue.isEmpty ? "Sending" : "Sending · \(queue.count) queued"
            row(action, symbol: "xmark.circle", action: #selector(cancelSending)).subtitle = "\(label) · \(file.progress)%"
        }
        if let file = receiving {
            row("Cancel Download", symbol: "xmark.circle", action: #selector(cancelReceiving)).subtitle = "Receiving · \(file.progress)%"
        }
        if let url = lastFile {
            let name = String(url.lastPathComponent.prefix(44))
            if lastDocument && documentsEnabled && ["txt", "png", "jpg", "jpeg", "webp", "pdf"].contains(url.pathExtension.lowercased()) {
                row("Open Document", symbol: "doc", action: #selector(openDocument(_:)), url: url).subtitle = name
            }
            row("Show in Finder", symbol: "folder", action: #selector(reveal(_:)), url: url).subtitle = name
        }
        if !feedback.isEmpty { _ = row(feedback) }
    }
}
