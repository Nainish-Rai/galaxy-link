# Galaxy Link 2.0 verification

## Build 12

The signed ARM64 APK passed signature and manifest checks. Its signer matched the saved build 11 APK. The Mac bundle passed strict ad hoc code signature verification. The update package and paired-device guards were exercised with a wrong digest, a simulated mismatched phone and a simulated matching phone.

- **Mac UI** — AppKit rendered [light](docs/mac.png) and [dark](docs/mac-dark.png) views using synthetic state. Button checks covered offline, file sharing, photo requests, history setup, ringing, toggles and access to the full menu. The clipboard, photo, webcam and proximity panels ran with isolated inputs.
- **Android UI** — The Android SDK compiled the home and review fixtures. A local Robolectric 4.14.1 run with native graphics, SDK 34 and the packaged font rendered [light](docs/galaxy.png), [dark](docs/galaxy-dark.png), disconnected, incoming request, settings, enlarged text and Handoff review states. The host harness used an application context in place of the phone's system context. The checks exercised file and photo actions, all 17 switches being present, alert and reply dependencies, navigation and the full left-to-right URL. These are synthetic previews. The S25 remains on the previous build pending installation.

### Idle work

Each row counts a different operation. A virtual hour assumes stable routes, battery percentage and capabilities. The mobile scenarios are alternatives.

| Operation per hour | Build 11 | Build 12 | Evidence |
| --- | ---: | ---: | --- |
| Mobile supervisor timed checks during local sync | 120 | 0 | Simulated clock in `tests/mobile.sh` |
| Mobile supervisor timed checks during a stable direct session | 1,800 | 0 | Same test with a simulated child process |
| Healthy Bluetooth watchdog polls | 360 | 0 | Previous ten-second interval and blocked worker in `tests/ble-power.sh` |
| Recurring call notification scans | 60 | 0 | Virtual clock in `tests/status-events.sh` |
| Periodic status, finder, media and call frames | 240 | 0 | Same idle listener test |
| Combined Wi-Fi and Bluetooth ping exchanges | 1,200 | 400 | Six- and 18-second schedules on two local channels |

A loopback test with synthetic TLS identities measured 6.00 seconds between legacy pings and 18.00 seconds between negotiated pings. The production transport tests cover negotiation, unchanged legacy and mobile deadlines, route priority and reconnects. Bluetooth tests used fake Android services to check standby priority, promotion, duplex traffic, loss and recovery. The handset controller's actual connection interval was not measured.

These counts cannot establish a battery-life multiplier. Radio traffic, actual transfers, network changes, scans, calls and Android scheduling still consume energy. The short pre-update device sample measured CPU activity with USB attached. There is no post-update device sample or matched battery discharge test. To compare energy, use equal unplugged intervals on the same phone with matching route, signal, screen, charge range and traffic. Report each route separately.

## Earlier 2.0 builds on the paired Mac and Galaxy S25

- The Mac passed strict code signature verification and the installed icon matched the repository asset. macOS registered one Finder file service for **Send to Galaxy** and one folder service for **Take Photo with Galaxy**. The updated Mac connected to the older Android 1.7 helper with the new features unavailable.
- Before the Android update, the previous installation matched the backed-up APK, the signing certificate matched the update, and the phone’s public keys matched the original pairing. After installation, the 2.0 APK matched the local signed file byte for byte. The keys still matched. Android camera and photo permissions remained ungranted.
- The two 2.0 helpers reconnected over Wi-Fi. The Mac observed successful probes and support for photo requests, webcam preview, hotspot requests, dismissal, file transfers, replies and Handoff. Bluetooth hands-free reconnected, the notification listener was active, and Android reported the existing copy detection service bound. Smart Clipboard, call pause and proximity lock stayed off.
- Android resolved the Samsung Camera and Mobile Hotspot settings activities. The three share targets and three One UI shortcuts remained registered. The command, image and reply fixtures ran on the Galaxy with generated data. No personal messages or clipboard contents were used.

## Isolated checks

Run the [verification commands](README.md#rebuild-on-the-original-mac) on the build Mac. The host checks and both Go modules’ integrity, race and vet checks passed. The [cross-language test](tests/interop.sh) connected Swift and Java over local pipes through the Go frame validator. Under the Wi-Fi, Bluetooth and mobile settings, it returned files, handed off webpages, replied to and dismissed synthetic alerts, simulated a hotspot request and retrieved a generated photo from a thumbnail. It verified the JPEG bytes. Only the Wi-Fi case accepted a webcam request and acknowledged a decoded frame.

| Area | What the tests exercised |
| --- | --- |
| Finder, camera and gallery | Selected folder, duplicate filenames, substituted directories, invalid image types, expiring requests, one-use downloads, preview limits and route changes |
| Smart Clipboard | Isolated pasteboards, private data markers, text and images, origin, search, keyboard selection, local restore, age and count limits and sleep |
| Alerts | Replacement, replay, reconnect, protected actions, explicit dismissals, reply coexistence and exact frontmost app matching |
| Calls and proximity | Simulated media players, ownership of paused tracks, overlapping call indicators, manual playback changes, stable presence, loss, warning, user input and recovery |
| Hotspot | Sustained Wi-Fi loss, authenticated fallback, one offer, phone request expiry, invalidation and simulated settings confirmation |
| Webcam | Foreground and permission guards, rotation, frame acknowledgments, invalid frames, stopping on disconnect, named stream selection, stale video and rejection of unauthorized writers |

## Still to verify with a person

The checks did not click through Finder, take a real photo, read a personal gallery, register the live clipboard shortcut, dismiss a real alert, interrupt playback, place a call, lock the Mac, start a hotspot or stream a real camera. The new message flows were simulated over all three routes. Live 2.0 connection checks used Wi-Fi. The ordinary build provides a native webcam preview. No Apple signing identity was available to provision and activate the [optional system camera](camera-extension/README.md), so Meet and Zoom camera selection remain untested.

---

# Galaxy Link 1.7.1 for Mac

The Mac app passed signature verification. macOS registered one **Send to Galaxy** service for Finder file selections. The helper reconnected to the paired Galaxy with Universal Drop enabled. The Finder tests used an isolated selection pasteboard, a simulated confirmation and a second local receiver. Two files arrived in order with matching bytes. Cancellation, a changing connection, unsupported selections and oversized queues were rejected. The checks did not operate Finder’s right-click menu.

# Galaxy Link 1.7 verification

## On the paired devices

- The Galaxy S25 matched both stored public keys before the in-place update from 1.6 to 1.7. The installed APK matched the signed build byte for byte. The Mac app passed strict code signature verification. The new Mac helper reconnected to the older phone build with sharing unavailable, then both updated helpers negotiated all three features over Bluetooth. Notification access and copy detection were bound.
- Android resolved the three share targets for their expected content types. Single images retained **Send to Mac** alongside **Drop to Mac**. Android listed **Continue on Mac** for plain text shares. The three existing launcher shortcuts were enabled.
- A generated 13,140-byte text file traveled in both directions over Bluetooth. The Android source, Mac download and returned Android download all matched the same generated bytes. The Mac-to-phone check used an isolated drag event on the real menu bar target in a temporary Mac build. The regular signed Mac app was restored and reconnected afterward.
- The Mac received a synthetic HTTPS address from the Galaxy over Bluetooth and held it for review. The Galaxy also acknowledged a synthetic address submitted by the temporary Mac test build. Neither test navigated to a site.
- The Android reply tests ran on the Galaxy using the platform’s RemoteInput, Intent and Bundle classes with synthetic notifications and an inert PendingIntent. They verified the exact text, input key and free-form source. No real conversation was used.

## Isolated checks

The [setup guide](README.md#rebuild-on-the-original-mac) lists the commands. The interoperability test connected Swift and Java through the production Go frame validator using local pipes. It verified byte-for-byte file returns, webpage offers and acknowledgments both ways and a synthetic notification reply. The three cases used Wi-Fi, Bluetooth and mobile protocol settings. Separate tests covered invalid offsets, interrupted and corrupt transfers, duplicate filenames, temporary storage cleanup, document handling, drag-and-drop, unsafe addresses, expiry, replay, changed conversations, disabled controls and replacement connections. The Go race, module and vet checks passed for both modules.

## Limits

These checks do not establish delivery by a particular messaging app or exercise live notification typing. A physical Finder drag, browser Automation, opening received documents and new sharing features over real Wi-Fi and mobile links still need independent checks. Handoff transfers the address or a document copy. It does not sync editing state.

# Galaxy Link 1.6 verification

Tested with a Galaxy S25 and an Apple silicon Mac. The commands in the [setup guide](README.md#rebuild-on-the-original-mac) cover the repeatable checks.

## On the paired devices

- The signed Android package matched the local build. The Mac bundle passed code signature validation. The final helpers reconnected over Bluetooth Low Energy alongside a separate hands-free connection.
- A temporary phone build limited Find My Phone to one two-second cycle. Over Bluetooth the Mac received confirmation of both start and stop, with about 1.3 seconds between the ringing and stopped reports. Alarm, music and ring volume settings and Do Not Disturb were unchanged. No microphone measurement was made.
- A silent Android media session ran in a temporary test build. Only that session could receive test commands. Over the direct mobile route the Mac observed Play, Next, Previous and Pause with four acknowledgments and the corresponding player state changes. Real music playback was not used as a fixture.
- The installed builds exclude the temporary test player and test triggers. The standard finder duration is 30 seconds. Android exposes the share target and three One UI shortcuts. Notification access and copy detection are bound.

## Isolated checks

The Mac menu and Android tests cover supported commands, stale selections, duplicate requests, malformed messages, replay windows, missing permissions, ambiguous calls, disabled controls, privacy and call audio transitions. The Go modules passed race tests, module verification and vet. Clipboard and image tests use synthetic data and isolated pasteboards.

## Still unverified

A real carrier call is required to confirm incoming call handling, the microphone, speaker output, and switching audio in both directions. No call was placed or recorded. Specific music and dialer apps can expose different controls. The delivery tests do not establish coverage on every Wi-Fi network or carrier.
