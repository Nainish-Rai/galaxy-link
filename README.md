# Galaxy Link

A personal Android and macOS companion for a Samsung Galaxy and a Mac. The Mac menu bar helper and the Android background service connect directly. After a one-time USB setup, they prefer shared Wi-Fi, then nearby Bluetooth, then direct mobile data.

- Sync new clipboard text in both directions, send pictures to the Mac clipboard, and forward selected phone alerts.
- Use **Share → Send to Mac** in Gallery or the One UI shortcuts on the Galaxy Link icon.
- In Finder, right-click files and choose **Services → Send to Galaxy**, or drag them onto the Mac menu bar icon. On the phone choose **Share → Drop to Mac** to transfer originals.
- Reply to supported phone notifications on the Mac and continue a webpage or document on either device.
- Control the active phone player and ring a misplaced phone from the Mac.
- Manage calls and choose Mac or phone audio with a separately paired Bluetooth hands-free connection.

[Setup, controls, and privacy](GalaxyLink/README.md) · [Verification and limits](GalaxyLink/VERIFICATION.md)

## Project layout

| Directory | Contents |
| --- | --- |
| [android](GalaxyLink/android/) | Android services, settings, share target, and shortcuts |
| [mac](GalaxyLink/mac/) | Swift menu bar app, Bluetooth, clipboard, and call controls |
| [transport](GalaxyLink/transport/) | Pinned TLS transport and connection switching |
| [direct](GalaxyLink/direct/) | Peer discovery and direct WebRTC data channel |
| [tests](GalaxyLink/tests/) | Synthetic and device checks |

Run the build scripts from `GalaxyLink/`. The setup targets Apple silicon and an ARM64 Samsung. Local signing material, pairing files, personalized builds, and device diagnostics stay outside version control. A checkout alone cannot impersonate either device or sign an update for an existing installation.
