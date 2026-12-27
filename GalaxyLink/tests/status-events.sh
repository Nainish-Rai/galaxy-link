#!/bin/bash
# Run the production listener lifecycle and bridge refresh methods against a
# virtual clock, synthetic battery and counters. No Android device or private data.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="/opt/homebrew/opt/openjdk@17/bin:$PATH"
mkdir -p build
out=$(mktemp -d "$PWD/build/status-events.XXXXXX")
src=android/src/local/galaxylink
sed '/^import android\./d; /^import org\.json\./d; /    static String digest(/,$d' "$src/Bridge.java" > "$out/Bridge.java"
sed '/^import android\./d; /    private static String clean(/,$d' "$src/Alerts.java" > "$out/Alerts.java"
for name in Alerts Bridge; do echo '}' >> "$out/$name.java"; done
javac --release 8 -d "$out" "$out"/{Bridge,Alerts}.java tests/statusEvents.java
java -ea -cp "$out" local.galaxylink.StatusEvents
