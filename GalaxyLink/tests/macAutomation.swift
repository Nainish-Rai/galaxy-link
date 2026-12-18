import Foundation
import JavaScriptCore

@main enum AutomationChecks {
    static func calls() {
        var call = CallWindow()
        // Never take ownership of a call that was already active at startup or was dialed locally.
        precondition(call.sample(phone: "active", handsFree: "unknown", now: 0) == .none)
        precondition(call.sample(phone: "idle", handsFree: "idle", now: 1) == .none)
        precondition(call.sample(phone: "ringing", handsFree: nil, now: 2) == .pause)
        precondition(call.canPause && !call.canResume(phone: "idle", handsFree: nil))
        precondition(call.sample(phone: "ringing", handsFree: "ringing", now: 3) == .none)
        precondition(call.sample(phone: "idle", handsFree: "ringing", now: 4) == .none)
        precondition(call.sample(phone: "idle", handsFree: "idle", now: 5) == .none)
        precondition(!call.canPause && !call.canResume(phone: "idle", handsFree: "idle"))
        precondition(call.sample(phone: "active", handsFree: "unknown", now: 6) == .none)
        precondition(call.sample(phone: nil, handsFree: "idle", now: 20) == .none)
        precondition(!call.canPause)
        precondition(call.sample(phone: nil, handsFree: "idle", now: 34) == .none)
        precondition(call.sample(phone: "idle", handsFree: "idle", now: 42) == .none)
        precondition(call.sample(phone: "idle", handsFree: "idle", now: 43.9) == .none)
        precondition(call.sample(phone: "idle", handsFree: "idle", now: 44) == .resume)
        precondition(call.canResume(phone: "idle", handsFree: nil))
        precondition(!call.canResume(phone: "idle", handsFree: "active"))
        precondition(!call.canResume(phone: nil, handsFree: nil))
        precondition(call.sample(phone: "idle", handsFree: "idle", now: 46) == .none)
        precondition(call.sample(phone: nil, handsFree: "ringing", now: 48) == .pause)
        precondition(call.sample(phone: nil, handsFree: "idle", now: 50) == .none)
        precondition(call.sample(phone: nil, handsFree: "idle", now: 52) == .resume)
        precondition(call.sample(phone: "ringing", handsFree: nil, now: 54) == .pause)
        precondition(call.sample(phone: nil, handsFree: nil, now: 56) == .none)
        precondition(call.sample(phone: nil, handsFree: nil, now: 116) == .abandon)
        precondition(call.sample(phone: "idle", handsFree: nil, now: 140) == .none)
        print("Incoming calls, duplicate and overlapping phone indicators, grace and disconnect guards passed")
    }

    static func players() {
        let normal = PlaybackReceipt(fingerprint: Data([1]), position: 45)
        let other = PlaybackReceipt(fingerprint: Data([2]), position: 45)
        let moved = PlaybackReceipt(fingerprint: Data([1]), position: 56)
        var playing = true, current = normal, commands = 0
        func pause(_ after: PlaybackReceipt) -> PlaybackReceipt? {
            PlaybackReceipt.pause(playing: { playing }, snapshot: { current }, pause: {
                commands += 1
                playing = false
                current = after
                return true
            }, paused: { !playing })
        }
        let receipt = pause(normal)!
        precondition(pause(normal) == nil && commands == 1)
        precondition(receipt.mayResume(paused: { !playing }, snapshot: { current }))
        precondition(!receipt.mayResume(paused: { false }, snapshot: { current }))
        precondition(!receipt.mayResume(paused: { true }, snapshot: { nil }))
        precondition(!receipt.mayResume(paused: { true }, snapshot: { other }))
        precondition(!receipt.mayResume(paused: { true }, snapshot: { moved }))
        playing = true
        precondition(pause(other) == nil && commands == 2)
        precondition(PlaybackReceipt.pause(playing: { true }, snapshot: { normal },
                                          pause: { false }, paused: { true }) == nil)
        print("Playback ownership, changed tracks, manual seek, already paused and command failure guards passed")
    }

    static func browser() {
        // Exercise the production media scripts in a local JS context with a fake DOM.
        let js = JSContext()!
        func run(_ source: String) -> JSValue {
            let result = js.evaluateScript(source)!
            precondition(js.exception == nil, "Browser fixture failed")
            return result
        }
        _ = run("""
            class AbortController {
              constructor() { this.signal = {aborted:false}; }
              abort() { this.signal.aborted = true; }
            }
            class Event { constructor(type) { this.type = type; } }
            function setTimeout() { return 1; }
            function clearTimeout() {}
            class Target {
              constructor() { this.handlers = {}; }
              addEventListener(name, fn, {signal}) { (this.handlers[name] ||= []).push({fn,signal}); }
              dispatchEvent({type}) { for (const h of this.handlers[type] || []) if (!h.signal.aborted) h.fn(); }
            }
            class Clip extends Target {
              constructor() {
                super(); this.currentTime = 15; this.volume = 1; this.readyState = 4;
                this.plays = 0; this.pauses = 0; this.isConnected = true; this.paused = false;
              }
              pause() { this.paused = true; this.pauses++; }
              play() { this.paused = false; this.plays++; return Promise.resolve(); }
            }
            const document = new Target();
            const clips = Array.from({length:8}, () => new Clip());
            clips[1].paused = true; clips[2].muted = true; clips[3].srcObject = {};
            document.querySelectorAll = selector => selector === 'audio,video' ? clips : [];
        """)
        let nonce = UUID()
        precondition(run(BrowserPlayback.pause(nonce)).toString() == "paused")
        precondition(run("clips.map(c => c.pauses).join('')").toString() == "10001111")
        _ = run(BrowserPlayback.resume(UUID()))
        precondition(run("clips.every(c => c.plays === 0)").toBool())
        _ = run("""
            clips[4].dispatchEvent(new Event('play'));
            clips[5].currentTime += 11;
            clips[6].dispatchEvent(new Event('loadstart'));
            clips[7].isConnected = false;
        """)
        _ = run(BrowserPlayback.resume(nonce))
        _ = run(BrowserPlayback.resume(nonce))
        precondition(run("clips.map(c => c.plays).join('')").toString() == "10000000")
        print("Browser replay, stream, manually resumed, muted, already paused, removed and replaced media guards passed")
    }

    static func proximity() {
        var state = ProximityState(), now: TimeInterval = 0
        func step(nearby: Bool = false, handsFree: Bool = false, active: Bool = false,
                  allowed: Bool = true, visible: Bool = true, advance: TimeInterval = 1) -> Bool {
            now += advance
            return state.sample(at: now, eligible: allowed, nearby: nearby, handsFree: handsFree,
                                active: active, warningVisible: visible)
        }
        func arm() {
            for _ in 0...30 { precondition(!step(nearby: true)) }
            precondition(state.phase == .armed)
        }
        func lose() {
            for _ in 0...30 { precondition(!step()) }
            precondition(state.phase == .warning(now + 20))
        }
        func stayAway() {
            for _ in 0...110 { precondition(!step()) }
            precondition(state.phase == .waiting)
        }
        stayAway()
        for _ in 0..<30 { precondition(!step(nearby: true)) }
        stayAway()
        arm()
        for _ in 0...60 { precondition(!step(handsFree: true)) }
        lose()
        precondition(!step(nearby: true))
        precondition(state.phase == .armed)
        lose()
        precondition(!step(active: true))
        stayAway()
        arm()
        lose()
        precondition(!step(allowed: false))
        stayAway()
        arm()
        lose()
        precondition(!step(visible: false))
        stayAway()
        arm()
        lose()
        precondition(!step(advance: 40))
        stayAway()
        arm()
        lose()
        state = ProximityState() // cancellation, quit, restart, sleep or wake
        stayAway()
        arm()
        lose()
        for _ in 0..<19 { precondition(!step()) }
        precondition(step())
        stayAway()
        print("Proximity arming, sustained loss, hands-free, input, radio, sleep, warning, cancellation and one-shot guards passed")
    }

    static func main() {
        calls()
        players()
        browser()
        proximity()
    }
}
