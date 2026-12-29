# Galaxy Link guide

How every feature works, its limits and its permissions. To install, see the [front page](../README.md#install).

Galaxy Link connects one Samsung phone to one Mac over shared Wi-Fi, Bluetooth Low Energy or a direct mobile data connection. No account, cloud relay, screen mirroring or wireless debugging is needed. The Mac runs a menu bar helper at login. Android binds the notification listener in the background.

## Pair your phone and Mac

The same apps work for everyone. No cable, command or account is needed to pair.

1. Join both devices to the same Wi-Fi and open Galaxy Link on the Mac. The first time, a window shows a QR code. Later, choose **Connection → Pair a New Phone…** in the Mac menu.
2. On the phone, open Galaxy Link, tap **Pair with your Mac**, allow the camera and point it at the code.
3. Check that both screens show the same six digits, then click **Pair** on the Mac. If the digits differ, click **Don’t Pair**. Someone else may have scanned your code.

A code works once and for two minutes. Pairing a new phone replaces the old one. Networks that keep devices apart, such as guest or hotel Wi-Fi, can stop pairing.

## Galaxy Link 2.0

Update both helpers to unlock the new phone actions. Open the Galaxy Link icon in the Mac menu bar to find them. On Android, **Allow Galaxy Link notifications** lets you tap a request without first opening the helper. If notifications are off, open Galaxy Link on the phone and use its pending request button. A request alone never starts the camera, shares library images or turns on tethering.

### Home and settings

On the Mac, click the menu bar icon to see the current connection. The main action changes when a call, transfer, ring or pending request needs attention. Click the gear to change sync, fallback routes or automations. Right-click the icon or choose **All controls** to use the full menus named below. Dragging a file onto the menu bar icon still starts Universal Drop.

On the Galaxy, **Send a file** opens the system picker. **Send clipboard**, **Send a photo** and **Continue a document** are separate actions. Incoming requests appear above the Mac connection. Use the gear to manage access, sharing, notifications and calls.

The native panels use [Lime](https://design.how/systems/lime) for spacing, type and controls. The palette uses [Samsung One UI](https://developer.samsung.com/one-ui/color/system.html) contained buttons and switches, [Apple system colors](https://developer.apple.com/design/human-interface-guidelines/color) and native macOS semantic colors. The icon combines One UI blue with Apple cyan and white. Both builds include [Hanken Grotesk](https://github.com/google/fonts/tree/main/ofl/hankengrotesk) with its [Open Font License](brand/HankenGrotesk-OFL.txt).

### Battery use

The Galaxy waits for Android to report network, Bluetooth and battery changes. When a local route works, mobile fallback unregisters its network listener. When Wi-Fi is carrying the traffic, the phone asks Android to use low-power Bluetooth standby. Bluetooth returns to balanced priority on promotion. Android and the controller decide which request to honor. Connection failures, missing callbacks and pairing errors still use bounded retries.

With build 12 on both devices, the helpers align Wi-Fi and Bluetooth heartbeats every 18 seconds. Older helpers keep the six-second interval. Wi-Fi loss and Bluetooth disconnection callbacks still trigger immediate recovery. A silent failure can take longer to detect, up to 30 seconds on the Mac or 34 seconds on the Galaxy after the last heartbeat. A heartbeat never delays a user action. Direct cellular traffic keeps its existing connection checks. See [measured limits](VERIFICATION.md#build-12).

### Continuity Camera

1. In Finder, right-click a single destination folder and choose **Services → Take Photo with Galaxy**. Confirm the destination. macOS may ask for folder access. To save in **Downloads/Galaxy Link** instead, use **Camera & Photos → Take Photo with Galaxy** in the Mac menu.
2. Unlock the Galaxy and tap the notification or **Review photo request** within three minutes. Tap **Open camera**, allow camera access if requested, take the shot and confirm it.
3. Use **Show in Finder** to see the saved photo. If the device disconnects or you cancel, start a fresh request.

Keep **Universal Drop** and **Camera and recent photos** enabled on the phone. The camera writes to a temporary file for that request. Like other original files, a photo may contain location and camera metadata. To paste an image without the original file metadata, use [Send to Mac](#send-a-photo-from-samsung-gallery).

### Recent Photos

Choose **Camera & Photos → Recent Photos…**. On the unlocked Galaxy, review the request and tap **Share photos**. For limited access, choose selected images in the Android permission prompt. Use **Change selected photos** to revise that set on a supported phone.

The Mac receives up to 12 thumbnails. Choose one and click **Save Original** to transfer the file to **Downloads/Galaxy Link**. Keep the phone unlocked for the transfer. Each selection can be downloaded once per approval. Thumbnails expire after five minutes or a connection change. **Refresh** asks the phone for fresh approval. Saved files remain on the Mac.

### Smart Clipboard

Choose **Smart Clipboard → Keep Clipboard History** to opt in. Use **⌥V** or **Browse Clipboard…** to search by text or device, then use the arrow keys and **Return** or click **Copy**. Paste with **⌘V** in the destination app. Restoring an item updates the Mac clipboard locally without sending it back to the phone. If another app owns the shortcut, use the menu.

History starts with the next eligible copy. It includes Mac text and images and items received from Galaxy Link. It does not import the phone keyboard’s history. Up to 30 entries and 64 MiB stay in memory for at most an hour. Use **Clear History** at any time. Turning history off, quitting, switching users or sleeping clears the list. Local history and **Sync Clipboard** are separate settings. Secret filters can miss sensitive text, and images are not scanned for secrets.

### Two-way dismissal and adaptive notifications

**Dismiss alerts from Mac** starts enabled on the Galaxy. Removing a phone alert clears its mirrored Mac copy while connected. To clear a supported alert from the Mac, choose **Dismiss on Galaxy**. Closing the notification also works when macOS reports an explicit dismissal. Letting a banner time out has no effect. Only clearable, current alerts with a matching action qualify. Actions expire within 24 hours. A replaced alert needs its own action.

**Automations → Adaptive Notifications** starts enabled for WhatsApp, Slack and Gmail. A matching foreground Mac app suppresses the mirrored copy and leaves the original on the Galaxy. Turn each switch on or off independently. Use **Choose Gmail App…** for a dedicated mail client or installed Gmail web app. This matches the entire frontmost app across accounts. Galaxy Link does not inspect tabs, conversations or inboxes to decide whether to hide an alert.

### Automatic Audio Pause

Turn on **Automations → Automatic Audio Pause → Pause During Incoming Calls**. Start Music, TV or Spotify and choose **Allow Open Players…** to authorize automation of those apps. Galaxy Link pauses supported playback on a detected incoming call. It attempts to resume only media it paused when the call ends. A changed track, manual playback change or lost call signal can prevent resumption.

**Include Browser Media** is a separate opt-in for the active tab in the front window of Safari, Chrome, Edge or Brave. The browser must allow JavaScript from Apple Events. That browser permission also permits scripts from other authorized automation clients. Leave it off if you prefer native player controls only. Some embedded or protected players cannot be controlled.

### Proximity Lock

Turn on **Automations → Proximity Lock**. Leave Bluetooth fallback enabled. After 10 seconds of authenticated Bluetooth proximity, the Mac watches for the phone leaving. While nobody uses the Mac, it asks the phone for its Bluetooth signal every three seconds. A signal beyond the limit for about 20 seconds, or a link that is gone for 20 seconds, shows a 20-second warning. Using the Mac before the warning only delays it. During the warning, click **Keep Mac Unlocked**, use the Mac or bring the phone back to cancel. After a cancel, the phone has to come back before leaving counts again.

Choose 2, 3, 5, 8, 10 or 15 meters under **Lock Distance**. It starts at 5. Bluetooth cannot measure distance: walls, pockets and the room all change the signal, so each choice is an estimate. To correct it for your own room, put the phone at the chosen distance and click **Calibrate**. The correction applies to every distance.

To lock at once, choose **Automations → Lock Mac Now** or tap **Lock Mac** in the phone helper. The phone’s request travels over the paired connection, works once and expires after 20 seconds.

This locks the screen the way the Apple menu does, checks that it worked and tries the keyboard shortcut if it did not. The shortcut needs macOS Accessibility access. Galaxy Link never unlocks the computer. `lockLog` in the status file lists the last changes, for finding out why the Mac did or did not lock. Signal loss or turning off Bluetooth on the phone can look like walking away. Wi-Fi and mobile data alone cannot arm it. Keep your usual macOS lock and password settings.

### Deliveries and rides

When a ride from Uber, Ola, Rapido, Namma Yatri, inDrive or BluSmart or an order from Zomato, Swiggy, Instamart, Blinkit, Zepto, bigbasket, bbnow, Domino’s, EatSure, EatClub, JioMart, Toing or Uber Eats is on its way, the Mac shows the minutes left beside the menu bar icon. The panel and the full menu list every order. A notification appears once when an order is about five minutes away, when a ride is about two minutes away and when it is at the pickup point.

The phone reads the notifications these apps already show, so their order notifications must be on and Galaxy Link needs notification access. It sends the app’s name, the stage and the arrival time. What you ordered, where you go, the driver, the plate and the ride PIN stay on the phone. Turn it off with **Deliveries and rides on Mac** in the phone helper’s settings. The apps can change their wording at any time, and an order whose notification has no time shows its stage only. The countdown keeps running if the phone disconnects, but cannot learn about delays until it returns.

### Login codes

Turn on **Login codes on Mac** in the phone helper’s settings. It starts off. When a new message contains a login code, the Mac shows it for two minutes. Click **Type Code** to enter it into the field you clicked last, or **Copy Code**. Typing needs Accessibility access and never presses Return. A copied code leaves the clipboard after a minute, and stays out of clipboard history and sync. Only the code and its sender leave the phone, over the paired connection. The code is never written to disk.

Since Android 15 the system hides codes from ordinary notification listeners, to stop malicious apps from stealing them. Lift that for this one app with the phone connected over USB:

```sh
adb shell appops set local.galaxylink RECEIVE_SENSITIVE_NOTIFICATIONS allow
```

Set it back with `default` instead of `allow`. Reinstalling the phone helper also resets it.

### Quick settings

Rest the pointer on **Quick settings** in the Mac panel, or use **Phone Quick Settings** in the menu, to change Do Not Disturb, the sound mode, media volume and the flashlight. Do Not Disturb and silent mode need **Allow Do Not Disturb control** in the phone helper. Turn the feature off with **Quick settings** there. Each request works once and expires after ten seconds.

### Instant Hotspot

Open **Galaxy Hotspot → Request Galaxy Hotspot**. The Galaxy shows a 90-second request. Tap it or **Open Mobile Hotspot settings** in the phone helper. Switch on Mobile Hotspot yourself, then select it in the Mac Wi-Fi menu. An acknowledgment confirms that settings opened. Connection and internet access still depend on your Samsung and carrier settings. Mobile data charges may apply.

**Offer Hotspot When Wi-Fi Drops** starts on. With phone alerts and Mac notifications enabled, the Mac can offer the action once after an eight-second Wi-Fi interruption if an authenticated fallback is available within two minutes. Leave **Hotspot requests from Mac** enabled on the Galaxy. Bluetooth works for the request even if the Mac has lost internet access.

### Galaxy Webcam

Connect both devices to the same Wi-Fi network. Keep **Galaxy Webcam** enabled on the phone. Choose **Camera & Photos → Start Galaxy Webcam…** on the Mac, then tap the request or **Review webcam request** on the Galaxy within one minute. Choose the front or rear camera. If Android asks for permission, allow camera access and choose the camera again. Keep that screen open and the phone unlocked.

The native preview uses video only, up to 640 × 480 or its portrait equivalent, at up to 12.5 frames per second. A phone lock, loss of foreground focus, connection change or **Stop** ends the stream. It never falls back to cellular or Bluetooth. The regular locally signed build is preview-only. Meet, Zoom and other system camera clients require the [optional signed and approved native camera extension](camera-extension/README.md).

## Automatic switching

The helpers automatically prefer shared Wi-Fi, then Bluetooth, then direct mobile data. They switch back as soon as a higher-priority connection authenticates. You can check the active route on either device.

### Mobile data

Leave **Connection → Mobile Data Fallback** enabled on the Mac and **Mobile data fallback** on the Galaxy to use cellular when local connections are unavailable. The Mac must be awake and online. The phone must have working cellular data as its default internet connection. Galaxy Link does not bypass a phone VPN or force cellular data while another Wi-Fi network is the default. Carrier data and roaming charges may apply.

When the Mac menu shows **Mobile data · Direct**, the devices have connected without a relay. This does not indicate physical proximity. Connection setup can take several seconds. If the carrier, firewall or router blocks a direct connection, sync pauses and retries automatically. The helpers do not queue missed events. To stop cellular sync, turn off mobile fallback on either device. To stop both devices from contacting public discovery services, turn it off on both.

### Bluetooth and proximity

Leave **Connection → Bluetooth Fallback** on in the Mac menu and **Bluetooth fallback** on in the phone helper. Allow Bluetooth access on macOS and **Nearby devices** on Android. Bluetooth works without internet or a shared Wi-Fi network. The phone looks for Galaxy Link’s service and only trusts the paired Mac. The Mac prefers the private Wi-Fi connection and keeps Bluetooth ready for fallback. When Wi-Fi reconnects and authenticates, it takes over automatically.

The Mac menu shows **Galaxy nearby** and the phone shows **Mac nearby** when the paired Bluetooth session is authenticated. Nearby indicates Bluetooth reachability and cannot measure distance. It can take a few seconds to clear after signal loss. No location service is used. Turning off Bluetooth fallback on either helper leaves Wi-Fi sync available.

When Wi-Fi is active and the phone is nearby, choose **Connection → Test Bluetooth for 20 Seconds** in the Mac menu. This closes only Galaxy Link’s Wi-Fi route. Use **Resume Wi-Fi** to end the test early. The phone can take up to another retry interval to reconnect. Traffic stays on Bluetooth during retries. The test never changes system Wi-Fi or the clipboard.

## One UI shortcuts

Touch and hold the **Galaxy Link** icon on the Home screen or in Apps. These three actions are part of the Android helper. They require no additional Samsung modules.

- **Copy to Mac** sends the text or image currently on your unlocked phone’s clipboard through the normal filters.
- **Send photo** opens the system picker for one picture. Confirm the preview with **Send**, then paste on the Mac. The phone clipboard is unchanged.
- **Mac status** briefly shows the current connection without reading the clipboard.

Tap the icon normally to open all settings. These shortcuts leave the Side button, gestures and Home screen layout unchanged.

## Everyday use

- On the Mac, open the Galaxy Link icon in the menu bar for connection status, battery, sync toggles and **Test Connection**. After quitting, open **Galaxy Link** in your home Applications folder to start it again.
- On the Samsung, open **Galaxy Link** to pause the connection or disable clipboard sync, alerts or previews. Notification access allows Android to keep the connection running. Only new eligible alerts are forwarded. Dismissing an alert on the phone asks the Mac to clear the matching copy.
- Copy plain text on your Mac, then paste on your phone. Existing clipboard contents are skipped when connecting. Only changes made while connected are eligible.
- For automatic sending from the phone, enable **Settings → Accessibility → Installed apps → Galaxy Link copy detection**. It watches for common English copy actions and briefly opens a visible window for clipboard access. This can miss custom copy actions or other languages. It requests neither gesture control nor the screen hierarchy. If Samsung leaves the switch on but the helper shows “Set up copy detection” after an update, switch it off and on once.
- For a reliable manual send, add **Copy to Mac** through the edit button in the phone’s Quick Settings panel, or use **Send copied text or image now** in Galaxy Link. This also works without enabling the optional accessibility service.
- If sync stops, check Bluetooth and Nearby devices access, or connect the devices to the same private IPv4 subnet with local communication allowed. Check Galaxy Link’s local network and notification permissions on the Mac and notification access on Android. Samsung battery restrictions or deep sleep may interrupt the background connection. The helper retries automatically when connectivity returns.

## Sharing between devices

Update both helpers. The phone’s **Sharing** section has separate switches for **Universal Drop**, **Handoff** and **Reply from Mac**. They start enabled. Both devices must be connected to send. An older peer can still use the earlier sync features.

### Universal Drop

- **Mac to Galaxy** — Select up to 32 regular files in Finder, right-click and choose **Services → Send to Galaxy**. Review the paths and connection, then click **Send**. The Finder action comes with Mac helper 1.7.1 and works with Android helper 1.7. You can also drag files onto the Galaxy Link icon in the menu bar or use **Send Files to Galaxy…**.
- **Galaxy to Mac** — Choose **Share → Drop to Mac** for one file and confirm, or tap **Send a file to Mac** in Galaxy Link. In Gallery, **Drop to Mac** sends the original file with metadata. **Send to Mac** puts a re-encoded photo on the Mac clipboard.
- **Receiving** — Each device saves files in **Downloads/Galaxy Link**. Allow Downloads access on the Mac if prompted. Choose **Show in Finder** or **View received file** to locate the last arrival. You can also browse Downloads directly. Transfers leave both clipboards alone.

Files can be up to 256 MiB each. Use Wi-Fi for large files. Bluetooth is slower and mobile transfers count toward your data plan. The receiver checks the length and SHA-256 digest before publishing a file and preserves existing files of the same name. You can cancel from either helper. A route change interrupts active transfers and clears the queue. Check Downloads before resending if the final confirmation was lost.

### Quick Share and AirDrop

For large files when the devices are close but not on the same Wi-Fi, use the systems' own transfer. It needs Wi-Fi and Bluetooth on both devices, and a Galaxy whose Quick Share supports Apple devices.

- **Galaxy to Mac** — Tap **Send with Quick Share** on the home screen and choose files, or tap it in **Drop to Mac**. Choose your Mac in Quick Share. Set AirDrop on the Mac to **Everyone** first.
- **Mac to Galaxy** — Choose **Send with AirDrop** in the panel or menu, choose files and pick your Galaxy. Turn on **Share with Apple devices** in the phone's Quick Share settings first.

Galaxy Link only opens these with your files loaded. It cannot pick the device, follow progress or verify the result, and its 256 MiB limit does not apply.

### Notification replies

Enable **Show Phone Notifications** on the Mac and **Phone alerts on Mac**, **Show alert previews** and **Reply from Mac** on the Galaxy. For a supported new message, expand the Mac notification, choose **Reply**, type your response and press **Send**. The phone app handles delivery. A confirmation means Android accepted the reply action. Check the conversation on your phone if delivery is unclear. Galaxy Link never retries a reply automatically.

Replies require Android 12 or later and one unambiguous, free-form reply action from the posting app. Hidden previews, protected actions and unsupported apps have no reply option. Each action is single-use and expires after ten minutes or if the phone notification changes or disappears. After a connection change the phone rechecks the original notification before renewing the action. The helpers keep the reply identifiers in memory and omit message contents from diagnostics.

### Handoff

- **Galaxy to Mac** — Share one HTTP or HTTPS page from your browser using **Continue on Mac**. It opens in the default browser on the Mac. If **Web Handoff → Open Galaxy Pages Automatically** is off, click the notice or **Open Webpage from Galaxy** in the menu.
- **Mac to Galaxy** — Rest the pointer on **Handoff** in the panel, choose **Web Handoff** in the menu or drag a link onto the menu bar icon. Send the current tab from a running Safari, Chrome, Brave or Microsoft Edge window, or choose **Enter Web Address…**. macOS may request Automation access for the selected browser. On an unlocked phone it opens in the default browser. Android needs **Allow opening in the background** in the phone helper’s Sharing settings for that. Otherwise, or while the phone is locked, tap the notice.
- **Documents** — Choose **Handoff Document…** on the Mac or **Continue a document on Mac** on the Galaxy. This sends a copy through Universal Drop. Choose **Open Document** or **Review document from Mac** for supported files. Other files are available in Downloads. Edits and cursor positions stay local.

Each helper holds one pending webpage in memory for five minutes. Choosing a page sends it at once, including any private query parameters in its address. A confirmed transfer means the page arrived. Only complete HTTP or HTTPS addresses from the paired device can open, and automatic opening can be turned off on either side. Handoff never polls your browser, or copies your history, cookies or login session. Webpages can travel offline over Bluetooth, though loading one may require internet access.

## Control your Galaxy from the Mac

Open the Galaxy Link icon in the Mac menu bar. On the Galaxy, open **Galaxy Link → Control from Mac** to turn individual features on or off. The controls start enabled on the paired data link. Android notification access is required for media and dialer support.

### Media controls

Open a player on your phone. Galaxy Link chooses a playing session first, then a buffering or paused session. Only the commands the player offers appear, including Previous, Play or Pause, and Next. Audio stays on the phone. Turn off **Show alert previews** on the Galaxy to hide the track and artist on the Mac.

### Find My Phone

Choose **Find My Phone** to play an alarm chime and vibrate for up to 30 seconds. Choose **Stop Ringing** on the Mac, **Stop ringing** on the phone, or tap the stop notification if allowed. Galaxy Link leaves the alarm volume and Do Not Disturb settings unchanged. A muted alarm can leave only vibration. During calls or when interruption settings block the alarm, the Mac reports that ringing is unavailable. No location history is collected.

### Calls and audio

1. Turn on Bluetooth on both devices. With the data link connected, tap **Pair Mac for Bluetooth calls** in Galaxy Link on the phone if they are unpaired. Confirm matching codes on both devices. No contact sharing is needed.
2. On the Mac choose **Bluetooth Calls → Choose Paired Phone** once. Select your Galaxy, and allow calls in Android Bluetooth settings if asked. The Mac remembers that choice for the next launch and when the paired Galaxy comes back nearby.
3. On an incoming call, open **Incoming Call → Answer on Mac** and allow microphone access. Choose **Answer on Phone** if you want the phone to carry the audio. During a call, use **Call in Progress → Use Mac Microphone and Speakers** or **Return Audio to Phone**. Decline and End require confirmation. Check sound at both ends on the first call.
4. Choose **Bluetooth Calls → Disconnect** to stop hands-free access and automatic reconnection. **Forget Phone for Calls** also removes the saved selection. System Bluetooth pairing remains until you remove it in device settings.

Bluetooth hands-free uses the OS pairing independently of the Galaxy Link data channel. The Galaxy Link sync and call switches affect data controls only. To pause everything, disconnect Bluetooth Calls on the Mac as well. Audio stays on the phone by default. Galaxy Link requests a return to phone audio after each call. No call recording or dialing is implemented.

Without hands-free, phone call notifications can still show generic status over the data link. The helper omits names and numbers from call status. Answer, Decline, and End are available only for a trusted dialer with compatible, unambiguous actions. For call waiting, unsupported actions, or a lost link, use the Galaxy. A confirmation from Android means the action was dispatched. It does not establish that a carrier call connected or that audio is audible.

## Send a photo from Samsung Gallery

1. Open one photo. Tap the **Share** icon beside the trash button.
2. Choose **Send to Mac**. If it’s hidden, swipe to **More** in the apps row.
3. Check the preview and tap **Send**. When the phone confirms receipt, press **⌘V** in an app on your Mac that accepts images.

Sharing sends a snapshot of the selected image directly to the Mac clipboard. The phone clipboard is unchanged. You can use this shortcut without accessibility access. Leave clipboard sync enabled on both devices. The sending app must grant temporary read access to the selected image. The shortcut accepts one photo at a time and uses the same compression and privacy rules as image copying.

## Copy a picture to the Mac

1. Leave **Clipboard sync** on in the phone helper and **Sync Clipboard** on in the Mac menu.
2. On the phone choose **Copy image** or **Copy to clipboard** for a photo. A link copied with **Copy image address** contains only a URL.
3. Paste with **⌘V** in Notes, Mail or another image editor. In Preview use **File → New from Clipboard**. If the phone app doesn’t report a copy action, tap **Copy to Mac** in Quick Settings after copying.

Galaxy Link sends one still image from phone to Mac. The source app must make the copied pixels accessible to other apps. The helper opens the Android content URI, corrects orientation and encodes a fresh image. The Mac makes PNG and TIFF available after it receives and validates every chunk. A newer Mac clipboard change during transfer cancels the incoming image. Copy again if the connection changes mid-transfer.

Input files can be up to 32 MiB. Large copies are resized or compressed to fit an 8 MiB transfer, up to 4096 pixels per side and 12 megapixels. Bluetooth uses a smaller version up to 1280 pixels per side and 256 KiB to keep notifications responsive. Animated images transfer as a single frame. Text still works in both directions.

## Privacy

All three data routes use TLS 1.3 and verify the exact paired certificates. A separate system Bluetooth hands-free connection handles call audio and its own call controls. The Mac sends its Bluetooth adapter address only over the authenticated link so the phone can initiate pairing. The Mac stores a digest of the selected phone address for reconnection.

Media, ring and call controls are restricted to nine named actions. The phone checks the current session or ring, request ID, device time, user settings, and available actions before dispatch. Commands expire after ten seconds and are never retried automatically. Sharing uses separate, validated messages over the same paired connection. Keep both clocks synchronized.

For mobile setup, PeerJS Cloud (`0.peerjs.com`) exchanges authenticated WebRTC connection details, including opaque pair-specific IDs, public addresses and ports. Google STUN (`stun.l.google.com`) helps discover public network addresses. These services can observe connection metadata. The Mac can wait on PeerJS while local routes are unavailable. The signaling connection closes when the direct channel opens. Galaxy Link has no TURN server configured and rejects relayed connections. Clipboard text, images and notifications travel directly between the paired devices.

The Mac advertises a common Bluetooth service UUID. The Bluetooth Low Energy data service carries TLS traffic. A local socket on 127.0.0.1 connects the Mac Bluetooth service to the same authenticated transport as Wi-Fi. The service sends user data on one route at a time. Content in flight can be lost on an abrupt disconnect and is never stored for replay. The Mac advertises Wi-Fi availability through Bonjour. Android tries the advertised address, last verified address and installation address only on the current local Wi-Fi subnet. Each device makes its own certificate, and QR pairing pins them to each other. The code carries the hash of the Mac’s certificate and a one-time secret, and both messages are authenticated with that secret. Nothing in the app is specific to one Mac. Android stores the client private key in Android Keystore. The Mac keeps its private key in `~/Library/Application Support/Galaxy Link`, readable only by your user account.

Clipboard sync replaces the receiving clipboard. It supports text up to 16 KiB. Sensitivity markers and pattern filters skip common codes and credentials and may also skip ordinary text. The phone skips items marked sensitive. Clipboard images are re-encoded without the original URI or EXIF metadata. Text visible inside pictures is not checked for secrets. Detection is imperfect. Pause sync and disable clipboard history before copying sensitive material. Notification previews may include private information and appear in macOS Notification Center. Disable previews on the phone to send app names only. Galaxy Link keeps optional clipboard history in memory only. It writes no clipboard or alert history to disk. The local status file contains only flags, counts, battery level and service status.

## Build the older version

This is the earlier Swift, Java and Go version, kept for reference. It pairs over USB with one phone. To build the current apps, see the [front page](../README.md#build-it-yourself).

Requires Homebrew OpenJDK 17, Android SDK platform and build tools 34, adb, Go 1.26, Swift, OpenSSL and Xcode command line tools. This build targets the paired ARM64 Samsung. Mobile fallback needs Android 12 or later. Connect the authorized Samsung for installation. Install the phone first so the Mac gets its public discovery key and TLS certificate. Run from this directory.

```sh
export GOTOOLCHAIN=go1.26.12
bash keys.sh
bash build-phone.sh
bash install-phone.sh
bash install-mac.sh
bash tests/filter.sh
bash tests/route.sh
bash tests/link-panel.sh
bash tests/home-phone.sh
bash tests/ble-power.sh
bash tests/mobile.sh
bash tests/status-events.sh
bash tests/frames.sh
bash tests/photo-mac.sh
bash tests/smart-clipboard.sh
bash tests/mac-automation.sh
bash tests/hotspot.sh
bash tests/webcam.sh
bash camera-extension/check.sh
bash tests/drop-mac.sh
bash tests/finder-service.sh --installed
bash tests/drop-phone.sh
bash tests/interop.sh
bash tests/replies.sh
bash tests/webhandoff.sh
python3 tests/share-manifest.py
bash tests/media.sh
bash tests/finder.sh
bash tests/calls.sh
bash tests/commands.sh
bash tests/controls.sh
bash tests/handsfree.sh
PHONE_IMAGES=1 bash tests/image.sh
PHONE_REPLIES=1 bash tests/replies.sh
bash tests/share.sh
python3 tests/shortcuts.py
(cd transport && go test -race ./... && go vet ./...)
(cd direct && go mod verify && go test -race ./... && go vet ./...)
```

To render the seven synthetic test screens offscreen on the paired Galaxy, use `PHONE_UI=1 bash tests/home-phone.sh`. By default this check only compiles the fixture.

For a local build without installation, use `bash build-phone.sh` and `BUILD_ONLY=1 bash install-mac.sh`. The checks following `tests/route.sh` through `tests/share-manifest.py` run without a connected phone. Omit `--installed` from the Finder check to skip checking the installed Mac app’s service registration. The interoperability test verifies the SHA-256 of a test-only Android JSON jar downloaded from Maven Central. For offline runs, set `ANDROID_JSON_JAR` to the path of that jar. The optional `PHONE_REPLIES=1` check runs on the connected Galaxy. It uses Android’s native reply format with a simulated notification and recipient. No messaging app is contacted.

For an optional live signaling check, run `(cd direct && DISCOVERY_CHECK=1 go test -count=1 -run TestLiveSetup .)`. This exchanges a test offer through PeerJS with temporary identities. To verify an actual cellular path, use **Test Connection** in the Mac menu while it shows **Mobile data · Direct**. This sends a probe. With clipboard sync enabled over Wi-Fi or cellular, the phone also generates a test image. The Mac reads it back on a private test pasteboard and shows **Test image received**. Neither system clipboard is used for this check.

After pairing, run `python3 tests/handoff.py` with both links available to verify Bluetooth handoff and automatic Wi-Fi recovery. For a synthetic notification test with the authorized Samsung still plugged in, run `TEST_NOTIFICATION=1 python3 tests/handoff.py`. USB only triggers the notification on the phone. The alert itself travels over Bluetooth.

The phone installer fails on an unexpected model or changed public certificate. Inspect any such change before pairing again. The Mac bundle is signed locally, not notarized for distribution. A new build can require OS approval again.

## Pause or remove

Turn off **Connect automatically** on the phone and choose **Quit Galaxy Link** on the Mac. To remove the Mac login item, run the command below, then move the local.galaxylink.mac.plist file from ~/Library/LaunchAgents and Galaxy Link.app from ~/Applications to Trash. Uninstall Galaxy Link in Android Settings to remove the phone key and permissions. Keep the Mac pairing and signing files private.

```sh
launchctl bootout "gui/$(id -u)/local.galaxylink.mac"
```
