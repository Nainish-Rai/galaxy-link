import AppKit

/// Finder supplies a separate selection pasteboard. Snapshot it before the
/// service returns and require confirmation even for programmatic invocations.
final class FinderService: NSObject {
    private let drop: UniversalDrop
    private let route: () -> String
    private var reviewing = false
    var confirm = FinderService.showConfirmation
    var problem = FinderService.showProblem

    init(drop: UniversalDrop, route: @escaping () -> String) {
        self.drop = drop
        self.route = route
    }

    static func selection(_ board: NSPasteboard) -> [URL]? {
        guard board.name != .general else { return nil }
        let filenames = NSPasteboard.PasteboardType("NSFilenamesPboardType")
        let urls: [URL]
        if let items = board.pasteboardItems, items.contains(where: { $0.types.contains(.fileURL) }) {
            guard items.count <= 32 else { return nil }
            urls = items.compactMap {
                guard let value = $0.string(forType: .fileURL),
                      // Foundation keeps encoded NULs and separators in URL.path.
                      // Reject these ambiguous spellings before reviewing the path.
                      !value.contains("%00"), value.range(of: "%2f", options: .caseInsensitive) == nil,
                      let file = URL(string: value),
                      file.isFileURL, file.host == nil || file.host == "" || file.host == "localhost",
                      file.user == nil, file.password == nil, file.port == nil,
                      file.query == nil, file.fragment == nil, !file.hasDirectoryPath else { return nil }
                return file
            }
            guard urls.count == items.count else { return nil }
        } else if let names = board.propertyList(forType: filenames) as? [String],
                  names.count <= 32, names.allSatisfy({ $0.hasPrefix("/") && !$0.hasSuffix("/") }) {
            urls = names.map { URL(fileURLWithPath: $0, isDirectory: false) }
        } else { return nil }
        guard !urls.isEmpty, urls.allSatisfy({ file in
            file.path.hasPrefix("/") && !file.path.unicodeScalars.contains {
                switch $0.properties.generalCategory {
                case .control, .format, .lineSeparator, .paragraphSeparator: return true
                default: return false
                }
            }
        }) else { return nil }
        return urls
    }

    @objc(sendToGalaxy:userData:error:)
    func sendToGalaxy(_ board: NSPasteboard, userData: String?, error: AutoreleasingUnsafeMutablePointer<NSString?>?) {
        guard !reviewing else {
            error?.pointee = "Finish the open Galaxy Link request first."
            return
        }
        guard let files = Self.selection(board), drop.canEnqueue(files) else {
            error?.pointee = "Choose up to 32 files with simple names. Folders aren’t supported."
            return
        }
        reviewing = true
        // Never block Finder while the user reviews a selection or while
        // Universal Drop streams a large file.
        perform(#selector(review(_:)), with: files as NSArray, afterDelay: 0)
    }

    @objc private func review(_ files: [URL]) {
        defer { reviewing = false }
        guard drop.available else {
            problem("Connect your Galaxy and enable Universal Drop on the phone, then try again.")
            return
        }
        let medium = route()
        guard confirm(files, medium) else { return }
        guard drop.available, route() == medium else {
            problem("The connection changed. Choose Send to Galaxy again.")
            return
        }
        guard drop.sendFiles(files) else {
            problem("Check the transfer queue in Galaxy Link, then try again.")
            return
        }
    }

    private static func showConfirmation(_ files: [URL], _ medium: String) -> Bool {
        let alert = NSAlert()
        alert.messageText = files.count == 1 ? "Send this file to Galaxy?" : "Send \(files.count) files to Galaxy?"
        alert.informativeText = "\(medium) · Up to 256 MiB per file\nSaved in Downloads/Galaxy Link on your phone."
        let list = NSScrollView(frame: NSRect(x: 0, y: 0, width: 374, height: min(168, 24 + 28 * files.count)))
        list.hasVerticalScroller = true
        list.borderType = .bezelBorder
        let text = NSTextView(frame: NSRect(origin: .zero, size: list.contentSize))
        text.isEditable = false
        text.isRichText = false
        text.font = .systemFont(ofSize: 12)
        text.textContainerInset = NSSize(width: 5, height: 6)
        text.isVerticallyResizable = true
        text.autoresizingMask = .width
        text.textContainer?.widthTracksTextView = true
        text.string = files.map { ($0.path as NSString).abbreviatingWithTildeInPath }.joined(separator: "\n")
        list.documentView = text
        alert.accessoryView = list
        alert.addButton(withTitle: "Send")
        alert.addButton(withTitle: "Cancel")
        NSApp.activate(ignoringOtherApps: true)
        return alert.runModal() == .alertFirstButtonReturn
    }

    private static func showProblem(_ message: String) {
        let alert = NSAlert()
        alert.messageText = "Send to Galaxy"
        alert.informativeText = message
        alert.addButton(withTitle: "OK")
        NSApp.activate(ignoringOtherApps: true)
        alert.runModal()
    }
}
