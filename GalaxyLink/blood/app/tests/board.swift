// board TEXT writes the test pasteboard, board -slow TEXT leaves it empty for a while first, and
// board alone prints it. This never opens the general pasteboard.
import AppKit
let board = NSPasteboard(name: .init("local.galaxylink.smoke"))
var words = Array(CommandLine.arguments.dropFirst())
if words.isEmpty {
    if board.types?.contains(.png) == true { print("<picture>") } else { print(board.string(forType: .string) ?? "") }
} else {
    board.clearContents()
    if words[0] == "-slow" { usleep(900_000); words.removeFirst() }
    board.setString(words[0], forType: .string)
}
