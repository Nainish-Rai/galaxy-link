<p align="center">
  <img src="GalaxyLink/brand/galaxy-link.png" width="144" height="144" alt="Galaxy Link logo">
</p>

<h1 align="center">Galaxy Link</h1>

<p align="center">One Galaxy, one Mac. Copy, share and pick up where you left off.</p>
<p align="center">
  <a href="GalaxyLink/README.md">Setup and controls</a> ·
  <a href="GalaxyLink/VERIFICATION.md">What’s been tested</a> ·
  <a href="GalaxyLink/camera-extension/README.md">Native webcam setup</a>
</p>

Galaxy Link pairs a Samsung Galaxy with a Mac menu bar helper. After the initial USB setup it switches automatically between **shared Wi-Fi → nearby Bluetooth → direct mobile data**. The first two work without internet. No Galaxy Link account or content relay is required.

## Quick actions

Click the menu bar icon to see the connected Galaxy, battery and route. Choose **Send files** or one of the quick actions. The gear opens settings. Right-click the icon or choose **All controls** for the full menu. On the Galaxy, open **Galaxy Link** to send a file, photo or clipboard item, review a request or change sync settings.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="GalaxyLink/docs/mac-dark.png">
    <img src="GalaxyLink/docs/mac.png" width="316" alt="Mac panel with Send files, Recent photos and quick actions">
  </picture>
  &nbsp;
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="GalaxyLink/docs/galaxy-dark.png">
    <img src="GalaxyLink/docs/galaxy.png" width="243" alt="Galaxy panel with a Mac connection, Send a file, quick actions and sync settings">
  </picture>
</p>

Both previews show sample connections. The Android helper waits for system events while idle and requests low-power Bluetooth standby on Wi-Fi. [Battery changes and test results](GalaxyLink/VERIFICATION.md#build-12)

## New in 2.0

| Feature | How to use it |
| --- | --- |
| **Continuity Camera** | Right-click one folder in Finder → **Services → Take Photo with Galaxy**. Confirm the shot on the phone and the photo lands in that folder. |
| **Recent Photos** | Open **Camera & Photos → Recent Photos…** and approve on the phone. Browse up to 12 thumbnails and save an original in `Downloads/Galaxy Link`. |
| **Smart Clipboard** | Turn on **Smart Clipboard → Keep Clipboard History**. Press **⌥V** to search recent Mac and Galaxy text and images. Press **Return** to copy locally, then **⌘V** to paste. |
| **Two-way notification dismissal** | Clear a phone alert to remove its Mac copy. For an eligible mirrored alert, choose **Dismiss on Galaxy** or use a Mac dismissal that sends a callback. |
| **Adaptive notifications** | Hide duplicate WhatsApp, Slack and Gmail alerts while the corresponding Mac app is in front. Choose a dedicated Gmail app in **Automations → Adaptive Notifications**. |
| **Automatic Audio Pause** | Under **Automations**, opt in to pause Music, TV, Spotify or supported browser media on incoming calls. Only playback paused by Galaxy Link is eligible to resume. |
| **Proximity Lock** | Opt in under **Automations** and allow Accessibility. Sustained loss of the paired Bluetooth connection starts a cancelable lock countdown. No automatic unlock. |
| **Instant Hotspot** | Choose **Galaxy Hotspot → Request Galaxy Hotspot** or accept an offer after Wi-Fi drops. Tap the request and enable Mobile Hotspot on the Galaxy, then join it on the Mac. |
| **Galaxy Webcam** | On shared Wi-Fi, choose **Camera & Photos → Start Galaxy Webcam…** and select a phone camera. The regular build includes a native preview. Meet and Zoom need the [separately signed and approved camera extension](GalaxyLink/camera-extension/README.md). |

The [2.0 guide](GalaxyLink/README.md#galaxy-link-20) explains permissions, timeouts and which features start enabled. The camera, photo library and hotspot stay under your control on the phone.

## Everyday controls

| Feature | What it does |
| --- | --- |
| **Clipboard sync** | Sync new eligible text in either direction. Copy a phone image or choose **Share → Send to Mac** in Gallery to paste the picture on the Mac. |
| **Universal Drop** | Right-click files in Finder → **Services → Send to Galaxy**, drag them onto the menu bar icon or choose **Share → Drop to Mac** on Android. Transfer original files up to 256 MiB each. |
| **Handoff** | Continue a webpage or send a copy of a document in either direction. Review it before opening. |
| **Notifications and replies** | Mirror eligible Galaxy alerts, hide previews and reply from macOS when the phone app offers a compatible reply action. |
| **Media controls** | Play, pause or skip tracks in the active Galaxy player from the Mac. |
| **Find My Phone** | Ring and vibrate the Galaxy for up to 30 seconds. Stop it from either device. |
| **Calls** | Answer, decline or end supported calls. A separate Bluetooth hands-free pairing lets you request the Mac microphone and speakers, then return audio to the phone. |
| **One UI shortcuts** | Hold the app icon for **Copy to Mac**, **Send photo** or **Mac status**. Add the **Copy to Mac** Quick Settings tile for quick access. |
| **Connection and battery** | Check the active route, phone charge and authenticated Bluetooth proximity. Control the fallback routes from **Connection**. |

## How the devices connect

The helpers pin each other’s certificates during pairing. Installing another copy of the app supplies neither device’s private key. Cellular discovery uses PeerJS and STUN, which can see connection metadata. The devices exchange content directly. When a direct path fails, sync pauses. Disable mobile fallback on both devices for local-only use. [Connection details and privacy](GalaxyLink/README.md#automatic-switching)

Run the [build scripts](GalaxyLink/README.md#rebuild-on-the-original-mac) from `GalaxyLink/`. This personal build targets Apple silicon and an ARM64 Samsung. Pairing files, signing keys, personalized binaries and device diagnostics stay outside version control.

[Android](GalaxyLink/android/) · [Mac](GalaxyLink/mac/) · [Transport](GalaxyLink/transport/) · [Direct P2P](GalaxyLink/direct/) · [Camera extension](GalaxyLink/camera-extension/) · [Tests](GalaxyLink/tests/) · [Logo source](GalaxyLink/brand/galaxy-link.svg)

## Blood version

[blood](GalaxyLink/blood/) is the same app rewritten in [Blood](https://blood-lang.org), wire compatible with the Swift and Java builds. To build it, install Blood 0.0.25, CMake, Ninja and Android NDK 29, then run `build-mac-blood.sh` and `build-phone-blood.sh` from `GalaxyLink/`. They write to `GalaxyLink/build` and install nothing. See the [design notes](GalaxyLink/blood/DESIGN.md).
