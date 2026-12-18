// Synthetic HFP indicators only. Do not instantiate HandsFree or query hardware.
@main
enum HandsFreeTests {
    static func main() {
        typealias Signals = HandsFreeCall.Indicators
        let incoming = Signals(setup: 1)
        let active = Signals(active: 1)
        let linked = Signals(active: 1, sco: true)
        var call = HandsFreeCall()
        precondition(call.actions.isEmpty)
        precondition(!call.begin(.mac, at: call.revision))
        precondition(!call.observe(incoming))
        precondition(call.actions == [.answerMac, .answer, .decline])
        var direct = call
        precondition(direct.begin(.answerMac, at: direct.revision))
        precondition(!direct.observe(Signals(active: 1, setup: 1)))
        precondition(!direct.observe(active) && direct.pending == .answerMac)
        precondition(!direct.observe(linked))
        precondition(direct.macRequested && direct.actions == [.phone, .end])
        precondition(direct.observe(Signals()))
        precondition(!direct.macRequested)
        precondition(!direct.observe(incoming))
        precondition(direct.begin(.answerMac, at: direct.revision))
        precondition(direct.expire(.answerMac) && !direct.macRequested)
        precondition(!direct.begin(.answerMac, at: call.revision))
        let previous = call.revision
        precondition(call.begin(.answer, at: previous))
        precondition(!call.begin(.decline, at: previous))
        precondition(call.actions.isEmpty && !call.macRequested)
        precondition(!call.observe(active))
        precondition(call.actions == [.mac, .end] && call.pending == nil)
        precondition(!call.expire(.answer))

        // Only an explicit request during this call can keep audio on the Mac.
        let current = call.revision
        precondition(call.begin(.mac, at: current))
        precondition(call.macRequested && call.actions.isEmpty)
        precondition(!call.observe(linked))
        precondition(call.actions == [.phone, .end])
        precondition(call.begin(.phone, at: call.revision))
        precondition(!call.observe(active))
        precondition(!call.macRequested && !call.begin(.mac, at: current))
        precondition(call.begin(.mac, at: call.revision))
        precondition(call.expire(.mac) && !call.macRequested)
        precondition(call.observe(linked)) // late SCO after timeout must return to phone
        precondition(!call.observe(active))
        precondition(call.begin(.mac, at: call.revision))
        precondition(!call.observe(linked))
        precondition(call.observe(Signals()))
        precondition(call.pending == nil && !call.macRequested && call.actions.isEmpty)

        // A new call with the same indicators cannot reuse the previous menu.
        precondition(!call.observe(incoming))
        precondition(!call.begin(.decline, at: previous))
        precondition(call.begin(.decline, at: call.revision))
        precondition(call.expire(.decline))
        precondition(!call.observe(active))
        precondition(call.begin(.end, at: call.revision))
        precondition(call.expire(.end))
        precondition(call.begin(.mac, at: call.revision))
        precondition(call.observe(Signals(active: 1, setup: 1)))
        precondition(!call.macRequested)
        for flags in [Signals(active: 1, setup: 1), Signals(setup: 2), Signals(setup: 3),
                      Signals(active: 1, held: 1), Signals(held: 2), Signals(active: -1)] {
            _ = call.observe(flags)
            precondition(flags.state == "unknown" && call.actions.isEmpty)
        }
        print("Hands-Free synthetic call controls and audio transitions passed")
    }
}
