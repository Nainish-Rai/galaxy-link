#!/bin/bash
# Build and ad-hoc sign the Blood app in build/blood-mac. This never installs or starts it.
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$HOME/.blood/bin:$PATH"
out="$PWD/build/blood-mac"
db="$PWD/build/blood-mac.db"
app="$out/Galaxy Link.app"
bin="$app/Contents/MacOS"
rm -rf "$out"
resources="$app/Contents/Resources"
mkdir -p "$bin" "$resources"
cp mac/Info.plist "$app/Contents/"
cp brand/HankenGrotesk.ttf brand/HankenGrotesk-OFL.txt brand/GalaxyLink.icns brand/GalaxyLinkTemplate.pdf "$resources/"
[[ -e blood/direct/vendor/macos/lib/libdatachannel-static.a ]] || bash blood/direct/build-deps.sh macos
(cd blood && blood --db "$db" build app.main -o "$bin/GalaxyLink")
(cd blood && blood --db "$db" build direct.main -o "$bin/galaxyp2p")
for name in GalaxyLink galaxyp2p; do
  strip -x "$bin/$name"
  codesign -s - --force "$bin/$name"
done
codesign -s - --force "$app"
codesign --verify --strict --deep --verbose=1 "$app"
plutil -lint "$app/Contents/Info.plist"
ls -l "$bin"
