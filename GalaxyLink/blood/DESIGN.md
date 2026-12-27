# Galaxy Link in Blood

A rewrite of the Swift, Go and most of the Java code. It must behave like v1.6 and speak the same
wire protocol, so a Blood Mac works with a v1.6 phone and the other way round. The old sources in
`../mac`, `../transport`, `../direct` and `../android` are the specification. When this file and
the old code disagree on behaviour, the old code wins.

## Shape

| Before | After |
| --- | --- |
| `GalaxyLink` (Swift) + `transport` (Go) | one process, `app` |
| `galaxyp2p` (Go, pion) | `direct`: Blood over a C/C++ WebRTC library, still a separate process |
| Android Java logic | `phone`: a Blood `cdylib` behind thin Java components |

`direct` stays separate because it parses untrusted internet traffic, and it only runs while no
local link exists.

## Packages

| Package | Contents | Pure |
| --- | --- | --- |
| `ns` | Objective-C handles, strings, classes, main queue, state cells | no |
| `wire` | text filter, frame and control validation, line splitting, route choice, LAN check | yes |
| `state` | menu model, phone controls, hands-free call state, image assembly, discovery packets | yes |
| `tlslink` | TLS listeners and routing over Network.framework | no |
| `ble` | CoreBluetooth peripheral bridged to loopback 49388 | no |
| `calls` | IOBluetooth hands-free | no |
| `direct` | the `galaxyp2p` executable for macOS and Android arm64 | no |
| `app` | AppKit menu bar app, clipboard, notifications, preferences, `status.json` | no |
| `phone` | Android library and Java shells | no |

Pure packages declare `caps: []` and no `ffi`. They take the clock and random IDs as arguments.

## Mac runtime model

- Everything runs on the main queue. Create every `NWConnection`, `CBPeripheralManager` and
  timer with the main queue. There are no locks and no threads, except image decoding.
- Each package owns one state struct in `std.hot.box_new`, with its handle in its `ns.CELL_*`.
- Never call out (AppKit, or a `gl_app_*` hook) while holding a `try_with_box_mut` borrow. AppKit
  re-enters. Change state, copy out what you need, end the borrow, then call out.
- Use `ns.Obj` (borrowed). `ns.Rt.retain` anything stored past the current callback, and release it.
- External packages cannot use `std.Unsafe`, so `pkg/objc`'s class builder is unusable. Use `ns`.
- Low-level packages report to `app` through C symbols that `app` exports. A package's own test
  program exports its own versions.

```
gl_app_link(kind: u32, line: [u8])   // 0 ready, 1 connected/disconnected JSON, 2 frame from the phone, 3 failed
gl_app_ble(state: [u8])              // user-visible state text
gl_app_calls()                       // hands-free state changed: rebuild the menu
```

## Contracts between packages

```
wire.allowed(text: str) -> bool
wire.valid_control(line: [u8]) -> bool
wire.frame(line: [u8], from_phone: bool) -> Option<wire.Frame>       // Frame { kind: str, data: std.bytes.Bytes }, newline-terminated
wire.Medium { Wifi, Bluetooth, Mobile }                             // declared in priority order
wire.Routes                                                         // connection ids are u64, 0 = none
wire.same_lan(local: u32, remote: u32, nets: [wire.Net]) -> bool
wire.Lines                                                          // bounded newline splitter, 128 KiB

tlslink.start(dir: str, ports: tlslink.Ports) -> bool
tlslink.send(frame: [u8]) -> bool       // validates with wire.frame(line, false)
tlslink.enable(m: wire.Medium, on: bool)
tlslink.stop()

ble.start()   ble.stop()
calls.start() calls.stop() calls.nearby_again() calls.connected() -> bool
calls.call_state() -> str  calls.pairing_address() -> str
calls.row() -> state.Row   calls.act(id: u64)
```

`state.Row` in `state/menu.blood` is the only thing the menu renderer understands. `state` and
`calls` produce rows, and `app` turns them into `NSMenuItem`s. Action IDs: `app` 1–99, phone
controls 100–199, calls 200 and up.

## Security rules (unchanged from v1.6)

- TLS 1.3 only, with a mandatory client certificate that must equal the pinned DER byte for byte.
  No CA trust, no resumption, no 0-RTT. Fail closed.
- Production TLS uses the platform stack: Network.framework on the Mac, JSSE with AndroidKeyStore
  on the phone. Blood's own `pkg/tls` is unaudited, so it never carries user data.
- Accept Wi-Fi peers only from a directly connected private subnet, and proxies only from loopback.
- Keep every size limit, timeout and rate limit. Never log content, IDs or key material.

## Rules for working here

- Edit only your own package directory. Need a change elsewhere? Ask in your report.
- `export PATH="$HOME/.blood/bin:$PATH"`. Use your own store so parallel work doesn't collide:
  `blood --db /tmp-like-path/<package>.db check <package>`.
- The real app is running on this Mac and owns ports 49387–49389. Never stop, replace or signal it.
  Never read or write `~/Library/Application Support/Galaxy Link`, its preferences or its
  LaunchAgent. Tests use other ports and throwaway identities in a temp directory.
- Tests never touch the general pasteboard, Bluetooth, the microphone, or real notifications.
- Never weaken or delete a test to get green. Port the old tests, then add your own.
- Don't commit. Report what you ran, with its output, and list everything that is unproven.
