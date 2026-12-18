# Galaxy Camera for Mac video apps

The ordinary Galaxy Link build supports a live **Galaxy Webcam** preview. To make **Galaxy Camera** appear in a meeting app’s camera picker, package and approve the optional macOS camera extension below. The ordinary build shows **Preview only · Signed camera extension required** and never requests system extension installation.

## Use the signed build

1. On the Mac, open **Galaxy Link → Camera & Photos → Activate Galaxy Camera…**. Confirm the request and follow the macOS administrator approval prompt. Apple requires the host app in `/Applications`. [Apple’s camera extension guide](https://developer.apple.com/documentation/coremediaio/creating-a-camera-extension-with-core-media-i-o)
2. Connect the paired Galaxy and Mac to the same Wi-Fi network. Enable webcam sharing on the phone. Choose **Camera & Photos → Start Galaxy Webcam…** and open the request on the phone. Choose the front or rear camera and keep the camera screen open.
3. Select **Galaxy Camera** in the video settings of Meet, Zoom or another camera client. Allow that app or browser to use cameras if prompted. Reopen its camera picker after first activation. Select a microphone separately.
4. Choose **Stop Galaxy Webcam** to end a session. To remove the camera from the system, choose **Deactivate Galaxy Camera…** and follow any macOS prompts.

**Galaxy Camera ready** means the extension is enabled. **Galaxy Camera connected** means the Mac preview has opened the camera’s input stream. A meeting app cannot remotely start the phone camera. While the preview is live, any local app allowed to access the camera may use the feed.

## Check without installing

Run from the `GalaxyLink/` directory on macOS with Swift, a macOS 13 or newer SDK and Python 3.

```sh
bash camera-extension/check.sh
```

This builds a test bundle under the ignored `build/` directory and exercises synthetic frames, frame expiry, both stream directions, unsigned bundle rejection, the writer policy and preview-only behavior. The check never activates a system extension, enumerates physical cameras or opens a meeting. Only an approved installation and an actual video client can verify end-to-end delivery.

## Package for Developer ID distribution

Use a Developer ID Application certificate and provisioning profiles for the same Apple Developer team. Keep profiles and private keys outside the repository. For this build the App ID prefix must match the team ID. Set up both targets with the shared macOS app group `TEAM_ID.local.galaxylink.mac`, replacing `TEAM_ID` with the 10-character team ID. The host needs the System Extension installation capability. The camera extension uses App Sandbox. [Apple’s system extension installation guide](https://developer.apple.com/documentation/systemextensions/installing-system-extensions-and-drivers)

| Target | Bundle identifier | Entitlements |
| --- | --- | --- |
| Galaxy Link | `local.galaxylink.mac` | [Host.entitlements](Host.entitlements) |
| Galaxy Camera | `local.galaxylink.mac.camera` | [Camera.entitlements](Camera.entitlements) |

From `GalaxyLink/`, supply your actual values and the usual Mac build dependencies.

```sh
TEAM_ID="YOURTEAMID" \
SIGN_IDENTITY="Developer ID Application: Your Name (YOURTEAMID)" \
HOST_PROFILE="/absolute/path/GalaxyLink.provisionprofile" \
CAMERA_PROFILE="/absolute/path/GalaxyCamera.provisionprofile" \
bash camera-extension/build.sh --sign
```

The script stages a separate app and embeds the extension in `Contents/Library/SystemExtensions/`. It signs the components with hardened runtime and requests a timestamp from Apple. It prints the app path after verifying signatures. It does not submit the app for notarization, install it, change login settings or activate the extension. Complete the [Developer ID notarization steps](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution) before distribution.

Quit any running Galaxy Link instance before copying the signed app to `/Applications/Galaxy Link.app` and launching that copy. The ordinary installer runs a separate copy in `~/Applications` through a login agent. If switching permanently, point that agent’s first `ProgramArguments` entry to `/Applications/Galaxy Link.app/Contents/MacOS/GalaxyLink` and reload the agent. Running the ordinary installer again will restore its original path. Avoid running two copies at the same time.

## Video path

The host validates the approved extension’s signing team and bundle identifier, then submits decoded frames through a Core Media I/O sink. The extension checks the client signing identifier and verifies the live host’s Apple signature and team before accepting a writer. Failure closes the input. The camera uses memory buffers only, with no recording, microphone, separate network listener or shared files.

The source outputs 640 × 480 BGRA video at 15 frames per second. It preserves portrait proportions, repeats the most recent phone frame between updates and returns to black when input stops or a frame is older than 800 milliseconds. The Galaxy capture rate may be lower than the output rate.
