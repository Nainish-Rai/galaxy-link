# Galaxy Link

Galaxy Link connects one Samsung phone to one Mac over shared Wi-Fi, Bluetooth Low Energy or a direct mobile data connection. No account, cloud relay, screen mirroring or wireless debugging is needed. The Mac runs a menu bar helper at login. Android binds the notification listener in the background. After installation, you can unplug USB.

## Automatic switching

The helpers automatically prefer shared Wi-Fi, then Bluetooth, then direct mobile data. They switch back as soon as a higher-priority connection authenticates. You can check the active route on either device.

### Mobile data

Leave **Mobile Data Fallback** enabled on both devices to use cellular when local connections are unavailable. The Mac must be awake and online. The phone must have working cellular data as its default internet connection. Galaxy Link does not bypass a phone VPN or force cellular data while another Wi-Fi network is the default. Carrier data and roaming charges may apply.

When the Mac menu shows **Mobile data · Direct**, the devices have connected without a relay. This does not indicate physical proximity. Connection setup can take several seconds. If the carrier, firewall or router blocks a direct connection, sync pauses and retries automatically. The helpers do not queue missed events. To stop cellular sync, turn off mobile fallback on either device. To stop both devices from contacting public discovery services, turn it off on both.

### Bluetooth and proximity

Leave **Bluetooth fallback** on in Galaxy Link on both devices. Allow Bluetooth access on macOS and **Nearby devices** on Android. Bluetooth works without internet or a shared Wi-Fi network. The phone looks for Galaxy Link’s service and only trusts the paired Mac. The Mac prefers the private Wi-Fi connection and keeps Bluetooth ready for fallback. When Wi-Fi reconnects and authenticates, it takes over automatically.

The Mac menu shows **Galaxy nearby** and the phone shows **Mac nearby** when the paired Bluetooth session is authenticated. Nearby indicates Bluetooth reachability and cannot measure distance. It can take a few seconds to clear after signal loss. No location service is used. Turning off Bluetooth fallback on either helper leaves Wi-Fi sync available.

When Wi-Fi is active and the phone is nearby, choose **Test Bluetooth for 20 Seconds** in the Mac menu. This closes only Galaxy Link’s Wi-Fi route. Use **Resume Wi-Fi** to end the test early. The phone can take up to another retry interval to reconnect. Traffic stays on Bluetooth during retries. The test never changes system Wi-Fi or the clipboard.

## One UI shortcuts

Touch and hold the **Galaxy Link** icon on the Home screen or in Apps. These three actions are part of the Android helper. They require no additional Samsung modules.

- **Copy to Mac** sends the text or image currently on your unlocked phone’s clipboard through the normal filters.
- **Send photo** opens the system picker for one picture. Confirm the preview with **Send**, then paste on the Mac. The phone clipboard is unchanged.
- **Mac status** briefly shows the current connection without reading the clipboard.

Tap the icon normally to open all settings. These shortcuts leave the Side button, gestures and Home screen layout unchanged.

## Everyday use

- On the Mac, open the phone icon in the menu bar for connection status, battery, sync toggles and **Test Connection**. After quitting, open **Galaxy Link** in your home Applications folder to start it again.
- On the Samsung, open **Galaxy Link** to pause the connection or disable clipboard sync, alerts or previews. Notification access allows Android to keep the connection running. Only new eligible alerts are forwarded. Dismissing an alert on the phone asks the Mac to clear the matching copy. Notification replies are unavailable.
- Copy plain text on your Mac, then paste on your phone. Existing clipboard contents are skipped when connecting. Only changes made while connected are eligible.
- For automatic sending from the phone, enable **Settings → Accessibility → Installed apps → Galaxy Link copy detection**. It watches for common English copy actions and briefly opens a visible window for clipboard access. This can miss custom copy actions or other languages. It requests neither gesture control nor the screen hierarchy. If Samsung leaves the switch on but the helper shows “Set up copy detection” after an update, switch it off and on once.
- For a reliable manual send, add **Copy to Mac** through the edit button in the phone’s Quick Settings panel, or use **Send copied text or image now** in Galaxy Link. This also works without enabling the optional accessibility service.
- If sync stops, check Bluetooth and Nearby devices access, or connect the devices to the same private IPv4 subnet with local communication allowed. Check Galaxy Link’s local network and notification permissions on the Mac and notification access on Android. Samsung battery restrictions or deep sleep may interrupt the background connection. The helper retries automatically when connectivity returns.

## Control your Galaxy from the Mac

Open the phone icon in the Mac menu bar. On the Galaxy, open **Galaxy Link → Control from Mac** to turn individual features on or off. The controls start enabled on the paired data link. Android notification access is required for media and dialer support.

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

Data controls are restricted to nine named actions. The phone checks the current session or ring, request ID, device time, user settings, and available actions before dispatch. Commands expire after ten seconds and are never retried automatically. Keep both clocks synchronized.

For mobile setup, PeerJS Cloud (`0.peerjs.com`) exchanges authenticated WebRTC connection details, including opaque pair-specific IDs, public addresses and ports. Google STUN (`stun.l.google.com`) helps discover public network addresses. These services can observe connection metadata. The Mac can wait on PeerJS while local routes are unavailable. The signaling connection closes when the direct channel opens. Galaxy Link has no TURN server configured and rejects relayed connections. Clipboard text, images and notifications travel directly between the paired devices.

The Mac advertises a common Bluetooth service UUID. The Bluetooth Low Energy data service carries TLS traffic. A local socket on 127.0.0.1 connects the Mac Bluetooth service to the same authenticated transport as Wi-Fi. The service sends user data on one route at a time. Content in flight can be lost on an abrupt disconnect and is never stored for replay. The Mac advertises Wi-Fi availability through Bonjour. Android tries the advertised address, last verified address and installation address only on the current local Wi-Fi subnet. Certificates are pinned during USB installation. Android stores the client private key in Android Keystore. The Mac private key and APK signing identity are kept under the owner's private Application Support directory outside this project. Back up that directory securely to retain the ability to update this installation. Do not publish the personalized build directory.

Clipboard sync replaces the receiving clipboard. It supports text up to 16 KiB. Sensitivity markers and pattern filters skip common codes and credentials and may also skip ordinary text. The phone skips items marked sensitive. Images are re-encoded without the original URI or EXIF metadata. Text visible inside pictures is not checked for secrets. Detection is imperfect. Pause sync before copying sensitive material. Notification previews may include private information and appear in macOS Notification Center. Disable previews on the phone to send app names only. No clipboard or alert history is written by the helpers. The local status file contains only flags, counts, battery level and service status.

## Rebuild on the original Mac

Requires Homebrew OpenJDK 17, Android SDK platform and build tools 34, adb, Go 1.26, Swift, OpenSSL and Xcode command line tools. This build targets the paired ARM64 Samsung. Mobile fallback needs Android 12 or later. Connect the authorized Samsung for installation. Install the phone first so the Mac gets its public discovery key and TLS certificate. Run from this directory.

```sh
export GOTOOLCHAIN=go1.26.12
bash keys.sh
bash build-phone.sh
bash install-phone.sh
bash install-mac.sh
bash tests/filter.sh
bash tests/route.sh
bash tests/media.sh
bash tests/finder.sh
bash tests/calls.sh
bash tests/commands.sh
bash tests/controls.sh
bash tests/handsfree.sh
PHONE_IMAGES=1 bash tests/image.sh
bash tests/share.sh
python3 tests/shortcuts.py
(cd transport && go test -race ./... && go vet ./...)
(cd direct && go mod verify && go test -race ./... && go vet ./...)
```

For an optional live signaling check, run `(cd direct && DISCOVERY_CHECK=1 go test -count=1 -run TestLiveSetup .)`. This exchanges a test offer through PeerJS with temporary identities. To verify an actual cellular path, use **Test Connection** in the Mac menu while it shows **Mobile data · Direct**. This sends a probe. With clipboard sync enabled over Wi-Fi or cellular, the phone also generates a test image. The Mac reads it back on a private test pasteboard and shows **Test image received**. Neither system clipboard is used for this check.

After pairing, run `python3 tests/handoff.py` with both links available to verify Bluetooth handoff and automatic Wi-Fi recovery. For a synthetic notification test with the authorized Samsung still plugged in, run `TEST_NOTIFICATION=1 python3 tests/handoff.py`. USB only triggers the notification on the phone. The alert itself travels over Bluetooth.

The phone installer fails on an unexpected model or changed public certificate. Inspect any such change before pairing again. The Mac bundle is signed locally, not notarized for distribution. A new build can require OS approval again.

## Pause or remove

Turn off **Connect automatically** on the phone and choose **Quit Galaxy Link** on the Mac. To remove the Mac login item, run the command below, then move the local.galaxylink.mac.plist file from ~/Library/LaunchAgents and Galaxy Link.app from ~/Applications to Trash. Uninstall Galaxy Link in Android Settings to remove the phone key and permissions. Keep the Mac pairing and signing files private.

```sh
launchctl bootout "gui/$(id -u)/local.galaxylink.mac"
```
