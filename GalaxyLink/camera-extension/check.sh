#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
ext=$(bash camera-extension/build.sh)
out=$(dirname "$ext")
plutil -lint "$ext/Contents/Info.plist" "$out/Host.entitlements" "$out/Camera.entitlements"
python3 - "$out" "$ext" <<'PY'
from pathlib import Path
import sys, plistlib
out, ext = map(Path, sys.argv[1:])
load = lambda path: plistlib.loads(path.read_bytes())
info = load(ext/'Contents/Info.plist')
app = load(Path('mac/Info.plist'))
host = load(out/'Host.entitlements')
camera = load(out/'Camera.entitlements')
identifier = app['CFBundleIdentifier']
prefix = 'TESTONLY00.'
assert info['CFBundleIdentifier'] == identifier+'.camera'
assert info['CFBundleVersion'] == app['CFBundleVersion']
assert info['CFBundleShortVersionString'] == app['CFBundleShortVersionString']
assert info['CMIOExtension']['CMIOExtensionMachServiceName'] == prefix+info['CFBundleIdentifier']
assert info['NSSystemExtensionUsageDescription']
assert (ext/'Contents/MacOS'/info['CFBundleExecutable']).is_file()
assert host['com.apple.application-identifier'] == prefix+identifier
assert camera['com.apple.application-identifier'] == prefix+info['CFBundleIdentifier']
assert host['com.apple.developer.system-extension.install'] and camera['com.apple.security.app-sandbox']
for entitlements in (host, camera):
    assert entitlements['com.apple.developer.team-identifier'] == prefix[:-1]
    assert entitlements['com.apple.security.application-groups'] == [prefix+identifier]
print('Camera bundle, app group and entitlement templates passed')
PY
swiftc -O -warnings-as-errors mac/CameraBridge.swift camera-extension/CameraProvider.swift     camera-extension/Checks.swift -o "$out/check"
"$out/check" "$ext"
