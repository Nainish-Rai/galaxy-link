# Galaxy Link in Blood

A rewrite of the Swift, Go and most of the Java code. It must behave like 2.0 (build 12) and speak
the same wire protocol, so either side also works with a 1.6, 1.7 or 2.0 peer. The old sources in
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
controls 100–199, calls 200–399 and 1000 up, and the 2.0 packages below.

## The 2.0 feature packages

| Package | Ports | Cell | Row actions |
| --- | --- | --- | --- |
| `share` | `UniversalDrop`, `FinderService` | `CELL_SHARE` | 400–499 |
| `notices` | `NotificationReplies`, `NotificationSync`, `WebHandoff` | `CELL_NOTICES` | 500–599 |
| `photos` | `GalaxyPhotos`, `GalaxyWebcam`, `CameraBridge` | `CELL_PHOTOS` | 600–699 |
| `auto` | `CallPause`, `ProximityLock`, `GalaxyHotspot` | `CELL_AUTO` | 700–799 |
| `history` | `SmartClipboard` | `CELL_HISTORY` | 800–899 |
| `lime` | `Lime`: colors, font, `LimeSurface`, `LimeButton` | `CELL_LIME` | |
| `panel` | `LinkPanel` | `CELL_PANEL` | |

Each keeps its decisions in a pure state machine (events in, effects out, clock and IDs as
arguments) with thin glue over it, and offers the same calls. A package with several features
prefixes them, such as `auto.pause_rows()`.

```
start()  stop()  clear()               // clear: the authenticated session ended
configure(enabled: bool, medium: str)  // from the phone's status; extra arguments where Swift has them
receive(line: [u8])                    // a frame `wire` accepted, only for this package's kinds
rows() -> Vec<state.Row>   act(id: u64)
status() -> Vec<(str, str)>            // `status.json` keys as in Swift, with JSON values
```

`app` exports these hooks. A package's own tests export stand-ins:

```
gl_app_send(line: [u8]) -> bool        // no newline; false when not connected or the queue is full
gl_app_changed()                       // rows, status or panel state changed
gl_app_notify(id: [u8], title: [u8], body: [u8], category: [u8])   // honours the alert settings
gl_app_unnotify(id: [u8])
gl_app_event(kind: u32, text: [u8])    // the cross-feature callbacks below
```

`gl_app_event` kinds: 1 file saved (path), 2 document saved (path), 3 a dropped web address (URL),
4 reply feedback (message), 5 history put a clip back (change count), 6 panel command
(`PanelAction` name), 7 panel resized, 8 Finder asked for a photo (folder path).

Cross-package calls go one way: `photos` and `panel` use `share`, `lime` and `state`; `history`
uses `lime`. `notices.decorate(content: ns.Obj, id, reply_token, dismiss_token)` and
`auto.hotspot_respond`, `notices.respond` take the `UNNotificationResponse` object and answer
whether they handled it. `photos` hands a photo download to `share.expect_photo`.

The optional camera system extension stays in Swift: Apple requires it to be separately signed.

## Android 2.0

`phone` is shared by two owners. The link owner holds `ops.blood`, `Core.java`, `Link`, `BlePipe`,
`MobilePipe`, `Bridge`, alerts, replies, dismissal, commands and hotspot, with operations below 200.
The sharing owner holds operations from 200 in `ops_share.blood` (`run_share`, called by `run`) and
`CoreShare.java`, plus drop, Handoff, photos, webcam and the redesigned home screen.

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
