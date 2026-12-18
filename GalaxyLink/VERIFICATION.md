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
