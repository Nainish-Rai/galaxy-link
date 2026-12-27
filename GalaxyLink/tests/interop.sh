#!/bin/bash
# Protocol-only smoke test. The pinned Android JSON implementation is for
# host testing only and is never packaged with either application.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
mkdir -p build
out=$(mktemp -d "$PWD/build/interop.XXXXXX")
mkdir "$out/classes" "$out/transport"
if [[ -n "${ANDROID_JSON_JAR:-}" ]]; then
    cp "$ANDROID_JSON_JAR" "$out/android-json.jar"
else
    curl --proto '=https' -fsS --max-time 25 \
        https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar \
        -o "$out/android-json.jar"
fi
echo "dfb7bae2f404cfe0b72b4d23944698cb716b7665171812a0a4d0f5926c0fac79  $out/android-json.jar" | shasum -a 256 -c -
javac --release 8 -encoding UTF-8 -cp "$out/android-json.jar" -d "$out/classes" \
    android/src/local/galaxylink/{DropProtocol,HandoffLink,HotspotRequest,PhotoRequests}.java tests/interop/Phone.java
swiftc -warnings-as-errors mac/{Lime,UniversalDrop,WebHandoff,NotificationReplies,NotificationSync,GalaxyPhotos,GalaxyHotspot,GalaxyWebcam,CameraBridge}.swift tests/interop/Mac.swift -o "$out/mac-test"
cp transport/go.mod transport/*.go tests/interop/bridge_test.go "$out/transport"
(cd "$out/transport" && go test -v -timeout=75s -count=1 -run '^TestRoundTrip$' .)
