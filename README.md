<h1 align="center">Galaxy Link: Samsung Galaxy and Mac continuity, written in Blood 🩸</h1>

<p align="center">
  <b>Apple's ecosystem, but your phone is a Samsung.</b><br>
  Copy on your Galaxy and paste on your Mac. Reply to messages, send files and tabs, find your phone.<br>
  A 3.8 MB Mac app. Free and open source. No account, no tracking.
</p>

<p align="center">
  <a href="https://github.com/Nainish-Rai/galaxy-link/releases"><img src="https://img.shields.io/github/v/release/Nainish-Rai/galaxy-link?include_prereleases&label=download&color=0072de" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licence-Apache--2.0-3a7d44" alt="Apache 2.0 licence"></a>
  <a href="#written-in-blood"><img src="https://img.shields.io/badge/written%20in-Blood-c8102e" alt="Written in Blood"></a>
  <img src="https://img.shields.io/badge/macOS-15%2B%20Apple%20silicon-444" alt="macOS 15 or newer on Apple silicon">
  <img src="https://img.shields.io/badge/Android-11%2B-444" alt="Android 11 or newer">
</p>

<p align="center">
  <a href="#install">Install</a> ·
  <a href="#features">Features</a> ·
  <a href="#written-in-blood">Written in Blood</a> ·
  <a href="#questions">Questions</a> ·
  <a href="https://nainish-rai.github.io/galaxy-link/">Website</a> ·
  <a href="GalaxyLink/README.md">Full guide</a> ·
  <a href="https://github.com/Nainish-Rai/galaxy-link/releases/download/v2.0.0-beta.1/galaxy-link-launch.mp4">Launch film (1 min)</a>
</p>

<p align="center">
  <img src="docs/preview.webp" width="720" alt="Animated preview: copy a photo on a Galaxy phone and paste it on a Mac, send a browser tab, send a file">
</p>

**Galaxy Link is a free, open-source app that gives a Samsung Galaxy phone and a Mac the kind of continuity an iPhone and a Mac have. It is written mostly in [Blood](https://blood-lang.org), the programming language from Anomaly, the makers of OpenCode.** Copy on one device and paste on the other, answer messages from your Mac, send files and tabs both ways, and ring a lost phone. It works over Wi-Fi, switches to Bluetooth when there is no Wi-Fi, and can use mobile data when the devices are apart. You pair them once by scanning a QR code.

> [!NOTE]
> This is a **beta**. It is developed on a Galaxy S25 and one Mac. QR pairing is new and has so far been tested on an Android emulator, not on a range of phones. [Tell us how it goes on yours](https://github.com/Nainish-Rai/galaxy-link/issues/new/choose).

## Features

| | |
| --- | --- |
| <img src="docs/copy.jpg" alt="A photo copied on a Galaxy phone, pasted into a document on a Mac"> | <img src="docs/files.jpg" alt="A video file on its way from a Galaxy phone to a Mac"> |
| **Shared clipboard.** Copy text or a picture on the phone and paste it on the Mac. Text also goes the other way. | **Send files.** Up to 256 MB each, in both directions, from Finder or the Android share menu. |
| <img src="docs/reply.jpg" alt="Replying on a Mac to a message that arrived on a Galaxy phone"> | <img src="docs/code.jpg" alt="A login code from a phone message offered for typing on a Mac"> |
| **Notifications and replies.** See phone alerts on the Mac, answer them, and clear them on both. | **Login codes.** One click types the code from a message. Off until you turn it on. Android 15 and newer also need [one command over USB](GalaxyLink/README.md#login-codes). |
| <img src="docs/find.jpg" alt="Find my phone with a Ring button on a Mac"> | <img src="docs/bluetooth.jpg" alt="Galaxy Link switching to Bluetooth when Wi-Fi is off"> |
| **Find my phone.** Make it ring from the Mac. | **Works without Wi-Fi.** It switches to Bluetooth, or to mobile data, by itself. |

<sub>Pictures from the launch film. They illustrate each feature.</sub>

Also included:

- **Handoff:** send the tab you are reading to the other device, or a copy of a document.
- **Phone as camera:** take a photo with the phone and it lands in the Finder folder you chose.
- **Recent photos:** browse the phone's latest pictures after you approve it on the phone.
- **Clipboard history:** press **⌥V** to search what you copied in the last hour. Kept in memory only.
- **Calls:** answer on the Mac with its microphone and speakers, over Bluetooth.
- **Media and quick settings:** play, pause, skip, volume, Do Not Disturb and flashlight.
- **Auto lock:** the Mac locks when you walk away with your phone. It never unlocks by itself.
- **Deliveries and rides:** minutes left in the menu bar for apps such as Uber, Zomato, Swiggy and Blinkit.
- **Quick Share and AirDrop:** shortcuts for large files, on phones where Quick Share supports Apple devices.
- **Webcam preview and hotspot requests.** Using the phone as a camera in Zoom or Meet needs [a separately signed extension](GalaxyLink/camera-extension/README.md).

The [full guide](GalaxyLink/README.md) explains every feature, its limits and its permissions.

## Screenshots

<p align="center"><img src="docs/screens-dark.png" width="860" alt="Galaxy Link on a Galaxy phone, its menu bar panel on a Mac, and its Mac settings, in dark mode"></p>
<p align="center"><img src="docs/panel-and-clipboard.png" width="640" alt="Galaxy Link Mac panel with a delivery countdown, next to the clipboard history window, in light mode"></p>

<sub>Drawn by the real interface with sample data.</sub>

## Written in Blood

Galaxy Link started as Swift, Java and Go. Then it was rewritten in Blood, and it lost weight while gaining features:

| Mac app | Swift and Go | Blood |
| --- | ---: | ---: |
| Size on disk | 20 MB | **3.8 MB** |
| Zipped download | 9.2 MB | **1.7 MB** |
| Programs inside | 3 | **2** |
| QR pairing, login codes, deliveries, quick settings | No | **Yes** |

<sub>Measured on 29 December 2026 with both versions built from this repo. Much of the saving comes from no longer shipping two Go programs. We compared size, not speed.</sub>

One Blood codebase runs on both sides. The Mac and the phone share the same pairing protocol file, so they can't disagree about it.

```mermaid
flowchart LR
  subgraph phone["Samsung Galaxy"]
    java["Java<br/>Android screens and services"] <--> core["Blood library<br/>rules, protocol, pairing"]
  end
  subgraph mac["Mac"]
    app["Blood menu bar app<br/>AppKit, clipboard, notifications"]
  end
  core <== "TLS 1.3 over Wi-Fi, Bluetooth or mobile data" ==> app
```

**Is it all Blood? No, about 74%.** The current apps are roughly 24,000 lines of Blood, 7,200 of Java and 1,300 of C, without tests. Android needs Java for its screens and services, and Apple's networking needs a little C. GitHub's language bar doesn't know Blood yet, so it only shows the rest.

Worth reading if you write Blood:

- [`wire/pairing.blood`](GalaxyLink/blood/wire/pairing.blood): a QR pairing protocol in about 200 lines, shared by both apps.
- [`ns/`](GalaxyLink/blood/ns/) and [`lime/`](GalaxyLink/blood/lime/): a native AppKit interface from Blood, without Swift.
- [`phone/`](GalaxyLink/blood/phone/): Blood as an Android library behind thin Java.
- [`DESIGN.md`](GalaxyLink/blood/DESIGN.md): how it fits together, and what we learned.

## Install

You need a **Mac with Apple silicon on macOS 15 or newer** and a **Samsung Galaxy with Android 11 or newer**. Replies and the mobile data connection need Android 12.

### 1. On the Mac

Paste this into Terminal:

```sh
curl -fsSL https://raw.githubusercontent.com/Nainish-Rai/galaxy-link/main/install.sh | bash
```

It checks the app's signature, puts Galaxy Link in your home Applications folder and opens it at login. It asks for no password. [Read the script](install.sh) first if you like.

<details>
<summary>Prefer a disk image?</summary>

1. Download the `.dmg` from [Releases](https://github.com/Nainish-Rai/galaxy-link/releases) and drag Galaxy Link to Applications.
2. Open it once. macOS says it can't check the app, because Galaxy Link is not notarized by Apple.
3. Go to **System Settings → Privacy & Security**, scroll down and click **Open Anyway**.

To open it at login, add it in **System Settings → General → Login Items**.
</details>

### 2. On the phone

1. Download the `.apk` from [Releases](https://github.com/Nainish-Rai/galaxy-link/releases) in the phone's browser and open it. Allow the browser to install apps when Android asks.
2. If Samsung's **Auto Blocker** stops it, turn that off in **Settings → Security and privacy**, install, and turn it on again.
3. If Google says **App blocked to protect your device**, see [Play Protect blocks the app](#play-protect-blocks-the-app).

### 3. Pair them

<p align="center"><img src="docs/pairing.png" width="760" alt="Pairing on the Mac: a QR code, six digits to compare, and the confirmation"></p>

1. Put both on the same Wi-Fi. The Mac shows a QR code the first time you open Galaxy Link.
2. On the phone, open Galaxy Link, tap **Pair with your Mac** and scan the code.
3. Check that both show the same six digits, then click **Pair** on the Mac.
4. On the phone, allow notification access when asked. That is what keeps the connection running.

## Privacy and security

- **Direct.** Your clipboard, messages and files go from one device to the other. Galaxy Link has no server, account, analytics or ads.
- **Encrypted.** Every route uses TLS 1.3. Each device accepts only the certificate it saved while pairing.
- **Pairing is checked by you.** A QR code works once, for two minutes, and nothing is paired until you compare the digits and click.
- **Mobile data has one exception.** To find each other over the internet, the devices use the public services PeerJS and Google STUN. Those can see that a connection is made and from which addresses, not what you send. Turn off mobile data on both devices to avoid them.
- **Known limits.** Blood is young, and its cryptography has not been audited. Galaxy Link uses it to check pairing and to set up mobile data; the TLS connections use Apple's, Android's and Mbed TLS's code. The Mac app is not notarized or sandboxed, and its key is a file only your user account can read. No outside security review has been done yet.

[SECURITY.md](SECURITY.md) has the details and how to report a problem.

## Questions

### Can I get Apple's ecosystem features with a Samsung phone?

Many of them. Galaxy Link brings a shared clipboard, tab Handoff, notifications with replies, calls on the Mac, phone-as-camera and Find My Phone to a Galaxy and a Mac. It can't bring iMessage, FaceTime or iPhone Mirroring.

### Does Samsung have Phone Link or Link to Windows for Mac?

No. Link to Windows connects Galaxy phones to Windows PCs. Galaxy Link is an independent app that offers similar features on a Mac.

### How do I copy and paste between a Samsung phone and a Mac?

Install Galaxy Link on both and pair them. Text you copy on the Mac can be pasted on the phone. From the phone, tap **Copy to Mac** in Quick Settings after copying, or turn on copy detection to send it automatically. Android stops apps from reading the clipboard in the background, so one of those two is needed.

### Can I use AirDrop between a Samsung phone and a Mac?

On Galaxy phones where Quick Share supports Apple devices, yes, and Galaxy Link has a shortcut for it. On other phones, use Galaxy Link's own file transfer, up to 256 MB per file.

### Does it work without Wi-Fi?

Yes, after pairing. It uses Bluetooth when the devices are near each other, and mobile data when they are apart. Pairing itself needs both on the same Wi-Fi. Large files are much faster over Wi-Fi.

### Does it work with Pixel, OnePlus or other Android phones?

It might, but nobody has tested it. Galaxy Link is made for Samsung Galaxy phones. [KDE Connect](https://kdeconnect.kde.org) supports Android phones of any brand, with Linux, Windows and macOS.

### How does it compare with KDE Connect, NectarLink, TwinDesk, AirSync and Droppy?

See the [comparison of apps that connect Android to a Mac](https://nainish-rai.github.io/galaxy-link/android-mac-apps.html). It says when to choose the others.

### Does it mirror the phone's screen or send SMS from the Mac?

No screen mirroring. You can reply to a message that arrives as a notification, but you can't start a new conversation from the Mac.

### Play Protect blocks the app

In many countries, India included, Google Play Protect blocks any app downloaded in a browser that can ask for notification or accessibility access. Galaxy Link asks for notification access to show your phone's alerts on the Mac, and for accessibility only if you turn on copy detection. [Google explains the rule here](https://developers.google.com/android/play-protect/warning-dev-guidance).

The rule covers browsers, messaging apps and file managers, so install it from the Mac over USB instead. This keeps Play Protect on:

1. On the phone, turn on **USB debugging** in Developer options and connect the cable.
2. On the Mac, with [Homebrew](https://brew.sh), run:

```sh
brew install --cask android-platform-tools
curl -fLO https://github.com/Nainish-Rai/galaxy-link/releases/download/v2.0.0-beta.1/GalaxyLink-2.0.0-beta.1-android.apk
adb install GalaxyLink-2.0.0-beta.1-android.apk
```

3. Turn USB debugging off again.

Without a cable, you can pause **Scan apps with Play Protect** in **Play Store → your profile → Play Protect → Settings** while you install, then turn it back on. Do that only if you trust the file: its checksum is in `SHA256SUMS` on the release page.

### Why can't I turn on notification access?

Android limits apps that don't come from a store. Open **Settings → Apps → Galaxy Link**, tap **⋮** in the corner and choose **Allow restricted settings**. Then try again.

### Why does macOS say it can't check the app?

Apple charges a yearly fee to notarize apps, and this is a free project. The app is signed with the project's own certificate, and the installer refuses a copy signed by anyone else.

### What is Blood?

[Blood](https://blood-lang.org) is a memory-safe programming language without a garbage collector, made by Anomaly and released in December 2026. Its makers call it early pre-alpha. Galaxy Link pins version 0.0.25.

### Can you build Mac and Android apps in Blood?

Yes, and Galaxy Link is a working example of both. On the Mac, Blood calls AppKit directly. On Android, Blood compiles to a native library, and a thin layer of Java connects it to the system.

### Is it free?

Yes. There is no paid version. The code is under the Apache 2.0 licence.

### How do I update or remove it?

Run the install command again to update the Mac app. To remove it, run the command below and uninstall Galaxy Link on the phone.

```sh
curl -fsSL https://raw.githubusercontent.com/Nainish-Rai/galaxy-link/main/install.sh | bash -s -- --uninstall
```

## Build it yourself

You need Blood 0.0.25, CMake, Ninja, OpenJDK 17, Android SDK 34 and Android NDK 29.

```sh
cd GalaxyLink
bash build-mac-blood.sh     # build/blood-mac/Galaxy Link.app
bash build-phone-blood.sh   # build/blood-phone/GalaxyLink.apk
```

[How the code is organized](GalaxyLink/blood/DESIGN.md) · [What has been tested](GalaxyLink/VERIFICATION.md) · [Contributing](CONTRIBUTING.md) · [Changes](CHANGELOG.md)

## Help it spread

If Galaxy Link saves you a trip to the Apple Store, [star it](https://github.com/Nainish-Rai/galaxy-link) so that other Galaxy and Mac owners find it. Then [tell us which phone you use](https://github.com/Nainish-Rai/galaxy-link/issues/new/choose). A report that it works helps as much as a bug.

## Licence

[Apache 2.0](LICENSE). Other people's code is listed in [THIRD_PARTY.md](GalaxyLink/THIRD_PARTY.md).

Galaxy Link is an independent project. It is not affiliated with, or endorsed by, Samsung or Apple. Samsung and Galaxy are trademarks of Samsung Electronics. Mac, macOS, AirDrop and Handoff are trademarks of Apple Inc.
