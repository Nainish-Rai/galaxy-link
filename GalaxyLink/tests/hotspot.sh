#!/bin/bash
# Isolated state machines only. No notification, radio or settings changes.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
mkdir -p build
out=$(mktemp -d "$PWD/build/hotspot.XXXXXX")
javac --release 8 -d "$out" android/src/local/galaxylink/HotspotRequest.java tests/HotspotChecks.java
java -cp "$out" local.galaxylink.HotspotChecks
swiftc -warnings-as-errors mac/GalaxyHotspot.swift tests/hotspot.swift -o "$out/check"
"$out/check"
