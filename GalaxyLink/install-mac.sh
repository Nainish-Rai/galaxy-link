#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
label=local.galaxylink.mac
domain=gui/$(id -u)
agent="$HOME/Library/LaunchAgents/$label.plist"
app="$HOME/Applications/Galaxy Link.app"
mkdir -p build "$HOME/Applications" "$HOME/Library/LaunchAgents"
stage=$(mktemp -d "$PWD/build/mac.XXXXXX")
# Keep older build copies out of Spotlight's app search.
bundle="$stage/assembled.bundle"
mkdir -p "$bundle/Contents/MacOS" "$bundle/Contents/Resources"
cp mac/Info.plist "$bundle/Contents/"
cp brand/HankenGrotesk.ttf brand/HankenGrotesk-OFL.txt brand/GalaxyLink.icns brand/GalaxyLinkTemplate.pdf "$bundle/Contents/Resources/"
(cd transport && go test ./... && go build -trimpath -o "$bundle/Contents/MacOS/transport" .)
(cd direct && go test ./... && go build -trimpath -ldflags="-s -w" -o "$bundle/Contents/MacOS/galaxyp2p" .)
codesign -s - --force "$bundle/Contents/MacOS/galaxyp2p"
cp mac/Agent.swift "$stage/main.swift"
swiftc -O -warnings-as-errors "$stage/main.swift" mac/Lime.swift mac/LinkPanel.swift mac/BlePeripheral.swift mac/ClipboardImage.swift \
    mac/PhoneControls.swift mac/HandsFree.swift mac/UniversalDrop.swift mac/NotificationReplies.swift \
    mac/WebHandoff.swift mac/FinderService.swift mac/GalaxyPhotos.swift mac/GalaxyHotspot.swift \
    mac/CameraBridge.swift mac/GalaxyWebcam.swift mac/NotificationSync.swift mac/SmartClipboard.swift \
    mac/ProximityLock.swift mac/CallPause.swift -framework IOBluetooth -o "$bundle/Contents/MacOS/GalaxyLink"
codesign -s - --force "$bundle/Contents/MacOS/transport"
codesign -s - --force "$bundle"
codesign --verify --strict --deep --verbose=1 "$bundle"
if [[ "${BUILD_ONLY:-0}" == 1 ]]; then
  echo "$bundle"
  exit 0
fi
if [[ -e "$app" ]]; then
  [[ "$(plutil -extract CFBundleIdentifier raw "$app/Contents/Info.plist")" == "$label" ]]
  if launchctl print "$domain/$label" >/dev/null 2>&1; then launchctl bootout "$domain/$label"; fi
  mv "$app" "$stage/previous.bundle"
fi
ditto "$bundle" "$app"
cat > "$agent" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>Label</key><string>$label</string>
<key>ProgramArguments</key><array><string>$app/Contents/MacOS/GalaxyLink</string></array>
<key>RunAtLoad</key><true/>
<key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict>
<key>LimitLoadToSessionType</key><string>Aqua</string>
</dict></plist>
PLIST
plutil -lint "$agent"
launchctl bootstrap "$domain" "$agent"
# Refresh the installed bundle's Finder service without restarting Finder.
/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister -f "$app"
/System/Library/CoreServices/pbs -update
