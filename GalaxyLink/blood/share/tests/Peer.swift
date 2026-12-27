// The original Universal Drop with the same command line as tests/peer.
import AppKit

@main enum Peer {
    static func main() {
        let args = CommandLine.arguments
        let drop = UniversalDrop(downloads: URL(fileURLWithPath: args[1], isDirectory: true))
        let expected = Int(args[3])!, files = Array(args[4...])
        signal(SIGPIPE, SIG_IGN)
        // The transport between the devices never escapes slashes either.
        drop.transmit = { frame in
            var data = try! JSONSerialization.data(withJSONObject: frame, options: .withoutEscapingSlashes)
            data.append(10)
            FileHandle.standardOutput.write(data)
            return true
        }
        let check = {
            let s = drop.status
            if s["dropSending"] as? Bool == false, s["dropReceiving"] as? Bool == false,
               s["dropSent"] as? Int == files.count, s["dropReceived"] as? Int == expected {
                DispatchQueue.main.async { exit(0) }
            }
        }
        drop.changed = check
        drop.received = { url, _ in
            FileHandle.standardError.write(Data((url.path + "\n").utf8))
            check()
        }
        drop.configure(enabled: true, medium: args[2])
        drop.documentsEnabled = true
        DispatchQueue.global().async {
            while let line = readLine() {
                let frame = try! JSONSerialization.jsonObject(with: Data(line.utf8)) as! [String: Any]
                DispatchQueue.main.async { drop.receive(frame) }
            }
            exit(4)
        }
        var batch: [URL] = []
        for file in files {
            if file.hasPrefix("d:") {
                if !batch.isEmpty { _ = drop.sendFiles(batch); batch = [] }
                _ = drop.sendDocument(URL(fileURLWithPath: String(file.dropFirst(2))))
            } else { batch.append(URL(fileURLWithPath: file)) }
        }
        if !batch.isEmpty { _ = drop.sendFiles(batch) }
        RunLoop.main.run()
    }
}
