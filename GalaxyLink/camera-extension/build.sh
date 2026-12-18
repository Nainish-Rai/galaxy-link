#!/bin/bash
# Default mode compiles only an unprovisioned extension for local verification.
# Signing is explicit. No installation, activation or changes to the login item.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
case "$*" in
    "") team=TESTONLY00 ;;
    --sign)
        : "${TEAM_ID:?Set your Apple team ID}" "${SIGN_IDENTITY:?Set the Developer ID Application identity}"
        : "${HOST_PROFILE:?Set the full host provisioning profile path}" "${CAMERA_PROFILE:?Set the full camera provisioning profile path}"
        [[ "$TEAM_ID" =~ ^[A-Z0-9]{10}$ && "$SIGN_IDENTITY" != "-" ]]
        [[ -r "$HOST_PROFILE" && -r "$CAMERA_PROFILE" ]]
        team="$TEAM_ID" ;;
    *) echo "Usage: bash camera-extension/build.sh [--sign]" >&2; exit 2 ;;
esac
mkdir -p build
out=$(mktemp -d "$PWD/build/galaxy-camera.XXXXXXXX")
id=local.galaxylink.mac.camera
ext="$out/$id.systemextension"
mkdir -p "$ext/Contents/MacOS"
python3 - "$team" "$out" "$ext" <<'PY'
from pathlib import Path
import sys, plistlib
team, root, extension = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3])
host = plistlib.loads(Path("mac/Info.plist").read_bytes())
assert host['CFBundleIdentifier'] == 'local.galaxylink.mac'
for name in ['Info.plist', 'Host.entitlements', 'Camera.entitlements']:
    source = Path('camera-extension',name).read_text()
    source = source.replace('$(TeamIdentifierPrefix)',team+'.').replace('$(TeamIdentifier)',team)
    source = source.replace('$(MARKETING_VERSION)',host['CFBundleShortVersionString'])
    source = source.replace('$(CURRENT_PROJECT_VERSION)',host['CFBundleVersion'])
    assert '$(' not in source
    dest = extension/'Contents' if name=='Info.plist' else root
    (dest/name).write_bytes(plistlib.dumps(plistlib.loads(source.encode())))
PY
swiftc -O -warnings-as-errors -D CAMERA_EXTENSION -target "$(uname -m)-apple-macosx13.0" \
    mac/CameraBridge.swift camera-extension/CameraProvider.swift camera-extension/main.swift \
    -o "$ext/Contents/MacOS/GalaxyCamera"
if [[ "$*" == "" ]]; then
    echo "$ext"
    exit 0
fi
# Build using the ordinary sources in a fresh, ignored staging directory.
BUILD_ONLY=1 bash install-mac.sh > "$out/build.log"
host=$(tail -n 1 "$out/build.log")
[[ -d "$host" && "$host" == "$PWD/build/"*/assembled.bundle ]]
app="$out/Galaxy Link.app"
ditto "$host" "$app"
cp "$CAMERA_PROFILE" "$ext/Contents/embedded.provisionprofile"
cp "$HOST_PROFILE" "$app/Contents/embedded.provisionprofile"
plutil -replace NSCameraUsageDescription -string "Connect to your active Galaxy Camera stream for video calls." "$app/Contents/Info.plist"
sign() {
    codesign --force --options runtime --timestamp --sign "$SIGN_IDENTITY" "$@"
}
sign --entitlements "$out/Camera.entitlements" "$ext"
mkdir -p "$app/Contents/Library/SystemExtensions"
ditto "$ext" "$app/Contents/Library/SystemExtensions/$id.systemextension"
for executable in transport galaxyp2p; do sign "$app/Contents/MacOS/$executable"; done
sign --entitlements "$out/Host.entitlements" "$app"
for target in "$app" "$ext"; do
    codesign --verify --strict --deep -R="anchor apple generic and certificate leaf[subject.OU] = \"$team\"" "$target"
done
echo "$app"
